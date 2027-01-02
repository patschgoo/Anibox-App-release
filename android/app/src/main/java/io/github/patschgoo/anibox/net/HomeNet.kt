package io.github.patschgoo.anibox.net

/**
 * Which network this device is on, so "Always accept … only at home" knows home (0.46.0 / PC homenet.py, map I45).
 * A network is named by its router's UPnP UUID (`router:<uuid>`; two routers in one house both count), else by this
 * device's /24 home network (`net:192.168.178.0/24`, weaker). 0.48.0 (security review #2): only the answer of the
 * Wi-Fi's (or wired network's) default gateway counts, asked on that network even while a VPN runs, and a /24 never
 * lets "Always accept" link anyone by itself ([isHome] strong). Nothing of this leaves the device.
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

    /**
     * The UUIDs of the routers that answer a UPnP search on the Wi-Fi or wired network (0.48.0: not through a VPN),
     * only from that network's default gateway. Blocking (about 2 s).
     */
    fun routerIds(context: android.content.Context, timeoutMs: Int = 2000): List<String> = try {
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        val net = cm?.allNetworks?.firstOrNull { n ->
            val caps = cm.getNetworkCapabilities(n)
            caps != null && !caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) &&
                (caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET))
        }
        val gw = net?.let { n -> cm.getLinkProperties(n)?.routes?.firstOrNull { it.isDefaultRoute && it.gateway is java.net.Inet4Address }?.gateway?.hostAddress }
        if (net == null || gw.isNullOrEmpty()) emptyList() else routerIds(gw, timeoutMs) { s -> net.bindSocket(s) }
    } catch (_: Exception) {
        emptyList()
    }

    /** The search itself: only answers from [gateway] count; [prepare] binds the socket to the right network. */
    fun routerIds(gateway: String, timeoutMs: Int = 2000, target: java.net.InetSocketAddress = SSDP,
                  prepare: (java.net.DatagramSocket) -> Unit = {}): List<String> = try {
        val msg = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\n" +
            "ST: urn:schemas-upnp-org:device:InternetGatewayDevice:1\r\n\r\n").toByteArray(Charsets.US_ASCII)
        val out = ArrayList<String>()
        java.net.DatagramSocket().use { s ->
            prepare(s)
            s.soTimeout = timeoutMs
            s.send(java.net.DatagramPacket(msg, msg.size, target))
            val end = System.currentTimeMillis() + timeoutMs
            val buf = ByteArray(4096)
            while (System.currentTimeMillis() < end && out.size < 4) {
                val p = java.net.DatagramPacket(buf, buf.size)
                try { s.receive(p) } catch (_: Exception) { break }
                if (p.address?.hostAddress != gateway) continue
                val id = usnId(String(buf, 0, p.length, Charsets.ISO_8859_1))
                if (id.isNotEmpty() && id !in out) out += id
            }
        }
        out
    } catch (_: Exception) {
        emptyList()
    }

    private val SSDP by lazy { java.net.InetSocketAddress(java.net.InetAddress.getByName("239.255.255.250"), 1900) }

    @Volatile private var cached: Triple<Long, String, List<String>>? = null

    /** This network's names: its routers, else its /24 network (cached for a minute). Blocking. */
    fun networkIds(localIp: String, routers: () -> List<String>, fresh: Boolean = false): List<String> {
        val c = cached
        if (!fresh && c != null && c.second == localIp && c.third.isNotEmpty() && System.currentTimeMillis() - c.first < CACHE_MS) return c.third
        val ids = routers().ifEmpty { listOf(subnetId(localIp)).filter { it.isNotEmpty() } }
        cached = Triple(System.currentTimeMillis(), localIp, ids)
        return ids
    }

    fun clearCache() { cached = null }

    /** Whether this network is one of the homes; [strong]: only a router's UUID counts (Always accept). */
    /**
     * Once a router's UUID is among the homes, a /24 network alone counts no more (review SEC-005, like the PC's
     * homenet.is_home: every FRITZ!Box on default settings has the same one).
     */
    fun isHome(current: List<String>, homes: List<String>, strong: Boolean = false): Boolean {
        val routers = strong || homes.any { it.startsWith("router:") }
        return current.any { it in homes && (!routers || it.startsWith("router:")) }
    }

    /** Whether [ip] is on [localIp]'s own home /24 network (Always accept only links devices next to it). */
    fun sameNet(ip: String, localIp: String): Boolean = subnetId(ip).let { it.isNotEmpty() && it == subnetId(localIp) }

    fun addHome(current: List<String>, homes: List<String>): List<String> =
        (homes.filter { it !in current } + current.filter { it.isNotEmpty() }).takeLast(MAX_HOMES)

    fun forget(current: List<String>, homes: List<String>): List<String> = homes.filter { it !in current }
}
