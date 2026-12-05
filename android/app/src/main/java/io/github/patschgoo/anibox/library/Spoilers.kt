package io.github.patschgoo.anibox.library

import java.math.BigDecimal
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Spoiler-free mode and Labs (0.35.0, like the PC's 1.63): pure rules, so they can be tested without Android.
 * This device's own choice is "" (follow the PC), "on" or "off".
 */
object Spoilers {
    /** This device's choice, else the PC's. */
    fun pick(own: String, pc: Boolean): Boolean = when (own) {
        "on" -> true
        "off" -> false
        else -> pc
    }

    /** An episode's title, picture and description stay hidden: spoiler-free, not watched yet, not revealed. */
    fun hide(enabled: Boolean, watched: Boolean, revealed: Boolean): Boolean = enabled && !watched && !revealed

    /** The episode's title as a row shows it: only its label ("Episode 5") while it's hidden. */
    fun head(label: String, title: String, hidden: Boolean): String =
        if (hidden || title.isEmpty() || title == label) label else "$label · $title"
}

/**
 * Subtitle timing per show (0.35.0, like the PC's 1.63): seconds, + = the subtitles come later (mpv's sub-delay).
 * This device's own value wins; else the PC's ("subDelay" in library.json); 0 = on time.
 */
object SubDelay {
    const val LIMIT = 600.0
    const val STEP = 0.1

    /** Rounded to milliseconds, within ±10 minutes; 0 for anything that isn't a number. */
    fun clean(seconds: Double): Double {
        if (seconds.isNaN() || seconds.isInfinite()) return 0.0
        val v = (seconds.coerceIn(-LIMIT, LIMIT) * 1000.0).roundToLong() / 1000.0
        return if (abs(v) < 0.0005) 0.0 else v
    }

    fun step(now: Double, by: Double): Double = clean(now + by)

    /** This device's own timing for the show, else the PC's. */
    fun effective(own: Double?, pc: Double): Double = clean(own ?: pc)

    /** "0.4", "1.25" (no sign, no trailing zeros), for "Subtitles 0.4 s later". */
    fun amount(seconds: Double): String = BigDecimal.valueOf(abs(clean(seconds))).stripTrailingZeros().toPlainString()
}
