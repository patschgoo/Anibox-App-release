package io.github.patschgoo.anibox.data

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
data class GuestOut(val id: String, val name: String, val libs: List<String>, val state: String, val made: Long, val connected: Boolean)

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

    // -- the links --------------------------------------------------------------------------------------------------
    /** Starts the links of all saved shares (the app starting). */
    fun start() {
        scope.launch(Dispatchers.IO) {
            list("out").forEach { startNode("out", it) }
            list("in").forEach { startNode("in", it) }
            publish()
        }
    }

    private fun startNode(which: String, row: JSONObject) {
        val s = LinkCrypto.unhex(row.optString("s")) ?: return
        val sid = GuestLink.shareId(s)
        if (nodes.containsKey(sid)) return
        val out = which == "out"
        fun ok() = find("out", sid)?.optString("state") == "ok"
        try {
            val node = LinkNode(s, "guest-$sid-${settings.nearbyId}", home.displayName(), kind, BuildConfig.VERSION_NAME,
                targets = { t -> if (out && t == GuestLink.TARGET && ok()) InetSocketAddress(InetAddress.getLoopbackAddress(), server().port) else null },
                offersFn = { if (out && ok()) listOf(GuestLink.TARGET) else emptyList() },
                onMembers = { m -> update(which, sid) { it.put("members", m) } },
                members = row.optJSONObject("members") ?: JSONObject(),
                port = 0, bind = nodeBind, relay = false, dht = nodeDht, lanBroadcast = nodeBind == null, ipv6 = nodeBind == null)
            nodes[sid] = node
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

    /** The libraries this device can share (from its own library.json). */
    fun libraries(): List<String> = libraryJson()?.optJSONArray("libraries")?.let { a ->
        (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("name")?.takeIf { n -> n.isNotEmpty() } }
    }.orEmpty()

    private fun shareFor(k: String): Triple<JSONObject, (String, String) -> Pair<MediaSource, String>?, (String) -> File?>? {
        val row = list("out").firstOrNull { it.optString("state") == "ok" && GuestLink.filesKey(LinkCrypto.unhex(it.optString("s"))!!) == k } ?: return null
        val doc = GuestLink.guestDoc(libraryJson(), libsOf(row), home.displayName(), kind)
        return Triple(doc, { key, sub -> fileFor(key, sub) }, { name -> GuestLink.posterFile(sync.ownDir(), name) })
    }

    /** Any episode file this device can open (its own drives or a share): the friend can't reach them themselves. */
    private fun fileFor(key: String, sub: String): Pair<MediaSource, String>? {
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

    /** Share this device: a code for 10 minutes for one device. */
    fun invite(libs: List<String>): String? {
        val pick = GuestLink.cleanLibs(libs).filter { it in libraries() }
        if (pick.isEmpty()) return "libs"
        if (list("out").size >= GuestLink.MAX_SHARES) return "full"
        host?.close()
        val s = LinkCrypto.random(32)
        return try {
            host = LinkRemote.Host(home.displayName(), kind, BuildConfig.VERSION_NAME, linkKey = { _, _, _ -> s },
                onDone = { name -> joined(s, pick, name) }, bind = nodeBind, dht = nodeDht, ipv6 = nodeBind == null,
                openPort = nodeBind == null)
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

    private fun joined(s: ByteArray, libs: List<String>, name: String) {
        val row = JSONObject().put("s", LinkCrypto.hex(s)).put("libs", JSONArray(libs)).put("name", name.ifEmpty { "A device" }.take(60))
            .put("state", "asked").put("made", System.currentTimeMillis() / 1000)
        synchronized(lock) { save("out", list("out") + row) }
        DebugLog.i("guest", "Shared link: ${row.optString("name")} joined, waiting for Accept")
        startNode("out", row)
        publish()
    }

    fun answer(sid: String, yes: Boolean) {
        if (!yes) return remove(sid)
        update("out", sid) { it.put("state", "ok") }
        nodes[sid]?.infoNow()
        publish()
    }

    fun change(sid: String, libs: List<String>): Boolean {
        val pick = GuestLink.cleanLibs(libs).filter { it in libraries() }
        if (pick.isEmpty()) return false
        update("out", sid) { it.put("libs", JSONArray(pick)) }
        publish()
        return true
    }

    /** Stop sharing with that device at once: its link stops here and its key is forgotten. */
    fun remove(sid: String) {
        synchronized(lock) { save("out", list("out").filter { sidOf(it) != sid }) }
        stopNode(sid)
        publish()
    }

    // -- friends share with this device -----------------------------------------------------------------------------
    fun join(typed: String) {
        if (LinkRemote.normalize(typed).isEmpty()) { joining = "code" to ""; publish(); return }
        if (joining.first == "looking") return
        val stop = AtomicBoolean(false)
        joinStop = stop
        joining = "looking" to ""
        publish()
        scope.launch(Dispatchers.IO) {
            val r = try {
                LinkRemote.join(typed, home.displayName(), kind, BuildConfig.VERSION_NAME, cancelled = { stop.get() },
                    bind = nodeBind, dht = nodeDht, ipv6 = nodeBind == null, offerOwn = false)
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
        docs.remove(sid)
        File(dir, "$sid.json").delete()
        File(dir, sid).deleteRecursively()
        progress.forgetShare(sid)
        publish()
    }

    /** (local port through the share's link, files key), or null. */
    fun port(sid: String): Pair<Int, String>? {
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
                val b = r.body.readBytes()
                if (b.size > GuestLink.MAX_DOC) throw IOException("too big")
                String(b, Charsets.UTF_8)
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
        if (name.isEmpty() || name.contains('/') || name.contains("..")) return null
        val d = doc(sid) ?: return null
        val a = d.optJSONArray("shows") ?: return null
        if ((0 until a.length()).none { a.optJSONObject(it)?.optString("poster") == name }) return null
        val f = File(File(dir, sid), name)
        if (f.isFile) return f
        val (port, k) = port(sid) ?: return null
        return try {
            MiniHttp.get(GuestLink.posterUrl(port, k, name), timeoutMs = 20_000, readMs = 20_000).use { r ->
                if (r.code != 200) return null
                f.parentFile?.mkdirs()
                f.writeBytes(r.body.readBytes())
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
            GuestOut(sid, x.optString("name"), libsOf(x), x.optString("state", "asked"), x.optLong("made"),
                nodes[sid]?.members()?.any { it.connected } == true)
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
            joining.first, joining.second, libraries(), sync.ownDir() != null)
    }
}
