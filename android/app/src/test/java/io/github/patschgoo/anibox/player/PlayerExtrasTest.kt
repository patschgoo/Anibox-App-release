package io.github.patschgoo.anibox.player

import io.github.patschgoo.anibox.sync.SkipMark
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerExtrasTest {
    private val op = SkipMark("opening", 60.0, 150.0)
    private val ed = SkipMark("ending", 1300.0, 1420.0)
    private val marks = listOf(op, ed)

    @Test fun findsThePartPlayingNow() {
        assertNull(PlayerExtras.skipAt(marks, 30.0))
        assertEquals(op, PlayerExtras.skipAt(marks, 60.0))
        assertEquals(op, PlayerExtras.skipAt(marks, 120.0))
        assertNull(PlayerExtras.skipAt(marks, 149.0)) // too little left to skip
        assertEquals(ed, PlayerExtras.skipAt(marks, 1310.0))
    }

    @Test fun unknownKindsAreLeftAlone() {
        assertNull(PlayerExtras.skipAt(listOf(SkipMark("recap", 0.0, 90.0)), 10.0))
    }

    @Test fun autoSkipFollowsTheSettingAndOnlyOnce() {
        assertTrue(PlayerExtras.autoSkip(op, openings = true, endings = false, done = emptySet()))
        assertFalse(PlayerExtras.autoSkip(ed, openings = true, endings = false, done = emptySet()))
        assertFalse(PlayerExtras.autoSkip(op, openings = true, endings = true, done = setOf(60.0)))
    }

    @Test fun anEndingAtTheEndCountsAsTheEnd() {
        assertTrue(PlayerExtras.endingIsEnd(ed, 1430.0))
        assertFalse(PlayerExtras.endingIsEnd(ed, 1500.0))
        assertFalse(PlayerExtras.endingIsEnd(op, 160.0))
    }

    @Test fun aPreviewCountsAsTheEndOnlyWhenItReachesIt() {
        assertTrue(PlayerExtras.endingIsEnd(SkipMark("preview", 1400.0, 1440.0), 1440.0))
        assertFalse(PlayerExtras.endingIsEnd(SkipMark("preview", 600.0, 660.0), 1440.0))
    }

    @Test fun asksAfterThreeEpisodesInARow() {
        assertFalse(PlayerExtras.askStillWatching(2))
        assertTrue(PlayerExtras.askStillWatching(3))
    }
}
