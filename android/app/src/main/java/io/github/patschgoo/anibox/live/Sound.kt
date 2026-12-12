package io.github.patschgoo.anibox.live

/**
 * Sound for the live tuner that can't go as it is: which track to take, and the plain arithmetic of turning
 * decoded sound into AAC stereo (no Android classes here, so the JVM tests can check it).
 */
object Sound {
    /**
     * Kinds of sound the tuner converts to AAC (Android's MIME names). AC-3, E-AC-3 and MP3 are among them: the
     * stream's sound stays AAC for as long as Plex watches, so it never changes kind between two episodes.
     */
    val CONVERTIBLE = setOf(
        "audio/vnd.dts", "audio/vnd.dts.hd", "audio/true-hd", "audio/flac", "audio/opus", "audio/vorbis", "audio/raw",
        "audio/ac3", "audio/eac3", "audio/eac3-joc", "audio/mpeg", "audio/mpeg-l2",
    )

    /** The one kind that goes as it is. */
    const val PASSES = "audio/mp4a-latm"

    /** One sound track in a file: [index] = the reader's track number. */
    data class Track(val index: Int, val mime: String, val lang: String)

    /**
     * The sound to send: in the first wanted language a track that goes as it is, else one in that language to
     * convert; without any, the first that goes as it is, else the first to convert. Second: true = convert.
     */
    fun pick(tracks: List<Track>, langs: List<String>, canConvert: (String) -> Boolean,
             same: (String, String) -> Boolean): Pair<Track, Boolean>? {
        fun passes(t: Track) = t.mime.lowercase() == PASSES
        fun converts(t: Track) = !passes(t) && t.mime.lowercase() in CONVERTIBLE && canConvert(t.mime.lowercase())
        for (want in langs) {
            val inLang = tracks.filter { same(it.lang, want) }
            inLang.firstOrNull(::passes)?.let { return it to false }
            inLang.firstOrNull(::converts)?.let { return it to true }
        }
        tracks.firstOrNull(::passes)?.let { return it to false }
        tracks.firstOrNull(::converts)?.let { return it to true }
        return null
    }

    private val RATES = intArrayOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350)

    /**
     * Every how-many-th sample is kept so the sound ends up at 48 kHz or less (TVs and Android's AAC encoder want
     * that): 1 up to 48 kHz, 2 for 88.2/96 kHz, 4 for 176.4/192 kHz. Samples are dropped, not filtered; what film
     * and anime sound has above 24 kHz is next to nothing, so nothing audible folds back.
     */
    fun rateStep(rate: Int): Int {
        var step = 1
        while (rate / step > 48000 && step < 8) step *= 2
        return step
    }

    /** The rate the AAC goes out at: above 48 kHz halved until it fits (96 → 48, 192 → 48, 176.4 → 44.1 kHz). */
    fun outRate(rate: Int): Int {
        val r = rate / rateStep(rate)
        return if (r in RATES) r else 48000
    }

    /** AAC LC's AudioSpecificConfig (2 bytes) for [rate] and [channels]. */
    fun asc(rate: Int, channels: Int): ByteArray {
        val idx = RATES.indexOf(rate).takeIf { it >= 0 } ?: 3
        return byteArrayOf(((2 shl 3) or (idx shr 1)).toByte(), (((idx and 1) shl 7) or (channels shl 3)).toByte())
    }

    /** One channel's share in the left and the right ear. */
    private class Mix(val left: Double, val right: Double)

    private const val HALF = 0.707 // −3 dB
    private val L = Mix(1.0, 0.0)
    private val R = Mix(0.0, 1.0)
    private val C = Mix(HALF, HALF)
    private val LFE = Mix(0.0, 0.0)
    private val SL = Mix(HALF, 0.0)
    private val SR = Mix(0.0, HALF)
    private val BC = Mix(0.5, 0.5)

    /**
     * Where each channel goes, by how many there are, in Android's/FFmpeg's order: 3 = L R C, 4 = L R + back pair,
     * 5 = 5.0, 6 = 5.1, 7 = 6.1 (back centre, side pair), 8 = 7.1 (back pair, side pair). Centre and every surround
     * at −3 dB; the bass channel (LFE) is left out, as TVs do.
     */
    private fun layout(ch: Int): List<Mix> = when (ch) {
        1 -> listOf(Mix(1.0, 1.0))
        2 -> listOf(L, R)
        3 -> listOf(L, R, C)
        4 -> listOf(L, R, SL, SR)
        5 -> listOf(L, R, C, SL, SR)
        6 -> listOf(L, R, C, LFE, SL, SR)
        7 -> listOf(L, R, C, LFE, BC, SL, SR)
        else -> listOf(L, R, C, LFE, SL, SR, SL, SR) + List(ch - 8) { LFE }
    }

    /**
     * Interleaved 16-bit sound (little endian, as decoders give it) with [channels] channels to stereo shorts.
     * Every channel is kept except the bass channel (see [layout]).
     * [step] keeps every step-th sample (2 = 96 → 48 kHz, 4 = 192 → 48 kHz).
     */
    fun toStereo(pcm: ByteArray, channels: Int, step: Int = 1): ShortArray {
        val ch = channels.coerceAtLeast(1)
        val frames = pcm.size / (2 * ch)
        val st = step.coerceAtLeast(1)
        val out = ShortArray(((frames + st - 1) / st) * 2)
        val mix = layout(ch)
        // Turned down so the sum fits, but never below half: real sound is never at full level on every channel at
        // once, and what little goes over is clipped, not wrapped round.
        val gain = if (ch <= 2) 1.0 else maxOf(0.5, 1.0 / maxOf(mix.sumOf { it.left }, mix.sumOf { it.right }))
        fun s(frame: Int, c: Int): Int {
            val i = (frame * ch + c) * 2
            return ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xFF)).toShort().toInt()
        }
        fun clamp(v: Double): Short = v.coerceIn(-32768.0, 32767.0).toInt().toShort()
        var o = 0
        var f = 0
        while (f < frames) {
            if (ch <= 2) {
                out[o] = s(f, 0).toShort(); out[o + 1] = s(f, ch - 1).toShort()
            } else {
                var l = 0.0
                var r = 0.0
                for (c in 0 until ch) { val v = s(f, c); l += v * mix[c].left; r += v * mix[c].right }
                out[o] = clamp(l * gain); out[o + 1] = clamp(r * gain)
            }
            o += 2
            f += st
        }
        return out
    }

    /** Stereo shorts to the little-endian bytes an encoder takes. */
    fun bytes(stereo: ShortArray): ByteArray {
        val b = ByteArray(stereo.size * 2)
        for (i in stereo.indices) {
            b[2 * i] = stereo[i].toInt().toByte()
            b[2 * i + 1] = (stereo[i].toInt() shr 8).toByte()
        }
        return b
    }
}
