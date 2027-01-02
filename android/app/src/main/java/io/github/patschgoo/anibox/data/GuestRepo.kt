package io.github.patschgoo.anibox.data

import io.github.patschgoo.anibox.sync.SharedWith
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.edit
import io.github.patschgoo.anibox.BuildConfig
import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.net.LocalDrives
import io.github.patschgoo.anibox.net.MiniHttp
import io.github.patschgoo.anibox.net.Secrets
import io.github.patschgoo.anibox.net.ShareAccess
import io.github.patschgoo.anibox.net.Use
import io.github.patschgoo.anibox.net.link.GuestLink
import io.github.patschgoo.anibox.net.link.GuestServer
import io.github.patschgoo.anibox.net.link.LinkCrypto
import io.github.patschgoo.anibox.net.link.LinkNode
import io.github.patschgoo.anibox.net.link.LinkRemote
import io.github.patschgoo.anibox.stream.MediaSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** One share this device gives out: the friend's device, what it sees, asked (waiting for Accept) or ok. */
data class GuestOut(val id: String, val name: String, val libs: List<String>, val state: String, val made: Long, val connected: Boolean,
                    /** 0.60.0 (D10): when the friend's device was last connected (Unix s, 0 = never), the end date (0 = never). */
                    val lastSeen: Long = 0L, val ends: Long = 0L, val ended: Boolean = false)

/** One share a friend gave this device. */
data class GuestIn(val id: String, val name: String, val connected: Boolean, val accepted: Boolean, val shows: Int, val fetched: Boolean)

data class GuestState(
    val out: List<GuestOut> = emptyList(),
    val inn: List<GuestIn> = emptyList(),
    /** The code shown now (spaced), the minutes left and the libraries it shares; or the name of the device that just joined. */
    val code: String = "",
    val left: Int = 0,
    val inviteLibs: List<String> = emptyList(),
    val joined: String = "",
    /** looking, ok, notfound, unreachable, cancelled, code (or ""), and the device's name. */
    val joining: String = "",
    val joiningName: String = "",
    val libraries: List<String> = emptyList(),
    val syncReady: Boolean = false,
    /** 0.60.0 (review B3): AniBox Link is off, so nothing is shared or reached. */
    val linkOff: Boolean = false,
)

/** A friend's shared shows as the shelf screen shows them. */
data class GuestShelf(val id: String, val name: String, val reached: Boolean, val waiting: Boolean, val shows: List<GuestShow>)
data class GuestShow(val id: String, val title: String, val library: String, val year: String, val description: String, val poster: String,
                     val episodes: List<GuestEpisode>)
data class GuestEpisode(val key: String, val own: String, val label: String, val title: String, val watched: Boolean, val position: Double,
                        val duration: Double, val subFiles: List<String>)

/**
 * Shared links on the phone and the Shield (0.59.0 / PC 1.89.0, map I57; PC routes_guest.py): share this device with ONE
 * friend's device (only the libraries ticked, a code for 10 minutes, Accept), and watch what friends share here.
 * Kept encrypted with the Keystore in prefs "guest" (`out`, `in`); a friend's list in `files/guest/<id>.json`, their
 * posters next to it; watched marks of shared episodes stay here (`files/guest/progress.json`).
 *
 * 0.60.0 (review fixes): the links follow the AniBox Link switch ([linkOn], B3); a share given out runs only while it is
 * accepted and not ended (D10: `ends`), and answers only the device it accepted (`pin`, B15); a friend's share here runs
 * only while it's used and stops after [IN_IDLE_MS]; the guest document is made once per change (B1); answers from a
 * friend's device are read with a size limit (B2).
 */
class GuestRepo(
    private val app: Context,
    private val settings: AppSettings,
    private val sync: SyncRepository,
    private val home: HomeBase,
    private val shares: ShareAccess,
    private val scope: CoroutineScope,
) {
    private val prefs = app.getSharedPreferences("guest", Context.MODE_PRIVATE)
    private val dir = File(app.filesDir, "guest")
    private val tv = app.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
    private val kind get() = if (tv) "tv" else "phone"
    private val nodes = ConcurrentHashMap<String, LinkNode>()
    private val docs = ConcurrentHashMap<String, JSONObject>()
    private val lock = Any()
    @Volatile private var server: GuestServer? = null
    @Volatile private var host: LinkRemote.Host? = null
    @Volatile private var hostLibs: List<String> = emptyList()
    @Volatile private var joining = "" to ""
    private var joinStop = AtomicBoolean(false)
    private val _state = MutableStateFlow(GuestState())
    val state: StateFlow<GuestState> = _state.asStateFlow()

    /** 0.60.0 (review B3): AniBox Link's switch (AniBoxApp wires it); off = no share is served or started. */
    @Volatile var linkOn: () -> Boolean = { true }
    /** When a friend's share here was last used (share id → ms): idle ones stop. */
    private val lastUse = ConcurrentHashMap<String, Long>()
    /** The guest document per share given out, with what it was made from (review B1). */
    private val made = ConcurrentHashMap<String, Pair<String, JSONObject>>()
    private val sweeping = AtomicBoolean(false)

    /** Tests: a fake meeting point and loopback. */
    @Volatile var nodeBind: InetAddress? = null
    @Volatile var nodeDht: io.github.patschgoo.anibox.net.link.LinkDht? = null

    // -- saved shares ---------------------------------------------------------------------------------------------
    private fun list(which: String): MutableList<JSONObject> {
        val raw = prefs.getString(which, "").orEmpty()
        val text = if (raw.isEmpty()) "[]" else runCatching { Secrets.decrypt(raw) }.getOrDefault("[]")
        val a = runCatching { JSONArray(text) }.getOrDefault(JSONArray())
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
            .filter { LinkCrypto.unhex(it.optString("s"))?.size == 32 }.toMutableList()
    }

    private fun save(which: String, rows: List<JSONObject>) {
        prefs.edit(commit = true) { putString(which, Secrets.encrypt(JSONArray(rows).toString())) }
    }

    private fun sidOf(row: JSONObject) = GuestLink.shareId(LinkCrypto.unhex(row.optString("s"))!!)
    private fun find(which: String, sid: String) = list(which).firstOrNull { sidOf(it) == sid }

    private fun update(which: String, sid: String, change: (JSONObject) -> Unit): Boolean = synchronized(lock) {
        val rows = list(which)
        val hit = rows.firstOrNull { sidOf(it) == sid } ?: return false
        change(hit)
        save(which, rows)
        true
    }

    private fun libsOf(row: JSONObject): List<String> = row.optJSONArray("libs")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()

    private fun now() = System.currentTimeMillis() / 1000

    /** 0.60.0 (D10): the share's end date has passed. */
    private fun ended(row: JSONObject): Boolean = Share.ended(row.optLong("ends", 0L), now())

    /** The device ids a share given out answers (B15), empty until the first one after Accept. */
    private fun pinOf(row: JSONObject): List<String> = row.optJSONArray("pin")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()

    /** When the friend's device was last connected (Unix s), from its link's members list. */
    private fun lastSeenOf(row: JSONObject, node: LinkNode?): Long {
        val m = row.optJSONObject("members")
        val saved = m?.keys()?.asSequence()?.maxOfOrNull { m.optJSONObject(it)?.optLong("ls", 0L) ?: 0L } ?: 0L
        val live = node?.members()?.maxOfOrNull { it.lastSeen } ?: 0L
        return maxOf(saved, live, row.optLong("seen", 0L))
    }

    // -- the links --------------------------------------------------------------------------------------------------
    /**
     * Starts the links of the shares given out that are accepted and not ended (the app starting), when AniBox Link is
     * on. A friend's share here starts only when it's used ([wake], [shelf], playing).
     */
    fun start() {
        scope.launch(Dispatchers.IO) {
            if (linkOn()) list("out").filter { it.optString("state") == "ok" && !ended(it) }.forEach { startNode("out", it) }
            publish()
        }
        if (sweeping.compareAndSet(false, true)) scope.launch(Dispatchers.IO) {
            while (true) {
                kotlinx.coroutines.delay(60_000)
                runCatching { sweep() }
            }
        }
    }

    /** 0.60.0 (review B3): AniBox Link was switched on or off. */
    fun linkSwitched() {
        scope.launch(Dispatchers.IO) {
            if (!linkOn()) {
                stopAll()
                joinStop.set(true)
                DebugLog.i("guest", "AniBox Link is off: shared links stopped")
            } else start()
            publish()
        }
    }

    /** Stops friends' shares that weren't used for a while and shares given out that ended (every minute). */
    private fun sweep() {
        val t = System.currentTimeMillis()
        if (!linkOn()) { if (nodes.isNotEmpty() || host != null) stopAll(); return }
        val inIds = list("in").map { sidOf(it) }.toSet()
        for (sid in nodes.keys.toList()) {
            if (sid in inIds && t - (lastUse[sid] ?: 0L) > IN_IDLE_MS) { stopNode(sid); DebugLog.i("guest", "A friend's share wasn't used for a while: its link stopped") }
        }
        for (row in list("out")) {
            val sid = sidOf(row)
            if (ended(row) && nodes.containsKey(sid)) { stopNode(sid); made.remove(sid); DebugLog.i("guest", "A shared link reached its end date") }
        }
    }

    /** A friend's share here is in use (the card is open, a shelf, an episode playing): its link runs. */
    fun touch(sid: String) {
        if (!linkOn()) return
        val row = find("in", sid) ?: return
        lastUse[sid] = System.currentTimeMillis()
        startNode("in", row)
    }

    /** The card is open: friends' shares here are started so it can say whether they're reached. */
    fun wake() {
        if (!linkOn()) return
        list("in").forEach { touch(sidOf(it)) }
    }

    /** Whether device [peer] may open [target] on a share given out (accepted, not ended, the accepted device). */
    private fun allowOut(sid: String, peer: String, target: String): Boolean {
        if (target != GuestLink.TARGET || !linkOn()) return false
        synchronized(lock) {
            val rows = list("out")
            val row = rows.firstOrNull { sidOf(it) == sid } ?: return false
            if (row.optString("state") != "ok" || ended(row)) return false
            val pin = pinOf(row)
            if (pin.isEmpty()) { // the first device after Accept (shares from 0.59 too): from now on only this one
                row.put("pin", JSONArray(listOf(peer)))
                save("out", rows)
                DebugLog.i("guest", "A shared link now answers only the device it accepted")
                return true
            }
            if (peer !in pin) { DebugLog.i("guest", "A shared link refused a device it didn't accept"); return false }
            return true
        }
    }

    private fun startNode(which: String, row: JSONObject) {
        val s = LinkCrypto.unhex(row.optString("s")) ?: return
        val sid = GuestLink.shareId(s)
        if (!linkOn()) return
        if (nodes.containsKey(sid)) return
        val out = which == "out"
        fun ok() = find("out", sid)?.let { it.optString("state") == "ok" && !ended(it) } == true
        try {
            val node = LinkNode(s, "guest-$sid-${settings.nearbyId}", home.displayName(), kind, BuildConfig.VERSION_NAME,
                targets = { t -> if (out && t == GuestLink.TARGET && ok()) InetSocketAddress(io.github.patschgoo.anibox.net.Loopback.V4, server().port) else null },
                offersFn = { if (out && ok()) listOf(GuestLink.TARGET) else emptyList() },
                onMembers = { m -> update(which, sid) { it.put("members", m) } },
                members = row.optJSONObject("members") ?: JSONObject(),
                port = 0, bind = nodeBind, relay = false, dht = nodeDht, lanBroadcast = nodeBind == null, ipv6 = nodeBind == null,
                allowStream = { peer, t -> out && allowOut(sid, peer, t) })
            if (nodes.putIfAbsent(sid, node) != null) return
            node.meetSoon(600)
            node.start()
        } catch (e: Exception) {
            DebugLog.w("guest", "A shared link couldn't start", e)
        }
    }

    private fun stopNode(sid: String) {
        nodes.remove(sid)?.let { runCatching { it.stop() } }
    }

    /** Everything stops (Reset). */
    fun stopAll() {
        nodes.keys.toList().forEach { stopNode(it) }
        host?.close()
        host = null
        server?.stop()
        server = null
    }

    // -- this device shares -----------------------------------------------------------------------------------------
    private fun server(): GuestServer = synchronized(lock) {
        server ?: GuestServer({ k -> shareFor(k) }, { DebugLog.i("guest", it) }).also { it.start(); server = it }
    }

    private fun libraryJson(): JSONObject? {
        val f = File(sync.ownDir() ?: return null, "library.json")
        return runCatching { JSONObject(f.readText()) }.getOrNull()
    }

    /**
     * The libraries this device can share (from its own library.json). 0.68.0 ("Shared with"): one of this device's
     * own libraries only when it is set to "My devices + friends". 0.72.0 (gap review G4): another device's library
     * only when that device set it to "My devices + friends" too (`"friends": true` in library.json); before, any of
     * them could be given to a friend from here.
     */
    fun libraries(): List<String> {
        friendsOnce()
        val own = settings.homePicks.map { it.name }.toSet()
        val levels = settings.sharedWith
        val json = libraryJson()
        val theirs = SharedWith.friendsLibraries(json)
        return json?.optJSONArray("libraries")?.let { a ->
            (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("name")?.takeIf { n -> n.isNotEmpty() } }
        }.orEmpty().filter { if (it in own) SharedWith.level(levels, it) == SharedWith.FRIENDS else it in theirs }
    }

    /** 0.68.0: once after the update, this device's libraries a friend already gets start at "My devices + friends". */
    private fun friendsOnce() {
        if (prefs.getBoolean("shared_with_friends", false)) return
        val own = settings.homePicks.map { it.name }.toSet()
        val given = list("out").flatMap { libsOf(it) }.filter { it in own }.toSet()
        if (given.isNotEmpty()) settings.sharedWith = settings.sharedWith + given.associateWith { SharedWith.FRIENDS }
        prefs.edit().putBoolean("shared_with_friends", true).apply()
    }

    private fun shareFor(k: String): Triple<JSONObject, (String, String) -> Pair<MediaSource, String>?, (String) -> File?>? {
        if (!linkOn()) return null
        val row = list("out").firstOrNull { it.optString("state") == "ok" && !ended(it) && GuestLink.filesKey(LinkCrypto.unhex(it.optString("s"))!!) == k } ?: return null
        val doc = docFor(row)
        return Triple(doc, { key, sub -> fileFor(key, sub) }, { name -> GuestLink.posterFile(sync.ownDir(), name) })
    }

    /** The guest document of a share given out, made again only when library.json or the share changed (review B1). */
    private fun docFor(row: JSONObject): JSONObject {
        val sid = sidOf(row)
        val f = sync.ownDir()?.let { File(it, "library.json") }
        val stamp = listOf(f?.lastModified() ?: 0L, f?.length() ?: 0L, libsOf(row).joinToString("\u0000"), home.displayName(), kind, settings.sharedWith.toString()).joinToString("|")
        made[sid]?.takeIf { it.first == stamp }?.let { return it.second }
        val doc = Share.limit(GuestLink.guestDoc(libraryJson(), libsOf(row).filter { it in libraries() }, home.displayName(), kind), GuestLink.MAX_DOC)
        made[sid] = stamp to doc
        return doc
    }

    /** Any episode file this device can open (its own drives or a share): the friend can't reach them themselves. */
    private fun fileFor(key: String, sub: String): Pair<MediaSource, String>? {
        // 0.60.0 (review A1): a subtitle name is one plain file name next to the episode, nothing else
        if (sub.isNotEmpty() && (sub.contains('/') || sub.contains('\\') || sub.contains(".."))) return null
        val lib = sync.library.value ?: return null
        val (show, i) = lib.episode(key) ?: return null
        val e = show.episodes.getOrNull(i) ?: return null
        val share = lib.share(e.share) ?: return null
        val cut = maxOf(e.path.lastIndexOf('/'), e.path.lastIndexOf('\\'))
        val path = if (sub.isEmpty()) e.path else if (cut < 0) sub else e.path.substring(0, cut + 1) + sub
        val name = path.substring(maxOf(path.lastIndexOf('/'), path.lastIndexOf('\\')) + 1)
        LocalDrives.file(share.share, path)?.let { f ->
            return object : MediaSource {
                override val length: Long = f.length()
                override fun open(offset: Long) = java.io.FileInputStream(f).also { it.skip(offset) }
            } to name
        }
        return try {
            val c = shares.connection(share.host, share.share, sync.hints(share.host, share.address, share.tailscale), Use.PLAYER)
            c.mediaSource(path, c.size(path)) to name
        } catch (e: IOException) {
            DebugLog.w("guest", "A shared episode couldn't be opened", e)
            null
        }
    }

    /**
     * Share this device: a code for 10 minutes for one device. [days] (risk check R8, 0.77.0): the share ends that
     * many days after Accept (0 = never; the screen starts at [Share.DEFAULT_DAYS]).
     */
    fun invite(libs: List<String>, days: Int = Share.DEFAULT_DAYS): String? {
        if (!linkOn()) return "link"
        val pick = GuestLink.cleanLibs(libs).filter { it in libraries() }
        if (pick.isEmpty()) return "libs"
        if (list("out").size >= GuestLink.MAX_SHARES) return "full"
        host?.close()
        val s = LinkCrypto.random(32)
        return try {
            host = LinkRemote.Host(home.displayName(), kind, BuildConfig.VERSION_NAME, linkKey = { _, _, _ -> s },
                onDone = { name -> joined(s, pick, name, days) }, bind = nodeBind, dht = nodeDht, ipv6 = nodeBind == null,
                openPort = nodeBind == null, codeKind = LinkRemote.KIND_GUEST)
            hostLibs = pick
            publish()
            null
        } catch (e: Exception) {
            DebugLog.w("guest", "Sharing couldn't start", e)
            "start"
        }
    }

    fun stopInvite() {
        host?.close()
        host = null
        publish()
    }

    private fun joined(s: ByteArray, libs: List<String>, name: String, days: Int = 0) {
        val row = JSONObject().put("s", LinkCrypto.hex(s)).put("libs", JSONArray(libs)).put("name", name.ifEmpty { "A device" }.take(60))
            .put("state", "asked").put("made", System.currentTimeMillis() / 1000)
        if (days > 0) row.put("days", days) // counted from Accept, like the PC
        synchronized(lock) { save("out", list("out") + row) }
        DebugLog.i("guest", "Shared link: ${row.optString("name")} joined, waiting for Accept")
        startNode("out", row)
        publish()
    }

    fun answer(sid: String, yes: Boolean) {
        if (!yes) return remove(sid)
        // B15: the device(s) its link knows now are the ones it answers (else the first one after this); read before
        // taking the list's lock (the link calls back into it while holding its own)
        val ids = nodes[sid]?.members()?.map { it.id }.orEmpty()
        update("out", sid) { row ->
            if (row.optString("state") != "ok" && row.optInt("days", 0) > 0) row.put("ends", Share.endsFor(row.optInt("days"), now()))
            row.put("state", "ok")
            if (ids.isNotEmpty() && pinOf(row).isEmpty()) row.put("pin", JSONArray(ids))
        }
        find("out", sid)?.let { startNode("out", it) }
        nodes[sid]?.infoNow()
        publish()
    }

    /**
     * What the friend sees, and (0.60.0, D10) for how long: [days] 0 = no end, 7/30/90 = that many days from now,
     * -1 = keep the end date as it is.
     */
    fun change(sid: String, libs: List<String>, days: Int = -1): Boolean {
        val pick = GuestLink.cleanLibs(libs).filter { it in libraries() }
        if (pick.isEmpty()) return false
        update("out", sid) { row ->
            row.put("libs", JSONArray(pick))
            if (days >= 0) row.put("ends", Share.endsFor(days, now()))
        }
        made.remove(sid)
        find("out", sid)?.takeIf { it.optString("state") == "ok" && !ended(it) }?.let { startNode("out", it); nodes[sid]?.infoNow() }
        if (find("out", sid)?.let { ended(it) } == true) stopNode(sid)
        publish()
        return true
    }

    /** Stop sharing with that device at once: its link stops here and its key is forgotten. */
    fun remove(sid: String) {
        synchronized(lock) { save("out", list("out").filter { sidOf(it) != sid }) }
        stopNode(sid)
        made.remove(sid)
        publish()
    }

    // -- friends share with this device -----------------------------------------------------------------------------
    fun join(typed: String) {
        if (!linkOn()) { joining = "link" to ""; publish(); return }
        if (LinkRemote.normalize(typed).isEmpty()) { joining = "code" to ""; publish(); return }
        if (joining.first == "looking") return
        val stop = AtomicBoolean(false)
        joinStop = stop
        joining = "looking" to ""
        publish()
        scope.launch(Dispatchers.IO) {
            val r = try {
                LinkRemote.join(typed, home.displayName(), kind, BuildConfig.VERSION_NAME, cancelled = { stop.get() },
                    bind = nodeBind, dht = nodeDht, ipv6 = nodeBind == null, offerOwn = false, codeKind = LinkRemote.KIND_GUEST)
            } catch (e: Exception) {
                DebugLog.w("guest", "Joining a shared link", e)
                LinkRemote.JoinResult(LinkRemote.UNREACHABLE)
            }
            val g = r.key
            val res = when {
                stop.get() -> "cancelled"
                r.result == LinkRemote.OK && g != null && g.size == 32 -> {
                    val row = JSONObject().put("s", LinkCrypto.hex(g)).put("name", r.name.ifEmpty { "A device" }.take(60))
                        .put("made", System.currentTimeMillis() / 1000)
                    synchronized(lock) { save("in", list("in").filter { it.optString("s") != row.optString("s") } + row) }
                    lastUse[GuestLink.shareId(g)] = System.currentTimeMillis()
                    startNode("in", row)
                    "ok"
                }
                r.result == LinkRemote.NOT_FOUND -> "notfound"
                r.result == LinkRemote.CODE -> "code"
                else -> "unreachable"
            }
            joining = res to r.name
            publish()
        }
    }

    fun cancelJoin() { joinStop.set(true) }

    /** Take a friend's share off this device. */
    fun forget(sid: String) {
        synchronized(lock) { save("in", list("in").filter { sidOf(it) != sid }) }
        stopNode(sid)
        lastUse.remove(sid)
        docs.remove(sid)
        File(dir, "$sid.json").delete()
        File(dir, sid).deleteRecursively()
        progress.forgetShare(sid)
        publish()
    }

    /** (local port through the share's link, files key), or null. */
    fun port(sid: String): Pair<Int, String>? {
        touch(sid)
        val node = nodes[sid] ?: return null
        val row = find("in", sid) ?: return null
        val peer = (node.offering(GuestLink.TARGET) + node.knownOffering(GuestLink.TARGET)).firstOrNull()
            ?: node.members().firstOrNull()?.let { m -> return node.forward(m.id, GuestLink.TARGET) to GuestLink.filesKey(LinkCrypto.unhex(row.optString("s"))!!) }
            ?: return null
        return node.forward(peer.hexId, GuestLink.TARGET) to GuestLink.filesKey(LinkCrypto.unhex(row.optString("s"))!!)
    }

    private fun doc(sid: String): JSONObject? = docs[sid] ?: runCatching {
        GuestLink.cleanDoc(JSONObject(File(dir, "$sid.json").readText()))
    }.getOrNull()?.also { docs[sid] = it }

    /** Reads the friend's list again through the link: null when it worked, else "waiting" or "off". Blocking. */
    private fun refresh(sid: String): String? {
        val node = nodes[sid] ?: return "off"
        if (node.offering(GuestLink.TARGET).isEmpty()) return if (node.members().any { it.connected }) "waiting" else "off"
        val (port, k) = port(sid) ?: return "off"
        return try {
            val text = MiniHttp.get(GuestLink.docUrl(port, k), timeoutMs = 25_000, readMs = 30_000).use { r ->
                if (r.code != 200) throw IOException("HTTP ${r.code}")
                String(GuestLink.readLimited(r.body, GuestLink.MAX_DOC), Charsets.UTF_8) // review B2: never more than that in memory
            }
            val d = GuestLink.cleanDoc(JSONObject(text)) ?: return "off"
            docs[sid] = d
            dir.mkdirs()
            File(dir, "$sid.json").writeText(d.toString())
            null
        } catch (e: Exception) {
            DebugLog.i("guest", "A friend's shared list couldn't be read: ${e.message}")
            "off"
        }
    }

    /** A friend's shelf (blocking: reads their list again when their device is reached). */
    fun shelf(sid: String): GuestShelf? {
        val row = find("in", sid) ?: return null
        touch(sid)
        // a link just started needs a moment to meet the friend's device
        nodes[sid]?.let { n -> var w = 0; while (w < 6 && n.offering(GuestLink.TARGET).isEmpty() && n.members().none { it.connected }) { Thread.sleep(500); w++ } }
        val why = refresh(sid)
        val d = doc(sid)
        val prog = progress.all()
        val shows = ArrayList<GuestShow>()
        val a = d?.optJSONArray("shows") ?: JSONArray()
        for (i in 0 until a.length()) {
            val sh = a.optJSONObject(i) ?: continue
            val es = sh.optJSONArray("episodes") ?: JSONArray()
            val eps = (0 until es.length()).mapNotNull { es.optJSONObject(it) }.map { e ->
                val key = GuestLink.guestKey(sid, e.optString("key"))
                val p = prog[key]
                val num = e.optDouble("number", Double.NaN)
                val label = e.optString("label").ifEmpty { if (!num.isNaN()) "Episode " + (if (num % 1.0 == 0.0) num.toLong().toString() else num.toString()) else e.optString("file") }
                GuestEpisode(key, e.optString("key"), label, e.optString("title"), p?.optBoolean("watched") == true,
                    p?.optDouble("position", 0.0) ?: 0.0, e.optDouble("duration", p?.optDouble("duration", 0.0) ?: 0.0).takeIf { !it.isNaN() } ?: 0.0,
                    e.optJSONArray("subFiles")?.let { s -> (0 until s.length()).map { s.optString(it) } }.orEmpty())
            }
            val year = sh.opt("year")?.toString()?.takeIf { it != "null" }.orEmpty()
            shows += GuestShow("${GuestLink.PREFIX}$sid:${sh.optString("id")}", sh.optString("title"), sh.optString("library"), year,
                sh.optString("description"), sh.optString("poster"), eps)
        }
        return GuestShelf(sid, row.optString("name").ifEmpty { d?.optString("name").orEmpty() }, why == null, why == "waiting", shows)
    }

    /** A shared show's poster, kept here once fetched through the link (blocking). */
    fun posterFile(sid: String, name: String): File? {
        if (!GuestLink.posterOk(name)) return null // review A1: one plain file name only
        val d = doc(sid) ?: return null
        val a = d.optJSONArray("shows") ?: return null
        if ((0 until a.length()).none { a.optJSONObject(it)?.optString("poster") == name }) return null
        val f = File(File(dir, sid), name)
        if (f.isFile) return f
        val (port, k) = port(sid) ?: return null
        return try {
            MiniHttp.get(GuestLink.posterUrl(port, k, name), timeoutMs = 20_000, readMs = 20_000).use { r ->
                if (r.code != 200) return null
                val b = GuestLink.readLimited(r.body, GuestLink.MAX_POSTER) // review B2: at most 5 MB
                f.parentFile?.mkdirs()
                val tmp = File(f.path + ".part")
                tmp.writeBytes(b)
                if (!tmp.renameTo(f)) { tmp.delete(); return null }
            }
            f
        } catch (_: Exception) {
            null
        }
    }

    /** The episode's address through the share's link and its subtitle files' addresses, or null. */
    fun urls(sid: String, e: GuestEpisode): Pair<String, List<String>>? {
        val (port, k) = port(sid) ?: return null
        return GuestLink.fileUrl(port, k, e.own) to e.subFiles.take(20).map { GuestLink.fileUrl(port, k, e.own, it) }
    }

    // -- watched marks of shared episodes stay on this device -------------------------------------------------------
    val progress = Progress(File(dir, "progress.json"))

    class Progress(private val file: File) {
        private val rows: JSONObject = runCatching { JSONObject(file.readText()) }.getOrDefault(JSONObject())

        @Synchronized
        fun all(): Map<String, JSONObject> = rows.keys().asSequence().mapNotNull { k -> rows.optJSONObject(k)?.let { k to it } }.toMap()

        @Synchronized
        fun save(key: String, position: Double, duration: Double, watched: Boolean) {
            val old = rows.optJSONObject(key)
            rows.put(key, JSONObject().put("position", position).put("duration", if (duration > 0) duration else old?.optDouble("duration", 0.0) ?: 0.0)
                .put("watched", watched || old?.optBoolean("watched") == true).put("updated", System.currentTimeMillis() / 1000))
            write()
        }

        @Synchronized
        fun forgetShare(sid: String) {
            rows.keys().asSequence().toList().filter { it.startsWith("${GuestLink.PREFIX}$sid:") }.forEach { rows.remove(it) }
            write()
        }

        private fun write() {
            try {
                file.parentFile?.mkdirs()
                val tmp = File(file.path + ".tmp")
                tmp.writeText(rows.toString())
                if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
            } catch (e: IOException) {
                DebugLog.w("guest", "Shared episodes' progress couldn't be saved", e)
            }
        }
    }

    // -- the card ---------------------------------------------------------------------------------------------------
    /** Reads everything the card shows (the UI calls it every few seconds while it's open). */
    fun publish() {
        val outRows = list("out").map { x ->
            val sid = sidOf(x)
            val n = nodes[sid]
            GuestOut(sid, x.optString("name"), libsOf(x), x.optString("state", "asked"), x.optLong("made"),
                n?.members()?.any { it.connected } == true, lastSeenOf(x, n), x.optLong("ends", 0L), ended(x))
        }
        val inRows = list("in").map { x ->
            val sid = sidOf(x)
            val n = nodes[sid]
            val d = doc(sid)
            GuestIn(sid, x.optString("name"), n?.members()?.any { it.connected } == true, n?.offering(GuestLink.TARGET)?.isNotEmpty() == true,
                d?.optJSONArray("shows")?.length() ?: 0, d != null)
        }
        val h = host
        var code = ""
        var left = 0
        var joinedName = ""
        if (h != null) {
            when (h.state) {
                "waiting", "giving" -> { code = LinkRemote.spaced(h.code); left = h.left() }
                "linked" -> joinedName = h.linked.ifEmpty { "A device" }
            }
        }
        _state.value = GuestState(outRows, inRows, code, left, if (h != null) hostLibs else emptyList(), joinedName,
            joining.first, joining.second, libraries(), sync.ownDir() != null, !linkOn())
    }

    companion object {
        /** A friend's share here stops this long after it was last used (review B3). */
        const val IN_IDLE_MS = 15 * 60_000L
    }

    /** The plain rules of a share given out (tested in GuestShareTest). */
    object Share {
        val DAYS = listOf(0, 7, 30, 90)

        fun ended(ends: Long, now: Long): Boolean = ends in 1..now

        /** New shares end after this many days unless the sharer picks otherwise (risk check R8, 0.77.0). */
        const val DEFAULT_DAYS = 30

        /** The end date for [days] from [now] (0 = none). */
        fun endsFor(days: Int, now: Long): Long = if (days <= 0) 0L else now + days * 86_400L

        /** [doc] with shows left out from the end until it fits in [max] bytes (review B2). */
        fun limit(doc: JSONObject, max: Int): JSONObject {
            var size = doc.toString().toByteArray(Charsets.UTF_8).size
            val shows = doc.optJSONArray("shows") ?: return doc
            while (size > max && shows.length() > 0) {
                val drop = maxOf(1, shows.length() / 10)
                repeat(drop) { shows.remove(shows.length() - 1) }
                size = doc.toString().toByteArray(Charsets.UTF_8).size
            }
            return doc
        }
    }
}
