package io.github.patschgoo.anibox.library

import io.github.patschgoo.anibox.sync.Episode
import io.github.patschgoo.anibox.sync.LocalProgress
import io.github.patschgoo.anibox.sync.Show
import kotlin.random.Random

/**
 * Surprise me (map A29): one random show from the libraries you pick, the same rules as the PC's surprise.py.
 * "Already watched" = every episode watched; a started show can still come up. Shows this device can't play
 * never come up. [pick] skips the shows already shown in this round until every other one had its turn.
 * The library given here is already the profile's own (a kids profile sees only its shows).
 */
object Surprise {
    const val MAX_RECENT = 200

    /** The picked libraries that exist, in [known]'s order; none or unknown = all of them. */
    fun cleanLibs(picked: Collection<String>, known: List<String>): List<String> =
        known.filter { it in picked }.ifEmpty { known }

    fun libraries(shows: List<Show>): List<Pair<String, Int>> =
        shows.groupingBy { it.library }.eachCount().toSortedMap(String.CASE_INSENSITIVE_ORDER).map { it.key to it.value }

    fun candidates(
        shows: List<Show>,
        libs: List<String>,
        watched: Boolean,
        progress: Map<String, LocalProgress>,
        available: (Episode) -> Boolean = { true },
    ): List<Show> {
        val allowed = libs.toSet()
        return shows.filter { s ->
            s.library in allowed && s.episodes.any(available) &&
                (watched || Browse.stateOf(s, progress) != WatchState.WATCHED)
        }
    }

    fun pick(pool: List<Show>, recent: List<String>, random: Random = Random.Default): Show? {
        if (pool.isEmpty()) return null
        val seen = recent.takeLast(MAX_RECENT).toSet()
        val fresh = pool.filter { it.id !in seen }
        return fresh.ifEmpty { pool }.random(random)
    }

    /** The libraries kept as one line in the settings ("" = all). */
    fun encode(libs: Collection<String>): String = libs.joinToString("\n")
    fun decode(line: String): List<String> = line.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
}
