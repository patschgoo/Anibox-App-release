package io.github.patschgoo.anibox.live

/**
 * Sound for the live tuner that can't go as it is: which track to take, and the plain arithmetic of turning
 * decoded sound into AAC stereo (no Android classes here, so the JVM tests can check it).
 */
object Sound {
    /** Kinds of sound the tuner converts to AAC instead of dropping them (Android's MIME names). */
    val CONVERTIBLE = setOf("audio/vnd.dts", "audio/vnd.dts.hd", "audio/true-hd", "audio/flac", "audio/opus", "audio/vorbis", "audio/raw")

    /** One sound track in a file: [index] = the reader's track number. */
    data class Track(val index: Int, val mime: String, val lang: String)

    /**
     * The sound to send: in the first wanted language a track that goes as it is, else one in that language to
     * convert; without any, the first that goes as it is, else the first to convert. Second: true = convert.
     */
    fun pick(tracks: List<Track>, langs: List<String>, canConvert: (String) -> Boolean,
             same: (String, String) -> Boolean): Pair<Track, Boolean>? {
        fun passes(t: Track) = Codec.ofMime(t.mime)?.let { !it.video } == true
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

    /** The rate the AAC goes out at: 96/88.2 kHz are halved (TVs and Android's encoder want ≤ 48 kHz). */
    fun outRate(rate: Int): Int = when {
        rate > 48000 -> rate / 2
        rate in RATES -> rate
        else -> 48000
    }

    /** AAC LC's AudioSpecificConfig (2 bytes) for [rate] and [channels]. */
    fun asc(rate: Int, channels: Int): ByteArray {
        val idx = RATES.indexOf(rate).takeIf { it >= 0 } ?: 3
        return byteArrayOf(((2 shl 3) or (idx shr 1)).toByte(), (((idx and 1) shl 7) or (channels shl 3)).toByte())
    }

    /**
     * Interleaved 16-bit sound (little endian, as decoders give it) with [channels] channels to stereo shorts.
     * 5.1 and more in Android's/FFmpeg's order (front left, front right, centre, LFE, back/side left, back/side right)
     * keep centre and surround at −3 dB; LFE is left out. [halve] drops every second frame (96 → 48 kHz).
     */
    fun toStereo(pcm: ByteArray, channels: Int, halve: Boolean = false): ShortArray {
        val ch = channels.coerceAtLeast(1)
        val frames = pcm.size / (2 * ch)
        val step = if (halve) 2 else 1
        val out = ShortArray(((frames + step - 1) / step) * 2)
        fun s(frame: Int, c: Int): Int {
            val i = (frame * ch + c) * 2
            return ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xFF)).toShort().toInt()
        }
        fun clamp(v: Double): Short = v.coerceIn(-32768.0, 32767.0).toInt().toShort()
        var o = 0
        var f = 0
        while (f < frames) {
            when {
                ch == 1 -> { val m = s(f, 0).toShort(); out[o] = m; out[o + 1] = m }
                ch == 2 -> { out[o] = s(f, 0).toShort(); out[o + 1] = s(f, 1).toShort() }
                ch < 6 -> { // 3 or 4 channels: L R C (S): centre into both, the rest left out
                    val c = s(f, 2) * 0.707
                    out[o] = clamp((s(f, 0) + c) * 0.7); out[o + 1] = clamp((s(f, 1) + c) * 0.7)
                }
                else -> {
                    val c = s(f, 2) * 0.707
                    out[o] = clamp((s(f, 0) + c + s(f, 4) * 0.707) * 0.5)
                    out[o + 1] = clamp((s(f, 1) + c + s(f, 5) * 0.707) * 0.5)
                }
            }
            o += 2
            f += step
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
