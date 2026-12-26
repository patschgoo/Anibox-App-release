package io.github.patschgoo.anibox.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.debug.CrashMarker
import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.debug.DebugReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 0.61.2 (user: "a crash report that can be opened with a crash warning/alert message that shows up in the app the
 * next time when opening after a crash"): the alert says what happened (crash, freeze, out of memory) and opens the
 * report: readable on the screen (the remote moves through it), Send / Copy, and on a TV the QR code for a phone.
 * [onClose] hides it for now; Hide forgets this one.
 */
@Composable
internal fun CrashAlert(onClose: () -> Unit) {
    val context = LocalContext.current
    val reason = remember { CrashMarker.summary() }
    var report by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val r = report
    if (r != null) {
        CrashReport(r, onClose = { CrashMarker.clear(); onClose() })
        return
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.crash_title)) },
        text = {
            Column {
                Text(stringResource(R.string.crash_body))
                if (reason.isNotEmpty()) {
                    Gap(8)
                    Text(reason, style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                scope.launch {
                    report = withContext(Dispatchers.IO) {
                        try {
                            DebugReport.write(context, "after AniBox closed unexpectedly").readText()
                        } catch (e: Exception) {
                            DebugLog.w("debug", "Crash report not made", e)
                            CrashMarker.text().ifEmpty { e.javaClass.simpleName }
                        }
                    }
                }
            }, modifier = Modifier.firstFocus(LocalTv.current).focusRing(20.dp)) { Text(stringResource(R.string.crash_open)) } // review UX-014
        },
        dismissButton = {
            TextButton(onClick = { CrashMarker.clear(); onClose() }, modifier = Modifier.focusRing(20.dp)) {
                Text(stringResource(R.string.setup_crashed_dismiss))
            }
        },
    )
}

@Composable
private fun CrashReport(text: String, onClose: () -> Unit) {
    val context = LocalContext.current
    var note by remember { mutableStateOf<String?>(null) }
    val copied = stringResource(R.string.debug_copied)
    // a few lines per row, each row focusable, so the remote's down key scrolls through the report
    val rows = remember(text) { text.lines().chunked(6).map { it.joinToString("\n") } }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.widthIn(max = 900.dp).fillMaxWidth(0.94f)
                .background(AniColors.s1, RoundedCornerShape(20.dp)).padding(20.dp),
        ) {
            Text(stringResource(R.string.crash_report_title), style = MaterialTheme.typography.titleLarge, color = AniColors.text)
            Gap(10)
            ButtonRow {
                PrimaryButton(stringResource(R.string.debug_send)) {
                    try { DebugReport.send(context, "after AniBox closed unexpectedly") } catch (e: Exception) { DebugLog.w("debug", "Debug info not sent", e) }
                }
                QuietButton(stringResource(R.string.debug_copy)) {
                    note = try { DebugReport.copy(context, "after AniBox closed unexpectedly"); copied } catch (e: Exception) { e.javaClass.simpleName }
                }
                QuietButton(stringResource(R.string.crash_close), Modifier.firstFocus(LocalTv.current)) { onClose() } // review UX-014
            }
            DebugOnPhone("", "AniBox crash report") { text }
            note?.let { Gap(6); Text(it, style = MaterialTheme.typography.bodySmall, color = AniColors.muted) }
            Gap(12)
            Box(Modifier.fillMaxWidth().heightIn(max = 420.dp).background(AniColors.s2, RoundedCornerShape(12.dp)).padding(12.dp)) {
                LazyColumn {
                    items(rows) { row ->
                        Text(
                            row, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = AniColors.soft,
                            modifier = Modifier.fillMaxWidth().focusRing(8.dp).focusable(),
                        )
                    }
                }
            }
        }
    }
}
