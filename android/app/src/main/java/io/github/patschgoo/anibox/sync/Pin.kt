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

    private fun unhex(s: String): ByteArray = ByteArray(s.length / 2) { i -> s.substring(2 * i, 2 * i + 2).toInt(16).toByte() }
}
