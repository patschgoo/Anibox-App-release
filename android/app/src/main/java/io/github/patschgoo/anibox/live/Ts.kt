package io.github.patschgoo.anibox.live

import java.io.ByteArrayOutputStream
import java.io.OutputStream

/** The video and sound kinds a live channel passes on unchanged (nothing is converted). */
enum class Codec(val streamType: Int, val video: Boolean) {
    H264(0x1B, true),
    HEVC(0x24, true),
    AAC(0x0F, false),
    AC3(0x81, false),
    EAC3(0x87, false),
    MP3(0x03, false);

    companion object {
        /** Android's MIME type for a track, or null when a live channel can't pass it on. */
        fun ofMime(mime: String?): Codec? = when (mime?.lowercase()) {
            "video/avc" -> H264
            "video/hevc" -> HEVC
            "audio/mp4a-latm" -> AAC
            "audio/ac3" -> AC3
            "audio/eac3" -> EAC3
            "audio/mpeg" -> MP3
            else -> null
        }
    }
}

/**
 * One track as the file reader found it. [csd]: the codec's set-up bytes (for H.264/HEVC the parameter sets with
 * start codes, as Android's MediaExtractor gives them; for AAC the AudioSpecificConfig).
 */
data class TrackFormat(
    val codec: Codec,
    val csd: List<ByteArray> = emptyList(),
    val sampleRate: Int = 48000,
    val channels: Int = 2,
    val language: String = "",
    val width: Int = 0,
    val height: Int = 0,
) {
    /** "h264 1920×1080" for the log. */
    fun describe(): String = codec.name.lowercase() + if (width > 0 && height > 0) " ${width}×$height" else ""
}

/** One frame read from a file: [track] 0 = video, 1 = sound; [ptsUs] the file's own time. */
class Sample(val track: Int, val ptsUs: Long, val data: ByteArray, val key: Boolean)

/**
 * Writes a live MPEG transport stream (what a TV tuner sends): one programme with one video and one sound
 * stream, PAT/PMT repeated, PCR on the video stream. Timestamps are 90 kHz and wrap at 33 bits like a tuner's.
 * When the kind of video or sound changes between two episodes, the PMT gets a new version.
 */
class TsWriter(private val out: OutputStream) {
    companion object {
        const val PACKET = 188
        const val PMT_PID = 0x1000
        const val VIDEO_PID = 0x100
        const val AUDIO_PID = 0x101
        private const val MASK33 = (1L shl 33) - 1
        /** The PCR runs this far behind the frames' decode times (0.7 s, like ffmpeg's default mux delay). */
        const val PCR_DELAY = 63_000L
        private const val PSI_EVERY = 9_000L // 0.1 s
        private const val PCR_EVERY = 3_600L // 40 ms
        private const val PSI_BACK = 180_000L // 2 s

        fun crc32(data: ByteArray, from: Int, to: Int): Int {
            var crc = -1
            for (i in from until to) {
                crc = crc xor ((data[i].toInt() and 0xFF) shl 24)
                repeat(8) { crc = if (crc < 0) (crc shl 1) xor 0x04C11DB7 else crc shl 1 }
            }
            return crc
        }
    }

    private val cc = IntArray(0x2000)
    private var video: Codec? = null
    private var audio: Codec? = null
    private var version = 0
    private var lastPsi = Long.MIN_VALUE
    private var lastPcr = Long.MIN_VALUE
    private var lastPcrValue = -1L
    /** The last video frame's decode time, and the first sound time written after it: the clock between frames. */
    private var lastVideoDts = Long.MIN_VALUE
    private var audioRef = Long.MIN_VALUE
    private val packet = ByteArray(PACKET)
    var packetsWritten = 0L
        private set

    /** Sets the streams; a change sends a new PMT at once. */
    fun tracks(video: Codec?, audio: Codec?) {
        if (video == this.video && audio == this.audio && lastPsi != Long.MIN_VALUE) return
        if (lastPsi != Long.MIN_VALUE) version = (version + 1) and 0x1F
        this.video = video
        this.audio = audio
        lastPsi = Long.MIN_VALUE
    }

    private val pcrPid get() = if (video != null) VIDEO_PID else AUDIO_PID

    fun video(data: ByteArray, pts: Long, dts: Long, key: Boolean) {
        psi(dts, key)
        lastVideoDts = dts
        audioRef = Long.MIN_VALUE
        pes(VIDEO_PID, 0xE0, data, pts, dts, bounded = false, pcrAt = dts, key = key)
    }

    fun audio(data: ByteArray, pts: Long) {
        // One clock for the tables and the PCR: the video's decode times, carried on by the sound's own times between
        // two video frames (a black picture comes only twice a second, a film's frames can be far apart too).
        val at = when {
            video == null -> pts
            lastVideoDts == Long.MIN_VALUE -> null
            else -> { if (audioRef == Long.MIN_VALUE) audioRef = pts; lastVideoDts + (pts - audioRef).coerceAtLeast(0) }
        }
        psi(at ?: pts, false)
        if (video != null && at != null && lastPcr != Long.MIN_VALUE && at - lastPcr >= PCR_EVERY) clock(at)
        val streamId = when (audio) { Codec.AC3, Codec.EAC3 -> 0xBD; else -> 0xC0 }
        pes(AUDIO_PID, streamId, data, pts, pts, bounded = true, pcrAt = if (video == null) pts else null, key = false)
    }

    /** What's been written goes to the viewer now (the socket's buffer isn't left to fill up first). */
    fun flush() = out.flush()

    /** Only the clock (keeps a waiting player from giving up): a PCR in an otherwise empty packet. */
    fun clock(at: Long) {
        psi(at, false)
        val pcr = (at - PCR_DELAY) and MASK33
        if (lastPcrValue >= 0 && !after(pcr, lastPcrValue)) return // the clock never goes back
        lastPcrValue = pcr
        val p = packet
        p.fill(0xFF.toByte())
        p[0] = 0x47
        p[1] = ((pcrPid shr 8) and 0x1F).toByte()
        p[2] = (pcrPid and 0xFF).toByte()
        p[3] = (0x20 or ((cc[pcrPid] - 1) and 0x0F)).toByte() // adaptation field only: the counter stays at the last packet's
        p[4] = (PACKET - 5).toByte()
        p[5] = 0x10
        writePcr(p, 6, pcr)
        emit()
        lastPcr = at
    }

    /** True when 33-bit clock value [a] is after [b] (they wrap round about every 26 hours). */
    private fun after(a: Long, b: Long): Boolean = ((a - b) and MASK33).let { it != 0L && it < (1L shl 32) }

    private fun psi(at: Long, force: Boolean) {
        // Every 0.1 s of the stream's clock. A time a little before the last one (sound and picture take turns) waits.
        if (!force && lastPsi != Long.MIN_VALUE && at - lastPsi in -PSI_BACK until PSI_EVERY) return
        lastPsi = at
        section(0, pat())
        section(PMT_PID, pmt())
    }

    private fun pat(): ByteArray {
        val b = byteArrayOf(
            0x00, 0xB0.toByte(), 0x0D, 0x00, 0x01, (0xC1 or (version shl 1)).toByte(), 0x00, 0x00,
            0x00, 0x01, (0xE0 or (PMT_PID shr 8)).toByte(), (PMT_PID and 0xFF).toByte(), 0, 0, 0, 0,
        )
        return withCrc(b)
    }

    private fun pmt(): ByteArray {
        val streams = ByteArrayOutputStream()
        fun add(type: Int, pid: Int) {
            streams.write(type); streams.write(0xE0 or (pid shr 8)); streams.write(pid and 0xFF); streams.write(0xF0); streams.write(0x00)
        }
        video?.let { add(it.streamType, VIDEO_PID) }
        audio?.let { add(it.streamType, AUDIO_PID) }
        val s = streams.toByteArray()
        val len = 9 + s.size + 4
        val head = byteArrayOf(
            0x02, (0xB0 or (len shr 8)).toByte(), (len and 0xFF).toByte(), 0x00, 0x01,
            (0xC1 or (version shl 1)).toByte(), 0x00, 0x00,
            (0xE0 or (pcrPid shr 8)).toByte(), (pcrPid and 0xFF).toByte(), 0xF0.toByte(), 0x00,
        )
        return withCrc(head + s + ByteArray(4))
    }

    private fun withCrc(b: ByteArray): ByteArray {
        val crc = crc32(b, 0, b.size - 4)
        b[b.size - 4] = (crc ushr 24).toByte(); b[b.size - 3] = (crc ushr 16).toByte()
        b[b.size - 2] = (crc ushr 8).toByte(); b[b.size - 1] = crc.toByte()
        return b
    }

    private fun section(pid: Int, body: ByteArray) {
        val p = packet
        p.fill(0xFF.toByte())
        p[0] = 0x47
        p[1] = (0x40 or (pid shr 8)).toByte()
        p[2] = (pid and 0xFF).toByte()
        p[3] = (0x10 or next(pid)).toByte()
        p[4] = 0 // pointer field
        System.arraycopy(body, 0, p, 5, body.size)
        emit()
    }

    private fun next(pid: Int): Int { val c = cc[pid]; cc[pid] = (c + 1) and 0x0F; return c }

    private fun writeTs(b: ByteArray, at: Int, marker: Int, ts: Long) {
        val t = ts and MASK33
        b[at] = ((marker shl 4) or (((t shr 30) and 0x07).toInt() shl 1) or 1).toByte()
        b[at + 1] = (t shr 22).toByte()
        b[at + 2] = ((((t shr 15) and 0x7F).toInt() shl 1) or 1).toByte()
        b[at + 3] = (t shr 7).toByte()
        b[at + 4] = (((t and 0x7F).toInt() shl 1) or 1).toByte()
    }

    private fun writePcr(b: ByteArray, at: Int, base: Long) {
        b[at] = (base shr 25).toByte()
        b[at + 1] = (base shr 17).toByte()
        b[at + 2] = (base shr 9).toByte()
        b[at + 3] = (base shr 1).toByte()
        b[at + 4] = (((base and 1).toInt() shl 7) or 0x7E).toByte()
        b[at + 5] = 0
    }

    private fun pes(pid: Int, streamId: Int, data: ByteArray, pts: Long, dts: Long, bounded: Boolean, pcrAt: Long?, key: Boolean) {
        val both = dts != pts
        val headLen = if (both) 10 else 5
        val header = ByteArray(9 + headLen)
        header[2] = 1; header[3] = streamId.toByte()
        val pesLen = 3 + headLen + data.size
        if (bounded && pesLen <= 0xFFFF) { header[4] = (pesLen shr 8).toByte(); header[5] = pesLen.toByte() }
        header[6] = 0x84.toByte() // data alignment
        header[7] = (if (both) 0xC0 else 0x80).toByte()
        header[8] = headLen.toByte()
        writeTs(header, 9, if (both) 3 else 2, pts)
        if (both) writeTs(header, 14, 1, dts)
        val payload = header + data
        var pos = 0
        var first = true
        while (pos < payload.size) {
            val p = packet
            p[0] = 0x47
            p[1] = ((if (first) 0x40 else 0) or (pid shr 8)).toByte()
            p[2] = (pid and 0xFF).toByte()
            var pcr: Long? = null
            if (first && pcrAt != null && pid == pcrPid && (lastPcr == Long.MIN_VALUE || pcrAt - lastPcr !in 0 until PCR_EVERY)) {
                val value = (pcrAt - PCR_DELAY) and MASK33
                if (lastPcrValue < 0 || after(value, lastPcrValue)) { pcr = value; lastPcr = pcrAt; lastPcrValue = value }
            }
            // A key frame's first packet says so (random access), with or without a PCR in it.
            val afMin = if (pcr != null) 8 else if (first && key) 2 else 0
            val room = PACKET - 4 - afMin
            val take = minOf(room, payload.size - pos)
            val af = if (afMin > 0 || take < PACKET - 4) PACKET - 4 - take else 0 // adaptation field incl. its length byte
            p[3] = ((if (af > 0) 0x30 else 0x10) or next(pid)).toByte()
            var at = 4
            if (af > 0) {
                p[4] = (af - 1).toByte()
                if (af > 1) {
                    p[5] = (if (pcr != null) 0x10 else 0x00).let { if (first && key) it or 0x40 else it }.toByte()
                    var i = 6
                    if (pcr != null) { writePcr(p, 6, pcr); i = 12 }
                    while (i < 4 + af) p[i++] = 0xFF.toByte()
                }
                at = 4 + af
            }
            System.arraycopy(payload, pos, p, at, take)
            pos += take
            first = false
            emit()
        }
    }

    private fun emit() {
        out.write(packet)
        packetsWritten++
    }
}

/** Turns the file reader's frames into what goes into the stream. */
object Frames {
    private val H264_AUD = byteArrayOf(0, 0, 0, 1, 0x09, 0xF0.toByte())
    private val HEVC_AUD = byteArrayOf(0, 0, 0, 1, 0x46, 0x01, 0x50)

    fun startsWithStartCode(b: ByteArray): Boolean =
        (b.size >= 4 && b[0] == 0.toByte() && b[1] == 0.toByte() && b[2] == 0.toByte() && b[3] == 1.toByte()) ||
            (b.size >= 3 && b[0] == 0.toByte() && b[1] == 0.toByte() && b[2] == 1.toByte())

    /** 4-byte length-prefixed NAL units (MP4 style) to start codes; frames that already have them stay. */
    fun annexB(b: ByteArray): ByteArray {
        if (startsWithStartCode(b)) return b
        val out = ByteArrayOutputStream(b.size + 16)
        var i = 0
        while (i + 4 <= b.size) {
            val n = ((b[i].toInt() and 0xFF) shl 24) or ((b[i + 1].toInt() and 0xFF) shl 16) or ((b[i + 2].toInt() and 0xFF) shl 8) or (b[i + 3].toInt() and 0xFF)
            i += 4
            if (n <= 0 || i + n > b.size) return b // not length-prefixed after all
            out.write(byteArrayOf(0, 0, 0, 1)); out.write(b, i, n)
            i += n
        }
        return out.toByteArray()
    }

    /** A video frame: access unit delimiter, the parameter sets before a key frame, then the frame. */
    fun video(f: TrackFormat, data: ByteArray, key: Boolean): ByteArray {
        val out = ByteArrayOutputStream(data.size + 128)
        out.write(if (f.codec == Codec.HEVC) HEVC_AUD else H264_AUD)
        if (key) f.csd.forEach { out.write(annexB(it)) }
        out.write(annexB(data))
        return out.toByteArray()
    }

    private val RATES = intArrayOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350)

    /** What an AAC track's set-up bytes (AudioSpecificConfig) say: [profile] as ADTS wants it (object type − 1). */
    class AacConfig(val profile: Int, val rateIndex: Int, val channels: Int)

    /**
     * Reads an AudioSpecificConfig. HE-AAC (object types 5 and 29, "SBR"/"PS" written out) is plain AAC LC underneath:
     * ADTS carries that, at the core's sampling rate (the first one in the config), and the decoder finds the rest in
     * the frames. Null when the bytes are too short or the rate isn't one of the 13 standard ones.
     */
    fun aacConfig(asc: ByteArray?): AacConfig? {
        if (asc == null || asc.size < 2) return null
        var bit = 0
        fun bits(n: Int): Int {
            var v = 0
            repeat(n) {
                val byte = asc.getOrNull(bit shr 3)?.toInt() ?: 0
                v = (v shl 1) or ((byte shr (7 - (bit and 7))) and 1)
                bit++
            }
            return v
        }
        var type = bits(5)
        if (type == 31) type = 32 + bits(6)
        val rate = bits(4)
        if (rate == 15) return null // a rate written out in full: the track's own figures are used
        val channels = bits(4)
        val profile = when (type) {
            5, 29 -> 1 // HE-AAC: LC inside
            in 1..4 -> type - 1
            else -> 1
        }
        if (rate > 12) return null
        return AacConfig(profile, rate, channels)
    }

    /** A sound frame: AAC gets the 7-byte ADTS header a TS stream needs; others go as they are. */
    fun audio(f: TrackFormat, data: ByteArray): ByteArray {
        if (f.codec != Codec.AAC) return data
        if (data.size >= 2 && data[0] == 0xFF.toByte() && (data[1].toInt() and 0xF0) == 0xF0) return data // already ADTS
        var profile = 1 // AAC LC
        var rateIndex = RATES.indexOf(f.sampleRate).takeIf { it >= 0 } ?: 3
        var channels = f.channels.coerceIn(1, 7)
        aacConfig(f.csd.firstOrNull())?.let { c ->
            profile = c.profile
            rateIndex = c.rateIndex
            if (c.channels in 1..7) channels = c.channels
        }
        val len = data.size + 7
        val h = byteArrayOf(
            0xFF.toByte(), 0xF1.toByte(),
            ((profile shl 6) or (rateIndex shl 2) or ((channels shr 2) and 1)).toByte(),
            (((channels and 3) shl 6) or (len shr 11)).toByte(),
            (len shr 3).toByte(),
            (((len and 7) shl 5) or 0x1F).toByte(),
            0xFC.toByte(),
        )
        return h + data
    }
}
