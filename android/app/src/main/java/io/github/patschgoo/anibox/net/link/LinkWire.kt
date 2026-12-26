package io.github.patschgoo.anibox.net.link

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.nio.ByteBuffer

/**
 * AniBox Link (0.40.0, map I42): your linked AniBoxes reach each other from any network, with no router settings, no
 * VPN app and no account. The same packets as the PC's `linknet.py` (protocol in docs/anibox-link.md, shared cases in
 * app/tests/shared/link.json). Remembered addresses, a hello to the home network, the free public meeting point
 * ([LinkDht]), what connected devices tell about the others, and when the routers refuse a direct line another linked
 * device passes the packets along (it can't read them). Over a connection run streams: a local port here
 * ([forward]) leads to a service the other device offers (its Share my files server, the Shield's drives).
 * IPv4 and IPv6 on one dual-stack socket (0.42.0). Removing a device (0.42.0): devices that were off get the new key
 * when they're back within 30 days ("catch-up"), vouched for with the pair key only those two devices share.
 * The key keeper (0.43.0, optional): while one device keeps the keys, a new group key counts only with its word, made
 * for each device with their pair key, so a removed device can't hand out a key of its own. Without one, nothing changes.
 */
object LinkWire {
    const val PORT = 49660
    /** 2 (0.41.0): K_REL/K_ACK carry the channel's two epochs. */
    const val VERSION = 3 // 3 (0.66.0 / PC 1.94, risk check R2): AES-GCM packets
    const val HELLO = 0xA1
    const val WELCOME = 0xA2
    const val DATA = 0xA3
    const val RELAY = 0xA4
    /** 0.42.0: the new group key for a device still on an old one, sealed with the pair key. */
    const val CATCHUP = 0xA5
    /** type, ver, old gid 8, from 8, to 8, ts 4, nonce 16 */
    const val CATCHUP_HEAD = 1 + 1 + 8 + 8 + 8 + 4 + 16
    const val CATCHUP_DAYS = 30
    const val OLD_KEYS_MAX = 4
    const val REMOVED_MAX = 16
    const val BANNED_MAX = 64
    const val CATCHUP_EVERY_MS = 60_000L
    /** 0.43.0: a catch-up that carries the key keeper's word (old devices drop unknown types). */
    const val CATCHUP_K = 0xA6
    /** The key keeper's latest statements kept and passed on. */
    const val KEEPER_CHAIN = 3
    /** 0.49.0: the highest device limit; 0 = no limit. */
    const val LIMIT_MAX = 99
    /** One statement in a catch-up: by, keeper, its key, n, proof. */
    const val ST_LEN = 8 + 8 + 32 + 8 + 16
    /** The keeper's word for a new key in a catch-up: keeper, kn, proof. */
    const val VOUCH_LEN = 8 + 8 + 16
    const val K_REL = 1
    const val K_ACK = 2
    const val K_PING = 3
    const val K_PONG = 4
    const val F_OPEN = 1
    const val F_DATA = 2
    const val F_CLOSE = 3
    const val F_CREDIT = 4
    const val F_INFO = 5
    const val F_KEY = 6
    /** 0.43.0: the key keeper's statements and the asks to it (old devices ignore it). */
    const val F_KEEPER = 7
    /** 0.52.0 / PC 1.82.0: what this device holds (libraries, Sync folder place), JSON ([LinkAbout]); old devices ignore it. */
    const val F_ABOUT = 8
    const val HELLO_LEN = 1 + 1 + 8 + 8 + 8 + 4 + 32 + 16 + 16
    const val WELCOME_LEN = HELLO_LEN + 16
    const val MAX_PLAIN = 1160
    const val MAX_FRAME_DATA = 1100
    /** kind 1, epoch 4, the other side's epoch 4, seq 4, ack 4, sack 8 */
    const val REL_HEAD = 25
    /** kind 1, epoch 4, the other side's epoch 4, ack 4, sack 8 */
    const val ACK_HEAD = 21
    /** An INFO frame has to fit one packet. */
    const val INFO_MAX = MAX_PLAIN - REL_HEAD - 7
    /** How an INFO that is too long gets shorter: (devices named, addresses of each, own addresses, offers). */
    val INFO_STEPS: List<IntArray> = listOf(
        intArrayOf(32, 6, 12, 24), intArrayOf(32, 3, 8, 24), intArrayOf(16, 2, 6, 24), intArrayOf(16, 1, 4, 24),
        intArrayOf(8, 1, 4, 16), intArrayOf(4, 1, 2, 12), intArrayOf(0, 0, 2, 8), intArrayOf(0, 0, 1, 4), intArrayOf(0, 0, 0, 2),
    )
    const val CLOCK_SKEW = 600L
    const val SESSION_IDLE_MS = 60_000L
    const val KEEPALIVE_MS = 12_000L
    const val STREAM_WINDOW = 1024 * 1024
    const val CREDIT_STEP = 128 * 1024

    class Hello(val from: ByteArray, val boot: ByteArray, val ts: Long, val eph: ByteArray, val nonce: ByteArray, val echo: ByteArray, val welcome: Boolean)

    fun makeHello(g: ByteArray, me: ByteArray, boot: ByteArray, ts: Long, eph: ByteArray, nonce: ByteArray, echo: ByteArray? = null): ByteArray {
        val b = ByteBuffer.allocate(if (echo != null) WELCOME_LEN - 16 else HELLO_LEN - 16)
        b.put((if (echo != null) WELCOME else HELLO).toByte()).put(VERSION.toByte()).put(LinkCrypto.groupId(g)).put(me).put(boot)
            .putInt((ts and 0xFFFFFFFFL).toInt()).put(eph).put(nonce)
        if (echo != null) b.put(echo)
        val body = b.array()
        return body + LinkCrypto.hm(LinkCrypto.helloKey(g), body).copyOf(16)
    }

    fun readHello(g: ByteArray, p: ByteArray): Hello? {
        val welcome = p.isNotEmpty() && (p[0].toInt() and 0xFF) == WELCOME
        if (p.size != (if (welcome) WELCOME_LEN else HELLO_LEN) || p[1].toInt() != VERSION || !p.copyOfRange(2, 10).contentEquals(LinkCrypto.groupId(g))) return null
        val body = p.copyOf(p.size - 16)
        if (!java.security.MessageDigest.isEqual(LinkCrypto.hm(LinkCrypto.helloKey(g), body).copyOf(16), p.copyOfRange(p.size - 16, p.size))) return null
        val ts = ByteBuffer.wrap(p, 26, 4).int.toLong() and 0xFFFFFFFFL
        return Hello(p.copyOfRange(10, 18), p.copyOfRange(18, 26), ts, p.copyOfRange(30, 62), p.copyOfRange(62, 78),
            if (welcome) p.copyOfRange(78, 94) else ByteArray(0), welcome)
    }

    class Relayed(val to: ByteArray, val from: ByteArray, val ttl: Int, val inner: ByteArray)

    fun makeRelay(g: ByteArray, to: ByteArray, from: ByteArray, ttl: Int, inner: ByteArray): ByteArray {
        val gid = LinkCrypto.groupId(g)
        val mac = LinkCrypto.hm(LinkCrypto.relayKey(g), gid, to, from, inner).copyOf(8)
        return byteArrayOf(RELAY.toByte()) + gid + to + from + byteArrayOf(ttl.toByte()) + mac + inner
    }

    fun readRelay(g: ByteArray, p: ByteArray): Relayed? {
        if (p.size < 34 || !p.copyOfRange(1, 9).contentEquals(LinkCrypto.groupId(g))) return null
        val to = p.copyOfRange(9, 17)
        val from = p.copyOfRange(17, 25)
        val inner = p.copyOfRange(34, p.size)
        val want = LinkCrypto.hm(LinkCrypto.relayKey(g), p.copyOfRange(1, 9), to, from, inner).copyOf(8)
        if (!java.security.MessageDigest.isEqual(want, p.copyOfRange(26, 34))) return null
        return Relayed(to, from, p[25].toInt() and 0xFF, inner)
    }

    fun frame(type: Int, sid: Int, body: ByteArray = ByteArray(0)): ByteArray =
        ByteBuffer.allocate(7 + body.size).put(type.toByte()).putInt(sid).putShort(body.size.toShort()).put(body).array()

    fun readFrames(d: ByteArray, from: Int = 0): List<Triple<Int, Int, ByteArray>> {
        val out = ArrayList<Triple<Int, Int, ByteArray>>()
        var i = from
        while (i + 7 <= d.size) {
            val t = d[i].toInt() and 0xFF
            val sid = ByteBuffer.wrap(d, i + 1, 4).int
            val n = ByteBuffer.wrap(d, i + 5, 2).short.toInt() and 0xFFFF
            if (i + 7 + n > d.size) break
            out += Triple(t, sid, d.copyOfRange(i + 7, i + 7 + n))
            i += 7 + n
        }
        return out
    }

    /** A packet's time stamp is within [CLOCK_SKEW] of now (the 32-bit wrap counted). */
    fun fresh(ts: Long): Boolean {
        val nowS = System.currentTimeMillis() / 1000
        return Math.abs(nowS - ts) <= CLOCK_SKEW || Math.abs(nowS - ts - (1L shl 32)) <= CLOCK_SKEW
    }

    class CatchUp(val gid: ByteArray, val from: ByteArray, val to: ByteArray, val ts: Long, val nonce: ByteArray, val keeper: Boolean = false) {
        var key = ByteArray(0)
        var removed: List<ByteArray> = emptyList()
        /** 0xA6: the keeper's word for the new key (keeper id, kn, proof). */
        var vouch: Vouch? = null
        /** 0xA6: the keeper statements, each with its proof for this device, oldest first. */
        var chain: List<Statement> = emptyList()
    }

    class Vouch(val kid: ByteArray, val kn: Long, val proof: ByteArray)

    /** A key keeper statement: [by] names [keeper] (empty: no keeper) with its key [kpk]; [proofs]: device hex id -> proof. */
    class Statement(val by: ByteArray, val keeper: ByteArray, val kpk: ByteArray, val n: Long, val proofs: MutableMap<String, ByteArray> = LinkedHashMap()) {
        /** In a catch-up: the proof for the device it was sent to. */
        var proof: ByteArray = ByteArray(0)
    }

    fun makeCatchup(pair: ByteArray, oldGid: ByteArray, from: ByteArray, to: ByteArray, ts: Long, nonce: ByteArray, newG: ByteArray, removed: List<ByteArray>): ByteArray {
        val header = ByteBuffer.allocate(CATCHUP_HEAD).put(CATCHUP.toByte()).put(VERSION.toByte()).put(oldGid).put(from).put(to)
            .putInt((ts and 0xFFFFFFFFL).toInt()).put(nonce).array()
        val ids = removed.take(REMOVED_MAX)
        val plain = ByteBuffer.allocate(33 + 8 * ids.size).put(newG).put(ids.size.toByte()).also { b -> ids.forEach { b.put(it) } }.array()
        return header + LinkCrypto.Sealer(LinkCrypto.hm(pair, "anibox-link|catchup|".toByteArray(Charsets.US_ASCII), nonce)).seal(header, 0, plain)
    }

    /** 0.43.0: a catch-up with the key keeper's word ([vouch] for the new key, [chain] its statements, oldest first; each with its proof for [to]). */
    fun makeCatchupK(pair: ByteArray, oldGid: ByteArray, from: ByteArray, to: ByteArray, ts: Long, nonce: ByteArray, newG: ByteArray,
                     removed: List<ByteArray>, vouch: Vouch? = null, chain: List<Pair<Statement, ByteArray>> = emptyList()): ByteArray {
        val header = ByteBuffer.allocate(CATCHUP_HEAD).put(CATCHUP_K.toByte()).put(VERSION.toByte()).put(oldGid).put(from).put(to)
            .putInt((ts and 0xFFFFFFFFL).toInt()).put(nonce).array()
        val ids = removed.take(REMOVED_MAX)
        val sts = chain.takeLast(KEEPER_CHAIN)
        val b = ByteBuffer.allocate(33 + 8 * ids.size + 1 + (if (vouch != null) VOUCH_LEN else 0) + 1 + ST_LEN * sts.size)
        b.put(newG).put(ids.size.toByte()); ids.forEach { b.put(it) }
        if (vouch != null) b.put(1).put(vouch.kid).putLong(vouch.kn).put(vouch.proof) else b.put(0)
        b.put(sts.size.toByte())
        for ((st, proof) in sts) {
            b.put(st.by).put(if (st.keeper.isEmpty()) ByteArray(8) else st.keeper).put(if (st.kpk.isEmpty()) ByteArray(32) else st.kpk).putLong(st.n).put(proof)
        }
        return header + LinkCrypto.Sealer(LinkCrypto.hm(pair, "anibox-link|catchup|".toByteArray(Charsets.US_ASCII), nonce)).seal(header, 0, b.array())
    }

    /** The clear fields of a catch-up packet (0xA5 or 0xA6, not checked yet), or null. */
    fun catchupHead(p: ByteArray): CatchUp? {
        if (p.size < 2 || p[1].toInt() != VERSION) return null
        var lo = CATCHUP_HEAD + 33 + LinkCrypto.TAG
        var hi = CATCHUP_HEAD + 33 + 8 * REMOVED_MAX + LinkCrypto.TAG
        val t = p[0].toInt() and 0xFF
        if (t == CATCHUP_K) { lo += 2; hi += 2 + VOUCH_LEN + KEEPER_CHAIN * ST_LEN } else if (t != CATCHUP) return null
        if (p.size < lo || p.size > hi) return null
        return CatchUp(p.copyOfRange(2, 10), p.copyOfRange(10, 18), p.copyOfRange(18, 26), ByteBuffer.wrap(p, 26, 4).int.toLong() and 0xFFFFFFFFL,
            p.copyOfRange(30, 46), t == CATCHUP_K)
    }

    /** The new key and the removed devices' ids, or null when the packet isn't from the pair key's other device. */
    fun readCatchup(pair: ByteArray, p: ByteArray): CatchUp? {
        val h = catchupHead(p) ?: return null
        val plain = LinkCrypto.Sealer(LinkCrypto.hm(pair, "anibox-link|catchup|".toByteArray(Charsets.US_ASCII), h.nonce))
            .open(p.copyOf(CATCHUP_HEAD), 0, p, CATCHUP_HEAD, p.size - CATCHUP_HEAD) ?: return null
        if (plain.size < 33) return null
        val n = plain[32].toInt() and 0xFF
        var end = 33 + 8 * n
        if (plain.size < end) return null
        h.key = plain.copyOf(32)
        h.removed = (0 until n).map { plain.copyOfRange(33 + 8 * it, 41 + 8 * it) }
        if (!h.keeper) return if (plain.size == end) h else null
        if (plain.size < end + 2 || (plain[end].toInt() and 0xFF) > 1) return null
        if (plain[end].toInt() == 1) {
            if (plain.size < end + 1 + VOUCH_LEN) return null
            h.vouch = Vouch(plain.copyOfRange(end + 1, end + 9), ByteBuffer.wrap(plain, end + 9, 8).long, plain.copyOfRange(end + 17, end + 33))
            end += VOUCH_LEN
        }
        end += 1 // now at the number of statements
        if (end >= plain.size) return null
        val count = plain[end].toInt() and 0xFF
        if (count > KEEPER_CHAIN || plain.size != end + 1 + count * ST_LEN) return null
        h.chain = (0 until count).map { i ->
            val o = end + 1 + i * ST_LEN
            val kid = plain.copyOfRange(o + 8, o + 16)
            val none = kid.all { it.toInt() == 0 }
            Statement(plain.copyOfRange(o, o + 8), if (none) ByteArray(0) else kid, if (none) ByteArray(0) else plain.copyOfRange(o + 16, o + 48),
                ByteBuffer.wrap(plain, o + 48, 8).long).also { it.proof = plain.copyOfRange(o + 56, o + 72) }
        }
        return h
    }

    /** "1.2.3.4:5" or "[v6]:5"; IPv6 compressed (RFC 5952), the same text the PC writes. */
    fun addrText(a: InetSocketAddress): String {
        val ad = a.address
        return if (ad is Inet6Address) "[${v6Text(ad.address)}]:${a.port}" else "${ad?.hostAddress.orEmpty()}:${a.port}"
    }

    fun v6Text(b: ByteArray): String {
        val g = IntArray(8) { ((b[2 * it].toInt() and 0xFF) shl 8) or (b[2 * it + 1].toInt() and 0xFF) }
        var best = -1
        var bestLen = 0
        var i = 0
        while (i < 8) {
            if (g[i] == 0) {
                var j = i
                while (j < 8 && g[j] == 0) j++
                if (j - i > bestLen) { best = i; bestLen = j - i }
                i = j
            } else i++
        }
        if (bestLen < 2) return g.joinToString(":") { Integer.toHexString(it) }
        val left = (0 until best).joinToString(":") { Integer.toHexString(g[it]) }
        val right = (best + bestLen until 8).joinToString(":") { Integer.toHexString(g[it]) }
        return "$left::$right"
    }

    /** 4 bytes of a strict dotted IPv4 literal (no leading zeros), or null. */
    fun parseV4(s: String): ByteArray? {
        val parts = s.split('.')
        if (parts.size != 4) return null
        val out = ByteArray(4)
        for ((i, p) in parts.withIndex()) {
            if (p.isEmpty() || p.length > 3 || !p.all { it in '0'..'9' } || (p.length > 1 && p[0] == '0')) return null
            val v = p.toInt()
            if (v > 255) return null
            out[i] = v.toByte()
        }
        return out
    }

    /** 16 bytes of an IPv6 literal (a dotted IPv4 tail allowed, no zone), or null. Nothing is looked up. */
    fun parseV6(s0: String): ByteArray? {
        if (s0.isEmpty() || s0.length > 45 || !s0.contains(':')) return null
        var s = s0
        if (s.contains('.')) {
            val i = s.lastIndexOf(':')
            val v4 = parseV4(s.substring(i + 1)) ?: return null
            s = s.substring(0, i + 1) + Integer.toHexString(((v4[0].toInt() and 0xFF) shl 8) or (v4[1].toInt() and 0xFF)) + ":" +
                Integer.toHexString(((v4[2].toInt() and 0xFF) shl 8) or (v4[3].toInt() and 0xFF))
        }
        fun groups(part: String): List<Int>? = if (part.isEmpty()) emptyList() else part.split(':').map { g ->
            if (g.length !in 1..4 || !g.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
            g.toInt(16)
        }
        val dbl = s.indexOf("::")
        val words: List<Int> = if (dbl < 0) {
            groups(s)?.takeIf { it.size == 8 } ?: return null
        } else {
            if (s.indexOf("::", dbl + 1) >= 0) return null
            val left = groups(s.substring(0, dbl)) ?: return null
            val right = groups(s.substring(dbl + 2)) ?: return null
            if (left.size + right.size > 7) return null
            left + List(8 - left.size - right.size) { 0 } + right
        }
        val out = ByteArray(16)
        for (k in 0 until 8) { out[2 * k] = (words[k] shr 8).toByte(); out[2 * k + 1] = words[k].toByte() }
        return out
    }

    /** IPv4-mapped IPv6 (::ffff:a.b.c.d) as its 4 IPv4 bytes; anything else as it is. */
    private fun unmap(b: ByteArray): ByteArray =
        if (b.size == 16 && (0 until 10).all { b[it] == 0.toByte() } && b[10] == 0xFF.toByte() && b[11] == 0xFF.toByte()) b.copyOfRange(12, 16) else b

    /** Not unspecified, multicast, IPv4 0/8 or 240/4, or IPv6 link-local (it has no scope across devices). */
    fun ipOk(b: ByteArray): Boolean {
        if (b.size == 4) {
            val first = b[0].toInt() and 0xFF
            return first in 1..223
        }
        if (b.all { it == 0.toByte() }) return false
        val b0 = b[0].toInt() and 0xFF
        val b1 = b[1].toInt() and 0xFF
        return b0 != 0xFF && !(b0 == 0xFE && (b1 and 0xC0) == 0x80)
    }

    /** "1.2.3.4:5" or "[v6]:5" (literals only, never a name: nothing is looked up), or null. */
    fun parseAddr(text: String): InetSocketAddress? = try {
        val t = text.trim()
        val bracket = t.startsWith("[")
        val i = if (bracket) t.indexOf("]:") else t.lastIndexOf(':')
        val host = if (i < 0) "" else if (bracket) t.substring(1, i) else t.substring(0, i)
        val port = if (i < 0) "" else t.substring(i + if (bracket) 2 else 1)
        val raw = when {
            t.length > 64 || i < 0 || port.isEmpty() || port.length > 5 || !port.all { it in '0'..'9' } -> null
            bracket -> parseV6(host)
            else -> parseV4(host)
        }
        val b = raw?.let { unmap(it) }
        val p = if (b == null) 0 else port.toInt()
        if (b == null || p !in 1..65535 || !ipOk(b)) null else InetSocketAddress(InetAddress.getByAddress(b), p)
    } catch (_: Exception) {
        null
    }

    /** A home (or loopback) address: IPv4 private ranges, IPv6 unique local fc00::/7 and link-local fe80::/10. */
    fun privateIp(ip: String): Boolean {
        val s = ip.substringBefore('%')
        val b = (if (s.contains(':')) parseV6(s) else parseV4(s))?.let { unmap(it) } ?: return false
        val b0 = b[0].toInt() and 0xFF
        val b1 = b[1].toInt() and 0xFF
        if (b.size == 4) return b0 == 10 || b0 == 127 || (b0 == 192 && b1 == 168) || (b0 == 169 && b1 == 254) || (b0 == 172 && b1 in 16..31)
        return (b0 and 0xFE) == 0xFC || (b0 == 0xFE && (b1 and 0xC0) == 0x80) || ((0 until 15).all { b[it] == 0.toByte() } && b[15] == 1.toByte())
    }

    fun day(offsetDays: Int = 0): String {
        val f = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        f.timeZone = java.util.TimeZone.getTimeZone("UTC")
        return f.format(java.util.Date(System.currentTimeMillis() + offsetDays * 86_400_000L))
    }

    /** This device's own addresses (IPv4 home/Tailscale, then IPv6), loopback and link-local left out. */
    fun localAddresses(): List<InetAddress> {
        val out = ArrayList<InetAddress>()
        try {
            for (ni in NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()) {
                if (!ni.isUp || ni.isLoopback) continue
                for (a in ni.inetAddresses.toList()) {
                    if (a.isLoopbackAddress || a.isLinkLocalAddress || a.isMulticastAddress || !ipOk(unmap(a.address))) continue
                    if (a is Inet6Address && a.isSiteLocalAddress) continue
                    out += a
                }
            }
        } catch (_: Exception) {
        }
        return out.sortedBy { if (it is Inet4Address) 0 else 1 }.take(8)
    }
}
