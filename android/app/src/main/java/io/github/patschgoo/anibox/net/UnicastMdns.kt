package io.github.patschgoo.anibox.net

import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException

/**
 * Finding AniBox devices when multicast doesn't get through (cross-check of review #7, 0.35): the same
 * DNS-SD question as Android's NsdManager asks, sent to every address of the home network one by one
 * ("legacy unicast" mDNS, RFC 6762 §6.7: a question from a port other than 5353 is answered straight back).
 * The PC does the same in nearby.py `sweep_targets`. Pure parts ([query], [parse]) are tested on the JVM.
 */
object UnicastMdns {
    private const val SERVICE = "_anibox._tcp.local"
    private const val TYPE_A = 1
    private const val TYPE_PTR = 12
    private const val TYPE_TXT = 16
    private const val TYPE_SRV = 33

    /** One answer: the TXT lines of an instance and the address it came from. */
    data class Answer(val txt: Map<String, String>, val address: String)

    /** The question: PTR for `_anibox._tcp.local`, asking for a unicast answer (QU bit). */
    fun query(id: Int = 0): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf((id shr 8).toByte(), id.toByte(), 0, 0, 0, 1, 0, 0, 0, 0, 0, 0))
        for (label in SERVICE.split('.')) {
            val b = label.toByteArray(Charsets.UTF_8)
            out.write(b.size)
            out.write(b)
        }
        out.write(0)
        out.write(byteArrayOf(0, TYPE_PTR.toByte(), 0x80.toByte(), 1))
        return out.toByteArray()
    }

    /** Security review #3: limits for a made-up answer (records read, instances kept, name length). */
    const val MAX_RECORDS = 64
    const val MAX_NAME_BYTES = 255

    /** The AniBox instances one answer packet describes (TXT lines per instance, at most [NearbyInfo.MAX_INSTANCES]), or none. */
    fun parse(data: ByteArray, from: String): List<Answer> = try {
        parseOrThrow(data, from)
    } catch (_: Exception) {
        emptyList() // an odd answer never ends the look
    }

    private fun parseOrThrow(data: ByteArray, from: String): List<Answer> {
        if (data.size < 12) return emptyList()
        val r = Reader(data)
        r.pos = 4
        val qd = r.u16().coerceAtMost(MAX_RECORDS); val an = r.u16(); val ns = r.u16(); val ar = r.u16()
        repeat(qd) { r.name(); r.pos += 4 }
        val txts = LinkedHashMap<String, Map<String, String>>()
        val ptrs = mutableListOf<String>()
        repeat((an + ns + ar).coerceAtMost(MAX_RECORDS)) {
            if (r.pos >= data.size) return@repeat
            val name = r.name().lowercase()
            val type = r.u16(); r.u16(); r.pos += 4
            val len = r.u16()
            val end = r.pos + len
            if (end > data.size) return txts.toAnswers(ptrs, from)
            when (type) {
                TYPE_PTR -> if (name == SERVICE) ptrs += r.name().lowercase()
                TYPE_TXT -> if (name.endsWith(".$SERVICE") && (name in txts || txts.size < NearbyInfo.MAX_INSTANCES)) {
                    val lines = LinkedHashMap<String, String>()
                    while (r.pos < end) {
                        val n = data[r.pos].toInt() and 0xFF
                        r.pos++
                        if (r.pos + n > end) break
                        val line = String(data, r.pos, n, Charsets.UTF_8)
                        r.pos += n
                        val k = line.substringBefore('=')
                        if (k.isNotEmpty() && '=' in line) lines.putIfAbsent(k.lowercase(), line.substringAfter('='))
                    }
                    txts[name] = lines
                }
                TYPE_A, TYPE_SRV -> {}
            }
            r.pos = end
        }
        return txts.toAnswers(ptrs, from)
    }

    /** Every instance with TXT lines (named by a PTR answer or not: some responders send only TXT/SRV for a unicast question). */
    @Suppress("UNUSED_PARAMETER")
    private fun Map<String, Map<String, String>>.toAnswers(ptrs: List<String>, from: String): List<Answer> =
        values.map { Answer(it, from) }

    private class Reader(val d: ByteArray) {
        var pos = 0
        fun u16(): Int {
            if (pos + 2 > d.size) { pos = d.size; return 0 }
            val v = ((d[pos].toInt() and 0xFF) shl 8) or (d[pos + 1].toInt() and 0xFF)
            pos += 2
            return v
        }

        /** A DNS name, following compression pointers (at most 20 jumps, at most [MAX_NAME_BYTES] bytes). */
        fun name(): String {
            val labels = mutableListOf<String>()
            var p = pos
            var jumped = false
            var jumps = 0
            var bytes = 0
            while (p < d.size) {
                val n = d[p].toInt() and 0xFF
                if (n == 0) { p++; break }
                if (n and 0xC0 == 0xC0) {
                    if (p + 1 >= d.size || ++jumps > 20) { p = d.size; break }
                    val to = ((n and 0x3F) shl 8) or (d[p + 1].toInt() and 0xFF)
                    if (!jumped) pos = p + 2
                    jumped = true
                    p = to
                    continue
                }
                if (p + 1 + n > d.size) { p = d.size; break }
                bytes += n + 1
                if (bytes > UnicastMdns.MAX_NAME_BYTES) { pos = d.size; return "" } // too long: the rest of the answer is skipped
                labels += String(d, p + 1, n, Charsets.UTF_8)
                p += 1 + n
            }
            if (!jumped) pos = p
            return labels.joinToString(".")
        }
    }

    /**
     * This device's home-network IPv4 address: the active network's when it is Wi-Fi or Ethernet (not a VPN, not mobile
     * data), so a phone sharing a hotspot doesn't sweep the hotspot's network (security review #6). Like HomeBase.ownAddress.
     */
    fun ownAddress(context: android.content.Context): String = try {
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
        val nets = listOfNotNull(cm?.activeNetwork) + (cm?.allNetworks?.toList().orEmpty())
        nets.asSequence().filter { n ->
            val caps = cm?.getNetworkCapabilities(n)
            caps != null && !caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) &&
                (caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET))
        }
            .flatMap { cm?.getLinkProperties(it)?.linkAddresses.orEmpty().asSequence() }
            .mapNotNull { it.address as? Inet4Address }
            .firstOrNull { it.isSiteLocalAddress && !it.isLoopbackAddress }?.hostAddress.orEmpty()
    } catch (_: Exception) {
        ""
    }

    /** Without a Context (tests): the first site-local IPv4 address of an interface that is up. */
    fun ownAddress(): String = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && !it.isVirtual && !it.name.startsWith("tun") }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .firstOrNull { it.isSiteLocalAddress }?.hostAddress.orEmpty()
    } catch (_: Exception) {
        ""
    }

    /** Every other address of the /24 round [own] (a private IPv4 address), as the PC's sweep_targets. */
    fun targets(own: String): List<String> {
        val p = own.split('.')
        if (p.size != 4 || p.any { it.toIntOrNull() == null }) return emptyList()
        val a = InetAddress.getByName(own)
        if (!a.isSiteLocalAddress) return emptyList()
        return (1..254).map { "${p[0]}.${p[1]}.${p[2]}.$it" }.filter { it != own }
    }

    /** Asks every address of the home network; blocking for about [waitMs]. At most [NearbyInfo.MAX_CANDIDATES] answers. */
    fun sweep(own: String = ownAddress(), waitMs: Int = 2500): List<Answer> {
        val hosts = targets(own)
        if (hosts.isEmpty()) return emptyList()
        val found = LinkedHashMap<String, Answer>()
        DatagramSocket().use { s ->
            val q = query()
            for (round in 0 until 2) {
                for (h in hosts) runCatching { s.send(DatagramPacket(q, q.size, InetAddress.getByName(h), 5353)) }
                if (round == 0) Thread.sleep(150)
            }
            val until = System.currentTimeMillis() + waitMs
            val buf = ByteArray(9000)
            while (true) {
                val left = until - System.currentTimeMillis()
                if (left <= 0) break
                s.soTimeout = left.toInt().coerceAtLeast(1)
                val pk = DatagramPacket(buf, buf.size)
                try {
                    s.receive(pk)
                } catch (_: SocketTimeoutException) {
                    break
                }
                val from = pk.address?.hostAddress.orEmpty()
                for (a in parse(pk.data.copyOf(pk.length), from)) {
                    val key = (a.txt["id"] ?: "") + "@" + from + "#" + a.txt.hashCode()
                    if (key in found || found.size < NearbyInfo.MAX_CANDIDATES) found[key] = a
                }
            }
        }
        return found.values.toList()
    }
}
