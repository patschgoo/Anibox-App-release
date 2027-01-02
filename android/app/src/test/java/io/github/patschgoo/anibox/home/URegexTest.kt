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
     * 0.44.1: ICU (Android) refuses a bare "}" outside a quantifier that plain Java takes; Extras' `tags` had one,
     * so every scan on the Shield failed with "io.github.patschgoo.anibox.home.Extras". ICU takes a bare "]" as a
     * plain character (its must-quote list is * ? + [ ( ) { } ^ $ | \ .), so only "}" counts.
     * Review CODE-005: raw strings (Regex("""…""")) and "…".toRegex() are read too, and "\p{javaX}" classes (Java
     * only) are refused as well. The same test is in CastApp.
     */
    @Test fun noPatternAndroidRefuses() {
        val src = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main/java") }.firstOrNull { it.isDirectory }
            ?: File("src/main/java")
        val bad = ArrayList<String>()
        src.walk().filter { it.isFile && it.extension == "kt" }.forEach { f ->
            for ((pattern, shown) in patterns(f.readText())) {
                if (bareClose(pattern)) bad += "${f.name}: bare }: $shown"
                if ("\\p{java" in pattern) bad += "${f.name}: \\p{java…}: $shown"
                if ("(?U)" in pattern && f.name != "URegex.kt") bad += "${f.name}: (?U): $shown"
            }
        }
        assertEquals(emptyList<String>(), bad)
    }

    private val calls = "(?:Regex|uRegex|toRegex|Pattern\\.compile|toPattern)\\(\\s*"
    private val plainCall = Regex(calls + "\"(?!\"\")((?:[^\"\\\\]|\\\\.)*)\"")
    private val rawCall = Regex(calls + "\"\"\"([\\s\\S]*?)\"\"\"(?!\")")
    private val plainToRegex = Regex("(?<!\")\"((?:[^\"\\\\\\n]|\\\\.)*)\"\\s*\\.toRegex\\(")
    private val rawToRegex = Regex("\"\"\"((?:(?!\"\"\")[\\s\\S])*?)\"\"\"\\s*\\.toRegex\\(")
    private val template = Regex("""(?<!\\)\$\{[^}]*\}""")

    /** Every regex literal in [code]: (the pattern as the regex engine sees it, the text as written). */
    internal fun patterns(code: String): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        // a plain string's text ("\\[" -> "\["), with Kotlin templates ${...} left out
        fun plain(s: String) = template.replace(s, "X").replace("\\\\", "\\")
        for (m in plainCall.findAll(code)) out += plain(m.groupValues[1]) to m.groupValues[1]
        for (m in plainToRegex.findAll(code)) out += plain(m.groupValues[1]) to m.groupValues[1]
        for (m in rawCall.findAll(code)) out += template.replace(m.groupValues[1], "X") to m.groupValues[1]
        for (m in rawToRegex.findAll(code)) out += template.replace(m.groupValues[1], "X") to m.groupValues[1]
        return out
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
            }
            i++
        }
        return false
    }

    @Test fun bareClosingBracesAreFound() {
        assertTrue(bareClose("\\{[^}]*}"))
        assertTrue(!bareClose("\\[[^\\]]*]")) // a bare "]" is fine for ICU
        assertTrue(!bareClose("\\[[^\\]]*\\]|\\{[^}]*\\}|a{1,3}|[\\p{L}]"))
    }

    @Test fun rawStringsAndToRegexAreRead() {
        val q = "\"\"\""
        val code = "val a = Regex(${q}\\{[^}]*}$q)\nval b = \"x}\".toRegex()\nval c = ${q}y}$q.toRegex()\nval d = Regex(\"\\\\d{2}\")\n" +
            "val e = Regex(\"(?U)\\\\w\")\nval f = Regex(\"\\\\p{javaLowerCase}\")"
        val got = patterns(code).map { it.first }
        assertEquals(setOf("\\{[^}]*}", "x}", "y}", "\\d{2}", "(?U)\\w", "\\p{javaLowerCase}"), got.toSet())
        assertEquals(setOf("\\{[^}]*}", "x}", "y}"), got.filter { bareClose(it) }.toSet())
    }

    @Test fun wordsOfEveryScriptCount() {
        assertTrue(uRegex("^\\w+$").matches("Shingeki"))
        assertTrue(uRegex("^\\w+$").matches("進撃の巨人"))
        assertEquals("a b", uRegex("[\\W_]+").replace("a—b", " "))
    }
}
