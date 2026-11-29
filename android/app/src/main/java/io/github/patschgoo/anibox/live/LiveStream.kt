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
}

/** What a live channel needs from the rest of the app. */
interface LiveSource {
    fun slot(now: Double): Slot
    /** Opens the item [id] [offset] seconds in (at the key frame before), or throws. */
    fun open(id: String, offset: Double): FrameReader
}

/** A black picture and silence for the gaps (off air, a file that ended early or couldn't be read). */
class Slate(val video: TrackFormat, val frame: ByteArray, val audio: TrackFormat?, val silence: ByteArray?)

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
 * in the same stream with the clock running on. Frames are passed on unchanged (only repackaged), and sent no
 * faster than real time plus [lead] seconds, like a tuner. Runs until [stop] or until the viewer goes.
 */
class LiveStream(
    private val source: LiveSource,
    out: OutputStream,
    private val slate: Slate?,
    private val clock: LiveClock = LiveClock.System,
    private val lead: Double = 3.0,
    private val log: (String) -> Unit = {},
) {
    private val ts = TsWriter(out)
    @Volatile private var stopped = false
    /** Where the stream's own clock is, in seconds since it started. */
    private var pos = 0.0
    private var startWall = 0.0
    /** Timestamps start here (10 s), so nothing is ever below zero after the PCR delay. */
    private val base = 900_000L
    var items = 0
        private set
    /** Presentation times run this far after decode times (room for B-frames), the same for every item. */
    private val shift = 0.25
    private var lastDts = Long.MIN_VALUE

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

    fun run() {
        startWall = clock.now()
        var lastDone: Pair<String, Double>? = null
        while (!stopped) {
            val wall = clock.now()
            val slot = source.slot(wall)
            val id = slot.id
            if (id == null || lastDone == (id to slot.until)) {
                gap(slot.until.coerceAtLeast(wall + 1), if (id == null) "off air" else "after an early end")
                continue
            }
            val reader = try {
                source.open(id, slot.offset)
            } catch (e: Exception) {
                log("Couldn't open ${slot.title.ifEmpty { id }}: ${e.message}")
                lastDone = id to slot.until
                continue
            }
            try {
                log("On air: ${slot.title.ifEmpty { id }} from ${slot.offset.toInt()} s")
                play(reader, slot.until)
                items++
            } finally {
                try { reader.close() } catch (_: Exception) {}
            }
            lastDone = id to slot.until
        }
    }

    private class Held(val s: Sample, val data: ByteArray)

    private fun play(r: FrameReader, until: Double) {
        val v = r.video
        val a = r.audio
        if (v == null && a == null) throw IllegalStateException("nothing to send in this file")
        ts.tracks(v?.codec, a?.codec)
        var first: Long? = null
        var last = 0L
        var frameUs = 40_000L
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
        while (!stopped) {
            val s = r.next() ?: break
            if (first == null) {
                if (v != null && (s.track != 0 || !s.key)) continue // start at a key frame
                first = s.ptsUs
            }
            val f = first!!
            if (s.ptsUs < f) continue
            val t = pos + (s.ptsUs - f) / 1e6
            if (startWall + t > until + 1) break // the schedule has moved on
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
            } else if (s.track == 1 && a != null) {
                ts.audio(Frames.audio(a, s.data), ticks(t + shift))
            }
        }
        while (window.isNotEmpty()) sendVideo(window.removeFirst())
        val f = first ?: return
        pos += (last - f) / 1e6 + frameUs / 1e6
    }

    /** Black picture and silence until [until] (wall clock), or just the clock when there's no slate. */
    private fun gap(until: Double, why: String) {
        log("Gap until ${until.toLong()} ($why)")
        val sl = slate
        ts.tracks(sl?.video?.codec, sl?.audio?.codec)
        val end = until - startWall
        var nextVideo = pos
        var nextAudio = pos
        val audioStep = 1024.0 / (sl?.audio?.sampleRate ?: 48000)
        while (!stopped && pos < end) {
            val t = minOf(nextVideo, if (sl?.audio != null && sl.silence != null) nextAudio else Double.MAX_VALUE)
            pace(t)
            if (sl == null) {
                ts.clock(ticks(t)); nextVideo += 0.5
            } else if (t == nextVideo) {
                val d = Frames.video(sl.video, sl.frame, true)
                val dts = maxOf(ticks(t), lastDts + 1).also { lastDts = it }
                ts.video(d, ticks(t + shift), dts, true); nextVideo += 0.5
            } else {
                ts.audio(Frames.audio(sl.audio!!, sl.silence!!), ticks(t + shift)); nextAudio += audioStep
            }
            pos = t
        }
        // The next item starts after the last slate frame, never on top of it.
        pos = maxOf(pos, nextVideo, if (sl?.audio != null && sl.silence != null) nextAudio else 0.0)
        // The stream is ahead of the wall clock: wait for the gap's end, else the schedule still says the same thing.
        while (!stopped && clock.now() < until) clock.sleep(((until - clock.now()) * 1000).toLong().coerceIn(5, 500))
    }
}
