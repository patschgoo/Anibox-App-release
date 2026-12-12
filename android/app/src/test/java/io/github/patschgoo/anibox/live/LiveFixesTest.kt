package io.github.patschgoo.anibox.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** A made-up file like [FakeReader], which can fail part-way, have no sound, be HEVC, and knows its length. */
class TestFile(
    private val seconds: Double,
    private val offset: Double,
    private val codec: Codec = Codec.H264,
    private val sound: Boolean = true,
    /** Reading throws here (file seconds). */
    private val failAt: Double? = null,
    /** The file just ends here (a share that dropped), though it is [seconds] long. */
    private val dropAt: Double? = null,
    override val duration: Double = seconds,
) : FrameReader {
    override val video = TrackFormat(codec, listOf(byteArrayOf(0, 0, 0, 1, 0x67, 1, 2)), width = 1280, height = 720)
    override val audio = if (sound) TrackFormat(Codec.AAC, listOf(byteArrayOf(0x11, 0x90.toByte())), 48000, 2) else null
    override var problem = ""
    private var v = Math.floor(offset)
    private var a = Math.floor(offset)
    var closed = false

    override fun next(): Sample? {
        val t = if (sound) minOf(v, a) else v
        failAt?.let { if (t >= it) throw IllegalStateException("the reader gave up") }
        dropAt?.let { if (t >= it) { problem = "read failed at 12 MB (IOException)"; return null } }
        if (t >= seconds) return null
        return if (!sound || v <= a) {
            val n = Math.round(v * 25).toInt()
            Sample(0, Math.round(v * 1e6), ByteArray(300) { 1 }, n % 25 == 0).also { v += 0.04 }
        } else {
            Sample(1, Math.round(a * 1e6), ByteArray(200) { 2 }, true).also { a += 1024 / 48000.0 }
        }
    }

    override fun close() { closed = true }
}

class LiveFixesTest {
    private val black = byteArrayOf(0, 0, 0, 1, 0x65, 0)
    private fun slate(hevc: Boolean = false) = Slate(
        TrackFormat(Codec.H264), black, TrackFormat(Codec.AAC, listOf(byteArrayOf(0x11, 0x90.toByte()))), ByteArray(6),
        if (hevc) mapOf(Codec.HEVC to byteArrayOf(0, 0, 0, 1, 0x26, 1, 0)) else emptyMap(),
    )

    private class Run(val opened: List<Pair<String, Double>>, val bytes: ByteArray, val log: List<String>, val stream: LiveStream)

    /** One episode "ep" scheduled for [length] s from the moment of tuning in ([startAt] s into it); then the stream stops. */
    private fun run(length: Double, startAt: Double = 0.0, slate: Slate? = slate(), open: (n: Int, offset: Double) -> FrameReader): Run {
        val clock = FakeClock()
        val t0 = clock.t
        val opened = ArrayList<Pair<String, Double>>()
        val log = ArrayList<String>()
        val out = ByteArrayOutputStream()
        lateinit var stream: LiveStream
        val src = object : LiveSource {
            override fun slot(now: Double) =
                if (now < t0 + length - startAt) Slot("ep", now - t0 + startAt, t0 + length - startAt, "Kite Kings · Episode 1") else { stream.stop(); Slot(null, 0.0, now + 5) }
            override fun open(id: String, offset: Double): FrameReader { opened.add(id to offset); return open(opened.size, offset) }
        }
        stream = LiveStream(src, out, slate, clock, lead = 1.0, log = { log.add(it) })
        stream.run()
        return Run(opened, out.toByteArray(), log, stream)
    }

    private fun video(r: Run) = TsCheck.read(r.bytes).first.filter { it.pid == TsWriter.VIDEO_PID }

    @Test fun aReaderThatThrowsDoesNotEndTheStream() {
        // The first try gives up 5 s in; 20 s later the file is opened again where the channel is by then.
        val r = run(60.0) { n, offset -> TestFile(60.0, offset, failAt = if (n == 1) 5.0 else null) }
        assertEquals(2, r.opened.size)
        assertEquals(5.0 + LiveStream.RETRY, r.opened[1].second, 2.5)
        val v = video(r)
        v.zipWithNext().forEach { (a, b) -> assertTrue(b.dts > a.dts) }
        // Still one stream of about a minute: 5 s of episode, 20 s of black picture, the rest of the episode.
        assertEquals(60.0, (v.last().pts - v.first().pts) / 90_000.0, 2.5)
        assertTrue(r.stream.slateSeconds in 15.0..22.0)
        assertTrue(r.log.any { it.contains("the reader gave up") })
    }

    @Test fun aDriveThatIsNotThereYetIsTriedAgain() {
        val r = run(90.0) { n, offset -> if (n <= 2) throw IOException("share not found") else TestFile(90.0, offset) }
        assertEquals(3, r.opened.size)
        assertEquals(LiveStream.RETRY, r.opened[1].second, 2.0)
        assertEquals(2 * LiveStream.RETRY, r.opened[2].second, 3.0)
        assertTrue(r.log.count { it.contains("Couldn't read Kite Kings") } == 2)
        // After that the episode runs to its end.
        assertEquals(90.0, (video(r).last().pts - video(r).first().pts) / 90_000.0, 2.5)
    }

    @Test fun aShareThatDropsLooksLikeTheEndAndIsTriedAgain() {
        val r = run(60.0) { n, offset -> TestFile(60.0, offset, dropAt = if (n == 1) 10.0 else null) }
        assertEquals(2, r.opened.size)
        assertTrue(r.log.any { it.contains("stopped early at") && it.contains("read failed at 12 MB") })
    }

    @Test fun aFileThatStopsBeforeItsOwnLengthIsTriedAgainButARealEndIsNot() {
        // 60 s long by its own header, but the frames stop at 10 s without any error: tried again.
        val early = run(60.0) { n, offset -> if (n == 1) TestFile(10.0, offset, duration = 60.0) else TestFile(60.0, offset) }
        assertEquals(2, early.opened.size)
        // The schedule thought 60 s, the file is 30 s and says so: black until what's next, opened once.
        val short = run(60.0) { _, offset -> TestFile(30.0, offset) }
        assertEquals(1, short.opened.size)
        assertTrue(short.stream.slateSeconds > 20)
    }

    @Test fun videoThatCantGoToPlexIsNotTriedAgainAndTheLogSaysWhy() {
        val r = run(50.0) { _, _ -> throw NotForLive("Kite Kings 01.avi: its video is MPEG-4 (Xvid/DivX), which can't go to Plex this way") }
        assertEquals(1, r.opened.size)
        assertTrue(r.log.any { it.startsWith("Can't show Kite Kings · Episode 1: Kite Kings 01.avi: its video is MPEG-4") })
        assertTrue(r.stream.slateSeconds > 40)
    }

    @Test fun theStreamKeepsOneShapeWithOrWithoutSound() {
        // A file without sound, cut short, then a gap: both streams are there all the time, the table never changes.
        val r = run(20.0) { _, offset -> TestFile(8.0, offset, sound = false) }
        val p = TsProbe.read(r.bytes)
        assertEquals(1, p.pmtVersions)
        assertEquals(mapOf(TsWriter.VIDEO_PID to 0x1B, TsWriter.AUDIO_PID to 0x0F), p.streams)
        assertEquals(0, p.continuityErrors)
        val audio = TsCheck.read(r.bytes).first.filter { it.pid == TsWriter.AUDIO_PID }
        // Silence all the way: about 47 AAC frames a second for 20 s, with times that only go up.
        assertTrue(audio.size > 850)
        audio.zipWithNext().forEach { (a, b) -> assertTrue(b.pts > a.pts) }
    }

    @Test fun aGapAfterHevcStaysHevc() {
        val r = run(20.0, slate = slate(hevc = true)) { _, offset -> TestFile(8.0, offset, codec = Codec.HEVC) }
        val p = TsProbe.read(r.bytes)
        assertEquals(1, p.pmtVersions)
        assertEquals(0x24, p.video)
        assertTrue(r.stream.slateSeconds > 8)
        // Without an HEVC black picture the gap sends none (only sound and the clock), and still no new table.
        val none = run(20.0, slate = slate(hevc = false)) { _, offset -> TestFile(8.0, offset, codec = Codec.HEVC) }
        assertEquals(1, TsProbe.read(none.bytes).pmtVersions)
        assertEquals(0.0, none.stream.slateSeconds, 0.0)
    }

    @Test fun aShortGapGetsNoBlackPicture() {
        // The file is 1.2 s shorter than its slot: nothing black in between.
        val r = run(10.0) { _, offset -> TestFile(8.8, offset) }
        assertEquals(0.0, r.stream.slateSeconds, 0.0)
        assertFalse(r.log.any { it.startsWith("Black picture") })
    }

    @Test fun tuningInMidEpisodeStillShowsItsEnd() {
        // Tuned in 10.6 s into a 20 s file whose key frames are whole seconds: it starts at 10.0, and still ends at 20.
        val clock = FakeClock()
        val t0 = clock.t
        var lastPts = 0L
        lateinit var stream: LiveStream
        val src = object : LiveSource {
            override fun slot(now: Double) = if (now < t0 + 9.4) Slot("ep", 10.6 + now - t0, t0 + 9.4) else { stream.stop(); Slot(null, 0.0, now + 5) }
            override fun open(id: String, offset: Double): FrameReader = object : FrameReader by TestFile(30.0, offset) {
                val inner = TestFile(30.0, offset)
                override fun next(): Sample? = inner.next()?.also { if (it.track == 0) lastPts = it.ptsUs }
            }
        }
        stream = LiveStream(src, ByteArrayOutputStream(), null, clock, lead = 1.0)
        stream.run()
        // File second 20 is due at the slot's end, 0.6 s later in this stream than the slot says; with the 1 s of
        // slack the last frame read is at 21.0 (before the fix: 20.4, so the last 0.6 s were cut).
        assertEquals(21.0, lastPts / 1e6, 0.1)
    }

    @Test fun whatIsWrittenIsSentOnAtOnce() {
        var flushes = 0
        val out = object : OutputStream() {
            override fun write(b: Int) {}
            override fun flush() { flushes++ }
        }
        val clock = FakeClock()
        val t0 = clock.t
        lateinit var stream: LiveStream
        val src = object : LiveSource {
            override fun slot(now: Double) = if (now < t0 + 10) Slot(null, 0.0, t0 + 10) else { stream.stop(); Slot(null, 0.0, now + 5) }
            override fun open(id: String, offset: Double): FrameReader = throw IOException()
        }
        stream = LiveStream(src, out, slate(), clock, lead = 1.0)
        stream.run()
        // Off air for 10 s: sent on about five times a second, not once the 64 KB buffer is full.
        assertTrue("$flushes", flushes in 40..70)
    }

    // -- the transport stream ------------------------------------------------------------------------------------

    private fun packets(b: ByteArray) = (0 until b.size / 188).map { b.copyOfRange(it * 188, it * 188 + 188) }
    private fun pid(p: ByteArray) = ((p[1].toInt() and 0x1F) shl 8) or (p[2].toInt() and 0xFF)

    @Test fun tablesComeTenTimesASecondAndTheClockEvery40Ms() {
        val r = run(20.0) { _, offset -> TestFile(10.0, offset) } // 10 s of episode, 10 s of black
        val ps = packets(r.bytes)
        val pats = ps.count { pid(it) == 0 }
        // 20 s: about 200 by the clock plus one before each key frame (10 in the file, 20 black pictures).
        assertTrue("PAT packets: $pats", pats in 180..260)
        val p = TsProbe.read(r.bytes)
        assertEquals(0, p.pcrBackwards)
        // Also while the black picture comes only twice a second.
        assertTrue("longest PCR gap ${p.pcrMaxGapMs} ms", p.pcrMaxGapMs <= 100)
        assertTrue(p.pcrOk)
    }

    @Test fun onlyKeyFramesAreMarkedAsRandomAccess() {
        val out = ByteArrayOutputStream()
        val w = TsWriter(out)
        w.tracks(Codec.H264, Codec.AAC)
        for (i in 0 until 50) w.video(ByteArray(400), 900_000L + i * 3600 + 22_500, 900_000L + i * 3600, key = i % 25 == 0)
        val marked = packets(out.toByteArray()).filter { p ->
            pid(p) == TsWriter.VIDEO_PID && (p[3].toInt() and 0x20) != 0 && (p[4].toInt() and 0xFF) > 0 && (p[5].toInt() and 0x40) != 0
        }
        assertEquals(2, marked.size)
        marked.forEach { assertTrue("a frame starts there", it[1].toInt() and 0x40 != 0) }
        val p = TsProbe.read(out.toByteArray())
        assertEquals(50, p.videoFrames)
        assertEquals(2, p.keyFrames)
        assertEquals(50, p.pcrs) // every 40 ms
    }

    @Test fun heAacGoesOutAsItsLcCore() {
        // Object type 5 (SBR), core 24 kHz (index 6), stereo, then the 48 kHz extension rate and object type 2.
        val sbr = byteArrayOf(0x2B, 0x11, 0x88.toByte(), 0x00)
        val c = Frames.aacConfig(sbr)!!
        assertEquals(1, c.profile); assertEquals(6, c.rateIndex); assertEquals(2, c.channels)
        val h = Frames.audio(TrackFormat(Codec.AAC, listOf(sbr), 48000, 2), ByteArray(10))
        assertEquals(1, (h[2].toInt() and 0xFF) shr 6) // LC, not the invalid 3
        assertEquals(6, (h[2].toInt() shr 2) and 0xF)
        // Object type 29 (PS) the same way; plain LC unchanged; AAC Main stays Main.
        assertEquals(1, Frames.aacConfig(byteArrayOf(0xEB.toByte(), 0x09, 0x88.toByte(), 0x00))!!.profile)
        assertEquals(1, Frames.aacConfig(byteArrayOf(0x11, 0x90.toByte()))!!.profile)
        assertEquals(0, Frames.aacConfig(byteArrayOf(0x09, 0x90.toByte()))!!.profile)
        assertNull(Frames.aacConfig(byteArrayOf(0x17, 0x80.toByte()))) // a rate written out in full
    }

    @Test fun theProbeReadsTheBlackPicturesSize() {
        val dir = listOf("src/main/assets/live", "main/assets/live", "app/src/main/assets/live").map { File(it) }.firstOrNull { it.isDirectory } ?: return
        for ((name, codec, type) in listOf(Triple("black-1080.h264", Codec.H264, 0x1B), Triple("black-1080.hevc", Codec.HEVC, 0x24))) {
            val frame = File(dir, name).readBytes()
            val out = ByteArrayOutputStream()
            val w = TsWriter(out)
            w.tracks(codec, Codec.AAC)
            for (i in 0 until 6) {
                w.video(Frames.video(TrackFormat(codec), frame, true), 945_000L + i * 45_000, 900_000L + i * 45_000, true)
                for (k in 0 until 23) w.audio(Frames.audio(TrackFormat(Codec.AAC), ByteArray(6)), 945_000L + i * 45_000 + k * 1920)
            }
            val p = TsProbe.read(out.toByteArray())
            assertEquals(name, type, p.video)
            assertEquals(name, 1920 to 1080, p.width to p.height)
            assertEquals(0x0F, p.audio)
            assertTrue(name, p.ok)
        }
    }

    @Test fun theProbeNoticesWhatIsWrong() {
        val out = ByteArrayOutputStream()
        val w = TsWriter(out)
        w.tracks(Codec.H264, Codec.AAC)
        for (i in 0 until 50) w.video(ByteArray(400), 900_000L + i * 3600, 900_000L + i * 3600, i == 0)
        val whole = out.toByteArray()
        val noSound = TsProbe.read(whole)
        assertFalse("no sound arrives", noSound.ok)
        assertEquals(0, noSound.continuityErrors)
        // A packet lost on the way
        val cut = whole.copyOfRange(0, 188 * 10) + whole.copyOfRange(188 * 11, whole.size)
        assertTrue(TsProbe.read(cut).continuityErrors > 0)
        assertEquals(0, TsProbe.read(ByteArray(0)).packets)
        assertNotNull(TsProbe.read(ByteArray(1000) { 5 }))
    }

    // -- the tuner -------------------------------------------------------------------------------------------------

    @Test fun channelsWithoutANumberGetFreeOnes() {
        assertEquals(listOf(1, 2, 3), TunerServer.guideNumbers(listOf(0, 0, 0)))
        // Before: the first unnumbered channel got 1 and collided with the channel that is number 1.
        assertEquals(listOf(2, 1, 3), TunerServer.guideNumbers(listOf(0, 1, 0)))
        assertEquals(listOf(5, 1, 7, 2), TunerServer.guideNumbers(listOf(5, 0, 7, 0)))
        // Two channels with the same number: the first keeps it.
        assertEquals(listOf(4, 1), TunerServer.guideNumbers(listOf(4, 4)))
    }

    @Test fun aStuckWriteIsNoticed() {
        var now = 1_000L
        val gate = CountDownLatch(1)
        val entered = CountDownLatch(1)
        val w = WatchedOutput(object : OutputStream() {
            override fun write(b: Int) {}
            override fun write(b: ByteArray, off: Int, len: Int) { if (len == 3) { entered.countDown(); gate.await() } }
        }) { now }
        w.write(ByteArray(10))
        now += 100_000
        assertFalse("nothing is being written", w.stalled(60_000))
        val t = Thread { w.write(ByteArray(3)) }.apply { start() }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        now += 30_000
        assertFalse(w.stalled(60_000))
        now += 30_000
        assertTrue(w.stalled(60_000))
        gate.countDown(); t.join()
        assertFalse(w.stalled(60_000))
        assertEquals(13, w.bytes)
    }

    @Test fun twoViewersAtOnceCantBothGetTheLastTuner() {
        val port = ServerSocket(0).use { it.localPort }
        val channel = LiveChannel(1, "One", "c1")
        val release = CountDownLatch(1)
        val backend = object : TunerBackend {
            override fun channels() = listOf(channel)
            override fun guide(channel: LiveChannel) = emptyList<Programme>()
            override fun stream(channel: LiveChannel, out: OutputStream, stillWanted: () -> Boolean) { release.await(10, TimeUnit.SECONDS) }
        }
        val server = TunerServer(backend, TunerServer.makeId(42L shl 4), port, tuners = 1)
        server.start()
        try {
            run {
                val sockets = (1..6).map { Socket("127.0.0.1", port) }
                sockets.forEach { it.getOutputStream().write("GET /stream/1 HTTP/1.1\r\nHost: x\r\n\r\n".toByteArray()) }
                val codes = sockets.map { s ->
                    s.soTimeout = 5000
                    val line = StringBuilder()
                    while (true) { val c = s.getInputStream().read(); if (c < 0 || c == '\n'.code) break; line.append(c.toChar()) }
                    line.toString().split(' ').getOrNull(1)
                }
                assertEquals("exactly one gets in: $codes", 1, codes.count { it == "200" })
                assertEquals(5, codes.count { it == "503" })
                assertEquals(1, server.streaming)
                sockets.forEach { it.close() }
                // the one stream is still held by the backend: every later viewer is told so
                Socket("127.0.0.1", port).use { s ->
                    s.getOutputStream().write("GET /stream/1 HTTP/1.1\r\n\r\n".toByteArray())
                    assertTrue(s.getInputStream().bufferedReader().readLine().contains("503"))
                }
            }
            assertTrue(server.requests().any { it.contains("/stream/1") && it.contains("503") })
            assertTrue(server.requests().any { it.contains("stream of channel 1 starts") })
        } finally {
            release.countDown()
            server.stop()
        }
    }
}
