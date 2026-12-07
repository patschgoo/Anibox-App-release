package io.github.patschgoo.anibox.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LongNotesTest {
    @Test fun shortTextStaysWhole() = assertNull(LongNotes.split("Plays videos inside the app."))

    @Test fun longTextSplitsAfterTheFirstSentence() {
        val t = "While AniBox is open, other AniBox apps on your Wi-Fi see this device's name. Never its code or a password: " +
            "the code stays on this screen, and the other device asks you to type it."
        val (first, rest) = LongNotes.split(t)!!
        assertEquals("While AniBox is open, other AniBox apps on your Wi-Fi see this device's name.", first)
        assertEquals("Never its code or a password: the code stays on this screen, and the other device asks you to type it.", rest)
    }

    @Test fun germanCapitalsCount() {
        val t = "Während AniBox offen ist, sehen andere AniBox-Apps in deinem WLAN den Namen dieses Geräts. Über deinen " +
            "Code erfahren sie nie etwas, er bleibt auf diesem Bildschirm."
        assertEquals("Während AniBox offen ist, sehen andere AniBox-Apps in deinem WLAN den Namen dieses Geräts.", LongNotes.split(t)!!.first)
    }

    @Test fun noBreakShowsWhole() = assertNull(LongNotes.split("x".repeat(80) + ". a lower case start never counts as a new sentence, so it stays"))
}
