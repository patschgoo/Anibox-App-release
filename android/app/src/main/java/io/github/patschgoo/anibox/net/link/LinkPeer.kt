package io.github.patschgoo.anibox.net.link

import org.json.JSONObject
import java.net.InetSocketAddress
import java.nio.ByteBuffer

// 0.87.0 (V6 audit CODE-004): moved out of LinkNode.kt unchanged (Session, pickDecider, LinkPeer).

private fun ByteArray.key(): String = LinkCrypto.hex(this)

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
