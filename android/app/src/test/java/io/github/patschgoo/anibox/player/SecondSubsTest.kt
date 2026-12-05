package io.github.patschgoo.anibox.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class SecondSubsTest {
    private fun t(id: Int, lang: String, selected: Boolean = false, forced: Boolean = false, title: String = "") =
        Track(id, "sub", lang, title, "ass", selected, external = false, forced = forced)

    private val list = listOf(t(1, "ger", selected = true), t(2, "eng", title = "Signs & Songs"), t(3, "eng", forced = true), t(4, "eng"), t(5, "jpn"))

    @Test fun picksTheFullTrackInThatLanguage() {
        assertEquals(4, SecondSubs.pick(list, 1, "en"))
        assertEquals(4, SecondSubs.wanted(list, "eng", true, null))
        assertNull(SecondSubs.pick(list, 1, "fr"))
        assertNull(SecondSubs.pick(list, 1, ""))
    }

    @Test fun neverTheNormalTrackItself() {
        assertNull(SecondSubs.pick(list, 1, "de"))
    }

    @Test fun switchedOff() {
        assertNull(SecondSubs.wanted(list, "en", false, null))
    }

    @Test fun theTopTrackIsNotTheNormalOne() {
        // mpv marks the secondary track selected too: it must not count as the normal subtitles.
        val both = list.map { if (it.id == 4) it.copy(selected = true) else it }
        assertEquals(4, SecondSubs.wanted(both, "en", true, 4))
        assertFalse(SecondSubs.forList(both, 4).first { it.id == 4 }.selected)
    }
}
