package io.github.patschgoo.anibox.home

import java.text.Normalizer

/** One MyAnimeList entry from the anime lists (anime-offline-database), only what matching and the library need. */
data class TitleEntry(
    val id: String,
    val title: String,
    val type: String = "",
    val episodes: Int? = null,
    val year: Int? = null,
    val picture: String = "",
    val syn: List<String> = emptyList(),
    val rel: List<String> = emptyList(),
    /** One episode's length in seconds. */
    val duration: Int? = null,
)

/**
 * Finds the MyAnimeList entry for a folder name: a port of the PC's TitleMatcher
 * (library-check/anibox_check/folders.py, MATCHER_VERSION 3), main titles first, then alternative titles,
 * from strict to loose. [isCertain] is the same "the folder name *is* this entry's title" rule.
 */
class Matcher(private val titles: Map<String, TitleEntry>) {
    private enum class Key { EXACT, SPACED, COMPACT }

    // (key, which names: 0 = main title, 1 = alternative titles, 2 = main title without " - subtitle")
    private val levels = listOf(Key.EXACT to 0, Key.EXACT to 1, Key.SPACED to 0, Key.SPACED to 1, Key.COMPACT to 0, Key.COMPACT to 1, Key.COMPACT to 2)
    private val indexes: List<Index> = levels.map { Index() }

    /**
     * 0.61.2 (user's Shield froze while scanning, the frozen screen waiting for the memory clean-up at ~385 MB): one
     * HashSet per key held hundreds of MB for the ~30,000 entries and their alternative titles. A key now holds one
     * id (a String) or a small array, and the three keys of a name share one String where they are the same.
     */
    private class Index {
        private val map = HashMap<String, Any>(1 shl 16)

        @Suppress("UNCHECKED_CAST")
        fun add(k: String, id: String) {
            when (val v = map[k]) {
                null -> map[k] = id
                is String -> if (v != id) map[k] = arrayOf(v, id)
                else -> {
                    val a = v as Array<String>
                    if (id !in a) map[k] = a + id
                }
            }
        }

        /** Every key with its ids (for [search]; no copies made). */
        @Suppress("UNCHECKED_CAST")
        fun each(f: (String, String) -> Unit) {
            for ((k, v) in map) if (v is String) f(k, v) else for (id in v as Array<String>) f(k, id)
        }

        @Suppress("UNCHECKED_CAST")
        operator fun get(k: String): Set<String>? = when (val v = map[k]) {
            null -> null
            is String -> setOf(v)
            else -> (v as Array<String>).toCollection(LinkedHashSet())
        }
    }

    init {
        for ((id, info) in titles) {
            val title = info.title
            val head = if (" - " in title) title.substringBeforeLast(" - ") else ""
            val names = listOf(listOf(title), info.syn, listOf(head))
            for (which in 0..2) {
                for (n in names[which]) {
                    if (n.isEmpty()) continue
                    val e = exactKey(n)
                    val s = spacedKey(n).let { if (it == e) e else it }
                    val c = compactKey(n).let { if (it == s) s else if (it == e) e else it }
                    levels.forEachIndexed { i, (key, w) ->
                        if (w != which) return@forEachIndexed
                        val k = when (key) { Key.EXACT -> e; Key.SPACED -> s; Key.COMPACT -> c }
                        if (k.isNotEmpty()) indexes[i].add(k, id)
                    }
                }
            }
        }
    }

    private fun key(k: Key, text: String): String = when (k) {
        Key.EXACT -> exactKey(text)
        Key.SPACED -> spacedKey(text)
        Key.COMPACT -> compactKey(text)
    }

    private fun lookup(name: String): Set<String> {
        val hits = ArrayList<Pair<Int, Set<String>>>()
        levels.forEachIndexed { i, (k, which) ->
            val key = key(k, name)
            if (key.isNotEmpty()) indexes[i][key]?.let { hits += which to it }
        }
        if (hits.isEmpty()) return emptySet()
        val first = hits[0].second.toSet()
        if (first.size > 1) {
            for ((which, found) in hits.drop(1)) {
                val both = found intersect first
                if (which == 0 && both.size == 1) return both
            }
        }
        return first
    }

    private fun info(id: String): TitleEntry? = titles[id]

    private fun fits(ids: Set<String>, nFiles: Int): Set<String> {
        val ok = ids.filter { episodesFit(info(it), nFiles) }.toSet()
        val exact = ok.filter { nFiles > 0 && info(it)?.episodes == nFiles }.toSet()
        return if (ok.size > 1 && exact.size == 1) exact else ok
    }

    private fun loose(nameIn: String, nFiles: Int): Set<String> {
        val name = nameIn.trim()
        val stripped = ENDING.replace(name, "").trim()
        if (stripped.isNotEmpty() && stripped != name) {
            val found = fits(lookup(stripped), nFiles)
            if (Regex("special|ova|ona", RegexOption.IGNORE_CASE).containsMatchIn(name.substring(stripped.length.coerceAtMost(name.length)))) {
                val notTv = { ids: Set<String> -> ids.filter { info(it)?.type.let { t -> t != "TV" && !t.isNullOrEmpty() } }.toSet() }
                return notTv(found).ifEmpty { notTv(words(name, nFiles)) }
            }
            if (found.isNotEmpty()) return found
        }
        val base = stripped.ifEmpty { name }
        if (" - " in base) {
            val found = fits(lookup(base.substringBeforeLast(" - ")), nFiles)
            if (found.size == 1) return found
        }
        SEASON.matchEntire(base)?.let { m ->
            val number = (m.groupValues[2].ifEmpty { m.groupValues[3] }).toInt()
            val found = sequel(m.groupValues[1], number, nFiles)
            if (found.isNotEmpty()) return found
        }
        return words(name, nFiles).ifEmpty { if (stripped.isNotEmpty() && stripped != name) words(stripped, nFiles) else emptySet() }
    }

    private fun sequel(base: String, number: Int, nFiles: Int): Set<String> {
        val start = lookup(base)
        if (start.size != 1 || number !in 2..12) return emptySet()
        val key = compactKey(base)
        var current = start.first()
        repeat(number - 1) {
            val year = info(current)?.year ?: 0
            var later = (info(current)?.rel ?: emptyList()).filter { r ->
                val e = info(r) ?: return@filter false
                (e.type == "TV" || e.type == "ONA") && (e.year ?: 0) >= year && r != current &&
                    (listOf(e.title) + e.syn).any { key in compactKey(it) }
            }
            if (later.isEmpty()) return emptySet()
            val first = later.minOf { info(it)?.year ?: 0 }
            later = later.filter { (info(it)?.year ?: 0) == first }
            if (later.size != 1) return emptySet()
            current = later[0]
        }
        return fits(setOf(current), nFiles)
    }

    /** First word -> (id, spaced title) pairs, flat (id, title, id, title …): 0.61.2, no word lists kept per title. */
    private val wordIndex: Map<String, ArrayList<String>> by lazy {
        val index = HashMap<String, ArrayList<String>>()
        for ((id, info) in titles) {
            for (n in listOf(info.title) + info.syn) {
                val spaced = spacedKey(n)
                if (spaced.isEmpty()) continue
                val first = spaced.substringBefore(' ')
                index.getOrPut(first) { ArrayList(4) }.apply { add(id); add(spaced) }
            }
        }
        index
    }

    private fun words(name: String, nFiles: Int): Set<String> {
        val w = spacedKey(name).split(' ').filter { it.isNotEmpty() }
        if (w.size < 3) return emptySet()
        val list = wordIndex[w[0]] ?: return emptySet()
        val hits = ArrayList<Pair<String, List<String>>>()
        var j = 0
        while (j + 1 < list.size) {
            val title = list[j + 1].split(' ')
            if (w.size * 2 >= title.size && subsequence(w, title)) hits += list[j] to title
            j += 2
        }
        val ending = hits.filter { (_, title) -> title.last() == w.last() }.map { it.first }.toSet()
        val found = fits(ending.ifEmpty { hits.map { it.first }.toSet() }, nFiles)
        return if (found.size == 1) found else emptySet()
    }

    /** True if the folder name is this entry's title or alternative title (case and punctuation ignored), and no other entry has it. */
    fun isCertain(folder: String, malId: String?): Boolean {
        if (malId.isNullOrEmpty()) return false
        val name = BRACKETS.replace(folder, " ").trim()
        val year = YEAR.find(name)?.groupValues?.get(1)?.toInt()
        val variants = ArrayList(listOf(folder.trim(), name))
        if (year != null) variants += YEAR.replace(name, " ")
        val certainLevels = listOf(Key.EXACT to setOf(0, 1), Key.SPACED to setOf(0, 1), Key.COMPACT to setOf(0))
        for (variant in variants) {
            for ((k, whiches) in certainLevels) {
                val key = key(k, variant)
                if (key.isEmpty()) continue
                var found = HashSet<String>()
                levels.forEachIndexed { i, (fn, which) -> if (fn == k && which in whiches) indexes[i][key]?.let { found.addAll(it) } }
                if (year != null && found.size > 1) {
                    val same = found.filter { info(it)?.year == year }
                    if (same.isNotEmpty()) found = HashSet(same)
                }
                if (found == setOf(malId)) return true
            }
        }
        return false
    }

    /** (MyAnimeList id, "") or (null, reason). */
    fun match(folder: String, library: String = "", nFiles: Int = 0): Pair<String?, String> {
        val name = BRACKETS.replace(folder, " ").trim()
        val year = YEAR.find(name)?.groupValues?.get(1)?.toInt()
        var candidates: Set<String> = if (name != folder.trim()) lookup(folder.trim()) else emptySet()
        if (candidates.isEmpty()) candidates = lookup(name)
        if (candidates.isEmpty() && year != null) candidates = lookup(YEAR.replace(name, " "))
        if (candidates.isEmpty() && TV_END.containsMatchIn(name)) candidates = lookup(TV_END.replace(name, ""))
        if (candidates.isEmpty() && NUM_END.containsMatchIn(name)) candidates = lookup(NUM_END.replace(name, ""))
        if (candidates.isEmpty()) candidates = loose(name, nFiles)
        if (candidates.isEmpty()) return null to "No MyAnimeList title matches this folder name"
        val lib = library.lowercase()
        if (year != null) {
            val fitting = candidates.filter { val y = info(it)?.year; y == null || kotlin.math.abs(y - year) <= 1 }.toSet()
            if (fitting.isEmpty()) return null to "The year in the folder name ($year) doesn't fit the MyAnimeList entries with this title"
            candidates = fitting
            if (nFiles <= 1 && ("movie" in lib || "film" in lib)) {
                val films = candidates.filter { val e = info(it); !((e?.type == "TV" || e?.type == "ONA") && (e.episodes ?: 0) > 1) }.toSet()
                if (films.isEmpty()) return null to "The folder looks like a film, but the MyAnimeList entry with this title is a series"
                candidates = films
            }
        }
        if (candidates.size == 1) return candidates.first() to ""
        var narrowed = candidates
        if (year != null) narrowed = narrowed.filter { info(it)?.year == year }.toSet().ifEmpty { narrowed }
        if (narrowed.size > 1 && nFiles > 0) narrowed = narrowed.filter { info(it)?.episodes == nFiles }.toSet().ifEmpty { narrowed }
        if (narrowed.size > 1) {
            val types = TYPE_HINTS.firstOrNull { (word, _) -> word in lib }?.second ?: setOf("TV")
            narrowed = narrowed.filter { info(it)?.type in types }.toSet().ifEmpty { narrowed }
        }
        if (narrowed.size == 1) return narrowed.first() to ""
        val options = narrowed.sortedWith(compareBy({ info(it)?.year ?: 0 }, { it })).take(4)
            .joinToString(", ") { "${info(it)?.title} (${info(it)?.type}, ${info(it)?.year})" }
        return null to "Several MyAnimeList entries fit this name; add the year to the folder name to pick one: $options"
    }

    /**
     * Entries whose titles contain [query]'s words, best first (for picking a match by hand later).
     * 0.71.0 (the Shield froze on Review → Needs a look and was closed): this used to fold every title and alternative
     * title of the ~30,000 entries again on each call (several calls per show). It now walks the spaced keys the
     * index already holds, so no title is folded again.
     */
    fun search(query: String, limit: Int = 20): List<TitleEntry> {
        val q = spacedKey(query)
        if (q.isEmpty()) return emptyList()
        val best = HashMap<String, Int>()
        for (i in SEARCHED) indexes[i].each { k, id ->
            val rank = when {
                k == q -> 0
                k.startsWith(q) -> 1
                q in k -> 2
                else -> return@each
            }
            val was = best[id]
            if (was == null || rank < was) best[id] = rank
        }
        return best.entries.mapNotNull { (id, rank) -> titles[id]?.let { rank to it } }
            .sortedWith(compareBy({ it.first }, { it.second.title.length }))
            .take(limit).map { it.second }
    }

    companion object {
        /** The spaced-key indexes of main titles (2) and alternative titles (3), see [levels]. */
        private val SEARCHED = intArrayOf(2, 3)
        private val BRACKETS = Regex("\\[[^\\]]*\\]|\\{[^}]*\\}")
        private val YEAR = Regex("\\((19\\d\\d|20\\d\\d)\\)")
        private val TV_END = Regex("\\s\\(?TV\\)?$")
        private val NUM_END = Regex("\\s(?:-\\s*)?\\d{1,3}$")
        private val ENDING = uRegex("\\s*(?:\\((?:live|special|specials|ova|ona|tv|bd|dvd)\\)|-\\s*(?:weekly|special|specials)|\\b(?:special|specials))\\s*$",
            RegexOption.IGNORE_CASE,
        )
        private val SEASON = Regex("^(.*?)\\s*-?\\s*(?:(\\d{1,2})(?:st|nd|rd|th)\\s+season|season\\s+(\\d{1,2}))\\s*$", RegexOption.IGNORE_CASE)
        private val TYPE_HINTS = listOf(
            "movie" to setOf("MOVIE"), "film" to setOf("MOVIE"),
            "ova" to setOf("OVA", "SPECIAL", "ONA"), "special" to setOf("SPECIAL", "OVA", "ONA"),
        )
        private val COMBINING = Regex("\\p{Mn}+")
        private val NON_WORD = uRegex("[\\W_]+")
        private val SPACE = uRegex("\\s+")

        /** Python's casefold(), near enough for titles. */
        private fun casefold(text: String): String = text.lowercase(java.util.Locale.ROOT).replace("ß", "ss")

        private fun fold(text: String): String =
            casefold(COMBINING.replace(Normalizer.normalize(text, Normalizer.Form.NFKD), "")).replace("&", " and ")

        fun exactKey(text: String): String =
            casefold(Normalizer.normalize(text, Normalizer.Form.NFKC)).split(SPACE).filter { it.isNotEmpty() }.joinToString(" ")

        fun spacedKey(text: String): String = NON_WORD.replace(fold(text), " ").split(' ').filter { it.isNotEmpty() }.joinToString(" ")

        fun compactKey(text: String): String = NON_WORD.replace(fold(text), "")

        private fun episodesFit(info: TitleEntry?, nFiles: Int): Boolean {
            val eps = info?.episodes
            return nFiles == 0 || eps == null || eps == 0 || nFiles <= eps
        }

        private fun subsequence(short: List<String>, long: List<String>): Boolean {
            val it = long.iterator()
            return short.all { w ->
                var found = false
                while (it.hasNext()) if (it.next() == w) { found = true; break }
                found
            }
        }
    }
}
