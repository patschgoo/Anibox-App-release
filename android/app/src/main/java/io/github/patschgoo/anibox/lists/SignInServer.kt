package io.github.patschgoo.anibox.lists

import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.SecureRandom
import kotlin.concurrent.thread

/**
 * A small page for the phone while signing in from the TV: the TV shows a QR code with this page's address
 * (home network only, a random key in the path, gone after 15 minutes or when done). The phone signs in on the
 * site itself and hands the result back here, so nothing is typed with the remote and the TV never sees a password.
 *
 * [page] draws the page for the given form fields (empty on the first visit); it returns the HTML.
 */
class SignInServer(private val page: (Map<String, String>) -> String) {
    private var socket: ServerSocket? = null
    val key: String = ByteArray(12).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
    @Volatile var port = 0
        private set
    private var started = 0L
    /** 0.67.1: a text offered as a real file at /<key>/file (Save as file; a blob link did nothing on the user's phone). */
    @Volatile var file: Pair<String, String>? = null

    fun start(): Int {
        val ss = ServerSocket(0, 8)
        socket = ss
        port = ss.localPort
        started = System.currentTimeMillis()
        thread(name = "anibox-signin", isDaemon = true) {
            while (!ss.isClosed) {
                val s = try { ss.accept() } catch (_: IOException) { break }
                if (System.currentTimeMillis() - started > MAX_MS) { s.close(); stop(); break }
                thread(name = "anibox-signin-page", isDaemon = true) { serve(s) }
            }
        }
        return port
    }

    fun stop() {
        try { socket?.close() } catch (_: IOException) {}
        socket = null
    }

    private fun serve(s: Socket) {
        s.use { sock ->
            try {
                sock.soTimeout = 15_000
                if (!homeNetwork(sock.inetAddress)) return
                val input = BufferedInputStream(sock.getInputStream())
                val line = readLine(input) ?: return
                val parts = line.split(' ')
                if (parts.size < 2) return
                val headers = HashMap<String, String>()
                while (true) {
                    val h = readLine(input) ?: return
                    if (h.isEmpty()) break
                    val i = h.indexOf(':')
                    if (i > 0) headers[h.substring(0, i).trim().lowercase()] = h.substring(i + 1).trim()
                }
                val out = sock.getOutputStream()
                val path = parts[1].substringBefore('?').trimEnd('/')
                val f = file
                if (f != null && path == "/$key/file") {
                    val bytes = f.second.toByteArray(Charsets.UTF_8)
                    out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Disposition: attachment; filename=\"${f.first}\"\r\n" +
                        "Cache-Control: no-store\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n").toByteArray())
                    out.write(bytes)
                    out.flush()
                    return
                }
                if (path != "/$key") {
                    out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                    return
                }
                val len = headers["content-length"]?.toIntOrNull()?.coerceIn(0, 64 * 1024) ?: 0
                val body = if (parts[0] == "POST" && len > 0) String(readN(input, len), Charsets.UTF_8) else ""
                val html = page(parseForm(body)).toByteArray(Charsets.UTF_8)
                out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nCache-Control: no-store\r\n" +
                    "Referrer-Policy: no-referrer\r\nContent-Length: ${html.size}\r\nConnection: close\r\n\r\n").toByteArray())
                out.write(html)
                out.flush()
            } catch (_: IOException) {
            }
        }
    }

    companion object {
        const val MAX_MS = 15 * 60_000L

        fun homeNetwork(a: InetAddress?): Boolean = when (a) {
            is Inet4Address -> a.isSiteLocalAddress || a.isLinkLocalAddress || a.isLoopbackAddress || a.address[0].toInt() and 0xFF == 100 && (a.address[1].toInt() and 0xC0) == 64
            is Inet6Address -> a.isLinkLocalAddress || a.isSiteLocalAddress || a.isLoopbackAddress || (a.address[0].toInt() and 0xFE) == 0xFC
            else -> false
        }

        fun parseForm(body: String): Map<String, String> = body.split('&').mapNotNull { p ->
            val kv = p.split('=', limit = 2)
            if (kv.size != 2) null else try { URLDecoder.decode(kv[0], "UTF-8") to URLDecoder.decode(kv[1], "UTF-8") } catch (_: IllegalArgumentException) { null }
        }.toMap()

        fun esc(s: String): String = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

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
}
