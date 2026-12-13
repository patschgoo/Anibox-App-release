package io.github.patschgoo.anibox.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The second title is romaji, never kana or kanji (PC 1.53, the user's pick 2026-11-30). */
class BuilderTitleTest {
    @Test
    fun originalTitleIsRomaji() {
        assertEquals("Shingeki no Example", Builder.romajiOriginal("Attack on Example", "Shingeki no Example"))
        assertEquals("", Builder.romajiOriginal("Shingeki no Example", "shingeki no example"))
        assertEquals("", Builder.romajiOriginal("Attack on Example", "進撃の例"))
        assertEquals("", Builder.romajiOriginal("Attack on Example", ""))
        assertEquals("進撃の例", Builder.romajiOriginal("Attack on Example", "進撃の例", kanaOk = true))
    }

    @Test
    fun japaneseScriptIsFound() {
        assertTrue(Builder.hasJapaneseScript("ｶﾀｶﾅ"))
        assertTrue(Builder.hasJapaneseScript("ひらがな"))
        assertFalse(Builder.hasJapaneseScript("Kimi no Na wa."))
    }
}
