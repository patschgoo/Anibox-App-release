package io.github.patschgoo.anibox.screenshots

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import io.github.patschgoo.anibox.ui.Txt
import java.io.File
import java.util.Locale

/**
 * Finds text a person would trip over in a picture, the same checks as CastApp's screenshots:
 * words broken in the middle (a word wider than its space, e.g. in a chip or a narrow button)
 * and cut-off text. Writes `<picture>.txt` next to the picture when it finds something.
 */
object Audit {
    fun write(rule: ComposeTestRule, picture: File) {
        val findings = findings(rule)
        val report = File(picture.path.removeSuffix(".png") + ".txt")
        if (findings.isEmpty()) report.delete() else report.writeText(findings.joinToString("\n", postfix = "\n"))
    }

    fun findings(rule: ComposeTestRule): List<String> {
        val out = linkedSetOf<String>()
        val texts = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
            .fetchSemanticsNodes(atLeastOneRootRequired = false)
        for (node in texts) {
            val results = ArrayList<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
            for (r in results) {
                val text = r.layoutInput.text.text
                if (text.isBlank()) continue
                for (line in 0 until r.lineCount - 1) {
                    val end = r.getLineEnd(line)
                    if (end in 1 until text.length && text[end - 1].isLetter() && text[end].isLetter()) {
                        out += "word broken: \"${text.oneLine()}\" after \"${text.substring(0, end).takeLast(12)}\""
                    }
                }
                val ellipsized = (0 until r.lineCount).any { r.isLineEllipsized(it) }
                val clipped = r.multiParagraph.didExceedMaxLines || r.multiParagraph.height > r.size.height + 1.5f
                if (ellipsized) out += "cut off (…): \"${text.oneLine()}\""
                else if (clipped) out += "clipped: \"${text.oneLine()}\""
            }
        }
        return out.toList()
    }

    private fun String.oneLine() = replace('\n', ' ').let { if (it.length > 70) it.take(70) + "…" else it }
}

/** How much the largest display size enlarges everything (Pixel phones: about 1.3). */
private const val MAX_DISPLAY = 1.3f

/** The largest font size Android offers (Android 14+: 200 %). */
private const val MAX_FONT = 2f

/**
 * With [on], what's inside is shown as on a phone set to German, the largest font and the largest
 * display size: German texts, text twice as big, and a 1.3x density (fewer dp across).
 */
@Composable
fun BigText(on: Boolean, content: @Composable () -> Unit) {
    if (!on) return content()
    val base = LocalContext.current
    val d = LocalDensity.current
    val conf = LocalConfiguration.current
    val big = remember(conf) {
        Configuration(conf).apply {
            setLocale(Locale.GERMANY)
            fontScale = MAX_FONT
            screenWidthDp = (conf.screenWidthDp / MAX_DISPLAY).toInt()
            screenHeightDp = (conf.screenHeightDp / MAX_DISPLAY).toInt()
            smallestScreenWidthDp = (conf.smallestScreenWidthDp / MAX_DISPLAY).toInt()
        }
    }
    val german = remember(big) { base.createConfigurationContext(big) }
    val ctx = remember(german) {
        object : ContextWrapper(base) {
            override fun getResources(): Resources = german.resources
        } as Context
    }
    DisposableEffect(german) {
        val before = Txt.context
        Txt.context = german
        onDispose { Txt.context = before }
    }
    CompositionLocalProvider(
        LocalContext provides ctx,
        LocalConfiguration provides big,
        LocalDensity provides Density(d.density * MAX_DISPLAY, MAX_FONT),
        content = content,
    )
}
