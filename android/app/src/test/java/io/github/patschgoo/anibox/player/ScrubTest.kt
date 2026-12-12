package io.github.patschgoo.anibox.player

import org.junit.Assert.assertEquals
import org.junit.Test

class ScrubTest {
    @Test
    fun speedsUpTheLongerItIsHeld() {
        assertEquals(2, Scrub.speedFor(0))
        assertEquals(4, Scrub.speedFor(1500))
        assertEquals(8, Scrub.speedFor(3000))
        assertEquals(16, Scrub.speedFor(5000))
        assertEquals(32, Scrub.speedFor(9000))
    }

    @Test
    fun movesForwardAndBackAndStopsAtTheEnds() {
        val f = Scrub(100.0, 1, 1440.0)
        f.tick(1000)
        assertEquals(102.0, f.at, 0.001) // 2× for one second
        val b = Scrub(3.0, -1, 1440.0)
        b.tick(1000); b.tick(1000)
        assertEquals(0.0, b.at, 0.001)
        val end = Scrub(1438.0, 1, 1440.0)
        repeat(20) { end.tick(1000) }
        assertEquals(1439.0, end.at, 0.001)
        assertEquals("32× ▶▶", end.label())
        assertEquals("◀◀ 2×", Scrub(10.0, -1, 100.0).label())
    }

    @Test
    fun skipTimesAreCleaned() {
        assertEquals(30, PlayerKeys.cleanJump(30))
        assertEquals(10, PlayerKeys.cleanJump(7))
    }

    @Test
    fun aHoldStartsWhereTheFirstJumpWent() {
        // 0.76.0: the D-pad's first press jumped to 130 s, the player still says 120 s
        assertEquals(130.0, Scrub.startFrom(120.0, 130.0, 400), 0.0)
        assertEquals(120.0, Scrub.startFrom(120.0, 130.0, Scrub.JUMP_FRESH_MS), 0.0)
        assertEquals(120.0, Scrub.startFrom(120.0, -1.0, 100), 0.0)
    }
}
