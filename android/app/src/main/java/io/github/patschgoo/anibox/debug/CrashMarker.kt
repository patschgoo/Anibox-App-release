package io.github.patschgoo.anibox.debug

import java.io.File

/**
 * 0.36.2: the app closed by itself last time (the user's Shield and phone did in the setup, 2026-12-01, with no
 * way to send the reason from there). The crash handler leaves this file; the setup screen then offers
 * "Send debug info" until it's sent or hidden.
 */
object CrashMarker {
    @Volatile private var file: File? = null

    fun init(dir: File) { file = File(dir, "last-crash.txt") }

    fun write(text: String) {
        try { file?.writeText(text.take(8000)) } catch (_: Exception) { }
    }

    fun present(): Boolean = file?.isFile == true

    fun clear() {
        try { file?.delete() } catch (_: Exception) { }
    }
}
