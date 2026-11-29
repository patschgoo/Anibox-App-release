package io.github.patschgoo.anibox.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.data.LiveTvRepo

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
            if (s.events.isNotEmpty()) {
                Gap(10)
                Text(stringResource(R.string.live_events), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
                s.events.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = AniColors.muted) }
            }
        }
    }
}
