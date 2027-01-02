package io.github.patschgoo.anibox.help

import java.util.Locale

/**
 * The app's help, read from assets/help/<lang>.md (the format is written at the top of en.md; it is the
 * PC's help format with "screens:" instead of pages and [tv]/[phone] tags on steps). Plain Kotlin, so the
 * JVM tests read the same files.
 */
data class HelpGroup(val id: String, val name: String)

/** One step or note. [device] is "tv", "phone" or null (both); [goto] a tab for "Take me there". */
data class HelpLine(val text: String, val device: String? = null, val goto: String? = null)

/** A part of a topic under its own heading ("### Tailscale, another way"), after the topic's own steps and notes. */
data class HelpPart(val title: String, val steps: List<HelpLine> = emptyList(), val notes: List<HelpLine> = emptyList())

data class HelpTopic(
    val id: String,
    val title: String,
    val group: String = "",
    val screens: List<String> = emptyList(),
    val only: String? = null,
    val words: String = "",
    val summary: String = "",
    val steps: List<HelpLine> = emptyList(),
    val notes: List<HelpLine> = emptyList(),
    val see: List<String> = emptyList(),
    val parts: List<HelpPart> = emptyList(),
) {
    /** Every step and note, its parts' too. */
    val lines: List<HelpLine> get() = steps + notes + parts.flatMap { it.steps + it.notes }

    /** The topic as one device sees it (null when it isn't for that device). */
    fun forDevice(tv: Boolean): HelpTopic? {
        val me = if (tv) "tv" else "phone"
        if (only != null && only != me) return null
        val fits = { l: HelpLine -> l.device == null || l.device == me }
        return copy(steps = steps.filter(fits), notes = notes.filter(fits),
            parts = parts.map { it.copy(steps = it.steps.filter(fits), notes = it.notes.filter(fits)) }.filter { it.steps.isNotEmpty() || it.notes.isNotEmpty() })
    }
}

data class HelpNews(val version: String, val title: String, val items: List<HelpLine>)

data class Help(val groups: List<HelpGroup>, val topics: List<HelpTopic>, val news: List<HelpNews>) {
    fun topic(id: String): HelpTopic? = topics.firstOrNull { it.id == id }

    /** Only what [tv] (true) or a phone (false) needs. */
    fun forDevice(tv: Boolean): Help = copy(topics = topics.mapNotNull { it.forDevice(tv) })

    /** The topic for a screen: the first one that names it first, else the first that names it at all. */
    fun forScreen(screen: String): HelpTopic? =
        topics.firstOrNull { it.screens.firstOrNull() == screen } ?: topics.firstOrNull { screen in it.screens }

    /** Topics whose title, words, summary or steps hold every word of [query], best (title) first. */
    fun search(query: String): List<HelpTopic> {
        val words = query.lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return topics
        fun text(t: HelpTopic) = (t.title + " " + t.words + " " + t.summary + " " +
            t.parts.joinToString(" ") { it.title } + " " + t.lines.joinToString(" ") { it.text }).lowercase(Locale.ROOT)
        return topics.filter { t -> text(t).let { s -> words.all { it in s } } }
            .sortedByDescending { t -> words.count { it in t.title.lowercase(Locale.ROOT) } }
    }

    fun newsFor(version: String): HelpNews? = news.firstOrNull { it.version == version }

    companion object {
        val SCREENS = listOf("home", "library", "show", "review", "settings", "player", "channels", "setup")
        val TABS = listOf("home", "library", "review", "settings")

        /** "de" for a German device, else "en". */
        fun language(locale: Locale = Locale.getDefault()): String = if (locale.language == "de") "de" else "en"

        fun parse(text: String): Help {
            val groups = mutableListOf<HelpGroup>()
            val topics = mutableListOf<HelpTopic>()
            val news = mutableListOf<HelpNews>()
            var cur: HelpTopic? = null
            var curNews: HelpNews? = null
            fun close() {
                cur?.let { topics += it }
                curNews?.let { news += it }
                cur = null
                curNews = null
            }
            for (raw in text.lines()) {
                val line = raw.trimEnd()
                when {
                    line.startsWith("# group ") -> {
                        val (id, name) = idAndName(line.removePrefix("# group "))
                        groups += HelpGroup(id, name)
                    }
                    line.startsWith("#") && !line.startsWith("##") -> {} // a comment
                    line.startsWith("## ") -> {
                        close()
                        val (id, name) = idAndName(line.removePrefix("## "))
                        if (id.startsWith("news:")) curNews = HelpNews(id.removePrefix("news:"), name, emptyList())
                        else cur = HelpTopic(id, name)
                    }
                    curNews != null && line.startsWith("- ") -> curNews = curNews!!.let { it.copy(items = it.items + line(line.drop(2))) }
                    cur == null -> {}
                    line.startsWith("group:") -> cur = cur!!.copy(group = value(line))
                    line.startsWith("screens:") -> cur = cur!!.copy(screens = list(value(line)))
                    line.startsWith("only:") -> cur = cur!!.copy(only = value(line).ifEmpty { null })
                    line.startsWith("words:") -> cur = cur!!.copy(words = value(line))
                    line.startsWith("see:") -> cur = cur!!.copy(see = list(value(line)))
                    line.startsWith("> ") -> cur = cur!!.copy(summary = line.drop(2).trim())
                    line.startsWith("### ") -> cur = cur!!.copy(parts = cur!!.parts + HelpPart(line.removePrefix("### ").trim()))
                    cur!!.parts.isNotEmpty() && line.startsWith("- ") -> cur = cur!!.inPart { it.copy(notes = it.notes + line(line.drop(2))) }
                    cur!!.parts.isNotEmpty() && STEP.matches(line) -> cur = cur!!.inPart { it.copy(steps = it.steps + line(line.replaceFirst(STEP_START, ""))) }
                    line.startsWith("- ") -> cur = cur!!.copy(notes = cur!!.notes + line(line.drop(2)))
                    STEP.matches(line) -> cur = cur!!.copy(steps = cur!!.steps + line(line.replaceFirst(STEP_START, "")))
                }
            }
            close()
            return Help(groups, topics, news)
        }

        private fun HelpTopic.inPart(change: (HelpPart) -> HelpPart) = copy(parts = parts.dropLast(1) + change(parts.last()))

        private val STEP = Regex("^\\d+\\.\\s.*")
        private val STEP_START = Regex("^\\d+\\.\\s+")
        private val DEVICE = Regex("^\\[(tv|phone)\\]\\s*")
        private val GOTO = Regex("\\s+->\\s+(\\S+)\\s*$")

        private fun idAndName(s: String): Pair<String, String> {
            val i = s.indexOf('|')
            return if (i < 0) s.trim() to s.trim() else s.substring(0, i).trim() to s.substring(i + 1).trim()
        }

        private fun value(line: String) = line.substringAfter(':').trim()
        private fun list(s: String) = s.split(',').map { it.trim() }.filter { it.isNotEmpty() }

        private fun line(s: String): HelpLine {
            var text = s.trim()
            val device = DEVICE.find(text)?.groupValues?.get(1)
            text = text.replaceFirst(DEVICE, "")
            val goto = GOTO.find(text)?.groupValues?.get(1)
            text = text.replace(GOTO, "")
            return HelpLine(text, device, goto)
        }
    }
}
