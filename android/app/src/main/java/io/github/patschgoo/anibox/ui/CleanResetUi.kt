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
import io.github.patschgoo.anibox.debug.CleanReset

/** Settings → Reset to clean install (0.45.0, map I44): a warning you accept, then AniBox starts like just installed. */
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
    var understood by rememberSaveable { mutableStateOf(false) }
    var keep by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.reset_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.reset_gone), style = MaterialTheme.typography.bodyMedium)
                Gap(8)
                Text(stringResource(R.string.reset_stays), style = MaterialTheme.typography.bodyMedium)
                Gap(8)
                Text(stringResource(R.string.reset_no_undo), style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
                Gap(8)
                TickRow(stringResource(R.string.reset_keep_downloads), keep) { keep = it }
                TickRow(stringResource(R.string.reset_understand), understood) { understood = it }
            }
        },
        confirmButton = {
            TextButton(enabled = understood, modifier = Modifier.focusRing(20.dp), onClick = { CleanReset.request(context, keep) }) {
                Text(stringResource(R.string.reset_yes), color = if (understood) AniColors.red else AniColors.soft)
            }
        },
        dismissButton = { TextButton(modifier = Modifier.focusRing(20.dp), onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

@Composable
private fun TickRow(text: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing(8.dp, inset = true)
            .toggleable(value = on, role = Role.Checkbox, onValueChange = onChange).padding(end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = on, onCheckedChange = null)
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
