package io.github.patschgoo.anibox.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.data.HistoryEntry
import java.text.DateFormat
import java.util.Date

/** History of changes made on this device, newest first, each with Undo (0.30.0, like the PC's History page). */
@Composable
fun HistoryScreen(entries: List<HistoryEntry>, onUndo: (HistoryEntry) -> String?, onBack: () -> Unit) {
    var asking by remember { mutableStateOf<HistoryEntry?>(null) }
    var said by remember { mutableStateOf<String?>(null) }
    val fmt = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(modifier = Modifier.focusRing(24.dp), onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back), tint = AniColors.text)
                }
                Text(stringResource(R.string.hist_title_page), style = MaterialTheme.typography.headlineSmall, color = AniColors.text, modifier = Modifier.weight(1f))
            }
            Text(stringResource(R.string.hist_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            said?.let { Gap(6); Text(it, style = MaterialTheme.typography.bodySmall, color = AniColors.gold) }
        } }
        if (entries.isEmpty()) item { Card { Text(stringResource(R.string.hist_empty), color = AniColors.soft) } }
        items(entries, key = { it.id }) { e ->
            Card {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(e.title, style = MaterialTheme.typography.titleSmall, color = AniColors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val sub = listOf(fmt.format(Date((e.t * 1000).toLong())), e.detail).filter { it.isNotEmpty() }.joinToString(" · ")
                        Text(sub, style = MaterialTheme.typography.bodySmall, color = AniColors.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    HGap(8)
                    when {
                        e.undone > 0 -> Pill(stringResource(R.string.hist_undone), color = AniColors.muted)
                        e.canUndo -> TextButton(modifier = Modifier.focusRing(20.dp), onClick = { if (e.ask) asking = e else said = onUndo(e) }) {
                            Text(stringResource(R.string.hist_undo))
                        }
                    }
                }
            }
        }
    }
    asking?.let { e ->
        AlertDialog(
            onDismissRequest = { asking = null },
            title = { Text(stringResource(R.string.hist_ask_title)) },
            text = { Text(stringResource(R.string.hist_ask_text)) },
            confirmButton = { TextButton(modifier = Modifier.focusRing(20.dp), onClick = { asking = null; said = onUndo(e) }) { Text(stringResource(R.string.common_yes_undo)) } },
            dismissButton = { TextButton(modifier = Modifier.firstFocus(LocalTv.current).focusRing(20.dp), onClick = { asking = null }) { Text(stringResource(R.string.common_cancel)) } }, // review UX-014
            containerColor = AniColors.s1,
        )
    }
}
