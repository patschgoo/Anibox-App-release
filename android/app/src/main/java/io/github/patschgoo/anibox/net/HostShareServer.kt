package io.github.patschgoo.anibox.net

import io.github.patschgoo.anibox.stream.LocalServer
import io.github.patschgoo.anibox.stream.MediaSource
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Share my files on this device (0.36.0, "Every device a host", step 3): answers your other devices on
 * [port] while it runs. Only home-network and Tailscale addresses are answered, every request carries the
 * [key] (kept in the Sync folder, which the drives' password guards), and only the videos [find] knows are
 * given out, read only, with byte ranges. The same answers as the PC's app/anibox/hostserve.py.
 */
class HostShareServer(
    private val key: String,
    private val find: (id: String) -> Pair<MediaSource, String>?,
    val port: Int = PORT,
    private val log: (String) -> Unit = {},
    /** 0.66.0 (risk check R5): HomeGate.allows (only at home or over Tailscale). */
    private val gate: (InetAddress?) -> Boolean = { true },
) {
    @Volatile private var socket: ServerSocket? = null
    private val threads = AtomicInteger()
    private val executor = Executors.newCachedThreadPool { r -> Thread(r, "anibox-host-${threads.incrementAndGet()}").apply { isDaemon = true } }
    private val open = Collections.synchronizedSet(HashSet<Socket>())

    val running: Boolean get() = socket?.isClosed == false

    /** The port it listens on (the system's pick when [port] is 0, in tests). */
    val boundPort: Int get() = socket?.localPort ?: port

    /** Starts listening; throws when the port is taken. */
    @Synchronized
    fun start() {
        if (running) return
        val ss = ServerSocket()
        ss.reuseAddress = true
        ss.bind(InetSocketAddress(port), 16)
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
            if (!allowed(s.inetAddress) || !gate(s.inetAddress) || open.size > 24) { try { s.close() } catch (_: IOException) {}; continue }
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
            val q = query(target.substringAfter('?', ""))
            when {
                method != "GET" && method != "HEAD" -> text(out, 405, "Method Not Allowed", method)
                !sameKey(q["k"] ?: "") -> text(out, 403, "Forbidden", method, "Wrong key.")
                path == "/anibox/ping" -> text(out, 200, "OK", method, "AniBox")
                path != "/anibox/file" -> text(out, 404, "Not Found", method, "Not here.")
                else -> {
                    val f = find(q["id"] ?: "")
                    if (f == null) text(out, 404, "Not Found", method, "That file isn't shared.")
                    else send(out, s, method == "HEAD", headers["range"], f.first, f.second)
                }
            }
            out.flush()
        } catch (_: IOException) {
        } catch (e: RuntimeException) {
            log("Share my files: a request failed (${e.javaClass.simpleName})")
        } finally {
            close(s)
        }
    }

    private fun sameKey(k: String) = key.isNotEmpty() && MessageDigest.isEqual(k.toByteArray(), key.toByteArray())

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
        src.open(first).use { copy(it, out, count) }
    }

    private fun copy(input: InputStream, out: OutputStream, count: Long) {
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

    companion object {
        const val PORT = 49640

        /** Home network, Tailscale and this device itself only. */
        fun allowed(a: InetAddress?): Boolean {
            if (a == null) return false
            if (a.isLoopbackAddress) return true
            val v4 = (a as? Inet4Address)?.hostAddress ?: return false
            return Reach.isHome(v4) || Reach.isTailscale(v4)
        }

        fun query(q: String): Map<String, String> = q.split('&').mapNotNull { p ->
            val i = p.indexOf('=')
            if (i <= 0) null else try {
                URLDecoder.decode(p.substring(0, i), "UTF-8") to URLDecoder.decode(p.substring(i + 1), "UTF-8")
            } catch (_: IllegalArgumentException) { null }
        }.toMap()
    }
}
