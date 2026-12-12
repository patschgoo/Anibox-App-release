package io.github.patschgoo.anibox.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.data.AppSettings
import io.github.patschgoo.anibox.library.TimeLeft
import io.github.patschgoo.anibox.sync.Episode
import io.github.patschgoo.anibox.sync.LanguagePrefs
import io.github.patschgoo.anibox.sync.LocalProgress
import io.github.patschgoo.anibox.sync.Show
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Settings → Player: passing over filler/recap episodes, and skipping recaps and next-episode previews by
 * themselves (like the PC's skip_fillers, skip_recaps, skip_recap, skip_preview; the PC's choice until you pick here).
 */
@Composable
fun SkipEpisodesRows(settings: AppSettings, pc: LanguagePrefs?, version: Int) {
    val fillers = remember(version, pc) { settings.skipFillers(pc) }
    val recaps = remember(version, pc) { settings.skipRecaps(pc) }
    val recapPart = remember(version, pc) { settings.skipRecapPart(pc) }
    val previewPart = remember(version, pc) { settings.skipPreviewPart(pc) }
    SwitchRow(stringResource(R.string.fillers_skip_fillers), stringResource(R.string.fillers_skip_fillers_note), fillers) { settings.setSkipFillers(it) }
    SwitchRow(stringResource(R.string.fillers_skip_recaps), stringResource(R.string.fillers_skip_recaps_note), recaps) { settings.setSkipRecaps(it) }
    SwitchRow(stringResource(R.string.fillers_skip_recap_part), stringResource(R.string.fillers_skip_recap_part_note), recapPart) { settings.setSkipRecapPart(it) }
    SwitchRow(stringResource(R.string.fillers_skip_preview_part), stringResource(R.string.fillers_skip_preview_part_note), previewPart) { settings.setSkipPreviewPart(it) }
}

/** "Filler" / "Recap" for an episode row (MyAnimeList's marks from the PC), or null. */
@Composable
fun episodeMark(e: Episode): String? = when {
    e.filler && e.recap -> stringResource(R.string.fillers_badge_filler) + " · " + stringResource(R.string.fillers_badge_recap)
    e.filler -> stringResource(R.string.fillers_badge_filler)
    e.recap -> stringResource(R.string.fillers_badge_recap)
    else -> null
}

/** "N episodes left · about X h Y min · at K a day you finish on <date>" (library/TimeLeft.kt); nothing when all are watched. */
@Composable
fun TimeLeftLine(show: Show, progress: Map<String, LocalProgress>) {
    val t = remember(show, progress) { TimeLeft.of(show, progress) } ?: return
    val total = maxOf(1, Math.round(t.seconds / 60.0).toInt())
    val h = total / 60
    val m = total % 60
    val time = when {
        h == 0 -> stringResource(R.string.fillers_about_min, m)
        m == 0 -> stringResource(R.string.fillers_about_h, h)
        else -> stringResource(R.string.fillers_about_h_min, h, m)
    }
    val date = remember(t.finish) { t.finish.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault())) }
    val line = pluralStringResource(R.plurals.fillers_left, t.episodes, t.episodes) + " · " + time + " · " +
        stringResource(R.string.fillers_finish, t.pace, date)
    Text(line, style = MaterialTheme.typography.bodySmall, color = AniColors.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
}
