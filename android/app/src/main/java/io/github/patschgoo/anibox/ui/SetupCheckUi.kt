package io.github.patschgoo.anibox.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.debug.CheckLine
import io.github.patschgoo.anibox.debug.CheckState
import io.github.patschgoo.anibox.debug.SetupCheck
import io.github.patschgoo.anibox.debug.SetupRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings card "Check my setup": one button, then a line per check (problems first) and the report to copy or send.
 * It only reads; nothing on this device, the drives or the PC is changed.
 */
@Composable
fun SetupCheckCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    var lines by remember { mutableStateOf<List<CheckLine>?>(null) }
    var said by remember { mutableStateOf<String?>(null) }
    val small = MaterialTheme.typography.bodySmall
    val copied = stringResource(R.string.check_copied)
    val noShare = stringResource(R.string.check_no_share)
    Card {
        Kicker(stringResource(R.string.check_kicker))
        Gap(6)
        Text(stringResource(R.string.check_intro), style = small, color = AniColors.muted)
        Gap(10)
        PrimaryButton(stringResource(if (running) R.string.check_running else R.string.check_run), enabled = !running) {
            running = true
            said = null
            scope.launch {
                val found = withContext(Dispatchers.IO) { try { SetupCheck.run(context.applicationContext) } catch (_: Exception) { emptyList() } }
                lines = found
                running = false
            }
        }
        val found = lines
        if (found != null && !running) {
            Gap(10)
            val problems = found.count { it.state == CheckState.PROBLEM }
            val notes = found.count { it.state == CheckState.NOTE }
            Text(
                when {
                    problems > 0 -> stringResource(R.string.check_summary_problems, problems, notes)
                    notes > 0 -> stringResource(R.string.check_summary_notes, notes)
                    else -> stringResource(R.string.check_summary_ok)
                },
                style = MaterialTheme.typography.titleSmall,
                color = when (SetupRules.worst(found.map { it.state })) { CheckState.PROBLEM -> AniColors.orange; CheckState.NOTE -> AniColors.text; else -> AniColors.green },
            )
            for (l in found.sortedByDescending { it.state.ordinal }) {
                Gap(6)
                Text(
                    l.title.text(context),
                    style = MaterialTheme.typography.titleSmall,
                    color = when (l.state) { CheckState.PROBLEM -> AniColors.orange; else -> AniColors.text },
                )
                Text(l.detail.text(context), style = small, color = if (l.state == CheckState.OK) AniColors.muted else AniColors.soft)
            }
            Gap(10)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuietButton(stringResource(R.string.check_copy)) {
                    said = try {
                        val clip = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clip.setPrimaryClip(ClipData.newPlainText("AniBox setup check", SetupCheck.report(context, found)))
                        copied
                    } catch (e: Exception) {
                        noShare
                    }
                }
                QuietButton(stringResource(R.string.check_send)) {
                    said = try {
                        context.startActivity(SetupCheck.shareIntent(SetupCheck.report(context, found)))
                        null
                    } catch (e: Exception) {
                        noShare
                    }
                }
            }
            // 0.61.1 (user: "add a way to also QR code scan other checks like check my setup"): TVs only
            DebugOnPhone("", "AniBox setup check") { SetupCheck.report(context, found) }
            said?.let {
                Gap(6)
                Text(it, style = small, color = AniColors.soft)
            }
        }
    }
}
