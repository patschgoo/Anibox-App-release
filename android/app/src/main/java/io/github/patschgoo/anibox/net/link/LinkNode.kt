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
 */
object LinkWire {
    const val PORT = 49660
    /** 2 (0.41.0): K_REL/K_ACK carry the channel's two epochs. */
    const val VERSION = 2
    const val HELLO = 0xA1
    const val WELCOME = 0xA2
    const val DATA = 0xA3
    const val RELAY = 0xA4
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
        intArrayOf(8, 1, 4, 16), intArrayOf(4, 1, 2, 12), intArrayOf(0, 0, 2, 8), intArrayOf(0, 0, 1, 4),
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

    fun addrText(a: InetSocketAddress): String {
        val ip = a.address.hostAddress.orEmpty().substringBefore('%')
        return if (a.address is Inet6Address) "[$ip]:${a.port}" else "$ip:${a.port}"
    }

    private val V4 = Regex("(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})")

    /** "1.2.3.4:5" or "[v6]:5" (literals only, never a name: nothing is looked up). */
    fun parseAddr(text: String): InetSocketAddress? = try {
        val t = text.trim()
        val (host, port) = if (t.startsWith("[")) t.substring(1).substringBefore("]:") to t.substringAfter("]:")
        else t.substringBeforeLast(':') to t.substringAfterLast(':')
        val p = port.toInt()
        if (p !in 1..65535) null
        else if (t.startsWith("[")) {
            if (!host.contains(':') || !host.all { it.isLetterOrDigit() || it == ':' || it == '.' }) null
            else InetSocketAddress(InetAddress.getByName(host), p)
        } else {
            val m = V4.matchEntire(host)
            if (m == null || m.groupValues.drop(1).any { it.toInt() > 255 }) null
            else InetSocketAddress(InetAddress.getByAddress(m.groupValues.drop(1).map { it.toInt().toByte() }.toByteArray()), p)
        }
    } catch (_: Exception) {
        null
    }

    fun privateIp(ip: String): Boolean {
        if (ip.startsWith("10.") || ip.startsWith("192.168.") || ip.startsWith("169.254.") || ip.startsWith("127.")) return true
        if (ip.startsWith("172.")) return ip.split('.').getOrNull(1)?.toIntOrNull()?.let { it in 16..31 } == true
        val l = ip.lowercase()
        return l.startsWith("fc") || l.startsWith("fd") || l.startsWith("fe80")
    }

    fun day(offsetDays: Int = 0): String {
        val f = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        f.timeZone = java.util.TimeZone.getTimeZone("UTC")
        return f.format(java.util.Date(System.currentTimeMillis() + offsetDays * 86_400_000L))
    }

    /** This device's own addresses (IPv4 home/Tailscale, global IPv6), loopback and link-local left out. */
    fun localAddresses(): List<InetAddress> {
        val out = ArrayList<InetAddress>()
        try {
            for (ni in NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()) {
                if (!ni.isUp || ni.isLoopback) continue
                for (a in ni.inetAddresses.toList()) {
                    if (a.isLoopbackAddress || a.isLinkLocalAddress) continue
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
    @Volatile var mapped: InetSocketAddress? = null
    /** Tests: a router that refuses an address. */
    @Volatile var drop: (InetSocketAddress) -> Boolean = { false }
    private val forwards = HashMap<String, ServerSocket>()
    @Volatile var running = false
        private set
    @Volatile var meeting = JSONObject()
        private set
    private var nextDht = 0L
    private var nextBcast = 0L
    private var nextSave = System.currentTimeMillis() + 60_000
    private val sock4: DatagramSocket = try {
        DatagramSocket(InetSocketAddress(bind ?: InetAddress.getByName("0.0.0.0"), port))
    } catch (_: Exception) {
        DatagramSocket(InetSocketAddress(bind ?: InetAddress.getByName("0.0.0.0"), 0))
    }.also { it.broadcast = true }
    val port: Int = sock4.localPort
    /** IPv6 on a port of its own (Android's IPv6 socket also takes IPv4, so it can't share the IPv4 one's port). */
    private val sock6: DatagramSocket? = if (ipv6 && bind == null) try {
        DatagramSocket(InetSocketAddress(InetAddress.getByName("::"), 0))
    } catch (_: Exception) { null } else null
    val dht: LinkDht = (dht ?: LinkDht({ _, _ -> })).also { d -> d.send = { p, a -> sendRaw(p, a) } }

    init {
        for (k in members.keys()) {
            val id = LinkCrypto.unhex(k)?.takeIf { it.size == 8 } ?: continue
            val m = members.optJSONObject(k) ?: continue
            val p = peer(id)
            p.member = true
            p.name = m.optString("name")
            p.kind = m.optString("kind")
            m.optJSONArray("addrs")?.let { a -> for (i in 0 until a.length()) LinkWire.parseAddr(a.optString(i))?.let { p.addrs.putIfAbsent(it, 0L) } }
            // what it offered when last connected, so a forward can wait for it right after a start (away from home)
            m.optJSONArray("offers")?.let { p.info = JSONObject().put("offers", it) }
        }
    }

    // -- life ---------------------------------------------------------------------------------------------------
    fun start() {
        if (running) return
        running = true
        for (s in listOfNotNull(sock4, sock6)) Thread({ recvLoop(s) }, "anibox-link-recv").apply { isDaemon = true }.start()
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
        runCatching { sock4.close() }
        runCatching { sock6?.close() }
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
        if (drop(a)) return
        val s = if (a.address is Inet6Address) sock6 else sock4
        try {
            s?.send(DatagramPacket(p, p.size, a))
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

    private fun onHello(data: ByteArray, path: Pair<String, Any>) {
        val h = LinkWire.readHello(group, data) ?: return
        if (h.from.contentEquals(me)) return
        val nowS = now() / 1000
        if (Math.abs(nowS - h.ts) > LinkWire.CLOCK_SKEW && Math.abs(nowS - h.ts - (1L shl 32)) > LinkWire.CLOCK_SKEW) return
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
    fun ownAddrs(): List<String> {
        val out = ArrayList<String>()
        for (ip in LinkWire.localAddresses()) {
            if (ip is Inet6Address) sock6?.let { out += LinkWire.addrText(InetSocketAddress(ip, it.localPort)) }
            else out += LinkWire.addrText(InetSocketAddress(ip, port))
        }
        mapped?.let { out += LinkWire.addrText(it) }
        public?.let { if (it != mapped) out += LinkWire.addrText(it) }
        return out.take(12)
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
                .put("relay", relay).put("addrs", JSONArray(own.take(step[2]))).put("seen", seenText).put("peers", others)
                .toString().toByteArray(Charsets.UTF_8)
            if (body.size <= LinkWire.INFO_MAX) break
        }
        if (body.size <= LinkWire.INFO_MAX) ch.sendFrame(LinkWire.frame(LinkWire.F_INFO, 0, body))
        else DebugLog.w("link", "This device's INFO for ${peer.label()} is too long (${body.size} bytes) and wasn't sent")
    }

    internal fun onInfo(peer: LinkPeer, body: ByteArray) {
        val info = try { JSONObject(String(body, Charsets.UTF_8)) } catch (_: Exception) { return }
        var changed = peer.name != info.optString("name").take(60) || peer.kind != info.optString("kind").take(10) ||
            peer.offers() != (info.optJSONArray("offers")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty())
        peer.name = info.optString("name").take(60)
        peer.kind = info.optString("kind").take(10)
        peer.info = info
        info.optJSONArray("addrs")?.let { a -> for (i in 0 until minOf(12, a.length())) LinkWire.parseAddr(a.optString(i))?.let { peer.hear(it) } }
        LinkWire.parseAddr(info.optString("seen"))?.let { if (!LinkWire.privateIp(it.address.hostAddress.orEmpty())) public = it }
        val list = info.optJSONArray("peers") ?: JSONArray()
        for (i in 0 until minOf(32, list.length())) {
            val o = list.optJSONObject(i) ?: continue
            val pid = LinkCrypto.unhex(o.optString("id"))?.takeIf { it.size == 8 && !it.contentEquals(me) } ?: continue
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
        msg.optJSONArray("removed")?.let { a -> for (i in 0 until a.length()) peers.remove(a.optString(i)) }
        Thread({
            Thread.sleep(1000) // the acknowledgement goes out under the old key first
            runCatching { onKey(g) }
            setGroup(g)
            lock.withLock { saveMembers() }
        }, "anibox-link-key").apply { isDaemon = true }.start()
    }

    class Removed(val reached: List<String>, val missed: List<String>)

    /**
     * This device takes another group's key (linking joined two groups): the linked devices connected now get it too,
     * so they stay together. Returns their names; devices that are off need linking again. Blocking (up to [waitMs]).
     */
    fun handOver(g: ByteArray, waitMs: Long = 3000): List<String> {
        val reached = ArrayList<String>()
        if (g.size != 32 || g.contentEquals(group)) return reached
        lock.withLock {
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
        return reached
    }

    /** Removes devices (a lost phone): a new key to every linked device reached now; the others need linking again. */
    fun remove(ids: List<String>): Removed {
        val g = LinkCrypto.random(32)
        val reached = ArrayList<String>()
        val missed = ArrayList<String>()
        lock.withLock {
            val gone = ids.toSet()
            for (p in peers.values.toList()) {
                if (p.hexId in gone) { peers.remove(p.hexId); p.chan?.close(); continue }
                if (!p.member) continue
                val ch = p.chan
                if (ch != null && p.session() != null) {
                    ch.sendFrame(LinkWire.frame(LinkWire.F_KEY, 0, JSONObject().put("key", LinkCrypto.hex(g)).put("removed", JSONArray(gone.sorted())).toString().toByteArray(Charsets.US_ASCII)))
                    reached += p.label()
                } else missed += p.label()
            }
        }
        val end = now() + 4000
        while (now() < end) {
            if (lock.withLock { peers.values.all { it.chan?.idle() != false } }) break
            Thread.sleep(100)
        }
        onKey(g)
        setGroup(g)
        lock.withLock { saveMembers() }
        return Removed(reached, missed)
    }

    private fun saveMembers() {
        val out = JSONObject()
        for (p in peers.values) {
            if (!p.member) continue
            val addrs = JSONArray()
            p.best(8).forEach { addrs.put(LinkWire.addrText(it)) }
            out.put(p.hexId, JSONObject().put("name", p.name).put("kind", p.kind).put("addrs", addrs).put("offers", JSONArray(p.offers().take(24))))
        }
        runCatching { onMembers(out) }
    }

    // -- streams --------------------------------------------------------------------------------------------------
    internal fun openTarget(ch: Channel, sid: Int, target: String) {
        val st = Stream(ch, sid, null)
        ch.streams[sid] = st
        Thread({
            val where = runCatching { targets(target) }.getOrNull()
            val sock = where?.let {
                try { Socket().apply { connect(it, 8000) } } catch (_: IOException) { null }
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
                if (meetingPoint && t >= nextDht) {
                    val missing = lock.withLock { peers.isEmpty() || peers.values.any { it.member && it.chan == null } }
                    nextDht = t + if (missing) 60_000 else 300_000
                    Thread({ meet() }, "anibox-link-dht").apply { isDaemon = true }.start()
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
                if (t - p.lastPing > LinkWire.KEEPALIVE_MS) { p.lastPing = t; sendPlain(p, ping()) }
                if (t - p.lastInfo > 60_000) sendInfo(p)
                if (p.path?.first == "r" && t >= p.nextProbe) {
                    p.nextProbe = t + if (t - p.probeSince < 60_000) 2_000 else 15_000
                    for (a in p.best(8)) sendPlain(p, ping(), "d" to a)
                }
                continue
            }
            if (!p.member || t < p.nextTry) continue
            p.nextTry = t + if (t < p.wantedUntil) 2_000 else 25_000
            val relays = peers.values.filter { r ->
                r !== p && r.chan != null && r.path?.first == "d" && r.info.optBoolean("relay") &&
                    (r.info.optJSONArray("peers")?.let { a -> (0 until a.length()).any { a.optJSONObject(it)?.let { o -> o.optString("id") == p.hexId && o.optBoolean("direct") } == true } } == true)
            }.map { it.hexId }.take(3)
            sayHello(p, p.best(10), relays)
        }
        pending.entries.removeAll { t - it.value.second > 90_000 }
        answered.entries.removeAll { t - it.value.second > 90_000 }
        welcomed.entries.removeAll { t - it.value > 120_000 } // longer than a hello's own key is kept (90 s)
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

    class Member(val id: String, val name: String, val kind: String, val state: String, val connected: Boolean, val address: String, val offers: List<String>)

    fun members(): List<Member> = lock.withLock {
        peers.values.filter { it.member }.map { p ->
            Member(p.hexId, p.label(), p.kind, how(p), p.chan != null, (p.path?.takeIf { it.first == "d" }?.second as? InetSocketAddress)?.let { LinkWire.addrText(it) }.orEmpty(), p.offers())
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
