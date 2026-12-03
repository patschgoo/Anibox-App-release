package io.github.patschgoo.anibox.net

/**
 * Which network this device is on, so "Always accept … only at home" knows home (0.46.0 / PC homenet.py, map I45).
 * A network is named by its router's UPnP UUID (`router:<uuid>`; two routers in one house both count), else by this
 * device's /24 home network (`net:192.168.178.0/24`, weaker). Nothing of this leaves the device.
 */
object HomeNet {
    const val MAX_HOMES = 8
    private const val CACHE_MS = 60_000L
    private val UUID = Regex("(?im)^usn:\\s*uuid:([0-9a-z-]{8,64})")

    /** `router:<uuid>` from one UPnP answer, or "". */
    fun usnId(answer: String): String = UUID.find(answer)?.groupValues?.get(1)?.lowercase()?.let { "router:$it" }.orEmpty()

    /** `net:a.b.c.0/24` for a home-network address (Reach.isHome's four ranges), else "". */
    fun subnetId(ip: String): String {
        val a = ip.trim()
        if (!Reach.isHome(a)) return ""
        val p = a.split('.')
        return "net:${p[0]}.${p[1]}.${p[2]}.0/24"
    }

    /** The UUIDs of the routers that answer a UPnP search here. Blocking (about 2 s). */
    fun routerIds(timeoutMs: Int = 2000): List<String> = try {
        val msg = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\n" +
            "ST: urn:schemas-upnp-org:device:InternetGatewayDevice:1\r\n\r\n").toByteArray(Charsets.US_ASCII)
        val out = ArrayList<String>()
        java.net.DatagramSocket().use { s ->
            s.soTimeout = timeoutMs
            s.send(java.net.DatagramPacket(msg, msg.size, java.net.InetSocketAddress(java.net.InetAddress.getByName("239.255.255.250"), 1900)))
            val end = System.currentTimeMillis() + timeoutMs
            val buf = ByteArray(4096)
            while (System.currentTimeMillis() < end && out.size < 4) {
                val p = java.net.DatagramPacket(buf, buf.size)
                try { s.receive(p) } catch (_: Exception) { break }
                val id = usnId(String(buf, 0, p.length, Charsets.ISO_8859_1))
                if (id.isNotEmpty() && id !in out) out += id
            }
        }
        out
    } catch (_: Exception) {
        emptyList()
    }

    @Volatile private var cached: Triple<Long, String, List<String>>? = null

    /** This network's names: its routers, else its /24 network (cached for a minute). Blocking. */
    fun networkIds(localIp: String, routers: () -> List<String> = { routerIds() }, fresh: Boolean = false): List<String> {
        val c = cached
        if (!fresh && c != null && c.second == localIp && c.third.isNotEmpty() && System.currentTimeMillis() - c.first < CACHE_MS) return c.third
        val ids = routers().ifEmpty { listOf(subnetId(localIp)).filter { it.isNotEmpty() } }
        cached = Triple(System.currentTimeMillis(), localIp, ids)
        return ids
    }

    fun clearCache() { cached = null }

    fun isHome(current: List<String>, homes: List<String>): Boolean = current.any { it in homes }

    fun addHome(current: List<String>, homes: List<String>): List<String> =
        (homes.filter { it !in current } + current.filter { it.isNotEmpty() }).takeLast(MAX_HOMES)

    fun forget(current: List<String>, homes: List<String>): List<String> = homes.filter { it !in current }
}
