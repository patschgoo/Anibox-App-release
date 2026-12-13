package io.github.patschgoo.anibox.debug

import io.github.patschgoo.anibox.home.LoadProgress
import java.io.File

/**
 * 0.67.1 (user, 7 Dec: "no progress bar percentage and approximate time, look for other places where that could be
 * the case"): percent and time left for Check my setup, the device tests and the full test's automatic checks. Each
 * step weighs what it took last time on this device ([file], check-timing.json, the same name as the PC's) or a
 * default; [done] keeps the new times.
 */
class CheckRun(private val file: File, keys: List<String>, clock: () -> Long = System::currentTimeMillis) {
    val progress = LoadProgress(keys.map { it to (DEFAULTS[it] ?: 2.0) }, LoadProgress.load(file).steps, clock)

    fun step(key: String) = progress.start(key)

    fun done() {
        val old = LoadProgress.load(file)
        LoadProgress.save(file, LoadProgress.Timings(LoadProgress.merge(old.steps, progress.finish()), 0))
    }

    companion object {
        const val FILE = "check-timing.json"
        /** Seconds a check takes when it never ran here (the Shield on 7 Dec: drives 32 s, library 20 s). */
        val DEFAULTS = mapOf(
            "drives" to 30.0, "library" to 20.0, "playback" to 15.0, "network" to 8.0, "online" to 12.0, "memory" to 3.0,
            "setup" to 8.0,
        )

        /** Check my setup's own checks as steps (setup0, setup1, …). */
        fun setupKeys(n: Int) = (0 until n).map { "setup$it" }
    }
}
