package io.github.patschgoo.anibox.net.link

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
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

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 4000; c.readTimeout = 4000
        return c.inputStream.use { String(it.readBytes().take(256 * 1024).toByteArray(), Charsets.UTF_8) }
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
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 4000; c.readTimeout = 4000
        c.requestMethod = "POST"; c.doOutput = true
        c.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
        c.setRequestProperty("SOAPAction", "\"$type#$action\"")
        c.outputStream.use { it.write(env) }
        if (c.responseCode >= 400) {
            val body = runCatching { c.errorStream?.use { String(it.readBytes().take(16 * 1024).toByteArray(), Charsets.UTF_8) } }.getOrNull().orEmpty()
            throw HttpCode(c.responseCode, Regex("<errorCode>\\s*(\\d+)\\s*</errorCode>").find(body)?.groupValues?.get(1)?.toIntOrNull() ?: 0)
        }
        return c.inputStream.use { String(it.readBytes().take(64 * 1024).toByteArray(), Charsets.UTF_8) }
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

    /** Takes the port back on every router that answers ("Ask the router to open a port" turned off). Blocking. */
    fun closePort(port: Int) {
        for (loc in runCatching { discover() }.getOrDefault(emptyList())) {
            try {
                val (url, type) = control(loc) ?: continue
                soap(url, type, "DeletePortMapping", linkedMapOf("NewRemoteHost" to "", "NewExternalPort" to port, "NewProtocol" to "UDP"))
            } catch (_: Exception) {
            }
        }
    }

    /** Asks for the UDP [port] for [ownIp]. Blocking (network). */
    fun openPort(port: Int, ownIp: String, describe: String = "AniBox Link"): Result {
        val locs = try { discover() } catch (_: Exception) { emptyList() }
        if (locs.isEmpty()) return Result("none", "", "No router answered for opening ports (UPnP is off or blocked).")
        val results = locs.map { openAt(it, port, ownIp, describe) }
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
