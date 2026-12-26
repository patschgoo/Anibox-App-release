package io.github.patschgoo.anibox.live

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.system.Os
import android.system.OsConstants
import dev.jdtech.mpv.MPVLib
import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.player.prepareMpvFonts
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

/** How the burn-in test is going, for the Settings card. */
data class BurnInProgress(
    /** Seconds of the episode done, and the speed so far (1.0 = real time). */
    val done: Double = 0.0,
    val goal: Double = 0.0,
    val speed: Double = 0.0,
)

/** What the burn-in test found. */
data class BurnInResult(
    val episode: String,
    /** Seconds of the episode that went through the encoder, and how long that took. */
    val done: Double,
    val took: Double,
    val speed: Double,
    val frames: Long,
    val width: Int,
    val height: Int,
    val fps: Double,
    /** mpv's decoder ("mediacodec", "mediacodec-copy" or "no" = software). */
    val decoder: String,
    val encoder: String,
    /** The subtitle track drawn ("ASS · German"), or "" when the episode had none. */
    val subtitle: String,
    val dropped: Long,
    /** Share of all cores AniBox used (0–100), and the hottest temperature it could read (°C, null = none readable). */
    val cpu: Int,
    val hottest: Int?,
    val sample: String,
    val error: String = "",
    /** A run at normal speed with the sound and the stream for Plex made at the same time (false: an older, flat-out run). */
    val paced: Boolean = false,
    /** What happened to the sound ("ac3 → AAC stereo", "AAC as it is"), and how many seconds it ended up behind. */
    val sound: String = "",
    val soundLate: Double = 0.0,
    /** Megabytes of stream put together for Plex during the run. */
    val muxMb: Int = 0,
) {
    val verdict: BurnInVerdict get() = BurnIn.verdict(this)

    /** One line for the debug log (no file names). */
    fun logLine(): String = String.format(
        Locale.ROOT,
        "burn-in: %.2fx (%.0f s in %.0f s), %dx%d @ %.3f fps, decoder %s, encoder %s, subs %s, dropped %d, cpu %d%%, hottest %s, %s%s",
        speed, done, took, width, height, fps, decoder.ifEmpty { "?" }, encoder, subtitle.ifEmpty { "none" }, dropped, cpu,
        hottest?.let { "$it C" } ?: "unknown", verdict.name, if (error.isNotEmpty()) ", error: $error" else "",
    ) + if (paced) String.format(Locale.ROOT, ", at normal speed, sound %s (%.1f s late), stream %d MB, cpu is AniBox only", sound.ifEmpty { "none" }, soundLate, muxMb) else ""
}

enum class BurnInVerdict { FAST, BORDERLINE, SLOW, NO_SUBS, FAILED }

/**
 * The Shield test for "subtitles in the picture" in Plex Live TV: mpv (the same player AniBox plays with, so the
 * subtitles look the same) draws the episode with its subtitles straight into the device's hardware H.264 encoder,
 * at normal speed, the way a channel would run. At the same time the episode's sound is read and turned into AAC and
 * both go into a transport stream (thrown away), as the tuner would send it. It measures whether the device keeps
 * up over the whole run: the picture's speed (1.0 = real time), frames left out, how far the sound fell behind.
 * The first minute is kept as a small MP4 in the app's own storage so the look can be checked. Reads the episode
 * only; writes nothing on the drives or to Plex.
 */
class BurnIn(
    private val context: Context,
    private val file: File,
    private val name: String,
    private val subLangs: String,
    private val audioLangs: List<String> = emptyList(),
    private val goal: Double = GOAL_SECONDS,
    private val progress: (BurnInProgress) -> Unit,
) {
    @Volatile private var stopped = false

    fun stop() {
        stopped = true
    }

    /** Runs the test on the calling thread (a few minutes) and returns what it found. */
    fun run(): BurnInResult {
        val sampleFile = sampleFile(context).apply { delete() }
        val (srcW, srcH, srcFps) = sourceSize(file.path)
        val (w, h) = fitSize(srcW, srcH)
        var fps = srcFps ?: 23.976
        var encoder: MediaCodec? = null
        var surface: android.view.Surface? = null
        var mpv: MPVLib? = null
        var drain: Drain? = null
        var drainThread: Thread? = null
        val side = Side()
        var sideThread: Thread? = null
        var encoderName = ""
        var cpu0: Long? = null
        // The clock starts with the first picture: opening the file isn't part of keeping up.
        var started = 0L
        var error = ""
        var subtitle = ""
        var decoder = ""
        var dropped = 0L
        var done = 0.0
        var first = 0.0
        var hottest: Int? = null
        var result: BurnInResult? = null
        try {
            val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            encoder = enc
            encoderName = enc.name
            enc.configure(encoderFormat(enc, w, h, fps), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val sf = enc.createInputSurface()
            surface = sf
            enc.start()

            prepareMpvFonts(context)
            val dir = File(context.filesDir, "mpv")
            val m = MPVLib.create(context.applicationContext) ?: throw IllegalStateException("libmpv couldn't start")
            mpv = m
            val opts = linkedMapOf(
                "config" to "yes", "config-dir" to dir.path,
                "sub-fonts-dir" to File(dir, "fonts").path, "osd-fonts-dir" to File(dir, "fonts").path,
                "vo" to "gpu", "gpu-context" to "android", "opengl-es" to "yes",
                "hwdec" to "mediacodec,mediacodec-copy", "hwdec-codecs" to "h264,hevc,mpeg4,mpeg2video,vp8,vp9,av1",
                // No sound from mpv and no "untimed": the picture runs by the clock, at normal speed, and no frame
                // is left out to catch up, so a device that's too slow falls behind where it can be measured.
                "audio" to "no", "framedrop" to "no",
                "idle" to "yes", "keep-open" to "yes", "force-window" to "yes",
                "input-default-bindings" to "no", "input-vo-keyboard" to "no", "osc" to "no", "load-scripts" to "no",
                "ytdl" to "no", "terminal" to "no", "sub-auto" to "fuzzy", "embeddedfonts" to "yes",
                "slang" to subLangs, "sid" to "auto", "subs-fallback" to "yes", "sub-visibility" to "yes",
            )
            for ((k, v) in opts) m.setOptionString(k, v)
            m.init()
            m.addLogObserver(object : MPVLib.LogObserver {
                override fun logMessage(prefix: String, level: Int, text: String) {
                    if (level <= MPVLib.MpvLogLevel.MPV_LOG_LEVEL_WARN) DebugLog.mpv('W', "burnin/$prefix", text)
                }
            })
            m.requestLogMessages("warn")
            m.attachSurface(sf)
            m.setPropertyString("android-surface-size", "${w}x$h")

            val d = Drain(enc, sampleFile, { fps }, side)
            drain = d
            drainThread = Thread(d, "burnin-encoder").apply { start() }
            val opened = System.nanoTime()
            m.command(arrayOf("loadfile", file.path, "replace"))
            var loaded = false
            while (!stopped) {
                Thread.sleep(500)
                val waited = (System.nanoTime() - opened) / 1e9
                if (d.failure != null) { error = "encoder: ${d.failure}"; break }
                val pos = m.getPropertyDouble("time-pos")
                if (!loaded && pos != null) {
                    loaded = true
                    first = pos
                    started = System.nanoTime()
                    cpu0 = cpuTicks()
                    m.getPropertyDouble("container-fps")?.takeIf { it in 5.0..121.0 }?.let { fps = it }
                    if (m.getPropertyString("sid").let { it == null || it == "no" }) m.setPropertyString("sid", "1")
                    // From here on the sound is read and converted and the stream put together, like the tuner does.
                    sideThread = Thread(side, "burnin-sound").apply { start() }
                }
                if (pos != null) done = pos - first
                val elapsed = if (started != 0L) (System.nanoTime() - started) / 1e9 else 0.0
                hottest = maxOfNullable(hottest, hottestTemp())
                progress(BurnInProgress(done, goal, if (elapsed > 1) done / elapsed else 0.0))
                val idle = m.getPropertyBoolean("idle-active") ?: false
                val eof = m.getPropertyBoolean("eof-reached") ?: false
                if (!loaded && idle && waited > 3) { error = "mpv couldn't open the episode"; break }
                if (loaded && (eof || done >= goal)) break
                if (waited > MAX_WALL_SECONDS) break
                if (!loaded && waited > 60) { error = "the episode didn't start within a minute"; break }
            }
            subtitle = selectedSub(m)
            decoder = m.getPropertyString("hwdec-current").orEmpty()
            dropped = (m.getPropertyInt("frame-drop-count") ?: 0).toLong() + (m.getPropertyInt("decoder-frame-drop-count") ?: 0)
        } catch (e: Exception) {
            error = e.javaClass.simpleName + (e.message?.let { ": $it" } ?: "")
        } finally {
            // Whatever failed on the way (also before mpv started): the encoder, its surface and mpv are given back.
            val took = if (started != 0L) (System.nanoTime() - started) / 1e9 else 0.0
            val cpu = cpuShare(cpu0, cpuTicks(), took)
            side.end(took)
            try { sideThread?.join(3000) } catch (_: Exception) {}
            mpv?.let { m ->
                try { m.command(arrayOf("stop")) } catch (_: Exception) {}
                try { m.setPropertyString("vo", "null"); m.detachSurface() } catch (_: Exception) {}
                try { m.destroy() } catch (_: Exception) {}
            }
            try { if (drainThread != null) encoder?.signalEndOfInputStream() } catch (_: Exception) {}
            try { drainThread?.join(5000) } catch (_: Exception) {}
            drain?.finish()
            try { encoder?.stop() } catch (_: Exception) {}
            try { encoder?.release() } catch (_: Exception) {}
            try { surface?.release() } catch (_: Exception) {}
            if (error.isEmpty() && side.failure != null && side.sound.isEmpty()) DebugLog.i("burnin", "sound side: ${side.failure}")
            result = BurnInResult(
                episode = name, done = done, took = took, speed = if (took > 0) done / took else 0.0, frames = drain?.frames ?: 0,
                width = w, height = h, fps = fps, decoder = decoder, encoder = encoderName, subtitle = subtitle,
                dropped = dropped, cpu = cpu, hottest = hottest,
                sample = if (sampleFile.length() > 0) sampleFile.path else "", error = error,
                paced = true, sound = side.sound.ifEmpty { side.failure.orEmpty() }, soundLate = side.late, muxMb = (side.bytes / (1024 * 1024)).toInt(),
            )
        }
        return result!!.also { DebugLog.i("burnin", it.logLine()) }
    }

    /**
     * The tuner's other half while the picture is drawn: reads the episode's sound in step with the clock, turns it
     * into AAC when it isn't ([ExtractorReader]), and packs it with the encoder's pictures into a transport stream
     * that goes nowhere. So the test carries the load a real channel would.
     */
    private inner class Side : Runnable {
        @Volatile var sound = ""
        @Volatile var failure: String? = null
        /** How far the sound ended up behind the clock, in seconds. */
        @Volatile var late = 0.0
        @Volatile var bytes = 0L
        @Volatile private var over = false
        @Volatile private var soundAt = 0.0
        private val mux = TsWriter(object : java.io.OutputStream() {
            override fun write(b: Int) { bytes++ }
            override fun write(b: ByteArray, off: Int, len: Int) { bytes += len }
        })
        private var csd: List<ByteArray> = emptyList()
        private var shaped = false

        private fun shape() { if (!shaped) { mux.tracks(Codec.H264, Codec.AAC); shaped = true } }

        fun config(data: ByteArray) { csd = listOf(data) }

        /** A picture from the encoder. */
        fun video(data: ByteArray, ptsUs: Long, key: Boolean) = synchronized(mux) {
            shape()
            val t = 900_000L + ptsUs * 9 / 100
            mux.video(Frames.video(TrackFormat(Codec.H264, csd), data, key), t + 22_500, t, key)
        }

        fun end(took: Double) {
            over = true
            if (sound.isNotEmpty() && failure == null) late = (took - soundAt).coerceAtLeast(0.0).let { if (it < 1.5) 0.0 else it }
        }

        override fun run() {
            var reader: ExtractorReader? = null
            try {
                reader = ExtractorReader.file(file.path, 0.0, audioLangs)
                val fmt = reader.audio
                sound = if (fmt == null) "" else reader.soundNote
                if (fmt == null) { failure = reader.soundNote.ifEmpty { "no sound in this episode" }; return }
                val t0 = System.nanoTime()
                var firstPts = Long.MIN_VALUE
                while (!over && !stopped) {
                    val s = reader.next() ?: break
                    if (s.track != 1) continue
                    if (firstPts == Long.MIN_VALUE) firstPts = s.ptsUs
                    val at = (s.ptsUs - firstPts) / 1e6
                    synchronized(mux) { shape(); mux.audio(Frames.audio(fmt, s.data), 900_000L + s.ptsUs * 9 / 100 + 22_500) }
                    soundAt = at
                    // In step with the clock (a second in hand), as the tuner reads a file.
                    while (!over && !stopped && at - (System.nanoTime() - t0) / 1e9 > 1.0) Thread.sleep(20)
                }
                if (!over && !stopped) soundAt = Double.MAX_VALUE // the file's end: nothing left to fall behind with
            } catch (e: Throwable) {
                failure = "sound: " + e.javaClass.simpleName
            } finally {
                try { reader?.close() } catch (_: Exception) {}
            }
        }
    }

    private fun selectedSub(mpv: MPVLib): String {
        val n = mpv.getPropertyInt("track-list/count") ?: 0
        for (i in 0 until n) {
            if (mpv.getPropertyString("track-list/$i/type") != "sub") continue
            if (mpv.getPropertyBoolean("track-list/$i/selected") != true) continue
            val codec = mpv.getPropertyString("track-list/$i/codec").orEmpty().let { if (it == "subrip") "SRT" else it.uppercase(Locale.ROOT) }
            val lang = mpv.getPropertyString("track-list/$i/lang").orEmpty()
            return listOf(codec, lang).filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { "yes" }
        }
        return ""
    }

    /** Takes the encoder's output: counts frames and keeps the first [SAMPLE_SECONDS] as an MP4. */
    private class Drain(private val codec: MediaCodec, private val out: File, private val fps: () -> Double, private val side: Side) : Runnable {
        @Volatile var frames = 0L
        @Volatile var failure: String? = null
        private var muxer: MediaMuxer? = null
        private var track = -1
        private var muxed = 0L

        override fun run() {
            val info = MediaCodec.BufferInfo()
            try {
                while (true) {
                    val i = codec.dequeueOutputBuffer(info, 20_000)
                    when {
                        i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> startMuxer(codec.outputFormat)
                        i >= 0 -> {
                            val buf = codec.getOutputBuffer(i)
                            val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                            if (config && buf != null && info.size > 0) {
                                buf.position(info.offset); buf.limit(info.offset + info.size)
                                side.config(ByteArray(info.size).also { buf.get(it) })
                            }
                            if (!config && info.size > 0 && buf != null) {
                                // The same picture also goes into the stream for Plex (a copy, as the tuner would make).
                                buf.position(info.offset); buf.limit(info.offset + info.size)
                                val copy = ByteArray(info.size).also { buf.get(it) }
                                try { side.video(copy, info.presentationTimeUs, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0) } catch (_: Exception) {}
                                buf.position(info.offset); buf.limit(info.offset + info.size)
                            }
                            if (!config && info.size > 0) {
                                val m = muxer
                                if (m != null && track >= 0 && buf != null && muxed < SAMPLE_SECONDS * fps()) {
                                    val copy = MediaCodec.BufferInfo().apply {
                                        set(info.offset, info.size, (muxed * 1_000_000.0 / fps()).toLong(), info.flags)
                                    }
                                    m.writeSampleData(track, buf, copy)
                                    muxed++
                                    if (muxed >= SAMPLE_SECONDS * fps()) finish()
                                }
                                frames++
                            }
                            codec.releaseOutputBuffer(i, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                        }
                    }
                }
            } catch (e: Exception) {
                if (failure == null) failure = e.javaClass.simpleName
            }
        }

        private fun startMuxer(format: MediaFormat) {
            try {
                val m = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                track = m.addTrack(format)
                m.start()
                muxer = m
            } catch (e: Exception) {
                DebugLog.w("burnin", "No sample clip", e)
            }
        }

        @Synchronized fun finish() {
            val m = muxer ?: return
            muxer = null
            try { m.stop() } catch (_: Exception) {}
            try { m.release() } catch (_: Exception) {}
        }
    }

    companion object {
        /** Ten minutes of the episode, at most twenty minutes of waiting. */
        const val GOAL_SECONDS = 600.0
        const val MAX_WALL_SECONDS = 1200.0
        const val SAMPLE_SECONDS = 60

        /** A flat-out run (versions before this one): fast enough with some room left for Plex and the tuner. */
        const val FAST = 1.1
        /** A run at normal speed keeps up when the picture stays within 2 % of the clock … */
        const val KEEPS_UP = 0.98
        /** … fewer than one frame in 200 is left out, and the sound is no more than this many seconds behind. */
        const val DROPPED_SHARE = 0.005
        const val SOUND_LATE = 2.0

        fun sampleFile(context: Context): File = File(File(context.filesDir, "burnin").apply { mkdirs() }, "sample.mp4")

        fun verdict(r: BurnInResult): BurnInVerdict = when {
            r.error.isNotEmpty() && r.done < 30 -> BurnInVerdict.FAILED
            r.subtitle.isEmpty() -> BurnInVerdict.NO_SUBS
            r.paced -> when {
                r.speed >= KEEPS_UP && r.dropped <= maxOf(2.0, r.frames * DROPPED_SHARE) && r.soundLate <= SOUND_LATE -> BurnInVerdict.FAST
                r.speed >= 0.95 && r.soundLate <= 3 * SOUND_LATE -> BurnInVerdict.BORDERLINE
                else -> BurnInVerdict.SLOW
            }
            r.speed >= FAST -> BurnInVerdict.FAST
            r.speed >= 0.95 -> BurnInVerdict.BORDERLINE
            else -> BurnInVerdict.SLOW
        }

        /** The picture fitted into 1920×1080 (never bigger than the source), with even sides as encoders want. */
        fun fitSize(w: Int, h: Int): Pair<Int, Int> {
            if (w <= 0 || h <= 0) return 1920 to 1080
            val scale = minOf(1.0, 1920.0 / w, 1080.0 / h)
            fun even(v: Double) = maxOf(2, (v / 2).roundToInt() * 2)
            return even(w * scale) to even(h * scale)
        }

        /** About 8 Mbit/s at 1080p and up to 30 pictures a second, less for smaller pictures, more for 50/60 a second. */
        fun bitrate(w: Int, h: Int, fps: Double = 24.0): Int {
            val rate = (fps / 30.0).coerceIn(1.0, 2.0)
            return maxOf(1_500_000, (8_000_000L * w * h / (1920L * 1080) * rate).toInt())
        }

        /**
         * The encoder's settings: constant quality when this encoder can do that (the sample then looks the way a
         * channel would, whatever the picture needs), else a bit rate scaled to the picture's size and frame rate.
         */
        private fun encoderFormat(encoder: MediaCodec, w: Int, h: Int, fps: Double): MediaFormat =
            MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate(w, h, fps))
                val caps = try {
                    encoder.codecInfo.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC).encoderCapabilities
                } catch (_: Exception) { null }
                if (caps != null && caps.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CQ)) {
                    setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CQ)
                    // The quality setting came with Android 9; before that the encoder's own default quality is used.
                    if (android.os.Build.VERSION.SDK_INT >= 28) {
                        val q = try { caps.qualityRange } catch (_: Exception) { null }
                        if (q != null) setInteger(MediaFormat.KEY_QUALITY, q.lower + (q.upper - q.lower) * 3 / 4)
                    }
                } else {
                    setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
                }
                setFloat(MediaFormat.KEY_FRAME_RATE, fps.toFloat())
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }

        /** utime + stime from a /proc/<pid>/stat line (the fields after the process name). */
        fun ticksFromStat(line: String): Long? {
            val rest = line.substringAfterLast(')', "").trim().split(' ').filter { it.isNotEmpty() }
            // rest[0] is field 3 (state); utime and stime are fields 14 and 15.
            if (rest.size < 13) return null
            return (rest[11].toLongOrNull() ?: return null) + (rest[12].toLongOrNull() ?: return null)
        }

        /** Share of all cores used between two tick counts (0–100). */
        fun cpuShare(t0: Long?, t1: Long?, seconds: Double, hz: Long = clockHz(), cores: Int = Runtime.getRuntime().availableProcessors()): Int {
            if (t0 == null || t1 == null || seconds <= 0 || hz <= 0 || cores <= 0) return 0
            return ((t1 - t0).toDouble() / hz / seconds / cores * 100).roundToInt().coerceIn(0, 100)
        }

        /** A thermal zone's reading in °C (some give millidegrees). */
        fun celsius(raw: String): Int? {
            val v = raw.trim().toLongOrNull() ?: return null
            val c = if (v > 1000) v / 1000 else v
            return c.toInt().takeIf { it in 1..150 }
        }

        private fun clockHz(): Long = try { Os.sysconf(OsConstants._SC_CLK_TCK) } catch (_: Throwable) { 100L }

        private fun cpuTicks(): Long? = try { ticksFromStat(File("/proc/self/stat").readText()) } catch (_: Exception) { null }

        private fun hottestTemp(): Int? = try {
            File("/sys/class/thermal").listFiles { f -> f.name.startsWith("thermal_zone") }.orEmpty()
                .mapNotNull { z -> try { celsius(File(z, "temp").readText()) } catch (_: Exception) { null } }.maxOrNull()
        } catch (_: Exception) { null }

        private fun maxOfNullable(a: Int?, b: Int?): Int? = if (a == null) b else if (b == null) a else maxOf(a, b)

        /** Width, height and frame rate of the first video track, as Android reads the file. */
        private fun sourceSize(path: String): Triple<Int, Int, Double?> {
            val ex = MediaExtractor()
            try {
                ex.setDataSource(path)
                for (i in 0 until ex.trackCount) {
                    val f = ex.getTrackFormat(i)
                    if (f.getString(MediaFormat.KEY_MIME)?.startsWith("video/") != true) continue
                    val w = if (f.containsKey(MediaFormat.KEY_WIDTH)) f.getInteger(MediaFormat.KEY_WIDTH) else 0
                    val h = if (f.containsKey(MediaFormat.KEY_HEIGHT)) f.getInteger(MediaFormat.KEY_HEIGHT) else 0
                    val fps = if (!f.containsKey(MediaFormat.KEY_FRAME_RATE)) null else try {
                        f.getInteger(MediaFormat.KEY_FRAME_RATE).toDouble()
                    } catch (_: Exception) {
                        try { f.getFloat(MediaFormat.KEY_FRAME_RATE).toDouble() } catch (_: Exception) { null }
                    }
                    return Triple(w, h, fps?.takeIf { it in 5.0..121.0 })
                }
            } catch (e: Exception) {
                DebugLog.w("burnin", "Android couldn't read the picture size", e)
            } finally {
                ex.release()
            }
            return Triple(0, 0, null)
        }
    }
}
