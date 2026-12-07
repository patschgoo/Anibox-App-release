package io.github.patschgoo.anibox.net.link

import io.github.patschgoo.anibox.net.HostShareServer
import io.github.patschgoo.anibox.stream.LocalServer
import io.github.patschgoo.anibox.stream.MediaSource
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Shared links: share one device with a friend (0.59.0 / PC 1.89.0, map I57; PC app/anibox/guestlink.py, wire in
 * docs/guest-link.md, shared cases app/tests/shared/guestlink.json).
 *
 * Each share is its own two-device link with its own key S (handed over like Link from anywhere, with a code); the
 * sharing device offers the target `guest` after Accept, which leads to [GuestServer] on 127.0.0.1: the same answers
 * as Share my files plus `/anibox/guest` (the shared libraries, [guestDoc]) and `/anibox/poster`. Every request carries
 * k = [filesKey].
 */
object GuestLink {
    const val TARGET = "guest"
    const val PREFIX = "guest:"
    const val MAX_SHARES = 16
    const val MAX_SHOWS = 5000
    const val MAX_EPISODES = 3000
    const val MAX_DOC = 32 * 1024 * 1024
    val SHOW_FIELDS = listOf("id", "library", "title", "originalTitle", "englishTitle", "year", "kind", "atype", "date",
        "description", "genres", "studio", "poster", "episodeLength", "audio", "subs", "badges")
    val EPISODE_FIELDS = listOf("key", "season", "number", "label", "title", "duration", "plot", "image", "skip", "filler",
        "recap", "subFiles")

    /** 0.60.0 (review B2): a friend's poster is read up to this size, never more. */
    const val MAX_POSTER = 5 * 1024 * 1024
    private val POSTER_NAME = Regex("[A-Za-z0-9._-]{1,120}")
    private val DEVICE_NAMES: Set<String> = setOf("CON", "PRN", "AUX", "NUL", "CONIN$", "CONOUT$", "CLOCK$") +
        listOf("COM", "LPT").flatMap { p -> (listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "¹", "²", "³")).map { p + it } }

    /**
     * True when [name], sent by another device, can be used as ONE file name inside a folder AniBox picks (0.60.0 /
     * PC paths.safe_leaf, review A1): no separators, no "..", no colon, no leading dot, no control characters, no
     * trailing dot or space, not a Windows device name, at most 255 characters.
     */
    fun safeLeaf(name: String?): Boolean {
        if (name.isNullOrEmpty() || name.length > 255) return false
        if (name.startsWith(".") || name.endsWith(".") || name.endsWith(" ") || name.contains("..")) return false
        if (name.any { it in "/\\:*?\"<>|" || it.code < 32 || it.code == 127 }) return false
        return name.substringBefore('.').trimEnd(' ').uppercase() !in DEVICE_NAMES
    }

    /** A poster name a friend's device may use as a file name: letters, digits, dot, dash, underscore (guestlink.poster_ok). */
    fun posterOk(name: String?): Boolean = name != null && POSTER_NAME.matches(name) && safeLeaf(name)

    /** Reads at most [max] bytes; more is an error (0.60.0, review B2: nothing big is held in memory first). */
    fun readLimited(input: InputStream, max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (out.size() + n > max) throw IOException("too big")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    fun shareId(s: ByteArray): String = LinkCrypto.hex(LinkCrypto.hm(s, "anibox-guest|id".toByteArray())).take(16)
    fun filesKey(s: ByteArray): String = LinkCrypto.hex(LinkCrypto.hm(s, "anibox-guest|files".toByteArray())).take(32)

    fun cleanLibs(libs: List<String>): List<String> =
        libs.map { it.trim().take(80) }.filter { it.isNotEmpty() }.distinct().take(64)

    private fun empty(v: Any?): Boolean = v == null || v == JSONObject.NULL || (v is String && v.isEmpty()) ||
        (v is JSONArray && v.length() == 0) || (v is JSONObject && v.length() == 0)

    private fun pick(o: JSONObject, fields: List<String>): JSONObject {
        val out = JSONObject()
        for (k in fields) if (o.has(k)) { val v = o.opt(k); if (!empty(v)) out.put(k, v) }
        return out
    }

    /** What a friend sees: only the shows of [libs], with only the fields a friend needs (guestlink.guest_doc). */
    fun guestDoc(library: JSONObject?, libs: List<String>, name: String, kind: String): JSONObject {
        val lib = library ?: JSONObject()
        val want = cleanLibs(libs).toSet()
        val libraries = JSONArray()
        lib.optJSONArray("libraries")?.let { a ->
            for (i in 0 until a.length()) {
                val x = a.optJSONObject(i) ?: continue
                if (x.optString("name") in want) libraries.put(JSONObject().put("name", x.optString("name")).put("kind", x.optString("kind")))
            }
        }
        val shows = JSONArray()
        lib.optJSONArray("shows")?.let { a ->
            for (i in 0 until a.length()) {
                val sh = a.optJSONObject(i) ?: continue
                if (sh.optString("library") !in want || sh.optString("id").isEmpty()) continue
                // 0.68.0: a show another device keeps to itself ("Only this device") never goes to a friend
                val only = sh.optString("only")
                if (only.isNotEmpty() && only != io.github.patschgoo.anibox.sync.LibraryParser.selfId) continue
                val out = pick(sh, SHOW_FIELDS)
                val eps = JSONArray()
                val src = sh.optJSONArray("episodes") ?: JSONArray()
                for (j in 0 until src.length()) {
                    val e = src.optJSONObject(j)
                    if (e != null && e.optString("key").isNotEmpty()) {
                        eps.put(pick(e, EPISODE_FIELDS).put("file", e.optString("file").replace('\\', '/').substringAfterLast('/')))
                    }
                    if (eps.length() >= MAX_EPISODES) break
                }
                shows.put(out.put("episodes", eps))
                if (shows.length() >= MAX_SHOWS) break
            }
        }
        return JSONObject().put("v", 1).put("name", name.take(60)).put("kind", kind.take(10)).put("libraries", libraries).put("shows", shows)
    }

    /** A guest document as the friend's device keeps it, or null (guestlink.clean_doc). */
    fun cleanDoc(o: JSONObject?): JSONObject? {
        if (o == null || o.optInt("v", 0) != 1 || o.opt("v") !is Int) return null
        val src = o.opt("shows") as? JSONArray ?: return null
        val shows = JSONArray()
        for (i in 0 until minOf(src.length(), MAX_SHOWS)) {
            val sh = src.optJSONObject(i) ?: continue
            val id = sh.opt("id") as? String ?: continue
            if (id.isEmpty()) continue
            val out = pick(sh, SHOW_FIELDS)
            // 0.60.0 (review A1/B15): the poster becomes a file name here, so only a plain one is kept
            if (!posterOk(out.opt("poster") as? String)) out.remove("poster")
            out.put("title", sh.optString("title").ifEmpty { id }.take(300))
            val eps = JSONArray()
            val es = sh.optJSONArray("episodes") ?: JSONArray()
            for (j in 0 until minOf(es.length(), MAX_EPISODES)) {
                val e = es.optJSONObject(j) ?: continue
                val k = e.opt("key") as? String ?: continue
                if (k.isEmpty()) continue
                val ep = pick(e, EPISODE_FIELDS)
                // 0.60.0 (review B15): subtitle files are plain names (at most 20), anything else is left out
                ep.remove("subFiles")
                (e.opt("subFiles") as? JSONArray)?.let { a ->
                    val got = (0 until minOf(a.length(), 20)).mapNotNull { a.opt(it) as? String }.filter { safeLeaf(it) }
                    if (got.isNotEmpty()) ep.put("subFiles", JSONArray(got))
                }
                eps.put(ep.put("file", e.optString("file").take(300)))
            }
            shows.put(out.put("episodes", eps))
        }
        val libs = JSONArray()
        o.optJSONArray("libraries")?.let { a ->
            for (i in 0 until minOf(a.length(), 64)) {
                val x = a.optJSONObject(i) ?: continue
                libs.put(JSONObject().put("name", x.optString("name").take(80)).put("kind", x.optString("kind").take(20)))
            }
        }
        return JSONObject().put("v", 1).put("name", o.optString("name").take(60)).put("kind", o.optString("kind").take(10))
            .put("libraries", libs).put("shows", shows)
    }

    /** (episode keys, poster names, subtitle files per episode) a guest document gives out. */
    fun allowed(doc: JSONObject): Triple<Set<String>, Set<String>, Map<String, List<String>>> {
        val keys = HashSet<String>()
        val posters = HashSet<String>()
        val subs = HashMap<String, List<String>>()
        val shows = doc.optJSONArray("shows") ?: JSONArray()
        for (i in 0 until shows.length()) {
            val sh = shows.optJSONObject(i) ?: continue
            sh.optString("poster").takeIf { it.isNotEmpty() }?.let { posters += it }
            val eps = sh.optJSONArray("episodes") ?: continue
            for (j in 0 until eps.length()) {
                val e = eps.optJSONObject(j) ?: continue
                val k = e.optString("key")
                keys += k
                e.optJSONArray("subFiles")?.let { a -> subs[k] = (0 until a.length()).map { a.optString(it) } }
            }
        }
        return Triple(keys, posters, subs)
    }

    fun guestKey(sid: String, epKey: String) = "$PREFIX$sid:$epKey"

    /** (share id, the episode's own key) of a `guest:` key, or null. */
    fun splitKey(key: String): Pair<String, String>? {
        if (!key.startsWith(PREFIX)) return null
        val rest = key.substring(PREFIX.length)
        val i = rest.indexOf(':')
        if (i < 0) return null
        val sid = rest.substring(0, i)
        val own = rest.substring(i + 1)
        if (sid.length != 16 || own.isEmpty() || sid.any { it !in "0123456789abcdef" }) return null
        return sid to own
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    fun fileUrl(port: Int, k: String, epKey: String, sub: String = ""): String =
        "http://127.0.0.1:$port/anibox/file?id=${enc(epKey)}&k=${enc(k)}" + (if (sub.isNotEmpty()) "&sub=${enc(sub)}" else "")

    fun docUrl(port: Int, k: String) = "http://127.0.0.1:$port/anibox/guest?k=${enc(k)}"
    fun posterUrl(port: Int, k: String, name: String) = "http://127.0.0.1:$port/anibox/poster?k=${enc(k)}&p=${enc(name)}"

    /** A poster named in library.json (a file name in `posters/`, or `posters/<name>`) inside [syncDir], or null. */
    fun posterFile(syncDir: java.io.File?, name: String): java.io.File? {
        if (syncDir == null) return null
        var n = name.replace('\\', '/')
        if (n.startsWith("posters/")) n = n.removePrefix("posters/")
        if (n.isEmpty() || n.contains('/') || n.startsWith(".") || n.contains("..")) return null
        return java.io.File(java.io.File(syncDir, "posters"), n).takeIf { it.isFile }
    }
}

/**
 * The sharing device's answers to its friends, on 127.0.0.1 only (reached through each share's link).
 * [shareFor] (files key) → (guest document, file for (episode key, subtitle name), poster file for a name), or null.
 */
class GuestServer(
    private val shareFor: (String) -> Triple<JSONObject, (String, String) -> Pair<MediaSource, String>?, (String) -> java.io.File?>?,
    private val log: (String) -> Unit = {},
) {
    @Volatile private var socket: ServerSocket? = null
    private val threads = AtomicInteger()
    private val executor = Executors.newCachedThreadPool { r -> Thread(r, "anibox-guest-${threads.incrementAndGet()}").apply { isDaemon = true } }
    private val open = Collections.synchronizedSet(HashSet<Socket>())
    /** 0.60.0 (review B1): per guest document (the same object while its share and library.json are unchanged) its
     *  bytes and what it gives out, made once instead of per request. */
    private val made = Collections.synchronizedMap(java.util.WeakHashMap<JSONObject, Pair<ByteArray, Triple<Set<String>, Set<String>, Map<String, List<String>>>>>())

    private fun madeFor(doc: JSONObject) = made.getOrPut(doc) { doc.toString().toByteArray(Charsets.UTF_8) to GuestLink.allowed(doc) }

    val port: Int get() = socket?.localPort ?: 0
    val running: Boolean get() = socket?.isClosed == false

    @Synchronized
    fun start() {
        if (running) return
        val ss = ServerSocket(0, 16, InetAddress.getLoopbackAddress())
        socket = ss
        executor.execute { accept(ss) }
    }

    @Synchronized
    fun stop() {
        try { socket?.close() } catch (_: IOException) {}
        socket = null
        synchronized(open) { open.forEach { try { it.close() } catch (_: IOException) {} }; open.clear() }
    }

    private fun accept(ss: ServerSocket) {
        while (!ss.isClosed) {
            val s = try { ss.accept() } catch (_: IOException) { break }
            if (!s.inetAddress.isLoopbackAddress || open.size > 24) { try { s.close() } catch (_: IOException) {}; continue }
            open += s
            try { executor.execute { serve(s) } } catch (_: Exception) { close(s) }
        }
    }

    private fun serve(s: Socket) {
        try {
            s.soTimeout = 30_000
            val out = BufferedOutputStream(s.getOutputStream(), 64 * 1024)
            val (method, target, headers) = readHead(s.getInputStream()) ?: return
            val path = target.substringBefore('?')
            val q = HostShareServer.query(target.substringAfter('?', ""))
            val share = q["k"]?.takeIf { it.isNotEmpty() }?.let { shareFor(it) }
            when {
                method != "GET" && method != "HEAD" -> text(out, 405, "Method Not Allowed", method)
                share == null -> text(out, 403, "Forbidden", method, "Wrong key.")
                path == "/anibox/ping" -> text(out, 200, "OK", method, "AniBox")
                path == "/anibox/guest" -> {
                    val b = madeFor(share.first).first
                    head(out, 200, "OK", b.size.toLong(), mapOf("Content-Type" to "application/json; charset=utf-8"))
                    if (method != "HEAD") out.write(b)
                }
                else -> {
                    val (keys, posters, subs) = madeFor(share.first).second
                    if (path == "/anibox/poster") {
                        val p = q["p"].orEmpty()
                        val f = if (p in posters) share.third(p) else null
                        if (f == null) text(out, 404, "Not Found", method, "Not here.")
                        else send(out, s, method == "HEAD", headers["range"], fileSource(f), f.name)
                    } else if (path != "/anibox/file") {
                        text(out, 404, "Not Found", method, "Not here.")
                    } else {
                        val key = q["id"].orEmpty()
                        val sub = q["sub"].orEmpty()
                        // 0.60.0 (review A1): a subtitle name is one plain file name, also when the list would allow more
                        val badSub = sub.isNotEmpty() && (sub.contains('/') || sub.contains('\\') || sub.contains("..") || sub !in subs[key].orEmpty())
                        val f = if (key !in keys || badSub) null else share.second(key, sub)
                        if (f == null) text(out, 404, "Not Found", method, "That file isn't shared.")
                        else send(out, s, method == "HEAD", headers["range"], f.first, f.second)
                    }
                }
            }
            out.flush()
        } catch (_: IOException) {
        } catch (e: RuntimeException) {
            log("Shared link: a request failed (${e.javaClass.simpleName})")
        } finally {
            close(s)
        }
    }

    private fun fileSource(f: java.io.File) = object : MediaSource {
        override val length: Long = f.length()
        override fun open(offset: Long): InputStream = java.io.FileInputStream(f).also { it.skip(offset) }
    }

    private fun send(out: OutputStream, s: Socket, head: Boolean, rangeHeader: String?, src: MediaSource, name: String) {
        s.soTimeout = 0
        val length = src.length
        val range = rangeHeader?.let { LocalServer.parseRange(it, length) }
        if (range == LocalServer.INVALID_RANGE || length < 0) {
            head(out, 416, "Range Not Satisfiable", 0, mapOf("Content-Range" to "bytes */${maxOf(length, 0)}"))
            return
        }
        val (first, last) = range ?: (0L to length - 1)
        val count = if (length == 0L) 0L else last - first + 1
        val extra = mapOf("Accept-Ranges" to "bytes", "Content-Type" to LocalServer.mimeFor(name)) +
            (if (range != null) mapOf("Content-Range" to "bytes $first-$last/$length") else emptyMap())
        head(out, if (range != null) 206 else 200, if (range != null) "Partial Content" else "OK", count, extra)
        if (head || count == 0L) return
        src.open(first).use { input ->
            val buf = ByteArray(256 * 1024)
            var left = count
            while (left > 0) {
                val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                if (n < 0) break
                out.write(buf, 0, n)
                left -= n
            }
            out.flush()
        }
    }

    private fun text(out: OutputStream, code: Int, reason: String, method: String, body: String = "") {
        val b = body.toByteArray()
        head(out, code, reason, b.size.toLong(), mapOf("Content-Type" to "text/plain; charset=utf-8"))
        if (method != "HEAD") out.write(b)
    }

    private fun head(out: OutputStream, code: Int, reason: String, length: Long, extra: Map<String, String>) {
        val sb = StringBuilder("HTTP/1.1 $code $reason\r\nContent-Length: $length\r\n")
        for ((k, v) in extra) sb.append(k).append(": ").append(v).append("\r\n")
        sb.append("Connection: close\r\n\r\n")
        out.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
    }

    private fun readHead(input: InputStream): Triple<String, String, Map<String, String>>? {
        val head = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) return null
            head.append(b.toChar())
            if (head.endsWith("\r\n\r\n") || head.endsWith("\n\n")) break
            if (head.length > 16 * 1024) return null
        }
        val lines = head.lines()
        val parts = lines.first().split(' ')
        if (parts.size < 2) return null
        val headers = HashMap<String, String>()
        for (l in lines.drop(1)) {
            val i = l.indexOf(':')
            if (i > 0) headers[l.substring(0, i).trim().lowercase()] = l.substring(i + 1).trim()
        }
        return Triple(parts[0].uppercase(), parts[1], headers)
    }

    private fun close(s: Socket) {
        open -= s
        try { s.close() } catch (_: IOException) {}
    }
}
