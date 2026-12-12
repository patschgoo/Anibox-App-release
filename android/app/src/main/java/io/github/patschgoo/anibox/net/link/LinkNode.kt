package io.github.patschgoo.anibox.net.link

import io.github.patschgoo.anibox.debug.DebugLog
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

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

internal class Session(keys: LinkCrypto.Keys, val initiator: Boolean, val initId: ByteArray, val boot: ByteArray) {
    val tagOut: ByteArray = if (initiator) keys.tagI else keys.tagR
    val tagIn: ByteArray = if (initiator) keys.tagR else keys.tagI
    private val tx = LinkCrypto.Sealer(if (initiator) keys.i2r else keys.r2i)
    private val rx = LinkCrypto.Sealer(if (initiator) keys.r2i else keys.i2r)
    private var counter = 0L
    private val replay = LinkCrypto.Replay()
    var confirmed = initiator
    val created = System.currentTimeMillis()
    var lastRx = created

    fun seal(plain: ByteArray): ByteArray {
        counter++
        val header = ByteBuffer.allocate(13).put(LinkWire.DATA.toByte()).put(tagOut).putLong(counter).array()
        return header + tx.seal(header, counter, plain)
    }

    fun open(p: ByteArray): ByteArray? {
        if (p.size < 13 + LinkCrypto.TAG) return null
        val counter = ByteBuffer.wrap(p, 5, 8).long
        val plain = rx.open(p.copyOf(13), counter, p, 13, p.size - 13) ?: return null
        if (!replay.check(counter)) return null
        lastRx = System.currentTimeMillis()
        return plain
    }
}

private fun ByteArray.key(): String = LinkCrypto.hex(this)

/**
 * 0.49.0: (id, kind, joined) of every device in the link -> the one that sets the limit without a key keeper: a PC before
 * the Shield (a TV) before a phone, then the one that joined first (0: unknown, last), then the lowest id (unsigned).
 */
fun pickDecider(cands: List<Triple<ByteArray, String, Long>>): ByteArray {
    fun rank(k: String) = when (k) { "pc" -> 0; "tv" -> 1; else -> 2 }
    return cands.minWithOrNull(compareBy<Triple<ByteArray, String, Long>>({ rank(it.second) }, { if (it.third > 0) it.third else Long.MAX_VALUE })
        .thenComparator { a, b -> LinkCrypto.hex(a.first).compareTo(LinkCrypto.hex(b.first)) })!!.first
}

class LinkPeer internal constructor(val id: ByteArray) {
    @Volatile var name = ""
    @Volatile var kind = ""
    internal var boot = ByteArray(0)
    /** address -> when it last worked (0: only heard of) */
    internal val addrs = LinkedHashMap<InetSocketAddress, Long>()
    /** address -> when it was last named (by the device itself or by another one) */
    internal val heard = HashMap<InetSocketAddress, Long>()
    internal val sessions = LinkedHashMap<String, Session>()
    /** ("d", address) or ("r", relay id hex) */
    internal var path: Pair<String, Any>? = null
    internal var lastDirect = 0L
    internal var chan: LinkNode.Channel? = null
    @Volatile var info: JSONObject = JSONObject()
    internal var wantedUntil = 0L
    internal var nextTry = 0L
    internal var nextProbe = 0L
    internal var probeSince = 0L
    internal var lastPing = 0L
    internal var lastInfo = 0L
    internal var member = false
    /** Its own public key, pinned the first time (0.42.0). */
    internal var pk = ByteArray(0)
    /** (pk, pair key), worked out once. */
    internal var pair: Pair<ByteArray, ByteArray>? = null
    internal var lastCatchup = 0L
    internal var nextCatchup = 0L
    /** (channel, statement n -> proofs sent): each keeper statement goes once per connection (0.43.0). */
    internal var keeperSent: Pair<Any?, MutableMap<Long, Int>> = null to HashMap()
    /** 0.49.0: when it joined the link (Unix s, its own word; 0: unknown). */
    internal var jt = 0L
    /** 0.52.0: what it said about itself last (ABOUT), kept in the members list while it is off. */
    @Volatile var about: LinkAbout.About? = null
    /** The channel this device's own ABOUT went out on last (sent once per connection, again when it changed). */
    internal var aboutSentOn: Any? = null
    /** 0.54.0: when a channel to it was last open here (ms; 0: never since this version). Members list `ls` (Unix s). */
    @Volatile internal var seen = 0L

    fun label(): String = name.ifEmpty { id.key() }
    val hexId: String get() = id.key()

    /**
     * The session to send on: the one the other side sent on last (0.41.0). It surely still has that one; an older
     * session it may have dropped, and packets sent on it would go nowhere for a minute.
     */
    internal fun session(): Session? = sessions.values.filter { it.confirmed && it.boot.contentEquals(boot) }.maxByOrNull { it.lastRx }

    internal fun worked(a: InetSocketAddress) {
        val t = System.currentTimeMillis()
        addrs[a] = t
        heard[a] = t
        prune()
    }

    /** An address someone named for this device (not tried yet). */
    internal fun hear(a: InetSocketAddress) {
        addrs.putIfAbsent(a, 0L)
        heard[a] = System.currentTimeMillis()
        prune()
    }

    /** The addresses to try: the ones that worked or were named most lately first (a phone that moves collects many). */
    internal fun best(n: Int): List<InetSocketAddress> =
        addrs.keys.sortedByDescending { a -> maxOf(addrs[a] ?: 0L, heard[a] ?: 0L) }.take(n)

    private fun prune() {
        if (addrs.size > 32) for (a in best(addrs.size).drop(24)) { addrs.remove(a); heard.remove(a) }
    }

    fun offers(): List<String> = info.optJSONArray("offers")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
}

/**
 * One device's end of AniBox Link. [targets] says where a stream to a name goes on this device (or null: refused),
 * [offers] lists the names it offers, [onMembers] saves the list of linked devices, [onKey] saves a new group key.
 * [identity]: this device's own private key (kept by the caller; random when null). [catchup]/[onCatchup]: the old
 * keys kept for devices that were off and the removed devices' ids (holds keys: keep it like the group key).
 */
class LinkNode(
    initialGroup: ByteArray,
    nearbyId: String,
    val name: String,
    val kind: String,
    val version: String,
    private val targets: (String) -> InetSocketAddress? = { null },
    private val offersFn: () -> List<String> = { emptyList() },
    private val onMembers: (JSONObject) -> Unit = {},
    private val onKey: (ByteArray) -> Unit = {},
    members: JSONObject = JSONObject(),
    port: Int = LinkWire.PORT,
    bind: InetAddress? = null,
    @Volatile var meetingPoint: Boolean = true,
    @Volatile var relay: Boolean = true,
    dht: LinkDht? = null,
    private val lanBroadcast: Boolean = true,
    ipv6: Boolean = true,
    identity: ByteArray? = null,
    catchup: JSONObject = JSONObject(),
    private val onCatchup: (JSONObject) -> Unit = {},
    /** 0.49.0: when this device joined its link (Unix s), the link's device limit as saved, and where it's saved. */
    joined: Long = 0L,
    limit: JSONObject? = null,
    private val onLimit: (JSONObject) -> Unit = {},
    /** 0.50.0: until then (Unix s) this device, just linked, takes the key keeper its link already has from any device. */
    @Volatile var newcomerUntil: Long = 0L,
    /** 0.50.0: another device asks this one's person to make it the key keeper. */
    private val onKeeperAsk: () -> Unit = {},
    /** 0.52.0: this device's ABOUT body ([LinkAbout.encode]; null: nothing to tell). */
    private val aboutFn: () -> ByteArray? = { null },
    /** 0.52.0: bytes written into a stream's local connection before anything else (the `sync` target's token line). */
    private val preamble: (String) -> ByteArray? = { null },
    /**
     * 0.54.0: this version's first start here (Unix s): a linked device never seen since counts from then (not seen for
     * 30 days, [LinkStale]; the key keeper not seen for 7 days, [KeeperDrop]).
     */
    @Volatile var seenSince: Long = 0L,
    /**
     * 0.60.0 (review B15): whether the device [String] (its hex id) may open the target [String]; a friend's share
     * answers only the device it accepted.
     */
    private val allowStream: (String, String) -> Boolean = { _, _ -> true },
) {
    /** The group key (G); changed only through [setGroup]. */
    @Volatile var group: ByteArray = initialGroup
        private set
    val lock = ReentrantLock()
    val me: ByteArray = LinkCrypto.deviceId(nearbyId)
    private val boot = LinkCrypto.random(8)
    private val peers = LinkedHashMap<String, LinkPeer>()
    private val byTag = HashMap<String, Pair<LinkPeer, Session>>()
    private val pending = HashMap<String, Pair<ByteArray, Long>>()
    private val answered = HashMap<String, Pair<ByteArray, Long>>()
    /** Welcomes already used: each makes a session once, never twice (0.41.0). */
    private val welcomed = HashMap<String, Long>()
    private var helloNow: Array<Any>? = null // priv, pub, nonce, made
    @Volatile var public: InetSocketAddress? = null
    @Volatile var public6: InetSocketAddress? = null
    @Volatile var mapped: InetSocketAddress? = null
    private val sk: ByteArray = identity?.takeIf { it.size == 32 } ?: LinkCrypto.random(32)
    /** This device's own public key (INFO "pk"). */
    val pk: ByteArray = LinkCrypto.publicKey(sk)
    /** Keys before a change, kept [LinkWire.CATCHUP_DAYS] for devices that were off: (key, gid, until in ms). */
    private val old = ArrayList<Triple<ByteArray, ByteArray, Long>>()
    /** Removed device (hex id) -> refused until (ms). */
    private val banned = LinkedHashMap<String, Long>()
    @Volatile private var taking: ByteArray? = null
    // 0.43.0, the key keeper (optional): while one is set, only its word changes the group key here
    /** The device that keeps the keys (empty: none, as in 0.42.0), its device key, the newest statement / key change taken. */
    private var keeperId = ByteArray(0)
    private var keeperPk = ByteArray(0)
    private var keeperN = 0L
    private var keeperKn = 0L
    /** Its latest statements (with proofs for each device), oldest first. */
    private val kchain = ArrayList<LinkWire.Statement>()
    /** Its word for the current key, for devices that were off. */
    private var kvouch: KVouch? = null
    private val askSeen = HashMap<String, Long>()
    private var lastAsk = 0L
    /** 0.50.0: asks to become key keeper waiting for this person's Accept, and this device's own ask. */
    private class KAsk(val ts: Long, val check: String, var until: Long, val to: ByteArray = ByteArray(0), val name: String = "",
                       val keeper: Boolean = false, var state: String = "waiting")
    private val keeperAsks = HashMap<String, KAsk>()
    private var myAsk: KAsk? = null
    // 0.54.0: Stop using a key keeper that is gone for good (KeeperDrop): this device's own drop and its asks to each
    // device, the asks waiting for this person's answer, and this device's yes (kept until the new key comes)
    private class DOut(var ts: Long = 0, var check: String = "", var state: String = "waiting", var sentOn: Any? = null)
    private class DropOut(val keeper: ByteArray, val name: String, val started: Long, val asks: LinkedHashMap<String, DOut>)
    private class DAsk(val ts: Long, val keeper: ByteArray, val check: String, val until: Long)
    private class DropIn(val by: ByteArray, val keeper: ByteArray, val ts: Long, val until: Long)
    private var dropOut: DropOut? = null
    private val dropAsks = HashMap<String, DAsk>()
    private var dropIn: DropIn? = null
    @Volatile private var dropResult = ""
    private val pairs = HashMap<String, ByteArray>()
    /** 0.49.0, Max linked devices (as linknet.py 1.79). */
    val joined: Long = maxOf(0L, joined)
    @Volatile var limit: Limit = Limit.of(limit)
        private set

    private class KVouch(val kid: ByteArray, val kn: Long, val gid: ByteArray, val removed: List<ByteArray>, val proofs: MutableMap<String, ByteArray>)
    private var nextPrune = 0L
    /** Tests: a router that refuses an address. */
    @Volatile var drop: (InetSocketAddress) -> Boolean = { false }
    private val forwards = HashMap<String, ServerSocket>()
    @Volatile var running = false
        private set
    @Volatile var meeting = JSONObject()
        private set
    @Volatile private var nextDht = 0L
    /** 0.47.0: until then the meeting point is visited every [BURST_MS] (a link from anywhere, [meetSoon]). */
    @Volatile var burstUntil = 0L
    @Volatile private var meetingNow = false
    private var nextBcast = 0L
    private var nextSave = System.currentTimeMillis() + 60_000
    /** 0.42.0: one dual-stack socket ("::" takes IPv4 too), IPv4 only where the device has no IPv6. */
    private val sock: DatagramSocket = openSocket(bind, port, ipv6)
    val port: Int = sock.localPort
    private val v6: Boolean = sock.localAddress is Inet6Address
    val dht: LinkDht = (dht ?: LinkDht({ _, _ -> })).also { d -> d.send = { p, a -> sendRaw(p, a) }; d.ipv6 = v6 }

    init {
        loadCatchup(catchup)
        for (k in members.keys()) {
            val id = LinkCrypto.unhex(k)?.takeIf { it.size == 8 } ?: continue
            if (isBanned(k)) continue
            val m = members.optJSONObject(k) ?: continue
            val p = peer(id)
            p.member = true
            p.pk = LinkCrypto.unhex(m.optString("pk"))?.takeIf { it.size == 32 } ?: ByteArray(0)
            p.name = m.optString("name")
            p.kind = m.optString("kind")
            p.jt = maxOf(0L, m.optLong("jt"))
            m.optJSONArray("addrs")?.let { a -> for (i in 0 until a.length()) LinkWire.parseAddr(a.optString(i))?.let { p.addrs.putIfAbsent(it, 0L) } }
            // what it offered when last connected, so a forward can wait for it right after a start (away from home)
            m.optJSONArray("offers")?.let { p.info = JSONObject().put("offers", it) }
            p.about = LinkAbout.fromJson(m.optJSONObject("about"))
            p.seen = maxOf(0L, m.optLong("ls", 0L)) * 1000 // 0.54.0
        }
    }

    // -- life ---------------------------------------------------------------------------------------------------
    fun start() {
        if (running) return
        running = true
        Thread({ recvLoop(sock) }, "anibox-link-recv").apply { isDaemon = true }.start()
        Thread({ tickLoop() }, "anibox-link-tick").apply { isDaemon = true }.start()
        lock.withLock { peers.values.forEach { it.wantedUntil = now() + 60_000 } }
        DebugLog.i("link", "AniBox Link is on (UDP port $port)")
    }

    fun stop() {
        running = false
        lock.withLock {
            for (p in peers.values) { p.chan?.close(); p.chan = null }
            forwards.values.forEach { runCatching { it.close() } }
            forwards.clear()
        }
        runCatching { sock.close() }
    }

    fun setGroup(g: ByteArray) = lock.withLock {
        group = g
        for (p in peers.values) {
            p.chan?.close(); p.chan = null
            p.sessions.clear(); p.path = null
            p.wantedUntil = now() + 60_000
        }
        byTag.clear(); pending.clear(); answered.clear(); welcomed.clear(); helloNow = null
    }

    private fun now() = System.currentTimeMillis()

    // -- sending ------------------------------------------------------------------------------------------------
    internal fun sendRaw(p: ByteArray, a: InetSocketAddress) {
        if (drop(a) || (a.address is Inet6Address && !v6)) return
        try {
            sock.send(DatagramPacket(p, p.size, a))
        } catch (_: Exception) {
        }
    }

    private fun deliver(peer: LinkPeer, pkt: ByteArray, path: Pair<String, Any>? = null) {
        val pa = path ?: peer.path ?: return
        if (pa.first == "d") sendRaw(pkt, pa.second as InetSocketAddress)
        else {
            val r = peers[pa.second as String] ?: return
            val rp = r.path
            if (rp != null && rp.first == "d") sendRaw(LinkWire.makeRelay(group, peer.id, me, 1, pkt), rp.second as InetSocketAddress)
        }
    }

    internal fun sendPlain(peer: LinkPeer, plain: ByteArray, path: Pair<String, Any>? = null) {
        val s = peer.session() ?: return
        deliver(peer, s.seal(plain), path)
    }

    private fun ping(): ByteArray = ByteBuffer.allocate(9).put(LinkWire.K_PING.toByte()).putDouble(now() / 1000.0).array()

    private fun helloPkt(): ByteArray {
        val h = helloNow
        if (h == null || now() - (h[3] as Long) > 20_000) {
            val (priv, pub) = LinkCrypto.keypair()
            val nonce = LinkCrypto.random(16)
            pending[nonce.key()] = priv to now()
            helloNow = arrayOf(priv, pub, nonce, now())
        }
        val c = helloNow!!
        return LinkWire.makeHello(group, me, boot, now() / 1000, c[1] as ByteArray, c[2] as ByteArray)
    }

    private fun sayHello(peer: LinkPeer?, addrs: List<InetSocketAddress>, relays: List<String>) {
        val pkt = helloPkt()
        addrs.forEach { sendRaw(pkt, it) }
        if (peer != null) for (r in relays) {
            val rp = peers[r]?.path ?: continue
            if (rp.first == "d") sendRaw(LinkWire.makeRelay(group, peer.id, me, 1, pkt), rp.second as InetSocketAddress)
        }
    }

    // -- receiving ----------------------------------------------------------------------------------------------
    private fun recvLoop(s: DatagramSocket) {
        val buf = ByteArray(2048)
        while (running) {
            val dp = DatagramPacket(buf, buf.size)
            try {
                s.receive(dp)
            } catch (_: Exception) {
                if (!running) return else continue
            }
            val a = InetSocketAddress(dp.address, dp.port)
            if (dp.length == 0 || drop(a)) continue
            val data = buf.copyOf(dp.length)
            try {
                if (data[0] == 'd'.code.toByte()) {
                    if (meetingPoint) dht.onPacket(data, a)
                    continue
                }
                lock.withLock { handle(data, "d" to a) }
            } catch (e: Exception) {
                DebugLog.w("link", "A packet was dropped: ${e.javaClass.simpleName}")
            }
        }
    }

    private fun peer(id: ByteArray): LinkPeer = peers.getOrPut(id.key()) { LinkPeer(id) }

    private fun handle(data: ByteArray, path: Pair<String, Any>) {
        when (data[0].toInt() and 0xFF) {
            LinkWire.HELLO, LinkWire.WELCOME -> onHello(data, path)
            LinkWire.DATA -> if (data.size > 5) byTag[data.copyOfRange(1, 5).key()]?.let { (p, s) -> onData(p, s, data, path) }
            LinkWire.CATCHUP, LinkWire.CATCHUP_K -> if (path.first == "d") onCatchupPkt(data)
            LinkWire.RELAY -> {
                if (path.first != "d") return
                val r = LinkWire.readRelay(group, data) ?: return
                if (r.to.contentEquals(me)) {
                    val via = peers.values.firstOrNull { it.path == path }?.hexId ?: return
                    if (!r.from.contentEquals(me) && r.inner.isNotEmpty() && (r.inner[0].toInt() and 0xFF) != LinkWire.RELAY) handle(r.inner, "r" to via)
                } else if (relay && r.ttl > 0) {
                    val dest = peers[r.to.key()]
                    val frm = peers[r.from.key()]
                    val dp = dest?.path
                    // only between linked devices this one reaches directly (never an open relay)
                    if (dp != null && dp.first == "d" && frm != null && frm.path == path) {
                        sendRaw(LinkWire.makeRelay(group, r.to, r.from, r.ttl - 1, r.inner), dp.second as InetSocketAddress)
                    }
                }
            }
        }
    }

    /** 0.72.0 (gap review G11): device id -> (its AniBox Link version, when): hellos of another version are dropped. */
    private val otherVersions = java.util.concurrent.ConcurrentHashMap<String, Pair<Int, Long>>()

    private fun otherVersion(p: LinkPeer): Int {
        val v = otherVersions[p.hexId] ?: return 0
        return if (p.chan != null || now() - v.second > OTHER_VERSION_MS) 0 else v.first
    }

    private fun onHello(data: ByteArray, path: Pair<String, Any>) {
        if (data.size >= 18 && (data[1].toInt() and 0xFF) != LinkWire.VERSION &&
            ((data[0].toInt() and 0xFF) == LinkWire.HELLO || (data[0].toInt() and 0xFF) == LinkWire.WELCOME)) {
            // 0.72.0 (gap review G11): not readable here, only noted for Check linking ("update it", not just "not
            // reached"); unchecked, it only changes a hint
            val from = data.copyOfRange(10, 18).key()
            if (otherVersions.size < 64 || otherVersions.containsKey(from)) otherVersions[from] = (data[1].toInt() and 0xFF) to now()
            return
        }
        val h = LinkWire.readHello(group, data)
        if (h == null) { onOldHello(data, path); return }
        if (h.from.contentEquals(me) || isBanned(h.from.key()) || !LinkWire.fresh(h.ts)) return
        // 0.49.0: the link is full; a device that isn't linked yet gets no answer (linked ones always do)
        // 0.53.0: unless it was let in once because its old self is in the link (LinkRepo.keyFor)
        if (peers[h.from.key()]?.member != true && full() && !isAdmitted(h.from.key())) return
        val nowS = now() / 1000
        val peer = peer(h.from)
        // 0.41.0: where a hello came from is only kept once the connection is confirmed (a hello can be recorded and
        // sent again by anyone who saw it; the address it then comes from isn't the device's)
        if (!peer.member) { peer.member = true; saveMembers() }
        if (h.welcome) {
            val mine = pending[h.echo.key()] ?: return
            val s = try { LinkCrypto.shared(mine.first, h.eph) } catch (_: Exception) { return }
            val keys = LinkCrypto.sessionKeys(s, h.echo, h.nonce, me, h.from)
            // 0.41.0: one welcome makes one session. Made a second time (the first was dropped here, or someone sent
            // the welcome again), its packets would be numbered from 1 again under the same keys.
            val used = h.echo.key() + h.from.key() + h.nonce.key()
            if (byTag.containsKey(keys.tagR.key()) || welcomed.containsKey(used)) return
            welcomed[used] = now()
            val sess = Session(keys, true, me, h.boot)
            addSession(peer, sess, path)
            confirm(peer, sess, path)
            sendPlain(peer, ping(), path)
            return
        }
        answered[h.from.key() + h.nonce.key()]?.let { deliver(peer, it.first, path); return }
        val (priv, pub) = LinkCrypto.keypair()
        val mine = LinkCrypto.random(16)
        val s = try { LinkCrypto.shared(priv, h.eph) } catch (_: Exception) { return }
        val keys = LinkCrypto.sessionKeys(s, h.nonce, mine, h.from, me)
        val sess = Session(keys, false, h.from, h.boot)
        addSession(peer, sess, path)
        val pkt = LinkWire.makeHello(group, me, boot, nowS, pub, mine, echo = h.nonce)
        answered[h.from.key() + h.nonce.key()] = pkt to now()
        deliver(peer, pkt, path)
    }

    private fun addSession(peer: LinkPeer, sess: Session, path: Pair<String, Any>) {
        peer.sessions[sess.tagIn.key()] = sess
        byTag[sess.tagIn.key()] = peer to sess
        // 0.41.0: at most 4 confirmed and 4 not yet confirmed ones, counted apart: hellos sent again by a stranger
        // make unconfirmed sessions only, and those never push out the connection in use. The path is set once the
        // session is confirmed ([usePath]).
        for (state in listOf(true, false)) {
            val tags = peer.sessions.entries.filter { it.value.confirmed == state }.sortedBy { it.value.created }.map { it.key }
            for (t in tags.dropLast(4)) { peer.sessions.remove(t); byTag.remove(t) }
        }
    }

    private fun confirm(peer: LinkPeer, sess: Session, path: Pair<String, Any>) {
        sess.confirmed = true
        if (!peer.boot.contentEquals(sess.boot)) {
            if (peer.chan != null) DebugLog.i("link", "${peer.label()} started again: its connection is made anew")
            peer.chan?.close()
            peer.chan = null
            peer.boot = sess.boot
            for (t in peer.sessions.filter { !it.value.boot.contentEquals(sess.boot) }.keys.toList()) { peer.sessions.remove(t); byTag.remove(t) }
        }
        usePath(peer, path)
        if (peer.chan == null) {
            peer.chan = Channel(peer)
            DebugLog.i("link", "Connected to ${peer.label()} (${how(peer)})")
            sendInfo(peer)
        }
    }

    private fun usePath(peer: LinkPeer, path: Pair<String, Any>) {
        val t = now()
        if (path.first == "d") {
            peer.lastDirect = t
            peer.worked(path.second as InetSocketAddress)
            if (peer.path != path) {
                if (peer.path?.first == "r") DebugLog.i("link", "${peer.label()} is now reached directly")
                peer.path = path
            }
        } else if (peer.path == null || (peer.path?.first == "d" && t - peer.lastDirect > 20_000)) {
            peer.path = path
            peer.probeSince = t
        }
    }

    private fun onData(peer: LinkPeer, sess: Session, data: ByteArray, path: Pair<String, Any>) {
        val plain = sess.open(data) ?: return
        if (plain.isEmpty()) return
        if (!sess.confirmed || !peer.boot.contentEquals(sess.boot)) confirm(peer, sess, path) else usePath(peer, path)
        if (peer.chan == null) { peer.chan = Channel(peer); sendInfo(peer) }
        when (plain[0].toInt()) {
            LinkWire.K_PING -> sendPlain(peer, byteArrayOf(LinkWire.K_PONG.toByte()) + plain.copyOfRange(1, plain.size), path)
            LinkWire.K_REL, LinkWire.K_ACK -> {
                if (plain.size < 9) return
                val head = ByteBuffer.wrap(plain, 1, 8)
                val theirs = head.int
                val mine = head.int
                var ch = peer.chan ?: return
                if (theirs == 0 || (mine != 0 && mine != ch.epoch)) return // meant for a channel this device closed since
                if (theirs != ch.peerEpoch) {
                    if (ch.pristine()) {
                        ch.peerEpoch = theirs
                    } else {
                        // the other side started its channel anew (alone): this side does too, and the packet is
                        // left out (it comes again), so both ends count from 1 together
                        DebugLog.i("link", "${peer.label()} started its channel anew; this side does too")
                        ch.close()
                        ch = Channel(peer)
                        ch.peerEpoch = theirs
                        peer.chan = ch
                        sendInfo(peer)
                        return
                    }
                }
                ch.onPacket(plain[0].toInt(), plain)
            }
        }
    }

    // -- what devices tell each other ---------------------------------------------------------------------------
    /** Home IPv4 first, then the public ones, then IPv6 (an INFO that's too long keeps the first ones). */
    fun ownAddrs(): List<String> {
        val local = LinkWire.localAddresses()
        val v4 = local.filter { it !is Inet6Address }.map { LinkWire.addrText(InetSocketAddress(it, port)) }
        val v6s = if (v6) local.filterIsInstance<Inet6Address>().map { LinkWire.addrText(InetSocketAddress(it, port)) } else emptyList()
        val pub = listOfNotNull(mapped, public, public6?.takeIf { v6 }).map { LinkWire.addrText(it) }
        return LinkedHashSet(v4.take(1) + pub + v4.drop(1) + v6s).toList().take(12)
    }

    private fun sendInfo(peer: LinkPeer) {
        val ch = peer.chan ?: return
        peer.lastInfo = now()
        val seen = peer.path?.takeIf { it.first == "d" }?.second as? InetSocketAddress
        // the devices this one can pass packets to come first
        val known = peers.values.filter { it !== peer && it.member }
            .map { p -> Triple(p, p.best(6).map { LinkWire.addrText(it) }, p.chan != null && p.path?.first == "d") }
            .sortedBy { !it.third }
        val offers = runCatching { offersFn() }.getOrDefault(emptyList()).take(24)
        val own = ownAddrs()
        val seenText = seen?.let { LinkWire.addrText(it) } ?: ""
        // 0.41.0: the INFO has to fit one packet. With many devices or long (IPv6) addresses it's made shorter step
        // by step (fewer addresses, then fewer devices) instead of not being sent at all: without it the other side
        // doesn't know what this device offers.
        var body = ByteArray(0)
        for (step in LinkWire.INFO_STEPS) {
            val others = JSONArray()
            for ((p, addrs, direct) in known.take(step[0])) {
                others.put(JSONObject().put("id", p.hexId).put("name", p.name).put("kind", p.kind)
                    .put("addrs", JSONArray(addrs.take(step[1]))).put("direct", direct))
            }
            body = JSONObject().put("name", name).put("kind", kind).put("ver", version).put("offers", JSONArray(offers.take(step[3])))
                .put("relay", relay).put("addrs", JSONArray(own.take(step[2]))).put("seen", seenText).put("pk", LinkCrypto.hex(pk))
                .also { limitInfo(peer, it) }
                .put("peers", others)
                .toString().toByteArray(Charsets.UTF_8)
            if (body.size <= LinkWire.INFO_MAX) break
        }
        if (body.size <= LinkWire.INFO_MAX) ch.sendFrame(LinkWire.frame(LinkWire.F_INFO, 0, body))
        else DebugLog.w("link", "This device's INFO for ${peer.label()} is too long (${body.size} bytes) and wasn't sent")
        sendKeeper(peer) // 0.43.0: after the INFO, so the other side knows this device's key first
        if (peer.aboutSentOn !== ch) sendAbout(peer)
    }

    // -- ABOUT (0.52.0 / PC 1.82.0, map I50): libraries and the Sync folder's place -----------------------------------
    @Volatile private var aboutDue = false
    private var lastAboutAll = 0L

    private fun sendAbout(peer: LinkPeer) {
        val ch = peer.chan ?: return
        val body = runCatching { aboutFn() }.getOrNull() ?: return
        if (body.size > LinkWire.INFO_MAX) return
        ch.sendFrame(LinkWire.frame(LinkWire.F_ABOUT, 0, body))
        peer.aboutSentOn = ch
    }

    /** The libraries or the Sync folder changed: the connected devices are told again (at most once a minute). */
    fun aboutChanged() { aboutDue = true }

    /** 0.59.0 (shared links): what this device offers changed (a share was accepted): tell the connected devices now. */
    fun infoNow() = lock.withLock { peers.values.filter { it.chan != null }.forEach { sendInfo(it) } }

    internal fun onAbout(peer: LinkPeer, body: ByteArray) {
        val a = LinkAbout.parse(body) ?: return
        if (a == peer.about) return
        peer.about = a
        if (peer.member) saveMembers()
    }

    internal fun onInfo(peer: LinkPeer, body: ByteArray) {
        val info = try { JSONObject(String(body, Charsets.UTF_8)) } catch (_: Exception) { return }
        var changed = peer.name != info.optString("name").take(60) || peer.kind != info.optString("kind").take(10) ||
            peer.offers() != (info.optJSONArray("offers")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty())
        peer.name = info.optString("name").take(60)
        peer.kind = info.optString("kind").take(10)
        peer.info = info
        info.optJSONArray("addrs")?.let { a -> for (i in 0 until minOf(12, a.length())) LinkWire.parseAddr(a.optString(i))?.let { peer.hear(it) } }
        LinkWire.parseAddr(info.optString("seen"))?.let {
            if (!LinkWire.privateIp(it.address.hostAddress.orEmpty())) { if (it.address is Inet6Address) public6 = it else public = it }
        }
        // 0.42.0: its own public key, pinned the first time (a later, different one is ignored: only relinking resets it)
        LinkCrypto.unhex(info.optString("pk"))?.takeIf { it.size == 32 }?.let { k ->
            if (peer.pk.isEmpty()) {
                peer.pk = k; changed = true
                if (keeperId.contentEquals(me)) {
                    sendKeeper(peer) // the key keeper's word for it too, now that their pair key is known
                    if (limit.v > 0 && limit.by.contentEquals(me)) sendInfo(peer) // 0.49.0: the limit again, with the keeper's proof
                }
            }
            else if (!k.contentEquals(peer.pk)) DebugLog.i("link", "${peer.label()} named another device key; the first one is kept")
        }
        val jt = maxOf(0L, info.optLong("jt"))
        if (jt > 0 && jt != peer.jt) { peer.jt = jt; changed = true }
        takeLimit(peer, info)
        val list = info.optJSONArray("peers") ?: JSONArray()
        for (i in 0 until minOf(32, list.length())) {
            val o = list.optJSONObject(i) ?: continue
            val pid = LinkCrypto.unhex(o.optString("id"))?.takeIf { it.size == 8 && !it.contentEquals(me) && !isBanned(it.key()) } ?: continue
            val p = peer(pid)
            if (!p.member) { p.member = true; changed = true }
            if (p.name.isEmpty()) p.name = o.optString("name").take(60)
            if (p.kind.isEmpty()) p.kind = o.optString("kind").take(10)
            o.optJSONArray("addrs")?.let { a -> for (j in 0 until minOf(6, a.length())) LinkWire.parseAddr(a.optString(j))?.let { p.hear(it) } }
            if (p.chan == null) p.wantedUntil = maxOf(p.wantedUntil, now() + 30_000)
        }
        if (changed) saveMembers()
    }

    internal fun onKeyFrame(peer: LinkPeer, body: ByteArray) {
        val msg = try { JSONObject(String(body, Charsets.US_ASCII)) } catch (_: Exception) { return }
        val g = LinkCrypto.unhex(msg.optString("key"))?.takeIf { it.size == 32 } ?: return
        if (g.contentEquals(group)) return
        DebugLog.i("link", "${peer.label()} uses a new link key (a device was removed, or two groups were joined); this device uses it now")
        val raw = ArrayList<ByteArray>()
        msg.optJSONArray("removed")?.let { a ->
            for (i in 0 until minOf(a.length(), LinkWire.REMOVED_MAX * 4)) {
                LinkCrypto.unhex(a.optString(i))?.takeIf { it.size == 8 }?.let { raw += it }
            }
        }
        val removed = raw.filter { !it.contentEquals(me) }
        // 0.43.0: while a key keeper is set, only its word counts; 0.54.0: or the drop this device said yes to
        if (keeperId.isNotEmpty() && msg.has(KeeperDrop.KIND)) { if (!keyFromDrop(peer, msg, g, raw)) return }
        else if (keeperId.isNotEmpty() && !keyFromKeeper(peer, msg, g, raw)) return
        removed.forEach { forgetPeer(it.key()) }
        Thread({ takeKey(g, removed, 1000) }, "anibox-link-key").apply { isDaemon = true }.start()
    }

    private fun forgetPeer(hexId: String) {
        val p = peers.remove(hexId) ?: return
        p.chan?.close()
        p.sessions.keys.forEach { byTag.remove(it) }
    }

    /** Moves to the new group key [g]; the old one is kept for devices that are off (catch-up, 0.42.0). */
    private fun takeKey(g: ByteArray, removed: List<ByteArray>, delayMs: Long) {
        if (delayMs > 0) Thread.sleep(delayMs) // the acknowledgement goes out under the old key first
        lock.withLock {
            if (g.contentEquals(group) || taking?.contentEquals(g) == true) return
            taking = g
            removed.forEach { forgetPeer(it.key()) }
            retire(group, removed)
        }
        runCatching { onKey(g) }
        setGroup(g)
        lock.withLock { taking = null; saveMembers(); saveCatchup() }
    }

    // -- catch-up: devices that were off when a device was removed (0.42.0) ------------------------------------------
    internal fun isBanned(hexId: String): Boolean = (banned[hexId] ?: 0L) > now()

    private fun loadCatchup(c: JSONObject) {
        val t = now()
        c.optJSONArray("old")?.let { a ->
            for (i in 0 until minOf(a.length(), LinkWire.OLD_KEYS_MAX)) {
                val e = a.optJSONObject(i) ?: continue
                val g = LinkCrypto.unhex(e.optString("g"))?.takeIf { it.size == 32 } ?: continue
                val until = (e.optDouble("until", 0.0) * 1000).toLong()
                if (until > t) old += Triple(g, LinkCrypto.groupId(g), until)
            }
        }
        c.optJSONObject("banned")?.let { b ->
            for (k in b.keys().asSequence().take(LinkWire.BANNED_MAX)) {
                val until = (b.optDouble(k, 0.0) * 1000).toLong()
                if (LinkCrypto.unhex(k)?.size == 8 && until > t) banned[k] = until
            }
        }
        c.optJSONObject("keeper")?.let { loadKeeper(it) }
    }

    /** What [onCatchup] saves (old keys: keep it like the group key). Times in Unix seconds, as on the PC. */
    fun catchupState(): JSONObject = lock.withLock {
        val o = JSONArray()
        for ((g, _, until) in old) o.put(JSONObject().put("g", LinkCrypto.hex(g)).put("until", until / 1000))
        val b = JSONObject()
        for ((k, until) in banned) b.put(k, until / 1000)
        val out = JSONObject().put("old", o).put("banned", b)
        // 0.43.0: the key keeper, only once one was ever named (the 0.42.0 shape otherwise)
        if (keeperId.isNotEmpty() || keeperN > 0 || keeperKn > 0 || kchain.isNotEmpty() || kvouch != null || dropOut != null || dropIn != null) out.put("keeper", keeperState())
        out
    }

    private fun saveCatchup() {
        try { onCatchup(catchupState()) } catch (e: Exception) { DebugLog.w("link", "The old keys weren't saved: ${e.javaClass.simpleName}") }
    }

    /** The group key changes: the old one is kept for [LinkWire.CATCHUP_DAYS], the removed devices are refused as long. */
    private fun retire(oldG: ByteArray, removed: List<ByteArray>) {
        val until = now() + LinkWire.CATCHUP_DAYS * 86_400_000L
        for (x in removed) if (x.size == 8 && !x.contentEquals(me)) banned[x.key()] = until
        if (banned.size > LinkWire.BANNED_MAX) {
            banned.entries.sortedBy { it.value }.take(banned.size - LinkWire.BANNED_MAX).map { it.key }.forEach { banned.remove(it) }
        }
        if (oldG.size == 32) {
            old.removeAll { it.first.contentEquals(oldG) }
            old.add(0, Triple(oldG, LinkCrypto.groupId(oldG), until))
            while (old.size > LinkWire.OLD_KEYS_MAX) old.removeAt(old.size - 1)
        }
    }

    private fun pruneCatchup() {
        val t = now()
        val n = old.size + banned.size
        old.removeAll { it.third <= t || it.first.contentEquals(group) }
        banned.entries.removeAll { it.value <= t }
        if (old.size + banned.size != n) saveCatchup()
    }

    /** The pair key with that device (both know each other's device key), else null. */
    private fun pairWith(p: LinkPeer): ByteArray? {
        if (p.pk.size != 32) return null
        val c = p.pair
        if (c != null && c.first.contentEquals(p.pk)) return c.second
        val k = try { LinkCrypto.pairKey(sk, p.pk, me, p.id) } catch (_: Exception) { return null }
        p.pair = p.pk to k
        return k
    }

    private fun sendCatchup(p: LinkPeer, oldGid: ByteArray, addrs: List<InetSocketAddress>) {
        val pair = pairWith(p) ?: return
        val t = now()
        var gone = banned.entries.filter { it.value > t }.sortedByDescending { it.value }.take(LinkWire.REMOVED_MAX).mapNotNull { LinkCrypto.unhex(it.key) }
        val pkts = arrayListOf(LinkWire.makeCatchup(pair, oldGid, me, p.id, t / 1000, LinkCrypto.random(16), group, gone))
        // 0.43.0: with the key keeper's word for this device (a device that knows the keeper takes only that one; older
        // ones take the plain packet above)
        val v = kvouch
        var vouch: LinkWire.Vouch? = null
        val vp = v?.proofs?.get(p.hexId)
        if (v != null && vp != null && v.gid.contentEquals(LinkCrypto.groupId(group))) { vouch = LinkWire.Vouch(v.kid, v.kn, vp); gone = v.removed }
        val chain = kchain.mapNotNull { st -> st.proofs[p.hexId]?.let { st to it } }
        if (vouch != null || chain.isNotEmpty()) pkts += LinkWire.makeCatchupK(pair, oldGid, me, p.id, t / 1000, LinkCrypto.random(16), group, gone, vouch, chain)
        for (a in addrs) for (pkt in pkts) sendRaw(pkt, a)
    }

    /** A hello made with a key this device used before: a linked device that was off gets the new key. */
    private fun onOldHello(data: ByteArray, path: Pair<String, Any>) {
        if (path.first != "d" || data.size < 10) return
        val gid = data.copyOfRange(2, 10)
        val o = old.firstOrNull { it.second.contentEquals(gid) } ?: return
        val h = LinkWire.readHello(o.first, data) ?: return
        if (h.from.contentEquals(me) || isBanned(h.from.key()) || !LinkWire.fresh(h.ts)) return
        val p = peers[h.from.key()] ?: return
        val t = now()
        if (!p.member || t - p.lastCatchup < 5_000) return
        p.lastCatchup = t
        if (pairWith(p) != null) {
            DebugLog.i("link", "${p.label()} still uses an old link key; it gets the new one")
            sendCatchup(p, o.second, listOf(path.second as InetSocketAddress))
        }
    }

    /** A linked device hands this one the new key (it was off when a device was removed). */
    private fun onCatchupPkt(data: ByteArray) {
        val h = LinkWire.catchupHead(data) ?: return
        if (!h.gid.contentEquals(LinkCrypto.groupId(group)) || !h.to.contentEquals(me) || h.from.contentEquals(me) ||
            isBanned(h.from.key()) || !LinkWire.fresh(h.ts)) return
        val p = peers[h.from.key()]?.takeIf { it.member } ?: return
        val c = LinkWire.readCatchup(pairWith(p) ?: return, data) ?: return
        // 0.43.0: the key keeper's statements first (it may have handed over or given up the role meanwhile)
        var took = false
        for (st in c.chain) {
            st.proofs[me.key()] = st.proof
            if (takeStatement(st, st.proof)) took = true
        }
        if (took) { saveCatchup(); spreadKeeper(p) }
        if (c.key.contentEquals(group) || c.removed.any { it.contentEquals(me) }) return
        if (keeperId.isNotEmpty() && !vouched(c) && !dropCaughtUp(p, c)) {
            DebugLog.i("link", "${p.label()} offered a new link key without the key keeper's word; refused")
            return
        }
        DebugLog.i("link", "${p.label()} brought this device up to date (new link key, ${c.removed.size} device(s) removed while it was off)")
        Thread({ takeKey(c.key, c.removed, 0) }, "anibox-link-key").apply { isDaemon = true }.start()
    }

    /**
     * [error] (0.43.0): "keeper_off" (the key keeper can't be reached) or "keeper_itself" (it was one of the ids);
     * [keeper]: its name; [viaKeeper]: the keeper did the removal.
     */
    class Removed(val reached: List<String>, val missed: List<String>, val catchUp: List<String> = emptyList(),
                  val error: String = "", val keeper: String = "", val viaKeeper: Boolean = false)

    /**
     * This device takes another group's key (linking joined two groups): the linked devices connected now get it too,
     * so they stay together. Returns their names; devices that are off need linking again. Blocking (up to [waitMs]).
     */
    fun handOver(g: ByteArray, waitMs: Long = 3000): List<String> {
        val reached = ArrayList<String>()
        if (g.size != 32 || g.contentEquals(group)) return reached
        lock.withLock {
            // 0.43.0: the key keeper joins another group: it gives the role up first ("no keeper", its own word), so its
            // devices take the new key. With another device as keeper they refuse it (link them again).
            if (keeperId.contentEquals(me)) issue(ByteArray(0), ByteArray(0))
            for (p in peers.values) {
                val ch = p.chan
                if (p.member && ch != null && p.session() != null) {
                    ch.sendFrame(LinkWire.frame(LinkWire.F_KEY, 0, JSONObject().put("key", LinkCrypto.hex(g)).put("removed", JSONArray()).toString().toByteArray(Charsets.US_ASCII)))
                    reached += p.label()
                }
            }
        }
        val end = now() + waitMs
        while (reached.isNotEmpty() && now() < end) {
            if (lock.withLock { peers.values.all { it.chan?.idle() != false } }) break
            Thread.sleep(100)
        }
        // the devices that are off get the new key when they're back (catch-up, 0.42.0); another group: its own key
        // keeper (if any) counts from now on
        lock.withLock { retire(group, emptyList()); clearKeeper(); saveCatchup() }
        return reached
    }

    /**
     * Removes devices (a lost phone): a new key to every linked device reached now. The ones that are off get it when
     * they're back within 30 days ([Removed.catchUp]: both know each other's device key); the rest (older AniBox) need
     * linking again. The removed ones are refused from now on.
     */
    fun remove(ids: List<String>): Removed {
        val gone = ids.map { it.lowercase() }.distinct().mapNotNull { LinkCrypto.unhex(it)?.takeIf { b -> b.size == 8 && !b.contentEquals(me) } }
        val kid = lock.withLock { keeperId }
        // 0.43.0: while another device keeps the keys, this one asks it to remove them
        if (kid.isNotEmpty() && !kid.contentEquals(me)) return removeViaKeeper(gone.sortedBy { it.key() })
        val g = LinkCrypto.random(32)
        val sent = ArrayList<Pair<LinkPeer, Channel>>()
        val off = ArrayList<LinkPeer>()
        lock.withLock {
            gone.forEach { forgetPeer(it.key()) }
            val names = JSONArray(gone.map { it.key() }.sorted())
            val vouch = if (keeperId.contentEquals(me)) vouchNewKey(g, gone) else null
            for (p in peers.values.toList()) {
                if (!p.member) continue
                val ch = p.chan
                if (ch != null && p.session() != null) {
                    val msg = if (vouch != null) keyMsg(g, vouch, p) else JSONObject().put("key", LinkCrypto.hex(g)).put("removed", names)
                    ch.sendFrame(LinkWire.frame(LinkWire.F_KEY, 0, msg.toString().toByteArray(Charsets.US_ASCII)))
                    sent += p to ch
                } else off += p
            }
        }
        val end = now() + 4000
        while (now() < end) {
            if (lock.withLock { peers.values.all { it.chan?.idle() != false } }) break
            Thread.sleep(100)
        }
        val reached = ArrayList<String>()
        lock.withLock {
            // 0.42.0: reached = the key was acknowledged (a device switched off a moment ago still looks connected)
            for ((p, ch) in sent) if (p.chan === ch && ch.delivered()) reached += p.label() else off += p
            retire(group, gone)
        }
        onKey(g)
        setGroup(g)
        lock.withLock { saveMembers(); saveCatchup() }
        return Removed(reached, off.map { it.label() }, off.filter { it.pk.size == 32 }.map { it.label() })
    }

    /**
     * 0.53.0 / PC 1.83.0 (clean uninstall): this device leaves the link and tells the others, with the usual removal
     * naming itself; no new wire format. Without a key keeper: a new key to every linked device reached now, with this
     * device's id on its removed list (they forget and refuse it; devices that are off get key and list from them by
     * catch-up). With another device as key keeper: that one is asked to remove this device (the "remove" ask may name
     * the asker). This device keeping the keys: nothing is sent ([Removed.error] "keeper_me"; hand the role over first).
     * This device's own key and list stay: the caller forgets them afterwards. Blocking (up to ~4 s, ~17 s via the keeper).
     */
    fun leave(): Removed {
        val kid = lock.withLock { keeperId }
        if (kid.contentEquals(me)) return Removed(emptyList(), emptyList(), emptyList(), "keeper_me", name)
        if (kid.isNotEmpty()) return leaveViaKeeper(kid)
        val g = LinkCrypto.random(32)
        val sent = ArrayList<Pair<LinkPeer, Channel>>()
        val off = ArrayList<LinkPeer>()
        lock.withLock {
            val msg = JSONObject().put("key", LinkCrypto.hex(g)).put("removed", JSONArray(listOf(me.key())))
            for (p in peers.values.toList()) {
                if (!p.member || isBanned(p.hexId)) continue
                val ch = p.chan
                if (ch != null && p.session() != null) {
                    ch.sendFrame(LinkWire.frame(LinkWire.F_KEY, 0, msg.toString().toByteArray(Charsets.US_ASCII)))
                    sent += p to ch
                } else off += p
            }
        }
        val end = now() + 4000
        while (now() < end) {
            if (lock.withLock { peers.values.all { it.chan?.idle() != false } }) break
            Thread.sleep(100)
        }
        val reached = ArrayList<String>()
        lock.withLock {
            // acknowledged, or the other side already closed the connection because it forgot this device
            for ((p, ch) in sent) if (ch.delivered() || p.chan !== ch) reached += p.label() else off += p
        }
        return Removed(reached, off.map { it.label() }, if (reached.isNotEmpty()) off.filter { it.pk.size == 32 }.map { it.label() } else emptyList())
    }

    /** [leave] with another device as key keeper: it is asked to remove this device; done once it closed the connection. */
    private fun leaveViaKeeper(kid: ByteArray): Removed {
        val kname = lock.withLock { keeperName() }
        if (!reachKeeper(5000)) return Removed(emptyList(), emptyList(), emptyList(), "keeper_off", kname)
        val asked = lock.withLock { askKeeper("remove", listOf(me)) > 0 }
        val end = now() + 12_000
        while (asked && now() < end) {
            // the key keeper forgets this device first (its connection closes), then hands the others a new key
            if (lock.withLock { peers[kid.key()]?.chan == null }) return Removed(emptyList(), emptyList(), emptyList(), "", kname, viaKeeper = true)
            Thread.sleep(100)
        }
        return Removed(emptyList(), emptyList(), emptyList(), "keeper_off", kname)
    }

    // -- the key keeper (0.43.0, optional; linknet.py the same) -------------------------------------------------------
    // While no device keeps the keys, everything works as in 0.42.0: any linked device can hand out a new group key.
    // While one does, a key change (KEY frame, catch-up, the removed list) counts only with its word, made for each
    // device with the pair key of the two (LinkCrypto.keeperKeyProof): a removed phone has the old group key, but no
    // pair key it could make that word with. Who keeps the keys is named in statements (LinkCrypto.keeperSetProof): with
    // no keeper yet by any linked device for itself, later only by the keeper (hand-over, or "no keeper" when switched off).

    class KeeperInfo(val id: String, val name: String, val me: Boolean)

    /** Which device keeps the keys, or null (none). */
    fun keeper(): KeeperInfo? = lock.withLock { if (keeperId.isEmpty()) null else KeeperInfo(keeperId.key(), keeperName(), keeperId.contentEquals(me)) }

    private fun keeperName(): String = when {
        keeperId.isEmpty() -> ""
        keeperId.contentEquals(me) -> name
        else -> peers[keeperId.key()]?.label() ?: keeperId.key()
    }

    private fun pairPk(id: ByteArray, pk: ByteArray): ByteArray? {
        if (pk.size != 32) return null
        val k = id.key() + pk.key()
        pairs[k]?.let { return it }
        return try { LinkCrypto.pairKey(sk, pk, me, id).also { pairs[k] = it } } catch (_: Exception) { null }
    }

    private fun stJson(st: LinkWire.Statement, first: String? = null, limit: Int? = null): JSONObject {
        val items = st.proofs.entries.sortedBy { it.key != first }.let { if (limit != null) it.take(limit) else it }
        val p = JSONObject()
        for ((k, v) in items) p.put(k, LinkCrypto.hex(v))
        return JSONObject().put("by", st.by.key()).put("keeper", st.keeper.key()).put("kpk", st.kpk.key()).put("n", st.n).put("p", p)
    }

    private fun proofsFrom(o: JSONObject?): MutableMap<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        if (o == null) return out
        for (k in o.keys().asSequence().take(64)) {
            val pr = LinkCrypto.unhex(o.optString(k))?.takeIf { it.size == 16 } ?: continue
            if (LinkCrypto.unhex(k)?.size == 8) out[k.lowercase()] = pr
        }
        return out
    }

    private fun stParse(o: JSONObject?): LinkWire.Statement? {
        if (o == null) return null
        val by = LinkCrypto.unhex(o.optString("by"))?.takeIf { it.size == 8 } ?: return null
        val kid = LinkCrypto.unhex(o.optString("keeper")) ?: return null
        val kpk = LinkCrypto.unhex(o.optString("kpk")) ?: return null
        val n = o.optLong("n", 0)
        if (n <= 0 || (kid.isNotEmpty() && (kid.size != 8 || kpk.size != 32)) || (kid.isEmpty() && kpk.isNotEmpty())) return null
        return LinkWire.Statement(by, kid, kpk, n, proofsFrom(o.optJSONObject("p")))
    }

    /** [make] with k proofs (all first, then fewer) as JSON that fits one packet. */
    private fun fit(make: (Int?) -> JSONObject): ByteArray {
        var k: Int? = null
        while (true) {
            val body = make(k).toString().toByteArray(Charsets.US_ASCII)
            if (body.size <= LinkWire.INFO_MAX || k == 0) return body
            k = when { k == null -> 16; k > 2 -> k - 2; else -> 0 }
        }
    }

    private fun keeperState(): JSONObject {
        val o = JSONObject().put("id", keeperId.key()).put("pk", keeperPk.key()).put("n", keeperN).put("kn", keeperKn)
            .put("chain", JSONArray(kchain.map { stJson(it) }))
        kvouch?.let { v ->
            val p = JSONObject()
            for ((k, x) in v.proofs) p.put(k, LinkCrypto.hex(x))
            o.put("v", JSONObject().put("kid", v.kid.key()).put("kn", v.kn).put("gid", v.gid.key())
                .put("removed", JSONArray(v.removed.map { it.key() })).put("p", p))
        }
        // 0.54.0: a drop under way here, and this device's yes to another device's drop
        dropOut?.let { d ->
            val asks = JSONObject()
            for ((k, a) in d.asks) asks.put(k, JSONObject().put("state", a.state).put("ts", a.ts))
            o.put("drop_out", JSONObject().put("keeper", d.keeper.key()).put("name", d.name).put("started", d.started / 1000).put("asks", asks))
        }
        dropIn?.let { d ->
            o.put("dropok", JSONObject().put("by", d.by.key()).put("k", d.keeper.key()).put("ts", d.ts).put("until", d.until / 1000))
        }
        return o
    }

    private fun loadKeeper(k: JSONObject) {
        val kid = LinkCrypto.unhex(k.optString("id")) ?: return
        val kpk = LinkCrypto.unhex(k.optString("pk")) ?: return
        if (kid.isNotEmpty() && (kid.size != 8 || kpk.size != 32)) return
        keeperId = kid
        keeperPk = if (kid.isEmpty()) ByteArray(0) else kpk
        keeperN = maxOf(0L, k.optLong("n", 0))
        keeperKn = maxOf(0L, k.optLong("kn", 0))
        kchain.clear()
        k.optJSONArray("chain")?.let { a -> for (i in maxOf(0, a.length() - LinkWire.KEEPER_CHAIN) until a.length()) stParse(a.optJSONObject(i))?.let { kchain += it } }
        kvouch = k.optJSONObject("v")?.let { v ->
            val vk = LinkCrypto.unhex(v.optString("kid"))?.takeIf { it.size == 8 } ?: return@let null
            val gid = LinkCrypto.unhex(v.optString("gid"))?.takeIf { it.size == 8 } ?: return@let null
            val rm = v.optJSONArray("removed")?.let { a -> (0 until minOf(a.length(), LinkWire.REMOVED_MAX)).mapNotNull { LinkCrypto.unhex(a.optString(it))?.takeIf { x -> x.size == 8 } } }.orEmpty()
            KVouch(vk, v.optLong("kn", 0), gid, rm, proofsFrom(v.optJSONObject("p")))
        }
        dropOut = k.optJSONObject("drop_out")?.let { d ->
            val dk = LinkCrypto.unhex(d.optString("keeper"))?.takeIf { it.size == 8 } ?: return@let null
            val asks = LinkedHashMap<String, DOut>()
            d.optJSONObject("asks")?.let { a ->
                for (id in a.keys().asSequence().take(64)) {
                    val e = a.optJSONObject(id) ?: continue
                    if (LinkCrypto.unhex(id)?.size != 8) continue
                    val st = e.optString("state", "waiting").takeIf { it == "yes" } ?: "waiting"
                    asks[id] = DOut(e.optLong("ts", 0), "", st)
                }
            }
            DropOut(dk, d.optString("name").take(60), d.optLong("started", 0) * 1000, asks)
        }
        dropIn = k.optJSONObject("dropok")?.let { d ->
            val by = LinkCrypto.unhex(d.optString("by"))?.takeIf { it.size == 8 } ?: return@let null
            val dk = LinkCrypto.unhex(d.optString("k"))?.takeIf { it.size == 8 } ?: return@let null
            DropIn(by, dk, d.optLong("ts", 0), d.optLong("until", 0) * 1000)
        }
    }

    private fun clearKeeper() {
        keeperId = ByteArray(0); keeperPk = ByteArray(0); keeperN = 0; keeperKn = 0
        kchain.clear(); kvouch = null
    }

    /** A statement about who keeps the keys, with its proof for this device: taken (true) or refused. */
    private fun takeStatement(st: LinkWire.Statement, proof: ByteArray?): Boolean {
        val kid = st.keeper
        if (st.n <= keeperN || st.by.contentEquals(me) || isBanned(st.by.key()) || (kid.isNotEmpty() && isBanned(kid.key()))) return false
        if (keeperId.isNotEmpty() && !st.by.contentEquals(keeperId)) return false // while a device keeps the keys, only it names the next one
        // 0.50.0: with no keeper yet, only the device that decides names the first one (after its person's Accept)
        if (keeperId.isEmpty() && !st.by.contentEquals(ruleDecider()) && !(keeperN == 0L && now() / 1000 < newcomerUntil)) return false
        val byPk = if (st.by.contentEquals(keeperId)) keeperPk else peers[st.by.key()]?.takeIf { it.member }?.pk ?: ByteArray(0)
        val pair = pairPk(st.by, byPk) ?: return false
        if (proof == null || !java.security.MessageDigest.isEqual(LinkCrypto.keeperSetProof(pair, st.by, me, st.n, kid, st.kpk), proof)) return false
        if (kid.isNotEmpty()) {
            if (kid.size != 8 || st.kpk.size != 32) return false
            when {
                kid.contentEquals(me) -> if (!st.kpk.contentEquals(pk)) return false
                kid.contentEquals(st.by) -> if (!st.kpk.contentEquals(byPk)) return false
                else -> {
                    val kp = peers[kid.key()]
                    if (kp != null && kp.pk.isNotEmpty() && !kp.pk.contentEquals(st.kpk)) return false
                    if (kp == null || kp.pk.isEmpty()) {
                        if (!st.by.contentEquals(keeperId)) return false // only the keeper can name a device this one doesn't know the key of
                        val np = peer(kid)
                        np.member = true; np.pk = st.kpk
                        saveMembers()
                    }
                }
            }
        }
        applyStatement(st)
        if (kid.contentEquals(me) && myAsk != null) { myAsk = null; runCatching { onKeeperAsk() } } // 0.50.0: asked and accepted
        DebugLog.i("link", if (kid.isNotEmpty()) "The key keeper is now ${keeperName()}" else "No device keeps the keys any more")
        return true
    }

    private fun applyStatement(st: LinkWire.Statement) {
        keeperN = st.n
        keeperId = st.keeper
        keeperPk = if (st.keeper.isEmpty()) ByteArray(0) else st.kpk
        kchain.removeAll { it.n == st.n }
        kchain += st
        while (kchain.size > LinkWire.KEEPER_CHAIN) kchain.removeAt(0)
    }

    /** This device's own statement: [kid] keeps the keys (empty: nobody), with a proof for every linked device. */
    private fun issue(kid: ByteArray, kpk: ByteArray): LinkWire.Statement {
        val n = maxOf(now() / 1000, keeperN + 1)
        val st = LinkWire.Statement(me, kid, if (kid.isEmpty()) ByteArray(0) else kpk, n)
        for (p in peers.values) {
            if (!p.member || isBanned(p.hexId)) continue
            val pair = pairWith(p) ?: continue
            st.proofs[p.hexId] = LinkCrypto.keeperSetProof(pair, me, p.id, n, st.keeper, st.kpk)
        }
        applyStatement(st)
        saveCatchup()
        spreadKeeper(null)
        return st
    }

    private fun spreadKeeper(skip: LinkPeer?) {
        for (p in peers.values.toList()) if (p !== skip && p.member && p.chan != null && p.session() != null) sendKeeper(p)
    }

    /** The statements to a connected device (each once per connection; the keeper adds a proof for a device it didn't know the key of yet). */
    private fun sendKeeper(p: LinkPeer) {
        val ch = p.chan ?: return
        if (!p.member || isBanned(p.hexId)) return
        if (keeperId.contentEquals(me) && p.pk.size == 32 && kchain.lastOrNull()?.proofs?.containsKey(p.hexId) != true) {
            val last = kchain.lastOrNull()
            val pair = pairWith(p)
            if (last != null && last.by.contentEquals(me) && pair != null) {
                last.proofs[p.hexId] = LinkCrypto.keeperSetProof(pair, me, p.id, last.n, last.keeper, last.kpk)
                saveCatchup()
            } else if (pair != null) {
                issue(me, pk) // sends to every connected device, this one too
                return
            }
        }
        if (p.keeperSent.first !== ch) p.keeperSent = ch to HashMap()
        val sent = p.keeperSent.second
        for (st in kchain.toList()) {
            if (sent[st.n] == st.proofs.size) continue
            sent[st.n] = st.proofs.size
            ch.sendFrame(LinkWire.frame(LinkWire.F_KEEPER, 0, fit { k -> JSONObject().put("st", stJson(st, p.hexId, k)) }))
        }
        sendDropAsk(p) // 0.54.0: a drop under way here asks this device (again on every new connection)
    }

    internal fun onKeeper(peer: LinkPeer, body: ByteArray) {
        val msg = try { JSONObject(String(body, Charsets.UTF_8)) } catch (_: Exception) { return }
        if (!peer.member || isBanned(peer.hexId)) return
        if (msg.optString("ask") == KeeperDrop.KIND) { onDropAsk(peer, msg); return } // 0.54.0
        if (msg.has("answer") && msg.has(KeeperDrop.KIND)) { onDropAnswer(peer, msg); return }
        if (msg.has("ask")) { onAsk(peer, msg); return }
        if (msg.has("answer")) { onAnswer(peer, msg); return }
        val st = stParse(msg.optJSONObject("st")) ?: return
        if (takeStatement(st, st.proofs[me.key()])) { saveCatchup(); spreadKeeper(peer) }
    }

    /** The key keeper: another linked device asks to take the keys over or to remove devices. */
    private fun mayNameKeeper(): Boolean = keeperId.contentEquals(me) || (keeperId.isEmpty() && ruleDecider().contentEquals(me))

    private fun onAsk(peer: LinkPeer, msg: JSONObject) {
        val kindAsked = msg.optString("ask")
        if (if (kindAsked == "take") !mayNameKeeper() else !keeperId.contentEquals(me)) return
        val pair = pairWith(peer) ?: return
        val kind = msg.optString("ask")
        val ts = msg.optLong("ts", 0)
        val m = LinkCrypto.unhex(msg.optString("m")) ?: return
        val ids = ArrayList<ByteArray>()
        msg.optJSONArray("ids")?.let { a -> for (i in 0 until minOf(a.length(), LinkWire.REMOVED_MAX)) ids += LinkCrypto.unhex(a.optString(i))?.takeIf { it.size == 8 } ?: return }
        if (kind != "take" && kind != "remove") return
        if (!LinkWire.fresh(ts) || ts <= (askSeen[peer.hexId] ?: 0L)) return
        if (!java.security.MessageDigest.isEqual(LinkCrypto.keeperAskProof(pair, kind, peer.id, me, ts, ids), m)) return
        askSeen[peer.hexId] = ts
        if (kind == "take") {
            DebugLog.i("link", "${peer.label()} asks to keep the keys; waiting for this device's Accept")
            keeperAsks[peer.hexId] = KAsk(ts, LinkCrypto.keeperCheck(pair, peer.id, me, ts), now() + KEEPER_ASK_MS)
            runCatching { onKeeperAsk() }
        } else if (ids.isNotEmpty() && ids.none { it.contentEquals(me) }) {
            DebugLog.i("link", "${peer.label()} asked this device (the key keeper) to remove ${ids.size} device(s)")
            Thread({ remove(ids.map { it.key() }) }, "anibox-link-remove").apply { isDaemon = true }.start()
        }
    }

    /** One ask waiting for this person's answer (0.50.0). */
    class KeeperAsk(val id: String, val name: String, val kind: String, val check: String, val leftS: Int, val keeper: Boolean)

    /** The asks to become key keeper waiting for this person's Accept. */
    fun keeperAsksNow(): List<KeeperAsk> = lock.withLock {
        val t = now()
        keeperAsks.entries.removeAll { it.value.until <= t || !mayNameKeeper() }
        keeperAsks.map { (k, a) ->
            val p = peers[k]
            KeeperAsk(k, p?.label() ?: k, p?.kind ?: "", a.check, ((a.until - t) / 1000).toInt(), keeperId.contentEquals(me))
        }
    }

    /** The person's Accept or Decline. Accept names that device the key keeper for every linked device. */
    fun answerKeeperAsk(id: String, yes: Boolean): Boolean = lock.withLock {
        val a = keeperAsks.remove(id)
        val p = peers[id]
        if (a == null || a.until <= now() || p == null || !p.member || isBanned(id) || p.pk.size != 32 || !mayNameKeeper()) return false
        if (yes) {
            DebugLog.i("link", "${p.label()} keeps the keys from now on (accepted on this device)")
            issue(p.id, p.pk)
        }
        val pair = pairWith(p)
        val ch = p.chan
        if (pair != null && ch != null && p.session() != null) {
            val word = if (yes) "yes" else "no"
            val msg = JSONObject().put("answer", word).put("ts", a.ts)
                .put("m", LinkCrypto.hex(LinkCrypto.keeperAskProof(pair, word, me, p.id, a.ts)))
            ch.sendFrame(LinkWire.frame(LinkWire.F_KEEPER, 0, msg.toString().toByteArray(Charsets.US_ASCII)))
        }
        true
    }

    private fun onAnswer(peer: LinkPeer, msg: JSONObject) {
        val a = myAsk ?: return
        val pair = pairWith(peer) ?: return
        val word = msg.optString("answer")
        val ts = msg.optLong("ts", 0)
        val m = LinkCrypto.unhex(msg.optString("m")) ?: return
        if (!a.to.contentEquals(peer.id) || a.ts != ts || (word != "yes" && word != "no")) return
        if (!java.security.MessageDigest.isEqual(LinkCrypto.keeperAskProof(pair, word, peer.id, me, ts), m)) return
        if (word == "no") {
            a.state = "declined"; a.until = now() + 30_000
            DebugLog.i("link", "${peer.label()} declined this device as key keeper")
            runCatching { onKeeperAsk() }
        }
    }

    /** This device's own ask to become key keeper: who has to accept, the digits, "waiting" or "declined". */
    class MyKeeperAsk(val to: String, val check: String, val state: String, val keeper: Boolean)

    fun myKeeperAsk(): MyKeeperAsk? = lock.withLock {
        val a = myAsk ?: return null
        if (a.until <= now()) { myAsk = null; return null }
        MyKeeperAsk(a.name, a.check, a.state, a.keeper)
    }

    // -- 0.54.0 / PC 1.84.0: stop using a key keeper that is gone for good (KeeperDrop, docs/keeper-drop-wire.md) ------
    /** The keeper's connection to this device now. */
    private fun keeperConnected(): Boolean =
        keeperId.isNotEmpty() && peers[keeperId.key()]?.let { it.chan != null && it.session() != null } == true

    /** Why this device can't start a drop now ("" = it can; see [KeeperDrop.startProblem]), and the keeper's name. */
    fun dropCan(): Pair<String, String> = lock.withLock {
        val kp = peers[keeperId.key()]
        KeeperDrop.startProblem(keeperId.key(), me.key(), keeperConnected(), (kp?.seen ?: 0L) / 1000, seenSince, now() / 1000,
            running = dropOut != null) to keeperName()
    }

    /**
     * "Stop using <keeper> as key keeper": every other linked device is asked (Accept/Decline with 6 digits); devices
     * that are off are asked when they connect (up to 30 days). Returns "" when started, else [dropCan]'s reason.
     */
    fun startDrop(): String {
        val done = lock.withLock {
            val (why, name) = dropCan()
            if (why.isNotEmpty()) return why
            val k = keeperId.copyOf()
            val asks = LinkedHashMap<String, DOut>()
            for (p in peers.values) if (p.member && !isBanned(p.hexId) && !p.id.contentEquals(k)) asks[p.hexId] = DOut()
            dropOut = DropOut(k, name, now(), asks)
            dropResult = ""
            DebugLog.i("link", "Stop using $name as key keeper: asking ${asks.size} linked device(s)")
            saveCatchup()
            for (p in peers.values.toList()) sendDropAsk(p)
            asks.isEmpty()
        }
        if (done) finishDrop() // nobody else to agree: done at once
        return ""
    }

    private fun sendDropAsk(p: LinkPeer) {
        val o = dropOut ?: return
        val a = o.asks[p.hexId] ?: return
        if (a.state != "waiting") return
        val ch = p.chan ?: return
        if (p.session() == null || !p.member) return
        if (a.sentOn === ch) return // again with a new ts on the next connection
        val pair = pairWith(p) ?: return
        val ts = maxOf(now() / 1000, lastAsk + 1).also { lastAsk = it }
        a.ts = ts
        a.check = KeeperDrop.check(pair, me, p.id, ts)
        a.sentOn = ch
        val body = KeeperDrop.ask(ts, o.keeper, KeeperDrop.askProof(pair, me, p.id, ts, o.keeper))
        ch.sendFrame(LinkWire.frame(LinkWire.F_KEEPER, 0, body.toString().toByteArray(Charsets.US_ASCII)))
        runCatching { onKeeperAsk() }
    }

    /** Another device asks this one to stop using the key keeper: checked, then answered at once or shown. */
    private fun onDropAsk(peer: LinkPeer, msg: JSONObject) {
        if (peer.pk.size != 32) return
        val pair = pairWith(peer) ?: return
        val ts = msg.optLong("ts", 0)
        val m = LinkCrypto.unhex(msg.optString("m")) ?: return
        val a = msg.optJSONArray("ids") ?: return
        if (a.length() != 1) return
        val k = LinkCrypto.unhex(a.optString(0))?.takeIf { it.size == 8 } ?: return
        if (!LinkWire.fresh(ts) || ts <= (askSeen[peer.hexId] ?: 0L)) return
        if (!java.security.MessageDigest.isEqual(KeeperDrop.askProof(pair, peer.id, me, ts, k), m)) return
        askSeen[peer.hexId] = ts
        when (val r = KeeperDrop.reply(me.key(), peer.hexId, k.key(), keeperId.key(), keeperConnected())) {
            "" -> return
            "ask" -> {
                DebugLog.i("link", "${peer.label()} asks to stop using ${keeperName()} as key keeper; waiting for this device's answer")
                dropAsks[peer.hexId] = DAsk(ts, k, KeeperDrop.check(pair, peer.id, me, ts), now() + KeeperDrop.ASK_MS)
                runCatching { onKeeperAsk() }
            }
            else -> {
                DebugLog.i("link", "${peer.label()} asks to stop using a key keeper; answered $r")
                sendDropAnswer(peer, r, ts, k)
            }
        }
    }

    private fun sendDropAnswer(p: LinkPeer, word: String, ts: Long, keeper: ByteArray): Boolean {
        val pair = pairWith(p) ?: return false
        val ch = p.chan ?: return false
        if (p.session() == null) return false
        val m = KeeperDrop.answerProof(pair, word, me, p.id, ts, keeper)
        ch.sendFrame(LinkWire.frame(LinkWire.F_KEEPER, 0, KeeperDrop.answer(word, ts, keeper, m).toString().toByteArray(Charsets.US_ASCII)))
        return true
    }

    /** One drop ask waiting for this person's answer. */
    class DropAsk(val id: String, val name: String, val keeper: String, val check: String)

    fun dropAsksNow(): List<DropAsk> = lock.withLock {
        val t = now()
        dropAsks.entries.removeAll { it.value.until <= t || !it.value.keeper.contentEquals(keeperId) }
        dropAsks.map { (k, a) -> DropAsk(k, peers[k]?.label() ?: k, keeperName(), a.check) }
    }

    /**
     * The person's Accept or Decline. A yes is kept ("dropok") until the new key comes; until then the keeper rule
     * stays. Accepted while connected to the keeper: answered "keeper_here" instead.
     */
    fun answerDrop(id: String, yes: Boolean): Boolean = lock.withLock {
        val a = dropAsks.remove(id)
        val p = peers[id]
        if (a == null || a.until <= now() || p == null || !p.member || isBanned(id) || p.pk.size != 32 || !a.keeper.contentEquals(keeperId)) return false
        val word = if (!yes) "no" else if (keeperConnected()) "keeper_here" else "yes"
        if (!sendDropAnswer(p, word, a.ts, a.keeper)) return false
        if (word == "yes") {
            dropIn = DropIn(p.id, a.keeper, a.ts, now() + KeeperDrop.KEEP_S * 1000)
            saveCatchup()
        }
        DebugLog.i("link", "Stop using ${keeperName()} as key keeper, asked by ${p.label()}: answered $word here")
        true
    }

    private fun onDropAnswer(peer: LinkPeer, msg: JSONObject) {
        val all = lock.withLock {
            val o = dropOut ?: return
            val a = o.asks[peer.hexId] ?: return
            val word = msg.optString("answer")
            val ts = msg.optLong("ts", 0)
            val m = LinkCrypto.unhex(msg.optString("m"))?.takeIf { it.size == 16 } ?: return
            val k = LinkCrypto.unhex(msg.optString(KeeperDrop.KIND)) ?: return
            if (!k.contentEquals(o.keeper) || ts != a.ts || a.state != "waiting" || word !in listOf("yes", "no", "keeper_here")) return
            val pair = pairWith(peer) ?: return
            if (!java.security.MessageDigest.isEqual(KeeperDrop.answerProof(pair, word, peer.id, me, ts, o.keeper), m)) return
            DebugLog.i("link", "Stop using ${o.name} as key keeper: ${peer.label()} answered $word")
            if (word != "yes") {
                // a no, or the keeper is there for that device: the drop ends, nothing changes anywhere
                dropOut = null
                dropResult = if (word == "no") "declined:${peer.label()}" else "keeper_here:${peer.label()}"
                saveCatchup()
                runCatching { onKeeperAsk() }
                return
            }
            a.state = "yes"
            saveCatchup()
            runCatching { onKeeperAsk() }
            o.asks.values.all { it.state == "yes" }
        }
        // every device said yes: the new key goes out (not on the receiving thread: it waits for the acknowledgements)
        if (all) Thread({ finishDrop() }, "anibox-link-drop").apply { isDaemon = true }.start()
    }

    /** Where this device's drop stands: each device asked, its digits and answer (waiting, yes). */
    class DropDevice(val id: String, val name: String, val state: String, val check: String)
    class DropOutInfo(val keeper: String, val devices: List<DropDevice>, val canFinish: Boolean)

    fun dropOutNow(): DropOutInfo? = lock.withLock {
        val o = dropOut ?: return null
        DropOutInfo(o.name, o.asks.map { (k, a) -> DropDevice(k, peers[k]?.label() ?: k, a.state, a.check) },
            o.asks.values.any { it.state == "yes" })
    }

    /**
     * What the last drop here came to: "done", "keeper_here" (the keeper connected here), "declined:<name>",
     * "keeper_here:<name>" (connected to the keeper there), "cancelled", "expired" ("" = nothing yet).
     */
    fun dropResultNow(): String = dropResult

    /** Takes this device's drop back (nothing changes anywhere; the devices that said yes keep the keeper rule). */
    fun cancelDrop(): Unit = lock.withLock {
        if (dropOut == null) return
        dropOut = null
        dropResult = "cancelled"
        saveCatchup()
    }

    /**
     * The drop happens: a new key to every device that said yes and is connected (the others that said yes get it by
     * catch-up), the keeper on the removed list, no keeper any more here. By itself: every device said yes, or nobody
     * else to ask. By the person ("Finish without them", at least one yes): the devices still waiting are removed too.
     * Blocking (up to 4 s); false when there was nothing to finish.
     */
    fun finishDrop(): Boolean {
        val g = LinkCrypto.random(32)
        val (k, removed) = lock.withLock {
            val o = dropOut ?: return false
            val yes = o.asks.filter { it.value.state == "yes" }
            if (yes.isEmpty() && o.asks.isNotEmpty()) return false
            val k = o.keeper
            val waiting = o.asks.filter { it.value.state != "yes" }.keys.mapNotNull { LinkCrypto.unhex(it) }
            val t = now()
            val gone = (listOf(k) + waiting).map { it.key() }.toSet()
            val others = banned.entries.filter { it.value > t && it.key !in gone }.sortedByDescending { it.value }.mapNotNull { LinkCrypto.unhex(it.key) }
            val first = (listOf(k) + waiting).take(LinkWire.REMOVED_MAX)
            val removed = (first + others.take(maxOf(0, LinkWire.REMOVED_MAX - first.size))).sortedBy { it.key() }
            val names = JSONArray(removed.map { it.key() })
            for ((hex, a) in yes) {
                val p = peers[hex] ?: continue
                val ch = p.chan ?: continue
                val pair = pairWith(p) ?: continue
                if (p.session() == null) continue
                val body = JSONObject().put("key", LinkCrypto.hex(g)).put("removed", names)
                    .put(KeeperDrop.KIND, KeeperDrop.keyDrop(k, a.ts, KeeperDrop.dropProof(pair, me, p.id, a.ts, k, g)))
                ch.sendFrame(LinkWire.frame(LinkWire.F_KEY, 0, body.toString().toByteArray(Charsets.US_ASCII)))
            }
            DebugLog.i("link", "${o.name} is no longer the key keeper (${yes.size} of ${o.asks.size} device(s) agreed); it is removed from the link")
            dropOut = null
            dropResult = "done"
            dropKeeper()
            k to (removed to waiting)
        }
        val end = now() + 4000
        while (now() < end) {
            if (lock.withLock { peers.values.all { it.chan?.idle() != false } }) break
            Thread.sleep(100)
        }
        lock.withLock {
            forgetPeer(k.key())
            removed.second.forEach { forgetPeer(it.key()) }
            retire(group, removed.first)
        }
        onKey(g)
        setGroup(g)
        lock.withLock { saveMembers(); saveCatchup() }
        runCatching { onKeeperAsk() }
        return true
    }

    /** No keeper any more (the drop): the numbers stay, so the old keeper's statements and words stay refused. */
    private fun dropKeeper() {
        keeperId = ByteArray(0); keeperPk = ByteArray(0)
        kchain.clear(); kvouch = null; myAsk = null
        keeperAsks.clear(); dropAsks.clear(); dropIn = null
    }

    /** A KEY frame with a `drop`: only from the device this one said yes to, about its keeper, with a fitting dp. */
    private fun keyFromDrop(peer: LinkPeer, msg: JSONObject, g: ByteArray, raw: List<ByteArray>): Boolean {
        val r = dropIn
        val d = KeeperDrop.parseKeyDrop(msg.optJSONObject(KeeperDrop.KIND))
        val pair = pairWith(peer)
        if (r == null || d == null || pair == null || !r.by.contentEquals(peer.id) || !r.keeper.contentEquals(keeperId) ||
            !d.first.contentEquals(keeperId) || d.second != r.ts || r.until <= now() || raw.size > LinkWire.REMOVED_MAX ||
            raw.none { it.contentEquals(keeperId) } ||
            !java.security.MessageDigest.isEqual(KeeperDrop.dropProof(pair, peer.id, me, r.ts, keeperId, g), d.third)) {
            DebugLog.i("link", "${peer.label()} sent a new link key without the key keeper's word; refused")
            return false
        }
        DebugLog.i("link", "${keeperName()} is no longer the key keeper (stopped by ${peer.label()}, accepted here)")
        dropKeeper()
        saveCatchup()
        return true
    }

    /** A catch-up from the device this one said yes to, with the keeper removed: the drop it agreed to. */
    private fun dropCaughtUp(p: LinkPeer, c: LinkWire.CatchUp): Boolean {
        val r = dropIn ?: return false
        if (!r.by.contentEquals(p.id) || !r.keeper.contentEquals(keeperId) || r.until <= now() || c.removed.none { it.contentEquals(keeperId) }) return false
        DebugLog.i("link", "${keeperName()} is no longer the key keeper (stopped by ${p.label()} while this device was off)")
        dropKeeper()
        saveCatchup()
        return true
    }

    private fun dropTick(t: Long) {
        dropOut?.let { o ->
            when {
                // the keeper is connected here (it isn't gone), or another keeper was named meanwhile: the drop ends
                keeperConnected() || !o.keeper.contentEquals(keeperId) -> {
                    dropOut = null; dropResult = "keeper_here"; saveCatchup(); runCatching { onKeeperAsk() }
                }
                t - o.started > KeeperDrop.KEEP_S * 1000 -> { dropOut = null; dropResult = "expired"; saveCatchup() }
                else -> {}
            }
        }
        if (dropIn?.let { it.until <= t || !it.keeper.contentEquals(keeperId) } == true) { dropIn = null; saveCatchup() }
        dropAsks.entries.removeAll { it.value.until <= t }
    }

    /** Sends an ask to the key keeper (or [to]); its time stamp, 0 when it couldn't be sent. */
    private fun askKeeper(kind: String, ids: List<ByteArray> = emptyList(), to: ByteArray = keeperId): Long {
        val p = peers[to.key()] ?: return 0
        val ch = p.chan ?: return 0
        if (p.session() == null) return 0
        val pair = (if (to.contentEquals(keeperId)) pairPk(keeperId, keeperPk) else pairWith(p)) ?: return 0
        val ts = maxOf(now() / 1000, lastAsk + 1).also { lastAsk = it }
        val msg = JSONObject().put("ask", kind).put("ts", ts).put("ids", JSONArray(ids.map { it.key() }))
            .put("m", LinkCrypto.hex(LinkCrypto.keeperAskProof(pair, kind, me, to, ts, ids)))
        ch.sendFrame(LinkWire.frame(LinkWire.F_KEEPER, 0, msg.toString().toByteArray(Charsets.US_ASCII)))
        return ts
    }

    /** Waits up to [waitMs] for a connection to the key keeper (or [to]). */
    private fun reachKeeper(waitMs: Long, to: ByteArray = keeperId): Boolean {
        val end = now() + waitMs
        while (true) {
            val ok = lock.withLock {
                val p = peers[to.key()]
                if (p != null) { p.wantedUntil = maxOf(p.wantedUntil, now() + 30_000); p.nextTry = minOf(p.nextTry, now()) }
                p != null && p.chan != null && p.session() != null && p.chan?.dead == false
            }
            if (ok) return true
            if (now() >= end) return false
            Thread.sleep(100)
        }
    }

    /**
     * What [setKeeper] says: [error] "keeper_off" / "decider_off" when the device that has to accept ([keeper]) couldn't
     * be reached; [asked] with the [check] digits while its person decides (0.50.0).
     */
    class KeeperResult(val ok: Boolean, val error: String = "", val keeper: String = "", val asked: Boolean = false,
                       val check: String = "", val toKeeper: Boolean = false)

    /**
     * The switch "This device keeps the keys" (0.50.0: never without an Accept). On: the key keeper, or with none yet
     * the device that decides (first PC, then the Shield, then the phone the others joined), is asked; its person
     * Accepts with the 6 digits shown on both screens. The device that decides names itself at once. Off on the
     * keeper: "no keeper" for every device; a waiting ask is taken back. Blocking up to 5 s.
     */
    fun setKeeper(on: Boolean): KeeperResult {
        val (to, name, isKeeper) = lock.withLock {
            if (!on) { myAsk = null; if (keeperId.contentEquals(me)) issue(ByteArray(0), ByteArray(0)); return KeeperResult(true) }
            if (keeperId.contentEquals(me)) return KeeperResult(true)
            val to = if (keeperId.isNotEmpty()) keeperId else ruleDecider()
            if (to.contentEquals(me)) { issue(me, pk); return KeeperResult(true) }
            Triple(to, peers[to.key()]?.label() ?: to.key(), keeperId.isNotEmpty())
        }
        val err = if (isKeeper) "keeper_off" else "decider_off"
        if (!reachKeeper(5000, to)) return KeeperResult(false, err, name)
        return lock.withLock {
            if (!(if (keeperId.isNotEmpty()) keeperId else ruleDecider()).contentEquals(to)) return KeeperResult(false, err, name)
            val ts = askKeeper("take", to = to)
            val pair = peers[to.key()]?.let { pairWith(it) }
            if (ts == 0L || pair == null) return KeeperResult(false, err, name)
            val check = LinkCrypto.keeperCheck(pair, me, to, ts)
            myAsk = KAsk(ts, check, now() + KEEPER_ASK_MS, to, name, isKeeper)
            KeeperResult(true, keeper = name, asked = true, check = check, toKeeper = isKeeper)
        }
    }

    /** Remove pressed on a device that doesn't keep the keys: the keeper is asked to do it. */
    private fun removeViaKeeper(gone: List<ByteArray>): Removed {
        val (kid, name, g0) = lock.withLock { Triple(keeperId, keeperName(), group) }
        if (gone.any { it.contentEquals(kid) }) return Removed(emptyList(), emptyList(), emptyList(), "keeper_itself", name)
        if (gone.isEmpty()) return Removed(emptyList(), emptyList(), emptyList(), "", name)
        if (!reachKeeper(5000)) return Removed(emptyList(), emptyList(), emptyList(), "keeper_off", name)
        val asked = lock.withLock { askKeeper("remove", gone) > 0 }
        val end = now() + 12_000
        while (asked && now() < end) {
            if (lock.withLock { !group.contentEquals(g0) }) return Removed(emptyList(), emptyList(), emptyList(), "", name, viaKeeper = true)
            Thread.sleep(100)
        }
        return Removed(emptyList(), emptyList(), emptyList(), "keeper_off", name)
    }

    /** The key keeper's word for its new key [g], for every linked device it knows the key of. */
    private fun vouchNewKey(g: ByteArray, gone: List<ByteArray>): KVouch {
        val t = now()
        val goneHex = gone.map { it.key() }.toSet()
        val others = banned.entries.filter { it.value > t && it.key !in goneHex }.sortedByDescending { it.value }.mapNotNull { LinkCrypto.unhex(it.key) }
        val removed = (gone.take(LinkWire.REMOVED_MAX) + others.take(maxOf(0, LinkWire.REMOVED_MAX - gone.size))).sortedBy { it.key() }
        val kn = maxOf(t / 1000, keeperKn + 1)
        val v = KVouch(me, kn, LinkCrypto.groupId(g), removed, LinkedHashMap())
        for (p in peers.values) {
            if (!p.member || p.hexId in goneHex || isBanned(p.hexId)) continue
            val pair = pairWith(p) ?: continue
            v.proofs[p.hexId] = LinkCrypto.keeperKeyProof(pair, me, p.id, kn, g, removed)
        }
        keeperKn = kn
        kvouch = v
        return v
    }

    /** A KEY frame's body with the keeper's word: the proof for [p] and as many of the others as fit. */
    private fun keyMsg(g: ByteArray, v: KVouch, p: LinkPeer): JSONObject {
        val others = v.proofs.entries.filter { it.key != p.hexId }.map { it.key to LinkCrypto.hex(it.value) }
        return JSONObject(String(fit { k ->
            val base = JSONObject().put("key", LinkCrypto.hex(g)).put("removed", JSONArray(v.removed.map { it.key() }))
                .put("kid", v.kid.key()).put("kn", v.kn)
            v.proofs[p.hexId]?.let { base.put("kp", LinkCrypto.hex(it)) }
            val kv = JSONObject()
            for ((id, pr) in if (k == null) others else others.take(k)) kv.put(id, pr)
            base.put("kv", kv)
        }, Charsets.US_ASCII))
    }

    /** A KEY frame while a key keeper is set: only with its word for this device (and newer than the last). */
    private fun keyFromKeeper(peer: LinkPeer, msg: JSONObject, g: ByteArray, raw: List<ByteArray>): Boolean {
        if (keeperId.contentEquals(me)) {
            DebugLog.i("link", "${peer.label()} sent a new link key; refused (this device keeps the keys)")
            return false
        }
        val kid = LinkCrypto.unhex(msg.optString("kid")) ?: ByteArray(0)
        val kn = msg.optLong("kn", 0)
        val kp = LinkCrypto.unhex(msg.optString("kp")) ?: ByteArray(0)
        val pair = pairPk(keeperId, keeperPk)
        if (!kid.contentEquals(keeperId) || kn <= keeperKn || pair == null || raw.size > LinkWire.REMOVED_MAX ||
            !java.security.MessageDigest.isEqual(LinkCrypto.keeperKeyProof(pair, kid, me, kn, g, raw), kp)) {
            DebugLog.i("link", "${peer.label()} sent a new link key without the key keeper's word; refused")
            return false
        }
        keeperKn = kn
        val proofs = proofsFrom(msg.optJSONObject("kv"))
        proofs[me.key()] = kp
        kvouch = KVouch(kid, kn, LinkCrypto.groupId(g), raw.toList(), proofs)
        return true
    }

    /** A catch-up while a key keeper is set: only with its word for this device. */
    private fun vouched(c: LinkWire.CatchUp): Boolean {
        val v = c.vouch ?: return false
        if (keeperId.contentEquals(me)) return false
        val pair = pairPk(keeperId, keeperPk) ?: return false
        if (!v.kid.contentEquals(keeperId) || v.kn <= keeperKn ||
            !java.security.MessageDigest.isEqual(LinkCrypto.keeperKeyProof(pair, v.kid, me, v.kn, c.key, c.removed), v.proof)) return false
        keeperKn = v.kn
        kvouch = null
        return true
    }

    private fun saveMembers() {
        val out = JSONObject()
        for (p in peers.values) {
            if (!p.member) continue
            val addrs = JSONArray()
            p.best(8).forEach { addrs.put(LinkWire.addrText(it)) }
            val e = JSONObject().put("name", p.name).put("kind", p.kind).put("addrs", addrs).put("offers", JSONArray(p.offers().take(24)))
            if (p.pk.size == 32) e.put("pk", LinkCrypto.hex(p.pk))
            if (p.jt > 0) e.put("jt", p.jt)
            p.about?.let { e.put("about", it.json()) } // 0.52.0: shown while it is off ("as of")
            if (p.seen > 0) e.put("ls", p.seen / 1000) // 0.54.0: last seen (not seen for 30 days, the key keeper gone)
            out.put(p.hexId, e)
        }
        runCatching { onMembers(out) }
    }

    // -- streams --------------------------------------------------------------------------------------------------
    internal fun openTarget(ch: Channel, sid: Int, target: String) {
        val st = Stream(ch, sid, null)
        ch.streams[sid] = st
        Thread({
            val allowed = runCatching { allowStream(ch.peer.hexId, target) }.getOrDefault(false)
            val where = if (allowed) runCatching { targets(target) }.getOrNull() else null
            val sock = where?.let {
                val s = Socket()
                try {
                    s.connect(it, 8000)
                    // 0.52.0: the `sync` server answers only a connection that starts with the token this node knows
                    runCatching { preamble(target) }.getOrNull()?.let { b -> s.getOutputStream().apply { write(b); flush() } }
                    s
                } catch (_: IOException) { runCatching { s.close() }; null }
            }
            lock.withLock {
                if (sock == null) {
                    ch.streams.remove(sid)
                    st.dead = true
                    ch.sendFrame(LinkWire.frame(LinkWire.F_CLOSE, sid, "refused".toByteArray()))
                    return@Thread
                }
                if (st.dead) { runCatching { sock.close() }; return@Thread }
                st.sock = sock
            }
            st.start()
        }, "anibox-link-open").apply { isDaemon = true }.start()
    }

    /** Connected devices that offer [target], the directly reached ones first. */
    fun offering(target: String): List<LinkPeer> = lock.withLock {
        peers.values.filter { it.chan != null && it.session() != null && target in it.offers() }
            .sortedBy { if (it.path?.first == "d") 0 else 1 }
    }

    /** Devices that offered [target] when last connected (connected now or not). */
    fun knownOffering(target: String): List<LinkPeer> = lock.withLock { peers.values.filter { target in it.offers() } }

    /** A local port (127.0.0.1) whose connections go to [target] on that device. */
    fun forward(peerHex: String, target: String): Int {
        val key = "$peerHex|$target"
        val ls = lock.withLock {
            forwards[key]?.let { return it.localPort }
            ServerSocket(0, 16, InetAddress.getLoopbackAddress()).also { forwards[key] = it }
        }
        Thread({
            while (running) {
                val c = try { ls.accept() } catch (_: Exception) { return@Thread }
                Thread({ carry(c, peerHex, target) }, "anibox-link-carry").apply { isDaemon = true }.start()
            }
        }, "anibox-link-fwd").apply { isDaemon = true }.start()
        return ls.localPort
    }

    private fun carry(c: Socket, peerHex: String, target: String) {
        val end = now() + 25_000 // a device found through the meeting point can take ~20 s
        while (now() < end) {
            val done = lock.withLock {
                val p = peers[peerHex]
                val ch = p?.chan
                if (p != null && ch != null && p.session() != null && !ch.dead) { ch.openStream(c, target); true }
                else { if (p != null) p.wantedUntil = maxOf(p.wantedUntil, now() + 30_000); false }
            }
            if (done) return
            Thread.sleep(250)
        }
        runCatching { c.close() }
    }

    /** Try harder to reach that device (or all) for half a minute. */
    fun want(peerHex: String = "") = lock.withLock {
        for (p in peers.values) if (peerHex.isEmpty() || p.hexId == peerHex) { p.wantedUntil = now() + 30_000; p.nextTry = 0 }
    }

    internal fun dropChannel(p: LinkPeer) {
        if (p.member && p.chan != null) { p.seen = now(); saveMembers() } // 0.54.0: last seen, kept at once
        p.chan?.close()
        p.chan = null
        p.sessions.keys.forEach { byTag.remove(it) }
        p.sessions.clear()
        p.path = null
        helloNow = null // the next hello is a new one, so the other side makes a new session for it
    }

    /** Is [port] one of this node's local ports ([forward]) that still listens? */
    fun forwardAlive(port: Int): Boolean = lock.withLock { running && forwards.values.any { it.localPort == port && !it.isClosed } }

    /** Tests: the device with this id. */
    internal fun peerFor(hexId: String): LinkPeer? = lock.withLock { peers[hexId] }

    /** Tests: a linked device this one knows (its address, its device key). */
    internal fun addMember(id: ByteArray, name: String, addr: InetSocketAddress? = null, pk: ByteArray? = null) = lock.withLock {
        val p = peer(id)
        p.member = true
        p.name = name
        addr?.let { p.addrs.putIfAbsent(it, 0L) }
        pk?.let { p.pk = it }
    }

    // -- the clock --------------------------------------------------------------------------------------------------
    private fun tickLoop() {
        var slow = 0L
        while (running) {
            try { Thread.sleep(20) } catch (_: InterruptedException) { return }
            val t = now()
            try {
                lock.withLock {
                    for (p in peers.values.toList()) p.chan?.tick(t)
                    if (t >= slow) { slow = t + 1000; everySecond(t) }
                }
                if (meetingPoint && t >= nextDht && !meetingNow) {
                    val missing = lock.withLock { peers.isEmpty() || peers.values.any { it.member && it.chan == null } }
                    nextDht = t + if (t < burstUntil) BURST_MS else if (missing) 60_000 else 300_000
                    meetingNow = true
                    Thread({ try { meet() } finally { meetingNow = false } }, "anibox-link-dht").apply { isDaemon = true }.start()
                }
            } catch (e: Exception) {
                DebugLog.w("link", "Link: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }

    private fun everySecond(t: Long) {
        for (p in peers.values.toList()) {
            for ((tag, s) in p.sessions.entries.toList()) {
                if (t - s.lastRx > LinkWire.SESSION_IDLE_MS || (!s.confirmed && t - s.created > 20_000)) { p.sessions.remove(tag); byTag.remove(tag) }
            }
            if (p.chan != null && p.session() == null) { DebugLog.i("link", "${p.label()} isn't answering any more"); dropChannel(p) }
            if (p.chan != null) {
                if (p.member) p.seen = t // 0.54.0: last seen (saved with the members list)
                if (t - p.lastPing > LinkWire.KEEPALIVE_MS) { p.lastPing = t; sendPlain(p, ping()) }
                if (t - p.lastInfo > 60_000) sendInfo(p)
                if (p.path?.first == "r" && t >= p.nextProbe) {
                    p.nextProbe = t + if (t - p.probeSince < 60_000) 2_000 else 15_000
                    for (a in p.best(8)) sendPlain(p, ping(), "d" to a)
                }
                continue
            }
            if (p.member && old.isNotEmpty() && p.pk.isNotEmpty() && t >= p.nextCatchup) {
                // maybe still on an old key (it was off when the key changed): the new one, vouched for by the pair key
                p.nextCatchup = t + LinkWire.CATCHUP_EVERY_MS
                val addrs = p.best(6)
                for (o in old.toList()) sendCatchup(p, o.second, addrs)
            }
            if (!p.member || t < p.nextTry) continue
            p.nextTry = t + if (t < p.wantedUntil) 2_000 else 25_000
            val relays = peers.values.filter { r ->
                r !== p && r.chan != null && r.path?.first == "d" && r.info.optBoolean("relay") &&
                    (r.info.optJSONArray("peers")?.let { a -> (0 until a.length()).any { a.optJSONObject(it)?.let { o -> o.optString("id") == p.hexId && o.optBoolean("direct") } == true } } == true)
            }.map { it.hexId }.take(3)
            sayHello(p, p.best(10), relays)
        }
        dropTick(t) // 0.54.0
        pending.entries.removeAll { t - it.value.second > 90_000 }
        answered.entries.removeAll { t - it.value.second > 90_000 }
        welcomed.entries.removeAll { t - it.value > 120_000 } // longer than a hello's own key is kept (90 s)
        if (t >= nextPrune) { nextPrune = t + 60_000; pruneCatchup() }
        if (aboutDue && t - lastAboutAll >= LinkAbout.EVERY_MS) {
            aboutDue = false
            lastAboutAll = t
            for (p in peers.values) if (p.member && p.chan != null && p.session() != null) sendAbout(p)
        }
        if (t >= nextSave) {
            // the addresses that worked (a public one found through the meeting point too) are kept for the next start
            nextSave = t + 300_000
            if (peers.values.any { it.chan != null }) saveMembers()
        }
        if (lanBroadcast && t >= nextBcast) {
            nextBcast = t + 30_000
            val pkt = helloPkt()
            for (b in broadcastAddresses()) {
                sendRaw(pkt, InetSocketAddress(b, LinkWire.PORT))
                if (port != LinkWire.PORT) sendRaw(pkt, InetSocketAddress(b, port))
            }
        }
    }

    /**
     * Visit the meeting point now and every [BURST_MS] for a while (0.47.0: right after a link from anywhere, so the
     * two devices find each other within seconds instead of minutes; linknet.meet_soon).
     */
    fun meetSoon(seconds: Long = 180) {
        burstUntil = maxOf(burstUntil, now() + seconds * 1000)
        nextDht = 0L
    }

    private fun meet() {
        val found = LinkedHashSet<InetSocketAddress>()
        try {
            val p = mapped?.port ?: port
            found += dht.lookup(LinkCrypto.topic(group, LinkWire.day()), p)
            found += dht.lookup(LinkCrypto.topic(group, LinkWire.day(-1)), 0)
        } catch (e: Exception) {
            dht.lastError = e.message ?: e.toString()
        }
        meeting = JSONObject().put("ok", dht.lastOk / 1000.0).put("error", dht.lastError).put("found", found.size).put("last", now() / 1000.0)
        if (public == null) dht.seenAs?.let { public = it }
        if (public6 == null) dht.seenAs6?.let { public6 = it }
        if (found.isNotEmpty()) {
            val (todo, pkt) = lock.withLock {
                val known = peers.values.filter { it.chan != null }.flatMap { p -> p.addrs.filter { it.value > 0 }.keys }.toSet()
                found.filter { it !in known }.take(40) to helloPkt()
            }
            todo.forEach { sendRaw(pkt, it) }
        }
    }

    // -- status ---------------------------------------------------------------------------------------------------
    fun how(p: LinkPeer): String {
        val pa = p.path
        if (p.chan == null || pa == null) return "offline"
        if (pa.first == "r") return "through " + (peers[pa.second as String]?.label() ?: "another device")
        val ip = (pa.second as InetSocketAddress).address.hostAddress.orEmpty()
        if (ip.startsWith("100.") && ip.split('.')[1].toIntOrNull()?.let { it in 64..127 } == true) return "Tailscale"
        return if (LinkWire.privateIp(ip)) "home network" else "direct"
    }

    // -- Max linked devices (0.49.0, as linknet.py 1.79) ---------------------------------------------------------------
    // One number for the whole link (0: no limit, the default). Who may change it: the key keeper when one is set; else
    // the PC that joined first, else the Shield (a TV) that joined first, else the phone that joined first (the "host"
    // the others joined). A guard while no key keeper is set, and it holds with one (only the keeper's word, with their
    // pair key, changes it). A full link never answers a device that isn't linked yet; linked devices always stay.

    class Limit(val n: Int, val v: Long, val by: ByteArray) {
        fun json(): JSONObject = JSONObject().put("n", n).put("v", v).put("by", LinkCrypto.hex(by))
        companion object {
            val NONE = Limit(0, 0, ByteArray(0))
            fun of(o: JSONObject?): Limit {
                if (o == null) return NONE
                val by = LinkCrypto.unhex(o.optString("by"))?.takeIf { it.size == 8 } ?: return NONE
                val n = o.optInt("n", -1)
                val v = o.optLong("v")
                return if (n in 0..LinkWire.LIMIT_MAX && v > 0) Limit(n, v, by) else NONE
            }
        }
    }

    class LimitInfo(val max: Int, val count: Int, val full: Boolean, val canSet: Boolean, val deciderName: String,
                    val deciderMe: Boolean, val deciderKeeper: Boolean)

    /** Devices in the link, this one included. */
    fun size(): Int = lock.withLock { 1 + peers.values.count { it.member && !isBanned(it.hexId) } }

    /** 0.53.0: an offline entry with the name and kind of a connected one (its old self, [OldSelf.twins]) doesn't count. */
    fun full(): Boolean = limit.n > 0 && size() - OldSelf.twins(members()).size >= limit.n

    /** 0.53.0: devices let in once although the link is full (their old self is in it, LinkRepo.keyFor): hex id -> until. */
    private val admitted = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Lets the device [hexId] in for the next 10 minutes although the link is full. */
    fun admit(hexId: String) {
        admitted[hexId.lowercase()] = now() + 600_000L
    }

    private fun isAdmitted(hexId: String): Boolean = (admitted[hexId] ?: 0L) > now()

    /** The device that sets the limit. */
    fun decider(): ByteArray = lock.withLock { if (keeperId.isNotEmpty()) keeperId else ruleDecider() }

    /** The device that decides by the order alone (no key keeper): the limit, and who becomes the first keeper. */
    fun ruleDecider(): ByteArray = lock.withLock {
        val cands = listOf(Triple(me, kind, joined)) + peers.values.filter { it.member && !isBanned(it.hexId) }.map { Triple(it.id, it.kind, it.jt) }
        pickDecider(cands)
    }

    fun limitInfo(): LimitInfo = lock.withLock {
        val d = decider()
        val dm = d.contentEquals(me)
        LimitInfo(limit.n, size(), full(), dm, if (dm) name else peers[d.key()]?.label() ?: d.key(), dm, keeperId.isNotEmpty())
    }

    /** This device sets the limit (only the one that decides may). Returns null when it did, else the name of the one that decides. */
    fun setLimit(n: Int): String? = lock.withLock {
        val d = decider()
        if (!d.contentEquals(me)) return peers[d.key()]?.label() ?: d.key()
        limit = Limit(n.coerceIn(0, LinkWire.LIMIT_MAX), maxOf(now() / 1000, limit.v + 1), me)
        saveLimit()
        for (p in peers.values.toList()) if (p.member && p.chan != null && p.session() != null) sendInfo(p)
        null
    }

    private fun limitInfo(peer: LinkPeer, o: JSONObject) {
        if (joined > 0) o.put("jt", joined)
        val l = limit
        if (l.v <= 0) return
        o.put("lim", l.json())
        if (keeperId.contentEquals(me) && l.by.contentEquals(me)) {
            pairWith(peer)?.let { o.put("lp", LinkCrypto.hex(LinkCrypto.limitProof(it, me, peer.id, l.n.toLong(), l.v))) }
        }
    }

    /** A limit another device passed on: taken when it's newer and comes from the device that decides. */
    internal fun takeLimit(peer: LinkPeer, info: JSONObject) {
        val r = Limit.of(info.optJSONObject("lim"))
        if (r.v <= 0 || r.v <= limit.v || r.v > now() / 1000 + 600) return
        if (keeperId.isNotEmpty()) {
            if (!(peer.id.contentEquals(keeperId) && r.by.contentEquals(keeperId))) return
            val pair = pairWith(peer) ?: return
            val proof = LinkCrypto.unhex(info.optString("lp")) ?: return
            if (!java.security.MessageDigest.isEqual(LinkCrypto.limitProof(pair, peer.id, me, r.n.toLong(), r.v), proof)) return
        } else if (!r.by.contentEquals(decider())) return
        limit = r
        DebugLog.i("link", "${peer.label()} passed on the most linked devices: ${if (r.n == 0) "no limit" else r.n}")
        saveLimit()
        for (p in peers.values.toList()) if (p !== peer && p.member && p.chan != null && p.session() != null) sendInfo(p)
    }

    private fun saveLimit() { runCatching { onLimit(limit.json()) } }

    class Member(val id: String, val name: String, val kind: String, val state: String, val connected: Boolean, val address: String, val offers: List<String>,
                 /** 0.52.0: its libraries and Sync folder (null: it never sent ABOUT: an older AniBox). */
                 val about: LinkAbout.About? = null,
                 /** 0.54.0: when it was last connected here (Unix s; now while connected; 0: never since this version). */
                 val lastSeen: Long = 0L,
                 /** 0.72.0: it called with this other AniBox Link version in the last 15 minutes (0: no). */
                 val otherVersion: Int = 0)

    fun members(): List<Member> = lock.withLock {
        peers.values.filter { it.member }.map { p ->
            Member(p.hexId, p.label(), p.kind, how(p), p.chan != null, (p.path?.takeIf { it.first == "d" }?.second as? InetSocketAddress)?.let { LinkWire.addrText(it) }.orEmpty(), p.offers(), p.about,
                if (p.chan != null) now() / 1000 else p.seen / 1000, otherVersion(p))
        }.sortedWith(compareBy({ !it.connected }, { it.name.lowercase() }))
    }

    // -- the reliable channel to one device -------------------------------------------------------------------------
    inner class Channel(val peer: LinkPeer) {
        private var nextSeq = 1L
        private val unacked = LinkedHashMap<Long, Triple<ByteArray, Long, Int>>()
        private val outq = ArrayDeque<ByteArray>()
        private var cwnd = 32.0
        private var ssthresh = 512.0
        private var srtt = 0.0
        private var rttvar = 0.0
        private var rto = 1.0
        private var lastCut = 0L
        private var expected = 1L
        private val ooo = HashMap<Long, ByteArray>()
        private var ackDue = 0
        private var ackAt = 0L
        val streams = HashMap<Int, Stream>()
        private var nextSid = if (me.key() < peer.id.key()) 2 else 1
        @Volatile var dead = false
        /**
         * 0.41.0: which "life" of the channel a packet belongs to. When one side starts its channel anew (packets got
         * no answer there) and the other doesn't, the numbers no longer fit; the epochs make both start anew.
         */
        val epoch: Int = ByteBuffer.wrap(LinkCrypto.random(4)).int.let { if (it == 0) 1 else it }
        var peerEpoch = 0
        private var ackedAny = false

        /** Nothing of the other side's channel is in this one yet (nothing taken in, nothing acknowledged). */
        fun pristine(): Boolean = peerEpoch == 0 || (expected == 1L && ooo.isEmpty() && !ackedAny)

        fun idle(): Boolean = unacked.isEmpty()

        /** Everything sent was acknowledged and the channel is still open. */
        fun delivered(): Boolean = !dead && unacked.isEmpty() && outq.isEmpty()

        fun sendFrame(f: ByteArray) {
            if (dead) return
            outq.addLast(f)
            pump()
        }

        private fun sack(): Long {
            var bits = 0L
            for (i in 0 until 64) if (ooo.containsKey(expected + 1 + i)) bits = bits or (1L shl i)
            return bits
        }

        fun pump() {
            while (outq.isNotEmpty() && unacked.size < cwnd.toInt() && !dead) {
                val parts = java.io.ByteArrayOutputStream()
                var size = LinkWire.REL_HEAD
                while (outq.isNotEmpty() && size + outq.first().size <= LinkWire.MAX_PLAIN) {
                    val f = outq.removeFirst()
                    parts.write(f)
                    size += f.size
                }
                if (parts.size() == 0) { outq.removeFirst(); continue }
                val seq = nextSeq++
                val payload = parts.toByteArray()
                unacked[seq] = Triple(payload, System.nanoTime(), 1)
                sendRel(seq, payload)
            }
        }

        private fun sendRel(seq: Long, payload: ByteArray) {
            ackDue = 0
            val head = ByteBuffer.allocate(LinkWire.REL_HEAD).put(LinkWire.K_REL.toByte()).putInt(epoch).putInt(peerEpoch)
                .putInt(seq.toInt()).putInt(expected.toInt()).putLong(sack()).array()
            sendPlain(peer, head + payload)
        }

        fun sendAck() {
            ackDue = 0
            sendPlain(peer, ByteBuffer.allocate(LinkWire.ACK_HEAD).put(LinkWire.K_ACK.toByte()).putInt(epoch).putInt(peerEpoch)
                .putInt(expected.toInt()).putLong(sack()).array())
        }

        private fun onAck(ack: Long, sack: Long) {
            val t = System.nanoTime()
            val acked = unacked.keys.filter { it < ack } + (0 until 64).filter { (sack shr it) and 1L == 1L }.map { ack + 1 + it }.filter { unacked.containsKey(it) }
            for (s in acked) {
                val (_, sent, tries) = unacked.remove(s) ?: continue
                ackedAny = true
                if (tries == 1) {
                    val rtt = (t - sent) / 1e9
                    if (srtt == 0.0) { srtt = rtt; rttvar = rtt / 2 } else {
                        rttvar = 0.75 * rttvar + 0.25 * Math.abs(srtt - rtt)
                        srtt = 0.875 * srtt + 0.125 * rtt
                    }
                    rto = (srtt + 4 * rttvar).coerceIn(0.06, 4.0)
                }
                cwnd = (if (cwnd < ssthresh) cwnd + 1 else cwnd + 1 / cwnd).coerceAtMost(2000.0)
            }
            if (sack != 0L) {
                val top = ack + (64 - java.lang.Long.numberOfLeadingZeros(sack))
                val lost = unacked.entries.filter { it.key < top - 2 && (t - it.value.second) / 1e9 > maxOf(srtt, 0.05) }.map { it.key }
                if (lost.isNotEmpty()) {
                    if ((t - lastCut) / 1e9 > maxOf(srtt, 0.05)) { ssthresh = maxOf(cwnd * 0.75, 32.0); cwnd = ssthresh; lastCut = t }
                    lost.take(16).forEach { resend(it) }
                }
            }
            pump()
        }

        private fun resend(s: Long) {
            val (p, _, tries) = unacked[s] ?: return
            unacked[s] = Triple(p, System.nanoTime(), tries + 1)
            sendRel(s, p)
        }

        fun onPacket(kind: Int, plain: ByteArray) {
            if (kind == LinkWire.K_ACK && plain.size >= LinkWire.ACK_HEAD) {
                val b = ByteBuffer.wrap(plain, 9, 12)
                onAck(b.int.toLong() and 0xFFFFFFFFL, b.long)
                return
            }
            if (kind != LinkWire.K_REL || plain.size < LinkWire.REL_HEAD) return
            val b = ByteBuffer.wrap(plain, 9, 16)
            val seq = b.int.toLong() and 0xFFFFFFFFL
            val ack = b.int.toLong() and 0xFFFFFFFFL
            onAck(ack, b.long)
            if (seq < expected || ooo.containsKey(seq) || seq > expected + 8192) { sendAck(); return }
            ooo[seq] = plain.copyOfRange(LinkWire.REL_HEAD, plain.size)
            while (true) {
                val d = ooo.remove(expected) ?: break
                expected++
                for ((ft, sid, body) in LinkWire.readFrames(d)) onFrame(ft, sid, body)
            }
            ackDue++
            if (ackDue >= 2 || ooo.isNotEmpty()) sendAck() else if (ackAt == 0L) ackAt = now() + 20
        }

        fun tick(t: Long) {
            if (ackDue > 0 && t >= ackAt) { ackAt = 0; sendAck() }
            if (unacked.isEmpty()) return
            val n = System.nanoTime()
            val first = unacked.values.first()
            if (first.third >= 14 && (n - first.second) / 1e9 > rto) {
                DebugLog.i("link", "Packets to ${peer.label()} got no answer: the connection is closed")
                dropChannel(peer)
                return
            }
            val expired = unacked.entries.take(256).filter { (n - it.value.second) / 1e9 > rto * (1 shl minOf(it.value.third - 1, 3)) }.map { it.key }
            if (expired.isNotEmpty()) {
                if ((n - lastCut) / 1e9 > maxOf(rto, 0.2)) { ssthresh = maxOf(cwnd / 2, 32.0); cwnd = ssthresh; lastCut = n }
                expired.take(48).forEach { resend(it) }
            }
        }

        private fun onFrame(type: Int, sid: Int, body: ByteArray) {
            when (type) {
                LinkWire.F_OPEN -> openTarget(this, sid, String(body, Charsets.UTF_8))
                LinkWire.F_DATA -> streams[sid]?.got(body)
                LinkWire.F_CLOSE -> streams[sid]?.remoteDone()
                LinkWire.F_CREDIT -> if (body.size == 4) streams[sid]?.addCredit(ByteBuffer.wrap(body).int)
                LinkWire.F_INFO -> onInfo(peer, body)
                LinkWire.F_KEY -> onKeyFrame(peer, body)
                LinkWire.F_KEEPER -> onKeeper(peer, body)
                LinkWire.F_ABOUT -> onAbout(peer, body)
            }
        }

        fun openStream(sock: Socket, target: String) {
            val sid = nextSid
            nextSid += 2
            val st = Stream(this, sid, null)
            streams[sid] = st
            sendFrame(LinkWire.frame(LinkWire.F_OPEN, sid, target.toByteArray(Charsets.UTF_8)))
            st.sock = sock
            st.start()
        }

        fun close() {
            dead = true
            for (st in streams.values.toList()) Thread({ st.close() }, "anibox-link-close").apply { isDaemon = true }.start()
            streams.clear()
        }
    }

    /** One TCP connection carried over the link. */
    inner class Stream(private val ch: Channel, private val sid: Int, @Volatile var sock: Socket?) {
        private var credit = LinkWire.STREAM_WINDOW
        private val cv = lock.newCondition()
        private val inbox = LinkedBlockingQueue<ByteArray>()
        private var closedOut = false
        @Volatile private var remoteClosed = false
        @Volatile var dead = false

        fun start() {
            Thread({ readLoop() }, "anibox-link-out").apply { isDaemon = true }.start()
            Thread({ writeLoop() }, "anibox-link-in").apply { isDaemon = true }.start()
        }

        private fun readLoop() {
            val s = sock ?: return
            val buf = ByteArray(LinkWire.MAX_FRAME_DATA)
            try {
                val input = s.getInputStream()
                while (true) {
                    val n = lock.withLock {
                        while (credit <= 0 && !dead) cv.await(1, TimeUnit.SECONDS)
                        if (dead) return
                        minOf(credit, buf.size)
                    }
                    val got = input.read(buf, 0, n)
                    if (got < 0) break
                    if (got == 0) continue
                    lock.withLock {
                        if (dead) return
                        credit -= got
                        ch.sendFrame(LinkWire.frame(LinkWire.F_DATA, sid, buf.copyOf(got)))
                    }
                }
            } catch (_: Exception) {
            }
            val both = lock.withLock {
                if (!dead && !closedOut) { closedOut = true; ch.sendFrame(LinkWire.frame(LinkWire.F_CLOSE, sid)) }
                remoteClosed
            }
            if (both) close()
        }

        private fun writeLoop() {
            val s = sock ?: return
            var written = 0
            try {
                val out = s.getOutputStream()
                while (true) {
                    val d = inbox.take()
                    if (d.isEmpty()) {
                        if (remoteClosed && !dead) {
                            runCatching { s.shutdownOutput() }
                            if (lock.withLock { !closedOut }) return
                        }
                        break
                    }
                    out.write(d)
                    out.flush()
                    written += d.size
                    if (written >= LinkWire.CREDIT_STEP) {
                        lock.withLock { if (!dead) ch.sendFrame(LinkWire.frame(LinkWire.F_CREDIT, sid, ByteBuffer.allocate(4).putInt(written).array())) }
                        written = 0
                    }
                }
            } catch (_: Exception) {
            }
            close()
        }

        fun got(d: ByteArray) { if (d.isNotEmpty()) inbox.put(d) }

        fun remoteDone() {
            remoteClosed = true
            inbox.put(ByteArray(0))
        }

        fun addCredit(n: Int) {
            credit += n
            cv.signalAll()
        }

        fun close() {
            lock.withLock {
                if (dead) return
                dead = true
                cv.signalAll()
                ch.streams.remove(sid)
            }
            inbox.put(ByteArray(0))
            sock?.let { runCatching { it.shutdownInput() }; runCatching { it.shutdownOutput() }; runCatching { it.close() } }
        }
    }

    companion object {
        /** 0.47.0: meeting point visits while two devices link from anywhere (linknet.BURST_EVERY). */
        const val BURST_MS = 12_000L

        /** 0.72.0: how long a hello of another link version is named in Check linking (linknet.OTHER_VERSION_FOR). */
        const val OTHER_VERSION_MS = 15 * 60_000L

        /** 0.50.0: an ask to become key keeper waits this long for the person's Accept (linknet.KEEPER_ASK_S). */
        const val KEEPER_ASK_MS = 120_000L

        /** "::" (dual-stack) when IPv6 is wanted and works, else IPv4; the wanted port, else any free one. */
        private fun openSocket(bind: InetAddress?, port: Int, ipv6: Boolean): DatagramSocket {
            val hosts = if (bind != null) listOf(bind) else listOfNotNull(if (ipv6) "::" else null, "0.0.0.0").map { InetAddress.getByName(it) }
            var last: Exception? = null
            for (h in hosts) for (p in listOf(port, 0).distinct()) {
                try {
                    return DatagramSocket(InetSocketAddress(h, p)).also { it.broadcast = true }
                } catch (e: Exception) { last = e }
            }
            throw IOException("No UDP port for AniBox Link", last)
        }

        fun broadcastAddresses(): List<InetAddress> {
            val out = LinkedHashSet<InetAddress>()
            out += InetAddress.getByName("255.255.255.255")
            try {
                for (ni in NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()) {
                    if (!ni.isUp || ni.isLoopback) continue
                    for (ia in ni.interfaceAddresses) ia.broadcast?.let { out += it }
                }
            } catch (_: Exception) {
            }
            return out.toList()
        }
    }
}
