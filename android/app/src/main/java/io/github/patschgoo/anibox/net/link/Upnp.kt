package io.github.patschgoo.anibox.net.link

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL

/**
 * Asks the home router to open AniBox Link's UDP port (UPnP IGD), for the Shield as the home base (0.40.0, map I42,
 * choice 2): then your other devices always reach it, also from mobile networks. The same rules as the PC's upnp.py:
 * every router that answers is tried (two FRITZ!Boxes both answer), a FRITZ!Box says yes only with "Permit independent
 * port sharing" ticked for this device, and an outside address that is a home address means a second router in front.
 */
object Upnp {
    data class Result(val state: String, val outside: String, val error: String) {
        val open: Boolean get() = state == "open"
    }

    private val SERVICES = listOf("urn:schemas-upnp-org:service:WANIPConnection:2", "urn:schemas-upnp-org:service:WANIPConnection:1",
        "urn:schemas-upnp-org:service:WANPPPConnection:1")
    const val LEASE = 3600

    private fun private(ip: String) = ip.isEmpty() || ip == "0.0.0.0" || LinkWire.privateIp(ip) ||
        (ip.startsWith("100.") && ip.split('.').getOrNull(1)?.toIntOrNull()?.let { it in 64..127 } == true)

    fun discover(timeoutMs: Int = 2500): List<String> {
        val msg = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\n" +
            "ST: urn:schemas-upnp-org:device:InternetGatewayDevice:1\r\n\r\n").toByteArray(Charsets.US_ASCII)
        val out = ArrayList<String>()
        DatagramSocket().use { s ->
            s.soTimeout = timeoutMs
            s.send(DatagramPacket(msg, msg.size, InetSocketAddress(InetAddress.getByName("239.255.255.250"), 1900)))
            val end = System.currentTimeMillis() + timeoutMs
            val buf = ByteArray(4096)
            while (System.currentTimeMillis() < end) {
                val p = DatagramPacket(buf, buf.size)
                try { s.receive(p) } catch (_: Exception) { break }
                val text = String(buf, 0, p.length, Charsets.ISO_8859_1)
                Regex("(?im)^location:\\s*(\\S+)").find(text)?.groupValues?.get(1)?.let { if (it !in out) out += it }
            }
        }
        return out.take(4)
    }

    /**
     * One HTTP request to the router over a plain socket (0.41.0). Android's HttpURLConnection refuses plain http to
     * anything but 127.0.0.1 in this app (res/xml/network_security_config.xml), and routers speak only plain http
     * here, so with it no router was ever asked. Only literal home addresses are called (never a name, never the
     * internet): the address comes from whoever answered the search on the home network.
     */
    internal fun http(url: String, method: String = "GET", headers: Map<String, String> = emptyMap(), body: ByteArray? = null, max: Int = 256 * 1024): Pair<Int, String> {
        val u = URL(url)
        val host = u.host.orEmpty()
        if (u.protocol != "http" || LinkWire.parseAddr("$host:1") == null || !(LinkWire.privateIp(host) || host.startsWith("127."))) {
            throw IOException("Not a router at a home address: $host")
        }
        val port = if (u.port > 0) u.port else 80
        return Socket().use { s ->
            s.connect(InetSocketAddress(InetAddress.getByName(host), port), 4000)
            s.soTimeout = 4000
            val head = StringBuilder().append(method).append(' ').append(u.file.ifEmpty { "/" }).append(" HTTP/1.1\r\n")
                .append("Host: ").append(host).append(':').append(port).append("\r\n")
                .append("User-Agent: AniBox UPnP/1.1\r\n")
            for ((k, v) in headers) head.append(k).append(": ").append(v).append("\r\n")
            if (body != null) head.append("Content-Length: ").append(body.size).append("\r\n")
            head.append("Connection: close\r\n\r\n")
            val out = s.getOutputStream()
            out.write(head.toString().toByteArray(Charsets.ISO_8859_1))
            if (body != null) out.write(body)
            out.flush()
            val all = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            val input = s.getInputStream()
            while (all.size() < max + 16 * 1024) {
                val n = try { input.read(buf) } catch (e: java.net.SocketTimeoutException) { if (all.size() > 0) -1 else throw e }
                if (n < 0) break
                all.write(buf, 0, n)
                if (complete(all.toByteArray())) break
            }
            parse(all.toByteArray(), max)
        }
    }

    private fun headEnd(raw: ByteArray): Int {
        for (i in 0..raw.size - 4) if (raw[i] == 13.toByte() && raw[i + 1] == 10.toByte() && raw[i + 2] == 13.toByte() && raw[i + 3] == 10.toByte()) return i
        return -1
    }

    private fun headerOf(head: String, name: String): String =
        head.lineSequence().firstOrNull { it.substringBefore(':').trim().equals(name, ignoreCase = true) && it.contains(':') }?.substringAfter(':')?.trim().orEmpty()

    /** The whole answer is here (by Content-Length, or the last chunk), so the read needn't wait for the router to close. */
    private fun complete(raw: ByteArray): Boolean {
        val e = headEnd(raw)
        if (e < 0) return false
        val head = String(raw, 0, e, Charsets.ISO_8859_1)
        val len = headerOf(head, "Content-Length").toIntOrNull()
        if (len != null) return raw.size - (e + 4) >= len
        if (headerOf(head, "Transfer-Encoding").contains("chunked", ignoreCase = true)) {
            val tail = String(raw, maxOf(e + 2, raw.size - 7), raw.size - maxOf(e + 2, raw.size - 7), Charsets.ISO_8859_1)
            return tail.endsWith("\r\n0\r\n\r\n")
        }
        return false
    }

    /** (status code, body text) of a raw HTTP answer; chunked bodies are put together. */
    internal fun parse(raw: ByteArray, max: Int = 256 * 1024): Pair<Int, String> {
        val e = headEnd(raw)
        if (e < 0) throw IOException("The router's answer was cut off.")
        val head = String(raw, 0, e, Charsets.ISO_8859_1)
        val code = head.lineSequence().firstOrNull()?.split(' ')?.getOrNull(1)?.toIntOrNull() ?: throw IOException("A strange answer from the router.")
        var body = raw.copyOfRange(e + 4, raw.size)
        if (headerOf(head, "Transfer-Encoding").contains("chunked", ignoreCase = true)) {
            val out = ByteArrayOutputStream()
            var i = 0
            while (i < body.size) {
                var j = i
                while (j + 1 < body.size && !(body[j] == 13.toByte() && body[j + 1] == 10.toByte())) j++
                if (j + 1 >= body.size) break
                val n = String(body, i, j - i, Charsets.ISO_8859_1).substringBefore(';').trim().toIntOrNull(16) ?: break
                if (n <= 0) break
                val from = j + 2
                val to = minOf(body.size, from + n)
                out.write(body, from, to - from)
                i = to + 2
            }
            body = out.toByteArray()
        } else {
            headerOf(head, "Content-Length").toIntOrNull()?.let { if (it >= 0 && it < body.size) body = body.copyOf(it) }
        }
        return code to String(body, 0, minOf(body.size, max), Charsets.UTF_8)
    }

    private fun get(url: String): String {
        val (code, text) = http(url)
        if (code >= 400) throw HttpCode(code)
        return text
    }

    fun control(location: String): Pair<String, String>? {
        val xml = get(location)
        val base = Regex("<URLBase>\\s*([^<]+)</URLBase>").find(xml)?.groupValues?.get(1)?.trim() ?: location
        for (m in Regex("(?s)<service>(.*?)</service>").findAll(xml)) {
            val body = m.groupValues[1]
            val type = Regex("<serviceType>\\s*([^<]+)</serviceType>").find(body)?.groupValues?.get(1)?.trim().orEmpty()
            val url = Regex("<controlURL>\\s*([^<]+)</controlURL>").find(body)?.groupValues?.get(1)?.trim().orEmpty()
            if (type in SERVICES && url.isNotEmpty()) return URL(URL(base), url).toString() to type
        }
        return null
    }

    fun soap(url: String, type: String, action: String, args: Map<String, Any>): String {
        val body = args.entries.joinToString("") { "<${it.key}>${it.value}</${it.key}>" }
        val env = ("<?xml version=\"1.0\"?><s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" " +
            "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body><u:$action xmlns:u=\"$type\">$body</u:$action></s:Body></s:Envelope>")
            .toByteArray(Charsets.UTF_8)
        val (code, text) = http(url, "POST", linkedMapOf("Content-Type" to "text/xml; charset=\"utf-8\"", "SOAPAction" to "\"$type#$action\""), env, 64 * 1024)
        if (code >= 400) throw HttpCode(code, Regex("<errorCode>\\s*(\\d+)\\s*</errorCode>").find(text)?.groupValues?.get(1)?.toIntOrNull() ?: 0)
        return text
    }

    /** A refused call: the HTTP [code] and the UPnP [fault] (718 = port taken, 725 = only ports without an end time). */
    class HttpCode(val code: Int, val fault: Int = 0) : java.io.IOException("HTTP $code")

    /** This device's address on the router's network (the one the router sees), or "". */
    fun ownIpToward(location: String): String = try {
        DatagramSocket().use { s ->
            s.connect(InetSocketAddress(URL(location).host, 1900)) // nothing is sent: only picks the way out
            s.localAddress?.hostAddress.orEmpty().takeIf { it != "0.0.0.0" && !it.contains(':') }.orEmpty()
        }
    } catch (_: Exception) { "" }

    private fun add(url: String, type: String, port: Int, ownIp: String, describe: String) {
        val args = linkedMapOf<String, Any>("NewRemoteHost" to "", "NewExternalPort" to port, "NewProtocol" to "UDP",
            "NewInternalPort" to port, "NewInternalClient" to ownIp, "NewEnabled" to 1, "NewPortMappingDescription" to describe,
            "NewLeaseDuration" to LEASE)
        try {
            soap(url, type, "AddPortMapping", args)
        } catch (e: HttpCode) {
            if (e.fault != 725) throw e
            args["NewLeaseDuration"] = 0 // 725: this router only keeps ports open without an end time
            soap(url, type, "AddPortMapping", args)
        }
    }

    // -- 0.60.0 (review B4): ports this app opened are remembered, so a crash's leftover is taken back next start -------

    /** Where the opened ports are kept (AniBoxApp sets it; null in tests: nothing is kept). */
    @Volatile var openedFile: java.io.File? = null
    private val lock = Any()
    /** Opened by this run of the app (never taken back by [cleanUp]). */
    private val openedNow = HashSet<Int>()
    /** The routers to ask (tests replace it). */
    @Volatile internal var routers: () -> List<String> = { discover() }

    private fun opened(): MutableSet<Int> {
        val f = openedFile ?: return HashSet()
        return runCatching {
            val a = org.json.JSONArray(f.readText())
            (0 until a.length()).map { a.getInt(it) }.filter { it in 1..65535 }.toMutableSet()
        }.getOrDefault(HashSet())
    }

    private fun saveOpened(ports: Set<Int>) {
        val f = openedFile ?: return
        runCatching {
            if (ports.isEmpty()) f.delete() else {
                val tmp = java.io.File(f.path + ".tmp")
                tmp.writeText(org.json.JSONArray(ports.sorted()).toString())
                if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
            }
        }
    }

    /**
     * Takes back the router ports a previous run opened and didn't close (it ended or crashed; a router that only keeps
     * ports without an end time keeps them forever). Ports this run opened stay. Blocking (network); call once at start.
     */
    fun cleanUp() {
        synchronized(lock) {
            val left = opened() - openedNow
            if (left.isEmpty()) return
            for (port in left) closeNow(port)
            saveOpened(openedNow.toSet())
        }
    }

    /** Takes the port back on every router that answers ("Ask the router to open a port" turned off). Blocking. */
    fun closePort(port: Int) {
        synchronized(lock) {
            closeNow(port)
            openedNow -= port
            saveOpened(opened() - port)
        }
    }

    private fun closeNow(port: Int) {
        for (loc in runCatching { routers() }.getOrDefault(emptyList())) {
            try {
                val (url, type) = control(loc) ?: continue
                soap(url, type, "DeletePortMapping", linkedMapOf("NewRemoteHost" to "", "NewExternalPort" to port, "NewProtocol" to "UDP"))
            } catch (_: Exception) {
            }
        }
    }

    /** Asks for the UDP [port] for [ownIp]. Blocking (network). */
    fun openPort(port: Int, ownIp: String, describe: String = "AniBox Link"): Result = synchronized(lock) {
        val locs = try { routers() } catch (_: Exception) { emptyList() }
        if (locs.isEmpty()) return Result("none", "", "No router answered for opening ports (UPnP is off or blocked).")
        val results = locs.map { openAt(it, port, ownIp, describe) }
        if (results.any { it.state == "open" || it.state == "double" }) { // a mapping was added: remembered until closed
            openedNow += port
            saveOpened(opened() + port)
        }
        for (want in listOf("open", "double", "taken", "refused", "none")) results.firstOrNull { it.state == want }?.let { return it }
        return results.first()
    }

    internal fun openAt(loc: String, port: Int, ownIp0: String, describe: String): Result {
        val ownIp = ownIpToward(loc).ifEmpty { ownIp0 } // the address on this router's network
        var outside = ""
        try {
            val (url, type) = control(loc) ?: return Result("none", "", "The router doesn't offer opening ports.")
            outside = runCatching { Regex("<NewExternalIPAddress>([^<]*)<").find(soap(url, type, "GetExternalIPAddress", emptyMap()))?.groupValues?.get(1)?.trim().orEmpty() }.getOrDefault("")
            add(url, type, port, ownIp, describe)
        } catch (e: HttpCode) {
            if (e.fault == 718) return Result("taken", "", "Another device already uses UDP port $port on the router. Let only one device (the Shield) ask for the port.")
            return Result("refused", "", "The router said no (${e.code}). On a FRITZ!Box tick “Permit independent port sharing” for this device.")
        } catch (e: Exception) {
            return Result("none", "", "The router didn't answer: ${e.message}")
        }
        if (outside.isNotEmpty() && private(outside)) {
            return Result("double", outside, "A second router sits in front (this one's outside address is $outside). Open UDP port $port on the front router for this device by hand.")
        }
        return Result("open", outside, "")
    }
}
