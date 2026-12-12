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
import kotlinx.coroutines.launch

/**
 * Settings → Devices and link → Sharing (0.36.0 Share my files; 0.68.0, user: "is all of it better described and
 * differentiable"): no switch any more. It says in words what this device gives out; each library picks who sees it
 * in Settings → Library ([SharedWithRows]). The single folders stay under Advanced and refuse a folder that lies in a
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
        Kicker(stringResource(R.string.sw_kicker))
        Gap(6)
        val shared = st.libraries.count { io.github.patschgoo.anibox.sync.SharedWith.shared(it.second) }
        Text(
            if (st.libraries.isEmpty()) stringResource(R.string.sw_none_own) else stringResource(R.string.sw_count, shared, st.libraries.size),
            style = MaterialTheme.typography.bodyMedium, color = AniColors.text,
        )
        val label = mapOf(
            io.github.patschgoo.anibox.sync.SharedWith.HERE to stringResource(R.string.sw_here),
            io.github.patschgoo.anibox.sync.SharedWith.DEVICES to stringResource(R.string.sw_devices),
            io.github.patschgoo.anibox.sync.SharedWith.FRIENDS to stringResource(R.string.sw_friends),
        )
        st.libraries.forEach { (name, level) ->
            Text(stringResource(R.string.sw_line, name, label[level] ?: level), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        }
        if (st.error.isNotEmpty()) Text(st.error, style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
        else if (st.on) Text(stringResource(R.string.sw_serving), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        // 0.78.0: AniBox elsewhere skips "Only this device" folders, but the drive password itself still opens the drive
        if (st.libraries.any { it.second == io.github.patschgoo.anibox.sync.SharedWith.HERE })
            Text(stringResource(R.string.sw_password), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        if (st.libraries.isNotEmpty()) {
            Gap(6)
            QuietButton(stringResource(R.string.sw_change)) { SettingsNav.open(SettingsGroup.LIBRARY) }
        }
        // Advanced: single folders that aren't in a library (0.36.4 / 0.44.0: each with its own Remove)
        Gap(6)
        val open = advanced || st.folders.isNotEmpty()
        if (!open) QuietButton(stringResource(R.string.share_advanced)) { advanced = true }
        else {
            Text(stringResource(R.string.share_advanced_title), style = MaterialTheme.typography.labelMedium, color = AniColors.muted)
            Text(stringResource(R.string.share_advanced_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            if (st.folders.isNotEmpty()) {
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
        if (st.on) share.gate?.let { HomeNetworks(it) } // 0.66.0 (risk check R5)
    }
}

/** 0.66.0 (risk check R5): at home or not, This is home / Home for now, and the home networks with Remove. */
@Composable
fun HomeNetworks(gate: io.github.patschgoo.anibox.data.HomeGate) {
    val g by gate.state.collectAsState()
    LaunchedEffect(Unit) { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { gate.refresh() } }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    fun io(block: () -> Unit) = scope.launch(kotlinx.coroutines.Dispatchers.IO) { block() }
    Gap(10)
    Text(stringResource(R.string.home_nets_title), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
    val left = g.forNowLeft
    Text(
        when {
            g.atHome && left > 0 -> stringResource(R.string.home_nets_for_now, if (left >= 3600) "${(left + 1800) / 3600} h" else "${maxOf(1, left / 60)} min")
            g.atHome -> stringResource(R.string.home_nets_at_home)
            else -> stringResource(R.string.home_nets_paused)
        },
        style = MaterialTheme.typography.bodySmall, color = if (g.atHome) AniColors.muted else AniColors.orange,
    )
    if (!g.atHome || left > 0) {
        Gap(4)
        ButtonRow {
            QuietButton(stringResource(R.string.home_nets_this_is_home)) { io { gate.markHome() } }
            QuietButton(stringResource(R.string.home_nets_hour)) { io { gate.homeForNow("hour") } }
            QuietButton(stringResource(R.string.home_nets_today)) { io { gate.homeForNow("today") } }
            QuietButton(stringResource(R.string.home_nets_3days)) { io { gate.homeForNow("3days") } }
            if (left > 0) QuietButton(stringResource(R.string.home_nets_end)) { io { gate.homeForNow("off") } }
        }
    }
    if (g.homes.isEmpty()) Text(stringResource(R.string.home_nets_none), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
    val fmt = remember { java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM) }
    g.homes.forEach { h ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                h.label + (if (h.here) " · " + stringResource(R.string.home_nets_here) else "") +
                    (if (h.added > 0) " · " + fmt.format(java.util.Date(h.added * 1000)) else ""),
                Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = AniColors.text,
            )
            AskFirstButton(stringResource(R.string.share_remove), stringResource(R.string.home_nets_remove_title, h.label),
                stringResource(R.string.home_nets_remove_text)) { io { gate.remove(h.id) } }
        }
    }
}
