package io.github.patschgoo.anibox.player

import io.github.patschgoo.anibox.sync.SkipMark

/**
 * The player's extras, like the PC player: Skip opening/ending, "Still watching?" and the sleep timer.
 * No Android in here, so the tests drive it.
 */
object PlayerExtras {
    /** "Still watching?" comes after this many episodes started by themselves in a row. */
    const val STILL_WATCHING_AFTER = 3

    /** The opening or ending (or another of [kinds]) playing at [position], while more than a second and a half of it is left. */
    fun skipAt(marks: List<SkipMark>, position: Double, kinds: Set<String> = setOf(OPENING, ENDING)): SkipMark? =
        marks.firstOrNull { it.kind in kinds && position >= it.start && position < it.end - 1.5 }

    /**
     * Whether [mark] is skipped by itself: the setting for its kind is on, and it wasn't skipped (or
     * seeked back into) in this episode already ([done] holds the starts of the ones skipped).
     */
    fun autoSkip(
        mark: SkipMark, openings: Boolean, endings: Boolean, done: Set<Double>,
        recaps: Boolean = false, previews: Boolean = false,
    ): Boolean {
        if (mark.start in done) return false
        return when (mark.kind) {
            OPENING -> openings
            ENDING -> endings
            RECAP -> recaps
            PREVIEW -> previews
            else -> false
        }
    }

    /** An ending or preview that reaches the episode's last 20 s: skipping it is the same as the episode's end
     *  (a preview mark in the middle of the file, e.g. from a bad AniSkip entry, is not). */
    fun endingIsEnd(mark: SkipMark, duration: Double): Boolean =
        duration > 0 && (mark.kind == ENDING || mark.kind == PREVIEW) && mark.end >= duration - 20

    /**
     * [marks] plus a "preview" from the end of the last ending to the end of the file when 15–100 s are left
     * after it (the next episode's preview), like the PC's aniskip.with_preview (shared cases in aniskip_fit.json).
     */
    fun withPreview(marks: List<SkipMark>, duration: Double): List<SkipMark> {
        if (duration <= 0 || marks.any { it.kind == PREVIEW }) return marks
        val end = marks.filter { it.kind == ENDING }.maxOfOrNull { it.end } ?: return marks
        if (duration - end < PREVIEW_MIN || duration - end > PREVIEW_MAX) return marks
        return (marks + SkipMark(PREVIEW, end, duration)).sortedBy { it.start }
    }

    /** After [autoStarted] episodes in a row started by themselves, ask before starting another. */
    fun askStillWatching(autoStarted: Int): Boolean = autoStarted >= STILL_WATCHING_AFTER

    /** The sleep timer's choices in minutes; [END_OF_EPISODE] stops after this episode, 0 is off. */
    val SLEEP_CHOICES = listOf(15, 30, 45, 60, 90)
    const val END_OF_EPISODE = -1

    const val OPENING = "opening"
    const val ENDING = "ending"
    const val RECAP = "recap"
    const val PREVIEW = "preview"
    val ALL_KINDS = setOf(OPENING, ENDING, RECAP, PREVIEW)
    const val PREVIEW_MIN = 15.0
    const val PREVIEW_MAX = 100.0
}
