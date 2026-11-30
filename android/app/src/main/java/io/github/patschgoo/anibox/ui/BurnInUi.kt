package io.github.patschgoo.anibox.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.data.BurnInRepo
import io.github.patschgoo.anibox.data.BurnInShow
import io.github.patschgoo.anibox.live.BurnInResult
import io.github.patschgoo.anibox.live.BurnInVerdict
import io.github.patschgoo.anibox.player.SampleActivity
import java.util.Locale

private fun burnClock(seconds: Double): String {
    val s = seconds.toInt().coerceAtLeast(0)
    return String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60)
}

/**
 * Settings card "Subtitles in the picture (test)": pick a show, run the test, read the verdict, watch the sample.
 */
@Composable
fun BurnInCard(repo: BurnInRepo) {
    val s by repo.state.collectAsState()
    var picking by remember { mutableStateOf(false) }
    val context = LocalContext.current
    Card {
        Kicker(stringResource(R.string.burnin_kicker))
        Gap(6)
        Text(stringResource(R.string.burnin_intro), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        Gap(12)
        if (s.running) {
            val p = s.progress
            Text(s.title, style = MaterialTheme.typography.titleSmall, color = AniColors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Gap(6)
            LinearProgressIndicator(
                progress = { if (p.goal > 0) (p.done / p.goal).toFloat().coerceIn(0f, 1f) else 0f },
                modifier = Modifier.fillMaxWidth(), color = AniColors.acc, trackColor = AniColors.line2,
            )
            Gap(6)
            Text(
                stringResource(R.string.burnin_running, burnClock(p.done), burnClock(p.goal), String.format(Locale.ROOT, "%.1f", p.speed)),
                style = MaterialTheme.typography.bodySmall, color = AniColors.soft,
            )
            Gap(8)
            QuietButton(stringResource(R.string.burnin_stop)) { repo.stop() }
        } else {
            s.result?.let { r ->
                ResultLines(r)
                Gap(10)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton(stringResource(if (s.result == null) R.string.burnin_start else R.string.burnin_again)) { picking = true }
                s.result?.sample?.takeIf { it.isNotEmpty() }?.let { path ->
                    QuietButton(stringResource(R.string.burnin_watch)) { context.startActivity(SampleActivity.intent(context, path)) }
                }
            }
            Gap(8)
            Text(stringResource(R.string.burnin_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        }
    }
    if (picking) {
        val shows = remember { repo.shows() }
        Picker(shows, { picking = false }) { sh -> picking = false; repo.start(sh.id) }
    }
}

@Composable
private fun ResultLines(r: BurnInResult) {
    val (text, color) = when (r.verdict) {
        BurnInVerdict.FAST -> stringResource(R.string.burnin_fast) to AniColors.green
        BurnInVerdict.BORDERLINE -> stringResource(R.string.burnin_borderline) to AniColors.orange
        BurnInVerdict.SLOW -> stringResource(R.string.burnin_slow) to AniColors.orange
        BurnInVerdict.NO_SUBS -> stringResource(R.string.burnin_no_subs) to AniColors.orange
        BurnInVerdict.FAILED -> stringResource(R.string.burnin_failed, r.error) to AniColors.orange
    }
    Text(text, style = MaterialTheme.typography.titleSmall, color = color)
    Gap(4)
    val muted = MaterialTheme.typography.bodySmall
    Text(r.episode, style = muted, color = AniColors.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(
        stringResource(R.string.burnin_speed, String.format(Locale.ROOT, "%.2f", r.speed), burnClock(r.done), burnClock(r.took)),
        style = muted, color = AniColors.text,
    )
    Text(
        stringResource(
            R.string.burnin_details, "${r.width}×${r.height}", String.format(Locale.ROOT, "%.3f", r.fps),
            if (r.decoder.isEmpty() || r.decoder == "no") stringResource(R.string.burnin_software) else stringResource(R.string.burnin_hardware),
            r.subtitle.ifEmpty { "–" },
        ),
        style = muted, color = AniColors.muted,
    )
    Text(
        stringResource(R.string.burnin_load, r.cpu, r.hottest?.let { "$it °C" } ?: "–", r.dropped),
        style = muted, color = AniColors.muted,
    )
    if (r.paced) {
        Text(
            when {
                r.sound.isEmpty() || r.sound.startsWith("sound:") || r.sound.startsWith("no sound") ->
                    stringResource(R.string.burnin_sound_none, r.sound.ifEmpty { "–" })
                r.soundLate > 0 -> stringResource(R.string.burnin_sound_late, r.sound, String.format(Locale.ROOT, "%.0f", r.soundLate))
                else -> stringResource(R.string.burnin_sound, r.sound)
            },
            style = muted, color = AniColors.muted,
        )
    } else if (r.error.isEmpty()) {
        Text(stringResource(R.string.burnin_old_run), style = muted, color = AniColors.orange)
    }
}

@Composable
private fun Picker(shows: List<BurnInShow>, onClose: () -> Unit, onPick: (BurnInShow) -> Unit) {
    Dialog(onDismissRequest = onClose) {
        val shape = RoundedCornerShape(16.dp)
        Column(
            Modifier.clip(shape).background(AniColors.s1).border(1.dp, AniColors.line2, shape).padding(20.dp).widthIn(max = 620.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(stringResource(R.string.burnin_pick_title), style = MaterialTheme.typography.titleLarge, color = AniColors.text)
            Text(stringResource(R.string.burnin_pick_note), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
            if (shows.isEmpty()) Text(stringResource(R.string.burnin_pick_none), style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
            LazyColumn(Modifier.heightIn(max = 380.dp)) {
                items(shows, key = { it.id }) { sh ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing(8.dp, inset = true).clickable { onPick(sh) }.padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(sh.title, style = MaterialTheme.typography.bodyMedium, color = AniColors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val subs = when {
                                sh.styled -> stringResource(R.string.burnin_styled)
                                sh.subs.isNotEmpty() -> stringResource(R.string.burnin_subs, sh.subs)
                                else -> stringResource(R.string.burnin_subs_unknown)
                            }
                            Text("${sh.library} · $subs", style = MaterialTheme.typography.bodySmall, color = AniColors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            QuietButton(stringResource(R.string.common_cancel), Modifier.firstFocus(true)) { onClose() }
        }
    }
}
