package io.github.patschgoo.anibox.home

import org.json.JSONObject
import java.io.File
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Percent and time left for long loads (0.57.0, user 2026-12-04: "add percentages for loading sequences like library
 * loading/scanning"). The same rules as the PC's loadprogress.py; both read app/tests/shared/loadprogress.json.
 *
 * A load is a list of steps, each weighing what it took last time (seconds) or a default. The overall percent is the
 * finished steps plus the share of the current one, so it never falls back to 0 % when the next step starts. A step
 * without a known size has no percent ([Snapshot.percent] null). Time left = time so far × left / done, shown after
 * 3 s and 2 %, smoothed.
 */
class LoadProgress(
    steps: List<Pair<String, Double>>,
    timings: Map<String, Double> = emptyMap(),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** What the last run took: seconds per step and the files it found. */
    data class Timings(val steps: Map<String, Double>, val files: Int)

    data class Snapshot(val percent: Int?, val left: Int?, val about: Boolean, val step: Int, val steps: Int)

    val keys: List<String> = steps.map { it.first }
    private val weights: Map<String, Double> = steps.associate { (k, w) -> k to max(MIN_WEIGHT, timings[k]?.takeIf { it > 0 } ?: w) }
    private val total = weights.values.sum().takeIf { it > 0 } ?: 1.0
    private val started = now()
    private var index = -1
    private var frac: Double? = 0.0
    private var about = false
    private var stepBegan = started
    private var lastLeft: Double? = null
    private var leftAt = started
    private val durations = LinkedHashMap<String, Double>()

    private fun now() = clock() / 1000.0

    /** Begin [key]; steps before it that didn't run count as done. Starting the running step changes nothing. */
    @Synchronized fun start(key: String) {
        val i = keys.indexOf(key)
        if (i < 0 || i == index) return
        val t = now()
        if (index in keys.indices) durations[keys[index]] = t - stepBegan
        index = i
        frac = 0.0
        about = false
        stepBegan = t
    }

    /** [done] of [total] in the current step; total ≤ 0 = not known yet. */
    @Synchronized fun update(done: Double, total: Double, about: Boolean = false) {
        frac = if (total <= 0) null else (done / total).coerceIn(0.0, CAP)
        this.about = about && frac != null
    }

    /** Ends the load; the seconds per step that ran (for the next run's weights). */
    @Synchronized fun finish(): Map<String, Double> {
        if (index in keys.indices) durations[keys[index]] = now() - stepBegan
        index = keys.size
        return HashMap(durations)
    }

    @Synchronized fun share(): Double? {
        if (index < 0) return 0.0
        if (index >= keys.size) return 1.0
        val f = frac ?: return null
        val before = keys.take(index).sumOf { weights.getValue(it) }
        return min(CAP, (before + weights.getValue(keys[index]) * f) / total)
    }

    @Synchronized fun snapshot(): Snapshot {
        val f = share()
        val t = now()
        val elapsed = t - started
        var left: Double? = null
        if (f != null && f >= SHOW_LEFT_FROM && elapsed >= SHOW_LEFT_AFTER && f < 1.0) {
            val raw = elapsed * (1.0 - f) / f
            val prev = lastLeft
            left = if (prev == null) raw else {
                val carried = max(0.0, prev - (t - leftAt))
                carried + SMOOTH * (raw - carried)
            }
            lastLeft = left
            leftAt = t
        } else if (f == null) {
            lastLeft = null
        }
        return Snapshot(
            percent = f?.let { (it * 100).toInt() },
            left = left?.let { pyRound(it) },
            about = about,
            step = (index + 1).coerceIn(1, max(1, keys.size)),
            steps = keys.size,
        )
    }

    companion object {
        const val MIN_WEIGHT = 0.5
        const val SHOW_LEFT_AFTER = 3.0
        const val SHOW_LEFT_FROM = 0.02
        const val SMOOTH = 0.3
        const val CAP = 0.99

        /** Python's round() (half to even), so both apps give the same seconds. */
        private fun pyRound(x: Double): Int = Math.rint(x).toInt()

        /** English words for a time left, like the PC; the app uses string resources with the same rule ([leftParts]). */
        fun leftText(left: Int?): String = when (val p = leftParts(left)) {
            null -> ""
            else -> when (p.first) {
                "under" -> "less than a minute"
                "min" -> "about ${p.second} min"
                else -> "about ${p.second} h"
            }
        }

        /** ("under", 0), ("min", n) or ("h", n); null for no time left. */
        fun leftParts(left: Int?): Pair<String, Int>? = when {
            left == null -> null
            left < 60 -> "under" to 0
            left <= 90 * 60 -> "min" to ceil(left / 60.0).toInt()
            else -> "h" to ceil(left / 3600.0).toInt()
        }

        // -- what the last run took ----------------------------------------------------------------------------------

        fun load(f: File): Timings = try {
            val o = JSONObject(f.readText())
            val s = o.optJSONObject("steps")
            Timings(s?.keys()?.asSequence()?.associateWith { s.optDouble(it, 0.0) }.orEmpty(), o.optInt("files", 0))
        } catch (_: Exception) {
            Timings(emptyMap(), 0)
        }

        fun save(f: File, t: Timings) {
            try {
                val tmp = File(f.path + ".tmp")
                tmp.writeText(JSONObject().put("steps", JSONObject(t.steps as Map<*, *>)).put("files", t.files).toString(1))
                if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
            } catch (_: Exception) {
                // only the next run's estimate gets worse
            }
        }

        /** The last run counts most; one odd run (a drive waking up) doesn't throw the next estimate off. */
        fun merge(old: Map<String, Double>, new: Map<String, Double>): Map<String, Double> {
            val out = HashMap(old)
            for ((k, v) in new) {
                val prev = old[k]
                out[k] = if (prev == null || prev == 0.0) round2(v) else round2(0.6 * v + 0.4 * prev)
            }
            return out
        }

        private fun round2(x: Double) = (x * 100).roundToInt() / 100.0
    }
}
