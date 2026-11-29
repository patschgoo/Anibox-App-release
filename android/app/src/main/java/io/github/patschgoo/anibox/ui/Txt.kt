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
