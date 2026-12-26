package io.github.patschgoo.anibox.player

import android.annotation.SuppressLint
import android.content.Context
import android.view.Surface
import dev.jdtech.mpv.MPVLib
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.debug.DebugLog
import java.io.File
import java.util.Locale

/** One audio or subtitle track as mpv lists it. */
data class Track(
    val id: Int,
    val type: String,
    val lang: String,
    val title: String,
    val codec: String,
    val selected: Boolean,
    val external: Boolean,
    val forced: Boolean,
    /** 0.73.0: a sound track's channels (2 = stereo, 6 = 5.1; 0 = unknown) and samples per second. */
    val channels: Int = 0,
    val sampleRate: Int = 0,
) {
    /**
     * Language and name only ("German · Full"), for the player's buttons. 0.73.0: a track without either
     * says its format ("Track 1 · AAC 2.0") instead of a bare "Track 1" (the user's report, 7 Dec).
     */
    val short: String
        get() = listOf(if (lang.isNotEmpty()) Languages.name(lang) else "", title).filter { it.isNotEmpty() }.distinct().joinToString(" · ")
            .ifEmpty { listOfNotNull(trackName(id), format.ifEmpty { null }).joinToString(" · ") }

    /** "AAC 2.0", "AC-3 5.1", "ASS"; "" when mpv didn't say. */
    val format: String
        get() = listOfNotNull(codecName(codec), MediaFormats.channels(channels).ifEmpty { null }).joinToString(" ")

    val label: String
        get() {
            val name = if (lang.isNotEmpty()) Languages.name(lang) else ""
            val parts = listOf(name, title).filter { it.isNotEmpty() }.distinct()
            val text = parts.joinToString(" · ").ifEmpty { trackName(id) }
            val extra = listOfNotNull(
                format.ifEmpty { null },
                if (external) io.github.patschgoo.anibox.ui.Txt.sOr(R.string.rvp_track_file, "file") else null,
                if (forced) io.github.patschgoo.anibox.ui.Txt.sOr(R.string.rvp_track_signs, "signs") else null,
            )
            return if (extra.isEmpty()) text else "$text (${extra.joinToString(", ")})"
        }
}

private fun trackName(id: Any?): String = io.github.patschgoo.anibox.ui.Txt.sOr(R.string.rvp_track, "Track %1\$s", id.toString())

/** mpv's codec names as people know them. */
private fun codecName(codec: String): String? = when (codec.lowercase(Locale.ROOT)) {
    "" -> null
    "subrip", "srt" -> "SRT"
    "ass", "ssa" -> "ASS"
    "webvtt" -> "WebVTT"
    "hdmv_pgs_subtitle", "pgssub" -> "PGS"
    "dvd_subtitle", "dvdsub" -> "VobSub"
    "mov_text" -> "MP4 text"
    "eac3" -> "E-AC-3"
    "ac3" -> "AC-3"
    "truehd" -> "TrueHD"
    else -> codec.uppercase(Locale.ROOT)
}

/** What the player shows: where it is, and whether it plays. */
data class MpvState(
    val position: Double = 0.0,
    val duration: Double = 0.0,
    val paused: Boolean = false,
    val buffering: Boolean = false,
    val eof: Boolean = false,
    val idle: Boolean = true,
    /** The address of the file mpv has open now ("" while none). */
    val path: String = "",
)

/**
 * libmpv (mpv + FFmpeg, from github.com/jarnedemeulemeester/libmpv-android, the build Findroid uses)
 * with options like mpv-android / Findroid: GPU output on Android's surface, hardware decoding by
 * MediaCodec when the phone has a decoder for the file (Hi10P/10-bit H.264 usually has none: mpv then
 * decodes in software by itself), Android's AudioTrack for sound.
 *
 * All calls go to one mpv instance; it's thread safe. Callbacks come on mpv's own thread.
 */
class MpvPlayer(context: Context, private val hardwareDecoding: Boolean, private val events: Events) {
    interface Events {
        fun fileLoaded()

        /** mpv gave up on the file; [code] is mpv's error number (MPV_ERROR_*, negative). */
        fun endFile(error: Boolean, code: Int)
    }

    /** mpv's last warnings and errors (newest last), for the error box. */
    private val problems = ArrayDeque<String>()

    private val mpv: MPVLib = MPVLib.create(context.applicationContext) ?: throw IllegalStateException("libmpv couldn't start")
    @Volatile var surfaceReady = false
        private set
    @Volatile private var destroyed = false

    init {
        prepareMpvFonts(context)
        SubLook.prepareFonts(context)
        val dir = File(context.filesDir, "mpv")
        val fonts = File(dir, "fonts")
        val opts = linkedMapOf(
            "config" to "yes",
            "config-dir" to dir.path,
            "sub-fonts-dir" to fonts.path,
            "osd-fonts-dir" to fonts.path,
            "vo" to "gpu",
            "gpu-context" to "android",
            "opengl-es" to "yes",
            "hwdec" to if (hardwareDecoding) "mediacodec,mediacodec-copy" else "no",
            "hwdec-codecs" to "h264,hevc,mpeg4,mpeg2video,vp8,vp9,av1",
            "ao" to "audiotrack,opensles",
            "audio-channels" to "auto-safe",
            "force-window" to "no",
            "idle" to "yes",
            "keep-open" to "yes",
            "input-default-bindings" to "no",
            "input-vo-keyboard" to "no",
            "osc" to "no",
            "load-scripts" to "no",
            "ytdl" to "no",
            "save-position-on-quit" to "no",
            "sub-auto" to "no",
            "audio-file-auto" to "no",
            "sub-scale-with-window" to "yes",
            "embeddedfonts" to "yes",
            "cache" to "yes",
            "demuxer-max-bytes" to "64MiB",
            "demuxer-max-back-bytes" to "32MiB",
            "network-timeout" to "60",
            "hr-seek" to "yes",
            "terminal" to "no",
        )
        for ((k, v) in opts) mpv.setOptionString(k, v)
        mpv.init()
        // Everything mpv says (level "v": which decoder, which picture output, what the network did) goes
        // into the debug log; warnings and errors are also kept for the error box.
        mpv.addLogObserver(object : MPVLib.LogObserver {
            override fun logMessage(prefix: String, level: Int, text: String) {
                val letter = when {
                    level <= MPVLib.MpvLogLevel.MPV_LOG_LEVEL_ERROR -> 'E'
                    level <= MPVLib.MpvLogLevel.MPV_LOG_LEVEL_WARN -> 'W'
                    level <= MPVLib.MpvLogLevel.MPV_LOG_LEVEL_INFO -> 'I'
                    else -> 'V'
                }
                DebugLog.mpv(letter, prefix, text)
                if (level <= MPVLib.MpvLogLevel.MPV_LOG_LEVEL_WARN) synchronized(problems) {
                    problems.addLast("[$prefix] ${text.trim()}")
                    while (problems.size > 6) problems.removeFirst()
                }
            }
        })
        mpv.requestLogMessages("v")
        mpv.addObserver(object : MPVLib.EventObserver {
            override fun event(eventId: Int) {
                if (eventId == MPVLib.MpvEvent.MPV_EVENT_FILE_LOADED) {
                    DebugLog.i("player", "mpv opened the file")
                    events.fileLoaded()
                }
            }

            override fun eventEndFile(reason: Int, error: Int) {
                DebugLog.i("player", "mpv ended the file: reason $reason, error $error (${errorName(error)})")
                if (reason == MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_ERROR) events.endFile(true, error)
            }
        })
        DebugLog.i("player", "mpv started: ${mpv.getPropertyString("mpv-version")}, hwdec=${opts["hwdec"]}, vo=${opts["vo"]}, ao=${opts["ao"]}")
    }

    /** mpv's last warnings and errors since [clearProblems]. */
    fun problems(): List<String> = synchronized(problems) { problems.toList() }

    fun clearProblems() = synchronized(problems) { problems.clear() }

    /**
     * After a file failed: the picture and sound outputs Findroid uses (gpu-next, AAudio first) and no
     * hardware decoding, tried once before giving up.
     */
    fun useSafeOutputs() {
        if (destroyed) return
        DebugLog.i("player", "Trying again with vo=gpu-next, ao=aaudio,audiotrack,opensles, hwdec=no")
        mpv.setPropertyString("hwdec", "no")
        mpv.setPropertyString("ao", "aaudio,audiotrack,opensles")
        if (surfaceReady) mpv.setPropertyString("vo", "gpu-next,gpu")
        vo = "gpu-next,gpu"
        safe = true
    }

    /** The safe outputs were for one episode: the next one starts with the usual ones (hardware decoding) again. */
    fun useNormalOutputs() {
        if (destroyed || !safe) return
        DebugLog.i("player", "Back to the usual outputs for this episode")
        mpv.setPropertyString("hwdec", if (hardwareDecoding) "mediacodec,mediacodec-copy" else "no")
        mpv.setPropertyString("ao", "audiotrack,opensles")
        if (surfaceReady) mpv.setPropertyString("vo", "gpu")
        vo = "gpu"
        safe = false
    }

    @Volatile private var safe = false

    /** The picture output given to mpv when a surface is there. */
    @Volatile private var vo = "gpu"

    // -- the picture ----------------------------------------------------------------------------------

    fun attach(surface: Surface) {
        if (destroyed) return
        mpv.attachSurface(surface)
        mpv.setOptionString("force-window", "yes")
        mpv.setPropertyString("vo", vo)
        surfaceReady = true
        DebugLog.i("player", "Picture surface ready (vo=$vo)")
    }

    fun surfaceSize(width: Int, height: Int) {
        if (!destroyed) mpv.setPropertyString("android-surface-size", "${width}x$height")
    }

    fun detach() {
        if (destroyed) return
        surfaceReady = false
        mpv.setPropertyString("vo", "null")
        mpv.setOptionString("force-window", "no")
        mpv.detachSurface()
    }

    // -- playing ----------------------------------------------------------------------------------------

    /** Anime4K shader paths (":"-separated, see [Upscale]) used by the next [load]; "" = none. */
    var shaders: String = ""

    /** The subtitle look (Settings → Player → Subtitle look, [SubLook]) used by the next [load]. */
    var look: SubLook = SubLook()

    /** The subtitle timing (seconds, + = later; library/Spoilers.kt [io.github.patschgoo.anibox.library.SubDelay]) used by the next [load]. */
    var subDelay: Double = 0.0

    /** Moves the subtitles now (and for the next [load]). */
    fun moveSubtitles(seconds: Double) {
        subDelay = seconds
        if (!destroyed) try { mpv.setPropertyString("sub-delay", String.format(Locale.ROOT, "%.3f", seconds)) } catch (_: Exception) {}
    }

    /**
     * 0.74.0: Even loudness (ffmpeg's dynamic normalizer, the PC's player.LOUDNESS_AF, like CastApp's Leveler) and
     * Dolby/DTS passthrough (the sound goes to the TV or amplifier untouched over HDMI, like CastApp TV). Set
     * before [load]; a filter this mpv doesn't have is left out (mpv refuses it and the sound stays as it is).
     */
    fun soundOptions(evenLoudness: Boolean, passthrough: Boolean) {
        if (destroyed) return
        try { mpv.setPropertyString("af", if (evenLoudness) LOUDNESS_AF else "") } catch (e: Throwable) { DebugLog.w("player", "Even loudness not available: ${e.message}") }
        try { mpv.setPropertyString("audio-spdif", if (passthrough) PASSTHROUGH else "") } catch (e: Throwable) { DebugLog.w("player", "Passthrough not available: ${e.message}") }
        DebugLog.i("player", "Sound: even loudness ${if (evenLoudness) "on" else "off"}, passthrough ${if (passthrough) PASSTHROUGH else "off"}")
    }

    /** Opens [url] at [start] seconds with [subs] (external subtitle addresses) and the language choice. */
    fun load(url: String, start: Double, subs: List<String>, title: String, choice: TrackChoice) {
        if (destroyed) return
        mpv.setPropertyString("alang", choice.alang)
        mpv.setPropertyString("slang", choice.slang)
        mpv.setPropertyString("sid", choice.sid)
        mpv.setPropertyString("aid", "auto")
        mpv.setPropertyString("subs-fallback", choice.subsFallback)
        mpv.command(arrayOf("change-list", "sub-files", "clr", ""))
        for (s in subs) mpv.command(arrayOf("change-list", "sub-files", "append", s))
        mpv.setPropertyString("start", if (start > 0) String.format(Locale.ROOT, "%.1f", start) else "none")
        mpv.setPropertyString("force-media-title", title)
        mpv.setPropertyString("loop-file", "no")
        mpv.setPropertyString("glsl-shaders", shaders)
        try { mpv.setPropertyString("sub-delay", String.format(Locale.ROOT, "%.3f", subDelay)) } catch (_: Exception) {}
        for ((k, v) in look.mpvProperties()) {
            try { mpv.setPropertyString(k, v) } catch (_: Exception) {}  // an mpv without the option: keep going
        }
        mpv.setPropertyBoolean("pause", false)
        mpv.command(arrayOf("loadfile", url, "replace"))
    }

    /** A clip of a channel's break (or its off-air loop): no subtitles, from [start], [loop] for ever. */
    fun loadClip(path: String, start: Double, loop: Boolean, title: String) {
        if (destroyed) return
        mpv.setPropertyString("glsl-shaders", "")
        mpv.command(arrayOf("change-list", "sub-files", "clr", ""))
        mpv.setPropertyString("sid", "no")
        mpv.setPropertyString("aid", "auto")
        mpv.setPropertyString("start", if (start > 0.5) String.format(Locale.ROOT, "%.1f", start) else "none")
        mpv.setPropertyString("loop-file", if (loop) "inf" else "no")
        mpv.setPropertyString("force-media-title", title)
        mpv.setPropertyBoolean("pause", false)
        mpv.command(arrayOf("loadfile", path, "replace"))
    }

    /** A channel's 4:3 look: the picture cut to 4:3 in the middle (or back to whole). True once it's set for this file. */
    fun crop43(on: Boolean): Boolean {
        if (destroyed) return false
        if (!on) { mpv.setPropertyString("video-crop", ""); return true }
        val w = mpv.getPropertyInt("video-params/w") ?: return false
        val h = mpv.getPropertyInt("video-params/h") ?: return false
        if (w <= 0 || h <= 0) return false
        val cw = (minOf(w.toDouble(), h * 4.0 / 3.0).toInt() / 2) * 2
        mpv.setPropertyString("video-crop", if (cw < w) "${cw}x$h+${(w - cw) / 2}+0" else "")
        return true
    }

    /** Adds a subtitle file to what's playing and shows it. */
    fun addSub(path: String) {
        if (!destroyed) mpv.command(arrayOf("sub-add", path, "select"))
    }

    fun stop() {
        if (!destroyed) mpv.command(arrayOf("stop"))
    }

    fun setPaused(paused: Boolean) {
        if (!destroyed) mpv.setPropertyBoolean("pause", paused)
    }

    fun seekTo(seconds: Double) {
        if (!destroyed) mpv.command(arrayOf("seek", String.format(Locale.ROOT, "%.2f", maxOf(0.0, seconds)), "absolute"))
    }

    /** 0.75.0: a quick jump to the key frame nearest [seconds] (hold to rewind/fast-forward: the picture follows). */
    fun seekFast(seconds: Double) {
        if (!destroyed) mpv.command(arrayOf("seek", String.format(Locale.ROOT, "%.2f", maxOf(0.0, seconds)), "absolute+keyframes"))
    }

    fun seekBy(seconds: Double) {
        if (!destroyed) mpv.command(arrayOf("seek", String.format(Locale.ROOT, "%.2f", seconds), "relative"))
    }

    fun setAudio(id: Int) {
        if (!destroyed) mpv.setPropertyString("aid", id.toString())
    }

    /** A subtitle track, or null = off. */
    fun setSub(id: Int?) {
        if (!destroyed) mpv.setPropertyString("sid", id?.toString() ?: "no")
    }

    /** The second subtitle line at the top (mpv's secondary-sid), or null = none. */
    fun setSecondSub(id: Int?) {
        if (!destroyed) mpv.setPropertyString("secondary-sid", id?.toString() ?: "no")
    }

    fun state(): MpvState {
        if (destroyed) return MpvState()
        return MpvState(
            position = mpv.getPropertyDouble("time-pos") ?: 0.0,
            duration = mpv.getPropertyDouble("duration") ?: 0.0,
            paused = mpv.getPropertyBoolean("pause") ?: false,
            buffering = (mpv.getPropertyBoolean("paused-for-cache") ?: false) || (mpv.getPropertyBoolean("seeking") ?: false),
            eof = mpv.getPropertyBoolean("eof-reached") ?: false,
            idle = mpv.getPropertyBoolean("idle-active") ?: true,
            path = mpv.getPropertyString("path") ?: "",
        )
    }

    fun tracks(): List<Track> {
        if (destroyed) return emptyList()
        val n = mpv.getPropertyInt("track-list/count") ?: 0
        val out = ArrayList<Track>()
        for (i in 0 until n) {
            val type = mpv.getPropertyString("track-list/$i/type") ?: continue
            if (type != "audio" && type != "sub") continue
            out += Track(
                id = mpv.getPropertyInt("track-list/$i/id") ?: continue,
                type = type,
                lang = mpv.getPropertyString("track-list/$i/lang") ?: "",
                title = mpv.getPropertyString("track-list/$i/title") ?: "",
                codec = mpv.getPropertyString("track-list/$i/codec") ?: "",
                selected = mpv.getPropertyBoolean("track-list/$i/selected") ?: false,
                external = mpv.getPropertyBoolean("track-list/$i/external") ?: false,
                forced = mpv.getPropertyBoolean("track-list/$i/forced") ?: false,
                channels = if (type == "audio") mpv.getPropertyInt("track-list/$i/demux-channel-count") ?: 0 else 0,
                sampleRate = if (type == "audio") mpv.getPropertyInt("track-list/$i/demux-samplerate") ?: 0 else 0,
            )
        }
        return out
    }

    companion object {
        /** The same filter as the PC's player.LOUDNESS_AF. */
        const val LOUDNESS_AF = "lavfi=[dynaudnorm=f=250:g=15:p=0.9:m=8:s=12]"
        /** Formats sent untouched over HDMI when passthrough is on (TrueHD/DTS-HD need more than AudioTrack gives). */
        const val PASSTHROUGH = "ac3,eac3,dts"
        /** mpv's error numbers in words (for the log and the error box). */
        fun errorName(code: Int): String = when (code) {
            0 -> "none"
            MPVLib.MpvError.MPV_ERROR_LOADING_FAILED -> "loading failed"
            MPVLib.MpvError.MPV_ERROR_AO_INIT_FAILED -> "sound output failed"
            MPVLib.MpvError.MPV_ERROR_VO_INIT_FAILED -> "picture output failed"
            MPVLib.MpvError.MPV_ERROR_NOTHING_TO_PLAY -> "nothing to play"
            MPVLib.MpvError.MPV_ERROR_UNKNOWN_FORMAT -> "unknown format"
            MPVLib.MpvError.MPV_ERROR_UNSUPPORTED -> "unsupported"
            MPVLib.MpvError.MPV_ERROR_GENERIC -> "generic"
            else -> "code $code"
        }
    }

    /** The numbers for "Playback info" (and the debug report while playing); empty while nothing plays. */
    fun stats(): PlaybackStats {
        if (destroyed) return PlaybackStats()
        return PlaybackStats(
            codec = mpv.getPropertyString("video-codec") ?: mpv.getPropertyString("video-format") ?: "",
            decoder = mpv.getPropertyString("hwdec-current") ?: "",
            width = mpv.getPropertyInt("video-params/w") ?: mpv.getPropertyInt("width") ?: 0,
            height = mpv.getPropertyInt("video-params/h") ?: mpv.getPropertyInt("height") ?: 0,
            fps = mpv.getPropertyDouble("container-fps") ?: 0.0,
            shownFps = mpv.getPropertyDouble("estimated-vf-fps") ?: 0.0,
            dropped = mpv.getPropertyInt("frame-drop-count") ?: 0,
            decoderDropped = mpv.getPropertyInt("decoder-frame-drop-count") ?: 0,
            cacheSpeed = mpv.getPropertyInt("cache-speed")?.toLong(),
            cacheSeconds = mpv.getPropertyDouble("demuxer-cache-duration"),
            waiting = mpv.getPropertyBoolean("paused-for-cache") ?: false,
            paused = mpv.getPropertyBoolean("pause") ?: false,
            audioCodec = mpv.getPropertyString("audio-codec-name") ?: "",
            channels = mpv.getPropertyInt("audio-params/channel-count") ?: 0,
            sampleRate = mpv.getPropertyInt("audio-params/samplerate") ?: 0,
            container = mpv.getPropertyString("file-format") ?: "",
            fileSize = mpv.getPropertyString("file-size")?.toLongOrNull() ?: 0L,
            videoBitrate = mpv.getPropertyString("video-bitrate")?.toDoubleOrNull()?.toLong() ?: 0L,
            audioBitrate = mpv.getPropertyString("audio-bitrate")?.toDoubleOrNull()?.toLong() ?: 0L,
            pixelFormat = mpv.getPropertyString("video-params/pixelformat") ?: "",
        )
    }

    /** Which decoder mpv uses now ("mediacodec", "mediacodec-copy" or "no" = software), for the info line. */
    fun decoder(): String = if (destroyed) "" else mpv.getPropertyString("hwdec-current") ?: ""

    /** The video's frames per second (0 when unknown), for matching the TV's refresh rate. */
    fun fps(): Double = if (destroyed) 0.0 else mpv.getPropertyDouble("container-fps") ?: 0.0

    fun destroy() {
        if (destroyed) return
        destroyed = true
        try {
            mpv.destroy()
        } catch (_: Exception) {
        }
    }
}

/** A font for plain subtitles (SRT) and styled ones without their own fonts: Inter (OFL), from the app's fonts. */
@SuppressLint("ResourceType") // a font resource is a plain file, readable like a raw one
internal fun prepareMpvFonts(context: Context) {
    val dir = File(context.filesDir, "mpv").apply { mkdirs() }
    val fonts = File(dir, "fonts").apply { mkdirs() }
    for (target in listOf(File(dir, "subfont.ttf"), File(fonts, "Inter-Regular.ttf"))) {
        if (target.isFile) continue
        try {
            context.resources.openRawResource(R.font.inter_regular).use { input -> target.outputStream().use { input.copyTo(it) } }
        } catch (_: Exception) {
        }
    }
    File(dir, "mpv.conf").takeIf { !it.exists() }?.writeText("# AniBox sets its options itself.\n")
}
