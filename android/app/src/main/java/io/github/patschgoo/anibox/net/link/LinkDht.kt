package io.github.patschgoo.anibox.net.link

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** bencode, as the BitTorrent network writes it (the PC's linkdht.py). Strings are bytes. */
object Bencode {
    fun encode(v: Any?): ByteArray = java.io.ByteArrayOutputStream().also { enc(v, it) }.toByteArray()

    private fun enc(v: Any?, o: java.io.ByteArrayOutputStream) {
        when (v) {
            is Boolean -> enc(if (v) 1L else 0L, o)
            is Int -> enc(v.toLong(), o)
            is Long -> o.write("i${v}e".toByteArray(Charsets.US_ASCII))
            is String -> enc(v.toByteArray(Charsets.UTF_8), o)
            is ByteArray -> { o.write("${v.size}:".toByteArray(Charsets.US_ASCII)); o.write(v) }
            is List<*> -> { o.write('l'.code); v.forEach { enc(it, o) }; o.write('e'.code) }
            is Map<*, *> -> {
                o.write('d'.code)
                val keys = v.keys.map { k -> (if (k is String) k.toByteArray(Charsets.UTF_8) else k as ByteArray) to v[k] }
                for ((k, x) in keys.sortedWith { a, b -> compareBytes(a.first, b.first) }) { enc(k, o); enc(x, o) }
                o.write('e'.code)
            }
            else -> throw IllegalArgumentException("can't bencode $v")
        }
    }

    private fun compareBytes(a: ByteArray, b: ByteArray): Int {
        for (i in 0 until minOf(a.size, b.size)) {
            val d = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
            if (d != 0) return d
        }
        return a.size - b.size
    }

    /** Maps come back with String keys (Latin-1, so any byte survives); strings as ByteArray. */
    fun decode(d: ByteArray): Any {
        val (v, end) = dec(d, 0, 0)
        if (end != d.size) throw IllegalArgumentException("trailing bytes")
        return v
    }

    private fun dec(d: ByteArray, i0: Int, depth: Int): Pair<Any, Int> {
        if (depth > 16 || i0 >= d.size) throw IllegalArgumentException("bad bencode")
        var i = i0
        return when (d[i].toInt().toChar()) {
            'i' -> {
                val j = (i until d.size).firstOrNull { d[it] == 'e'.code.toByte() } ?: throw IllegalArgumentException("bad int")
                String(d, i + 1, j - i - 1, Charsets.US_ASCII).toLong() to j + 1
            }
            'l' -> {
                val out = ArrayList<Any>()
                i++
                while (i < d.size && d[i] != 'e'.code.toByte()) { val (v, n) = dec(d, i, depth + 1); out += v; i = n }
                if (i >= d.size) throw IllegalArgumentException("bad list")
                out to i + 1
            }
            'd' -> {
                val out = LinkedHashMap<String, Any>()
                i++
                while (i < d.size && d[i] != 'e'.code.toByte()) {
                    val (k, n) = dec(d, i, depth + 1)
                    if (k !is ByteArray) throw IllegalArgumentException("bad key")
                    val (v, n2) = dec(d, n, depth + 1)
                    out[String(k, Charsets.ISO_8859_1)] = v
                    i = n2
                }
                if (i >= d.size) throw IllegalArgumentException("bad dict")
                out to i + 1
            }
            in '0'..'9' -> {
                val j = (i until d.size).firstOrNull { d[it] == ':'.code.toByte() } ?: throw IllegalArgumentException("bad string")
                val n = String(d, i, j - i, Charsets.US_ASCII).toInt()
                if (n < 0 || j + 1 + n > d.size) throw IllegalArgumentException("bad length")
                d.copyOfRange(j + 1, j + 1 + n) to j + 1 + n
            }
            else -> throw IllegalArgumentException("bad bencode")
        }
    }
}

/**
 * The free public meeting point: BitTorrent's public address book (mainline DHT, BEP 5), asked through the link's own
 * UDP socket ([send]); a read-only node (BEP 43) that answers nothing. The same rules as the PC's linkdht.py. IPv6 too
 * (0.42.0, BEP 32): want n4 and n6, nodes6, 18-byte peers; the IPv4 and the IPv6 address book side by side.
 */
class LinkDht(
    @Volatile var send: (ByteArray, InetSocketAddress) -> Unit,
    private val bootstrap: List<Pair<String, Int>> = BOOTSTRAP,
    private val resolve: (String) -> List<String> = ::resolveAll,
) {
    /** False: the link has no IPv6 socket, IPv6 nodes are left out. */
    @Volatile var ipv6 = true
    val nodeId: ByteArray = LinkCrypto.random(20)
    private class Slot(val addr: InetSocketAddress) { val done = CountDownLatch(1); @Volatile var answer: Map<String, Any>? = null }
    private val waiting = ConcurrentHashMap<String, Slot>()
    private var tid = (Math.random() * 65535).toInt()
    private val good = LinkedHashMap<InetSocketAddress, ByteArray>()
    @Volatile var seenAs: InetSocketAddress? = null
    @Volatile var seenAs6: InetSocketAddress? = null
    @Volatile var lastOk = 0L
    @Volatile var lastError = ""

    fun onPacket(data: ByteArray, from: InetSocketAddress) {
        val msg = try { Bencode.decode(data) } catch (_: Exception) { return } as? Map<*, *> ?: return
        if ((msg["y"] as? ByteArray)?.contentEquals("r".toByteArray()) != true) return
        val t = msg["t"] as? ByteArray ?: return
        val slot = waiting.remove(String(t, Charsets.ISO_8859_1)) ?: return
        if (slot.addr.address != from.address) return
        @Suppress("UNCHECKED_CAST")
        val r = msg["r"] as? Map<String, Any> ?: return
        (msg["ip"] as? ByteArray)?.let { compactAddr(it) }?.takeIf { usable(it, false) }?.let { saw(it, from.address) }
        slot.answer = r
        slot.done.countDown()
    }

    /** 0.89.0: which nodes named another address for this device than the one known (address -> the nodes). */
    private val seenVotes = HashMap<InetAddress, HashSet<InetAddress>>()

    /**
     * 0.89.0: a node names the address it sees this device under. The first one counts at once; a different one (the
     * home connection got a new address) once two nodes agree, so one odd node can't change it (linkdht._saw).
     */
    private fun saw(seen: InetSocketAddress, by: InetAddress) = synchronized(seenVotes) {
        val six = seen.address is Inet6Address
        val now = if (six) seenAs6 else seenAs
        if (now != null && now.address != seen.address) {
            val votes = seenVotes.getOrPut(seen.address) { HashSet() }
            votes += by
            if (votes.size < 2) {
                if (seenVotes.size > 32) seenVotes.clear()
                return@synchronized
            }
        }
        seenVotes.keys.removeAll { (it is Inet6Address) == six }
        if (six) seenAs6 = seen else seenAs = seen
    }

    /** 0.89.0: name (hex) -> the nodes closest to it in the last whole [lookup]. */
    private val near = LinkedHashMap<String, List<InetSocketAddress>>()

    /**
     * 0.89.0: a short look: only the nodes that were closest to [infohash] in the last whole [lookup] are asked again (at
     * most 2 x [NEAR] packets instead of up to [MAX_QUERIES]), so a device missing for long can be looked for often at
     * little cost. Null: too few answered, a whole look is due (linkdht.recheck).
     */
    fun recheck(infohash: ByteArray, announcePort: Int = 0): List<InetSocketAddress>? {
        val ask = synchronized(near) { near[LinkCrypto.hex(infohash)] }.orEmpty().filter { ipv6 || it.address !is Inet6Address }
        if (ask.size < NEAR_MIN) return null
        val want = if (ipv6) listOf("n4", "n6") else listOf("n4")
        val slots = ask.map { query(it, "get_peers", mapOf("info_hash" to infohash, "want" to want)) }
        val end = System.currentTimeMillis() + 2_000
        for (s in slots) s.done.await((end - System.currentTimeMillis()).coerceAtLeast(0), TimeUnit.MILLISECONDS)
        val peers = LinkedHashSet<InetSocketAddress>()
        var answered = 0
        for (s in slots) {
            waiting.values.remove(s)
            val r = s.answer ?: continue
            answered++
            (r["values"] as? List<*>)?.take(100)?.forEach { v ->
                (v as? ByteArray)?.let { compactAddr(it) }?.takeIf { usable(it, true) && (ipv6 || it.address !is Inet6Address) }?.let { peers += it }
            }
            val token = r["token"] as? ByteArray
            if (announcePort > 0 && token != null) {
                query(s.addr, "announce_peer", mapOf("info_hash" to infohash, "port" to announcePort.toLong(), "implied_port" to 1L, "token" to token))
            }
        }
        if (answered < NEAR_MIN) return null
        lastOk = System.currentTimeMillis()
        lastError = ""
        return peers.toList()
    }

    private fun query(addr: InetSocketAddress, q: String, args: Map<String, Any>): Slot {
        val t: ByteArray
        synchronized(this) {
            tid = (tid + 1) and 0xFFFF
            t = byteArrayOf((tid shr 8).toByte(), tid.toByte())
        }
        val slot = Slot(addr)
        waiting[String(t, Charsets.ISO_8859_1)] = slot
        val a = HashMap(args)
        a["id"] = nodeId
        try {
            send(Bencode.encode(mapOf("t" to t, "y" to "q", "q" to q, "a" to a, "ro" to 1L)), addr)
        } catch (e: Exception) {
            lastError = e.message ?: e.toString()
        }
        return slot
    }

    private fun distance(a: ByteArray, b: ByteArray): java.math.BigInteger =
        java.math.BigInteger(1, ByteArray(20) { (a[it].toInt() xor b[it].toInt()).toByte() })

    /**
     * Who wrote under [infohash]; with [announcePort] also writes this device there. The IPv4 and the IPv6 address book
     * are separate (BEP 32): each one's closest nodes are asked and written to. Blocking, up to ~20 s.
     */
    fun lookup(infohash: ByteArray, announcePort: Int = 0): List<InetSocketAddress> {
        val began = System.currentTimeMillis()
        val cands = LinkedHashMap<InetSocketAddress, ByteArray?>()
        synchronized(good) { good.entries.toList().takeLast(40) }.forEach { if (ipv6 || it.key.address !is Inet6Address) cands[it.key] = it.value }
        for ((host, port) in bootstrap) for (ip in resolve(host)) {
            val a = InetSocketAddress(InetAddress.getByAddress(LinkWire.parseAddr(if (ip.contains(':')) "[$ip]:1" else "$ip:1")?.address?.address ?: continue), port)
            if (ipv6 || a.address !is Inet6Address) cands.putIfAbsent(a, null)
        }
        val asked = HashSet<InetSocketAddress>()
        val tokens = LinkedHashMap<InetSocketAddress, ByteArray>()
        val peers = LinkedHashSet<InetSocketAddress>()
        val far = java.math.BigInteger.ONE.shiftLeft(170)
        fun closest(six: Boolean): List<InetSocketAddress> =
            cands.entries.filter { (it.key.address is Inet6Address) == six }.sortedBy { e -> e.value?.let { distance(it, infohash) } ?: far }.map { it.key }
        var queries = 0
        while (queries < MAX_QUERIES && System.currentTimeMillis() - began < LOOKUP_MS) {
            val todo = ArrayList<InetSocketAddress>()
            for (six in listOf(false, true)) {
                val order = closest(six)
                if (order.isEmpty() || (order.take(K).count { it in tokens } >= K && order.take(K).all { it in asked })) continue
                todo += order.take(K * 2).filter { it !in asked }.take(ALPHA)
            }
            if (todo.isEmpty()) break
            val want = if (ipv6) listOf("n4", "n6") else listOf("n4")
            val slots = todo.map { asked += it; queries++; query(it, "get_peers", mapOf("info_hash" to infohash, "want" to want)) }
            val end = System.currentTimeMillis() + 1500
            for (s in slots) s.done.await((end - System.currentTimeMillis()).coerceAtLeast(0), TimeUnit.MILLISECONDS)
            for (s in slots) {
                waiting.values.remove(s)
                val r = s.answer
                if (r == null) { cands.remove(s.addr); continue }
                (r["id"] as? ByteArray)?.takeIf { it.size == 20 }?.let { nid ->
                    cands[s.addr] = nid
                    synchronized(good) {
                        good[s.addr] = nid
                        while (good.size > 200) good.remove(good.keys.first())
                    }
                }
                (r["token"] as? ByteArray)?.let { tokens[s.addr] = it }
                (r["values"] as? List<*>)?.take(100)?.forEach { v ->
                    (v as? ByteArray)?.let { compactAddr(it) }?.takeIf { usable(it, true) && (ipv6 || it.address !is Inet6Address) }?.let { peers += it }
                }
                val found = compactNodes(r["nodes"] as? ByteArray, false) + (if (ipv6) compactNodes(r["nodes6"] as? ByteArray, true) else emptyList())
                for ((nid, a) in found.take(32)) if (a !in asked) cands.putIfAbsent(a, nid)
            }
        }
        if (tokens.isNotEmpty()) { lastOk = System.currentTimeMillis(); lastError = "" }
        else if (lastError.isEmpty()) lastError = "no answer from the public address book"
        if (tokens.isNotEmpty()) synchronized(near) {
            val k = LinkCrypto.hex(infohash)
            near.remove(k)
            near[k] = listOf(false, true).flatMap { six ->
                tokens.keys.filter { (it.address is Inet6Address) == six }.sortedBy { a -> cands[a]?.let { distance(it, infohash) } ?: far }.take(NEAR)
            }
            while (near.size > 4) near.remove(near.keys.first()) // today's and yesterday's name, and a changed key's
        }
        if (announcePort > 0) {
            for (six in listOf(false, true)) {
                for (a in tokens.keys.filter { (it.address is Inet6Address) == six }.sortedBy { k -> cands[k]?.let { distance(it, infohash) } ?: far }.take(K)) {
                    query(a, "announce_peer", mapOf("info_hash" to infohash, "port" to announcePort.toLong(), "implied_port" to 1L, "token" to tokens.getValue(a)))
                }
            }
        }
        return peers.toList()
    }

    companion object {
        val BOOTSTRAP = listOf("router.bittorrent.com" to 6881, "dht.transmissionbt.com" to 6881, "router.utorrent.com" to 6881, "dht.libtorrent.org" to 25401)
        const val K = 8
        const val ALPHA = 6
        const val MAX_QUERIES = 120
        const val LOOKUP_MS = 20_000L
        /** 0.89.0, [recheck]: nodes per address book asked again, and the fewest answers that count (linkdht.NEAR). */
        const val NEAR = 12
        const val NEAR_MIN = 4

        /** 6 bytes (IPv4) or 18 bytes (IPv6) + port, as BEP 5 / BEP 32 write them; null for anything else or port 0. */
        fun compactAddr(b: ByteArray): InetSocketAddress? {
            if (b.size != 6 && b.size != 18) return null
            val port = ((b[b.size - 2].toInt() and 0xFF) shl 8) or (b[b.size - 1].toInt() and 0xFF)
            if (port !in 1..65535) return null
            return InetSocketAddress(InetAddress.getByAddress(b.copyOf(b.size - 2)), port)
        }

        /** An address a DHT node (or, with [loopback], a peer) may have: no multicast, link-local or unspecified one. */
        fun usable(a: InetSocketAddress, loopback: Boolean): Boolean {
            val ad = a.address ?: return false
            if (ad.isLoopbackAddress && !loopback) return false
            if (ad is Inet6Address && ad.isLinkLocalAddress) return false
            return LinkWire.ipOk(ad.address)
        }

        /** "nodes" (26 bytes each) or "nodes6" (38 bytes each). */
        fun compactNodes(blob: ByteArray?, six: Boolean): List<Pair<ByteArray, InetSocketAddress>> {
            val out = ArrayList<Pair<ByteArray, InetSocketAddress>>()
            if (blob == null) return out
            val size = if (six) 38 else 26
            var i = 0
            while (i + size <= blob.size) {
                val a = compactAddr(blob.copyOfRange(i + 20, i + size))
                if (a != null && usable(a, false)) out += blob.copyOfRange(i, i + 20) to a
                i += size
            }
            return out
        }

        /** IPv4 and IPv6 addresses of a start node (BEP 32: the same names serve both). */
        fun resolveAll(host: String): List<String> = try {
            InetAddress.getAllByName(host).filter { it is Inet4Address || it is Inet6Address }.mapNotNull { it.hostAddress?.substringBefore('%') }.distinct()
        } catch (_: Exception) {
            emptyList()
        }
    }
}
