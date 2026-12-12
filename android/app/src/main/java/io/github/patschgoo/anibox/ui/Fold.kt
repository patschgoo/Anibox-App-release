package io.github.patschgoo.anibox.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** The title of the Settings fold around a card: a [Kicker] with the same text isn't drawn twice. */
val LocalFoldTitle = compositionLocalOf<String?> { null }

/** Which Settings folds are open (0.80.0), kept on this device so Settings opens the way it was left. */
object Folds {
    private const val PREFS = "settings_folds"
    fun isOpen(context: Context, id: String, default: Boolean): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(id, default)
    fun set(context: Context, id: String, open: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(id, open).apply()
    }
}

/**
 * 0.80.0 (user: "add more collapsible tabs in the settings in android, like it is on PC"; Settings → Library "collapsed by
 * default, so that I don't have to scroll"): one Settings section that opens and closes. Closed, it is a single row with
 * its title, a short line of what's inside ([summary]) and an arrow; a tap or OK opens it. The row stays where it is
 * when it opens or closes, so the remote's focus stays on it (TvShell sees it through focusRing).
 */
@Composable
fun Fold(id: String, title: String, summary: String = "", openByDefault: Boolean = false, content: @Composable () -> Unit) {
    val context = LocalContext.current
    var open by remember(id) { mutableStateOf(Folds.isOpen(context, id, openByDefault)) }
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(shape).background(AniColors.s1).border(1.dp, AniColors.line, shape)
                .focusRing(14.dp, inset = true)
                .clickable(role = Role.Button) { open = !open; Folds.set(context, id, open) }
                .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = AniColors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (summary.isNotEmpty() && !open) {
                    Text(summary, style = MaterialTheme.typography.bodySmall, color = AniColors.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            Icon(if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = AniColors.muted)
        }
        if (open) CompositionLocalProvider(LocalFoldTitle provides title) { content() }
    }
}
