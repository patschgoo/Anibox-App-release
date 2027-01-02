package io.github.patschgoo.anibox.live

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL

/** Reads back what [TsWriter] wrote: packets per PID, PES timestamps, continuity. */
object TsCheck {
    class Pes(val pid: Int, val pts: Long, val dts: Long, val data: ByteArray)

    fun ts(b: ByteArray, at: Int): Long =
        (((b[at].toLong() shr 1) and 7) shl 30) or ((b[at + 1].toLong() and 0xFF) shl 22) or
            (((b[at + 2].toLong() shr 1) and 0x7F) shl 15) or ((b[at + 3].toLong() and 0xFF) shl 7) or ((b[at + 4].toLong() shr 1) and 0x7F)

    /** Splits into PES packets; checks sync bytes, packet size and continuity counters on the way. */
    fun read(bytes: ByteArray): Pair<List<Pes>, List<Long>> {
        assertEquals("whole packets", 0, bytes.size % 188)
        val cc = HashMap<Int, Int>()
        val open = HashMap<Int, ByteArrayOutputStream>()
        val out = ArrayList<Pes>()
        val pcrs = ArrayList<Long>()
        fun flush(pid: Int) {
            val b = open.remove(pid)?.toByteArray() ?: return
            assertEquals(1, b[2].toInt())
            val flags = b[7].toInt() and 0xC0
            val pts = ts(b, 9)
            val dts = if (flags == 0xC0) ts(b, 14) else pts
            out.add(Pes(pid, pts, dts, b.copyOfRange(9 + (b[8].toInt() and 0xFF), b.size)))
        }
        var i = 0
        while (i < bytes.size) {
            val p = bytes.copyOfRange(i, i + 188)
            assertEquals(0x47, p[0].toInt() and 0xFF)
            val pid = ((p[1].toInt() and 0x1F) shl 8) or (p[2].toInt() and 0xFF)
            val start = p[1].toInt() and 0x40 != 0
            val afc = (p[3].toInt() shr 4) and 3
            val counter = p[3].toInt() and 0x0F
            var at = 4
            if (afc and 2 != 0) {
                val len = p[4].toInt() and 0xFF
                if (len > 0 && (p[5].toInt() and 0x10) != 0) {
                    pcrs.add(((p[6].toLong() and 0xFF) shl 25) or ((p[7].toLong() and 0xFF) shl 17) or ((p[8].toLong() and 0xFF) shl 9) or ((p[9].toLong() and 0xFF) shl 1) or ((p[10].toLong() and 0x80) shr 7))
                }
                at = 5 + len
            }
            if (afc and 1 != 0) {
                cc[pid]?.let { assertEquals("continuity on pid $pid", (it + 1) and 0x0F, counter) }
                cc[pid] = counter
                if (pid >= 0x100 && pid != TsWriter.PMT_PID) {
                    if (start) flush(pid)
                    open.getOrPut(pid) { ByteArrayOutputStream() }.write(p, at, 188 - at)
                }
            }
            i += 188
        }
        open.keys.toList().forEach { flush(it) }
        return out to pcrs
    }
}

class FakeClock(var t: Double = 1_000_000.0) : LiveClock {
    override fun now() = t
    override fun sleep(ms: Long) { t += ms / 1000.0 }
}

/** A made-up file: [seconds] of 25 fps video (key frame every second) and AAC sound. */
class FakeReader(private val seconds: Double, private val offset: Double) : FrameReader {
    override val video = TrackFormat(Codec.H264, listOf(byteArrayOf(0, 0, 0, 1, 0x67, 1, 2), byteArrayOf(0, 0, 0, 1, 0x68, 3)))
    override val audio = TrackFormat(Codec.AAC, listOf(byteArrayOf(0x11, 0x90.toByte())), 48000, 2)
    private val frames = ArrayList<Sample>()
    private var i = 0
    var closed = false

    init {
        val start = Math.floor(offset) // the key frame before
        var v = start
        var a = start
        while (v < seconds || a < seconds) {
            if (v <= a && v < seconds) {
                val n = Math.round(v * 25).toInt()
                frames.add(Sample(0, Math.round(v * 1e6), ByteArray(300 + n % 7) { 1 }, n % 25 == 0)); v += 0.04
            } else {
                frames.add(Sample(1, Math.round(a * 1e6), ByteArray(200) { 2 }, true)); a += 1024 / 48000.0
            }
        }
    }

    override fun next(): Sample? = frames.getOrNull(i++)
    override fun close() { closed = true }
}

class LiveTest {
    @Test fun crcMatchesMpeg2() {
        // The PAT of a typical stream: CRC from a known good muxer (ffmpeg).
        val pat = byteArrayOf(0x00, 0xB0.toByte(), 0x0D, 0x00, 0x01, 0xC1.toByte(), 0x00, 0x00, 0x00, 0x01, 0xF0.toByte(), 0x00)
        assertEquals(0x2AB104B2, TsWriter.crc32(pat, 0, pat.size))
    }

    @Test fun deviceIdsPassTheTunersCheck() {
        assertTrue(TsWriter.PACKET == 188)
        val id = TunerServer.makeId(0x1234567L shl 4)
        assertTrue(TunerServer.validId(id.toLong(16)))
        assertEquals(8, id.length)
        assertFalse(TunerServer.validId(id.toLong(16) xor 1))
    }

    @Test fun adtsHeaderFromTheAudioConfig() {
        val f = TrackFormat(Codec.AAC, listOf(byteArrayOf(0x11, 0x90.toByte())), 48000, 2)
        val out = Frames.audio(f, ByteArray(100))
        assertEquals(107, out.size)
        assertEquals(0xFF, out[0].toInt() and 0xFF)
        assertEquals(0xF1, out[1].toInt() and 0xFF)
        val len = ((out[3].toInt() and 3) shl 11) or ((out[4].toInt() and 0xFF) shl 3) or ((out[5].toInt() and 0xFF) shr 5)
        assertEquals(107, len)
        assertEquals(3, (out[2].toInt() shr 2) and 0xF) // 48 kHz
    }

    @Test fun lengthPrefixedFramesGetStartCodes() {
        val mp4 = byteArrayOf(0, 0, 0, 2, 0x65, 1, 0, 0, 0, 1, 0x41)
        val b = Frames.annexB(mp4)
        assertTrue(b.contentEquals(byteArrayOf(0, 0, 0, 1, 0x65, 1, 0, 0, 0, 1, 0x41)))
        val key = Frames.video(TrackFormat(Codec.H264, listOf(byteArrayOf(0, 0, 0, 1, 0x67))), b, true)
        assertEquals(0x09, key[4].toInt()) // access unit delimiter first
        assertEquals(0x67, key[10].toInt()) // then the parameter sets
    }

    private fun source(slots: (Double) -> Slot, opened: MutableList<Pair<String, Double>>) = object : LiveSource {
        override fun slot(now: Double) = slots(now)
        override fun open(id: String, offset: Double): FrameReader { opened.add(id to offset); return FakeReader(6.0, offset) }
    }

    @Test fun oneStreamAcrossAnEpisodeChange() {
        val clock = FakeClock()
        val t0 = clock.t
        val opened = ArrayList<Pair<String, Double>>()
        val out = ByteArrayOutputStream()
        lateinit var stream: LiveStream
        val src = source({ now ->
            when {
                now < t0 + 4 -> Slot("ep1", now - (t0 - 2), t0 + 4, "Ep 1") // tuned in 2 s into a 6 s episode
                now < t0 + 10 -> Slot("ep2", now - (t0 + 4), t0 + 10, "Ep 2")
                else -> { stream.stop(); Slot(null, 0.0, t0 + 20) }
            }
        }, opened)
        stream = LiveStream(src, out, null, clock, lead = 1.0)
        stream.run()
        assertEquals(listOf("ep1", "ep2"), opened.map { it.first })
        assertEquals(2.0, opened[0].second, 0.01)
        val (pes, pcrs) = TsCheck.read(out.toByteArray())
        val video = pes.filter { it.pid == TsWriter.VIDEO_PID }
        val audio = pes.filter { it.pid == TsWriter.AUDIO_PID }
        assertTrue(video.size > 100)
        assertTrue(audio.size > 100)
        // Decode times only go up, also over the change from one file to the next; never after presentation.
        video.zipWithNext().forEach { (a, b) -> assertTrue("dts ${a.dts} then ${b.dts}", b.dts > a.dts) }
        video.forEach { assertTrue(it.dts <= it.pts) }
        // About 4 s of the first file (from 2 s in) and 6 s of the second: 10 s of stream.
        val span = (video.last().pts - video.first().pts) / 90_000.0
        assertEquals(10.0, span, 0.3)
        pcrs.zipWithNext().forEach { (a, b) -> assertTrue(b > a) }
        assertTrue(pcrs.first() < video.first().dts)
        // Every video frame starts with an access unit delimiter.
        video.forEach { assertEquals(0x09, it.data[4].toInt()) }
    }

    @Test fun itIsSentInRealTimeNotAllAtOnce() {
        val clock = FakeClock()
        val t0 = clock.t
        val out = object : OutputStream() {
            var bytes = 0L
            override fun write(b: Int) { bytes++ }
            override fun write(b: ByteArray, off: Int, len: Int) { bytes += len }
        }
        lateinit var stream: LiveStream
        var seenAt2 = -1L
        val src = object : LiveSource {
            override fun slot(now: Double) = if (now < t0 + 6) Slot("ep", now - t0, t0 + 6) else { stream.stop(); Slot(null, 0.0, now + 5) }
            override fun open(id: String, offset: Double): FrameReader = object : FrameReader by FakeReader(6.0, offset) {
                val inner = FakeReader(6.0, offset)
                override fun next(): Sample? {
                    if (clock.t >= t0 + 2 && seenAt2 < 0) seenAt2 = out.bytes
                    return inner.next()
                }
            }
        }
        stream = LiveStream(src, out, null, clock, lead = 1.0)
        stream.run()
        assertTrue("by 2 s only about 3 s were sent", seenAt2 in 1 until out.bytes * 3 / 4)
    }

    @Test fun aFileThatEndsEarlyIsNotPlayedTwice() {
        val clock = FakeClock()
        val t0 = clock.t
        val opened = ArrayList<Pair<String, Double>>()
        lateinit var stream: LiveStream
        // The schedule thinks the episode runs 10 s; the file has 6 s.
        val src = source({ now -> if (now < t0 + 10) Slot("ep", now - t0, t0 + 10) else { stream.stop(); Slot(null, 0.0, now + 5) } }, opened)
        val slate = Slate(TrackFormat(Codec.H264), byteArrayOf(0, 0, 0, 1, 0x65, 0), TrackFormat(Codec.AAC, listOf(byteArrayOf(0x11, 0x90.toByte()))), ByteArray(6))
        val out = ByteArrayOutputStream()
        stream = LiveStream(src, out, slate, clock, lead = 1.0)
        stream.run()
        assertEquals(1, opened.size)
        val video = TsCheck.read(out.toByteArray()).first.filter { it.pid == TsWriter.VIDEO_PID }
        video.zipWithNext().forEach { (a, b) -> assertTrue(b.dts > a.dts) }
        assertEquals(10.0, (video.last().pts - video.first().pts) / 90_000.0, 1.0)
    }

    @Test fun guideAsXmltv() {
        val c = LiveChannel(3, "Late & Loud", "ch3")
        val xml = TunerServer.xmltv(listOf(c to listOf(
            Programme(1_780_000_000.0, 1_780_001_440.0, "Star Pirates", "Episode 5", "A <storm>", 1, 5, isNew = true),
            Programme(1_780_001_440.0, 1_780_002_880.0, "Star Pirates", "Episode 2", season = 1, number = 2, repeat = true),
        )))
        assertTrue(xml.contains("<channel id=\"3.anibox\">"))
        assertTrue(xml.contains("<display-name>3 Late &amp; Loud</display-name>"))
        assertTrue(xml.contains("start=\"20260528202640 +0000\""))
        assertTrue(xml.contains("<desc lang=\"en\">A &lt;storm&gt;</desc>"))
        assertTrue(xml.contains("<episode-num system=\"xmltv_ns\">0.4.</episode-num>"))
        assertTrue(xml.contains("<episode-num system=\"onscreen\">S01E05</episode-num>"))
        assertTrue(xml.contains("<new/>"))
        assertTrue(xml.contains("<previously-shown/>"))
    }

    @Test fun plexCanFindTheTunerAndTuneIn() {
        val port = ServerSocket(0).use { it.localPort }
        val channel = LiveChannel(7, "Mecha Night", "c7")
        val backend = object : TunerBackend {
            override fun channels() = listOf(channel)
            override fun guide(channel: LiveChannel) = listOf(Programme(1.0e9, 1.0e9 + 60, "Show"))
            override fun stream(channel: LiveChannel, out: OutputStream, stillWanted: () -> Boolean) {
                val w = TsWriter(out)
                w.tracks(Codec.H264, null)
                repeat(10) { w.video(byteArrayOf(0, 0, 0, 1, 0x09, 0xF0.toByte()), 900_000L + it * 3600, 900_000L + it * 3600, it == 0) }
                out.flush()
            }
        }
        val server = TunerServer(backend, TunerServer.makeId(42L shl 4), port)
        server.start()
        try {
            fun get(path: String): Pair<Int, ByteArray> {
                val c = URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection
                return try { c.responseCode to (if (c.responseCode < 400) c.inputStream else c.errorStream).readBytes() } finally { c.disconnect() }
            }
            val d = JSONObject(String(get("/discover.json").second))
            assertEquals("http://127.0.0.1:$port", d.getString("BaseURL"))
            assertEquals("http://127.0.0.1:$port/lineup.json", d.getString("LineupURL"))
            assertEquals(2, d.getInt("TunerCount"))
            val lineup = JSONArray(String(get("/lineup.json").second))
            assertEquals("7", lineup.getJSONObject(0).getString("GuideNumber"))
            assertEquals("http://127.0.0.1:$port/stream/7", lineup.getJSONObject(0).getString("URL"))
            assertEquals(0, JSONObject(String(get("/lineup_status.json").second)).getInt("ScanInProgress"))
            assertTrue(String(get("/xmltv.xml").second).contains("<channel id=\"7.anibox\">"))
            val (code, body) = get("/stream/7")
            assertEquals(200, code)
            assertEquals(0, body.size % 188)
            assertEquals(10, TsCheck.read(body).first.size)
            assertEquals(404, get("/stream/8").first)
            assertEquals(404, get("/nothing").first)
        } finally {
            server.stop()
        }
    }

    @Test fun onlyTheHomeNetworkMayAsk() {
        fun ip(s: String) = java.net.InetAddress.getByName(s)
        assertTrue(TunerServer.allowed(ip("127.0.0.1")))
        assertTrue(TunerServer.allowed(ip("192.168.178.20")))
        assertTrue(TunerServer.allowed(ip("10.0.0.5")))
        // 100.64/10 is Tailscale's range, and a phone company's too: only through a VPN
        assertFalse(TunerServer.allowed(ip("100.101.102.103")))
        assertTrue(TunerServer.allowed(ip("100.101.102.103"), viaVpn = true))
        assertFalse(TunerServer.allowed(ip("8.8.8.8"), viaVpn = true))
        assertFalse(TunerServer.allowed(ip("100.200.1.1"), viaVpn = true))
        assertTrue(TunerServer.isVpnInterface("tun0"))
        assertTrue(TunerServer.isVpnInterface("tailscale0"))
        assertFalse(TunerServer.isVpnInterface("rmnet_data0"))
        assertFalse(TunerServer.isVpnInterface("wlan0"))
    }
}
