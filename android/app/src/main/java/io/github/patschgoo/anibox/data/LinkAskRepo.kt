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

    /** A question from another device waiting here. */
    data class Pending(val aid: Long, val info: LinkAsk.Info, val until: Long)

    /** This device asking another one: [state] "waiting", then a LinkAsk result. */
    data class Outgoing(val name: String, val state: String, val check: String = "")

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
            LinkAsk.Server(settings.nearbyId, ::decide, ::prompt, { o, n -> link.keyFor(o, n) }, ::done).also { server = it }
        } catch (e: Exception) {
            DebugLog.w("link", "No one-tap linking", e)
            null
        }
    }

    // -- answering -----------------------------------------------------------------------------------------------

    private fun networkIds(fresh: Boolean = false) = HomeNet.networkIds(home.ownAddress(), fresh = fresh)

    /** Is this device on a network marked as home? Blocking (a UPnP search, cached for a minute). */
    fun atHome(): Boolean = HomeNet.isHome(networkIds(), settings.linkHomeNets)

    private fun decide(info: LinkAsk.Info): Boolean? =
        LinkAsk.autoAccept(settings.linkAccept, settings.linkAcceptWhere, ::atHome).also {
            if (it == true) DebugLog.i("link", "A ${info.kind} asked to link and was accepted by itself (Always accept)")
        }

    private fun prompt(info: LinkAsk.Info): Boolean? {
        val latch = CountDownLatch(1)
        val box = arrayOf<Boolean?>(null)
        val aid = synchronized(this) { next++ }
        answers[aid] = latch to box
        _pending.value = _pending.value + Pending(aid, info, System.currentTimeMillis() + LinkAsk.ASK_MS)
        try {
            latch.await(LinkAsk.ASK_MS.toLong(), TimeUnit.MILLISECONDS)
            return box[0]
        } finally {
            answers.remove(aid)
            _pending.value = _pending.value.filter { it.aid != aid }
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
    fun ask(d: NearbyDevice) {
        if (_outgoing.value?.state == "waiting") return
        if (!link.on) { _outgoing.value = Outgoing(d.name, LinkAsk.OFF + "_here"); return }
        _outgoing.value = Outgoing(d.name, "waiting")
        scope.launch(Dispatchers.IO) {
            val r = LinkAsk.ask(d, settings.nearbyId, home.displayName(), if (tv) NearbyInfo.KIND_TV else NearbyInfo.KIND_PHONE,
                link.offer()) { c -> _outgoing.value = _outgoing.value?.copy(check = c) }
            if (r.result == LinkAsk.OK && r.key != null) link.adopt(r.key, d.id, d.name, d.kind, d.address)
            _outgoing.value = _outgoing.value?.copy(state = r.result) ?: Outgoing(d.name, r.result)
        }
    }

    fun closeOutgoing() {
        if (_outgoing.value?.state != "waiting") _outgoing.value = null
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

    /** Always accept, only at home, and no home yet: the network this device is on now becomes home. Blocking. */
    fun setAccept(accept: String? = null, where: String? = null) {
        accept?.let { settings.linkAccept = it }
        where?.let { settings.linkAcceptWhere = it }
        if (settings.linkAccept == "always" && settings.linkAcceptWhere == "home" && settings.linkHomeNets.isEmpty()) {
            val ids = networkIds(true)
            if (ids.isNotEmpty()) settings.linkHomeNets = HomeNet.addHome(ids, emptyList())
        }
    }

    /** "This is my home" / "Not my home". Blocking. */
    fun markHome(on: Boolean) {
        HomeNet.clearCache()
        val ids = networkIds(true)
        if (ids.isEmpty()) return
        settings.linkHomeNets = if (on) HomeNet.addHome(ids, settings.linkHomeNets) else HomeNet.forget(ids, settings.linkHomeNets)
    }
}
