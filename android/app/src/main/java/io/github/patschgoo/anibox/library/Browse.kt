package io.github.patschgoo.anibox.library

import io.github.patschgoo.anibox.net.NaturalOrder
import io.github.patschgoo.anibox.sync.LocalProgress
import io.github.patschgoo.anibox.sync.Show
import java.text.Normalizer

/** The Library page's choices, like on the PC: Anime (with its MyAnimeList types), Series, Movies, Documentaries and
 *  Home videos (PC 1.88). */
enum class Kind(val label: String) {
    ANIME("Anime"), SERIES("Series"), MOVIES("Movies"), DOCUMENTARIES("Documentaries"), HOME_VIDEOS("Home videos")
}

/** The anime types (MyAnimeList's, lower case) and their names on the PC. "" = all. */
val ANIME_TYPES: List<Pair<String, String>> = listOf(
    "" to "All", "tv" to "Series", "movie" to "Movies", "ova" to "OVAs", "special" to "Specials", "ona" to "ONAs", "music" to "Music videos",
)

enum class Sort(val label: String) { TITLE("Title"), RECENT("Recently watched"), YEAR("Newest first"), YEAR_OLD("Oldest first") }

/** The PC's Watching / Not started / Watched chips (ALL = no chip picked). */
enum class WatchState { ALL, WATCHING, NOT_STARTED, WATCHED }

/** The language filter (from the PC's sound and subtitle languages per show). */
enum class LangFilter(val audio: String?, val sub: String?) {
    NONE(null, null), JA("ja", null), DUB_DE("de", null), DUB_EN("en", null), SUB_DE(null, "de"), SUB_EN(null, "en");

    fun matches(s: Show): Boolean = (audio == null || audio in s.audio) && (sub == null || sub in s.subs)
}

object Browse {
    fun kindOf(show: Show): Kind = when (show.kind) {
        "anime" -> Kind.ANIME
        "movie", "movies" -> Kind.MOVIES
        "documentary" -> Kind.DOCUMENTARIES
        "homevideo" -> Kind.HOME_VIDEOS
        else -> Kind.SERIES
    }

    /** The kinds that have shows (in the PC's order). */
    fun kinds(shows: List<Show>): List<Kind> = Kind.entries.filter { k -> shows.any { kindOf(it) == k } }

    /** The anime types present, with how many shows each has (always "All" first). */
    fun animeTypes(shows: List<Show>): List<Triple<String, String, Int>> {
        val anime = shows.filter { kindOf(it) == Kind.ANIME }
        val counts = anime.groupingBy { it.atype }.eachCount()
        return ANIME_TYPES.mapNotNull { (key, label) ->
            if (key.isEmpty()) Triple(key, label, anime.size) else counts[key]?.let { Triple(key, label, it) }
        }
    }

    fun filter(
        shows: List<Show>,
        kind: Kind?,
        atype: String,
        query: String,
        state: WatchState = WatchState.ALL,
        lang: LangFilter = LangFilter.NONE,
        progress: Map<String, LocalProgress> = emptyMap(),
    ): List<Show> {
        val q = fold(query)
        return shows.filter { s ->
            (kind == null || kindOf(s) == kind) &&
                (kind != Kind.ANIME || atype.isEmpty() || s.atype == atype) &&
                (q.isEmpty() || matches(s, q)) &&
                (state == WatchState.ALL || stateOf(s, progress) == state) &&
                lang.matches(s)
        }
    }

    /** Watched = every episode watched; Watching = something watched or started; else Not started. */
    fun stateOf(s: Show, progress: Map<String, LocalProgress>): WatchState {
        if (s.episodes.isEmpty()) return WatchState.NOT_STARTED
        val watched = s.episodes.count { progress[it.key]?.watched == true }
        if (watched == s.episodes.size) return WatchState.WATCHED
        if (watched > 0 || s.episodes.any { (progress[it.key]?.position ?: 0.0) > 0 }) return WatchState.WATCHING
        return WatchState.NOT_STARTED
    }

    /** The language filters that would find something here (NONE first). */
    fun langFilters(shows: List<Show>): List<LangFilter> =
        LangFilter.entries.filter { it == LangFilter.NONE || shows.any(it::matches) }

    private fun matches(s: Show, q: String): Boolean =
        listOf(s.title, s.englishTitle, s.originalTitle, s.folder, s.sortTitle).any { fold(it).contains(q) }

    /** Lower case, accents and punctuation ignored ("Kaze no Tabi!" finds "kaze no tabi"). */
    fun fold(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFKD)
        .replace(Regex("\\p{M}+"), "")
        .lowercase()
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .trim()

    /** The name a show is sorted by: its sort title, else its title (a leading "The"/"A" is kept, like the PC). */
    fun sortName(s: Show): String = s.sortTitle.ifEmpty { s.title }

    val byTitle: Comparator<Show> = Comparator<Show> { a, b -> NaturalOrder.compare(sortName(a), sortName(b)) }
        .thenBy { it.id }

    /** A show's date for sorting: a home video's date ("2019-07-14" / "2019"), else its year, else "". */
    private fun dateKey(s: Show): String = s.date.ifEmpty { s.year?.toString().orEmpty() }

    /** [kind] Home videos: Title (the default) sorts newest date first there, like the PC. */
    fun sort(shows: List<Show>, sort: Sort, progress: Map<String, LocalProgress>, kind: Kind? = null): List<Show> = when (sort) {
        Sort.TITLE -> if (kind == Kind.HOME_VIDEOS) sort(shows, Sort.YEAR, progress) else shows.sortedWith(byTitle)
        Sort.YEAR -> shows.sortedWith(compareByDescending<Show> { dateKey(it).ifEmpty { null } ?: "" }.then(byTitle))
        Sort.YEAR_OLD -> shows.sortedWith(compareBy<Show> { dateKey(it).ifEmpty { "9999" } }.then(byTitle))
        Sort.RECENT -> {
            val last = shows.associate { s -> s.id to (s.episodes.maxOfOrNull { progress[it.key]?.updated ?: 0.0 } ?: 0.0) }
            shows.sortedWith(compareByDescending<Show> { last[it.id] ?: 0.0 }.then(byTitle))
        }
    }
}
