package io.github.patschgoo.anibox.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

/** 0.81.0: openings/endings found by sound (SoundSkip, the port of the PC's introdetect.py), on made-up episodes. */
class SoundSkipTest {
    private val rate = SoundSkip.RATE

    /** "Music": every quarter second three random tones (150-3400 Hz) at random loudness, from [seed]. */
    private fun music(seconds: Double, seed: Int): FloatArray {
        val r = Random(seed)
        val n = (seconds * rate).toInt()
        val out = FloatArray(n)
        val step = rate / 4
        var i = 0
        while (i < n) {
            val f = DoubleArray(3) { 150 + r.nextDouble() * 3200 }
            val a = DoubleArray(3) { 0.05 + r.nextDouble() * 0.25 }
            for (k in i until minOf(n, i + step)) {
                var v = 0.0
                for (j in 0 until 3) v += a[j] * sin(2 * PI * f[j] * k / rate)
                out[k] = v.toFloat()
            }
            i += step
        }
        return out
    }

    /** An episode window of [length] s with the shared part ([shared]) at [at] s, the rest its own. */
    private fun episode(length: Double, own: Int, shared: FloatArray, at: Double): FloatArray {
        val out = music(length, own)
        val from = (at * rate).toInt()
        for (k in shared.indices) if (from + k < out.size) out[from + k] = shared[k]
        return out
    }

    private val params = SoundSkip.Params(startWindow = 90.0, endWindow = 90.0, opening = 20.0 to 60.0, ending = 15.0 to 60.0,
        minDuration = 0.0, partners = 3)

    @Test
    fun theSharedOpeningIsFoundInEveryEpisode() {
        val opening = music(40.0, 999)
        val starts = listOf(10.0, 5.0, 22.0, 0.0, 14.0)
        val prints = starts.mapIndexed { i, at ->
            val pcm = episode(90.0, 100 + i, opening, at)
            mapOf(SoundSkip.OPENING to SoundSkip.print(pcm, pcm.size, 0.0), SoundSkip.ENDING to null)
        }
        val got = SoundSkip.analyse(prints, List(5) { 1400.0 }, (0 until 5).toList(), params)
        for ((i, at) in starts.withIndex()) {
            val op = got[i]?.opening
            assertNotNull("episode $i: no opening", op)
            // an opening at the very start snaps to 0:00
            assertTrue("episode $i starts at ${op!!.start}, wanted $at", abs(op.start - at) <= 1.5)
            assertTrue("episode $i ends at ${op.end}, wanted ${at + 40}", abs(op.end - (at + 40)) <= 1.5)
            assertTrue(op.agree >= 2)
        }
    }

    @Test
    fun theEndingWindowKeepsItsOffsetAndReachesTheEnd() {
        val ending = music(30.0, 4242)
        val dur = 1400.0
        val prints = (0 until 4).map { i ->
            // the ending's last 30 s run to the file's end; the window starts 90 s before the end
            val pcm = episode(90.0, 300 + i, ending, 60.0)
            mapOf(SoundSkip.OPENING to null, SoundSkip.ENDING to SoundSkip.print(pcm, pcm.size, dur - 90.0))
        }
        val got = SoundSkip.analyse(prints, List(4) { dur }, listOf(1, 2), params)
        for (i in listOf(1, 2)) {
            val ed = got[i]?.ending
            assertNotNull(ed)
            assertTrue("starts at ${ed!!.start}", abs(ed.start - (dur - 30)) <= 1.5)
            assertEquals(dur, ed.end, 0.01) // runs to the end: snapped to the file's length
        }
    }

    @Test
    fun episodesWithNothingInCommonGetNothing() {
        val prints = (0 until 4).map { i ->
            val pcm = music(90.0, 500 + i)
            mapOf(SoundSkip.OPENING to SoundSkip.print(pcm, pcm.size, 0.0), SoundSkip.ENDING to null)
        }
        val got = SoundSkip.analyse(prints, List(4) { 1400.0 }, (0 until 4).toList(), params)
        for (i in 0 until 4) assertNull(got[i]?.opening)
    }

    @Test
    fun silenceIsNeverCompared() {
        val pcm = FloatArray(rate * 30)
        val p = SoundSkip.print(pcm, pcm.size, 0.0)
        assertTrue(p.valid.none { it })
    }

    @Test
    fun partnersAreTheNearestEpisodes() {
        assertEquals(listOf(3, 1, 4, 0), SoundSkip.pickPartners(10, 2, 4))
        assertEquals(listOf(1, 2, 3), SoundSkip.pickPartners(5, 0, 3))
        assertEquals(listOf(3, 2), SoundSkip.pickPartners(5, 4, 2))
    }

    @Test
    fun keptPrintsReadBackTheSame() {
        val pcm = music(20.0, 7)
        val p = SoundSkip.print(pcm, pcm.size, 12.5)
        val back = SoundSkip.decode(SoundSkip.encode(p))!!
        assertEquals(p.offset, back.offset, 0.0)
        assertEquals(p.length, back.length, 0.0)
        assertTrue(p.values.contentEquals(back.values))
        assertTrue(p.valid.contentEquals(back.valid))
        assertNull(SoundSkip.decode(byteArrayOf(0, 0, 0, 2)))
    }

    @Test
    fun aTwoPartnerAgreementIsNeeded() {
        val c = listOf(SoundSkip.Cand(10.0, 50.0, 0.9, 1))
        assertNull(SoundSkip.consensus(c, 3, params))
        val two = c + SoundSkip.Cand(11.0, 51.0, 0.8, 2)
        val part = SoundSkip.consensus(two, 3, params)!!
        assertEquals(2, part.agree)
        assertEquals(10.5, part.start, 0.01)
    }
}
