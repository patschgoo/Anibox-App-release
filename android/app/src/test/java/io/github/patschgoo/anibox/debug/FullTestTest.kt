package io.github.patschgoo.anibox.debug

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Full test (0.67.0, map I60): the steps file parses, every Take me there goes somewhere real, automatic answers
 *  never replace yours, and the report has every step, the log kept with a Problem and the device tests. */
class FullTestTest {
    private fun data(): FullTest.Data {
        val f = listOf("src/main/assets/fulltest_steps.json", "app/src/main/assets/fulltest_steps.json").map { File(it) }.first { it.exists() }
        return FullTest.parse(f.readText())
    }

    @Test
    fun stepsParseAndGoSomewhereReal() {
        val d = data()
        val tv = FullTest.stepsFor(d, tv = true)
        val phone = FullTest.stepsFor(d, tv = false)
        assertTrue(tv.size > 10)
        assertTrue(phone.size > 10)
        assertEquals(d.steps.size, d.steps.map { it.id }.toSet().size)
        // the names of Settings' groups (enum SettingsGroup), read from the source so no Compose class loads here
        val src = listOf("src/main/java/io/github/patschgoo/anibox/ui/SettingsScreen.kt", "app/src/main/java/io/github/patschgoo/anibox/ui/SettingsScreen.kt")
            .map { File(it) }.first { it.exists() }.readText()
        val groups = Regex("^\\s+([A-Z]+)\\(R\\.string\\.settings_g_", RegexOption.MULTILINE).findAll(src).map { it.groupValues[1] }.toSet()
        assertTrue(groups.size >= 9)
        for (s in tv + phone) {
            assertTrue(s.id, s.en.first.isNotBlank() && s.de.first.isNotBlank() && s.en.second.isNotBlank() && s.de.second.isNotBlank())
            assertTrue(s.id, s.auto.isEmpty() || s.auto in FullTest.AUTO)
            val g = s.goto
            if (g.startsWith("settings:")) assertTrue(s.id, g.removePrefix("settings:") in groups)
            else assertTrue("${s.id}: $g", g in setOf("", "home", "library", "review", "help", "settings"))
        }
        assertTrue(tv.any { it.auto == "devicetests" })
        assertTrue(tv.any { it.auto == "setup" })
    }

    @Test
    fun problemLinesAndSections() {
        val d = data()
        val text = "==== Drives ====\nok D\nFAIL E: can't be read\n(took 3 ms)\n\n==== Network and link ====\nWi-Fi\nThe test stopped: IOException\n==== Memory and speed ====\nfine\n"
        assertEquals(listOf("FAIL E: can't be read", "The test stopped: IOException"), FullTest.problemLines(text, d.problem))
        assertEquals(listOf("The test stopped: IOException"), FullTest.problemLines(FullTest.section(text, "Network and link"), d.problem))
        assertEquals("", FullTest.section(text, "Nope"))
    }

    @Test
    fun automaticAnswersKeepYours() {
        val d = data()
        val steps = FullTest.stepsFor(d, tv = true)
        val setup = steps.first { it.auto == "setup" }
        val tests = steps.first { it.auto == "devicetests" }
        val mine = mapOf(setup.id to FullTest.hand(FullTest.Result.SKIP, "  later  please "))
        assertEquals("later please", mine.getValue(setup.id).note)
        val out = FullTest.applyAuto(steps, mine, mapOf("setup" to emptyList(), "devicetests" to listOf("FAIL x"))) { listOf("log 1") }
        assertEquals(FullTest.Result.SKIP, out.getValue(setup.id).result)
        assertFalse(out.getValue(setup.id).auto)
        val t = out.getValue(tests.id)
        assertEquals(FullTest.Result.PROBLEM, t.result)
        assertTrue(t.auto)
        assertEquals(listOf("log 1"), t.log)
        // a second run replaces its own answer
        val again = FullTest.applyAuto(steps, out, mapOf("devicetests" to emptyList())) { emptyList() }
        assertEquals(FullTest.Result.OK, again.getValue(tests.id).result)
        // kept as it was
        assertEquals(again, FullTest.decode(FullTest.encode(again)))
    }

    @Test
    fun reportHasEverything() {
        val d = data()
        val steps = FullTest.stepsFor(d, tv = false)
        val a = mapOf(steps[0].id to FullTest.Answer(FullTest.Result.PROBLEM, "no sound", false, listOf("E player: boom")))
        val text = FullTest.report("0.67.0", "phone", steps, a, listOf("Device tests" to "DT TEXT", "Check my setup" to ""), "now")
        assertTrue(text.startsWith("AniBox for Android full test · version 0.67.0 · phone"))
        assertTrue(text, text.contains("1. [${steps[0].id}"))
        assertTrue(text.contains("PROBLEM\n   no sound\n   | E player: boom"))
        assertTrue(text.contains("not tried"))
        assertTrue(text.contains("--- Device tests ---\nDT TEXT"))
        assertFalse(text.contains("--- Check my setup ---"))
    }
}
