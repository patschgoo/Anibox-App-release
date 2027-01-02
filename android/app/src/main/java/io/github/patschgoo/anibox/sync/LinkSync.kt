package io.github.patschgoo.anibox.sync

import io.github.patschgoo.anibox.debug.DebugLog
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * 0.52.0 / PC 1.82.0 (map I52): every device's own Sync folder, swapped over AniBox Link instead of a shared folder.
 * Each device offers the link target `sync`; it is answered by [Server], a small read-only HTTP/1.1 server on
 * 127.0.0.1 (random port). The link node writes `ANIBOX-SYNC <token>\n` into each `sync` connection first
 * ([preamble]), so other apps on the device can't read it. Requests:
 * `GET /sync/list` → `{"library","copy","files":[{"p","size","mtime"}]}` and `GET /sync/file?p=<path>&from=<offset>` → bytes.
 * [Pull] fetches another device's new and changed files into a staging folder and applies them to this device's own
 * folder with the mirror rules ([Mirror.mirror] one way). Nothing is ever written on the other device.
 */
object LinkSync {
    const val TARGET = "sync"
    const val MAGIC = "ANIBOX-SYNC"
    const val EVERY_MS = 5 * 60_000L
    private const val NAME_MAX = 200
    private const val OVERLAP = 256
    /** A file bigger than this isn't sent (library.json is a few MB). */
    const val FILE_MAX = 96L * 1024 * 1024
    private val ROOT_FILES = listOf(Mirror.SYNC_ID, SyncEngine.LIBRARY)
    private val JOURNAL_DIRS = listOf("progress", "decisions")
    /** 0.72.0 (gap review G3): reports/ too, so the PC's "Test report from all devices" gets this device's reports. */
    const val REPORTS = io.github.patschgoo.anibox.debug.DeviceReports.DIR
    private val FILE_DIRS = listOf(SyncEngine.POSTERS, Hosted.DIR, REPORTS)

    fun preamble(token: String): ByteArray = "$MAGIC $token\n".toByteArray(Charsets.US_ASCII)

    private fun safeName(n: String): Boolean = n.isNotEmpty() && n.length <= NAME_MAX && !n.startsWith(".") && '/' !in n && '\\' !in n &&
        ".." !in n && !n.endsWith(".tmp") && !n.endsWith(".anibox-old") && n.none { it.code < 0x20 || it.code == 0x7f }

    /** Only these paths are listed and sent: no `..`, only the listed dirs (not clips/: too big; reports/ since 0.72.0). */
    fun allowed(p: String): Boolean {
        if (p in ROOT_FILES) return true
        val dir = p.substringBefore('/', "")
        val name = p.substringAfter('/', "")
        if (dir.isEmpty() || !safeName(name)) return false
        return (dir in JOURNAL_DIRS && name.endsWith(".jsonl")) || dir in FILE_DIRS
    }

    fun isJournal(p: String): Boolean = p.substringBefore('/', "") in JOURNAL_DIRS && p != "progress/pc.jsonl"

    data class Entry(val p: String, val size: Long, val mtime: Long)

    /** A file time from another device (ms), at most [now] (review B16). */
    fun clampTime(ms: Long, now: Long = System.currentTimeMillis()): Long = minOf(ms, now)
    data class Listing(val library: String, val copy: String, val files: List<Entry>)

    /** What [root] (this device's own Sync folder) offers. */
    fun listing(root: File): Listing {
        val out = ArrayList<Entry>()
        fun add(p: String) {
            val f = File(root, p)
            if (f.isFile && allowed(p) && f.length() <= FILE_MAX) out += Entry(p, f.length(), f.lastModified())
        }
        ROOT_FILES.forEach(::add)
        for (dir in JOURNAL_DIRS + FILE_DIRS) {
            File(root, dir).listFiles()?.filter { it.isFile }?.map { it.name }?.sorted()?.forEach { add("$dir/$it") }
        }
        val id = SyncId.parse(File(root, Mirror.SYNC_ID).takeIf { it.isFile }?.let { runCatching { it.readBytes() }.getOrNull() })
        return Listing(id?.library.orEmpty(), id?.copyId.orEmpty(), out)
    }

    fun encode(l: Listing): ByteArray = JSONObject().put("library", l.library).put("copy", l.copy)
        .put("files", JSONArray().apply { l.files.forEach { put(JSONObject().put("p", it.p).put("size", it.size).put("mtime", it.mtime)) } })
        .toString().toByteArray(Charsets.UTF_8)

    fun parseListing(body: ByteArray): Listing? = try {
        val o = JSONObject(String(body, Charsets.UTF_8))
        val a = o.optJSONArray("files") ?: JSONArray()
        val files = (0 until a.length()).mapNotNull { i ->
            val e = a.optJSONObject(i) ?: return@mapNotNull null
            val p = e.optString("p")
            if (!allowed(p)) null else Entry(p, maxOf(0L, e.optLong("size")), maxOf(0L, e.optLong("mtime")))
        }
        Listing(o.optString("library"), o.optString("copy"), files)
    } catch (_: Exception) {
        null
    }

    // -- the server ----------------------------------------------------------------------------------------------

    /**
     * The read-only server on 127.0.0.1. [root]: this device's own Sync folder now (null: none, every request gets 404).
     * [token]: what the preamble must carry.
     */
    class Server(private val token: String, private val root: () -> File?) {
        private val sock = ServerSocket(0, 8, io.github.patschgoo.anibox.net.Loopback.V4)
        val port: Int = sock.localPort
        @Volatile private var closed = false
        val address: InetSocketAddress get() = InetSocketAddress(io.github.patschgoo.anibox.net.Loopback.V4, port)

        init {
            Thread({ loop() }, "anibox-sync-serve").apply { isDaemon = true }.start()
        }

        fun close() {
            closed = true
            runCatching { sock.close() }
        }

        private fun loop() {
            while (!closed) {
                val c = try { sock.accept() } catch (_: Exception) { if (closed) return; Thread.sleep(200); continue }
                Thread({ c.use { runCatching { answer(it) } } }, "anibox-sync-one").apply { isDaemon = true }.start()
            }
        }

        private fun answer(c: Socket) {
            c.soTimeout = 15_000
            val input = c.getInputStream()
            val first = readLine(input, 120) ?: return
            val want = "$MAGIC $token"
            if (!MessageDigest.isEqual(first.toByteArray(Charsets.US_ASCII), want.toByteArray(Charsets.US_ASCII))) return // not the link node
            val head = readHead(input) ?: return
            val line = head.substringBefore("\r\n")
            val parts = line.split(' ')
            if (parts.size < 2 || parts[0] != "GET") { reply(c, 405, "text/plain", "GET only".toByteArray()); return }
            val target = parts[1]
            val path = target.substringBefore('?')
            val query = query(target.substringAfter('?', ""))
            val dir = root()
            if (dir == null || !dir.isDirectory) { reply(c, 404, "text/plain", "no Sync folder".toByteArray()); return }
            when (path) {
                "/sync/list" -> reply(c, 200, "application/json", encode(listing(dir)))
                "/sync/file" -> {
                    val p = query["p"].orEmpty()
                    val from = query["from"]?.toLongOrNull() ?: 0L
                    if (!allowed(p) || from < 0) { reply(c, 400, "text/plain", "bad path".toByteArray()); return }
                    val f = File(dir, p)
                    if (!f.isFile || f.length() > FILE_MAX) { reply(c, 404, "text/plain", "not there".toByteArray()); return }
                    sendFile(c, f, from)
                }
                else -> reply(c, 404, "text/plain", "not there".toByteArray())
            }
        }

        private fun sendFile(c: Socket, f: File, from: Long) {
            RandomAccessFile(f, "r").use { r ->
                val len = r.length()
                val start = minOf(from, len)
                val n = len - start
                val out = c.getOutputStream()
                out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Length: $n\r\nConnection: close\r\n\r\n").toByteArray(Charsets.US_ASCII))
                r.seek(start)
                val buf = ByteArray(64 * 1024)
                var left = n
                while (left > 0) {
                    val got = r.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (got <= 0) break
                    out.write(buf, 0, got)
                    left -= got
                }
                out.flush()
            }
        }

        private fun reply(c: Socket, code: Int, type: String, body: ByteArray) {
            val word = when (code) { 200 -> "OK"; 400 -> "Bad Request"; 404 -> "Not Found"; else -> "Method Not Allowed" }
            c.getOutputStream().apply {
                write("HTTP/1.1 $code $word\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
                write(body)
                flush()
            }
        }
    }

    /** One line (without "\n"), at most [max] bytes; null when the connection ends first or the line is longer. */
    internal fun readLine(input: InputStream, max: Int): String? {
        val b = ByteArrayOutputStream()
        while (b.size() <= max) {
            val x = input.read()
            if (x < 0) return null
            if (x == '\n'.code) return b.toString("US-ASCII").trimEnd('\r')
            b.write(x)
        }
        return null
    }

    /** The request or response head up to the empty line (at most 8 KB). */
    internal fun readHead(input: InputStream): String? {
        val b = ByteArrayOutputStream()
        var tail = 0
        while (b.size() < 8192) {
            val x = input.read()
            if (x < 0) return null
            b.write(x)
            tail = (tail shl 8) or x
            if (tail == 0x0D0A0D0A) return b.toString("UTF-8")
        }
        return null
    }

    private fun query(q: String): Map<String, String> = q.split('&').filter { it.contains('=') }.associate { kv ->
        URLDecoder.decode(kv.substringBefore('='), "UTF-8") to URLDecoder.decode(kv.substringAfter('='), "UTF-8")
    }

    // -- the client (over the link node's local port) ----------------------------------------------------------------

    /** What [Pull] asks another device's server (a fake in the tests). */
    interface Remote {
        @Throws(IOException::class)
        fun list(): Listing

        @Throws(IOException::class)
        fun file(p: String, from: Long): ByteArray
    }

    /** Talks to a `sync` server through a local port that leads to it ([io.github.patschgoo.anibox.net.link.LinkNode.forward]). */
    class Client(private val port: Int, private val host: InetAddress = io.github.patschgoo.anibox.net.Loopback.V4, private val firstLine: ByteArray? = null) : Remote {
        override fun list(): Listing = parseListing(get("/sync/list")) ?: throw IOException("The other device's file list couldn't be read")

        override fun file(p: String, from: Long): ByteArray =
            get("/sync/file?p=" + URLEncoder.encode(p, "UTF-8").replace("+", "%20") + "&from=$from")

        private fun get(target: String): ByteArray {
            Socket().use { s ->
                s.connect(InetSocketAddress(host, port), 30_000)
                s.soTimeout = 60_000
                val out = s.getOutputStream()
                firstLine?.let { out.write(it) }
                out.write("GET $target HTTP/1.1\r\nHost: anibox\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
                out.flush()
                val input = s.getInputStream()
                val head = readHead(input) ?: throw IOException("No answer")
                val status = head.substringBefore("\r\n").split(' ').getOrNull(1)?.toIntOrNull() ?: 0
                if (status != 200) throw IOException("The other device answered $status")
                val len = head.split("\r\n").firstOrNull { it.startsWith("Content-Length:", ignoreCase = true) }
                    ?.substringAfter(':')?.trim()?.toLongOrNull() ?: -1L
                if (len > FILE_MAX) throw IOException("Too big")
                val body = ByteArrayOutputStream(if (len in 0..(8L * 1024 * 1024)) len.toInt() else 64 * 1024)
                val buf = ByteArray(64 * 1024)
                while (len < 0 || body.size() < len) {
                    val want = if (len < 0) buf.size else minOf(buf.size.toLong(), len - body.size()).toInt()
                    val got = input.read(buf, 0, want)
                    if (got < 0) break
                    body.write(buf, 0, got)
                    if (body.size() > FILE_MAX) throw IOException("Too big")
                }
                if (len >= 0 && body.size().toLong() != len) throw IOException("Cut off")
                return body.toByteArray()
            }
        }
    }

    // -- the puller ------------------------------------------------------------------------------------------------

    data class PullResult(val fetched: Int, val counts: Mirror.Counts, val library: String, val tookLibraryId: Boolean) {
        val changed: Boolean get() = counts.any || tookLibraryId
    }

    /**
     * Fetches [remote]'s new and changed files into [stage] (kept per device: journals then come only from the offset
     * already fetched). [own]: this device's own Sync folder (posters it has already aren't fetched). Returns the
     * remote's listing and how many files came. Writes nothing in [own].
     */
    @Throws(IOException::class)
    fun fetch(remote: Remote, stage: File, own: File): Pair<Listing, Int> {
        stage.mkdirs()
        val st = FileSyncFolder(stage)
        val l = remote.list()
        var fetched = 0
        for (e in l.files) {
            val f = File(stage, e.p)
            val dir = e.p.substringBefore('/', "")
            if ((dir == SyncEngine.POSTERS || dir == REPORTS) && File(own, e.p).isFile) continue // posters and reports are only added
            // 0.60.0 (review B16, PC linksync): a time from the other device is never later than now here, so a wrong
            // clock there can't make its library.json or hosts files win every time
            val mtime = clampTime(e.mtime)
            if (f.isFile && f.length() == e.size && f.lastModified() == mtime) continue
            if (dir.isNotEmpty()) st.ensureDir(dir)
            val have = if (f.isFile) f.length() else 0L
            // a journal that only grew: from the offset already here, with a little overlap that has to match (a
            // journal its owner rewrote meanwhile is fetched whole)
            val overlap = minOf(have, OVERLAP.toLong())
            val more = if (isJournal(e.p) && have in 1 until e.size) remote.file(e.p, have - overlap) else null
            val tail = if (more != null) st.readRange(e.p, have - overlap, overlap.toInt()) else null
            if (more != null && tail != null && more.size.toLong() == e.size - have + overlap &&
                more.copyOfRange(0, overlap.toInt()).contentEquals(tail)) {
                st.append(e.p, more.copyOfRange(overlap.toInt(), more.size))
            } else {
                val data = remote.file(e.p, 0)
                if (data.size.toLong() != e.size) continue
                st.replace(e.p, (if (dir.isEmpty()) "" else "$dir/") + ".${e.p.substringAfterLast('/')}.anibox-${Mirror.newId().take(6)}.tmp", data)
            }
            if (mtime > 0) f.setLastModified(mtime)
            fetched++
        }
        return l to fetched
    }

    /**
     * Applies [stage] (what [fetch] brought) to [own] with the mirror rules, one way: journals append, library.json and
     * hosts files newer wins, posters added. When the two library ids differ: [keptLibraryId] ([library]: the other
     * device's; [remoteHasLibrary]: its listing names a library.json).
     */
    @Throws(IOException::class)
    fun apply(stage: File, own: File, library: String, fetched: Int = 0, remoteHasLibrary: Boolean = true,
              keep: File? = null, peer: String = "", ownShare: (JSONObject) -> Boolean = { false }): PullResult {
        if (!own.isDirectory) throw IOException("No Sync folder here")
        val ownHad = File(own, SyncEngine.LIBRARY).isFile // before the mirror rules bring the other's
        val st = FileSyncFolder(stage)
        val mine = FileSyncFolder(own)
        val libBefore = mine.read(SyncEngine.LIBRARY)
        val timeBefore = File(own, SyncEngine.LIBRARY).lastModified()
        var counts = Mirror.mirror(st, mine, oneWay = true)
        // 0.64.4: a newer library.json from another device never takes this device's own shows away (the user's
        // Shield lost its 1,103 shows to a linked PC's empty library.json): they are put back, and the file counts as
        // new, so the other device gets them too
        val libAfter = mine.read(SyncEngine.LIBRARY)
        if (libAfter != null && !libAfter.contentEquals(libBefore ?: ByteArray(0))) {
            val kept = keepOwnShows(libBefore, libAfter, ownShare)
            val result = kept?.first ?: libAfter
            val tmp = ".${SyncEngine.LIBRARY}.anibox-${Mirror.newId().take(6)}.tmp"
            // 0.78.0 / PC 1.107: a file with 0 shows that left some out on purpose ("leftOut": every library of that
            // PC set to Only this PC) is a wanted library, not an empty one
            if (libBefore != null && listsNothing(result) && showCount(libBefore) > 0) {
                // 0.71.0 (the user's phone: PC 1.99.0's empty library.json was held, then "Take it" emptied the
                // phone's library away from home): a library with no shows is never taken over one with shows, and
                // not offered either
                mine.replace(SyncEngine.LIBRARY, tmp, libBefore)
                if (timeBefore > 0) mine.setModified(SyncEngine.LIBRARY, timeBefore)
                DebugLog.i("sync", "$peer's library.json lists no shows: not taken")
                counts = counts.copy(files = maxOf(0, counts.files - 1))
            } else if (keep != null && libBefore != null && muchSmaller(libBefore, result)) {
                // 0.66.0 (risk check R4): less than half the shows: this folder's own one stays, the user decides
                mine.replace(SyncEngine.LIBRARY, tmp, libBefore)
                if (timeBefore > 0) mine.setModified(SyncEngine.LIBRARY, timeBefore)
                hold(keep, libAfter, peer, showCount(libBefore))
                counts = counts.copy(files = maxOf(0, counts.files - 1))
            } else {
                if (keep != null && libBefore != null) keepBackup(File(keep, BACKUPS), libBefore)
                kept?.let { (merged, n) ->
                    mine.replace(SyncEngine.LIBRARY, tmp, merged)
                    DebugLog.i("sync", "A linked device's library.json came without $n show(s) from this device's own drives: they were kept")
                }
            }
        }
        // 0.71.0: this folder's library.json lists no shows (an empty one was taken), the other device's has some: it
        // is taken even when it is older, so an emptied library comes back by itself
        val staged = st.read(SyncEngine.LIBRARY)
        val nowMine = mine.read(SyncEngine.LIBRARY)
        if (staged != null && listsNothing(nowMine) && showCount(staged) > 0 && (nowMine == null || !staged.contentEquals(nowMine))) {
            if (keep != null && nowMine != null) keepBackup(File(keep, BACKUPS), nowMine)
            mine.replace(SyncEngine.LIBRARY, ".${SyncEngine.LIBRARY}.anibox-${Mirror.newId().take(6)}.tmp", staged)
            DebugLog.i("sync", "This device's library.json had no shows: $peer's with ${showCount(staged)} show(s) taken")
            counts = counts.copy(files = counts.files + 1)
        }
        var hosts = 0
        for (name in st.listFiles(Hosted.DIR)) {
            val p = "${Hosted.DIR}/$name"
            if (!allowed(p)) continue
            val tStage = Mirror.modified(st, p)
            val tOwn = Mirror.modified(mine, p)
            if (tStage > tOwn) {
                val data = st.read(p) ?: continue
                mine.ensureDir(Hosted.DIR)
                mine.replace(p, "${Hosted.DIR}/.$name.anibox-${Mirror.newId().take(6)}.tmp", data)
                mine.setModified(p, tStage)
                hosts++
            }
        }
        // 0.72.0 (gap review G3): other devices' reports are added (never replaced), the newest few per device kept
        var reports = 0
        for (name in st.listFiles(REPORTS)) {
            val p = "$REPORTS/$name"
            if (!allowed(p) || File(own, p).isFile) continue
            val data = st.read(p) ?: continue
            mine.ensureDir(REPORTS)
            mine.replace(p, "$REPORTS/.$name.anibox-${Mirror.newId().take(6)}.tmp", data)
            reports++
        }
        if (reports > 0) pruneReports(File(own, REPORTS))
        File(stage, REPORTS).listFiles()?.forEach { if (File(File(own, REPORTS), it.name).isFile) it.delete() }
        // staged posters are in the own folder now (or were there): not kept twice
        File(stage, SyncEngine.POSTERS).listFiles()?.forEach { if (File(File(own, SyncEngine.POSTERS), it.name).isFile) it.delete() }
        val took = takeLibraryId(mine, library, ownHad, remoteHasLibrary)
        return PullResult(fetched, counts.copy(files = counts.files + hosts + reports), library, took)
    }

    /** 0.72.0: the newest [io.github.patschgoo.anibox.debug.DeviceReports.KEEP] reports per device in [dir]; returns how many went. */
    fun pruneReports(dir: File): Int {
        val names = dir.listFiles()?.filter { it.isFile }?.map { it.name }.orEmpty()
        val devices = names.mapNotNull { REPORT_NAME.matchEntire(it)?.groupValues?.get(1) }.toSet()
        var gone = 0
        for (d in devices) for (n in io.github.patschgoo.anibox.debug.DeviceReports.toRemove(names, d)) if (File(dir, n).delete()) gone++
        return gone
    }

    private val REPORT_NAME = Regex("^(.+)-(\\d{8}-\\d{6})\\.txt$")

    /**
     * 0.64.4: [after] (another device's library.json, just taken) plus the shows [before] (this folder's own one) had
     * that this device built from its own drives (`"by": "home"`, an episode on a share [ownShare] says is here) and
     * [after] lacks, with their libraries and shares. Like the PC's `keep_device_shows`. Null when nothing is missing.
     */
    fun keepOwnShows(before: ByteArray?, after: ByteArray, ownShare: (JSONObject) -> Boolean): Pair<ByteArray, Int>? {
        val b = before?.let { runCatching { JSONObject(String(it, Charsets.UTF_8)) }.getOrNull() } ?: return null
        val a = runCatching { JSONObject(String(after, Charsets.UTF_8)) }.getOrNull() ?: return null
        fun objs(o: JSONObject, k: String): List<JSONObject> = o.optJSONArray(k)?.let { x -> (0 until x.length()).mapNotNull { x.optJSONObject(it) } }.orEmpty()
        val ownIds = objs(b, "shares").filter { runCatching { ownShare(it) }.getOrDefault(false) }.map { it.optString("id") }.filter { it.isNotEmpty() }.toSet()
        if (ownIds.isEmpty()) return null
        val have = objs(a, "shows").map { it.optString("id") }.toSet()
        val kept = objs(b, "shows").filter { s ->
            s.optString("by") == "home" && s.optString("id").isNotEmpty() && s.optString("id") !in have &&
                objs(s, "episodes").any { it.optString("share") in ownIds }
        }
        if (kept.isEmpty()) return null
        val shows = (objs(a, "shows") + kept).sortedBy { it.optString("id").lowercase() }
        a.put("shows", JSONArray(shows))
        val libs = objs(a, "libraries").toMutableList()
        val names = libs.map { it.optString("name") }.toMutableSet()
        val wanted = kept.map { it.optString("library") }.toSet()
        for (l in objs(b, "libraries")) if (l.optString("name") in wanted && names.add(l.optString("name"))) libs += l
        a.put("libraries", JSONArray(libs))
        val shares = objs(a, "shares").toMutableList()
        val shareIds = shares.map { it.optString("id") }.toMutableSet()
        val used = kept.flatMap { s -> objs(s, "episodes").map { it.optString("share") } }.toSet()
        for (sh in objs(b, "shares")) if (sh.optString("id") in used && shareIds.add(sh.optString("id"))) shares += sh
        a.put("shares", JSONArray(shares))
        if (a.optJSONObject("home") == null) b.optJSONObject("home")?.let { a.put("home", it) } // the PC keeps them too
        return a.toString().toByteArray(Charsets.UTF_8) to kept.size
    }

    // -- 0.66.0 / PC 1.94 (risk check R4): a much smaller library.json is held back, the last copies kept ----------
    const val SHRINK_MIN = 20
    const val KEEP_BACKUPS = 3
    const val HELD = "held-library.json"
    const val BACKUPS = "library-backups"

    /** What a held-back library.json was: who sent it, and the show counts of this folder's one and of theirs. */
    data class Held(val peer: String, val mine: Int, val theirs: Int, val at: Long)

    /** How many shows a library.json lists (-1 when it can't be read). */
    fun showCount(data: ByteArray?): Int {
        if (data == null || data.isEmpty()) return -1
        return runCatching { JSONObject(String(data, Charsets.UTF_8).removePrefix("\uFEFF")).optJSONArray("shows")?.length() ?: -1 }.getOrDefault(-1)
    }

    /** Shared cases `app/tests/shared/libraryshrink.json`: [after] lists fewer than half the shows of [before], which had at least [SHRINK_MIN]. */
    fun muchSmaller(before: ByteArray?, after: ByteArray?): Boolean {
        val b = showCount(before)
        val a = showCount(after).let { if (it >= 0) it + leftOut(after) else it }
        return b >= SHRINK_MIN && a < b / 2.0
    }

    /** 0.78.0 / PC 1.107: no shows and none left out on purpose (`"leftOut"`): an empty library.json. */
    fun listsNothing(data: ByteArray?): Boolean = showCount(data) <= 0 && leftOut(data) <= 0

    /** 0.72.0 / PC 1.102 (gap review G5): shows the writer left out on purpose ("Only this PC", `"leftOut"`). */
    fun leftOut(data: ByteArray?): Int {
        if (data == null || data.isEmpty()) return 0
        return runCatching { JSONObject(String(data, Charsets.UTF_8).removePrefix("\uFEFF")).optInt("leftOut", 0) }.getOrDefault(0).coerceAtLeast(0)
    }

    /** [data] (the library.json about to be replaced) into [folder], keeping the newest [keep] copies. */
    fun keepBackup(folder: File, data: ByteArray, keep: Int = KEEP_BACKUPS) {
        try {
            folder.mkdirs()
            val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss-SSS", java.util.Locale.ROOT).format(java.util.Date())
            File(folder, "library-$stamp.json").writeBytes(data)
            folder.listFiles { f -> f.isFile && f.name.startsWith("library-") && f.name.endsWith(".json") }
                ?.sortedBy { it.name }?.dropLast(keep)?.forEach { it.delete() }
        } catch (e: IOException) {
            DebugLog.w("sync", "library.json backup not written", e)
        }
    }

    private fun hold(keep: File, data: ByteArray, peer: String, mine: Int) {
        keep.mkdirs()
        File(keep, HELD).writeBytes(data)
        val theirs = maxOf(0, showCount(data))
        File(keep, "$HELD.info").writeText(JSONObject().put("peer", peer).put("mine", mine).put("theirs", theirs)
            .put("at", System.currentTimeMillis() / 1000).toString())
        DebugLog.w("sync", "$peer's library.json lists $theirs show(s), this one $mine: held back, not taken (Take it / Keep mine under AniBox Link)")
    }

    /** The held-back library.json's facts, or null. */
    fun held(keep: File): Held? {
        if (!File(keep, HELD).isFile) return null
        return runCatching {
            val o = JSONObject(File(keep, "$HELD.info").readText())
            Held(o.optString("peer"), o.optInt("mine"), o.optInt("theirs"), o.optLong("at"))
        }.getOrNull()
    }

    /**
     * Take the held library.json (it becomes this folder's, newest, so it goes on to the others) or keep this folder's
     * own one (made newest, so the linked devices take it back). False when nothing is held.
     */
    fun answerHeld(keep: File, own: File, take: Boolean): Boolean {
        val held = File(keep, HELD)
        if (!held.isFile) return false
        val target = File(own, SyncEngine.LIBRARY)
        if (take) {
            if (target.isFile) keepBackup(File(keep, BACKUPS), target.readBytes())
            FileSyncFolder(own).replace(SyncEngine.LIBRARY, ".${SyncEngine.LIBRARY}.anibox-${Mirror.newId().take(6)}.tmp", held.readBytes())
            DebugLog.i("sync", "The held library.json was taken by hand")
        } else if (target.isFile) {
            target.setLastModified(System.currentTimeMillis())
            DebugLog.i("sync", "Kept this device's library.json (it goes to the others now)")
        }
        held.delete()
        File(keep, "$HELD.info").delete()
        return true
    }

    /** Whether [l] (a linked device's listing) names a library.json. */
    fun hasLibrary(l: Listing): Boolean = l.files.any { it.p == SyncEngine.LIBRARY }

    /** [fetch] and [apply] in one go (the tests; the app applies under the sync lock). */
    @Throws(IOException::class)
    fun pull(remote: Remote, stage: File, own: File): PullResult {
        if (!own.isDirectory) throw IOException("No Sync folder here")
        val (l, n) = fetch(remote, stage, own)
        return apply(stage, own, l.library, n, hasLibrary(l))
    }

    /**
     * 1.83 / 0.53.0 (shared cases app/tests/shared/libraryid.json): the library id this copy keeps after a round with a
     * linked device. The side that already has a library.json keeps its id; only when both or neither have one, the
     * smaller id wins (no ping-pong). A fresh device never renames the others' library.
     */
    fun keptLibraryId(own: String, ownHas: Boolean, remote: String, remoteHas: Boolean): String = when {
        remote.isEmpty() -> own
        own.isEmpty() -> remote
        ownHas && !remoteHas -> own
        remoteHas && !ownHas -> remote
        else -> minOf(own, remote)
    }

    /** [keptLibraryId] written into [own]'s sync-id.json. True when [own] changed. */
    fun takeLibraryId(own: FileSyncFolder, remoteLibrary: String, ownHas: Boolean, remoteHas: Boolean): Boolean {
        if (remoteLibrary.isEmpty()) return false
        val id = SyncId.parse(own.read(Mirror.SYNC_ID)) ?: return false
        if (id.library.isEmpty()) return false
        val keep = keptLibraryId(id.library, ownHas, remoteLibrary, remoteHas)
        if (keep == id.library) return false
        DebugLog.i("sync", if (remoteHas && !ownHas) "This Sync folder has no library yet: it takes the linked device's library id"
            else "A linked device's Sync folder has the smaller library id: this one takes it")
        own.replace(Mirror.SYNC_ID, ".${Mirror.SYNC_ID}.anibox-${Mirror.newId().take(6)}.tmp", id.copy(library = keep).encode())
        return true
    }

    /** Two linked copies that both have a library (or neither): both take the smaller id. True when [own] changed. */
    fun smallerLibraryId(own: FileSyncFolder, remoteLibrary: String): Boolean = takeLibraryId(own, remoteLibrary, true, true)
}
