package io.github.patschgoo.anibox.player

import io.github.patschgoo.anibox.library.Watching
import io.github.patschgoo.anibox.sync.Episode
import io.github.patschgoo.anibox.sync.ProgressStore
import io.github.patschgoo.anibox.sync.Show

/**
 * What playing one show's episodes does to the progress (no mpv in here, so the tests drive it):
 * - starts [resumeBack] seconds before the saved place (from the start when it's watched or early);
 * - nothing is saved until the episode really plays (a failed or cancelled open changes nothing);
 * - keeps the place on this phone every few seconds, and a journal line at most every 30 s;
 * - a line right away on pause, stop, the 95 % mark and the episode's end;
 * - at the end: watched, place back to 0, and the next episode (if any) is offered;
 * - progress.json is written on a background thread ([ProgressStore.saveSoon]: the ticks run on the main
 *   thread); the journal line itself is queued at once;
 * - on a channel ([markFromBefore] < 1): watched only when this session started the episode early enough,
 *   so tuning in during an episode's last minute only keeps the place (marks are never taken away).
 */
class PlaybackSession(
    val show: Show,
    private val progress: ProgressStore,
    private val playable: (Episode) -> Boolean,
    private val resumeBack: Int = 10,
    /** Filler/recap episodes "next" passes over (Settings); never on a channel. Before [ticks], so a trailing lambda stays the clock. */
    private val passOver: (Episode) -> Boolean = { false },
    /** False on a channel that doesn't count what's watched: nothing is saved at all. */
    private val keep: Boolean = true,
    /** Watched (95 % or the end) only when the episode started before this share of it here; 1 = always. */
    private val markFromBefore: Double = 1.0,
    /** Seconds on a clock that only goes forward (for the "every 30 s"). */
    private val ticks: () -> Double = { System.nanoTime() / 1e9 },
) {
    /** Whoever opened it: their place and marks stay theirs, also when the device goes back to the kids profile (0.88.0). */
    private val who = progress.profile
    private fun <T> kept(body: (ProgressStore) -> T): T = progress.inProfile(who, body)

    var index: Int = -1
        private set
    val episode: Episode? get() = show.episodes.getOrNull(index)

    private var lastLocal = Double.NEGATIVE_INFINITY
    private var lastJournal = Double.NEGATIVE_INFINITY
    private var watchedMarked = false
    private var position = 0.0
    private var duration = 0.0
    /** A real position came from mpv for this episode (before that, pause/stop saves nothing). */
    private var played = false
    /** Where this session started the episode (seconds). */
    private var startedAt = 0.0

    /** This session may mark the episode watched (see [markFromBefore]). */
    val mayMark: Boolean get() = mayMarkWatched(startedAt, duration, markFromBefore)

    /** 95 % marks watched only when [mayMark]; otherwise no place is ever high enough. */
    private fun watchedAt(): Double = if (mayMark) ProgressStore.watchedAt else Double.POSITIVE_INFINITY

    /** Where [key] starts (seconds): 0 when it's watched or [fromStart], else [resumeBack] before the saved place. */
    fun startFor(key: String, fromStart: Boolean = false): Double {
        val p = progress.get(key) ?: return 0.0
        if (fromStart || p.watched) return 0.0
        return Watching.resumeFrom(p.position, p.duration, resumeBack)
    }

    /**
     * The player is about to open [key] at [start]. Nothing is saved yet: opening an episode that then
     * doesn't play (or is closed at once) must not move its place back by [resumeBack] or look "newer"
     * than the PC's place. The first line goes out once it plays ([tick]).
     */
    fun begin(key: String, start: Double) {
        index = show.episodes.indexOfFirst { it.key == key }
        position = start
        startedAt = start
        duration = progress.get(key)?.duration ?: episode?.duration ?: 0.0
        watchedMarked = false
        played = false
        lastJournal = Double.NEGATIVE_INFINITY
        lastLocal = Double.NEGATIVE_INFINITY
    }

    /** About once a second while playing. Returns true when a journal line was queued. */
    fun tick(pos: Double, dur: Double): Boolean {
        val key = episode?.key ?: return false
        position = pos
        if (dur > 0) duration = dur
        played = true
        if (!keep) return false
        val now = ticks()
        if (!watchedMarked && duration > 0 && pos >= duration * ProgressStore.watchedAt && mayMark) {
            watchedMarked = true
            kept { it.savePosition(key, pos, duration, journal = true) }
            lastJournal = now
            lastLocal = now
            progress.saveSoon()
            return true
        }
        if (now - lastLocal < SAVE_EVERY) return false
        val journal = now - lastJournal >= JOURNAL_EVERY
        kept { it.savePosition(key, pos, duration, journal, watchedAt()) }
        lastLocal = now
        if (journal) {
            lastJournal = now
            progress.saveSoon()
        }
        return journal
    }

    /** Paused, stopped, gone to the background, or switching episodes: the place goes out right away. */
    fun pauseOrStop(pos: Double = position, dur: Double = duration) {
        val key = episode?.key ?: return
        if (!played || !keep) return // it never played: the saved place stays as it was
        if (pos > 0 || dur > 0) {
            position = pos
            if (dur > 0) duration = dur
        }
        kept { it.savePosition(key, position, duration, journal = true, watchedAt = watchedAt()) }
        lastJournal = ticks()
        lastLocal = lastJournal
        progress.saveSoon()
    }

    /** Played to the end. Returns the next playable episode (or null). */
    fun ended(dur: Double = duration): Episode? {
        val key = episode?.key ?: return null
        if (dur > 0) duration = dur
        if (keep && mayMark) {
            kept { it.finished(key, duration) }
            progress.saveSoon()
        } else if (keep && played) {
            // tuned in too late on a channel: only the place is kept
            kept { it.savePosition(key, position, duration, journal = true, watchedAt = Double.POSITIVE_INFINITY) }
            progress.saveSoon()
        }
        watchedMarked = true
        return neighbour(1)
    }

    /** The playable episode [step] places away (+1 next, -1 previous), or null. */
    fun neighbour(step: Int): Episode? {
        // "01v2" right after "01": a copy of the episode just played isn't "next" (review LOGIC-002)
        val groups = Watching.copyGroups(show.episodes)
        val same = show.episodes.getOrNull(index)?.let { groups[it.key] }
        fun copy(e: Episode) = step == 1 && same != null && groups[e.key] == same
        if (step == 1) {
            // the next one that isn't passed over; when only such episodes are left, simply the next one
            for (j in index + 1 until show.episodes.size) {
                val e = show.episodes[j]
                if (playable(e) && !passOver(e) && !copy(e)) return e
            }
        }
        var i = index + step
        while (i in show.episodes.indices && copy(show.episodes[i])) i += step
        while (i in show.episodes.indices) {
            if (playable(show.episodes[i])) return show.episodes[i]
            i += step
        }
        return null
    }

    companion object {
        /**
         * Whether a session that started an episode at [start] seconds may mark it watched: always when [before] >= 1,
         * else only when it started before that share of the episode (an unknown length counts as too late).
         */
        fun mayMarkWatched(start: Double, duration: Double, before: Double): Boolean =
            before >= 1.0 || (duration > 0 && start < duration * before)

        /** A channel marks watched only when it showed you the episode from before its middle. */
        const val CHANNEL_MARK_BEFORE = 0.5

        /** At the real end (mpv's "end of file" also comes when the stream drops halfway). */
        fun reachedEnd(position: Double, duration: Double): Boolean =
            duration > 0 && (position >= duration * ProgressStore.watchedAt || duration - position <= 20.0)

        const val SAVE_EVERY = 5.0
        const val JOURNAL_EVERY = 30.0
        const val COUNTDOWN = 10
    }
}
