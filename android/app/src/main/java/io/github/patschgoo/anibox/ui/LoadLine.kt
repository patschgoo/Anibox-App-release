package io.github.patschgoo.anibox.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.home.LoadProgress

/**
 * A long load's line (0.57.0, user: "add percentages for loading sequences like library loading/scanning"): what runs,
 * step n of m, the percent with the time left, and a bar. Without a percent yet the bar moves on its own and the
 * file count stands in.
 */
@Composable
fun LoadLine(phase: String, percent: Int?, left: Int?, about: Boolean, step: Int, steps: Int, files: Int = 0, modifier: Modifier = Modifier) {
    Column(modifier.widthIn(max = 560.dp)) {
        Text(phase, style = MaterialTheme.typography.bodyMedium, color = AniColors.soft)
        Gap(4)
        if (percent != null) {
            LinearProgressIndicator(
                progress = { percent / 100f }, modifier = Modifier.fillMaxWidth(), color = AniColors.acc, trackColor = AniColors.line2,
            )
        } else {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = AniColors.acc, trackColor = AniColors.line2)
        }
        Gap(4)
        val parts = ArrayList<String>()
        if (steps > 1) parts += stringResource(R.string.load_step, step, steps)
        if (percent != null) parts += stringResource(if (about) R.string.load_percent_about else R.string.load_percent, percent)
        else if (files > 0) parts += stringResource(R.string.load_files, files)
        leftText(left)?.let { parts += it }
        if (parts.isNotEmpty()) Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
    }
}

/** "about 2 min left" in the device's language, the same rule as the PC (LoadProgress.leftParts). */
@Composable
fun leftText(left: Int?): String? {
    val p = LoadProgress.leftParts(left) ?: return null
    return when (p.first) {
        "under" -> stringResource(R.string.load_left_under)
        "min" -> stringResource(R.string.load_left_min, p.second)
        else -> stringResource(R.string.load_left_h, p.second)
    }
}
