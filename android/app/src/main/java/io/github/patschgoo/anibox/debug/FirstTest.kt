package io.github.patschgoo.anibox.debug

import org.json.JSONObject

/**
 * The first real try on this phone or Shield, step by step (the PC's First test, 1.50): each step is answered
 * "works", "problem" or "skipped", with a short note, and one report to copy or send at the end. Only this
 * app's own settings file keeps the answers.
 */
object FirstTest {
    enum class Result { OK, PROBLEM, SKIP }
    data class Answer(val result: Result, val note: String = "")

    /** id → the TV-only flag; the texts are string resources first_test_<id> and first_test_<id>_look. */
    val STEPS: List<Pair<String, Boolean>> = listOf(
        "sync" to false, "play" to false, "skip" to false, "upscale" to true, "row" to true, "voice" to false,
        "castapp" to false, "downloads" to false, "notices" to false, "away" to false, "lists" to false, "check" to false,
        // 0.60.0 (review C2): linking, the doctor, and a code from anywhere
        "link" to false, "linkcheck" to false, "anywhere" to false,
    )

    fun steps(tv: Boolean): List<String> = STEPS.filter { tv || !it.second }.map { it.first }

    fun encode(answers: Map<String, Answer>): String = JSONObject().apply {
        for ((id, a) in answers) put(id, JSONObject().put("r", a.result.name.lowercase()).put("n", a.note))
    }.toString()

    fun decode(text: String?): Map<String, Answer> = try {
        val o = JSONObject(text ?: "{}")
        o.keys().asSequence().mapNotNull { id ->
            val a = o.optJSONObject(id) ?: return@mapNotNull null
            val r = Result.entries.firstOrNull { it.name.equals(a.optString("r"), ignoreCase = true) } ?: return@mapNotNull null
            id to Answer(r, a.optString("n").take(NOTE_MAX))
        }.toMap()
    } catch (_: Exception) {
        emptyMap()
    }

    const val NOTE_MAX = 600

    /** The text to copy or send: one line per step, the note under it. [title] gives a step's title. */
    fun report(version: String, device: String, steps: List<String>, answers: Map<String, Answer>, title: (String) -> String): String {
        val lines = mutableListOf("AniBox for Android first test · version $version · $device")
        val answered = steps.count { it in answers }
        val problems = steps.count { answers[it]?.result == Result.PROBLEM }
        lines += "$answered of ${steps.size} steps answered, $problems with a problem."
        lines += ""
        steps.forEachIndexed { i, id ->
            val a = answers[id]
            val word = when (a?.result) { Result.OK -> "works"; Result.PROBLEM -> "PROBLEM"; Result.SKIP -> "skipped"; null -> "not tried" }
            lines += "${i + 1}. ${title(id)}: $word"
            if (a != null && a.note.isNotBlank()) lines += "   ${a.note}"
        }
        return lines.joinToString("\n") + "\n"
    }
}
