package io.github.patschgoo.anibox.net.link

import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.net.NearbyDevice
import io.github.patschgoo.anibox.net.NearbyInfo
import io.github.patschgoo.anibox.net.PairServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.SecureRandom

/**
 * Link from anywhere with a code (0.47.0 / PC 1.76.0, map I46), the same as the PC's `linkremote.py`: the first link
 * between two devices on different networks. Nothing runs until "Link from anywhere" is pressed: the device then shows
 * a 12-character code for [WINDOW_MS] (until one device linked, or Stop), the other types it on any network.
 *
 * Both run a short-lived [LinkNode] whose group key comes from the code ([groupKey], PBKDF2), visit the public meeting
 * point every [LinkNode.BURST_MS] and say hello to what they find there. Over that connection the joining device opens
 * the stream [TARGET], which leads to a code check ([PairServer], pv=4) on the showing device's loopback with a 6-digit
 * secret and salt made from the code, so the link key travels exactly as after a typed code on the home Wi-Fi.
 * Shared cases: app/tests/shared/linkremote.json.
 */
object LinkRemote {
    const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ" // Crockford's base 32: no I, L, O, U
    const val LENGTH = 12
    const val WINDOW_MS = 600_000L
    const val JOIN_WAIT_MS = 150_000L
    const val REMOTE_ID = "remote"
    const val TARGET = "join"
    private const val ITERS = 100_000

    const val OK = "ok"
    const val CODE = "code"
    const val NOT_FOUND = "notfound"
    const val OFF = "off"
    const val UNREACHABLE = "unreachable"
    const val BOTH = "both"
    /** 0.49.0: the link the device showing the code is in is full. */
    const val FULL = "full"
    /** 0.49.0: this device's own link is full (nothing was looked for). */
    const val FULL_HERE = "fullhere"
    const val CANCELLED = "cancelled"
    const val NO_MEETING = "nomeeting"

    private val rnd = SecureRandom()

    fun newCode(): String = String(CharArray(LENGTH) { ALPHABET[rnd.nextInt(ALPHABET.length)] })

    /** The code as typed (any case, spaces, dashes, O for 0, I/L for 1), or "" when it can't be one. */
    fun normalize(typed: String?): String {
        val t = typed.orEmpty().uppercase().filter { it !in " -_.\t" }.replace('O', '0').replace('I', '1').replace('L', '1')
        return if (t.length == LENGTH && t.all { it in ALPHABET }) t else ""
    }

    fun spaced(code: String): String = code.chunked(4).joinToString(" ")

    /** Link-from-anywhere codes. */
    const val KIND_REMOTE = "remote"
    /** 0.60.0 (review A5): share-with-friends codes get their own recipe, so a share code can never open a link. */
    const val KIND_GUEST = "guest"

    private fun tag(kind: String, part: String): ByteArray {
        val k = if (kind == KIND_GUEST) KIND_GUEST else KIND_REMOTE
        return "anibox-$k|$part".toByteArray(Charsets.US_ASCII)
    }

    /** The short-lived link's key: PBKDF2-HMAC-SHA256 of the code (linkremote.group_key, `kind` as there). */
    fun groupKey(code: String, kind: String = KIND_REMOTE): ByteArray {
        val spec = javax.crypto.spec.PBEKeySpec(code.toCharArray(), tag(kind, "v1"), ITERS, 256)
        return javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    /** (6-digit secret, salt) for the code check inside that link (linkremote.pair_secret). */
    fun pairSecret(code: String, kind: String = KIND_REMOTE): Pair<String, String> {
        val k = code.toByteArray(Charsets.US_ASCII)
        val h = LinkCrypto.hm(k, tag(kind, "pair"))
        val n = ((h[0].toLong() and 0xff) shl 24) or ((h[1].toLong() and 0xff) shl 16) or ((h[2].toLong() and 0xff) shl 8) or (h[3].toLong() and 0xff)
        val salt = LinkCrypto.hex(LinkCrypto.hm(k, tag(kind, "salt"))).take(8)
        return (n % 1_000_000).toString().padStart(6, '0') to salt
    }

    private fun randomId(): String = "remote-" + LinkCrypto.hex(LinkCrypto.random(8))

    /**
     * The device that shows the code. [linkKey]: the AniBox Link key to hand over (as for a typed code), null while
     * the link is off. [onDone]: after a device linked (the window closes then). [openPort]: the router's door for the
     * window only (UPnP), so a phone behind a strict carrier NAT gets in too.
     */
    class Host(
        name: String, kind: String, version: String,
        private val linkKey: (ByteArray?, Int, String) -> ByteArray?,
        private val onDone: (String) -> Unit = {},
        windowMs: Long = WINDOW_MS,
        code: String = "",
        openPort: Boolean = true,
        bind: InetAddress? = null,
        dht: LinkDht? = null,
        ipv6: Boolean = true,
        /** [KIND_REMOTE] for Link from anywhere, [KIND_GUEST] for a friend's share code (0.60.0, review A5). */
        codeKind: String = KIND_REMOTE,
    ) {
        val code: String = code.ifEmpty { newCode() }
        val until = System.currentTimeMillis() + windowMs
        @Volatile var state = "waiting" // waiting, giving (a key is on its way), linked, closed
            private set
        @Volatile var linked = ""
            private set
        @Volatile var linkedAt = 0L
            private set
        private val lock = Any()
        private var portOpen = false
        private val pair: PairServer
        val node: LinkNode
        private val timer = java.util.Timer("anibox-remote", true)

        init {
            val (secret, salt) = pairSecret(this.code, codeKind)
            pair = PairServer(REMOTE_ID, secret, salt, { "" }, { close() }, bindLoopback = true, linkKey = { o, n, w -> key(o, n, w) },
                onLinked = { sent(it) })
            node = try {
                LinkNode(groupKey(this.code, codeKind), randomId(), name, kind, version,
                    targets = { t -> if (t == TARGET) InetSocketAddress(io.github.patschgoo.anibox.net.Loopback.V4, pair.port) else null },
                    offersFn = { listOf(TARGET) }, port = 0, bind = bind, relay = false, dht = dht, lanBroadcast = false, ipv6 = ipv6)
                    .also { it.meetSoon(windowMs / 1000 + 60); it.start() }
            } catch (e: Throwable) {
                pair.close() // 0.48.0 (review): a node that couldn't start leaves no check behind
                timer.cancel()
                throw e
            }
            later(windowMs) { close() }
            if (openPort) Thread({ openRouterPort() }, "anibox-remote-port").apply { isDaemon = true }.start()
            DebugLog.i("link", "Link from anywhere: a code is open for ${windowMs / 60_000} minutes")
        }

        /** A timer task that never throws after [close] cancelled the timer (0.48.0, review). */
        private fun later(ms: Long, f: () -> Unit) {
            runCatching { timer.schedule(object : java.util.TimerTask() { override fun run() = f() }, ms) }
        }

        fun left(): Int = if (state == "waiting" || state == "giving") ((until - System.currentTimeMillis()) / 1000).coerceAtLeast(0).toInt() else 0

        private fun key(offer: ByteArray?, count: Int, who: String): ByteArray? {
            synchronized(lock) {
                if (state != "waiting") return null
                state = "giving" // one device at a time; "linked" once its last line went out (0.48.0, review #2)
            }
            val g = try {
                linkKey(offer, count, who)
            } catch (e: Throwable) {
                synchronized(lock) { if (state == "giving") state = "waiting" }
                throw e
            }
            if (g == null) synchronized(lock) { if (state == "giving") state = "waiting" }
            return g
        }

        /** The key's line went out ([ok]), or it didn't: then the code stays usable for another try. */
        private fun sent(ok: Boolean) {
            synchronized(lock) {
                if (state != "giving") return
                if (!ok) { state = "waiting"; return }
                val names = node.members().filter { it.connected }.map { it.name }
                linked = if (names.size == 1) names[0] else ""
                linkedAt = System.currentTimeMillis()
                state = "linked"
            }
            later(5_000) { close() } // the other side reads the last line first
            Thread({ onDone(linked) }, "anibox-remote-done").apply { isDaemon = true }.start()
        }

        private fun openRouterPort() {
            try {
                val own = io.github.patschgoo.anibox.net.UnicastMdns.ownAddress()
                if (own.isEmpty()) return
                val r = Upnp.openPort(node.port, own, "AniBox link from anywhere")
                if (r.state == "open" || r.state == "double") { // 0.48.0 (review #1): "double" added a mapping too
                    val keep = synchronized(lock) { (node.running && (state == "waiting" || state == "giving")).also { portOpen = it } }
                    if (!keep) runCatching { Upnp.closePort(node.port) }
                    else if (r.open) {
                        if (r.outside.isNotEmpty()) node.mapped = InetSocketAddress(r.outside, node.port)
                        node.meetSoon(left() + 60L)
                    }
                }
            } catch (e: Exception) {
                DebugLog.i("link", "Link from anywhere: no router port (${e.message})")
            }
        }

        fun close() {
            val wasOpen = synchronized(lock) {
                if (state == "waiting" || state == "giving") state = "closed"
                portOpen.also { portOpen = false }
            }
            runCatching { timer.cancel() }
            pair.close()
            node.stop()
            if (wasOpen) Thread({ runCatching { Upnp.closePort(node.port) } }, "anibox-remote-port").apply { isDaemon = true }.start()
        }
    }

    data class JoinResult(val result: String, val key: ByteArray? = null, val name: String = "")

    /**
     * Looks for the device showing [typed] and links with it (blocking, up to [waitMs]). The link key this device
     * offers comes from [NearbyInfo.linkOffer], as for a code typed at home.
     */
    fun join(typed: String, name: String, kind: String, version: String, waitMs: Long = JOIN_WAIT_MS,
             cancelled: () -> Boolean = { false }, bind: InetAddress? = null, dht: LinkDht? = null, ipv6: Boolean = true,
             /** 0.59.0 (shared links): false = only take the other device's key, never offer this device's own. */
             offerOwn: Boolean = true,
             /** [KIND_REMOTE] or [KIND_GUEST] (0.60.0, review A5): must match the kind the code was shown with. */
             codeKind: String = KIND_REMOTE): JoinResult {
        val code = normalize(typed)
        if (code.isEmpty()) return JoinResult(CODE)
        val (secret, salt) = pairSecret(code, codeKind)
        val node = LinkNode(groupKey(code, codeKind), randomId(), name, kind, version, port = 0, bind = bind, relay = false, dht = dht,
            lanBroadcast = false, ipv6 = ipv6)
        node.meetSoon(waitMs / 1000 + 30)
        node.start()
        var tries = 0
        try {
            val end = System.currentTimeMillis() + waitMs
            while (System.currentTimeMillis() < end && !cancelled()) {
                val p = node.offering(TARGET).firstOrNull()
                if (p == null) { Thread.sleep(500); continue }
                val d = NearbyDevice(REMOTE_ID, p.label(), "", "127.0.0.1", null, salt = salt, port = node.forward(p.hexId, TARGET))
                NearbyInfo.linkKeys.remove(REMOTE_ID)
                NearbyInfo.linkErrors.remove(REMOTE_ID)
                val res = NearbyInfo.check(d, secret, checkMs = 15_000, offerOwn = offerOwn)
                if (res == NearbyInfo.OK) {
                    val g = NearbyInfo.linkKeys.remove(REMOTE_ID)
                    if (g != null && g.size == 32) return JoinResult(OK, g, p.label())
                    // 0.48.0 (review #2): a dropped line isn't "Link is off over there"
                    return when (NearbyInfo.linkErrors.remove(REMOTE_ID)) {
                        "both" -> JoinResult(BOTH, null, p.label())
                        "full" -> JoinResult(FULL, null, p.label())
                        "broken" -> JoinResult(UNREACHABLE, null, p.label())
                        else -> JoinResult(OFF, null, p.label())
                    }
                }
                tries++
                if (res == NearbyInfo.WRONG || tries >= 3) return JoinResult(UNREACHABLE, null, p.label())
                Thread.sleep(1000)
            }
            return JoinResult(NOT_FOUND)
        } finally {
            node.stop()
        }
    }
}
