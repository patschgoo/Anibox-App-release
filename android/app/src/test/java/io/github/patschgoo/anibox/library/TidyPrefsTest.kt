package io.github.patschgoo.anibox.library

import io.github.patschgoo.anibox.ui.SiteLinks
import io.github.patschgoo.anibox.ui.seasonSteps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 0.69.0 (map I62): the Mediathek's remembered choice, Continue watching's hidden shows, the site links, season steps. */
class TidyPrefsTest {
    @Test fun choiceRoundTrips() {
        val c = LibraryChoice(Kind.DOCUMENTARIES, "", "Docs", Sort.YEAR, WatchState.WATCHING, "SHIELD")
        assertEquals(c, LibraryChoice.decode(c.encode()))
    }

    @Test fun emptyOrBrokenChoiceIsAll() {
        assertEquals(LibraryChoice(), LibraryChoice.decode(""))
        assertNull(LibraryChoice.decode("NOPE").kind)
        assertEquals(Sort.TITLE, LibraryChoice.decode("ANIME\u001f\u001f\u001fBAD").sort)
    }

    @Test fun hiddenRoundTripsAndSkipsBrokenParts() {
        val m = ContinueHidden.hide(emptyMap(), "Anime\\Example Show", 1700000000.5)
        assertEquals(m, ContinueHidden.decode(ContinueHidden.encode(m)))
        assertEquals(mapOf("a" to 2.0), ContinueHidden.decode("a=2,=5,b=x,c"))
    }

    @Test fun siteLinks() {
        assertEquals("https://myanimelist.net/anime/5114", SiteLinks.mal("5114"))
        assertNull(SiteLinks.mal("tv:12"))
        assertEquals("https://anilist.co/anime/21", SiteLinks.anilist("21", "21", "One Example"))
        assertEquals("https://anilist.co/search/anime?search=Kaze%20no%20Tabi", SiteLinks.anilist(null, "5", "Kaze no Tabi"))
        assertNull(SiteLinks.anilist(null, null, "Home video"))
    }

    @Test fun seasonStepsCountAcrossYears() {
        assertEquals(0, seasonSteps(2027 to "WINTER", 2027 to "WINTER"))
        assertEquals(-1, seasonSteps(2027 to "WINTER", 2026 to "FALL"))
        assertEquals(-8, seasonSteps(2027 to "WINTER", 2025 to "WINTER"))
        assertEquals(1, seasonSteps(2026 to "FALL", 2027 to "WINTER"))
    }
}
