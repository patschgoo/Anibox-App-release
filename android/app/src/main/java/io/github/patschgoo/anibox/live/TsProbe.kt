package io.github.patschgoo.anibox.live

import java.io.ByteArrayOutputStream

/**
 * Looks at a few seconds of a live stream the way a TV would ("Test the tuner"): the streams the programme table
 * names, whether packets are missing, how regularly the clock (PCR) comes, the picture's size and the bit rate.
 * Only reads the bytes it's given; no Android classes, so the JVM tests check it.
 */
object TsProbe {
    class Result(
        val bytes: Int,
        val packets: Int,
        /** Bytes that weren't whole packets starting with the sync byte. */
        val lostSync: Int,
        /** The table's stream types (0x1B H.264, 0x24 HEVC, 0x0F AAC …) by PID; empty = no table seen. */
        val streams: Map<Int, Int>,
        val pmtVersions: Int,
        val videoFrames: Int,
        val keyFrames: Int,
        val audioFrames: Int,
        val width: Int,
        val height: Int,
        val pcrs: Int,
        /** The longest wait between two clock values, in ms (a TV wants one at least every 100 ms). */
        val pcrMaxGapMs: Int,
        val pcrBackwards: Int,
        /** Seconds of programme between the first and the last clock value. */
        val seconds: Double,
        val continuityErrors: Int,
    ) {
        val video: Int? get() = streams.entries.firstOrNull { it.value == 0x1B || it.value == 0x24 }?.value
        val audio: Int? get() = streams.entries.firstOrNull { it.value in setOf(0x0F, 0x81, 0x87, 0x03, 0x04) }?.value
        val kbit: Int get() = if (seconds > 0.2) (bytes * 8 / seconds / 1000).toInt() else 0
        val pcrOk: Boolean get() = pcrs >= 2 && pcrBackwards == 0 && pcrMaxGapMs <= 150
        /** A stream Plex can play: both streams named and arriving, a key frame, a steady clock, nothing missing. */
        val ok: Boolean
            get() = lostSync == 0 && video != null && audio != null && keyFrames > 0 && audioFrames > 0 && pcrOk && continuityErrors == 0

        fun videoName(): String = when (video) { 0x1B -> "H.264"; 0x24 -> "HEVC"; else -> "" }
        fun audioName(): String = when (audio) { 0x0F -> "AAC"; 0x81 -> "AC-3"; 0x87 -> "E-AC-3"; 0x03, 0x04 -> "MP3"; else -> "" }
    }

    fun read(data: ByteArray): Result {
        var at = 0
        var lost = 0
        var packets = 0
        val streams = LinkedHashMap<Int, Int>()
        val versions = HashSet<Int>()
        var pmtPid = -1
        val cc = HashMap<Int, Int>()
        var ccErrors = 0
        var pcrs = 0
        var firstPcr = -1L
        var lastPcr = -1L
        var maxGap = 0L
        var back = 0
        var videoFrames = 0
        var keys = 0
        var audioFrames = 0
        var width = 0
        var height = 0
        val videoPes = ByteArrayOutputStream()
        var videoType = 0

        fun endVideoPes() {
            if (width == 0 && videoPes.size() > 0) size(videoPes.toByteArray(), videoType)?.let { width = it.first; height = it.second }
            videoPes.reset()
        }

        while (at + TsWriter.PACKET <= data.size) {
            if (data[at] != 0x47.toByte()) { lost++; at++; continue }
            val p = at
            at += TsWriter.PACKET
            packets++
            val pid = ((data[p + 1].toInt() and 0x1F) shl 8) or (data[p + 2].toInt() and 0xFF)
            val start = data[p + 1].toInt() and 0x40 != 0
            val afc = (data[p + 3].toInt() shr 4) and 3
            val counter = data[p + 3].toInt() and 0x0F
            var body = p + 4
            var key = false
            if (afc and 2 != 0) {
                val len = data[p + 4].toInt() and 0xFF
                if (len > 0) {
                    val flags = data[p + 5].toInt()
                    key = flags and 0x40 != 0
                    if (flags and 0x10 != 0 && len >= 7) {
                        val v = ((data[p + 6].toLong() and 0xFF) shl 25) or ((data[p + 7].toLong() and 0xFF) shl 17) or
                            ((data[p + 8].toLong() and 0xFF) shl 9) or ((data[p + 9].toLong() and 0xFF) shl 1) or ((data[p + 10].toLong() and 0x80) shr 7)
                        if (firstPcr < 0) firstPcr = v
                        if (lastPcr >= 0) {
                            val d = v - lastPcr
                            if (d < 0) back++ else if (d > maxGap) maxGap = d
                        }
                        lastPcr = v
                        pcrs++
                    }
                }
                body = p + 5 + len
            }
            if (afc and 1 == 0 || body >= p + TsWriter.PACKET) continue
            cc[pid]?.let { if (((it + 1) and 0x0F) != counter) ccErrors++ }
            cc[pid] = counter
            val end = p + TsWriter.PACKET
            when {
                pid == 0 && start -> {
                    val s = body + 1 + (data[body].toInt() and 0xFF)
                    if (s + 12 <= end && data[s] == 0.toByte()) pmtPid = ((data[s + 10].toInt() and 0x1F) shl 8) or (data[s + 11].toInt() and 0xFF)
                }
                pid == pmtPid && start -> {
                    val s = body + 1 + (data[body].toInt() and 0xFF)
                    if (s + 12 <= end && data[s] == 2.toByte()) {
                        val len = ((data[s + 1].toInt() and 0x0F) shl 8) or (data[s + 2].toInt() and 0xFF)
                        versions += (data[s + 5].toInt() shr 1) and 0x1F
                        val info = ((data[s + 10].toInt() and 0x0F) shl 8) or (data[s + 11].toInt() and 0xFF)
                        var i = s + 12 + info
                        val stop = minOf(end, s + 3 + len - 4)
                        streams.clear()
                        while (i + 5 <= stop) {
                            val type = data[i].toInt() and 0xFF
                            val ep = ((data[i + 1].toInt() and 0x1F) shl 8) or (data[i + 2].toInt() and 0xFF)
                            streams[ep] = type
                            i += 5 + (((data[i + 3].toInt() and 0x0F) shl 8) or (data[i + 4].toInt() and 0xFF))
                        }
                    }
                }
                streams[pid] == 0x1B || streams[pid] == 0x24 -> {
                    if (start) { endVideoPes(); videoFrames++; if (key) keys++; videoType = streams[pid]!! }
                    if (width == 0 && videoPes.size() < 64 * 1024) videoPes.write(data, body, end - body)
                }
                streams.containsKey(pid) -> if (start) audioFrames++
            }
        }
        endVideoPes()
        lost += data.size - at
        return Result(
            data.size, packets, lost, streams, versions.size, videoFrames, keys, audioFrames, width, height, pcrs,
            (maxGap / 90).toInt(), back, if (firstPcr >= 0) (lastPcr - firstPcr) / 90_000.0 else 0.0, ccErrors,
        )
    }

    /** Reads bits (with H.264's/HEVC's "emulation prevention" bytes taken out first). */
    private class Bits(raw: ByteArray, from: Int, to: Int) {
        private val b: ByteArray
        private var at = 0

        init {
            val out = ByteArrayOutputStream(to - from)
            var zeros = 0
            for (i in from until to) {
                val v = raw[i].toInt() and 0xFF
                if (zeros >= 2 && v == 3) { zeros = 0; continue }
                zeros = if (v == 0) zeros + 1 else 0
                out.write(v)
            }
            b = out.toByteArray()
        }

        fun bit(): Int {
            if (at shr 3 >= b.size) throw IndexOutOfBoundsException()
            val v = (b[at shr 3].toInt() shr (7 - (at and 7))) and 1
            at++
            return v
        }

        fun bits(n: Int): Int { var v = 0; repeat(n) { v = (v shl 1) or bit() }; return v }
        fun skip(n: Int) { at += n }

        /** An unsigned Exp-Golomb number. */
        fun ue(): Int {
            var zeros = 0
            while (bit() == 0) { if (++zeros > 31) throw IndexOutOfBoundsException() }
            return (1 shl zeros) - 1 + if (zeros > 0) bits(zeros) else 0
        }

        fun se(): Int { val k = ue(); return if (k and 1 == 1) (k + 1) / 2 else -(k / 2) }
    }

    /** The picture's size from the first sequence parameter set in [pes] (a video frame with its PES header), or null. */
    fun size(pes: ByteArray, streamType: Int): Pair<Int, Int>? {
        var i = 0
        while (i + 4 < pes.size) {
            if (pes[i] == 0.toByte() && pes[i + 1] == 0.toByte() && pes[i + 2] == 1.toByte()) {
                val nal = i + 3
                var end = pes.size
                var j = nal
                while (j + 2 < pes.size) {
                    if (pes[j] == 0.toByte() && pes[j + 1] == 0.toByte() && pes[j + 2] == 1.toByte()) { end = j; break }
                    j++
                }
                try {
                    if (streamType == 0x1B && (pes[nal].toInt() and 0x1F) == 7) return h264Size(Bits(pes, nal + 1, end))
                    if (streamType == 0x24 && ((pes[nal].toInt() shr 1) and 0x3F) == 33) return hevcSize(Bits(pes, nal + 2, end))
                } catch (_: Exception) {
                    return null
                }
                i = nal
            } else {
                i++
            }
        }
        return null
    }

    private fun h264Size(b: Bits): Pair<Int, Int> {
        val profile = b.bits(8)
        b.skip(16)
        b.ue() // id
        var chroma = 1
        if (profile in setOf(100, 110, 122, 244, 44, 83, 86, 118, 128, 138, 139, 134, 135)) {
            chroma = b.ue()
            if (chroma == 3) b.skip(1)
            b.ue(); b.ue(); b.skip(1)
            if (b.bit() == 1) { // scaling lists
                for (n in 0 until if (chroma != 3) 8 else 12) {
                    if (b.bit() == 1) {
                        var last = 8
                        var next = 8
                        for (k in 0 until if (n < 6) 16 else 64) {
                            if (next != 0) next = (last + b.se() + 256) % 256
                            last = if (next == 0) last else next
                        }
                    }
                }
            }
        }
        b.ue() // log2_max_frame_num
        val poc = b.ue()
        if (poc == 0) b.ue() else if (poc == 1) {
            b.skip(1); b.se(); b.se()
            repeat(b.ue()) { b.se() }
        }
        b.ue(); b.skip(1)
        val w = (b.ue() + 1) * 16
        val mapUnits = b.ue() + 1
        val frameOnly = b.bit()
        val h = (2 - frameOnly) * mapUnits * 16
        if (frameOnly == 0) b.skip(1)
        b.skip(1)
        var cropX = 0
        var cropY = 0
        if (b.bit() == 1) {
            val l = b.ue(); val r = b.ue(); val t = b.ue(); val bo = b.ue()
            val ux = if (chroma == 0 || chroma == 3) 1 else 2
            val uy = (if (chroma == 1) 2 else 1) * (2 - frameOnly)
            cropX = (l + r) * ux; cropY = (t + bo) * uy
        }
        return (w - cropX) to (h - cropY)
    }

    private fun hevcSize(b: Bits): Pair<Int, Int> {
        b.skip(4)
        val sub = b.bits(3)
        b.skip(1)
        b.skip(96) // general profile, tier and level
        if (sub > 0) {
            val profilePresent = BooleanArray(sub)
            val levelPresent = BooleanArray(sub)
            for (i in 0 until sub) { profilePresent[i] = b.bit() == 1; levelPresent[i] = b.bit() == 1 }
            b.skip(2 * (8 - sub))
            for (i in 0 until sub) { if (profilePresent[i]) b.skip(88); if (levelPresent[i]) b.skip(8) }
        }
        b.ue()
        val chroma = b.ue()
        if (chroma == 3) b.skip(1)
        var w = b.ue()
        var h = b.ue()
        if (b.bit() == 1) {
            val l = b.ue(); val r = b.ue(); val t = b.ue(); val bo = b.ue()
            val ux = if (chroma == 1 || chroma == 2) 2 else 1
            val uy = if (chroma == 1) 2 else 1
            w -= (l + r) * ux; h -= (t + bo) * uy
        }
        return w to h
    }
}
