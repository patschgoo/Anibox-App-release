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

    /**
     * 0.44.1: ICU (Android) also refuses a bare "]" or "}" outside a character class that plain Java takes; Extras'
     * `tags` had both, so every scan on the Shield failed with "io.github.patschgoo.anibox.home.Extras".
     */
    @Test fun noBareClosingBracketOrBrace() {
        val src = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main/java") }.firstOrNull { it.isDirectory }
            ?: File("src/main/java")
        val literal = Regex("""(?:Regex|uRegex|toRegex|Pattern\.compile)\(\s*"((?:[^"\\]|\\.)*)"""")
        val bad = ArrayList<String>()
        src.walk().filter { it.isFile && it.extension == "kt" }.forEach { f ->
            literal.findAll(f.readText()).forEach { m ->
                // the Kotlin string's text ("\\[" -> "\["), with Kotlin templates ${...} left out
                val raw = m.groupValues[1].replace(Regex("""(?<!\\)\$\{[^}]*\}"""), "X").replace("\\\\", "\\")
                if (bareClose(raw)) bad += "${f.name}: ${m.groupValues[1]}"
            }
        }
        assertEquals(emptyList<String>(), bad)
    }

    private fun bareClose(p: String): Boolean {
        var i = 0
        var inClass = false
        var quant = false
        while (i < p.length) {
            val c = p[i]
            when {
                c == '\\' -> {
                    // \p{L}, \P{Mn}, \x{263A}: those braces belong to the escape
                    val end = if (p.getOrNull(i + 1) in setOf('p', 'P', 'x', 'N') && p.getOrNull(i + 2) == '{') p.indexOf('}', i + 3) else -1
                    i = if (end > 0) end else i + 1
                }
                inClass -> if (c == ']') inClass = false
                c == '[' -> { inClass = true; if (p.getOrNull(i + 1) == '^') i++; if (p.getOrNull(i + 1) == ']') i++ }
                c == '{' -> quant = Regex("\\{\\d+(,\\d*)?\\}").find(p, i)?.range?.first == i
                c == '}' -> { if (!quant) return true; quant = false }
                c == ']' -> return true
            }
            i++
        }
        return false
    }

    @Test fun bareClosingCharactersAreFound() {
        assertTrue(bareClose("\\[[^\\]]*]"))
        assertTrue(bareClose("\\{[^}]*}"))
        assertTrue(!bareClose("\\[[^\\]]*\\]|\\{[^}]*\\}|a{1,3}|[\\p{L}]"))
    }

    @Test fun wordsOfEveryScriptCount() {
        assertTrue(uRegex("^\\w+$").matches("Shingeki"))
        assertTrue(uRegex("^\\w+$").matches("進撃の巨人"))
        assertEquals("a b", uRegex("[\\W_]+").replace("a—b", " "))
    }
}
