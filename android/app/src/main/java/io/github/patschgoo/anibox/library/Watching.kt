package io.github.patschgoo.anibox.library

import io.github.patschgoo.anibox.sync.Episode
import io.github.patschgoo.anibox.sync.LocalProgress
import io.github.patschgoo.anibox.sync.Show

/** What you've watched and what comes next: the same rules as AniBox on the PC (app/anibox/watching.py). */
object Watching {
    /** Positions earlier than this start from the beginning. */
    const val RESUME_MIN_SECONDS = 30.0

    data class EpisodeState(val watched: Boolean, val position: Double, val duration: Double, val updated: Double) {
        val fraction: Float get() = if (duration > 0) (position / duration).toFloat().coerceIn(0f, 1f) else 0f
    }

    data class NextUp(val episode: Episode, val index: Int, val start: Double)

    fun state(e: Episode, progress: Map<String, LocalProgress>): EpisodeState {
        val p = progress[e.key]
        return EpisodeState(p?.watched ?: false, p?.position ?: 0.0, p?.duration ?: (e.duration ?: 0.0), p?.updated ?: 0.0)
    }

    /**
     * Episode key -> the episode it is a copy of (review LOGIC-002, like the PC's watching.copy_groups): files with the
     * same season and number ("Show 01.mkv" + "Show 01v2.mkv") are one episode for Continue watching, "next", totals and
     * "finished". Files without a number are one each; when every file has the same number (it's part of the title)
     * each file is its own episode.
     */
    fun copyGroups(eps: List<Episode>): Map<String, String> {
        val numbered = eps.filter { it.number != null }.map { it.season to it.number }.toSet()
        val group = !(numbered.size == 1 && eps.size >= 3)
        return eps.associate { e -> e.key to (if (group && e.number != null) "n:${e.season}:${e.number}" else "k:${e.key}") }
    }

    /** [progress] where a copy of a watched episode counts as watched too, unless that copy was played more recently itself. */
    fun withCopies(eps: List<Episode>, progress: Map<String, LocalProgress>): Map<String, LocalProgress> {
        val groups = copyGroups(eps)
        val seen = HashMap<String, Double>()
        for (e in eps) {
            val p = progress[e.key] ?: continue
            if (p.watched) groups[e.key]?.let { g -> seen[g] = maxOf(seen[g] ?: 0.0, p.updated) }
        }
        if (seen.isEmpty()) return progress
        val out = HashMap(progress)
        for (e in eps) {
            val g = groups[e.key] ?: continue
            val p = progress[e.key]
            val at = seen[g] ?: continue
            if (p?.watched != true && (p?.updated ?: 0.0) <= at) out[e.key] = (p ?: LocalProgress()).copy(watched = true)
        }
        return out
    }

    /** (episodes, watched episodes) with copies counted once. */
    fun totals(eps: List<Episode>, progress: Map<String, LocalProgress>): Pair<Int, Int> {
        val groups = copyGroups(eps)
        val watched = eps.filter { progress[it.key]?.watched == true }.mapNotNull { groups[it.key] }.toSet()
        return groups.values.toSet().size to watched.size
    }

    /**
     * [nextUp], passing over the episodes [skip] names (filler/recap episodes with the settings on) when one is
     * picked fresh: the one you're in the middle of stays, and when only such episodes are left they count
     * (like the PC's next_up(skip=…)).
     */
    fun nextUpSkipping(
        show: Show,
        progress: Map<String, LocalProgress>,
        available: (Episode) -> Boolean,
        skip: (Episode) -> Boolean,
    ): NextUp? {
        val plain = nextUp(show, progress, available)
        if (plain == null || plain.start > 0 || !skip(plain.episode)) return plain
        return nextUp(show, progress, available = { e -> available(e) && !skip(e) }) ?: plain
    }

    /**
     * The episode to play next and where to start (seconds, before the "go back a bit"): the one you were
     * on if it isn't watched; else the next unwatched one after it; else the first unwatched one.
     * [available] leaves out episodes this phone can't play (only on the PC).
     */
    fun nextUp(show: Show, progress: Map<String, LocalProgress>, available: (Episode) -> Boolean = { true }): NextUp? {
        val eps = show.episodes
        if (eps.isEmpty()) return null
        val withCopies = withCopies(eps, progress) // "01v2" isn't next after "01" was watched
        val states = eps.map { state(it, withCopies) }
        fun start(i: Int) = states[i].position.let { if (it >= RESUME_MIN_SECONDS) it else 0.0 }
        val touched = states.indices.filter { states[it].updated > 0 }
        if (touched.isNotEmpty()) {
            val last = touched.maxBy { states[it].updated }
            if (!states[last].watched && available(eps[last])) return NextUp(eps[last], last, start(last))
            for (i in last + 1 until eps.size) {
                if (!states[i].watched && available(eps[i])) return NextUp(eps[i], i, start(i))
            }
        }
        for (i in eps.indices) {
            if (!states[i].watched && available(eps[i])) return NextUp(eps[i], i, start(i))
        }
        return null
    }

    /** Where playback starts: [back] seconds before the saved place; from the start if it was early or at the very end. */
    fun resumeFrom(position: Double, duration: Double, back: Int): Double {
        if (position < RESUME_MIN_SECONDS || (duration > 0 && position >= duration - 15)) return 0.0
        return maxOf(0.0, position - back)
    }

    data class Card(
        val show: Show,
        val watched: Int,
        val total: Int,
        val lastPlayed: Double,
        val next: NextUp?,
    ) {
        val started: Boolean get() = lastPlayed > 0
        val finished: Boolean get() = total > 0 && watched >= total
    }

    /** [skip]: 0.60.0 (review D5) episodes to pass over when the next one is picked fresh (fillers/recaps with the setting on). */
    fun card(show: Show, progress: Map<String, LocalProgress>, available: (Episode) -> Boolean = { true },
             skip: (Episode) -> Boolean = { false }): Card {
        val eps = show.episodes
        val (total, watched) = totals(eps, progress) // copies count once (review LOGIC-002)
        val last = eps.maxOfOrNull { progress[it.key]?.updated ?: 0.0 } ?: 0.0
        return Card(show, watched, total, last, nextUpSkipping(show, progress, available, skip))
    }

    /** Shows you've started that have a next episode, most recently played first. */
    fun continueWatching(
        shows: List<Show>,
        progress: Map<String, LocalProgress>,
        limit: Int = 20,
        available: (Episode) -> Boolean = { true },
        /** 0.60.0 (review D5): fillers/recaps passed over when "Skip filler episodes"/"Skip recap episodes" is on. */
        skip: (Episode) -> Boolean = { false },
    ): List<Card> = shows.asSequence()
        .filter { s -> s.episodes.any { (progress[it.key]?.updated ?: 0.0) > 0 } }
        .map { card(it, progress, available, skip) }
        .filter { it.started && it.next != null }
        .sortedByDescending { it.lastPlayed }
        .take(limit)
        .toList()
}
