package io.github.patschgoo.anibox.player

import io.github.patschgoo.anibox.sync.SkipMark

/**
 * The player's extras, like the PC player: Skip opening/ending, "Still watching?" and the sleep timer.
 * No Android in here, so the tests drive it.
 */
object PlayerExtras {
    /** "Still watching?" comes after this many episodes started by themselves in a row. */
    const val STILL_WATCHING_AFTER = 3

    /** The opening or ending playing at [position], while more than a second and a half of it is left. */
    fun skipAt(marks: List<SkipMark>, position: Double): SkipMark? =
        marks.firstOrNull { (it.kind == OPENING || it.kind == ENDING) && position >= it.start && position < it.end - 1.5 }

    /**
     * Whether [mark] is skipped by itself: the setting for its kind is on, and it wasn't skipped (or
     * seeked back into) in this episode already ([done] holds the starts of the ones skipped).
     */
    fun autoSkip(mark: SkipMark, openings: Boolean, endings: Boolean, done: Set<Double>): Boolean {
        if (mark.start in done) return false
        return if (mark.kind == OPENING) openings else endings
    }

    /** An ending that reaches the episode's last 20 s: skipping it is the same as the episode's end. */
    fun endingIsEnd(mark: SkipMark, duration: Double): Boolean = mark.kind == ENDING && duration > 0 && mark.end >= duration - 20

    /** After [autoStarted] episodes in a row started by themselves, ask before starting another. */
    fun askStillWatching(autoStarted: Int): Boolean = autoStarted >= STILL_WATCHING_AFTER

    /** The sleep timer's choices in minutes; [END_OF_EPISODE] stops after this episode, 0 is off. */
    val SLEEP_CHOICES = listOf(15, 30, 45, 60, 90)
    const val END_OF_EPISODE = -1

    const val OPENING = "opening"
    const val ENDING = "ending"
}
