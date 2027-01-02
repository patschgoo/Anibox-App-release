package io.github.patschgoo.anibox.sync

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * 0.86.0 (kids lock, the user's picks of 12 Dec 2026): the rules for a kids profile on the phone and the Shield, the
 * same as on the PC (app/anibox/routes_profiles.py `_pf_pin_kind`, `_pf_check_pin`; app/anibox/kidslimits.py).
 * Pure, so the unit tests check them without a device.
 */
object KidsRules {
    /** What switching to [target] asks for: "" nothing, "own" the target's PIN, "grownup" any grown-up's PIN. */
    fun pinKind(target: ProfileInfo, current: ProfileInfo?, grownupPins: List<String>): String {
        if (current != null && target.id == current.id) return ""
        // leaving a kids profile: the PIN of any grown-up, whichever profile is picked (pick 1 A)
        if (current?.kids == true && grownupPins.isNotEmpty()) return "grownup"
        return if (target.hasPin) "own" else ""
    }

    /** Every grown-up's PIN hash this device knows: library.json's `grownupPins` and the PIN profiles' own. */
    fun grownupHashes(profiles: List<ProfileInfo>, extra: List<String>): List<String> =
        (extra + profiles.filter { !it.kids && it.hasPin }.map { it.pin }).filter { Pin.looksRight(it) }.distinct()

    // -- wrong PINs (pick 3 A): five in ten minutes, then a minute's wait ------------------------------------------

    const val MAX_FAILS = 5
    const val FAIL_WINDOW_S = 600.0
    const val WAIT_S = 60.0

    /** The wrong tries kept (unix seconds) and when the next try may be made. */
    data class Fails(val times: List<Double> = emptyList(), val waitUntil: Double = 0.0)

    /** Seconds left to wait before a PIN is checked at all (0 = none). */
    fun waitLeft(f: Fails, now: Double): Int = if (f.waitUntil > now) kotlin.math.ceil(f.waitUntil - now).toInt().coerceAtLeast(1) else 0

    /** One more wrong PIN: after [MAX_FAILS] within [FAIL_WINDOW_S] the count starts again with a [WAIT_S] wait. */
    fun wrong(f: Fails, now: Double): Fails {
        val times = f.times.filter { now - it < FAIL_WINDOW_S } + now
        return if (times.size >= MAX_FAILS) Fails(emptyList(), now + WAIT_S) else Fails(times, f.waitUntil)
    }

    /** How many wrong PINs go into the grown-ups' note with this one (0.88.0): earlier ones that fall out of the count
     *  now and nobody has heard of yet, and all of them when the wait starts. */
    fun toNote(before: Fails, after: Fails, now: Double): Int =
        before.times.count { now - it >= FAIL_WINDOW_S } + if (after.waitUntil > now) MAX_FAILS else 0

    // -- easy PINs (pick 11 B: a warning, the PIN may still be kept) -------------------------------------------------

    /** 0000, 1111, 1234, 4321, 1212, 2580 and the like: all one digit, a straight run up or down, a repeated pair, the
     *  keypad's middle column, or one of the most used PINs. */
    fun easyPin(pin: String): Boolean {
        if (!Regex("[0-9]{4,8}").matches(pin)) return false
        if (pin.toSet().size == 1) return true
        val steps = pin.zipWithNext { a, b -> (b - a) }
        if (steps.all { it == 1 } || steps.all { it == -1 }) return true
        if (pin.length % 2 == 0 && pin.chunked(2).toSet().size == 1) return true
        return pin in COMMON
    }

    private val COMMON = setOf("2580", "0852", "1004", "2000", "6969", "1122", "1313", "4444", "5683", "0007", "1010", "2468", "13579", "123123", "112233", "121212", "654321", "123456")

    // -- bedtime and the daily limit (pick 9 A) ----------------------------------------------------------------------

    /** Why a kids profile may not watch now: "bedtime", "limit" or null. Bedtime runs from [bedtime] ("HH:MM") until
     *  [MORNING]; [dailyMinutes] = 0 means no limit. [grantUntilS]: a grown-up's PIN gave 30 more minutes, until today's
     *  watching reaches this many seconds (0 = none). */
    fun blocked(bedtime: String, dailyMinutes: Int, watchedTodayS: Double, grantUntilS: Double, now: LocalDateTime): String? {
        if (grantUntilS > 0 && watchedTodayS < grantUntilS) return null
        val bed = parseTime(bedtime)
        if (bed != null && isNight(bed, now.toLocalTime())) return "bedtime"
        if (dailyMinutes > 0 && watchedTodayS >= dailyMinutes * 60.0) return "limit"
        return null
    }

    fun isNight(bed: LocalTime, t: LocalTime): Boolean =
        if (bed.isAfter(MORNING)) (!t.isBefore(bed) || t.isBefore(MORNING)) else (!t.isBefore(bed) && t.isBefore(MORNING))

    /** What a grown-up's PIN on the "Time's up" screen gives: 30 minutes from now. */
    fun grant(watchedTodayS: Double): Double = watchedTodayS + EXTRA_MIN * 60.0

    const val EXTRA_MIN = 30

    val MORNING: LocalTime = LocalTime.of(6, 0)

    fun parseTime(s: String): LocalTime? {
        val m = Regex("([01][0-9]|2[0-3]):([0-5][0-9])").matchEntire(s.trim()) ?: return null
        return LocalTime.of(m.groupValues[1].toInt(), m.groupValues[2].toInt())
    }

    /** The day a watch counts for: the morning starts a new one (a late episode after midnight counts for the evening). */
    fun watchDay(now: LocalDateTime): String = (if (now.toLocalTime().isBefore(MORNING)) now.toLocalDate().minusDays(1) else now.toLocalDate()).toString()

    fun isDay(s: String): Boolean = try { LocalDate.parse(s); true } catch (_: Exception) { false }

    /**
     * Today's watching of [profile] on every device: this device's own seconds plus, from each other device, its newest
     * `watch` decision for that profile and [day] (each line holds the device's whole day so far). [pcSeconds]: the
     * PC's own, from library.json.
     */
    fun watchedToday(profile: String, day: String, ownSeconds: Double, ownDevice: String, decisions: List<Decision>, pcSeconds: Double): Double {
        val others = decisions.filter { it.kind == Decision.WATCH && it.profile == profile && it.name == day && it.device != ownDevice }
            .groupBy { it.device }.values.sumOf { lines -> lines.maxOf { it.value.toDoubleOrNull() ?: 0.0 } }
        return ownSeconds + others + pcSeconds
    }

    /** The profile a device goes back to (pick 5 A): the kids profile used last here, else the first one. */
    fun backTo(profiles: List<ProfileInfo>, lastKids: String): ProfileInfo? =
        profiles.firstOrNull { it.kids && it.id == lastKids } ?: profiles.firstOrNull { it.kids }

    const val IDLE_S = 30 * 60
}
