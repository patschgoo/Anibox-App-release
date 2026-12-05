package io.github.patschgoo.anibox.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.patschgoo.anibox.BuildConfig
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.debug.FirstTest

/** Settings card "First test": the steps of the first real try on this device, each answered, one report. */
@Composable
fun FirstTestCard() {
    val context = LocalContext.current
    val tv = LocalTv.current
    val prefs = remember { context.getSharedPreferences("first_test", Context.MODE_PRIVATE) }
    var answers by remember { mutableStateOf(FirstTest.decode(prefs.getString("answers", null))) }
    var open by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<String?>(null) }
    val steps = remember(tv) { FirstTest.steps(tv) }
    fun save(a: Map<String, FirstTest.Answer>) { answers = a; prefs.edit().putString("answers", FirstTest.encode(a)).apply() }
    val small = MaterialTheme.typography.bodySmall
    Card {
        Kicker(stringResource(R.string.first_test_kicker))
        Gap(6)
        Text(stringResource(R.string.first_test_intro), style = small, color = AniColors.muted)
        Gap(6)
        Text(stringResource(R.string.first_test_count, steps.count { it in answers }, steps.size), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
        Gap(8)
        QuietButton(stringResource(if (open) R.string.first_test_close else R.string.first_test_open)) { open = !open }
        if (!open) return@Card
        steps.forEachIndexed { i, id ->
            val a = answers[id]
            Gap(12)
            Text("${i + 1}. " + title(context, id), style = MaterialTheme.typography.titleSmall,
                color = if (a?.result == FirstTest.Result.PROBLEM) AniColors.orange else AniColors.text)
            Text(text(context, id, "do"), style = small, color = AniColors.soft)
            Text(stringResource(R.string.first_test_look, text(context, id, "look")), style = small, color = AniColors.muted)
            Gap(4)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((r, label) in listOf(FirstTest.Result.OK to R.string.first_test_ok, FirstTest.Result.PROBLEM to R.string.first_test_problem, FirstTest.Result.SKIP to R.string.first_test_skipped)) {
                    androidx.compose.material3.FilterChip(
                        selected = a?.result == r,
                        onClick = { save(if (a?.result == r) answers - id else answers + (id to FirstTest.Answer(r, a?.note.orEmpty()))) },
                        label = { Text(stringResource(label)) },
                        modifier = Modifier.focusRing(16.dp),
                    )
                }
            }
            if (a != null) {
                OutlinedTextField(
                    value = a.note,
                    onValueChange = { save(answers + (id to a.copy(note = it.take(FirstTest.NOTE_MAX)))) },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(stringResource(R.string.first_test_note)) },
                    singleLine = true,
                    colors = fieldColors(),
                )
            }
        }
        Gap(12)
        val copied = stringResource(R.string.check_copied)
        val noShare = stringResource(R.string.check_no_share)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val report = { FirstTest.report(BuildConfig.VERSION_NAME, if (tv) "TV" else "phone", steps, answers) { title(context, it) } }
            QuietButton(stringResource(R.string.check_copy)) {
                said = try {
                    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("AniBox first test", report()))
                    copied
                } catch (_: Exception) { noShare }
            }
            QuietButton(stringResource(R.string.check_send)) {
                said = try { context.startActivity(io.github.patschgoo.anibox.debug.SetupCheck.shareIntent(report())); null } catch (_: Exception) { noShare }
            }
            QuietButton(stringResource(R.string.first_test_reset)) { save(emptyMap()) }
        }
        // 0.61.1: on a TV, the report by QR code to the phone
        DebugOnPhone("", "AniBox first test") { FirstTest.report(BuildConfig.VERSION_NAME, if (tv) "TV" else "phone", steps, answers) { title(context, it) } }
        said?.let { Gap(6); Text(it, style = small, color = AniColors.soft) }
    }
}

private fun ids(id: String): Triple<Int, Int, Int>? = when (id) {
    "sync" -> Triple(R.string.first_test_sync, R.string.first_test_sync_do, R.string.first_test_sync_look)
    "play" -> Triple(R.string.first_test_play, R.string.first_test_play_do, R.string.first_test_play_look)
    "skip" -> Triple(R.string.first_test_skip, R.string.first_test_skip_do, R.string.first_test_skip_look)
    "upscale" -> Triple(R.string.first_test_upscale, R.string.first_test_upscale_do, R.string.first_test_upscale_look)
    "row" -> Triple(R.string.first_test_row, R.string.first_test_row_do, R.string.first_test_row_look)
    "voice" -> Triple(R.string.first_test_voice, R.string.first_test_voice_do, R.string.first_test_voice_look)
    "castapp" -> Triple(R.string.first_test_castapp, R.string.first_test_castapp_do, R.string.first_test_castapp_look)
    "downloads" -> Triple(R.string.first_test_downloads, R.string.first_test_downloads_do, R.string.first_test_downloads_look)
    "notices" -> Triple(R.string.first_test_notices, R.string.first_test_notices_do, R.string.first_test_notices_look)
    "away" -> Triple(R.string.first_test_away, R.string.first_test_away_do, R.string.first_test_away_look)
    "lists" -> Triple(R.string.first_test_lists, R.string.first_test_lists_do, R.string.first_test_lists_look)
    "check" -> Triple(R.string.first_test_check, R.string.first_test_check_do, R.string.first_test_check_look)
    "link" -> Triple(R.string.first_test_link, R.string.first_test_link_do, R.string.first_test_link_look)
    "linkcheck" -> Triple(R.string.first_test_linkcheck, R.string.first_test_linkcheck_do, R.string.first_test_linkcheck_look)
    "anywhere" -> Triple(R.string.first_test_anywhere, R.string.first_test_anywhere_do, R.string.first_test_anywhere_look)
    else -> null
}
private fun title(context: Context, id: String) = ids(id)?.let { context.getString(it.first) } ?: id
private fun text(context: Context, id: String, part: String) = ids(id)?.let { context.getString(if (part == "do") it.second else it.third) } ?: ""
