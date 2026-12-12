package io.github.patschgoo.anibox.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import io.github.patschgoo.anibox.R

/** One set of AniBox's colours (the PC's app.css: dark, and light since 1.50). */
class Palette(
    val bg: Color, val s1: Color, val s2: Color, val line: Color, val line2: Color, val text: Color, val muted: Color, val soft: Color,
    val acc: Color, val on: Color, val gold: Color, val orange: Color, val violet: Color, val green: Color, val red: Color,
    val placeholder: Color, val light: Boolean,
)

val DarkPalette = Palette(
    bg = Color(0xFF07090C), s1 = Color(0xFF0F1319), s2 = Color(0xFF161B23), line = Color(0xFF1E242E), line2 = Color(0xFF252C37),
    text = Color(0xFFE9EEF4), muted = Color(0xFF93A0AF), soft = Color(0xFFC9D3DE), acc = Color(0xFF7FD3FF), on = Color(0xFF04121B),
    gold = Color(0xFFF0C674), orange = Color(0xFFFF7A2F), violet = Color(0xFFC3B4FF), green = Color(0xFF5EE0A0), red = Color(0xFFFF6B6B),
    placeholder = Color(0xFF121821), light = false,
)

val LightPalette = Palette(
    bg = Color(0xFFF4F6F9), s1 = Color(0xFFFFFFFF), s2 = Color(0xFFEEF1F5), line = Color(0xFFDCE1E8), line2 = Color(0xFFC9D0DA),
    text = Color(0xFF111821), muted = Color(0xFF5A6675), soft = Color(0xFF2C3644), acc = Color(0xFF0A7FB8), on = Color(0xFFFFFFFF),
    gold = Color(0xFF9A6A00), orange = Color(0xFFC2480A), violet = Color(0xFF5B45C9), green = Color(0xFF12804F), red = Color(0xFFC62828),
    placeholder = Color(0xFFE3E8EE), light = true,
)

/**
 * How the app looks right now (0.30.0, like the PC's 1.50 Look panel and 1.55 profile colour): light or dark,
 * the profile's colour for buttons and marks ([accent], null = AniBox's blue), text size ([zoom]) and Simple
 * mode. Snapshot state: every screen redraws when it changes. The player keeps the dark look ([darkHold]).
 */
object AniLook {
    var light by mutableStateOf(false)
    var accent by mutableStateOf<Color?>(null)
    var zoom by mutableFloatStateOf(1f)
    var simple by mutableStateOf(false)
    var darkHold by mutableIntStateOf(0)

    /** "normal" | "large" | "larger" → how much bigger everything gets. */
    fun zoomFor(text: String): Float = when (text) { "large" -> 1.12f; "larger" -> 1.25f; else -> 1f }

    /** "#RRGGBB" → a colour, or null. */
    fun parse(hex: String): Color? = if (Regex("#[0-9A-Fa-f]{6}").matches(hex)) Color(0xFF000000 or hex.substring(1).toLong(16)) else null
}

/** AniBox's colours as they are now (dark, or light; buttons in the profile's colour when it has one). */
object AniColors {
    private val p: Palette get() = if (AniLook.light && AniLook.darkHold == 0) LightPalette else DarkPalette
    val isLight: Boolean get() = p.light
    val bg: Color get() = p.bg
    val s1: Color get() = p.s1
    val s2: Color get() = p.s2
    val line: Color get() = p.line
    val line2: Color get() = p.line2
    val text: Color get() = p.text
    val muted: Color get() = p.muted
    val soft: Color get() = p.soft
    /** The profile's colour; in the light look darker, so it stays readable (the PC mixes 58 % with black). */
    val acc: Color get() = AniLook.accent?.let { if (p.light) lerp(it, Color.Black, 0.42f) else it } ?: p.acc
    val on: Color get() = AniLook.accent?.let { if (acc.luminance() > 0.45f) Color(0xFF04121B) else Color.White } ?: p.on
    val gold: Color get() = p.gold
    val orange: Color get() = p.orange
    val violet: Color get() = p.violet
    val green: Color get() = p.green
    val red: Color get() = p.red
    val placeholder: Color get() = p.placeholder
}

val Sora = FontFamily(
    Font(R.font.sora_medium, FontWeight.Medium),
    Font(R.font.sora_semibold, FontWeight.SemiBold),
    Font(R.font.sora_bold, FontWeight.Bold),
)

val Inter = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
)

private fun scheme(): ColorScheme {
    val c = AniColors
    val base = if (c.isLight) lightColorScheme() else darkColorScheme()
    return base.copy(
        primary = c.acc, onPrimary = c.on, primaryContainer = c.s2, onPrimaryContainer = c.text,
        secondary = c.acc, onSecondary = c.on, secondaryContainer = c.s2, onSecondaryContainer = c.text,
        tertiary = c.orange, background = c.bg, onBackground = c.text, surface = c.bg, onSurface = c.text,
        surfaceVariant = c.s1, onSurfaceVariant = c.muted, surfaceContainerLowest = c.bg, surfaceContainerLow = c.s1,
        surfaceContainer = c.s1, surfaceContainerHigh = c.s2, surfaceContainerHighest = c.s2, surfaceBright = c.s2,
        surfaceDim = c.bg, outline = c.line2, outlineVariant = c.line, error = c.red, onError = c.on,
        inverseSurface = c.text, inverseOnSurface = c.bg, scrim = Color.Black,
    )
}

private fun head(size: Int, weight: FontWeight, line: Int) =
    TextStyle(fontFamily = Sora, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp, letterSpacing = (-0.01).sp)

private fun body(size: Int, weight: FontWeight, line: Int) =
    TextStyle(fontFamily = Inter, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp)

private val typography = Typography(
    displayLarge = head(34, FontWeight.Bold, 40),
    displayMedium = head(30, FontWeight.Bold, 36),
    displaySmall = head(26, FontWeight.Bold, 32),
    headlineLarge = head(26, FontWeight.Bold, 32),
    headlineMedium = head(22, FontWeight.Bold, 28),
    headlineSmall = head(20, FontWeight.SemiBold, 26),
    titleLarge = head(20, FontWeight.SemiBold, 26),
    titleMedium = head(16, FontWeight.SemiBold, 22),
    titleSmall = head(14, FontWeight.SemiBold, 20),
    bodyLarge = body(16, FontWeight.Normal, 23),
    bodyMedium = body(14, FontWeight.Normal, 20),
    bodySmall = body(12, FontWeight.Normal, 17),
    labelLarge = body(14, FontWeight.SemiBold, 20),
    labelMedium = body(12, FontWeight.SemiBold, 16),
    labelSmall = body(11, FontWeight.Medium, 15),
)

/**
 * On a TV (seen from about three metres, 960 x 540 dp on the Shield): nothing under 14, body text 16,
 * like the TV mockups.
 */
private val tvTypography = Typography(
    displayLarge = head(40, FontWeight.Bold, 46),
    displayMedium = head(34, FontWeight.Bold, 40),
    displaySmall = head(30, FontWeight.Bold, 36),
    headlineLarge = head(32, FontWeight.Bold, 38),
    headlineMedium = head(28, FontWeight.Bold, 34),
    headlineSmall = head(28, FontWeight.Bold, 34),
    titleLarge = head(20, FontWeight.SemiBold, 26),
    titleMedium = head(18, FontWeight.SemiBold, 24),
    titleSmall = head(16, FontWeight.SemiBold, 22),
    bodyLarge = body(16, FontWeight.Normal, 24),
    bodyMedium = body(16, FontWeight.Normal, 23),
    bodySmall = body(14, FontWeight.Normal, 20),
    labelLarge = body(16, FontWeight.SemiBold, 22),
    labelMedium = body(14, FontWeight.SemiBold, 20),
    labelSmall = body(14, FontWeight.Medium, 20),
)

/** Every style with Android's hyphenation (for German, whose long words otherwise split anywhere). */
fun Typography.hyphenated(): Typography {
    fun TextStyle.h() = copy(hyphens = androidx.compose.ui.text.style.Hyphens.Auto)
    return copy(
        displayLarge = displayLarge.h(), displayMedium = displayMedium.h(), displaySmall = displaySmall.h(),
        headlineLarge = headlineLarge.h(), headlineMedium = headlineMedium.h(), headlineSmall = headlineSmall.h(),
        titleLarge = titleLarge.h(), titleMedium = titleMedium.h(), titleSmall = titleSmall.h(),
        bodyLarge = bodyLarge.h(), bodyMedium = bodyMedium.h(), bodySmall = bodySmall.h(),
        labelLarge = labelLarge.h(), labelMedium = labelMedium.h(), labelSmall = labelSmall.h(),
    )
}

@Composable
fun AniBoxTheme(tv: Boolean = false, zoom: Boolean = true, content: @Composable () -> Unit) {
    // 0.84.0: in German a word too long for its line splits at a syllable with a hyphen, never anywhere.
    val german = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]?.language == "de"
    val type = (if (tv) tvTypography else typography).let { if (german) it.hyphenated() else it }
    MaterialTheme(colorScheme = scheme(), typography = type) {
        // Icons and text outside a Surface follow the look too (the screens draw on the background themselves).
        val d = LocalDensity.current
        val z = if (zoom) AniLook.zoom else 1f
        CompositionLocalProvider(
            LocalContentColor provides AniColors.text, LocalTv provides tv,
            LocalDensity provides if (z == 1f) d else Density(d.density * z, d.fontScale),
            content = content,
        )
    }
}
