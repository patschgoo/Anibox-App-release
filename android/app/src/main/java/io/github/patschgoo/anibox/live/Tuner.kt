package io.github.patschgoo.anibox.live

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** A channel as Plex's guide sees it. */
data class LiveChannel(val number: Int, val name: String, val id: String)

/** One programme in the guide (unix seconds). */
data class Programme(
    val start: Double,
    val stop: Double,
    val title: String,
    val episode: String = "",
    val description: String = "",
    val season: Int? = null,
    val number: Int? = null,
    val isNew: Boolean = false,
    val repeat: Boolean = false,
    val film: Boolean = false,
)

/**
 * The stream to one viewer, watched: when a write has been stuck for [limitMs] (Plex stopped reading without
 * closing the connection), [stalled] says so and the tuner closes the connection, which frees the tuner, the wake
 * lock and the open file. A socket has no time limit for writing of its own.
 */
class WatchedOutput(private val out: OutputStream, private val now: () -> Long = System::currentTimeMillis) : OutputStream() {
    /** When the write that's running now began, 0 when none is. */
    @Volatile private var writing = 0L
    @Volatile var bytes = 0L
        private set

    private inline fun watched(n: Int, block: () -> Unit) {
        writing = now()
        try { block() } finally { writing = 0L }
        bytes += n
    }

    override fun write(b: Int) = watched(1) { out.write(b) }
    override fun write(b: ByteArray, off: Int, len: Int) = watched(len) { out.write(b, off, len) }
    override fun flush() = watched(0) { out.flush() }
    override fun close() = out.close()

    fun stalled(limitMs: Long): Boolean = writing.let { it != 0L && now() - it >= limitMs }
}

/** What the tuner asks the rest of the app. */
interface TunerBackend {
    fun channels(): List<LiveChannel>
    fun guide(channel: LiveChannel): List<Programme>
    /** Streams [channel] to [out] until the viewer goes or [stillWanted] says stop. */
    fun stream(channel: LiveChannel, out: OutputStream, stillWanted: () -> Boolean)
}

/**
 * A network TV tuner the way Plex Live TV & DVR knows it (an HDHomeRun: discover.json, lineup.json, a stream per
 * channel), plus the guide as XMLTV, like ErsatzTV does on a PC. It answers only this device and the home network,
 * never the internet. Plex adds it by this device's address and [port].
 */
class TunerServer(
    private val backend: TunerBackend,
    val deviceId: String,
    private val port: Int = DEFAULT_PORT,
    private val tuners: Int = 2,
    private val log: (String) -> Unit = {},
    /** 0.66.0 (risk check R6): addresses of a Plex server on another device that may use the tuner ("" = this device only). */
    private val plexElsewhere: () -> String = { "" },
) {
    companion object {
        const val DEFAULT_PORT = 8484
        const val NAME = "AniBox"

        /** A write stuck this long means the viewer is gone. */
        const val STALL_MS = 60_000L

        fun isCgnat(a: InetAddress?): Boolean {
            val b = (a as? Inet4Address)?.address ?: return false
            return (b[0].toInt() and 0xFF) == 100 && (b[1].toInt() and 0xC0) == 64
        }

        /**
         * Home-network and own addresses only (IPv4 private, link-local, loopback). 100.64/10 is Tailscale's range
         * but also what phone companies give out, so such a peer is let in only when it came in through a VPN
         * ([viaVpn]: the connection's own end sits on a tunnel interface).
         */
        fun allowed(peer: InetAddress?, viaVpn: Boolean = false): Boolean {
            if (peer == null) return false
            if (peer.isLoopbackAddress || peer.isSiteLocalAddress || peer.isLinkLocalAddress) return true
            return viaVpn && isCgnat(peer)
        }

        /**
         * 0.66.0 (risk check R6): the tuner answers only Plex. Plex runs on this device (the Shield): loopback or one of
         * this device's own addresses. A Plex server elsewhere only when its address is named in [others]
         * (comma or space separated).
         */
        fun fromPlex(peer: InetAddress?, others: String = ""): Boolean {
            if (peer == null) return false
            if (peer.isLoopbackAddress) return true
            if (others.split(',', ' ', ';').map { it.trim() }.any { it.isNotEmpty() && it == peer.hostAddress }) return true
            return try { java.net.NetworkInterface.getByInetAddress(peer) != null } catch (_: Exception) { false }
        }

        /** Tunnel interfaces as Android and Linux name them (Tailscale, WireGuard, other VPN apps). */
        fun isVpnInterface(name: String?): Boolean =
            name != null && listOf("tun", "tailscale", "wg", "utun", "ppp", "ipsec").any { name.lowercase().startsWith(it) }

        private fun viaVpn(local: InetAddress?): Boolean = try {
            local != null && isCgnat(local) && isVpnInterface(java.net.NetworkInterface.getByInetAddress(local)?.name)
        } catch (_: Exception) { false }

        /**
         * The numbers Plex sees for channels with these numbers ([wanted], 0 or less = none given): each its own.
         * A given number stays (the first channel that has it keeps it); the others get the lowest numbers still free.
         */
        fun guideNumbers(wanted: List<Int>): List<Int> {
            val taken = HashSet<Int>()
            val out = IntArray(wanted.size)
            for ((i, n) in wanted.withIndex()) if (n > 0 && taken.add(n)) out[i] = n
            var next = 1
            for (i in wanted.indices) {
                if (out[i] != 0) continue
                while (next in taken) next++
                out[i] = next
                taken += next
            }
            return out.toList()
        }

        private val LOOKUP = intArrayOf(0xA, 0x5, 0xF, 0x6, 0x7, 0xC, 0x1, 0xB, 0x9, 0x2, 0x8, 0xD, 0x4, 0x3, 0xE, 0x0)

        /** True when [id] passes an HDHomeRun's own device-id check. */
        fun validId(id: Long): Boolean {
            var c = 0
            for (i in 0 until 8) {
                val nib = ((id shr (28 - 4 * i)) and 0xF).toInt()
                c = c xor if (i % 2 == 0) LOOKUP[nib] else nib
            }
            return c == 0
        }

        /** A device id for this install that passes the check (the last digit is the check digit). */
        fun makeId(seed: Long): String {
            val head = (seed and 0xFFFFFFF0L) or 0x10000000L
            val id = (0L..15L).map { head or it }.first { validId(it) }
            return "%08X".format(id)
        }

        private val XMLTV_TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss Z").withZone(ZoneOffset.UTC)

        fun xmlEscape(s: String): String = buildString(s.length) {
            for (c in s) when {
                c == '&' -> append("&amp;"); c == '<' -> append("&lt;"); c == '>' -> append("&gt;")
                c == '"' -> append("&quot;")
                c.code < 0x20 && c != '\n' && c != '\t' -> append(' ')
                else -> append(c)
            }
        }

        fun channelXmlId(c: LiveChannel) = "${c.number}.anibox"

        /** The guide as XMLTV, what Plex reads as the "XMLTV guide". */
        fun xmltv(channels: List<Pair<LiveChannel, List<Programme>>>): String = buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<tv generator-info-name=\"AniBox\">\n")
            for ((c, _) in channels) {
                append("  <channel id=\"").append(channelXmlId(c)).append("\">\n")
                append("    <display-name>").append(c.number).append(' ').append(xmlEscape(c.name)).append("</display-name>\n")
                append("    <display-name>").append(c.number).append("</display-name>\n")
                append("    <display-name>").append(xmlEscape(c.name)).append("</display-name>\n")
                append("  </channel>\n")
            }
            for ((c, list) in channels) for (p in list) {
                append("  <programme start=\"").append(XMLTV_TIME.format(Instant.ofEpochSecond(p.start.toLong())))
                append("\" stop=\"").append(XMLTV_TIME.format(Instant.ofEpochSecond(p.stop.toLong())))
                append("\" channel=\"").append(channelXmlId(c)).append("\">\n")
                append("    <title lang=\"en\">").append(xmlEscape(p.title)).append("</title>\n")
                if (p.episode.isNotEmpty()) append("    <sub-title lang=\"en\">").append(xmlEscape(p.episode)).append("</sub-title>\n")
                if (p.description.isNotEmpty()) append("    <desc lang=\"en\">").append(xmlEscape(p.description)).append("</desc>\n")
                append("    <category lang=\"en\">").append(if (p.film) "Movie" else "Series").append("</category>\n")
                if (!p.film && p.number != null) {
                    append("    <episode-num system=\"xmltv_ns\">").append(((p.season ?: 1) - 1).coerceAtLeast(0)).append('.')
                        .append((p.number - 1).coerceAtLeast(0)).append(".</episode-num>\n")
                    append("    <episode-num system=\"onscreen\">S").append("%02d".format(p.season ?: 1)).append('E').append("%02d".format(p.number)).append("</episode-num>\n")
                }
                if (p.repeat) append("    <previously-shown/>\n")
                if (p.isNew) append("    <new/>\n")
                append("  </programme>\n")
            }
            append("</tv>\n")
        }
    }

    private var server: ServerSocket? = null
    private var pool: ExecutorService? = null
    private val active = AtomicInteger()
    private val asked = ArrayDeque<String>()

    /** What was asked lately (time, who, what, answer), newest last: what Plex did with the tuner. */
    fun requests(): List<String> = synchronized(asked) { asked.toList() }

    private fun noteRequest(peer: InetAddress?, req: Request?, answer: String) {
        val time = java.time.LocalTime.now().withNano(0)
        val line = "$time ${peer?.hostAddress ?: "?"} ${req?.method ?: "?"} ${req?.path ?: "?"} → $answer"
        synchronized(asked) { asked.addLast(line); while (asked.size > 40) asked.removeFirst() }
    }

    /** Takes one of the tuners, or false when all are in use (two viewers arriving at once can't both get the last). */
    private fun reserve(): Boolean {
        while (true) {
            val n = active.get()
            if (n >= tuners) return false
            if (active.compareAndSet(n, n + 1)) return true
        }
    }
    @Volatile private var running = false

    val isRunning get() = running

    /** How many viewers are tuned in right now. */
    val streaming get() = active.get()

    @Synchronized
    fun start() {
        if (running) return
        val ss = ServerSocket()
        ss.reuseAddress = true
        ss.bind(InetSocketAddress(port))
        server = ss
        val p = Executors.newCachedThreadPool { r -> Thread(r, "anibox-tuner").apply { isDaemon = true } }
        pool = p
        running = true
        p.execute { accept(ss) }
        log("Tuner listening on port $port")
    }

    @Synchronized
    fun stop() {
        running = false
        try { server?.close() } catch (_: Exception) {}
        server = null
        pool?.shutdownNow()
        pool = null
    }

    private fun accept(ss: ServerSocket) {
        while (running) {
            val s = try { ss.accept() } catch (_: Exception) { break }
            if (!allowed(s.inetAddress, viaVpn(s.localAddress))) {
                noteRequest(s.inetAddress, null, "refused (not the home network)")
                try { s.close() } catch (_: Exception) {}; continue
            }
            if (!fromPlex(s.inetAddress, runCatching { plexElsewhere() }.getOrDefault(""))) {
                noteRequest(s.inetAddress, null, "refused (not the Plex server; Live TV → Plex on another device)")
                try { s.close() } catch (_: Exception) {}; continue
            }
            try { pool?.execute { serve(s) } ?: s.close() } catch (_: Exception) { try { s.close() } catch (_: Exception) {} }
        }
    }

    private class Request(val method: String, val path: String, val query: String, val host: String)

    private fun readRequest(input: InputStream): Request? {
        val head = StringBuilder()
        while (head.length < 16_384) {
            val c = input.read()
            if (c < 0) return null
            head.append(c.toChar())
            if (head.endsWith("\r\n\r\n") || head.endsWith("\n\n")) break
        }
        val lines = head.lines()
        val parts = lines.firstOrNull()?.split(' ') ?: return null
        if (parts.size < 2) return null
        val target = parts[1]
        val host = lines.drop(1).firstOrNull { it.startsWith("host:", true) }?.substringAfter(':')?.trim().orEmpty()
        return Request(parts[0].uppercase(), target.substringBefore('?'), target.substringAfter('?', ""), host)
    }

    private fun serve(socket: Socket) {
        socket.use { s ->
            try {
                s.soTimeout = 15_000
                val req = readRequest(s.getInputStream()) ?: return
                val watched = WatchedOutput(s.getOutputStream())
                val out = BufferedOutputStream(watched, 64 * 1024)
                var answer = "200"
                fun reply(code: Int, reason: String, type: String, body: ByteArray) { answer = code.toString(); reply(out, code, reason, type, body) }
                val local = s.localAddress?.hostAddress?.takeIf { s.localAddress is Inet4Address } ?: "127.0.0.1"
                val base = "http://" + req.host.ifEmpty { "$local:$port" }
                when {
                    req.path == "/discover.json" || req.path == "/device.json" -> json(out, discover(base).toString())
                    req.path == "/lineup_status.json" -> json(out, JSONObject()
                        .put("ScanInProgress", 0).put("ScanPossible", 1).put("Source", "Cable").put("SourceList", JSONArray().put("Cable")).toString())
                    req.path == "/lineup.json" -> json(out, lineup(base).toString())
                    req.path == "/lineup.post" -> reply(out, 200, "OK", "text/plain", ByteArray(0))
                    req.path == "/device.xml" -> reply(out, 200, "OK", "application/xml", deviceXml(base).toByteArray())
                    req.path == "/xmltv.xml" || req.path == "/guide.xml" -> {
                        val body = xmltv(backend.channels().map { it to backend.guide(it) })
                        reply(out, 200, "OK", "application/xml; charset=utf-8", body.toByteArray(Charsets.UTF_8))
                    }
                    req.path.startsWith("/stream/") || req.path.startsWith("/auto/v") -> {
                        val number = req.path.substringAfterLast('/').removePrefix("v").toIntOrNull()
                        val channel = backend.channels().firstOrNull { it.number == number }
                        when {
                            channel == null -> reply(404, "Not Found", "text/plain", "No such channel".toByteArray())
                            req.method == "HEAD" -> head(out, 200, "OK", "video/mp2t", -1)
                            !reserve() -> reply(503, "All Tuners In Use", "text/plain", "All tuners are in use".toByteArray())
                            else -> {
                                noteRequest(s.inetAddress, req, "200, stream of channel ${channel.number} starts")
                                streamTo(s, out, watched, channel)
                                answer = "stream ended after ${watched.bytes / (1024 * 1024)} MB"
                            }
                        }
                    }
                    else -> reply(404, "Not Found", "text/plain", "Not found".toByteArray())
                }
                out.flush()
                noteRequest(s.inetAddress, req, answer)
            } catch (e: Exception) {
                noteRequest(s.inetAddress, null, "ended (${e.javaClass.simpleName})")
                log("Tuner request ended: ${e.javaClass.simpleName}")
            }
        }
    }

    /** Streams with a tuner already taken by [reserve]; gives it back at the end. */
    private fun streamTo(s: Socket, out: OutputStream, watched: WatchedOutput, channel: LiveChannel) {
        // A viewer that stops reading without hanging up would hold the tuner for hours: after a minute it's let go.
        val guard = Thread({
            try {
                while (!s.isClosed) {
                    Thread.sleep(5_000)
                    if (watched.stalled(STALL_MS)) {
                        log("Plex stopped reading channel ${channel.number}: connection closed")
                        try { s.close() } catch (_: Exception) {}
                    }
                }
            } catch (_: InterruptedException) {}
        }, "anibox-tuner-guard").apply { isDaemon = true }
        try {
            s.soTimeout = 0
            head(out, 200, "OK", "video/mp2t", -1)
            out.flush()
            guard.start()
            log("Plex tuned in to ${channel.number} ${channel.name}")
            backend.stream(channel, out) { running && !s.isClosed }
        } finally {
            guard.interrupt()
            active.decrementAndGet()
            log("Plex left ${channel.number} ${channel.name}")
        }
    }

    private fun discover(base: String) = JSONObject()
        .put("FriendlyName", NAME)
        .put("Manufacturer", "Silicondust")
        .put("ManufacturerURL", "https://github.com/patschgoo/Anibox-App-release")
        .put("ModelNumber", "HDTC-2US")
        .put("FirmwareName", "hdhomeruntc_atsc")
        .put("FirmwareVersion", "20200101")
        .put("TunerCount", tuners)
        .put("DeviceID", deviceId)
        .put("DeviceAuth", "anibox")
        .put("BaseURL", base)
        .put("LineupURL", "$base/lineup.json")

    private fun lineup(base: String) = JSONArray().also { a ->
        backend.channels().forEach { c ->
            a.put(JSONObject().put("GuideNumber", c.number.toString()).put("GuideName", c.name).put("URL", "$base/stream/${c.number}"))
        }
    }

    private fun deviceXml(base: String) = """<?xml version="1.0" encoding="UTF-8"?>
<root xmlns="urn:schemas-upnp-org:device-1-0">
  <URLBase>$base</URLBase>
  <specVersion><major>1</major><minor>0</minor></specVersion>
  <device>
    <deviceType>urn:schemas-upnp-org:device:MediaServer:1</deviceType>
    <friendlyName>$NAME</friendlyName>
    <manufacturer>Silicondust</manufacturer>
    <modelName>HDTC-2US</modelName>
    <modelNumber>HDTC-2US</modelNumber>
    <serialNumber>$deviceId</serialNumber>
    <UDN>uuid:anibox-$deviceId</UDN>
  </device>
</root>
"""

    private fun json(out: OutputStream, body: String) = reply(out, 200, "OK", "application/json", body.toByteArray(Charsets.UTF_8))

    private fun head(out: OutputStream, code: Int, reason: String, type: String, length: Long) {
        val h = StringBuilder("HTTP/1.1 $code $reason\r\nContent-Type: $type\r\nConnection: close\r\nCache-Control: no-cache\r\n")
        if (length >= 0) h.append("Content-Length: ").append(length).append("\r\n")
        h.append("\r\n")
        out.write(h.toString().toByteArray(Charsets.US_ASCII))
    }

    private fun reply(out: OutputStream, code: Int, reason: String, type: String, body: ByteArray) {
        head(out, code, reason, type, body.size.toLong())
        out.write(body)
    }
}
