package io.github.patschgoo.anibox.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.data.SubtitlesRepo

/** Settings card: subtitles online with your own keys, set up from your phone. */
@Composable
fun SubsCard(repo: SubtitlesRepo) {
    val s by repo.state.collectAsState()
    Card {
        Kicker(stringResource(R.string.subs_kicker))
        Gap(6)
        Text(stringResource(R.string.subs_intro), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        Gap(8)
        val have = listOfNotNull(if (s.jimaku) "Jimaku" else null, if (s.openSubtitles) "OpenSubtitles" + (if (s.osUser.isNotEmpty()) " (${s.osUser})" else "") else null)
        Text(
            if (have.isEmpty()) stringResource(R.string.subs_none) else stringResource(R.string.subs_have, have.joinToString(", ")),
            style = MaterialTheme.typography.bodyMedium, color = if (have.isEmpty()) AniColors.soft else AniColors.green,
        )
        Gap(8)
        Row {
            PrimaryButton(stringResource(if (have.isEmpty()) R.string.subs_set_up else R.string.subs_change)) { repo.startPage() }
            if (have.isNotEmpty()) {
                HGap(10)
                AskFirstButton(stringResource(R.string.subs_forget), stringResource(R.string.ask_keys_title), stringResource(R.string.ask_subs_keys_text)) { repo.forget() }
            }
        }
        if (s.pageError.isNotEmpty()) {
            Gap(6)
            Text(s.pageError, style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
        }
    }
    if (s.pageUrl.isNotEmpty()) {
        DialogBox({ repo.stopPage() }) {
            Text(stringResource(R.string.subs_kicker), style = MaterialTheme.typography.titleLarge, color = AniColors.text)
            if (s.pageDone) {
                Text(stringResource(R.string.subs_qr_done), style = MaterialTheme.typography.bodyMedium, color = AniColors.green)
            } else {
                Box(Modifier.background(Color.White).padding(12.dp)) { QrImage(s.pageUrl, Modifier.size(220.dp)) }
                Text(stringResource(R.string.subs_qr_note), style = MaterialTheme.typography.bodyMedium, color = AniColors.soft)
                Text(s.pageUrl, style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            }
            PrimaryButton(stringResource(R.string.common_close), Modifier.firstFocus(true)) { repo.stopPage() }
        }
    }
}
