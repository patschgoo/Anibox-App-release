package io.github.patschgoo.anibox.ui

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.data.ShareMyFiles

/**
 * Settings → Share my files (0.36.0, "Every device a host", step 3): this device's own on/off switch. 0.65.0 (user:
 * "Share my files picks libraries, easy to add and remove"): one tick per library of this device (a new one starts
 * unticked), Share all / Share none; the old folder picker sits under Advanced and refuses a folder that lies in a
 * library. [changed] runs a sync, so the other devices learn it at once.
 */
@Composable
fun ShareFilesCard(share: ShareMyFiles, changed: () -> Unit) {
    val st by share.state.collectAsState()
    var noPicker by remember { mutableStateOf(false) }
    var advanced by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { share.refresh() } // libraries may have been added since
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null && share.addFolder(uri) == null) changed()
    }
    Card {
        Kicker(stringResource(R.string.share_kicker))
        Gap(6)
        SwitchRow(stringResource(R.string.share_switch), stringResource(R.string.share_note_libraries), st.on) { on ->
            share.setOn(on)
            changed()
        }
        if (st.on) {
            Gap(6)
            val shared = st.libraries.count { it.second }
            val line = when {
                st.error.isNotEmpty() -> st.error
                st.libraries.isEmpty() && st.folders.isEmpty() -> stringResource(R.string.share_no_libraries)
                st.libraries.isNotEmpty() -> stringResource(R.string.share_libraries_count, shared, st.libraries.size)
                else -> pluralStringResource(R.plurals.share_count_folders, st.videos, st.videos, st.folders.size)
            }
            Text(line, style = MaterialTheme.typography.bodySmall, color = if (st.error.isNotEmpty()) AniColors.soft else AniColors.muted)
            st.libraries.forEach { (name, on) ->
                TickRow(name, on) { share.setLibrary(name, it); changed() }
            }
            if (st.libraries.size > 1) {
                Gap(6)
                ButtonRow {
                    QuietButton(stringResource(R.string.share_all)) { share.setLibraries(st.libraries.map { it.first }); changed() }
                    QuietButton(stringResource(R.string.share_none)) { share.setLibraries(emptyList()); changed() }
                }
            }
        }
        // Advanced: single folders that aren't in a library (0.36.4 / 0.44.0: each with its own Remove)
        if (st.on || st.folders.isNotEmpty()) {
            Gap(6)
            val open = advanced || st.folders.isNotEmpty() || st.libraries.isEmpty()
            if (!open) QuietButton(stringResource(R.string.share_advanced)) { advanced = true }
            else {
                Text(stringResource(R.string.share_advanced_title), style = MaterialTheme.typography.labelMedium, color = AniColors.muted)
                Text(stringResource(R.string.share_advanced_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                if (st.folders.isNotEmpty() && st.libraries.isEmpty()) {
                    Text(pluralStringResource(R.plurals.share_count_folders, st.videos, st.videos, st.folders.size), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                }
                st.folders.forEachIndexed { i, name ->
                    Gap(6)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = AniColors.text)
                        HGap(8)
                        AskFirstButton(stringResource(R.string.share_remove), stringResource(R.string.ask_share_title, name), stringResource(R.string.ask_share_text)) { share.removeFolder(i); changed() }
                    }
                }
                if (st.refused.isNotEmpty()) {
                    Gap(4)
                    Text(stringResource(R.string.share_in_library, st.refused), style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
                }
                if (noPicker) Text(stringResource(R.string.share_no_picker), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
                Gap(6)
                QuietButton(stringResource(if (st.folders.isEmpty()) R.string.share_pick else R.string.share_add)) {
                    try { pick.launch(null) } catch (_: ActivityNotFoundException) { noPicker = true }
                }
            }
        }
    }
}
