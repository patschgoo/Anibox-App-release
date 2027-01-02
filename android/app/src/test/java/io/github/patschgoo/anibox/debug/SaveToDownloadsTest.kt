package io.github.patschgoo.anibox.debug

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class SaveToDownloadsTest {
    private val when_ = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 7, 21, 5, 30) }.time

    @Test
    fun namesCarryTitleAndTime() {
        assertEquals("AniBox debug info 2026-12-07 21-05-30.txt", SaveToDownloads.fileName("AniBox debug info", when_))
    }

    @Test
    fun oddCharactersBecomeSpaces() {
        val n = SaveToDownloads.fileName("AniBox: full/test?", when_)
        assertEquals("AniBox full test 2026-12-07 21-05-30.txt", n)
        assertTrue(n.none { it == '/' || it == ':' })
    }

    @Test
    fun emptyTitleGetsADefault() {
        assertEquals("AniBox report 2026-12-07 21-05-30.txt", SaveToDownloads.fileName("??", when_))
    }
}
