package io.github.patschgoo.anibox.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.patschgoo.anibox.R
import kotlinx.coroutines.launch
import java.io.File

/**
 * 0.52.0 (map I52): Settings → Devices and link → Sync folder → Change…: this device's own storage (and a memory card),
 * or a folder on one of its drives. Moving copies every file, checks it, switches over, and only then deletes the old
 * copies of exactly those files ([io.github.patschgoo.anibox.data.OwnSync.moveTo]).
 */
@Composable
fun SyncPlaceDialog(
    /** (folder the AniBox Sync folder goes in, it's a memory card). */
    own: List<Pair<File, Boolean>>,
    drives: Boolean,
    listLocal: suspend (String) -> FolderListing,
    driveFolder: (String) -> File?,
    move: suspend (File) -> String,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    var browsing by remember { mutableStateOf(false) }
    val tv = LocalTv.current
    fun run(f: File) {
        if (busy) return
        busy = true
        scope.launch {
            result = try { move(f) } catch (e: Exception) { e.message ?: e.javaClass.simpleName }
            busy = false
            browsing = false
        }
    }
    Dialog(onDismissRequest = { if (!busy) onClose() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.fillMaxSize().background(AniColors.bg).verticalScroll(rememberScrollState()).padding(horizontal = if (tv) 48.dp else 16.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (browsing && !busy && result == null) {
                FolderBrowser(
                    stringResource(R.string.sync_place_drive), stringResource(R.string.sync_place_drive_note),
                    listLocal, { p, _ -> driveFolder(p)?.let { run(it) } }, stringResource(R.string.sync_move_here), busy, null,
                )
                QuietButton(stringResource(R.string.common_cancel)) { browsing = false }
                return@Column
            }
            Text(stringResource(R.string.sync_change_title), style = MaterialTheme.typography.headlineSmall, color = AniColors.text)
            Text(stringResource(R.string.sync_change_note), style = MaterialTheme.typography.bodyMedium, color = AniColors.soft)
            if (busy) {
                CircularProgressIndicator(Modifier.size(22.dp), color = AniColors.acc, strokeWidth = 2.dp)
                Text(stringResource(R.string.sync_moving), style = MaterialTheme.typography.bodyMedium, color = AniColors.soft)
            }
            result?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = AniColors.text) }
            if (!busy && result == null) {
                own.forEachIndexed { i, (dir, card) ->
                    PrimaryButton(stringResource(if (card) R.string.sync_place_card else R.string.sync_place_own),
                        if (i == 0) Modifier.firstFocus(tv) else Modifier) { run(dir) }
                }
                if (drives) QuietButton(stringResource(R.string.sync_place_drive)) { browsing = true }
            }
            if (!busy) QuietButton(stringResource(if (result != null) R.string.ask_close else R.string.common_cancel)) { onClose() }
        }
    }
}
