package io.github.patschgoo.anibox.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.debug.DeviceTests
import io.github.patschgoo.anibox.graph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Tools and fixes → Device tests (0.62.0, user: "add more tests that i can copy/send for you to analyze all devices"):
 * six tests that only read, and Test everything. The result opens as a report with Send, Copy and (on a TV) a QR
 * code, and is also kept in the AniBox Sync folder for the PC's Test report from all devices.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DeviceTestsCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf<String?>(null) }
    var run by remember { mutableStateOf<io.github.patschgoo.anibox.debug.CheckRun?>(null) }
    var report by remember { mutableStateOf<String?>(null) }
    var open by remember { mutableStateOf(false) }
    // 0.64.0 (user: "a list and reasons why they couldn't be identified"): off unless turned on, not kept
    var names by remember { mutableStateOf(false) }
    val small = MaterialTheme.typography.bodySmall
    fun start(tests: List<DeviceTests.Test>) {
        if (running != null) return
        running = tests.first().title
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                // 0.67.1: percent and time left, each test weighing what it took last time here
                val r = io.github.patschgoo.anibox.debug.CheckRun(java.io.File(context.filesDir, io.github.patschgoo.anibox.debug.CheckRun.FILE), tests.map { it.key })
                withContext(Dispatchers.Main) { run = r }
                val got = try {
                    DeviceTests.run(context, tests, names) { t -> r.step(t.key); running = t.title }
                } catch (e: Throwable) {
                    DebugLog.w("tests", "Device tests failed", e)
                    "The tests stopped: ${e.javaClass.simpleName}"
                }
                r.done()
                got
            }
            run = null
            // also into the AniBox Sync folder, for the PC's Test report from all devices
            runCatching { context.graph.sync.saveReport(text.toByteArray()) }
            report = text
            running = null
            open = true
        }
    }
    Card {
        Kicker(stringResource(R.string.tests_kicker))
        Gap(6)
        Text(stringResource(R.string.tests_intro), style = small, color = AniColors.muted)
        Gap(10)
        PrimaryButton(stringResource(R.string.tests_all), enabled = running == null) { start(DeviceTests.Test.values().toList()) }
        Gap(8)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (t in DeviceTests.Test.values().toList()) {
                QuietButton(testName(t), enabled = running == null) { start(listOf(t)) }
            }
        }
        Gap(4)
        SwitchRow(stringResource(R.string.tests_names), stringResource(R.string.tests_names_note), names) { names = it }
        running?.let {
            Gap(8)
            val r = run
            if (r != null) CheckRunLine(r, stringResource(R.string.tests_running, it))
            else Text(stringResource(R.string.tests_running, it), style = small, color = AniColors.gold)
        }
        report?.let {
            Gap(8)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.tests_done), Modifier.weight(1f), style = small, color = AniColors.green)
                QuietButton(stringResource(R.string.tests_open)) { open = true }
            }
        }
    }
    val r = report
    if (open && r != null) TextReportDialog(stringResource(R.string.tests_report_title), r) { open = false }
}

@Composable
private fun testName(t: DeviceTests.Test): String = stringResource(
    when (t) {
        DeviceTests.Test.DRIVES -> R.string.tests_drives
        DeviceTests.Test.LIBRARY -> R.string.tests_library
        DeviceTests.Test.PLAYBACK -> R.string.tests_playback
        DeviceTests.Test.NETWORK -> R.string.tests_network
        DeviceTests.Test.ONLINE -> R.string.tests_online
        DeviceTests.Test.MEMORY -> R.string.tests_memory
    },
)

/** A text report on the screen (the remote moves through it), with Send, Copy, Close and on a TV the QR code. */
@Composable
internal fun TextReportDialog(title: String, text: String, onClose: () -> Unit) {
    val context = LocalContext.current
    var note by remember { mutableStateOf<String?>(null) }
    val copied = stringResource(R.string.debug_copied)
    val rows = remember(text) { text.lines().chunked(6).map { it.joinToString("\n") } }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.widthIn(max = 900.dp).fillMaxWidth(0.94f)
                .background(AniColors.s1, RoundedCornerShape(20.dp)).padding(20.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = AniColors.text)
            Gap(10)
            ButtonRow {
                PrimaryButton(stringResource(R.string.tests_send)) {
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_SUBJECT, title).putExtra(Intent.EXTRA_TEXT, text)
                    try {
                        context.startActivity(Intent.createChooser(send, title))
                    } catch (e: Exception) {
                        note = e.javaClass.simpleName
                    }
                }
                QuietButton(stringResource(R.string.tests_copy)) {
                    note = try {
                        context.getSystemService(ClipboardManager::class.java)!!.setPrimaryClip(ClipData.newPlainText(title, text))
                        copied
                    } catch (e: Exception) {
                        e.javaClass.simpleName
                    }
                }
                QuietButton(stringResource(R.string.crash_close), Modifier.firstFocus(LocalTv.current)) { onClose() } // review UX-014
            }
            DebugOnPhone("", title) { text }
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
