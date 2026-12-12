package io.github.patschgoo.anibox.player

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 0.81.0: openings and endings found by comparing the sound of a show's episodes, on this device (the PC's
 * introdetect.py, "bands" method; the matching is the same, ported line by line). The pure part: band powers from
 * mono samples, the 31-bit values every 0.1 s, shared parts of two episodes, the part most partners agree on.
 * [SkipFinder] reads the files and keeps the results.
 *
 * The PC gets its band powers from ffmpeg's band-pass filters; here they come from a short FFT every 10 ms. The
 * values aren't the PC's to the bit, so prints are never compared across devices, only episodes of one show on one
 * device with each other.
 */
object SoundSkip {
    const val OPENING = "opening"
    const val ENDING = "ending"
    val KINDS = listOf(OPENING, ENDING)

    const val BAND_COUNT = 16
    const val RATE = 16_000
    const val BAND_LOW = 150.0
    const val BAND_HIGH = 3400.0
    const val ENVELOPE_RATE = 100
    const val BAND_HOP = 0.1
    const val BAND_SILENCE = 1e-7
    const val BAND_LEAD = -0.25
    const val BAND_TAIL = 0.1
    const val WINDOW = 8
    private const val FFT = 1024

    class Params(
        /** Longer than the PC's 6/5 min: TV recordings start and end with a few minutes of other programmes. */
        val startWindow: Double = 480.0,
        val endWindow: Double = 420.0,
        val opening: Pair<Double, Double> = 45.0 to 115.0,
        val ending: Pair<Double, Double> = 35.0 to 155.0,
        val maxGap: Double = 3.0,
        val minDensity: Double = 0.35,
        val partners: Int = 3,
        val tolerance: Double = 4.0,
        val minConfidence: Double = 0.35,
        val minDuration: Double = 180.0,
        val snapStart: Double = 2.0,
        val snapEnd: Double = 3.0,
        val maxBits: Double = 6.0,
    ) {
        fun bounds(kind: String) = if (kind == OPENING) opening else ending
    }

    val PARAMS = Params()

    /** One window of a file: `values[i]` describes the sound at `offset + i * hop` s; `valid[i]` false = silence. */
    class Print(
        val values: IntArray,
        val valid: BooleanArray,
        val offset: Double,
        val length: Double = values.size * BAND_HOP,
        val hop: Double = BAND_HOP,
        val lead: Double = BAND_LEAD,
        val tail: Double = BAND_TAIL,
    ) {
        val size: Int get() = values.size
        private val first: Int
        private val last: Int
        init {
            var f = -1; var l = -1
            for (i in valid.indices) if (valid[i]) { if (f < 0) f = i; l = i }
            if (f < 0) { first = 0; last = -1 } else { first = f; last = l }
        }

        fun startTime(i: Int): Double = if (i <= first + 2) offset else offset + i * hop + lead
        fun endTime(iEnd: Int): Double = if (iEnd >= last - 1) offset + length else offset + iEnd * hop + tail

        private var idx: Map<Int, IntArray>? = null

        /** Both 16-bit halves of every value -> where they occur (very common halves left out). */
        fun index(): Map<Int, IntArray> {
            idx?.let { return it }
            val m = HashMap<Int, MutableList<Int>>()
            for (i in values.indices) if (valid[i]) {
                val v = values[i]
                m.getOrPut(v and 0xFFFF) { ArrayList() }.add(i)
                m.getOrPut(0x10000 or ((v ushr 16) and 0xFFFF)) { ArrayList() }.add(i)
            }
            val limit = max(8, values.size / 200)
            val out = HashMap<Int, IntArray>()
            for ((k, p) in m) if (p.size <= limit) out[k] = p.toIntArray()
            idx = out
            return out
        }
    }

    // -- band powers ---------------------------------------------------------------------------------------------

    private val window = DoubleArray(FFT) { 0.5 - 0.5 * cos(2 * PI * it / FFT) }
    private val windowPower = window.sumOf { it * it }
    private val edges = DoubleArray(BAND_COUNT + 1) { BAND_LOW * (BAND_HIGH / BAND_LOW).pow(it.toDouble() / BAND_COUNT) }
    private val binOf = IntArray(FFT / 2 + 1) { k ->
        val f = k * RATE.toDouble() / FFT
        var b = -1
        for (i in 0 until BAND_COUNT) if (f >= edges[i] && f < edges[i + 1]) { b = i; break }
        b
    }

    /**
     * Band powers of [mono] (RATE Hz, -1..1): [BAND_COUNT] values per 1/100 s, interleaved, like the PC's ffmpeg
     * graph gives them (the mean square of the band's part of the signal).
     */
    fun envelope(mono: FloatArray, count: Int = mono.size): FloatArray {
        val step = RATE / ENVELOPE_RATE
        val frames = if (count < step) 0 else count / step
        val out = FloatArray(frames * BAND_COUNT)
        val re = DoubleArray(FFT)
        val im = DoubleArray(FFT)
        val scale = 2.0 / (FFT * windowPower)
        for (t in 0 until frames) {
            val centre = t * step + step / 2
            val from = centre - FFT / 2
            for (i in 0 until FFT) {
                val j = from + i
                re[i] = if (j in 0 until count) mono[j] * window[i] else 0.0
                im[i] = 0.0
            }
            fft(re, im)
            for (k in 1 until FFT / 2) {
                val b = binOf[k]
                if (b >= 0) out[t * BAND_COUNT + b] += ((re[k] * re[k] + im[k] * im[k]) * scale).toFloat()
            }
        }
        return out
    }

    private fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t }
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * PI / len
            val wr = cos(ang); val wi = sin(ang)
            var i = 0
            while (i < n) {
                var cr = 1.0; var ci = 0.0
                for (k in 0 until len / 2) {
                    val ar = re[i + k + len / 2] * cr - im[i + k + len / 2] * ci
                    val ai = re[i + k + len / 2] * ci + im[i + k + len / 2] * cr
                    re[i + k + len / 2] = re[i + k] - ar; im[i + k + len / 2] = im[i + k] - ai
                    re[i + k] += ar; im[i + k] += ai
                    val nr = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = nr
                }
                i += len
            }
            len = len shl 1
        }
    }

    /** Band powers -> 31-bit values every 0.1 s and whether each can be compared (introdetect.band_values). */
    fun bandValues(env: FloatArray, bands: Int = BAND_COUNT): Pair<IntArray, BooleanArray> {
        val step = (ENVELOPE_RATE * BAND_HOP).roundToInt()
        val n = env.size / bands
        val frames = n / step
        if (frames < 3) return IntArray(0) to BooleanArray(0)
        val blocks = Array(bands) { b -> DoubleArray(frames) { k -> var s = 0.0; for (x in k * step until (k + 1) * step) s += env[x * bands + b]; s } }
        val logs = Array(frames) { DoubleArray(bands) }
        val power = DoubleArray(frames)
        for (t in 0 until frames) {
            val lo = max(0, t - 1); val hi = min(frames, t + 2)
            var total = 0.0
            for (b in 0 until bands) {
                var s = 0.0
                for (x in lo until hi) s += blocks[b][x]
                val e = max(0.0, s) / ((hi - lo) * step)
                total += e
                logs[t][b] = ln(e + 1e-12)
            }
            power[t] = total / bands
        }
        val values = IntArray(frames)
        val valid = BooleanArray(frames)
        for (t in 2 until frames) {
            val cur = logs[t]; val back = logs[t - 2]
            var v = 0
            for (b in 0 until bands - 1) if ((cur[b] - cur[b + 1]) - (back[b] - back[b + 1]) > 0) v = v or (1 shl b)
            val level = (cur.sum() - back.sum()) / bands
            for (b in 0 until bands) if (cur[b] - back[b] > level) v = v or (1 shl (bands - 1 + b))
            values[t] = v
            valid[t] = power[t] > BAND_SILENCE && power[t - 2] > BAND_SILENCE
        }
        return values to valid
    }

    /** The print of [mono] read from [offset] s of its file. */
    fun print(mono: FloatArray, count: Int, offset: Double): Print {
        val (v, ok) = bandValues(envelope(mono, count))
        return Print(v, ok, offset, count.toDouble() / RATE)
    }

    // -- matching ------------------------------------------------------------------------------------------------

    data class Run(val start: Int, val end: Int, val count: Int)

    fun runsAt(a: Print, b: Print, d: Int, maxMean: Double, gap: Int, window: Int = WINDOW): List<Run> {
        val lo = max(0, -d); val hi = min(a.size, b.size - d)
        if (hi - lo < window) return emptyList()
        val span = hi - lo
        val diffSum = IntArray(span + 1)
        val okSum = IntArray(span + 1)
        var ds = 0; var os = 0
        for (k in 0 until span) {
            val i = k + lo
            if (a.valid[i] && b.valid[i + d]) {
                ds += Integer.bitCount(a.values[i] xor b.values[i + d])
                os += 1
            }
            diffSum[k + 1] = ds; okSum[k + 1] = os
        }
        val half = window / 2
        val need = max(2, window / 2)
        val runs = ArrayList<Run>()
        var start = -1; var last = -1; var count = 0
        for (k in 0 until span) {
            val w0 = max(0, k - half); val w1 = min(span, k - half + window)
            val oks = okSum[w1] - okSum[w0]
            if (oks < need || diffSum[w1] - diffSum[w0] > maxMean * oks) continue
            val i = k + lo
            if (last >= 0 && i - last <= gap) { last = i; count++ } else {
                if (last >= 0) runs.add(Run(start, last + 1, count))
                start = i; last = i; count = 1
            }
        }
        if (last >= 0) runs.add(Run(start, last + 1, count))
        return runs
    }

    /** A part of two episodes that sounds the same: seconds of each, and how well it matched. */
    data class Shared(val aStart: Double, val aEnd: Double, val bStart: Double, val bEnd: Double, val quality: Double)

    fun sharedParts(a: Print, b: Print, bounds: Pair<Double, Double>, p: Params = PARAMS, candidates: Int = 6): List<Shared> {
        if (a.size == 0 || b.size == 0) return emptyList()
        val hop = a.hop
        val idx = b.index()
        val votes = HashMap<Int, Int>()
        for (i in a.values.indices) {
            if (!a.valid[i]) continue
            val v = a.values[i]
            for (key in intArrayOf(v and 0xFFFF, 0x10000 or ((v ushr 16) and 0xFFFF))) {
                idx[key]?.forEach { j -> votes[j - i] = (votes[j - i] ?: 0) + 1 }
            }
        }
        if (votes.isEmpty()) return emptyList()
        val smooth = votes.mapValues { (d, c) -> (votes[d - 1] ?: 0) + c + (votes[d + 1] ?: 0) }
        val picked = ArrayList<Int>()
        for ((d, c) in smooth.entries.sortedWith(compareBy({ -it.value }, { it.key }))) {
            if (c < 5 || picked.size >= candidates) break
            if (picked.all { abs(d - it) > 3 }) picked.add(d)
        }
        val gap = max(1, (p.maxGap / hop).roundToInt())
        val (loLen, hiLen) = bounds
        val found = ArrayList<Shared>()
        for (d0 in picked) {
            var best: Triple<Run, Int, Int>? = null // run, shift, count
            for (d in intArrayOf(d0 - 1, d0, d0 + 1)) {
                for (r in runsAt(a, b, d, p.maxBits, gap)) {
                    val length = (r.end - r.start) * hop
                    if (length < loLen * 0.8 || length > hiLen * 1.1 || r.count.toDouble() / (r.end - r.start) < p.minDensity) continue
                    if (best == null || r.count > best.third) best = Triple(r, d, r.count)
                }
            }
            val (r, d, count) = best ?: continue
            val a0 = a.startTime(r.start); val a1 = a.endTime(r.end)
            val b0 = b.startTime(r.start + d); val b1 = b.endTime(r.end + d)
            if (a1 - a0 !in loLen..hiLen) continue
            val q = count.toDouble() / (r.end - r.start)
            if (found.any { abs(a0 - it.aStart) < p.tolerance && abs(a1 - it.aEnd) < p.tolerance }) continue
            found.add(Shared(r2(a0), r2(a1), r2(b0), r2(b1), Math.round(q * 1000) / 1000.0))
        }
        return found.sortedBy { -(it.aEnd - it.aStart) * it.quality }
    }

    /** The part one episode has, with how sure and how many partners agree. */
    data class Part(val start: Double, val end: Double, val conf: Double, val agree: Int)

    data class Cand(val start: Double, val end: Double, val quality: Double, val partner: Int)

    fun consensus(cands: List<Cand>, partners: Int, p: Params = PARAMS): Part? {
        if (cands.isEmpty() || partners <= 0) return null
        var bestKey: Pair<Int, Double>? = null
        var bestMembers: Map<Int, Cand> = emptyMap()
        for (c0 in cands.sortedBy { -(it.end - it.start) }) {
            val members = HashMap<Int, Cand>()
            for (c in cands) {
                if (abs(c.start - c0.start) <= p.tolerance && abs(c.end - c0.end) <= p.tolerance) {
                    val old = members[c.partner]
                    if (old == null || c.quality > old.quality) members[c.partner] = c
                }
            }
            val support = members.size
            val quality = members.values.sumOf { it.quality } / support
            val key = support to quality
            val bk = bestKey
            if (bk == null || key.first > bk.first || (key.first == bk.first && key.second > bk.second)) { bestKey = key; bestMembers = members }
        }
        val (support, quality) = bestKey ?: return null
        val need = if (partners >= 2) 2 else 1
        val confidence = support.toDouble() / partners * quality
        if (support < need || confidence < p.minConfidence) return null
        val starts = bestMembers.values.map { it.start }.sorted()
        val ends = bestMembers.values.map { it.end }.sorted()
        return Part(r1(median(starts)), r1(median(ends)), Math.round(min(1.0, confidence) * 100) / 100.0, support)
    }

    private fun median(x: List<Double>): Double {
        val mid = x.size / 2
        return if (x.size % 2 == 1) x[mid] else (x[mid - 1] + x[mid]) / 2
    }

    /** The [count] episodes nearest to episode [i] of [n] (alternating after/before). */
    fun pickPartners(n: Int, i: Int, count: Int): List<Int> {
        val out = ArrayList<Int>()
        var step = 1
        while (out.size < count && (i - step >= 0 || i + step < n)) {
            for (j in intArrayOf(i + step, i - step)) if (j in 0 until n && out.size < count) out.add(j)
            step++
        }
        return out
    }

    /** What one episode got: its opening and ending (or null) and with how many episodes it was compared. */
    data class Found(val opening: Part?, val ending: Part?, val partners: Int)

    /**
     * Episodes of one folder, in order: `prints[i][kind]` (null = unreadable). Returns the results of [targets]
     * (introdetect.analyse).
     */
    fun analyse(prints: List<Map<String, Print?>>, durations: List<Double>, targets: Collection<Int>, p: Params = PARAMS): Map<Int, Found> {
        val n = prints.size
        val pairs = HashMap<Triple<String, Int, Int>, List<Shared>>()
        fun pair(kind: String, i: Int, j: Int): List<Triple<Double, Double, Double>> {
            val lo = min(i, j); val hi = max(i, j)
            val got = pairs.getOrPut(Triple(kind, lo, hi)) {
                val pa = prints[lo][kind]; val pb = prints[hi][kind]
                if (pa != null && pb != null) sharedParts(pa, pb, p.bounds(kind), p) else emptyList()
            }
            return got.map { if (i == lo) Triple(it.aStart, it.aEnd, it.quality) else Triple(it.bStart, it.bEnd, it.quality) }
        }
        val readable = (0 until n).filter { prints[it][OPENING] != null || prints[it][ENDING] != null }
        val out = HashMap<Int, Found>()
        for (i in targets) {
            val pos = readable.indexOf(i)
            if (pos < 0) continue
            val partners = pickPartners(readable.size, pos, p.partners).map { readable[it] }
            val result = HashMap<String, Part?>()
            for (kind in KINDS) {
                val cands = ArrayList<Cand>()
                for (j in partners) for ((s, e, q) in pair(kind, i, j)) cands.add(Cand(s, e, q, j))
                var part = consensus(cands, partners.size, p)
                if (part != null && kind == OPENING && part.start <= p.snapStart) part = part.copy(start = 0.0)
                val dur = durations.getOrElse(i) { 0.0 }
                if (part != null && kind == ENDING && dur > 0 && dur - part.end <= p.snapEnd) part = part.copy(end = r1(dur))
                result[kind] = part
            }
            var op = result[OPENING]; var ed = result[ENDING]
            if (op != null && ed != null && op.start < ed.end && ed.start < op.end) { if (op.conf < ed.conf) op = null else ed = null }
            out[i] = Found(op, ed, partners.size)
        }
        return out
    }

    private fun r1(x: Double) = Math.round(x * 10) / 10.0
    private fun r2(x: Double) = Math.round(x * 100) / 100.0

    // -- keeping prints ------------------------------------------------------------------------------------------

    /** A print as bytes (kept so each file is read once): offset, length, then value + valid per point. */
    fun encode(p: Print): ByteArray {
        val buf = java.nio.ByteBuffer.allocate(20 + p.size * 5)
        buf.putInt(1).putDouble(p.offset).putDouble(p.length)
        for (i in 0 until p.size) { buf.putInt(p.values[i]); buf.put(if (p.valid[i]) 1 else 0) }
        return buf.array()
    }

    fun decode(b: ByteArray): Print? = try {
        val buf = java.nio.ByteBuffer.wrap(b)
        if (buf.int != 1) null else {
            val offset = buf.double; val length = buf.double
            val n = buf.remaining() / 5
            val v = IntArray(n); val ok = BooleanArray(n)
            for (i in 0 until n) { v[i] = buf.int; ok[i] = buf.get().toInt() != 0 }
            Print(v, ok, offset, length)
        }
    } catch (_: Exception) {
        null
    }
}
