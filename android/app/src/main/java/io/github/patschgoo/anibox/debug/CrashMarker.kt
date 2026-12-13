package io.github.patschgoo.anibox.debug

import android.content.Context
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 0.36.2: the app closed by itself last time (the user's Shield and phone did in the setup, 2026-12-01, with no
 * way to send the reason from there). The crash handler leaves this file; the setup screen then offers
 * "Send debug info" until it's sent or hidden.
 *
 * 0.61.2 (user: "a crash report that can be opened with a crash warning/alert message that shows up in the app the
 * next time when opening after a crash"): a freeze (ANR) or an end for lack of memory never reaches the crash
 * handler, so [checkExits] reads Android's own record at the next start and leaves the file too. Its first line
 * says what happened ([summary]); the rest is the crash's stack, when there is one.
 */
object CrashMarker {
    @Volatile private var file: File? = null

    fun init(dir: File) { file = File(dir, "last-crash.txt") }

    fun write(text: String) {
        try { file?.writeText(text.take(8000)) } catch (_: Exception) { }
    }

    fun present(): Boolean = file?.isFile == true

    /** Everything kept about the last unexpected end ("" when none). */
    fun text(): String = try { file?.takeIf { it.isFile }?.readText().orEmpty() } catch (_: Exception) { "" }

    /** One line: what happened and when. */
    fun summary(): String = text().lineSequence().firstOrNull().orEmpty().take(300)

    fun clear() {
        try { file?.delete() } catch (_: Exception) { }
    }

    fun stamp(at: Long): String = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(Date(at))

    /** The crash handler's text: a readable first line, then the stack. */
    fun crashText(thread: String, e: Throwable): String =
        "AniBox crashed on ${stamp(System.currentTimeMillis())} (${e.javaClass.simpleName} in $thread)\n${e.stackTraceToString()}"

    /**
     * At each start: a freeze, a crash or an end for lack of memory that Android recorded since the last look (and
     * in the last 7 days) leaves the marker, unless one is there already (the crash handler's has the stack).
     */
    fun checkExits(context: Context) {
        if (Build.VERSION.SDK_INT < 30) return
        try {
            val prefs = context.getSharedPreferences("crash_marker", Context.MODE_PRIVATE)
            val seen = prefs.getLong("exit_seen", 0)
            val am = context.getSystemService(android.app.ActivityManager::class.java) ?: return
            val exits = am.getHistoricalProcessExitReasons(context.packageName, 0, 5)
            val newest = exits.maxOfOrNull { it.timestamp } ?: return
            if (newest > seen) prefs.edit().putLong("exit_seen", newest).apply()
            val weekAgo = System.currentTimeMillis() - 7L * 24 * 3600 * 1000
            val bad = exits.filter { it.timestamp > seen && it.timestamp > weekAgo && it.reason in BAD }.maxByOrNull { it.timestamp } ?: return
            if (present()) return
            val what = when (bad.reason) {
                android.app.ApplicationExitInfo.REASON_ANR -> "AniBox froze and was closed"
                android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> "AniBox was closed for lack of memory"
                android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "AniBox was closed for using too much"
                android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> "AniBox crashed (native)"
                else -> "AniBox crashed"
            }
            write("$what on ${stamp(bad.timestamp)} (memory ${bad.pss / 1024} MB)${bad.description?.let { " ($it)" } ?: ""}")
        } catch (_: Exception) {
        }
    }

    private val BAD = setOf(
        android.app.ApplicationExitInfo.REASON_ANR,
        android.app.ApplicationExitInfo.REASON_CRASH,
        android.app.ApplicationExitInfo.REASON_CRASH_NATIVE,
        android.app.ApplicationExitInfo.REASON_LOW_MEMORY,
        android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE,
    )
}
