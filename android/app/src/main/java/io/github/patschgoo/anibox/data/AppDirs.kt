package io.github.patschgoo.anibox.data

import android.content.Context
import java.io.File

/**
 * 0.67.1: this app's folders on each storage (Context.getExternalFilesDirs), asked at most once a minute. Android holds
 * one lock for all of this app's folders while it answers, and on the Shield with its USB drives the answer can take
 * seconds; any screen that needed a folder or a settings file meanwhile froze (ANR of 7 Dec).
 */
object AppDirs {
    private const val KEEP_MS = 60_000L
    @Volatile private var cached: Pair<Long, List<File>>? = null

    fun external(app: Context, now: Long = System.currentTimeMillis()): List<File> {
        cached?.let { (at, dirs) -> if (now - at in 0 until KEEP_MS) return dirs }
        val dirs = runCatching { app.getExternalFilesDirs(null).filterNotNull() }.getOrDefault(emptyList())
        cached = now to dirs
        return dirs
    }
}
