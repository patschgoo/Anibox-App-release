package io.github.patschgoo.anibox.data

import java.security.MessageDigest

/**
 * The two checks on a downloaded update before Android's installer sees it, without Android (the JVM tests run
 * them): the file is the one the release published (its SHA-256, from "AniBox.apk.sha256" next to it), and it is
 * signed with the key of the AniBox installed here (Android would refuse another key anyway, only later and with a
 * less clear message).
 */
object UpdateCheck {
    const val RELEASES = "https://github.com/patschgoo/Anibox-App-release/releases"
    const val APK = "AniBox.apk"
    const val SUM = "AniBox.apk.sha256"

    /** The APK of [version] ("0.23.0"); the newest release's when the version isn't known. */
    fun apkUrl(version: String?): String = if (version.isNullOrEmpty()) "$RELEASES/latest/download/$APK" else "$RELEASES/download/v$version/$APK"

    /** The checksum file of the same release: the output of `sha256sum AniBox.apk` ("<64 hex>  AniBox.apk"). */
    fun sumUrl(version: String?): String = if (version.isNullOrEmpty()) "$RELEASES/latest/download/$SUM" else "$RELEASES/download/v$version/$SUM"

    /**
     * The SHA-256 a checksum file names for [file]: the line for that file name when lines carry names (a "*" before
     * a name means binary mode), else a lone 64-hex value. Null when there is none (an error page, an empty file).
     */
    fun checksumIn(text: String, file: String = APK): String? {
        var lone: String? = null
        var lines = 0
        for (raw in text.lineSequence()) {
            val line = raw.trim().trimStart('\uFEFF')
            if (line.isEmpty()) continue
            lines++
            val parts = line.split(Regex("\\s+"), 2)
            val sum = parts[0].lowercase()
            if (!HEX64.matches(sum)) continue
            val name = parts.getOrNull(1)?.trim()?.removePrefix("*")?.substringAfterLast('/')
            if (name == null) lone = lone ?: sum else if (name.equals(file, ignoreCase = true)) return sum
        }
        return lone.takeIf { lines == 1 }
    }

    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    fun sha256(bytes: ByteArray): String = hex(MessageDigest.getInstance("SHA-256").digest(bytes))

    /** What the download's SHA-256 says against the published one. */
    fun matches(published: String?, actual: String): Boolean = published != null && published.equals(actual, ignoreCase = true)

    enum class Key { SAME, OTHER, UNKNOWN }

    /**
     * The update's signing certificates ([apk], SHA-256 each; with a rotated key its earlier ones too) against the
     * installed app's ([installed]). SAME: one is shared, so Android installs it over this app (the test key over
     * the test key is the usual case). OTHER: none is shared. UNKNOWN: Android didn't tell (then its installer decides).
     */
    fun key(installed: Set<String>, apk: Set<String>): Key = when {
        installed.isEmpty() || apk.isEmpty() -> Key.UNKNOWN
        installed.any { it in apk } -> Key.SAME
        else -> Key.OTHER
    }

    private val HEX64 = Regex("[0-9a-f]{64}")
}
