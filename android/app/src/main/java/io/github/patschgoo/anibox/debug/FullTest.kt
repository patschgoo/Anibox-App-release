package io.github.patschgoo.anibox.debug

import org.json.JSONArray
import org.json.JSONObject

/**
 * 0.67.0 (map I60; user, 2026-12-07: "one step per checklist item for that device, each with a Take me there button,
 * automatic checks run by themselves, Works / Problem / Skip for the rest, a Problem attaches the debug info, one
 * report with the device tests at the end"). The steps come from assets/fulltest_steps.json, the same file the PC
 * reads (tools/fulltest_steps.py writes both), one per item of the home checklist, in English and German, each for
 * "pc", "tv" (the Shield or another Android TV) and/or "phone". Steps with `auto` are answered by the app from Check my
 * setup ("setup"), the device tests ("devicetests") and the Network and link test's lines ("linking"); a hand answer
 * is never replaced by an automatic one. This file needs no Android, so the JVM tests run it.
 */
object FullTest {
    enum class Result { OK, PROBLEM, SKIP }

    data class Step(
        val id: String, val on: List<String>, val covers: List<String>, val auto: String, val goto: String,
        val en: Pair<String, String>, val de: Pair<String, String>,
    ) {
        fun title(de: Boolean) = if (de) this.de.first else en.first
        fun todo(de: Boolean) = if (de) this.de.second else en.second
    }

    data class Answer(val result: Result, val note: String = "", val auto: Boolean = false, val log: List<String> = emptyList(), val at: Long = 0)

    /**
     * Audit PROD-003/PROD-004 (decisions 10 A, 2 A): the Device test (10 steps): dt1-dt10 in one order across the
     * devices ([order]), the Tailscale steps shown before [tailscaleBefore], the chip and "Pick up …" names per device
     * kind ("pc", "tv", "phone": en/de pairs of (chip, with article)), and where the mode is ("pc" or "android").
     */
    class DeviceTest(
        val order: List<String>, val tailscale: List<String>, val tailscaleBefore: String,
        val names: Map<String, Map<String, Pair<String, String>>>, val or: Map<String, String>, val pickup: Map<String, Map<String, String>>,
    )

    class Data(val problem: Regex, val steps: List<Step>, val device: DeviceTest? = null)

    const val NOTE_MAX = 600
    const val LOG_LINES = 40
    val AUTO = listOf("setup", "linking", "devicetests")
    /** Decision 2 A: the steps away from home; answered on the phone, the way the last episode came is kept with them. */
    val AWAY = setOf("dt7", "dt8")

    fun parse(json: String): Data {
        val o = JSONObject(json)
        val steps = ArrayList<Step>()
        val arr = o.getJSONArray("steps")
        for (i in 0 until arr.length()) {
            val s = arr.getJSONObject(i)
            fun list(k: String) = s.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
            fun pair(k: String) = s.getJSONArray(k).let { it.getString(0) to it.getString(1) }
            steps += Step(s.getString("id"), list("on"), list("covers"), s.optString("auto"), s.optString("android"), pair("en"), pair("de"))
        }
        return Data(Regex(o.getString("problemPattern")), steps, o.optJSONObject("deviceTest")?.let { parseDevice(it) })
    }

    private fun parseDevice(d: JSONObject): DeviceTest {
        fun list(k: String) = d.getJSONArray(k).let { a -> (0 until a.length()).map { a.getString(it) } }
        fun langs(o: JSONObject): Map<String, String> = o.keys().asSequence().associateWith { o.getString(it) }
        val devs = d.getJSONObject("devices")
        val names = devs.keys().asSequence().associateWith { k ->
            val per = devs.getJSONObject(k)
            per.keys().asSequence().associateWith { l -> per.getJSONArray(l).let { it.getString(0) to it.getString(1) } }
        }
        val pk = d.getJSONObject("pickup")
        return DeviceTest(list("order"), list("tailscale"), d.getString("tailscaleBefore"), names, langs(d.getJSONObject("or")),
            pk.keys().asSequence().associateWith { langs(pk.getJSONObject(it)) })
    }

    /** One step of the Device test on this device: [here] = this device does it, else [pickup] says where it is. */
    data class DeviceStep(val step: Step, val chip: String, val here: Boolean, val pickup: String)

    private fun deviceStep(dt: DeviceTest, s: Step, tv: Boolean, de: Boolean): DeviceStep {
        val me = if (tv) "tv" else "phone"
        val lang = if (de) "de" else "en"
        val chip = s.on.mapNotNull { dt.names[it]?.get(lang)?.first }.joinToString(" + ")
        val others = s.on.filter { it != me && dt.names.containsKey(it) }
        val who = others.mapNotNull { dt.names[it]?.get(lang)?.second }.joinToString(dt.or[lang] ?: " or ")
        val kind = if (others.firstOrNull() == "pc") "pc" else "android"
        val pickup = if (who.isEmpty()) "" else dt.pickup[kind]?.get(lang).orEmpty().replace("{0}", who)
        return DeviceStep(s, chip, me in s.on, pickup)
    }

    /** The ten steps in their order across the devices (empty when the steps file has no device test). */
    fun deviceSteps(data: Data, tv: Boolean, de: Boolean): List<DeviceStep> {
        val dt = data.device ?: return emptyList()
        val byId = data.steps.associateBy { it.id }
        return dt.order.mapNotNull { byId[it]?.let { s -> deviceStep(dt, s, tv, de) } }
    }

    /** The Tailscale steps (ts1-ts4) shown before dt7. */
    fun tailscaleSteps(data: Data, tv: Boolean, de: Boolean): List<DeviceStep> {
        val dt = data.device ?: return emptyList()
        val byId = data.steps.associateBy { it.id }
        return dt.tailscale.mapNotNull { byId[it]?.let { s -> deviceStep(dt, s, tv, de) } }
    }

    /** Every id the Device test answers (the ten and the Tailscale steps). */
    fun deviceIds(data: Data): Set<String> = data.device?.let { (it.order + it.tailscale).toSet() } ?: emptySet()

    /** The step that ends the device test (dt10): answered = automatic updates go on (decision 1 A). */
    fun lastDeviceStep(data: Data): String = data.device?.order?.lastOrNull() ?: "dt10"

    private fun word(a: Answer?) = when (a?.result) { Result.OK -> "works"; Result.PROBLEM -> "PROBLEM"; Result.SKIP -> "skipped"; null -> "not tried" }

    /**
     * The Device test's report (English, like the full test's): the ten steps with the device each is for, the
     * Tailscale steps before dt7, and after dt7/dt8 the way from away that was used ([routes]: step id -> words from
     * [RouteUsed]). [pause]: the line on the paused updates.
     */
    fun deviceReport(version: String, device: String, steps: List<DeviceStep>, tailscale: List<DeviceStep>, tailscaleBefore: String,
                     answers: Map<String, Answer>, routes: Map<String, String>, pause: String, made: String): String {
        val lines = mutableListOf("AniBox device test (10 steps) · $device · version $version · $made")
        lines += "${steps.count { it.step.id in answers }} of ${steps.size} steps answered, ${steps.count { answers[it.step.id]?.result == Result.PROBLEM }} with a problem."
        if (pause.isNotEmpty()) lines += pause
        lines += ""
        fun line(n: String, d: DeviceStep) {
            val s = d.step
            val a = answers[s.id]
            val where = if (!d.here && a != null) " (answered on this device)" else ""
            val route = routes[s.id]?.takeIf { a != null && it.isNotEmpty() }?.let { " · Route used: $it" }.orEmpty()
            lines += "$n [${(listOf(s.id) + s.covers).joinToString(", ")}] (${s.on.joinToString("+")}) ${s.en.first}: ${word(a)}" +
                (if (a?.auto == true) " (checked by AniBox)" else "") + where + route
            if (a != null && a.note.isNotBlank()) lines += "   ${a.note}"
            a?.log?.forEach { lines += "   | $it" }
        }
        steps.forEachIndexed { i, d ->
            if (d.step.id == tailscaleBefore) {
                lines += "   Away from home: Tailscale first"
                tailscale.forEach { line("   -", it) }
            }
            line("${i + 1}.", d)
        }
        return lines.joinToString("\n") + "\n"
    }

    /** "tv" on a TV, else "phone". */
    fun stepsFor(data: Data, tv: Boolean): List<Step> = data.steps.filter { (if (tv) "tv" else "phone") in it.on }

    fun encode(answers: Map<String, Answer>): String = JSONObject().apply {
        for ((id, a) in answers) put(id, JSONObject().put("r", a.result.name.lowercase()).put("n", a.note).put("a", a.auto)
            .put("t", a.at).put("l", JSONArray(a.log)))
    }.toString()

    fun decode(text: String?): Map<String, Answer> = try {
        val o = JSONObject(text ?: "{}")
        o.keys().asSequence().mapNotNull { id ->
            val a = o.optJSONObject(id) ?: return@mapNotNull null
            val r = Result.entries.firstOrNull { it.name.equals(a.optString("r"), ignoreCase = true) } ?: return@mapNotNull null
            val log = a.optJSONArray("l")?.let { l -> (0 until l.length()).map { l.getString(it) } } ?: emptyList()
            id to Answer(r, a.optString("n").take(NOTE_MAX), a.optBoolean("a"), log, a.optLong("t"))
        }.toMap()
    } catch (_: Exception) {
        emptyMap()
    }

    /** A hand answer: the note on one line, at most [NOTE_MAX]. */
    fun hand(result: Result, note: String, log: List<String> = emptyList(), now: Long = System.currentTimeMillis() / 1000) =
        Answer(result, note.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ").take(NOTE_MAX), false, log, now)

    /** The lines of a report that count as a problem (the same pattern as the PC's). */
    fun problemLines(text: String, problem: Regex): List<String> =
        text.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("note ") && problem.containsMatchIn(it) }

    /** One section of the device tests' report ("==== Network and link ====" up to the next one). */
    fun section(text: String, title: String): String {
        val lines = text.lines()
        val start = lines.indexOfFirst { it.trim() == "==== $title ====" }
        if (start < 0) return ""
        val end = (start + 1 until lines.size).firstOrNull { lines[it].trim().startsWith("==== ") } ?: lines.size
        return lines.subList(start + 1, end).joinToString("\n")
    }

    /** 0.67.1: the report's notes that keep a step from being checked (a linked device not reached) or explain it (router). */
    fun softLines(text: String): List<String> =
        text.lines().map { it.trim() }.filter { it.startsWith("note device:") || it.startsWith("note router:") }

    /**
     * An automatic answer from a report's [lines] ([problemLines] + [softLines]): a problem line makes it PROBLEM; else a
     * linked device that wasn't reached makes it "skipped" (not checked: turn the device on, update and link it, run
     * again); else OK. The notes are kept as the answer's note either way.
     */
    fun autoAnswer(lines: List<String>, now: Long = System.currentTimeMillis() / 1000): Answer {
        val all = lines.filter { it.isNotBlank() }
        val hard = all.filter { !it.startsWith("note ") }
        val unreached = all.filter { it.startsWith("note device:") }
        val result = when {
            hard.isNotEmpty() -> Result.PROBLEM
            unreached.isNotEmpty() -> Result.SKIP
            else -> Result.OK
        }
        val note = (if (result == Result.SKIP) "Not checked: " else "") + all.joinToString(" · ")
        return Answer(result, note.take(NOTE_MAX), true, emptyList(), now)
    }

    /** The automatic answers for [found] (key → problem lines), keeping every hand answer. [log] gives the log lines for a Problem. */
    fun applyAuto(steps: List<Step>, answers: Map<String, Answer>, found: Map<String, List<String>>, log: () -> List<String>): Map<String, Answer> {
        val out = answers.toMutableMap()
        for (s in steps) {
            val lines = found[s.auto] ?: continue
            val old = answers[s.id]
            if (old != null && !old.auto) continue // you answered it by hand: that stays
            var a = autoAnswer(lines)
            if (a.result == Result.PROBLEM) a = a.copy(log = log())
            out[s.id] = a
        }
        return out
    }

    /** One plain English text: every step with the checklist ids it covers, the log kept with each Problem, then [extras]. */
    fun report(version: String, device: String, steps: List<Step>, answers: Map<String, Answer>, extras: List<Pair<String, String>>, made: String): String {
        val lines = mutableListOf("AniBox for Android full test · version $version · $device · $made")
        val answered = steps.count { it.id in answers }
        val problems = steps.count { answers[it.id]?.result == Result.PROBLEM }
        lines += "$answered of ${steps.size} steps answered, $problems with a problem."
        lines += ""
        steps.forEachIndexed { i, s ->
            val a = answers[s.id]
            val word = when (a?.result) { Result.OK -> "works"; Result.PROBLEM -> "PROBLEM"; Result.SKIP -> "skipped"; null -> "not tried" }
            lines += "${i + 1}. [${(listOf(s.id) + s.covers).joinToString(", ")}] ${s.en.first}: $word" + if (a?.auto == true) " (checked by AniBox)" else ""
            if (a != null && a.note.isNotBlank()) lines += "   ${a.note}"
            a?.log?.forEach { lines += "   | $it" }
        }
        for ((title, text) in extras) if (text.isNotBlank()) lines += listOf("", "--- $title ---", text.trim())
        return lines.joinToString("\n") + "\n"
    }
}
