package io.github.patschgoo.anibox.ui

import android.content.Context
import java.util.Locale

/**
 * Texts made outside the screens (sync, shares, player errors), in the phone's language. Without the
 * app (plain JVM tests) the English text given here is used, so it must match the English resource.
 */
object Txt {
    @Volatile
    var context: Context? = null

    /**
     * Review UX-012: an error's text for the screen. [english] is already the finished English text (it stays in the
     * debug log); [id] 0 or no app (JVM tests) gives it back as it is.
     */
    fun shown(id: Int, english: String, vararg args: Any?): String {
        val c = context
        if (id != 0 && c != null) {
            try {
                return c.getString(id, *args)
            } catch (_: RuntimeException) {
            }
        }
        return english
    }

    fun sOr(id: Int, english: String, vararg args: Any?): String {
        val c = context
        if (c != null) {
            try {
                return c.getString(id, *args)
            } catch (_: RuntimeException) {
                // a missing resource in a test build: fall back to English
            }
        }
        return if (args.isEmpty()) english else String.format(Locale.ROOT, english, *args)
    }
}
