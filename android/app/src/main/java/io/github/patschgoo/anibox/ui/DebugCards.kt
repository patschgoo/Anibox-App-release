package io.github.patschgoo.anibox.ui

import io.github.patschgoo.anibox.net.AddressRole
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import io.github.patschgoo.anibox.graph
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.data.HostAddress
import io.github.patschgoo.anibox.data.SyncStatus
import io.github.patschgoo.anibox.sync.LanguagePrefs
import io.github.patschgoo.anibox.sync.SyncTarget

// 0.87.0 (V6 audit CODE-004): moved out of SettingsScreen.kt unchanged.

/** Tools and fixes → Something not working?: the debug info, sent or copied. */
@Composable
internal fun DebugCard() {
    Card {
        val context = LocalContext.current
        var failed by remember { mutableStateOf<String?>(null) }
        Kicker(stringResource(R.string.settings_debug_kicker))
        Gap(6)
        Text(stringResource(R.string.settings_debug_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        Gap(10)
        PrimaryButton(stringResource(R.string.debug_send)) {
            failed = try {
                io.github.patschgoo.anibox.debug.DebugReport.send(context, "from Settings")
                null
            } catch (e: Exception) {
                "The debug info couldn't be made (${e.javaClass.simpleName})."
            }
        }
        Gap(8)
        // 0.36.3: the same report as text, to paste anywhere
        val copiedText = stringResource(R.string.debug_copied)
        val notCopied = stringResource(R.string.debug_not_copied)
        androidx.compose.material3.OutlinedButton(onClick = {
            failed = try {
                io.github.patschgoo.anibox.debug.DebugReport.copy(context, "from Settings")
                copiedText
            } catch (e: Exception) {
                String.format(notCopied, e.javaClass.simpleName)
            }
        }, modifier = Modifier.focusRing(20.dp)) { Text(stringResource(R.string.debug_copy)) }
        DebugOnPhone("from Settings, for a phone")
        // 0.77.0 (risk check R10): reports reach the Sync folder (and the linked devices) only when switched on
        val graph = context.graph
        var share by remember { mutableStateOf(graph.settings.shareReports) }
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        Gap(8)
        SwitchRow(stringResource(R.string.settings_share_reports), stringResource(R.string.settings_share_reports_note), share) { on ->
            share = on
            graph.settings.shareReports = on
            if (!on) scope.launch { graph.sync.removeOwnReports() }
        }
        failed?.let {
            Gap(6)
            Text(it, style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
        }
    }
}

/**
 * 0.60.1 (user on the Shield: "how do I send debug info? I can't find a way"): on a TV, "Get it on your phone" shows a
 * QR code; the phone opens the report on the home network and copies or saves it there. Nothing on a phone.
 */
@Composable
internal fun DebugOnPhone(why: String, title: String = "AniBox debug info", text: (() -> String)? = null) {
    SaveToDownloadsButton(why, title, text) // 0.73.0: on every phone and TV
    if (!LocalTv.current) return
    val context = LocalContext.current
    var error by remember { mutableStateOf<String?>(null) }
    var url by remember { mutableStateOf<String?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val noNetwork = stringResource(R.string.debug_phone_no_network)
    Gap(8)
    QuietButton(stringResource(R.string.debug_phone)) {
        scope.launch {
            try {
                url = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    if (text != null) io.github.patschgoo.anibox.debug.DebugReport.offerOnPhone(context, title, text())
                    else io.github.patschgoo.anibox.debug.DebugReport.onPhone(context, why)
                }
                error = null
            } catch (e: Exception) {
                error = noNetwork
            }
        }
    }
    url?.let { u ->
        Gap(10)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.background(Color.White).padding(10.dp)) { QrImage(u, Modifier.size(180.dp)) }
            HGap(16)
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.debug_phone_note), style = MaterialTheme.typography.bodyMedium, color = AniColors.soft)
                Gap(6)
                Text(u, style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                Gap(8)
                QuietButton(stringResource(R.string.debug_phone_done)) {
                    io.github.patschgoo.anibox.debug.DebugReport.stopOnPhone()
                    url = null
                }
            }
        }
    }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { io.github.patschgoo.anibox.debug.DebugReport.stopOnPhone() } }
    error?.let {
        Gap(6)
        Text(it, style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
    }
}

/** 0.73.0: writes the same report into Download/AniBox/ (user: "download into download folder for quick find"). */
@Composable
private fun SaveToDownloadsButton(why: String, title: String, text: (() -> String)?) {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var said by remember { mutableStateOf<String?>(null) }
    val savedTo = stringResource(R.string.dl_saved)
    val notSaved = stringResource(R.string.dl_failed)
    Gap(8)
    QuietButton(stringResource(R.string.dl_save)) {
        scope.launch {
            said = try {
                val where = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val bytes = if (text != null) text().toByteArray()
                    else io.github.patschgoo.anibox.debug.DebugReport.write(context, why.replace("for a phone", "saved to Downloads")).readBytes()
                    io.github.patschgoo.anibox.debug.SaveToDownloads.save(
                        context, io.github.patschgoo.anibox.debug.SaveToDownloads.fileName(title, java.util.Date()), bytes,
                    )
                }
                String.format(savedTo, where)
            } catch (e: Exception) {
                io.github.patschgoo.anibox.debug.DebugLog.w("debug", "Not saved to Downloads", e)
                String.format(notSaved, e.message ?: e.javaClass.simpleName)
            }
        }
    }
    said?.let {
        Gap(6)
        Text(it, style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
    }
}
