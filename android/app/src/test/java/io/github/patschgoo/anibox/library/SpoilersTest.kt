package io.github.patschgoo.anibox.library

import io.github.patschgoo.anibox.sync.Library
import io.github.patschgoo.anibox.sync.LibraryParser
import io.github.patschgoo.anibox.sync.LibraryResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spoiler-free mode, Labs and subtitle timing per show (0.35.0, like the PC's 1.63). */
class SpoilersTest {
    @Test fun ownChoiceWinsOverThePc() {
        assertTrue(Spoilers.pick("", true))
        assertFalse(Spoilers.pick("", false))
        assertTrue(Spoilers.pick("on", false))
        assertFalse(Spoilers.pick("off", true))
    }

    @Test fun onlyUnwatchedEpisodesAreHidden() {
        assertTrue(Spoilers.hide(enabled = true, watched = false, revealed = false))
        assertFalse(Spoilers.hide(enabled = true, watched = true, revealed = false))
        assertFalse(Spoilers.hide(enabled = true, watched = false, revealed = true))
        assertFalse(Spoilers.hide(enabled = false, watched = false, revealed = false))
        assertEquals("Episode 5", Spoilers.head("Episode 5", "The Secret", true))
        assertEquals("Episode 5 · The Secret", Spoilers.head("Episode 5", "The Secret", false))
        assertEquals("Episode 5", Spoilers.head("Episode 5", "", false))
    }

    @Test fun subtitleTiming() {
        assertEquals(0.3, SubDelay.step(0.2, SubDelay.STEP), 0.0)  // no 0.30000000000000004
        assertEquals(-0.1, SubDelay.step(0.0, -SubDelay.STEP), 0.0)
        assertEquals(0.0, SubDelay.step(0.1, -SubDelay.STEP), 0.0)
        assertEquals(600.0, SubDelay.clean(1e9), 0.0)
        assertEquals(0.0, SubDelay.clean(Double.NaN), 0.0)
        assertEquals(0.4, SubDelay.effective(null, 0.4), 0.0)  // the PC's when this device has none
        assertEquals(0.0, SubDelay.effective(0.0, 0.4), 0.0)  // reset here wins
        assertEquals(-1.2, SubDelay.effective(-1.2, 0.4), 0.0)
        assertEquals("0.4", SubDelay.amount(0.4))
        assertEquals("1.25", SubDelay.amount(-1.25))
        assertEquals("2", SubDelay.amount(2.0))
    }

    private fun ok(text: String): Library = (LibraryParser.parse(text) as LibraryResult.Ok).library

    @Test fun libraryJsonCarriesThePcsChoices() {
        val lib = ok(
            """{"format": 1, "prefs": {"audioLangs": ["jpn"], "subLangs": [], "subs": "auto", "spoilerFree": true, "labs": false},
               "shows": [{"id": "Anime\\A", "subDelay": 0.4, "episodes": []}, {"id": "Anime\\B", "subDelay": "x", "episodes": []},
                         {"id": "Anime\\C", "episodes": []}]}""",
        )
        assertTrue(lib.prefs!!.spoilerFree)
        assertFalse(lib.prefs!!.labs)
        assertEquals(listOf(0.4, 0.0, 0.0), lib.shows.map { it.subDelay })
        val old = ok("""{"format": 1, "prefs": {"audioLangs": [], "subLangs": [], "subs": "on"}, "shows": []}""")
        assertFalse(old.prefs!!.spoilerFree)  // an older PC: spoilers shown, Labs on
        assertTrue(old.prefs!!.labs)
    }

    @Test fun countsAsWatchedFollowsThePc() {
        // review LOGIC-010: 80 % set on the PC; 95 % from an older PC or a value out of range
        val lib = ok("""{"format": 1, "prefs": {"audioLangs": [], "subLangs": [], "subs": "auto", "watchedAt": 80, "watchedAtOn": "Study-PC"}, "shows": []}""")
        assertEquals(0.8, io.github.patschgoo.anibox.sync.ProgressStore.watchedAtFrom(lib.prefs), 1e-9)
        assertEquals("Study-PC", lib.prefs!!.watchedAtOn)
        val old = ok("""{"format": 1, "prefs": {"audioLangs": [], "subLangs": [], "subs": "on"}, "shows": []}""")
        assertEquals(0.95, io.github.patschgoo.anibox.sync.ProgressStore.watchedAtFrom(old.prefs), 1e-9)
        val odd = ok("""{"format": 1, "prefs": {"audioLangs": [], "subLangs": [], "subs": "on", "watchedAt": 20}, "shows": []}""")
        assertEquals(0.95, io.github.patschgoo.anibox.sync.ProgressStore.watchedAtFrom(odd.prefs), 1e-9)
    }
}
