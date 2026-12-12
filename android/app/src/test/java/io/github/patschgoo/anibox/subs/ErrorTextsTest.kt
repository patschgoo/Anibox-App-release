package io.github.patschgoo.anibox.subs

import io.github.patschgoo.anibox.lists.SiteError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Review UX-012: subtitle and list site errors carry a string resource (German on a German phone); the log keeps English. */
class ErrorTextsTest {
    private fun src(rel: String): String =
        listOf("src/main/java/io/github/patschgoo/anibox/", "app/src/main/java/io/github/patschgoo/anibox/", "android/app/src/main/java/io/github/patschgoo/anibox/")
            .map { File(it + rel) }.first { it.exists() }.readText()

    @Test fun withoutTheAppTheEnglishTextIsShown() {
        assertEquals("Jimaku answered with an error (500).", SubError("Jimaku answered with an error (500).", "server", 1, 500).shown)
        assertEquals("plex.tv answered 500.", SiteError("plex.tv answered 500.", 500, res = 1, args = *arrayOf<Any>("plex.tv", 500)).shown)
    }

    @Test fun everySubtitleErrorHasAResource() {
        val code = src("subs/SubSearch.kt")
        val made = Regex("SubError\\(\"[^\\n]*").findAll(code).map { it.value }.toList()
        assertTrue(made.size >= 20)
        for (m in made) assertTrue(m, m.contains("R.string."))
    }
}
