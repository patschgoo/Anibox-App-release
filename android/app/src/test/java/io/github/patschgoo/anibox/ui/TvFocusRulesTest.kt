package io.github.patschgoo.anibox.ui

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.79.0: when Left goes to the TV's side menu, and where the focus goes when its button goes away. */
class TvFocusRulesTest {
    // The user's Home (photo 8 Dec): Play beside the poster, "More in Discover" further down, off screen.
    private val play = Rect(755f, 590f, 890f, 670f)
    private val area = Rect(540f, 0f, 1920f, 1080f)

    @Test fun playGoesToTheMenuNotDownToMoreInDiscover() {
        val more = Rect(565f, 1500f, 815f, 1560f)
        val bananaFish = Rect(570f, 815f, 1020f, 960f)
        assertTrue(TvFocusRules.leftGoesToMenu(play, listOf(more to null, bananaFish to bananaFish), area))
    }

    @Test fun aButtonLeftInTheSameRowWins() {
        val cast = Rect(600f, 600f, 700f, 660f)
        assertFalse(TvFocusRules.leftGoesToMenu(play, listOf(cast to cast), area))
    }

    @Test fun anElementLeftInTheSameRowOffScreenStillWins() {
        // a card of the same row, scrolled out to the left
        val card = Rect(200f, 600f, 500f, 660f)
        assertFalse(TvFocusRules.leftGoesToMenu(play, listOf(card to null), area))
    }

    @Test fun settingsListOfGroupsStaysReachable() {
        // Settings: "Look for an update" in the page, the list of groups on the left, higher up
        val button = Rect(820f, 610f, 1120f, 690f)
        val group = Rect(440f, 930f, 740f, 990f)
        assertFalse(TvFocusRules.leftGoesToMenu(button, listOf(group to group), area))
    }

    @Test fun somethingLeftButOutsideThePageDoesntCount() {
        val group = Rect(440f, 930f, 740f, 990f)
        assertTrue(TvFocusRules.leftGoesToMenu(play, listOf(group to group), Rect(800f, 0f, 1920f, 1080f)))
    }

    @Test fun nearestFirst() {
        val last = Rect(820f, 610f, 1120f, 690f)
        val far = Rect(440f, 100f, 740f, 160f)
        val near = Rect(820f, 700f, 1120f, 760f)
        assertEquals(listOf(1, 0), TvFocusRules.byDistance(last, listOf(far, near)))
    }

    @Test fun nearestOnlyOnThePage() {
        val last = Rect(820f, 610f, 1120f, 690f)
        val menu = Rect(0f, 600f, 150f, 660f)
        assertEquals(emptyList<Int>(), TvFocusRules.byDistance(last, listOf(menu), Rect(200f, 0f, 1920f, 1080f)))
    }
}
