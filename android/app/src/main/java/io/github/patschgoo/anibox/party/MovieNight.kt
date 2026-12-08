package io.github.patschgoo.anibox.party

import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.lists.SignInServer
import io.github.patschgoo.anibox.sync.Library
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.SecureRandom
import kotlin.concurrent.thread

/*
 * Movie night on the Shield (0.32.0, the PC's 1.52 party.py): friends on the home Wi-Fi scan a QR code and get a
 * page in their phone's browser (no app). They pick episodes for a shared list that plays after what's on now and,
 * if you allow it, use the remote. The page lives under its own secret link (/p/<key>/, a new key every party),
 * answers only the home network, and only while the party is on. Guests see what the profile on this device may
 * see. Nothing is written anywhere; the list is gone when the party ends.
 */

data class PartyItem(val key: String, val title: String, val by: String, val added: Long, val from: String = "")

/** What the player says to the guests' page. */
data class PartyNow(val active: Boolean, val title: String = "", val sub: String = "", val pos: Double = 0.0, val dur: Double = 0.0, val paused: Boolean = false)

/** The player while it's open: its state and the commands guests may send. */
interface PartyPlayer {
    fun now(): PartyNow
    /** "play-pause", "seek-rel" ([value] seconds), "next", "prev", "play-episode" ([key]). */
    fun command(cmd: String, value: Double?, key: String?)
}

/** The shared list: episode keys in the order they play, each with who added it (party.py `PartyList`). */
class PartyList {
    private val items = ArrayList<PartyItem>()
    @Volatile var version = 0
        private set

    /** [from]: the guest's address; the limit counts per address, so a new name doesn't reset it (final review #14). */
    @Synchronized
    fun add(key: String, title: String, by: String, from: String = ""): PartyItem {
        val name = cleanName(by)
        require(items.none { it.key == key }) { "That's on the list already." }
        require(items.size < MAX_ITEMS) { "The list is full." }
        require(items.count { if (from.isNotEmpty()) it.from == from else it.by == name } < MAX_PER_GUEST) { "You added a lot already. Wait until some have played." }
        val item = PartyItem(key, title.take(200), name, System.currentTimeMillis(), from.take(64))
        items += item
        version++
        return item
    }

    @Synchronized
    fun remove(key: String): Boolean {
        val changed = items.removeAll { it.key == key }
        if (changed) version++
        return changed
    }

    /** What plays after the current episode, or null (then the show goes on as usual). */
    @Synchronized fun nextKey(): String? = items.firstOrNull()?.key
    fun played(key: String) { remove(key) }
    @Synchronized fun clear() { items.clear(); version++ }
    @Synchronized fun items(): List<PartyItem> = items.toList()

    companion object {
        const val MAX_ITEMS = 200
        const val MAX_PER_GUEST = 50
        const val MAX_NAME = 40
        val GUEST_COMMANDS = setOf("play-pause", "seek-rel", "next", "prev")

        /** A guest's name as shown next to what they added: printable, trimmed, short; "Guest" when empty. */
        fun cleanName(name: String?): String {
            val t = (name ?: "").filter { !it.isISOControl() && Character.getType(it) != Character.FORMAT.toInt() }
                .trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ").take(MAX_NAME)
            return t.ifEmpty { "Guest" }
        }

        /** Shows whose title (or folder) has every word of [query]; an empty query = the library's order. */
        fun search(lib: Library, query: String, limit: Int = 30): List<JSONObject> {
            val words = query.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
            val hits = lib.shows.filter { s -> val names = "${s.title} ${s.folder}".lowercase(); words.all { it in names } }
                .let { h -> if (words.isEmpty()) h else h.sortedBy { it.title.lowercase() } }
            return hits.take(limit).map { JSONObject().put("id", it.id).put("title", it.title).put("episodes", it.episodes.size) }
        }
    }
}

/** What the Settings card shows. */
data class PartyState(val on: Boolean = false, val url: String = "", val control: Boolean = true, val items: List<PartyItem> = emptyList(), val error: String = "")

/**
 * The party: on/off, the guests' page and the list. [library] gives the library as this device's profile may see it,
 * [address] this device's home-network address.
 */
class MovieNight(private val library: () -> Library?, private val address: () -> String,
                 /** 0.66.0 (risk check R5): HomeGate.allows (only at home or over Tailscale). */
                 private val gate: (java.net.InetAddress?) -> Boolean = { true }) {
    val list = PartyList()
    private val _state = MutableStateFlow(PartyState())
    val state: StateFlow<PartyState> = _state.asStateFlow()
    @Volatile var player: PartyPlayer? = null
    @Volatile private var control = true
    private var server: ServerSocket? = null
    @Volatile private var key = ""

    private fun publish(error: String = "") {
        val s = server
        val here = address()
        // No home-network address (no Wi-Fi or Ethernet): no link and no QR code, but a note why (final review #25)
        val url = if (s != null && key.isNotEmpty() && here.isNotEmpty()) "http://$here:${s.localPort}/p/$key/" else ""
        val why = error.ifEmpty {
            if (s != null && here.isEmpty()) io.github.patschgoo.anibox.ui.Txt.sOr(io.github.patschgoo.anibox.R.string.party_no_address,
                "This device has no home-network address right now. Connect it to your Wi-Fi, then the link and QR code appear.") else ""
        }
        _state.value = PartyState(s != null, url, control, list.items(), why)
    }

    @Synchronized
    fun start() {
        if (server != null) return
        key = ByteArray(9).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        list.clear()
        val ss = try { ServerSocket(0, 16) } catch (e: IOException) {
            DebugLog.w("party", "Couldn't open the party page", e)
            publish(io.github.patschgoo.anibox.ui.Txt.sOr(io.github.patschgoo.anibox.R.string.party_start_failed,
                "The party page couldn't start (%1\$s).", e.message.orEmpty()))
            return
        }
        server = ss
        thread(name = "anibox-party", isDaemon = true) {
            while (!ss.isClosed) {
                val s = try { ss.accept() } catch (_: IOException) { break }
                thread(name = "anibox-party-page", isDaemon = true) { serve(s) }
            }
        }
        DebugLog.i("party", "Movie night on, port ${ss.localPort}")
        publish()
    }

    @Synchronized
    fun stop() {
        try { server?.close() } catch (_: IOException) {}
        server = null
        key = ""
        list.clear()
        publish()
    }

    fun setControl(on: Boolean) { control = on; publish() }
    fun remove(key: String) { list.remove(key); publish() }

    /** The player started [key]: it leaves the list. */
    fun played(key: String) { if (list.remove(key)) publish() }

    /** The next episode from the list, when the party is on. */
    fun next(): String? = if (server != null) list.nextKey() else null

    // -- guests ---------------------------------------------------------------------------------------------

    private class Answer(val code: Int, val type: String, val body: ByteArray)

    private fun json(o: JSONObject, code: Int = 200) = Answer(code, "application/json; charset=utf-8", o.toString().toByteArray(Charsets.UTF_8))
    private fun error(msg: String, code: Int) = json(JSONObject().put("ok", false).put("error", msg), code)

    /** One guest request: [path] after /p/<key>, the query and the JSON body. */
    internal fun answer(method: String, path: String, query: Map<String, String>, body: JSONObject, from: String = ""): Pair<Int, String> {
        val a = handle(method, path, query, body, from)
        return a.code to String(a.body, Charsets.UTF_8)
    }

    private fun handle(method: String, path: String, query: Map<String, String>, body: JSONObject, from: String = ""): Answer {
        val lib = library()
        if (method == "GET" && (path == "/" || path.isEmpty())) return Answer(200, "text/html; charset=utf-8", PartyPage.HTML.toByteArray(Charsets.UTF_8))
        if (method == "GET" && path == "/api/state") {
            val p = player?.now() ?: PartyNow(false)
            val items = JSONArray()
            list.items().forEach { items.put(JSONObject().put("key", it.key).put("title", it.title).put("by", it.by)) }
            return json(JSONObject().put("active", p.active).put("title", p.title).put("sub", p.sub).put("pos", p.pos).put("dur", p.dur)
                .put("paused", p.paused).put("control", control).put("items", items))
        }
        if (lib == null) return error("The library isn't loaded yet.", 503)
        if (method == "GET" && path == "/api/shows") return json(JSONObject().put("shows", JSONArray(PartyList.search(lib, query["q"].orEmpty()))))
        if (method == "GET" && path == "/api/episodes") {
            val s = lib.show(query["show"].orEmpty()) ?: return error("Show not found", 404)
            val eps = JSONArray()
            s.episodes.filter { lib.playable(it) }.forEach { eps.put(JSONObject().put("key", it.key).put("label", it.label)) }
            return json(JSONObject().put("title", s.title).put("episodes", eps))
        }
        if (method == "POST" && path == "/api/add") {
            val k = body.optString("key")
            val (s, i) = lib.episode(k) ?: return error("That episode isn't in the library.", 404)
            val e = s.episodes[i]
            if (!lib.playable(e)) return error("That episode can't be played here.", 404)
            return try {
                list.add(k, "${s.title} · ${e.label}", body.optString("name"), from)
                publish()
                json(JSONObject().put("ok", true))
            } catch (x: IllegalArgumentException) {
                error(x.message ?: "That didn't work.", 400)
            }
        }
        if (method == "POST" && path == "/api/cmd") {
            if (!control) return error("The host turned the remote off.", 403)
            val p = player ?: return error("Nothing is playing yet.", 409)
            val cmd = body.optString("cmd")
            if (cmd == "jump") {
                val k = body.optString("key")
                if (list.items().none { it.key == k }) return error("That isn't on the list.", 404)
                p.command("play-episode", null, k)
                return json(JSONObject().put("ok", true))
            }
            if (cmd !in PartyList.GUEST_COMMANDS) return error("Not allowed", 403)
            p.command(cmd, if (body.isNull("value") || !body.has("value")) null else body.optDouble("value").takeIf { !it.isNaN() }?.coerceIn(-600.0, 600.0), null)
            return json(JSONObject().put("ok", true))
        }
        return error("Not found", 404)
    }

    private fun serve(sock: Socket) {
        sock.use { s ->
            try {
                s.soTimeout = 15_000
                if (!SignInServer.homeNetwork(s.inetAddress) || !gate(s.inetAddress)) return
                val input = BufferedInputStream(s.getInputStream())
                val line = readLine(input) ?: return
                val parts = line.split(' ')
                if (parts.size < 2) return
                val headers = HashMap<String, String>()
                while (true) {
                    val h = readLine(input) ?: return
                    if (h.isEmpty()) break
                    val i = h.indexOf(':')
                    if (i > 0 && headers.size < 60) headers[h.substring(0, i).trim().lowercase()] = h.substring(i + 1).trim()
                }
                val out = s.getOutputStream()
                val target = parts[1]
                val k = key
                val prefix = "/p/$k"
                val pathOnly = target.substringBefore('?')
                val a: Answer = if (k.isEmpty() || !(pathOnly == prefix || pathOnly.startsWith("$prefix/"))) {
                    Answer(404, "text/plain", ByteArray(0))
                } else if (pathOnly == prefix) {
                    Answer(301, "text/plain", ByteArray(0)) // to the folder, so "api/…" links work
                } else {
                    val len = headers["content-length"]?.toIntOrNull()?.coerceIn(0, 16 * 1024) ?: 0
                    val body = if (parts[0] == "POST" && len > 0) try { JSONObject(String(readN(input, len), Charsets.UTF_8)) } catch (_: Exception) { JSONObject() } else JSONObject()
                    val query = target.substringAfter('?', "").split('&').mapNotNull { p ->
                        val kv = p.split('=', limit = 2)
                        if (kv.size != 2) null else try { URLDecoder.decode(kv[0], "UTF-8") to URLDecoder.decode(kv[1], "UTF-8") } catch (_: IllegalArgumentException) { null }
                    }.toMap()
                    handle(parts[0], pathOnly.removePrefix(prefix), query, body, s.inetAddress?.hostAddress.orEmpty())
                }
                val status = when (a.code) { 200 -> "200 OK"; 301 -> "301 Moved Permanently"; 400 -> "400 Bad Request"; 403 -> "403 Forbidden"; 404 -> "404 Not Found"; 409 -> "409 Conflict"; else -> "503 Service Unavailable" }
                val extra = if (a.code == 301) "Location: $prefix/\r\n" else ""
                out.write(("HTTP/1.1 $status\r\nContent-Type: ${a.type}\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\n" +
                    "X-Content-Type-Options: nosniff\r\n${extra}Content-Length: ${a.body.size}\r\nConnection: close\r\n\r\n").toByteArray())
                out.write(a.body)
                out.flush()
            } catch (_: IOException) {
            }
        }
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val c = input.read()
            if (c < 0) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) return sb.toString().trimEnd('\r')
            if (sb.length > 8192) return null
            sb.append(c.toChar())
        }
    }

    private fun readN(input: InputStream, n: Int): ByteArray {
        val buf = ByteArray(n)
        var got = 0
        while (got < n) {
            val r = input.read(buf, got, n - got)
            if (r < 0) break
            got += r
        }
        return buf.copyOf(got)
    }
}
