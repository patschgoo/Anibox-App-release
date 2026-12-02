package io.github.patschgoo.anibox.ui

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.data.ShareMyFiles

/**
 * Settings → Share my files (0.36.0, "Every device a host", step 3): this device's own on/off switch and the folder
 * it shares. [changed] runs a sync, so the other devices learn it at once.
 */
@Composable
fun ShareFilesCard(share: ShareMyFiles, changed: () -> Unit) {
    val st by share.state.collectAsState()
    var noPicker by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) { share.setFolder(uri); changed() }
    }
    Card {
        Kicker(stringResource(R.string.share_kicker))
        Gap(6)
        SwitchRow(stringResource(R.string.share_switch), stringResource(R.string.share_note), st.on) { on ->
            share.setOn(on)
            changed()
            if (on && st.folder.isEmpty()) try { pick.launch(null) } catch (_: ActivityNotFoundException) { noPicker = true }
        }
        if (st.on) {
            Gap(6)
            val line = when {
                st.folder.isEmpty() -> stringResource(R.string.share_pick_first)
                st.error.isNotEmpty() -> st.error
                else -> pluralStringResource(R.plurals.share_count, st.videos, st.videos, st.folder)
            }
            Text(line, style = MaterialTheme.typography.bodySmall, color = if (st.error.isNotEmpty()) AniColors.soft else AniColors.muted)
            if (noPicker) Text(stringResource(R.string.share_no_picker), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
            Gap(6)
            QuietButton(stringResource(if (st.folder.isEmpty()) R.string.share_pick else R.string.share_change)) {
                try { pick.launch(null) } catch (_: ActivityNotFoundException) { noPicker = true }
            }
        }
        if (st.folder.isNotEmpty()) {
            // 0.36.4: take the folder out again (sharing goes off; nothing in the folder changes)
            Gap(6)
            QuietButton(stringResource(R.string.share_remove)) { share.clearFolder(); changed() }
        }
    }
}
