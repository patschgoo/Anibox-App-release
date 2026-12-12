package io.github.patschgoo.anibox.player

import android.content.Context
import java.io.File
import java.util.Locale

/**
 * The subtitle look in the player (0.27.0, like the PC's sublook.py; app/tests/shared/sub_look.json keeps them
 * equal): size, colour, background, position and font of plain subtitles. "" = mpv's own. Styled subtitles
 * (ASS) keep their fonts, colours and places; mpv only scales them.
 */
data class SubLook(
    val size: String = "",
    val colour: String = "",
    val back: String = "",
    val pos: String = "",
    val font: String = "",
) {
    /** Only the values the PC knows too (anything else counts as ""). */
    fun clean(): SubLook = SubLook(
        size.takeIf { it in SIZES }.orEmpty(),
        colour.uppercase(Locale.ROOT).takeIf { it in COLOURS }.orEmpty(),
        back.lowercase(Locale.ROOT).takeIf { it in BACKS }.orEmpty(),
        pos.lowercase(Locale.ROOT).takeIf { it in POSITIONS }.orEmpty(),
        font.lowercase(Locale.ROOT).takeIf { it in FONTS }.orEmpty(),
    )

    /** mpv properties for this look (sub-font: the font files [prepareFonts] copied). */
    fun mpvProperties(): Map<String, String> {
        val l = clean()
        val props = linkedMapOf(
            "sub-scale" to l.size.ifEmpty { "1" },
            "sub-color" to if (l.colour.isNotEmpty()) "#${l.colour}" else "#FFFFFFFF",
            "sub-font" to (FONT_FILES[l.font]?.first ?: "Inter"),
            "sub-align-y" to if (l.pos == "top") "top" else "bottom",
            "sub-pos" to if (l.pos.isNotEmpty() && l.pos != "top") Math.round(100 - LIFT.getValue(l.pos) * 100).toString() else "100",
        )
        when (l.back) {
            "box" -> props += mapOf("sub-border-style" to "background-box", "sub-back-color" to "#B3000000")
            "shadow" -> props += mapOf("sub-border-style" to "outline-and-shadow", "sub-border-size" to "0", "sub-shadow-offset" to "2")
            "none" -> props += mapOf("sub-border-style" to "outline-and-shadow", "sub-border-size" to "0", "sub-shadow-offset" to "0")
            else -> props += mapOf("sub-border-style" to "outline-and-shadow", "sub-border-size" to "3", "sub-shadow-offset" to "0")
        }
        return props
    }

    companion object {
        val SIZES = listOf("0.75", "1.0", "1.35", "1.75")
        val COLOURS = listOf("FFFFFF", "FFEB3B", "4DD0E1", "8BC34A")
        val BACKS = listOf("none", "shadow", "box")
        val POSITIONS = listOf("bottom", "raised", "higher", "top")
        val FONTS = listOf("sans", "serif", "mono", "casual")
        private val LIFT = mapOf("bottom" to 0.04, "raised" to 0.12, "higher" to 0.22, "top" to 0.0)

        /** Font family names and the Android system font files that have them (copied for mpv's libass). */
        private val FONT_FILES = mapOf(
            "sans" to ("Inter" to listOf<String>()),
            "serif" to ("Noto Serif" to listOf("NotoSerif-Regular.ttf", "NotoSerif-Regular.otf")),
            "mono" to ("Droid Sans Mono" to listOf("DroidSansMono.ttf")),
            "casual" to ("Coming Soon" to listOf("ComingSoon.ttf")),
        )

        /** Copies the system fonts the look can name into mpv's fonts folder (once; missing ones fall back to Inter). */
        fun prepareFonts(context: Context) {
            val fonts = File(File(context.filesDir, "mpv"), "fonts").apply { mkdirs() }
            for ((_, files) in FONT_FILES.values) {
                for (name in files) {
                    val target = File(fonts, name)
                    val source = File("/system/fonts", name)
                    if (target.isFile || !source.isFile) continue
                    try {
                        source.copyTo(target)
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }
}
