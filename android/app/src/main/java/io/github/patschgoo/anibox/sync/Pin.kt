package io.github.patschgoo.anibox.sync

import java.security.MessageDigest
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * A profile's PIN, checked against the PC's salted hash (`pbkdf2_sha256$<iterations>$<salt hex>$<hash hex>`,
 * app/anibox/store.py `hash_pin`). The PIN itself is never kept or sent anywhere.
 */
object Pin {
    private val shape = Regex("^pbkdf2_sha256\\$([0-9]{4,7})\\$[0-9a-f]{32}\\$[0-9a-f]{64}$")
    private val digits = Regex("^[0-9]{4,8}$")

    fun looksRight(hash: String): Boolean = shape.matches(hash)

    /** Slow on purpose (the PC's copy for devices has 1,000,000 rounds since PC 1.111, RED-004; 200,000 before):
     *  call it off the main thread. */
    fun check(hash: String, pin: String): Boolean {
        val m = shape.matchEntire(hash) ?: return false
        if (!digits.matches(pin)) return false
        val iterations = m.groupValues[1].toInt()
        if (iterations > 2_000_000) return false // a damaged hash must not keep the device busy
        val (_, _, saltHex, wantHex) = hash.split('$')
        val spec = PBEKeySpec(pin.toCharArray(), unhex(saltHex), iterations, 256)
        val got = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return MessageDigest.isEqual(got, unhex(wantHex))
    }

    /** 0.86.0: rounds the PC uses for its own copy ([PC_ROUNDS], store.py PIN_ITERATIONS) and for the copy in library.json
     *  ([COPY_ROUNDS], slower on purpose since the audit's RED-004). */
    const val PC_ROUNDS = 200_000
    const val COPY_ROUNDS = 1_000_000

    /** A new PIN as a salted hash in the PC's format (a grown-up changing their own PIN on this device). Slow. */
    fun hash(pin: String, iterations: Int): String {
        require(digits.matches(pin)) { "A PIN has 4 to 8 digits." }
        val salt = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        val got = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(pin.toCharArray(), salt, iterations, 256)).encoded
        return "pbkdf2_sha256\$$iterations\$${hex(salt)}\$${hex(got)}"
    }

    private fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it) }

    private fun unhex(s: String): ByteArray = ByteArray(s.length / 2) { i -> s.substring(2 * i, 2 * i + 2).toInt(16).toByte() }
}
