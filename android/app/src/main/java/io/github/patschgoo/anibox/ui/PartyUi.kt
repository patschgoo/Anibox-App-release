package io.github.patschgoo.anibox.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.party.MovieNight

/** Settings → Movie night (0.32.0, the PC's 1.52): the QR code for friends, the remote switch and the list. */
@Composable
fun PartyCard(party: MovieNight) {
    val st by party.state.collectAsState()
    Card {
        Kicker(stringResource(R.string.party_kicker))
        Gap(4)
        Text(stringResource(R.string.party_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        Gap(10)
        SwitchRow(stringResource(R.string.party_on), stringResource(R.string.party_on_note), st.on) { on -> if (on) party.start() else party.stop() }
        if (st.error.isNotEmpty()) Text(st.error, style = MaterialTheme.typography.bodySmall, color = AniColors.red)
        if (!st.on) return@Card
        Gap(10)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            if (st.url.isNotEmpty() && !st.url.contains("://?")) {
                Box(Modifier.clip(RoundedCornerShape(12.dp)).background(Color.White).padding(10.dp)) {
                    QrImage(st.url, Modifier.size(tvOr(190, 160)))
                }
            }
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.party_scan), style = MaterialTheme.typography.bodyMedium, color = AniColors.text)
                Gap(4)
                Text(st.url.ifEmpty { stringResource(R.string.party_no_address) }, style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
            }
        }
        Gap(10)
        SwitchRow(stringResource(R.string.party_control), stringResource(R.string.party_control_note), st.control, party::setControl)
        Gap(10)
        Kicker(stringResource(R.string.party_list), color = AniColors.muted)
        if (st.items.isEmpty()) Text(stringResource(R.string.party_empty), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        for (i in st.items) {
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(i.title, style = MaterialTheme.typography.bodyMedium, color = AniColors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(stringResource(R.string.party_by, i.by), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                }
                TextButton(onClick = { party.remove(i.key) }, modifier = Modifier.focusRing(20.dp)) { Text(stringResource(R.string.party_remove)) }
            }
        }
    }
}
