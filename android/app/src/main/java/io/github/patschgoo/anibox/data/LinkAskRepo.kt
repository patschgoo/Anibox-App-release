package io.github.patschgoo.anibox.data

import android.content.Context
import android.content.pm.PackageManager
import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.net.HomeNet
import io.github.patschgoo.anibox.net.LinkAsk
import io.github.patschgoo.anibox.net.NearbyDevice
import io.github.patschgoo.anibox.net.NearbyInfo
import io.github.patschgoo.anibox.net.link.LinkCrypto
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
    /** 0.55.0 (map I55): link by Plex account. */
    private val plex: PlexLinkRepo? = null,
) {
    private val tv = context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)

    companion object {
        const val EVERYWHERE_MS = 600_000L
        /** 0.52.0: a merge ask answered "both": that device runs an older AniBox. */
        const val BOTH_OLD = "both_old"
        /** 0.52.0: this device's link has another device as key keeper: put the links together from there. */
        const val KEEPER_OTHER = "keeper_other"
    }

    /** 0.52.0: asker (nearby id) -> its old self's link id, to remove once it linked (the ticked box). */
    private val removeAfter = java.util.concurrent.ConcurrentHashMap<String, String>()

    /**
     * A question from another device waiting here. 0.52.0: [oldSelf] = a linked device that is probably the asker's old
     * self (same name and kind, not connected; "remove the old one" is ticked by default), [mine] = how many devices this
     * one is linked with (for a merge question).
     */
    data class Pending(val aid: Long, val info: LinkAsk.Info, val until: Long,
                       val oldSelf: io.github.patschgoo.anibox.net.link.LinkNode.Member? = null, val mine: Int = 0)

    /**
     * This device asking another one: [state] "waiting", then a LinkAsk result. 0.52.0: [merge] = this ask puts the two
     * links together; "both" after a merge ask = that device runs an older AniBox ([BOTH_OLD]); [keeper] = the key keeper
     * that has to do it ([KEEPER_OTHER]).
     */
    data class Outgoing(val name: String, val state: String, val check: String = "", val max: Int = 0,
                        val merge: Boolean = false, val keeper: String = "", val device: NearbyDevice? = null)

    private val _pending = MutableStateFlow<List<Pending>>(emptyList())
    val pending: StateFlow<List<Pending>> = _pending.asStateFlow()
    private val _outgoing = MutableStateFlow<Outgoing?>(null)
    val outgoing: StateFlow<Outgoing?> = _outgoing.asStateFlow()
    /** The name of a device that just linked by asking here (for a short note). */
    private val _linkedIn = MutableStateFlow("")
    val linkedIn: StateFlow<String> = _linkedIn.asStateFlow()
    /** 0.55.0: the device that just linked did so by itself (same Plex account). */
    private val _linkedInPlex = MutableStateFlow(false)
    val linkedInPlex: StateFlow<Boolean> = _linkedInPlex.asStateFlow()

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
            LinkAsk.Server(settings.nearbyId, ::decide, ::prompt, { o, n, w -> keyFor(o, n, w) }, ::done,
                mergeKey = { o, n, w -> keyFor(o, n, w, merge = true) },
                plexKey = { plex?.offer() }, viaPlex = { it in viaPlex }).also { server = it }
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

    /** 0.53.0: the devices asking now (nearby id -> what line 1 said), for Max linked devices' old-self rule. */
    private val asking = java.util.concurrent.ConcurrentHashMap<String, LinkAsk.Info>()
    /** 0.53.0: the ones accepted by Always accept (their old self is flagged in the list once linked). */
    private val autoAccepted = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    /** 0.55.0: askers accepted because their key is on this device's Plex account (proved in the question). */
    private val viaPlex = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private fun decide(info: LinkAsk.Info): Boolean? {
        asking[info.from] = info
        // 0.53.0 / PC 1.83.0: Always accept counts only on a device that already has a link key: a fresh install (no
        // link yet, perhaps with settings from somewhere else) always asks
        viaPlex.remove(info.from)
        // 0.55.0 (map I55): a device whose key is on this device's Plex account links by itself (also a fresh install)
        if (!info.merge && plex?.decide(info) == true && !link.fullForJoin(info.from)) {
            viaPlex += info.from
            DebugLog.i("link", "A ${info.kind} on your Plex account asked to link and was accepted by itself")
            return true
        }
        if (link.key() == null) return null
        // 0.60.0 (review A6): a device removed here or left behind is never accepted by itself: the person decides
        if (plex?.blocked(info) == true) return null
        val where = if (everywhereLeft() > 0) "everywhere" else "home"
        // 0.48.0 (security review #2): at home only for a device on this device's own home network (not Tailscale),
        // and only on a home known by its router (never by its /24 alone). 0.55.0: "Tailscale counts as home" takes a
        // Tailscale address too while this device is on Tailscale (it can't tell a device shared in from someone else)
        val near = HomeNet.sameNet(info.address, home.ownAddress())
        val ts = settings.linkTsHome && io.github.patschgoo.anibox.net.Reach.isTailscale(info.address) && NearbyInfo.tailscaleUp()
        return LinkAsk.autoAccept(settings.linkAccept, where) { ts || (near && HomeNet.isHome(networkIds(), settings.linkHomeNets, strong = true)) }.also {
            if (it == true) {
                autoAccepted += info.from
                DebugLog.i("link", "A ${info.kind} asked to link and was accepted by itself (Always accept)")
            }
        }
    }

    /** The key to hand over, with the asker's name and kind for the old-self rule (0.53.0). */
    private fun keyFor(offer: ByteArray?, count: Int, who: String, merge: Boolean = false): ByteArray? {
        val i = asking[who]
        return link.keyFor(offer, count, who, merge, i?.name.orEmpty(), i?.kind.orEmpty())
    }

    private fun prompt(info: LinkAsk.Info): Boolean? {
        val latch = CountDownLatch(1)
        val box = arrayOf<Boolean?>(null)
        val aid = synchronized(this) { next++ }
        answers[aid] = latch to box
        if (!running) return null
        // 0.52.0 (point 7): a linked device that is off with the same name and kind is probably its old self
        val newHex = io.github.patschgoo.anibox.net.link.LinkCrypto.hex(io.github.patschgoo.anibox.net.link.LinkCrypto.deviceId(info.from))
        val old = runCatching { link.oldSelves(info.name, info.kind, newHex).firstOrNull() }.getOrNull()
        val pend = Pending(aid, info, System.currentTimeMillis() + LinkAsk.ASK_MS, old, runCatching { link.memberCount() }.getOrDefault(0))
        _pending.update { it + pend } // 0.48.0: no lost updates
        try {
            latch.await(LinkAsk.ASK_MS.toLong(), TimeUnit.MILLISECONDS)
            return box[0]
        } finally {
            answers.remove(aid)
            _pending.update { l -> l.filter { it.aid != aid } }
        }
    }

    private fun done(info: LinkAsk.Info, linked: Boolean) {
        val old = removeAfter.remove(info.from)
        asking.remove(info.from)
        val auto = autoAccepted.remove(info.from)
        val byPlex = viaPlex.remove(info.from)
        if (linked && info.plexOk && info.pk.isNotEmpty()) {
            LinkCrypto.unhex(info.pk)?.let { plex?.remember(LinkCrypto.hex(LinkCrypto.deviceId(info.from)), io.github.patschgoo.anibox.net.PlexAccountLink.fingerprint(it)) }
        }
        if (linked && !auto && !byPlex) { // 0.60.0 (review A6): accepted by hand: it may link by itself again
            val fp = LinkCrypto.unhex(info.pk)?.takeIf { it.size == 32 }?.let { io.github.patschgoo.anibox.net.PlexAccountLink.fingerprint(it) }.orEmpty()
            plex?.unblock(LinkCrypto.hex(LinkCrypto.deviceId(info.from)), fp)
        }
        if (linked) {
            DebugLog.i("link", "Linked with a ${info.kind} by one tap" + if (info.merge) " (two links put together)" else "")
            _linkedIn.value = info.name
            _linkedInPlex.value = byPlex
            if (old != null) link.removeOldSelf(old, info.from)
            // 0.53.0: accepted by itself with an old self listed: the list flags it ("Old …? Remove it")
            else if (auto) link.flagTwins(info.name, info.kind)
        }
    }

    fun clearLinkedIn() { _linkedIn.value = ""; _linkedInPlex.value = false }

    /**
     * Accept (true) or Decline (false) on the dialog. 0.52.0: [removeOld] = the ticked "This is your old …: remove the
     * old one" (removed with the usual Remove once the new one linked).
     */
    fun answer(aid: Long, yes: Boolean, removeOld: Boolean = false) {
        val p = _pending.value.firstOrNull { it.aid == aid }
        if (yes && removeOld && p?.oldSelf != null) removeAfter[p.info.from] = p.oldSelf.id else p?.let { removeAfter.remove(it.info.from) }
        val (latch, box) = answers[aid] ?: return
        box[0] = yes
        latch.countDown()
    }

    // -- asking ----------------------------------------------------------------------------------------------------

    /** Asks [d] to link (one tap in the list); [outgoing] shows how it goes. */
    @Volatile private var askStop: java.util.concurrent.atomic.AtomicBoolean? = null

    /** 0.90.0: every answer heard on the Wi-Fi (Nearby.candidates, wired in AniBoxApp): one device can have two addresses. */
    @Volatile var heard: () -> List<NearbyDevice> = { emptyList() }

    fun ask(first: NearbyDevice, merge: Boolean = false) {
        val stop = java.util.concurrent.atomic.AtomicBoolean(false)
        synchronized(this) {
            if (_outgoing.value?.state == "waiting") return
            if (!link.on) { _outgoing.value = Outgoing(first.name, LinkAsk.OFF + "_here", device = first); return }
            // 0.49.0: this device's link is full (Max linked devices): nobody is asked
            if (!merge && link.fullForJoin(first.id)) { _outgoing.value = Outgoing(first.name, LinkAsk.FULL + "_here", max = link.state.value.maxDevices, device = first); return }
            // 0.52.0: with another device as key keeper, the links are put together from there (asked before asking)
            if (merge) link.otherKeeper()?.let { k -> _outgoing.value = Outgoing(first.name, KEEPER_OTHER, merge = true, keeper = k, device = first); return }
            askStop = stop
            _outgoing.value = Outgoing(first.name, "waiting", merge = merge, device = first)
        }
        scope.launch(Dispatchers.IO) {
            val d = LinkAsk.answering(first, runCatching { heard() }.getOrDefault(emptyList()))
            val px = plex?.offer()?.let { k -> LinkAsk.Plex(k, { fp -> plex.listed(fp) }) }
            var r = LinkAsk.ask(d, settings.nearbyId, home.displayName(), if (tv) NearbyInfo.KIND_TV else NearbyInfo.KIND_PHONE,
                link.offer(), { c -> _outgoing.update { it?.copy(check = c) } }, cancelled = { stop.get() }, merge = merge, plex = px)
            // 0.48.0 (security review #3): a device with linked devices never takes another group's key from an answer
            // (0.52.0: unless it asked to put the two links together)
            if (r.result == LinkAsk.OK && r.key != null && !link.canTake(r.key!!, merge)) r = LinkAsk.Result(LinkAsk.BOTH)
            if (merge && r.result == LinkAsk.BOTH) r = LinkAsk.Result(BOTH_OLD) // an older AniBox there ignored "merge"
            if (stop.get()) r = LinkAsk.Result(LinkAsk.CANCELLED)
            else if (r.result == LinkAsk.OK && r.key != null) {
                link.adopt(r.key!!, d.id, d.name, d.kind, d.address)
                plex?.unblock(LinkCrypto.hex(LinkCrypto.deviceId(d.id)), d.plexFp) // 0.60.0 (review A6): linked by hand
                if (r.plexFp.isNotEmpty()) plex?.remember(LinkCrypto.hex(LinkCrypto.deviceId(d.id)), r.plexFp)
            }
            _outgoing.update { it?.copy(state = r.result) ?: Outgoing(d.name, r.result, merge = merge, device = d) }
        }
    }

    /**
     * 0.55.0 (map I55): asks [d] by itself because its key is on this device's Plex account (no dialog, nobody asked).
     * Blocking. A key is only taken when [d] proved its key is on the account too.
     */
    fun autoAsk(d: NearbyDevice): String {
        val p = plex ?: return LinkAsk.UNREACHABLE
        val k = p.offer() ?: return LinkAsk.UNREACHABLE
        if (_outgoing.value?.state == "waiting") return LinkAsk.BUSY
        var r = LinkAsk.ask(d, settings.nearbyId, home.displayName(), if (tv) NearbyInfo.KIND_TV else NearbyInfo.KIND_PHONE,
            link.offer(), plex = LinkAsk.Plex(k, { fp -> p.listed(fp) }, auto = true))
        if (r.result == LinkAsk.OK && r.key != null && !link.canTake(r.key!!)) r = LinkAsk.Result(LinkAsk.BOTH)
        if (r.result == LinkAsk.OK && r.key != null && r.plexFp.isNotEmpty()) {
            link.adopt(r.key!!, d.id, d.name, d.kind, d.address)
            p.remember(LinkCrypto.hex(LinkCrypto.deviceId(d.id)), r.plexFp)
            DebugLog.i("link", "Linked with a ${d.kind} by itself (same Plex account)")
            _linkedIn.value = d.name
            _linkedInPlex.value = true
        }
        return r.result
    }

    /** 0.52.0 (map I51): "Put the two links together" after a "both" answer: asks the same device again with merge. */
    fun mergeAgain() {
        val o = _outgoing.value ?: return
        val d = o.device ?: return
        if (o.state != LinkAsk.BOTH) return
        _outgoing.value = null
        ask(d, merge = true)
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
