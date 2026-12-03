package io.github.patschgoo.anibox.data

import android.content.Context
import android.content.pm.PackageManager
import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.net.HomeNet
import io.github.patschgoo.anibox.net.LinkAsk
import io.github.patschgoo.anibox.net.NearbyDevice
import io.github.patschgoo.anibox.net.NearbyInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * One-tap linking (0.46.0 / PC 1.75.0, map I45; net/LinkAsk.kt): the question server while the app is open and this
 * device is shown and linked, the questions waiting for Accept or Decline ([pending], shown as a dialog on any screen),
 * asking another device ([ask], [outgoing]), and the accept settings with the home networks.
 */
class LinkAskRepo(
    context: Context,
    private val settings: AppSettings,
    private val scope: CoroutineScope,
    private val home: HomeBase,
    private val link: LinkRepo,
) {
    private val tv = context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)

    companion object {
        const val EVERYWHERE_MS = 600_000L
    }

    /** A question from another device waiting here. */
    data class Pending(val aid: Long, val info: LinkAsk.Info, val until: Long)

    /** This device asking another one: [state] "waiting", then a LinkAsk result. */
    data class Outgoing(val name: String, val state: String, val check: String = "", val max: Int = 0)

    private val _pending = MutableStateFlow<List<Pending>>(emptyList())
    val pending: StateFlow<List<Pending>> = _pending.asStateFlow()
    private val _outgoing = MutableStateFlow<Outgoing?>(null)
    val outgoing: StateFlow<Outgoing?> = _outgoing.asStateFlow()
    /** The name of a device that just linked by asking here (for a short note). */
    private val _linkedIn = MutableStateFlow("")
    val linkedIn: StateFlow<String> = _linkedIn.asStateFlow()

    private val answers = java.util.concurrent.ConcurrentHashMap<Long, Pair<CountDownLatch, Array<Boolean?>>>()
    private var next = 1L
    @Volatile private var server: LinkAsk.Server? = null
    @Volatile private var running = false

    // -- the question server ---------------------------------------------------------------------------------------

    /** The app is open (Nearby started): run the server when this device is shown and the link is on. */
    @Synchronized
    fun start() {
        running = true
        ensure()
    }

    @Synchronized
    fun stop() {
        running = false
        server?.close()
        server = null
        // 0.48.0 (review): questions still waiting end as unanswered, no dialog stays behind
        answers.values.forEach { it.second[0] = null; it.first.countDown() }
        _pending.value = emptyList()
    }

    /** The port to announce now (0 = none); starts or stops the server to match the settings. */
    @Synchronized
    fun port(): Int = ensure()?.port ?: 0

    @Synchronized
    private fun ensure(): LinkAsk.Server? {
        val want = running && settings.showNearby && link.on
        if (!want) {
            server?.close()
            server = null
            return null
        }
        server?.let { return it }
        return try {
            LinkAsk.Server(settings.nearbyId, ::decide, ::prompt, { o, n, w -> link.keyFor(o, n, w) }, ::done).also { server = it }
        } catch (e: Exception) {
            DebugLog.w("link", "No one-tap linking", e)
            null
        }
    }

    // -- answering -----------------------------------------------------------------------------------------------

    private val appContext = context.applicationContext

    private fun networkIds(fresh: Boolean = false) =
        HomeNet.networkIds(home.ownAddress(), routers = { HomeNet.routerIds(appContext) }, fresh = fresh)

    /** Is this device on a network marked as home? Blocking (a UPnP search, cached for a minute). */
    fun atHome(): Boolean = HomeNet.isHome(networkIds(), settings.linkHomeNets)

    /** 0.48.0: "Always accept everywhere" is a 10-minute switch, never saved (PC routes_linkask EVERYWHERE_SECONDS). */
    @Volatile private var everywhereUntil = 0L

    fun everywhereLeft(): Int = ((everywhereUntil - System.currentTimeMillis()) / 1000).coerceAtLeast(0).toInt()

    private fun decide(info: LinkAsk.Info): Boolean? {
        val where = if (everywhereLeft() > 0) "everywhere" else "home"
        // 0.48.0 (security review #2): at home only for a device on this device's own home network (not Tailscale),
        // and only on a home known by its router (never by its /24 alone)
        val near = HomeNet.sameNet(info.address, home.ownAddress())
        return LinkAsk.autoAccept(settings.linkAccept, where) { near && HomeNet.isHome(networkIds(), settings.linkHomeNets, strong = true) }.also {
            if (it == true) DebugLog.i("link", "A ${info.kind} asked to link and was accepted by itself (Always accept)")
        }
    }

    private fun prompt(info: LinkAsk.Info): Boolean? {
        val latch = CountDownLatch(1)
        val box = arrayOf<Boolean?>(null)
        val aid = synchronized(this) { next++ }
        answers[aid] = latch to box
        if (!running) return null
        _pending.update { it + Pending(aid, info, System.currentTimeMillis() + LinkAsk.ASK_MS) } // 0.48.0: no lost updates
        try {
            latch.await(LinkAsk.ASK_MS.toLong(), TimeUnit.MILLISECONDS)
            return box[0]
        } finally {
            answers.remove(aid)
            _pending.update { l -> l.filter { it.aid != aid } }
        }
    }

    private fun done(info: LinkAsk.Info, linked: Boolean) {
        if (linked) {
            DebugLog.i("link", "Linked with a ${info.kind} by one tap")
            _linkedIn.value = info.name
        }
    }

    fun clearLinkedIn() { _linkedIn.value = "" }

    /** Accept (true) or Decline (false) on the dialog. */
    fun answer(aid: Long, yes: Boolean) {
        val (latch, box) = answers[aid] ?: return
        box[0] = yes
        latch.countDown()
    }

    // -- asking ----------------------------------------------------------------------------------------------------

    /** Asks [d] to link (one tap in the list); [outgoing] shows how it goes. */
    @Volatile private var askStop: java.util.concurrent.atomic.AtomicBoolean? = null

    fun ask(d: NearbyDevice) {
        val stop = java.util.concurrent.atomic.AtomicBoolean(false)
        synchronized(this) {
            if (_outgoing.value?.state == "waiting") return
            if (!link.on) { _outgoing.value = Outgoing(d.name, LinkAsk.OFF + "_here"); return }
            // 0.49.0: this device's link is full (Max linked devices): nobody is asked
            if (link.fullForJoin(d.id)) { _outgoing.value = Outgoing(d.name, LinkAsk.FULL + "_here", max = link.state.value.maxDevices); return }
            askStop = stop
            _outgoing.value = Outgoing(d.name, "waiting")
        }
        scope.launch(Dispatchers.IO) {
            var r = LinkAsk.ask(d, settings.nearbyId, home.displayName(), if (tv) NearbyInfo.KIND_TV else NearbyInfo.KIND_PHONE,
                link.offer(), { c -> _outgoing.update { it?.copy(check = c) } }, cancelled = { stop.get() })
            // 0.48.0 (security review #3): a device with linked devices never takes another group's key from an answer
            if (r.result == LinkAsk.OK && r.key != null && !link.canTake(r.key!!)) r = LinkAsk.Result(LinkAsk.BOTH)
            if (stop.get()) r = LinkAsk.Result(LinkAsk.CANCELLED)
            else if (r.result == LinkAsk.OK && r.key != null) link.adopt(r.key!!, d.id, d.name, d.kind, d.address)
            _outgoing.update { it?.copy(state = r.result) ?: Outgoing(d.name, r.result) }
        }
    }

    /** Close the dialog; while it still waits, the question is called off (0.48.0: nothing links afterwards). */
    fun closeOutgoing() {
        if (_outgoing.value?.state == "waiting") askStop?.set(true)
        _outgoing.value = null
    }

    /** Called after Rename: announce the new name and tell the linked devices (wired in AniBoxApp). */
    @Volatile var onRenamed: () -> Unit = {}

    fun renamed() = runCatching { onRenamed() }

    // -- the settings ----------------------------------------------------------------------------------------------

    /** What the Settings card shows about home (blocking: call off the main thread). */
    data class HomeState(val atHome: Boolean, val known: Boolean, val byRouter: Boolean)

    fun homeState(fresh: Boolean = false): HomeState {
        val ids = networkIds(fresh)
        return HomeState(HomeNet.isHome(ids, settings.linkHomeNets), ids.isNotEmpty(), ids.any { it.startsWith("router:") })
    }

    /**
     * Always accept and no home yet: the network this device is on now becomes home. [where] "everywhere" (0.48.0)
     * starts the 10-minute switch, "home" ends it. Blocking.
     */
    fun setAccept(accept: String? = null, where: String? = null) {
        accept?.let { settings.linkAccept = it; if (it == "ask") everywhereUntil = 0L }
        where?.let { everywhereUntil = if (it == "everywhere") System.currentTimeMillis() + EVERYWHERE_MS else 0L }
        if (settings.linkAcceptWhere == "everywhere") settings.linkAcceptWhere = "home" // saved by 0.46/0.47: no longer lasting
        if (settings.linkAccept == "always" && settings.linkHomeNets.isEmpty()) {
            val ids = networkIds(true)
            if (ids.isNotEmpty()) settings.linkHomeNets = HomeNet.addHome(ids, emptyList())
        }
    }

    /** The 10-minute "everywhere" switch (no network work, fine on the main thread). */
    fun setAcceptQuick(everywhere: Boolean) {
        everywhereUntil = if (everywhere) System.currentTimeMillis() + EVERYWHERE_MS else 0L
        if (everywhere) DebugLog.i("link", "Always accept everywhere for 10 minutes")
    }

    /** "This is my home" / "Not my home". Blocking. */
    fun markHome(on: Boolean) {
        HomeNet.clearCache()
        val ids = networkIds(true)
        if (ids.isEmpty()) return
        settings.linkHomeNets = if (on) HomeNet.addHome(ids, settings.linkHomeNets) else HomeNet.forget(ids, settings.linkHomeNets)
    }
}
