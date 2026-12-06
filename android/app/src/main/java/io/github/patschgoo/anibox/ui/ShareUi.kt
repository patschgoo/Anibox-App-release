package io.github.patschgoo.anibox.ui

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
 * Settings → Share my files (0.36.0, "Every device a host", step 3): this device's own on/off switch and the folders
 * it shares (0.44.0: several, each with its own Remove). [changed] runs a sync, so the other devices learn it at once.
 */
@Composable
fun ShareFilesCard(share: ShareMyFiles, changed: () -> Unit) {
    val st by share.state.collectAsState()
    var noPicker by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) { share.addFolder(uri); changed() }
    }
    Card {
        Kicker(stringResource(R.string.share_kicker))
        Gap(6)
        SwitchRow(stringResource(R.string.share_switch), stringResource(R.string.share_note), st.on) { on ->
            share.setOn(on)
            changed()
            if (on && st.folders.isEmpty()) try { pick.launch(null) } catch (_: ActivityNotFoundException) { noPicker = true }
        }
        if (st.on) {
            Gap(6)
            val line = when {
                st.folders.isEmpty() -> stringResource(R.string.share_pick_first)
                st.error.isNotEmpty() -> st.error
                else -> pluralStringResource(R.plurals.share_count_folders, st.videos, st.videos, st.folders.size)
            }
            Text(line, style = MaterialTheme.typography.bodySmall, color = if (st.error.isNotEmpty()) AniColors.soft else AniColors.muted)
        }
        // 0.36.4 / 0.44.0: every folder can be taken out again (nothing in it changes; the last one turns sharing off)
        st.folders.forEachIndexed { i, name ->
            Gap(6)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = AniColors.text)
                HGap(8)
                AskFirstButton(stringResource(R.string.share_remove), stringResource(R.string.ask_share_title, name), stringResource(R.string.ask_share_text)) { share.removeFolder(i); changed() }
            }
        }
        if (st.on || st.folders.isNotEmpty()) {
            if (noPicker) Text(stringResource(R.string.share_no_picker), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
            Gap(6)
            QuietButton(stringResource(if (st.folders.isEmpty()) R.string.share_pick else R.string.share_add)) {
                try { pick.launch(null) } catch (_: ActivityNotFoundException) { noPicker = true }
            }
        }
    }
}
