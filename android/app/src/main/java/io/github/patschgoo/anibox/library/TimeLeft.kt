package io.github.patschgoo.anibox.library

import io.github.patschgoo.anibox.sync.Episode
import io.github.patschgoo.anibox.sync.LocalProgress
import io.github.patschgoo.anibox.sync.Show
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * "N episodes left · about X h Y min · at K a day you finish on <date>" on a show's page: the same rules as the
 * PC's timeleft.py. Lengths: what AniBox measured for the file, else MyAnimeList's length per episode, else 24
 * minutes (the one you're in counts with what's left of it). K: this profile's own pace for the show, episodes
 * marked watched in the last 14 days per day since the first of them (rounded up, at least 1), else 3.
 */
object TimeLeft {
    const val DEFAULT_LENGTH = 24 * 60.0
    const val PACE_DAYS = 14
    const val DEFAULT_PACE = 3
    const val MIN_LENGTH = 60.0

    data class Result(val episodes: Int, val seconds: Double, val pace: Int, val ownPace: Boolean, val finish: LocalDate)

    /** Episodes of [show] marked watched per day over the last 14 days (rounded up), null without any. [now] in unix seconds. */
    fun pace(show: Show, progress: Map<String, LocalProgress>, now: Double): Int? {
        val since = now - PACE_DAYS * 86_400.0
        val times = show.episodes.mapNotNull { e -> progress[e.key]?.takeIf { it.watched }?.updated }.filter { it in since..(now + 60) }
        if (times.isEmpty()) return null
        val days = min(PACE_DAYS, max(1, ceil((now - times.min()) / 86_400.0).toInt()))
        return max(1, ceil(times.size.toDouble() / days).toInt())
    }

    /** Null when every episode is watched. [now] in unix seconds; [zone] for the finishing day. */
    fun of(
        show: Show,
        progress: Map<String, LocalProgress>,
        now: Double = System.currentTimeMillis() / 1000.0,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Result? {
        val left = show.episodes.filter { progress[it.key]?.watched != true }
        if (left.isEmpty()) return null
        val fallback = show.episodeLength?.takeIf { it >= MIN_LENGTH } ?: DEFAULT_LENGTH
        val seconds = left.sumOf { e -> remaining(e, progress[e.key], fallback) }
        val own = pace(show, progress, now)
        val k = own ?: DEFAULT_PACE
        val days = ceil(left.size.toDouble() / k).toLong()
        val today = Instant.ofEpochMilli((now * 1000).toLong()).atZone(zone).toLocalDate()
        return Result(left.size, seconds, k, own != null, today.plusDays(days - 1))
    }

    private fun remaining(e: Episode, p: LocalProgress?, fallback: Double): Double {
        val n = e.duration?.takeIf { it >= MIN_LENGTH } ?: p?.duration?.takeIf { it >= MIN_LENGTH } ?: fallback
        return max(0.0, n - min(p?.position ?: 0.0, n))
    }
}

/** Filler and recap episodes (MyAnimeList's marks from the PC): "Next" passes over them when the settings say so. */
object EpisodeSkip {
    fun passOver(e: Episode, fillers: Boolean, recaps: Boolean): Boolean = (fillers && e.filler) || (recaps && e.recap)
}
