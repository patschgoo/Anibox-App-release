package io.github.patschgoo.anibox.cast.own

import io.github.patschgoo.anibox.castkit.discovery.CastDevice
import io.github.patschgoo.anibox.castkit.discovery.DeviceKind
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

    /** 0.77.0: which kind of TV (each plays different files and shows subtitles differently). */
    enum class Tv {
        /** Google Cast (Chromecast, Google TV, TVs with Chromecast built in, the Shield's own receiver). */
        CHROMECAST,

        /** CastApp TV (DLNA, but it plays nearly every file and shows subtitle files and their look). */
        CASTAPP_TV,

        /** A smart TV through DLNA (Samsung, LG, Sony, Philips, Kodi...). */
        DLNA,

        /** Roku: plays a link, can't jump to a position, no subtitle files. */
        ROKU,

        /** Apple TV and TVs with AirPlay: MP4/MOV only, no subtitle files. */
        AIRPLAY,
    }

    fun tvOf(d: CastDevice): Tv = when (d.kind) {
        DeviceKind.CAST -> Tv.CHROMECAST
        DeviceKind.DLNA -> if (d.isCastAppTv) Tv.CASTAPP_TV else Tv.DLNA
        DeviceKind.ROKU -> Tv.ROKU
        DeviceKind.AIRPLAY -> Tv.AIRPLAY
    }

    /** Endings a DLNA smart TV is sent as they are (the TV says no to the rest: then they are converted). */
    private val DLNA_ENDINGS = setOf("mp4", "m4v", "mkv", "avi", "ts", "m2ts", "mts", "mov", "webm", "mpg", "mpeg", "wmv")
    private val DLNA_VIDEO = setOf("video/avc", "video/hevc", "video/mpeg2", "video/mp4v-es", "video/x-vnd.on2.vp9")
    private val AIRPLAY_ENDINGS = setOf("mp4", "m4v", "mov")
    private val AIRPLAY_VIDEO = setOf("video/avc", "video/hevc")
    private val AIRPLAY_AUDIO = setOf("audio/mp4a-latm", "audio/mpeg", "audio/ac3", "audio/eac3")

    /**
     * 0.77.0: the way for each kind of TV. CastApp TV plays nearly everything itself (not Hi10P: no box decodes it)
     * and levels the sound itself; DLNA TVs get common files as they are; Roku is always converted (it can't jump,
     * so a resume point or a jump starts a new conversion there); AirPlay like a Chromecast but with HEVC and Dolby.
     */
    fun way(fileName: String, p: Probe?, burn: Boolean, evenLoudness: Boolean, tv: Tv): Way {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return when (tv) {
            Tv.CHROMECAST -> way(fileName, p, burn, evenLoudness)
            Tv.CASTAPP_TV -> if (burn || p?.tenBit == true) Way.CONVERT else Way.DIRECT
            Tv.DLNA -> when {
                burn || evenLoudness || p?.tenBit == true || ext !in DLNA_ENDINGS -> Way.CONVERT
                p?.video != null && p.video !in DLNA_VIDEO -> Way.CONVERT
                else -> Way.DIRECT
            }
            Tv.ROKU -> Way.CONVERT
            Tv.AIRPLAY -> when {
                p == null || burn || evenLoudness || p.tenBit || ext !in AIRPLAY_ENDINGS -> Way.CONVERT
                p.video !in AIRPLAY_VIDEO || p.height > 2200 -> Way.CONVERT
                p.audio != null && p.audio !in AIRPLAY_AUDIO -> Way.CONVERT
                else -> Way.DIRECT
            }
        }
    }

    /** 0.77.0: TVs that show a subtitle file next to the video (WebVTT on Google Cast, SRT on DLNA/CastApp TV). */
    fun showsSubtitleFiles(tv: Tv): Boolean = tv == Tv.CHROMECAST || tv == Tv.CASTAPP_TV || tv == Tv.DLNA

    /** 0.77.0: Roku can't jump to a position: a jump (or a resume point) starts a new conversion there. */
    fun canSeek(tv: Tv): Boolean = tv != Tv.ROKU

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

    /**
     * 0.77.0: a TV that answers in several ways (Chromecast built in, DLNA, Roku, AirPlay) is listed once, the best
     * way first: Google Cast, DLNA, Roku, AirPlay (as in CastApp). CastApp TV is always listed (it's its own app).
     */
    fun listed(found: List<CastDevice>): List<CastDevice> {
        val rank = mapOf(DeviceKind.CAST to 0, DeviceKind.DLNA to 1, DeviceKind.ROKU to 2, DeviceKind.AIRPLAY to 3)
        val best = found.filter { !it.isCastAppTv }.groupBy { it.host }.mapValues { (_, l) -> l.minOf { rank.getValue(it.kind) } }
        return sorted(found.filter { it.isCastAppTv || rank.getValue(it.kind) <= (best[it.host] ?: Int.MAX_VALUE) })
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

    /** 0.77.0: the same per kind of TV: Roku and AirPlay show no subtitle files, so any subtitle is burned in there. */
    fun burns(burnOn: Boolean, sidecarName: String?, embedded: Boolean, tv: Tv): Boolean = when {
        // CastApp TV shows styled (ASS) subtitles itself
        tv == Tv.CASTAPP_TV -> false
        !showsSubtitleFiles(tv) -> sidecarName != null || embedded
        else -> burns(burnOn, sidecarName, embedded)
    }
}
