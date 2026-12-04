package io.github.patschgoo.anibox.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.data.OwnSync
import io.github.patschgoo.anibox.debug.CleanReset
import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.graph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Settings → Reset to clean install (0.45.0, map I44): a warning you accept, then AniBox starts like just installed.
 * 0.53.0 (clean uninstall): also the step before uninstalling, since it removes what Android wouldn't: it can tell the
 * linked devices to forget this one (ticked), and remove a Sync folder that Change… moved to a drive (unticked).
 */
@Composable
fun CleanResetCard() {
    var asking by rememberSaveable { mutableStateOf(false) }
    Card {
        Kicker(stringResource(R.string.reset_kicker), color = AniColors.orange)
        Gap(6)
        Text(stringResource(R.string.reset_note), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
        Gap(8)
        QuietButton(stringResource(R.string.reset_button)) { asking = true }
    }
    if (asking) CleanResetDialog { asking = false }
}

@Composable
private fun CleanResetDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext
    val graph = context.graph
    val scope = rememberCoroutineScope()
    var understood by rememberSaveable { mutableStateOf(false) }
    var keep by rememberSaveable { mutableStateOf(false) }
    // 0.53.0: linked with others: tell them (ticked); a device that keeps the keys hands that over first
    val linkState by graph.linkRepo.state.collectAsState()
    val linked = linkState.linked && linkState.members.isNotEmpty()
    val keeperMe = linkState.keeperMe
    var tell by rememberSaveable { mutableStateOf(true) }
    // 0.53.0: a Sync folder Change… moved outside AniBox's own storage (a drive): only with its own tick
    val moved = remember { OwnSync.movedOutside(app, graph.settings, graph.sync.ownDir()) }
    var removeSync by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(R.string.reset_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.reset_gone), style = MaterialTheme.typography.bodyMedium)
                Gap(8)
                Text(stringResource(R.string.reset_stays), style = MaterialTheme.typography.bodyMedium)
                Gap(8)
                Text(stringResource(R.string.reset_no_undo), style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
                Gap(8)
                if (linked) {
                    if (keeperMe) Text(stringResource(R.string.leave_keeper_me), style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
                    else {
                        TickRow(stringResource(R.string.reset_tell), tell, !busy) { tell = it }
                        Text(stringResource(R.string.leave_tell_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                    }
                    Gap(6)
                }
                if (moved != null) {
                    Text(stringResource(R.string.reset_sync_outside, moved.absolutePath), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
                    TickRow(stringResource(R.string.reset_remove_sync), removeSync, !busy) { removeSync = it }
                    Gap(6)
                }
                TickRow(stringResource(R.string.reset_keep_downloads), keep, !busy) { keep = it }
                TickRow(stringResource(R.string.reset_understand), understood, !busy) { understood = it }
                if (busy) {
                    Gap(6)
                    Text(stringResource(R.string.reset_working), style = MaterialTheme.typography.bodySmall, color = AniColors.acc)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = understood && !busy, modifier = Modifier.focusRing(20.dp), onClick = {
                busy = true
                scope.launch(Dispatchers.IO) {
                    // before the wipe: the other devices and a moved Sync folder (the wipe only reaches AniBox's own storage)
                    if (linked && tell && !keeperMe) runCatching { graph.linkRepo.leave(true) }
                        .onFailure { DebugLog.w("reset", "The linked devices couldn't be told", it) }
                    if (removeSync && moved != null) {
                        val left = runCatching { OwnSync.removeOwnFiles(moved) }.getOrDefault(-1)
                        DebugLog.i("reset", "The moved Sync folder was removed (${if (left == 0) "nothing left" else "$left entries stayed"})")
                    }
                    CleanReset.request(app, keep)
                }
            }) {
                Text(stringResource(R.string.reset_yes), color = if (understood && !busy) AniColors.red else AniColors.soft)
            }
        },
        dismissButton = { TextButton(enabled = !busy, modifier = Modifier.focusRing(20.dp), onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

@Composable
private fun TickRow(text: String, on: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing(8.dp, inset = true)
            .toggleable(value = on, enabled = enabled, role = Role.Checkbox, onValueChange = onChange).padding(end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = on, onCheckedChange = null, enabled = enabled)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

/** A plain "are you sure?" before something that can't be taken back (0.45.0: downloads, shared folders, sign-outs, keys). */
@Composable
fun AskFirstDialog(title: String, text: String, yes: String, onYes: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(modifier = Modifier.focusRing(20.dp), onClick = { onDismiss(); onYes() }) { Text(yes, color = AniColors.red) } },
        dismissButton = { TextButton(modifier = Modifier.focusRing(20.dp), onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

/** A [QuietButton] that asks with [AskFirstDialog] before [onYes]. */
@Composable
fun AskFirstButton(label: String, title: String, text: String, yes: String = label, onYes: () -> Unit) {
    var asking by rememberSaveable { mutableStateOf(false) }
    QuietButton(label) { asking = true }
    if (asking) AskFirstDialog(title, text, yes, onYes) { asking = false }
}
