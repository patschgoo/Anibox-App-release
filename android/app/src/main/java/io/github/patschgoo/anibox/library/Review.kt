package io.github.patschgoo.anibox.library

import io.github.patschgoo.anibox.home.Matcher
import io.github.patschgoo.anibox.home.TitleEntry
import io.github.patschgoo.anibox.sync.Library
import io.github.patschgoo.anibox.sync.Show

/**
 * Review on the TV (like the PC's Review page, A22): which shows wait for a look, and which MyAnimeList
 * entries a folder could be. Nothing here changes anything; picks become decisions (sync/Decisions.kt).
 */
object Review {
    enum class Pile { NEEDS, LATER, APPROVED }

    /** Shows of anime libraries that wait for a look: the PC's pile when it told, else "the match isn't sure". */
    fun pile(lib: Library, pile: Pile): List<Show> = lib.shows.filter { s ->
        lib.kindOf(s.library).let { it == "anime" || it.isEmpty() && s.kind == "anime" } && pileOf(s) == pile
    }.sortedWith(compareBy({ if (it.malId == null) 1 else 0 }, { it.title.lowercase() }))

    fun pileOf(s: Show): Pile? = when {
        s.lock == "locked" || s.review == "locked" -> null
        s.review == "later" -> Pile.LATER
        s.review == "approved" -> Pile.APPROVED
        s.review in setOf("needs", "new", "nomatch") -> Pile.NEEDS
        s.review.isEmpty() && !s.certain -> Pile.NEEDS
        else -> null
    }

    /** Why a show waits, in a few words (English: the screen maps it to a text). */
    fun reason(s: Show, entry: TitleEntry?): String = when {
        s.malId == null -> "nomatch"
        s.review == "new" -> "new"
        entry != null && entry.episodes != null && entry.episodes > 0 && s.episodes.size > entry.episodes -> "episodes"
        !s.certain -> "unsure"
        else -> "unchecked"
    }

    private val brackets = Regex("\\[[^\\]]*\\]|\\([^)]*\\)|\\{[^}]*\\}")

    /** The current entry first, then up to [limit] others the folder name could be (fewer words when nothing fits). */
    fun candidates(s: Show, titles: Map<String, TitleEntry>, matcher: Matcher, limit: Int = 4): List<TitleEntry> {
        val out = LinkedHashMap<String, TitleEntry>()
        s.malId?.let { titles[it] }?.let { out[it.id] = it }
        val words = brackets.replace(s.folder, " ").split(Regex("\\s+")).filter { it.isNotEmpty() }
        var n = words.size
        while (n > 0 && out.size < limit + 1) {
            for (e in matcher.search(words.take(n).joinToString(" "), 12)) {
                if (out.size >= limit + 1) break
                out.putIfAbsent(e.id, e)
            }
            n--
        }
        val files = s.episodes.size
        val current = s.malId
        // entries whose episode count fits the files come first (after the current one)
        return out.values.sortedWith(compareBy({ if (it.id == current) 0 else 1 }, { if (fits(it, files)) 0 else 1 }))
    }

    fun fits(e: TitleEntry, files: Int): Boolean = e.episodes == null || e.episodes == 0 || files <= e.episodes
}
