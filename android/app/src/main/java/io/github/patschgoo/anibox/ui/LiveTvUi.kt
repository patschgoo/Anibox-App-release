package io.github.patschgoo.anibox.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.data.LiveTvRepo
import io.github.patschgoo.anibox.data.TunerTest
import java.util.Locale

/**
 * Settings card "Your channels in Plex (test)": one switch, then the two addresses to type into Plex Web and what
 * happened last (tuned in, on air, gaps), so the test can be followed on the TV.
 */
@Composable
fun LiveTvCard(repo: LiveTvRepo) {
    val s by repo.state.collectAsState()
    Card {
        Kicker(stringResource(R.string.live_kicker))
        Gap(6)
        Text(stringResource(R.string.live_intro), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        Gap(10)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.live_switch), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
                Text(
                    when {
                        !s.on -> stringResource(R.string.live_off)
                        s.error.isNotEmpty() -> stringResource(R.string.live_error, s.error)
                        !s.running -> stringResource(R.string.live_starting)
                        s.watching > 0 -> stringResource(R.string.live_watching, s.watching)
                        else -> stringResource(R.string.live_ready, s.channels)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (s.error.isNotEmpty()) AniColors.orange else AniColors.soft,
                )
            }
            Switch(checked = s.on, onCheckedChange = { repo.setOn(it) })
        }
        if (s.on) {
            Gap(12)
            val address = s.address.ifEmpty { stringResource(R.string.live_no_address) }
            Text(stringResource(R.string.live_steps_title), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
            Gap(4)
            Text(stringResource(R.string.live_step1), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
            Text(stringResource(R.string.live_step2, address.removePrefix("http://")), style = MaterialTheme.typography.bodySmall, color = AniColors.text)
            Text(stringResource(R.string.live_step3, "$address/xmltv.xml"), style = MaterialTheme.typography.bodySmall, color = AniColors.text)
            Text(stringResource(R.string.live_step4), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
            Gap(8)
            Text(stringResource(R.string.live_files_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            // 0.66.0 (risk check R6): the tuner answers only Plex on this device, or the address named here
            Gap(10)
            var elsewhere by remember { mutableStateOf(repo.plexElsewhere) }
            Text(stringResource(R.string.live_plex_elsewhere), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
            Text(stringResource(R.string.live_plex_elsewhere_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            OutlinedTextField(
                value = elsewhere,
                onValueChange = { v -> elsewhere = v.take(200); repo.plexElsewhere = elsewhere },
                modifier = Modifier.fillMaxWidth().focusRing(),
                placeholder = { Text("192.168.1.20") },
                singleLine = true,
                colors = fieldColors(),
            )
            if (s.events.isNotEmpty()) {
                Gap(10)
                Text(stringResource(R.string.live_events), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
                s.events.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = AniColors.muted) }
            }
            if (s.running) {
                Gap(12)
                QuietButton(stringResource(if (s.testing) R.string.live_testing else R.string.live_test), enabled = !s.testing) { repo.testTuner() }
                Gap(4)
                Text(stringResource(R.string.live_test_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                if (!s.testing) s.test?.let { TunerTestLines(it) }
            }
        }
    }
}

/** What "Test the tuner" found: one verdict line, then what it saw. */
@Composable
private fun TunerTestLines(t: TunerTest) {
    val small = MaterialTheme.typography.bodySmall
    Gap(8)
    val verdict = when (t.problem) {
        "discover" -> stringResource(R.string.live_test_discover, t.address, t.detail)
        "lineup" -> stringResource(R.string.live_test_lineup, t.detail)
        "none" -> stringResource(R.string.live_test_none)
        "busy" -> stringResource(R.string.live_test_busy)
        "stream" -> stringResource(R.string.live_test_stream, t.channel.ifEmpty { "–" }, t.detail)
        else -> stringResource(if (t.ok) R.string.live_test_ok else R.string.live_test_bad, t.channel)
    }
    Text(verdict, style = MaterialTheme.typography.titleSmall, color = if (t.ok) AniColors.green else AniColors.orange)
    val p = t.probe ?: return
    Gap(4)
    Text(stringResource(R.string.live_test_found, t.address, t.channels), style = small, color = AniColors.soft)
    val picture = if (p.keyFrames == 0) stringResource(R.string.live_test_no_picture) else if (p.width > 0) "${p.width}×${p.height}" else ""
    Text(
        stringResource(
            R.string.live_test_picture, p.videoName().ifEmpty { "–" }, picture,
            if (p.audioFrames == 0) stringResource(R.string.live_test_no_sound) else p.audioName().ifEmpty { "–" },
            String.format(Locale.ROOT, "%.1f", p.kbit / 1000.0),
        ),
        style = small, color = AniColors.soft,
    )
    Text(
        if (p.pcrOk && p.continuityErrors == 0) stringResource(R.string.live_test_clock_ok, p.pcrMaxGapMs, t.firstByteMs.toInt())
        else stringResource(R.string.live_test_clock_bad, p.pcrMaxGapMs, p.pcrBackwards, p.continuityErrors, t.firstByteMs.toInt()),
        style = small, color = if (p.pcrOk && p.continuityErrors == 0) AniColors.soft else AniColors.orange,
    )
}
