package io.github.patschgoo.anibox.net

import io.github.patschgoo.anibox.stream.MediaSource
import io.github.patschgoo.anibox.sync.HostInfo
import io.github.patschgoo.anibox.sync.QrCode
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.net.URLEncoder

/**
 * Asking a device that shares its own files (Share my files, 0.36.0): the PC while AniBox runs there with the
 * switch on, or a phone. `GET /anibox/ping?k=` says it's there; `GET /anibox/file?id=&k=[&sub=]` gives the file
 * with byte ranges (app/anibox/hostserve.py and [HostShareServer]).
 */
object HostLink {
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /** [address] with its port when it carries one ("127.0.0.1:50123" = AniBox Link's local port, 0.40.0). */
    private fun at(address: String, h: HostInfo) = if (address.contains(':')) address else "$address:${h.port}"

    fun fileUrl(address: String, h: HostInfo, ref: String, sub: String = ""): String =
        "http://${at(address, h)}/anibox/file?id=${enc(ref)}&k=${enc(h.key)}" + (if (sub.isNotEmpty()) "&sub=${enc(sub)}" else "")

    /** True when [address] answers as an AniBox host with this key. */
    fun answers(address: String, h: HostInfo, timeoutMs: Int = 1500): Boolean = try {
        MiniHttp.get("http://${at(address, h)}/anibox/ping?k=${enc(h.key)}", timeoutMs = timeoutMs).use { r ->
            r.code == 200 && ByteArray(16).let { b -> String(b, 0, maxOf(0, r.body.read(b)), Charsets.UTF_8) } == "AniBox"
        }
    } catch (_: IOException) {
        false
    }

    /** The first of the host's addresses (home first, then Tailscale) that answers, or null. */
    fun reach(h: HostInfo, timeoutMs: Int = 1500): String? =
        listOf(h.address, h.tailscale).filter { it.isNotEmpty() }.firstOrNull { answers(it, h, timeoutMs) }
            ?: runCatching { viaLink(h) }.getOrNull()?.let { "127.0.0.1:$it" }?.takeIf { answers(it, h, 25_000) } // the link may still be finding the device (~20 s)

    /** AniBox Link (0.40.0): a local port that leads to that device's Share my files server, or null. */
    @Volatile var viaLink: (HostInfo) -> Int? = { null }

    /** The file's size from a HEAD request, or -1. */
    fun size(url: String, timeoutMs: Int = 5000): Long = try {
        MiniHttp.get(url, head = true, timeoutMs = timeoutMs).use { r -> if (r.code == 200) r.length else -1L }
    } catch (_: IOException) {
        -1L
    }
}

/** A file on a sharing device, read from any position with a Range request (for the player's [LocalServer]). */
class HttpSource(private val url: String, override val length: Long) : MediaSource {
    override fun open(offset: Long): InputStream {
        val r = MiniHttp.get(url, from = offset, timeoutMs = 8000, readMs = 30_000)
        if (r.code != 200 && r.code != 206) {
            r.close()
            throw IOException("The device that shares this file answered ${r.code}.")
        }
        if (offset > 0 && r.code == 200) { // no ranges there: skip to the place by hand
            var left = offset
            while (left > 0) {
                val n = r.body.skip(left)
                if (n <= 0) break
                left -= n
            }
        }
        return object : FilterInputStream(r.body) {
            override fun close() = r.close()
        }
    }
}

/**
 * The few lines of HTTP/1.1 the hosts need, over a plain socket. Only for home and Tailscale addresses: the app's
 * network security config keeps every other connection HTTPS-only (it can't name address ranges), and a host
 * answers only with its key, so nothing else can be reached through this.
 */
object MiniHttp {
    class Answer(val code: Int, val length: Long, val body: InputStream, private val socket: Socket) : java.io.Closeable {
        override fun close() { try { socket.close() } catch (_: IOException) {} }
    }

    fun get(url: String, head: Boolean = false, from: Long = 0, timeoutMs: Int = 5000, readMs: Int = timeoutMs): Answer {
        val u = URL(url)
        if (u.protocol != "http" || !QrCode.isIpv4(u.host) || !(Reach.isHome(u.host) || Reach.isTailscale(u.host) || u.host.startsWith("127."))) throw IOException("Only devices at home or on Tailscale.")
        val socket = Socket()
        try {
            socket.connect(InetSocketAddress(u.host, if (u.port > 0) u.port else 80), timeoutMs)
            socket.soTimeout = readMs
            val req = StringBuilder()
                .append(if (head) "HEAD " else "GET ").append(u.file.ifEmpty { "/" }).append(" HTTP/1.1\r\n")
                .append("Host: ").append(u.host).append(':').append(u.port).append("\r\n")
                .append(if (from > 0) "Range: bytes=$from-\r\n" else "")
                .append("Connection: close\r\n\r\n")
            socket.getOutputStream().apply { write(req.toString().toByteArray(Charsets.ISO_8859_1)); flush() }
            val input = BufferedInputStream(socket.getInputStream(), 64 * 1024)
            val status = line(input) ?: throw IOException("No answer.")
            val code = status.split(' ').getOrNull(1)?.toIntOrNull() ?: throw IOException("A strange answer.")
            var length = -1L
            while (true) {
                val l = line(input) ?: break
                if (l.isEmpty()) break
                val i = l.indexOf(':')
                if (i > 0 && l.substring(0, i).trim().equals("Content-Length", ignoreCase = true)) length = l.substring(i + 1).trim().toLongOrNull() ?: -1L
            }
            return Answer(code, length, if (head) ByteArrayInputStream(ByteArray(0)) else input, socket)
        } catch (e: IOException) {
            try { socket.close() } catch (_: IOException) {}
            throw e
        }
    }

    private fun line(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(b.toChar())
            if (sb.length > 8192) throw IOException("A header line is too long.")
        }
    }
}
