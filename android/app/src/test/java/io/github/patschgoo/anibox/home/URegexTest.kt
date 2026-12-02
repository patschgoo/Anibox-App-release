package io.github.patschgoo.anibox.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 0.36.3: Android's regex engine refuses "(?U)", which closed Start without a PC on the user's devices. */
class URegexTest {
    @Test fun noPatternInTheAppWritesTheFlagItself() {
        val src = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main/java") }.firstOrNull { it.isDirectory }
            ?: File("src/main/java")
        val bad = src.walk().filter { it.isFile && it.extension == "kt" && it.name != "URegex.kt" }
            .filter { it.readText().contains("\"(?U)") }.map { it.name }.toList()
        assertEquals(emptyList<String>(), bad)
    }

    @Test fun wordsOfEveryScriptCount() {
        assertTrue(uRegex("^\\w+$").matches("Shingeki"))
        assertTrue(uRegex("^\\w+$").matches("進撃の巨人"))
        assertEquals("a b", uRegex("[\\W_]+").replace("a—b", " "))
    }
}
