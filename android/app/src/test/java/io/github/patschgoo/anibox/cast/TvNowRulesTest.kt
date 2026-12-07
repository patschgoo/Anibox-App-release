package io.github.patschgoo.anibox.cast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.73.0: the "Playing on TV" bar follows CastApp's reports and shows a button at once. */
class TvNowRulesTest {
    @Test fun reportsMoveTheBar() {
        var s = TvNowRules.started("req", "Digimon Adventure", now = 1_000)
        assertTrue(s.active && s.waiting)
        s = TvNowRules.report(s, "started", "Episode 23", "Party Room", 54_000, 1_230_000, now = 2_000)
        assertFalse(s.waiting)
        assertEquals(64_000, s.positionAt(12_000)) // counted on while it plays
        s = TvNowRules.report(s, "paused", null, null, 60_000, 0, now = 8_000)
        assertTrue(s.paused)
        assertEquals(60_000, s.positionAt(50_000)) // paused: stays
        assertEquals("Episode 23", s.episode)
        assertEquals(1_230_000, s.durationMs)
        s = TvNowRules.report(s, "finished", null, null, 1_230_000, 1_230_000, now = 9_000)
        assertTrue(s.waiting)
        // nothing changes once it ended
        assertEquals(TvNowState(), TvNowRules.report(TvNowState(), "started", "x", "y", 1, 2, 3))
    }

    @Test fun buttonsShowAtOnce() {
        var s = TvNowRules.report(TvNowRules.started("req", "Show", 0), "started", "Ep 1", "TV", 30_000, 100_000, now = 0)
        s = TvNowRules.pressed(s, TvNowRules.SEEK_BY, now = 0, byMs = -40_000)
        assertEquals(0, s.positionMs)
        s = TvNowRules.pressed(s, TvNowRules.SEEK_BY, now = 0, byMs = 500_000)
        assertEquals(100_000, s.positionMs)
        s = TvNowRules.pressed(s, TvNowRules.PLAY_PAUSE, now = 0)
        assertTrue(s.paused)
        s = TvNowRules.pressed(s, TvNowRules.NEXT, now = 0)
        assertTrue(s.waiting)
    }

    @Test fun clock() {
        assertEquals("0:05", TvNowRules.time(5_000))
        assertEquals("20:35", TvNowRules.time(1_235_000))
        assertEquals("1:02:03", TvNowRules.time(3_723_000))
    }
}

class CastQueueAfterLostTest {
    @Test fun aLostTvEndsTheList() {
        assertEquals(CastQueue.END, CastQueue.after("failed", 2, 10, "connection_lost"))
        assertEquals(CastQueue.SOON, CastQueue.after("failed", 2, 10, "cannot_play"))
    }
}
