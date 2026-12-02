package io.github.patschgoo.anibox.live

import java.io.Closeable
import java.io.OutputStream
import java.util.PriorityQueue

/** What's on a channel at a moment: [id] null = off air until [until] (unix seconds). */
data class Slot(val id: String?, val offset: Double, val until: Double, val title: String = "")

/** A file opened at a place, giving its frames in file order. */
interface FrameReader : Closeable {
    val video: TrackFormat?
    val audio: TrackFormat?
    /** The next frame, or null at the end of the file. */
    fun next(): Sample?
    /** The file's length in seconds, 0 when the reader can't tell. */
    val duration: Double get() = 0.0
    /** What went wrong while reading ("read failed at 812 MB"), empty when nothing did. */
    val problem: String get() = ""
    /** What the reader does with the sound, for the log ("dts → AAC stereo"). */
    val soundNote: String get() = ""
}

/** A file a live channel can never send (its video isn't H.264 or HEVC): trying again wouldn't help. */
class NotForLive(message: String) : Exception(message)

/** What a live channel needs from the rest of the app. */
interface LiveSource {
    fun slot(now: Double): Slot
    /** Opens the item [id] [offset] seconds in (at the key frame before), or throws. */
    fun open(id: String, offset: Double): FrameReader
}

/**
 * A black picture and silence for the gaps (off air, a file that ended early or couldn't be read). [frame] is one key
 * frame of [video]'s kind with its parameter sets; [more] holds the same for other kinds of video (HEVC), so a gap
 * on a channel of HEVC files doesn't change the stream's kind of video.
 */
class Slate(
    val video: TrackFormat,
    val frame: ByteArray,
    val audio: TrackFormat?,
    val silence: ByteArray?,
    val more: Map<Codec, ByteArray> = emptyMap(),
) {
    fun frameFor(codec: Codec?): ByteArray? = if (codec == null || codec == video.codec) frame else more[codec]
}

/** The wall clock, replaceable in tests. */
interface LiveClock {
    fun now(): Double
    fun sleep(ms: Long)

    object System : LiveClock {
        override fun now(): Double = java.lang.System.currentTimeMillis() / 1000.0
        override fun sleep(ms: Long) = Thread.sleep(ms)
    }
}

/**
 * One viewer's live stream of a channel: what's on now, from the place the channel has got to, then the next item
 * in the same stream with the clock running on. Video frames are passed on unchanged (only repackaged), and sent no
 * faster than real time plus [lead] seconds, like a tuner.
 *
 * The stream keeps one shape for as long as the viewer stays: a video and a sound stream, the sound always AAC
 * (the reader converts other kinds; silence while a file has none), so Plex never sees the sound change kind or a
 * stream come and go. Only H.264 after HEVC (or the other way round) changes the video's kind.
 *
 * A file that can't be opened or read, or stops before its end, is tried again every [RETRY] seconds from where the
 * channel is by then, with the black picture in between. Runs until [stop] or until the viewer goes.
 */
class LiveStream(
    private val source: LiveSource,
    out: OutputStream,
    private val slate: Slate?,
    private val clock: LiveClock = LiveClock.System,
    private val lead: Double = 3.0,
    private val log: (String) -> Unit = {},
) {
    companion object {
        /** A file that can't be read is tried again this often. */
        const val RETRY = 20.0
        /** A gap shorter than this gets no black picture: the viewer has [lead] seconds in hand. */
        const val SHORT_GAP = 2.0
        /** A file that stops this long before its own end stopped early (a share that dropped), and is tried again. */
        const val EARLY = 3.0
        private const val FLUSH_EVERY = 0.2
    }

    private val ts = TsWriter(out)
    @Volatile private var stopped = false
    /** Where the stream's own clock is, in seconds since it started. */
    private var pos = 0.0
    private var startWall = 0.0
    /** Timestamps start here (10 s), so nothing is ever below zero after the PCR delay. */
    private val base = 900_000L
    var items = 0
        private set
    /** Seconds of black picture sent so far. */
    var slateSeconds = 0.0
        private set
    /** Presentation times run this far after decode times (room for B-frames), the same for every item. */
    private val shift = 0.25
    private var lastDts = Long.MIN_VALUE
    /** The kind of video the stream carries now (the last file's; the black picture follows it). */
    private var videoCodec: Codec? = null
    private var nextBlack = 0.0
    private var nextSilence = 0.0
    private var lastFlush = -1.0
    private val silenceStep = 1024.0 / (slate?.audio?.sampleRate ?: 48000)
    private val hasSilence = slate?.audio?.codec == Codec.AAC && slate.silence != null

    fun stop() { stopped = true }

    private fun ticks(sec: Double): Long = base + Math.round(sec * 90_000)

    /** Waits until stream time [t] is due (no more than [lead] ahead of the wall clock). */
    private fun pace(t: Double) {
        while (!stopped) {
            val ahead = t - (clock.now() - startWall) - lead
            if (ahead <= 0) return
            clock.sleep((ahead * 1000).toLong().coerceIn(5, 500))
        }
    }

    private fun flush(t: Double, now: Boolean = false) {
        if (now || t - lastFlush >= FLUSH_EVERY || t < lastFlush) { ts.flush(); lastFlush = t }
    }

    /** The streams as Plex sees them: this kind of video, and AAC sound, whatever plays. */
    private fun shape(video: Codec?) {
        if (video != null) videoCodec = video
        if (videoCodec == null) videoCodec = slate?.video?.codec ?: Codec.H264
        ts.tracks(videoCodec, Codec.AAC)
    }

    /** Silence up to stream time [t] (while a file has no sound, and in the gaps). */
    private fun silenceTo(t: Double) {
        val sl = slate ?: return
        if (!hasSilence) return
        while (nextSilence <= t) {
            ts.audio(Frames.audio(sl.audio!!, sl.silence!!), ticks(nextSilence + shift))
            nextSilence += silenceStep
        }
    }

    /** The black picture (twice a second) up to stream time [t]; only the clock when there's none of this kind. */
    private fun blackTo(t: Double) {
        val codec = videoCodec ?: return
        val frame = slate?.frameFor(codec)
        while (nextBlack <= t) {
            if (frame == null) {
                ts.clock(ticks(nextBlack))
            } else {
                val dts = maxOf(ticks(nextBlack), lastDts + 1).also { lastDts = it }
                ts.video(Frames.video(TrackFormat(codec), frame, true), ticks(nextBlack + shift), dts, true)
                slateSeconds += 0.5
            }
            nextBlack += 0.5
        }
    }

    fun run() {
        startWall = clock.now()
        /** The item (and its slot's end) that's done: nothing more of it to send. */
        var done: Pair<String, Double>? = null
        var retry: Pair<String, Double>? = null
        var retryAt = 0.0
        while (!stopped) {
            val wall = clock.now()
            val slot = source.slot(wall)
            val id = slot.id
            if (id == null) { gap(slot.until.coerceAtLeast(wall + 1), "off air"); continue }
            val key = id to slot.until
            val name = slot.title.ifEmpty { id }
            if (done == key) { gap(slot.until.coerceAtLeast(wall + 1), "until what's next"); continue }
            val again = retry == key
            if (again && wall < retryAt) { gap(minOf(slot.until, retryAt).coerceAtLeast(wall + 1), "trying $name again soon"); continue }
            // Trying again: the stream is a little ahead of the wall clock, so the file is opened that much further on.
            val offset = slot.offset + if (again) (startWall + pos - wall).coerceIn(0.0, lead + 1) else 0.0
            var problem = ""
            var played: Played? = null
            try {
                val reader = source.open(id, offset)
                try {
                    val v = reader.video
                    log("On air: $name from ${offset.toInt()} s" + (if (v != null) " (${v.describe()})" else " (no picture)") +
                        reader.soundNote.let { if (it.isEmpty()) "" else ", sound $it" })
                    played = play(reader, slot.until, offset)
                    problem = reader.problem
                } finally {
                    try { reader.close() } catch (_: Exception) {}
                }
            } catch (e: NotForLive) {
                log("Can't show $name: ${e.message}")
                done = key
                continue
            } catch (e: Exception) {
                // Anything a file can throw while it's read (a share that went, a broken file) ends this try, never the stream.
                problem = e.message ?: e.javaClass.simpleName
                if (played == null) log("Couldn't read $name: $problem")
            }
            if (stopped) break
            val p = played
            if (p != null && (p.cut || (problem.isEmpty() && !p.early))) {
                items++
                done = key
                retry = null
                continue
            }
            if (p != null) {
                log("$name stopped early at ${p.lastSec.toInt()} s" + (if (p.length > 0) " of ${p.length.toInt()} s" else "") +
                    (if (problem.isNotEmpty()) ": $problem" else ""))
            }
            retry = key
            retryAt = clock.now() + RETRY
        }
    }

    private class Held(val s: Sample, val data: ByteArray)

    /** How a file's turn ended: [cut] by the schedule, else at the file's end ([early]: before its own length). */
    private class Played(val cut: Boolean, val lastSec: Double, val length: Double) {
        val early get() = !cut && length > 0 && lastSec < length - EARLY
    }

    private fun play(r: FrameReader, until: Double, offset: Double): Played {
        val v = r.video
        val a = r.audio?.takeIf { it.codec == Codec.AAC }
        if (v == null && r.audio == null) throw NotForLive("nothing to send in this file")
        if (r.audio != null && a == null) log("Sound of kind ${r.audio!!.codec} isn't sent (the stream's sound is AAC): silence")
        shape(v?.codec)
        nextSilence = pos
        nextBlack = pos
        var first: Long? = null
        var last = 0L
        var frameUs = 40_000L
        var cut = false
        // The file starts at the key frame before the place asked for: its end comes that much later too.
        var late = 0.0
        // Decode times: the presentation times of the frames ahead, smallest first (B-frames come out of order).
        val window = ArrayDeque<Held>()
        val ptsAhead = PriorityQueue<Long>()
        val at = pos

        fun sendVideo(h: Held) {
            val f = first ?: return
            // Decode order gets the smallest presentation time still ahead: increasing, and never after its own.
            val dtsUs = ptsAhead.poll() ?: h.s.ptsUs
            var dts = ticks(at + (dtsUs - f) / 1e6)
            val pts = ticks(at + shift + (h.s.ptsUs - f) / 1e6)
            if (dts <= lastDts) dts = lastDts + 1
            if (dts > pts) dts = pts
            lastDts = dts
            ts.video(h.data, pts, dts, h.s.key)
        }

        var prevVideoPts = Long.MIN_VALUE
        try {
            while (!stopped) {
                val s = r.next() ?: break
                if (first == null) {
                    if (v != null && (s.track != 0 || !s.key)) continue // start at a key frame
                    first = s.ptsUs
                    late = (offset - s.ptsUs / 1e6).coerceIn(0.0, 30.0)
                }
                val f = first!!
                if (s.ptsUs < f) continue
                val t = pos + (s.ptsUs - f) / 1e6
                if (startWall + t > until + 1 + late) { cut = true; break } // the schedule has moved on
                pace(t)
                if (s.ptsUs > last) last = s.ptsUs
                if (s.track == 0 && v != null) {
                    if (prevVideoPts != Long.MIN_VALUE) {
                        val d = s.ptsUs - prevVideoPts
                        if (d in 5_000..200_000) frameUs = d
                    }
                    prevVideoPts = s.ptsUs
                    window.addLast(Held(s, Frames.video(v, s.data, s.key)))
                    ptsAhead.add(s.ptsUs)
                    if (window.size > 8) sendVideo(window.removeFirst())
                    if (a == null) silenceTo(t)
                    flush(t, now = true)
                } else if (s.track == 1 && a != null) {
                    if (v == null) blackTo(t)
                    ts.audio(Frames.audio(a, s.data), ticks(t + shift))
                    flush(t)
                }
            }
        } finally {
            // Whatever happened, what was read goes out and the stream's clock moves past it.
            while (window.isNotEmpty()) sendVideo(window.removeFirst())
            first?.let { f -> pos += (last - f) / 1e6 + frameUs / 1e6 }
            try { ts.flush() } catch (_: Exception) {}
        }
        val f = first
        return Played(cut, if (f == null) offset else last / 1e6, r.duration)
    }

    /** Black picture and silence until [until] (wall clock); a short gap just waits. */
    private fun gap(until: Double, why: String) {
        val end = until - startWall
        if (stopped) return
        if (end - pos >= SHORT_GAP) {
            log("Black picture for ${(end - pos).toInt()} s ($why)")
            shape(null)
            nextBlack = pos
            nextSilence = pos
            val step = if (hasSilence) silenceStep else 0.5
            while (!stopped && pos < end) {
                val t = pos
                pace(t)
                blackTo(t)
                silenceTo(t)
                flush(t)
                pos = t + step
            }
            ts.flush()
        } else if (pos < end) {
            pos = end
        }
        // The stream is ahead of the wall clock: wait for the gap's end, else the schedule still says the same thing.
        while (!stopped && clock.now() < until) clock.sleep(((until - clock.now()) * 1000).toLong().coerceIn(5, 500))
    }
}
