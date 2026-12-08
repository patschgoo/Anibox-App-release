package io.github.patschgoo.anibox.cast.own

import io.github.patschgoo.anibox.castkit.discovery.CastDevice
import io.github.patschgoo.anibox.castkit.service.PlaybackChecks

/** The pure part of AniBox's own casting (JVM tests in OwnRulesTest). */
object OwnRules {
    /** How an episode reaches the Chromecast. */
    enum class Way {
        /** The file as it is, with seeking on the TV (MP4/WebM with H.264 and AAC/MP3). */
        DIRECT,

        /** Converted on this device into fragmented MP4: the picture copied where it can be, the sound as AAC. */
        CONVERT,
    }

    /** What the file holds (MediaExtractor). Mimes like "video/avc", "audio/ac3"; null = none or unknown. */
    data class Probe(
        val video: String?,
        val audio: String?,
        val width: Int = 0,
        val height: Int = 0,
        /** H.264 High 10 (Hi10P) or another 10-bit picture: no Chromecast plays it. */
        val tenBit: Boolean = false,
        val durationMs: Long = 0,
    )

    private val DIRECT_ENDINGS = setOf("mp4", "m4v")
    private val DIRECT_AUDIO = setOf("audio/mp4a-latm", "audio/mpeg")

    /**
     * [DIRECT] only for an MP4 with an 8-bit H.264 picture up to 1080p and AAC/MP3 sound (every Chromecast plays it)
     * when nothing has to change on the way (no burned-in subtitles, no even loudness). Everything else is
     * converted: MKV, TV recordings (.ts, their sound always made fresh), AC-3/DTS sound, HEVC, 4K.
     */
    fun way(fileName: String, p: Probe?, burn: Boolean, evenLoudness: Boolean): Way {
        if (p == null || burn || evenLoudness) return Way.CONVERT
        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (ext !in DIRECT_ENDINGS) return Way.CONVERT
        if (p.video != "video/avc" || p.tenBit || p.height > 1088) return Way.CONVERT
        if (p.audio != null && p.audio !in DIRECT_AUDIO) return Way.CONVERT
        return Way.DIRECT
    }

    /** The sound is made fresh, never copied (TV recordings: CastApp 4.10's fix for the silent .ts on a Chromecast). */
    fun freshSound(fileName: String, mime: String): Boolean = PlaybackChecks.freshSound(mime, fileName, fileName)

    /** Where the episode is, in ms: a converted stream's clock starts at [streamStartMs]. */
    fun position(way: Way, streamStartMs: Long, tvMs: Long): Long = if (way == Way.CONVERT) streamStartMs + tvMs else tvMs

    /** A Chromecast that says "finished" this early (ms before the end) only lost the stream. */
    const val EARLY_END_MS = 60_000L

    /** Whether a FINISHED from the TV is the real end (else the stream broke: go on from there). */
    fun reallyEnded(positionMs: Long, durationMs: Long): Boolean =
        durationMs <= 0 || positionMs <= 0 || durationMs - positionMs <= EARLY_END_MS

    /**
     * Cues as the TV needs them: moved by the show's timing [offsetMs] (positive = later) and to a converted
     * stream whose clock starts at [streamStartMs] (CastApp's SubtitleTracks.timed).
     */
    fun timed(cues: List<io.github.patschgoo.anibox.castkit.subtitles.Cue>, streamStartMs: Long, offsetMs: Long) =
        io.github.patschgoo.anibox.castkit.subtitles.CueBuilder.shift(cues, (streamStartMs - offsetMs) / 1000.0)

    /** The sound track to play: the first in a wanted language ([want], two letters, first first), else 0. */
    fun pickAudio(trackLangs: List<String>, want: List<String>): Int {
        for (w in want) {
            val i = trackLangs.indexOf(w)
            if (i >= 0) return i
        }
        return 0
    }

    /** TVs by name, the same each time the list grows. */
    fun sorted(list: List<CastDevice>): List<CastDevice> = list.sortedWith(compareBy({ it.name.lowercase() }, { it.id }))

    /** Subtitle timing as castkit wants it: AniBox keeps seconds (positive = later), castkit ms. */
    fun offsetMs(seconds: Double?): Long = Math.round((seconds ?: 0.0) * 1000.0)

    /** 0.76.0: holding back/forward on a converted stream: it loads again once, this long after the last press. */
    const val SEEK_QUIET_MS = 600L

    /** 0.76.0: a jump adds to a jump still waiting ([pendingMs], -1 = none), not to the TV's older position. */
    fun seekBase(pendingMs: Long, positionMs: Long): Long = if (pendingMs >= 0) pendingMs else positionMs

    /** Where a seek may go: not before the start, and at least 2 s before the end (when the length is known). */
    fun clampSeek(ms: Long, durationMs: Long): Long =
        if (durationMs > 0) ms.coerceIn(0, (durationMs - 2_000).coerceAtLeast(0)) else ms.coerceAtLeast(0)

    /**
     * 0.76.0: an end or error from the TV counts only for the load it came with ([eventLoad], the session's load
     * number when it arrived) and only once: a Chromecast says FINISHED in a push and again in the next GET_STATUS.
     */
    fun endCounts(eventLoad: Int, currentLoad: Int, handled: Boolean): Boolean = eventLoad == currentLoad && !handled

    /** 0.76.0: after the TV was lost, how long to try to join it again. */
    const val RECONNECT_MS = 120_000L

    /** 0.76.0: loads refused in a row before the cast ends (a TV that refuses everything, a connection gone). */
    const val MAX_LOAD_FAILURES = 3

    /** Styled subtitles (ASS/SSA) and every track inside the file are burned into the picture when [burnOn]. */
    fun burns(burnOn: Boolean, sidecarName: String?, embedded: Boolean): Boolean = burnOn && (embedded ||
        sidecarName?.substringAfterLast('.', "")?.lowercase() in setOf("ass", "ssa"))
}
