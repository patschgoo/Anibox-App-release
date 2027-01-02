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

    /** 0.67.1: percent and time left for the checks, and the times kept for the next run. */
    @Test
    fun checkRunShowsPercentAndKeepsTimes() {
        val f = File.createTempFile("check-timing", ".json").apply { delete(); deleteOnExit() }
        var now = 0L
        val r = CheckRun(f, listOf("drives", "memory"), { now })
        r.step("drives")
        assertEquals(0, r.progress.snapshot().percent)
        now = 30_000
        r.step("memory")
        val s = r.progress.snapshot()
        assertTrue("${s.percent}", (s.percent ?: 0) >= 85) // drives weigh 30 s of 33
        assertEquals(2, s.step)
        now = 31_000
        r.done()
        assertTrue(f.readText().contains("drives"))
        val again = CheckRun(f, listOf("drives", "memory"), { 0L })
        again.step("memory")
        assertTrue((again.progress.snapshot().percent ?: 0) >= 90) // drives took 30 s here, memory 1 s
    }

    @Test
    fun devicesNotReachedAreNotChecked() {
        val d = data()
        val text = "==== Network and link ====\n  ok   on\n" +
            io.github.patschgoo.anibox.net.link.LinkDoctor.reportLine("router", false, "refused") + "\n" + io.github.patschgoo.anibox.net.link.LinkDoctor.reportLine("device", false, "PC") + "\n"
        val lines = FullTest.problemLines(text, d.problem) + FullTest.softLines(text)
        assertEquals(2, lines.size)
        val a = FullTest.autoAnswer(lines)
        assertEquals(FullTest.Result.SKIP, a.result)
        assertTrue(a.note, a.note.startsWith("Not checked: ") && a.note.contains("PC not reached"))
        val routerOnly = FullTest.softLines(io.github.patschgoo.anibox.net.link.LinkDoctor.reportLine("router", false, "refused"))
        assertEquals(FullTest.Result.OK, FullTest.autoAnswer(routerOnly).result)
        assertEquals(FullTest.Result.PROBLEM, FullTest.autoAnswer(routerOnly + "FAIL port").result)
        assertEquals("  FAIL port: 0", io.github.patschgoo.anibox.net.link.LinkDoctor.reportLine("port", false, "0"))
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

    // -- Device test (10 steps): audit PROD-003/PROD-004, decisions 10 A and 2 A ----------------------------------------

    @Test
    fun deviceTestHasTenStepsInOneOrder() {
        val d = data()
        val phone = FullTest.deviceSteps(d, tv = false, de = false)
        assertEquals(listOf("dt1", "dt2", "dt3", "dt4", "dt5", "dt6", "dt9", "dt7", "dt8", "dt10"), phone.map { it.step.id })
        assertEquals(listOf("ts1", "ts2", "ts3", "ts4"), FullTest.tailscaleSteps(d, tv = false, de = false).map { it.step.id })
        assertEquals("dt7", d.device?.tailscaleBefore)
        assertEquals("dt10", FullTest.lastDeviceStep(d))
        assertEquals(14, FullTest.deviceIds(d).size)
        val byId = phone.associateBy { it.step.id }
        assertEquals("PC", byId.getValue("dt1").chip)
        assertEquals("Shield + Phone", byId.getValue("dt4").chip)
        assertTrue(byId.getValue("dt6").here)
        assertFalse(byId.getValue("dt2").here)
        assertTrue(byId.getValue("dt2").pickup, byId.getValue("dt2").pickup.startsWith("Pick up the Shield"))
        assertEquals("", byId.getValue("dt6").pickup)
        val tvDe = FullTest.deviceSteps(d, tv = true, de = true).associateBy { it.step.id }
        assertTrue(tvDe.getValue("dt2").here)
        assertEquals("Handy", tvDe.getValue("dt6").chip)
        assertTrue(tvDe.getValue("dt6").pickup, tvDe.getValue("dt6").pickup.contains("das Handy") && tvDe.getValue("dt6").pickup.contains("Werkzeuge und Reparaturen"))
        assertTrue(tvDe.getValue("dt1").pickup, tvDe.getValue("dt1").pickup.contains("Werkzeuge und Reparaturen"))
        assertTrue(FullTest.deviceSteps(d, tv = true, de = false).first { it.step.id == "dt9" }.pickup.contains("the PC or the phone"))
    }

    @Test
    fun fullTestOrderIsFixed() {
        val d = data()
        val phone = FullTest.stepsFor(d, tv = false).map { it.id }
        val tv = FullTest.stepsFor(d, tv = true).map { it.id }
        assertTrue(phone.indexOf("dt6") < phone.indexOf("dt9"))
        assertTrue(phone.indexOf("ts3") < phone.indexOf("dt7"))
        for (t in listOf("ts1", "ts2", "ts4")) assertTrue(t, tv.indexOf(t) < tv.indexOf("dt8"))
        val steps = d.steps.associateBy { it.id }
        for (id in FullTest.AWAY) assertTrue(id, steps.getValue(id).en.second.contains("Tailscale") && steps.getValue(id).de.second.contains("Tailscale"))
    }

    @Test
    fun deviceReportNamesTheRoute() {
        val d = data()
        val steps = FullTest.deviceSteps(d, tv = false, de = false)
        val ts = FullTest.tailscaleSteps(d, tv = false, de = false)
        val answers = mapOf("dt7" to FullTest.hand(FullTest.Result.OK, ""), "ts1" to FullTest.hand(FullTest.Result.OK, ""),
            "dt2" to FullTest.hand(FullTest.Result.PROBLEM, "froze", listOf("l1")))
        val text = FullTest.deviceReport("0.1", "phone", steps, ts, "dt7", answers, mapOf("dt7" to "Tailscale"), "Test build 0.1: paused.", "now")
        assertTrue(text.contains("2 of 10 steps answered, 1 with a problem."))
        assertTrue(text.contains("Test build 0.1: paused."))
        assertTrue(text, text.contains("On mobile data: works · Route used: Tailscale"))
        assertTrue(text, text.contains("Library on this device: PROBLEM (answered on this device)"))
        assertTrue(text.contains("   | l1"))
        assertTrue(text.indexOf("Away from home: Tailscale first") < text.indexOf("[dt7"))
        assertTrue(text.contains("Remove the phone and link again: not tried"))
    }

    @Test
    fun routeNamesFollowThePc() {
        val f = listOf("../../app/tests/shared/route_used.json", "../app/tests/shared/route_used.json", "app/tests/shared/route_used.json")
            .map { File(it) }.first { it.exists() }
        val cases = org.json.JSONObject(f.readText()).getJSONArray("cases")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            assertEquals(c.toString(), c.getString("route"), RouteUsed.name(c.getString("kind"), c.getString("value")))
        }
    }
}
