package io.github.patschgoo.anibox.net.link

import org.bouncycastle.math.ec.rfc7748.X25519
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AniBox Link's cryptography (0.40.0, map I42), the same as the PC's `linkcrypto.py` (shared cases in
 * app/tests/shared/link.json): X25519 (RFC 7748) for each connection's own keys, HMAC-SHA256 for the group values and
 * tags, AES-256-GCM for the packets (12-byte nonce = 4 zero bytes + the 8-byte counter, the header as associated data).
 *
 * 0.66.0 / PC 1.94 (risk check R2, Link version 3): X25519 from BouncyCastle and AES-GCM from Android's own crypto,
 * no longer AniBox's own code (a BigInteger X25519 and a SHA-512 stream cipher with HMAC). Older devices can't talk to
 * this one: update all of them and link them again once.
 */
object LinkCrypto {
    val BASE: ByteArray = ByteArray(32).also { it[0] = 9 }
    const val TAG = 16
    private val rnd = SecureRandom()

    fun random(n: Int): ByteArray = ByteArray(n).also { rnd.nextBytes(it) }

    fun hm(key: ByteArray, vararg parts: ByteArray): ByteArray {
        val m = Mac.getInstance("HmacSHA256")
        m.init(SecretKeySpec(key, "HmacSHA256"))
        for (p in parts) m.update(p)
        return m.doFinal()
    }

    /** RFC 7748 X25519 (BouncyCastle). */
    fun x25519(k: ByteArray, u: ByteArray): ByteArray {
        require(k.size == 32 && u.size == 32) { "X25519 takes 32-byte values" }
        val r = ByteArray(32)
        X25519.scalarMult(k, 0, u, 0, r, 0)
        return r
    }

    /** (private, public) */
    fun keypair(): Pair<ByteArray, ByteArray> {
        val priv = random(32)
        return priv to publicKey(priv)
    }

    fun shared(priv: ByteArray, pub: ByteArray): ByteArray {
        val s = x25519(priv, pub)
        require(!s.all { it == 0.toByte() }) { "a weak public key" }
        return s
    }

    private fun a(s: String) = s.toByteArray(Charsets.US_ASCII)

    /** A device's own long-lived public key (sent in INFO as "pk") from its private one. */
    fun publicKey(priv: ByteArray): ByteArray {
        require(priv.size == 32) { "X25519 takes 32-byte values" }
        return ByteArray(32).also { X25519.scalarMultBase(priv, 0, it, 0) }
    }

    /**
     * The secret only these two devices can work out (0.42.0): X25519 of one's own key and the other's public key. A
     * removed device has the group key, but not this one, so it can't pose as either of the two.
     */
    fun pairKey(myPriv: ByteArray, theirPub: ByteArray, idA: ByteArray, idB: ByteArray): ByteArray {
        val aFirst = compareUnsigned(idA, idB) <= 0
        return hm(shared(myPriv, theirPub), a("anibox-link|pair|"), if (aFirst) idA else idB, if (aFirst) idB else idA)
    }

    fun compareUnsigned(x: ByteArray, y: ByteArray): Int {
        for (i in 0 until minOf(x.size, y.size)) {
            val d = (x[i].toInt() and 0xFF) - (y[i].toInt() and 0xFF)
            if (d != 0) return d
        }
        return x.size - y.size
    }

    fun groupId(g: ByteArray): ByteArray = hm(g, a("anibox-link|group")).copyOf(8)
    fun helloKey(g: ByteArray): ByteArray = hm(g, a("anibox-link|hello"))
    fun relayKey(g: ByteArray): ByteArray = hm(g, a("anibox-link|relay"))
    fun topic(g: ByteArray, day: String): ByteArray = hm(g, a("anibox-link|dht|"), a(day)).copyOf(20)

    fun deviceId(nearbyId: String): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(a("anibox-link|device|") + nearbyId.toByteArray(Charsets.UTF_8)).copyOf(8)

    class Keys(val i2r: ByteArray, val r2i: ByteArray, val tagI: ByteArray, val tagR: ByteArray)

    fun sessionKeys(s: ByteArray, nInit: ByteArray, nResp: ByteArray, initId: ByteArray, respId: ByteArray): Keys {
        val root = hm(s, a("anibox-link|session|"), nInit, nResp, initId, respId)
        return Keys(hm(root, a("i2r")), hm(root, a("r2i")), hm(root, a("tag-i")).copyOf(4), hm(root, a("tag-r")).copyOf(4))
    }

    /** One direction of a connection: AES-256-GCM (0.66.0, R2). Not shared between threads (callers hold the node's lock). */
    class Sealer(key: ByteArray) {
        private val spec = SecretKeySpec(hm(key, a("anibox-link|aes-gcm")), "AES")
        private val cipher: Cipher = Cipher.getInstance("AES/GCM/NoPadding")

        private fun nonce(counter: Long): GCMParameterSpec =
            GCMParameterSpec(TAG * 8, java.nio.ByteBuffer.allocate(12).putInt(0).putLong(counter).array())

        fun seal(header: ByteArray, counter: Long, plain: ByteArray): ByteArray {
            cipher.init(Cipher.ENCRYPT_MODE, spec, nonce(counter))
            cipher.updateAAD(header)
            return cipher.doFinal(plain)
        }

        fun open(header: ByteArray, counter: Long, sealed: ByteArray, off: Int = 0, len: Int = sealed.size): ByteArray? {
            if (len < TAG) return null
            return try {
                cipher.init(Cipher.DECRYPT_MODE, spec, nonce(counter))
                cipher.updateAAD(header)
                cipher.doFinal(sealed, off, len)
            } catch (e: AEADBadTagException) {
                null
            } catch (e: java.security.GeneralSecurityException) {
                null
            }
        }
    }

    /** Counters seen lately (1024 behind the highest), as a ring of bits (RFC 6479). */
    class Replay {
        private var top = -1L
        private val ring = LongArray(WINDOW / 64)

        private fun bit(c: Long) = ((c and (WINDOW - 1).toLong()) shr 6).toInt() to (c and 63).toInt()
        private fun get(c: Long): Boolean { val (w, b) = bit(c); return (ring[w] shr b) and 1L == 1L }
        private fun put(c: Long, on: Boolean) { val (w, b) = bit(c); ring[w] = if (on) ring[w] or (1L shl b) else ring[w] and (1L shl b).inv() }

        fun check(c: Long): Boolean {
            if (c < 0) return false
            if (c > top) {
                if (c - top >= WINDOW) ring.fill(0) else { var x = top + 1; while (x <= c) { put(x, false); x++ } }
                put(c, true)
                top = c
                return true
            }
            if (top - c >= WINDOW || get(c)) return false
            put(c, true)
            return true
        }

        companion object { const val WINDOW = 1024 }
    }

    fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it) }

    fun unhex(s: String): ByteArray? {
        if (s.length % 2 != 0 || !s.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
        return ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    /** (lk, lm) for the code check's answer (linkcrypto.wrap_key). */
    fun wrapKey(pairKey: ByteArray, nj: String, nd: String, g: ByteArray): Pair<String, String> {
        val pad = hm(pairKey, a("link-key|"), a(nj), a("|"), a(nd))
        val lk = hex(ByteArray(32) { (g[it].toInt() xor pad[it].toInt()).toByte() })
        val lm = hex(hm(pairKey, a("link-mac|"), a(nj), a("|"), a(nd), a("|"), a(lk))).take(32)
        return lk to lm
    }

    /**
     * The key that hides a link key in the code check (0.41.0, linkcrypto.wrap_secret): made from the pairing key K
     * and the X25519 result of the two devices' one-time keys, so the 6 digits alone never open it.
     */
    fun wrapSecret(pairKey: ByteArray, sharedSecret: ByteArray, nj: String, nd: String): ByteArray =
        hm(pairKey, a("link-wrap|"), sharedSecret, a(nj), a("|"), a(nd))

    fun unwrapKey(pairKey: ByteArray, nj: String, nd: String, lk: String, lm: String): ByteArray? {
        if (lk.length != 64 || lm.length != 32) return null
        val want = hex(hm(pairKey, a("link-mac|"), a(nj), a("|"), a(nd), a("|"), a(lk))).take(32)
        if (!MessageDigest.isEqual(want.toByteArray(), lm.toByteArray())) return null
        val raw = unhex(lk) ?: return null
        val pad = hm(pairKey, a("link-key|"), a(nj), a("|"), a(nd))
        return ByteArray(32) { (raw[it].toInt() xor pad[it].toInt()).toByte() }
    }

    // -- the key keeper (0.43.0, linkcrypto.keeper_*) --------------------------------------------------------------
    private fun n8(n: Long): ByteArray = java.nio.ByteBuffer.allocate(8).putLong(n).array()

    /**
     * [by] names [keeper] (its device key [kpk]; both empty = no keeper) as the device that keeps the keys, vouched for
     * to [to] with the two devices' pair key. Only those two can make it, so a removed device can't speak for another.
     */
    fun keeperSetProof(pair: ByteArray, by: ByteArray, to: ByteArray, n: Long, keeper: ByteArray, kpk: ByteArray): ByteArray =
        hm(pair, a("anibox-link|keeper|set|"), by, to, n8(n), if (keeper.isEmpty()) ByteArray(8) else keeper,
            if (kpk.isEmpty()) ByteArray(32) else kpk).copyOf(16)

    /** The key keeper vouches to [to] for the new group key [g] and the removed devices (in this order). */
    fun keeperKeyProof(pair: ByteArray, keeper: ByteArray, to: ByteArray, kn: Long, g: ByteArray, removed: List<ByteArray>): ByteArray =
        hm(pair, a("anibox-link|keeper|key|"), keeper, to, n8(kn), g, byteArrayOf(removed.size.toByte()), *removed.toTypedArray()).copyOf(16)

    /** 0.49.0: the key keeper vouches to [to] for the link's device limit [n] (0: none), set at [v] (Unix s, only grows). */
    fun limitProof(pair: ByteArray, keeper: ByteArray, to: ByteArray, n: Long, v: Long): ByteArray =
        hm(pair, a("anibox-link|limit|"), keeper, to, n8(n), n8(v)).copyOf(16)

    /** A device asks the key keeper [to] for something ("take": hand the keys over to me; "remove": remove [ids]). */
    /** 0.50.0: the 6 digits both screens show while [from] asks [to] to name it the key keeper. */
    fun keeperCheck(pair: ByteArray, from: ByteArray, to: ByteArray, ts: Long): String {
        val h = hm(pair, a("anibox-link|keeper|check|"), from, to, n8(ts))
        val v = java.nio.ByteBuffer.wrap(h, 0, 4).int.toLong() and 0xffffffffL
        return "%06d".format(v % 1_000_000L)
    }

    fun keeperAskProof(pair: ByteArray, kind: String, from: ByteArray, to: ByteArray, ts: Long, ids: List<ByteArray> = emptyList()): ByteArray =
        hm(pair, a("anibox-link|keeper|ask|"), a(kind), a("|"), from, to, n8(ts), byteArrayOf(ids.size.toByte()), *ids.toTypedArray()).copyOf(16)
}
