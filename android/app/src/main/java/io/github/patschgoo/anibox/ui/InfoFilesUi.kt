package io.github.patschgoo.anibox.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.data.InfoFilesRepo
import io.github.patschgoo.anibox.data.InfoPreview
import io.github.patschgoo.anibox.data.InfoShow
import io.github.patschgoo.anibox.home.InfoFiles

/**
 * Settings card "Info files for Plex" (only on a device with its own drives): one test show first, then, once you
 * said it looks right in Plex, whole libraries. Every write shows what it would do first and can be undone.
 */
@Composable
fun InfoFilesCard(repo: InfoFilesRepo, libraryVersion: Any?) {
    val s by repo.state.collectAsState()
    var picking by remember { mutableStateOf(false) }
    // 0.61.3: read off the screen thread (it checks the drives; the Shield froze here with 1,103 shows)
    val shows by androidx.compose.runtime.produceState(emptyList<InfoShow>(), libraryVersion, s.lastWrite, picking) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { repo.shows() }
    }
    Card {
        Kicker(stringResource(R.string.nfo_kicker))
        Gap(6)
        Text(stringResource(R.string.nfo_intro), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        Gap(12)
        val ready = shows.count { it.why.isEmpty() }
        when {
            s.testShow.isEmpty() -> {
                Text(stringResource(R.string.nfo_step_test), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
                Text(stringResource(R.string.nfo_step_test_note), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
                Gap(8)
                if (ready == 0) Text(stringResource(R.string.nfo_none_ready), style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
                else PrimaryButton(stringResource(R.string.nfo_pick_test), enabled = !s.busy) { picking = true }
            }
            !s.testGood -> {
                Text(stringResource(R.string.nfo_test_written, s.testTitle), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
                Text(stringResource(R.string.nfo_test_check), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
                Gap(8)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton(stringResource(R.string.nfo_looks_right), enabled = !s.busy) { repo.testLooksRight() }
                    if (s.lastWrite > 0) QuietButton(stringResource(R.string.nfo_undo_test), enabled = !s.busy) { repo.undo() }
                    QuietButton(stringResource(R.string.nfo_other_test), enabled = !s.busy) { repo.newTest() }
                }
            }
            else -> {
                Text(stringResource(R.string.nfo_test_passed, s.testTitle), style = MaterialTheme.typography.bodySmall, color = AniColors.green)
                Gap(6)
                for ((name, ok, all) in InfoFilesRepo.libraries(shows)) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(name, style = MaterialTheme.typography.titleSmall, color = AniColors.text)
                            Text(stringResource(R.string.nfo_lib_count, ok, all), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                        }
                        HGap(12)
                        QuietButton(stringResource(R.string.nfo_preview), enabled = ok > 0 && !s.busy) {
                            repo.preview(name, shows.filter { it.library == name && it.why.isEmpty() }.map { it.id })
                        }
                    }
                }
                if (s.lastWrite > 0) {
                    Gap(6)
                    QuietButton(stringResource(R.string.nfo_undo_last, s.lastWrite), enabled = !s.busy) { repo.undo() }
                }
                Gap(6)
                QuietButton(stringResource(R.string.nfo_other_test), enabled = !s.busy) { repo.newTest() }
            }
        }
        val waiting = shows.filter { it.why.isNotEmpty() && it.why != "unmatched" }
        if (waiting.isNotEmpty()) {
            Gap(8)
            Text(
                stringResource(R.string.nfo_waiting, waiting.size, whyText(waiting.groupBy { it.why }.maxBy { it.value.size }.key)),
                style = MaterialTheme.typography.bodySmall, color = AniColors.muted,
            )
        }
        if (s.busy) {
            Gap(8)
            CircularProgressIndicator(Modifier.size(18.dp), color = AniColors.acc, strokeWidth = 2.dp)
        }
        if (s.message.isNotEmpty()) {
            Gap(6)
            Text(s.message, style = MaterialTheme.typography.bodySmall, color = if (s.error) AniColors.orange else AniColors.green)
        }
    }
    if (picking) TestPicker(shows.filter { it.why.isEmpty() }, { picking = false }) { show ->
        picking = false
        repo.preview("test", listOf(show.id))
    }
    s.preview?.let { PreviewDialog(it, repo) }
}

@Composable
private fun whyText(why: String): String = stringResource(
    when (why) {
        "locked" -> R.string.nfo_why_locked
        "update AniBox on the PC first" -> R.string.nfo_why_pc_old
        "not approved yet" -> R.string.nfo_why_approve
        else -> R.string.nfo_why_unsure
    },
)

@Composable
private fun NfoDialog(onClose: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onClose) {
        val shape = RoundedCornerShape(16.dp)
        Column(
            Modifier.clip(shape).background(AniColors.s1).border(1.dp, AniColors.line2, shape).padding(20.dp).widthIn(max = 620.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) { content() }
    }
}

@Composable
private fun TestPicker(shows: List<InfoShow>, onClose: () -> Unit, onPick: (InfoShow) -> Unit) {
    NfoDialog(onClose) {
        Text(stringResource(R.string.nfo_pick_title), style = MaterialTheme.typography.titleLarge, color = AniColors.text)
        Text(stringResource(R.string.nfo_pick_note), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
        LazyColumn(Modifier.heightIn(max = 380.dp)) {
            items(shows, key = { it.id }) { sh ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing(8.dp, inset = true).clickable { onPick(sh) }.padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(sh.title, style = MaterialTheme.typography.bodyMedium, color = AniColors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            sh.library + " · " + plural(R.plurals.episodes, sh.episodes) + if (sh.ask) " · " + stringResource(R.string.nfo_asks_first) else "",
                            style = MaterialTheme.typography.bodySmall, color = AniColors.muted,
                        )
                    }
                }
            }
        }
        QuietButton(stringResource(R.string.common_cancel), Modifier.firstFocus(true)) { onClose() }
    }
}

@Composable
private fun plural(id: Int, n: Int): String = androidx.compose.ui.res.pluralStringResource(id, n, n)

@Composable
private fun PreviewDialog(p: InfoPreview, repo: InfoFilesRepo) {
    var askYes by remember(p) { mutableStateOf(false) }
    val counts = p.plan.counts
    val todo = p.plan.toWrite
    val left = p.plan.items.filter { it.action !in InfoFiles.WRITE && it.action != InfoFiles.SAME }
    NfoDialog({ repo.closePreview() }) {
        Text(stringResource(R.string.nfo_preview_title, p.title), style = MaterialTheme.typography.titleLarge, color = AniColors.text)
        Text(
            stringResource(R.string.nfo_preview_counts, counts[InfoFiles.NEW] ?: 0, counts[InfoFiles.UPDATE] ?: 0, counts[InfoFiles.SAME] ?: 0, left.size),
            style = MaterialTheme.typography.bodyMedium, color = AniColors.soft,
        )
        LazyColumn(Modifier.heightIn(max = 300.dp)) {
            items(todo.take(200)) { it ->
                Text(
                    (if (it.action == InfoFiles.NEW) "+ " else "↻ ") + (it.path.parentFile?.name ?: "") + "/" + it.path.name,
                    style = MaterialTheme.typography.bodySmall, color = AniColors.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (todo.size > 200) item { Text("…", color = AniColors.muted) }
            items(left.groupBy { it.action }.toList()) { (action, list) ->
                Text("· " + actionText(action) + " (" + list.size + ")", style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            }
        }
        if (p.askShows.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().focusRing(8.dp, inset = true).clickable { askYes = !askYes }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.nfo_ask_yes, p.askShows.size), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = AniColors.text)
                HGap(12)
                Switch(checked = askYes, onCheckedChange = null, colors = SwitchDefaults.colors(checkedTrackColor = AniColors.acc, checkedThumbColor = AniColors.on))
            }
        }
        Text(stringResource(R.string.nfo_preview_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (askYes) {
                // a yes for the shows that ask first: work the plan out again with it, then write from that preview
                PrimaryButton(stringResource(R.string.nfo_preview_again), Modifier.firstFocus(true)) {
                    val ids = if (p.scope == "test") p.askShows
                    else repo.shows().filter { it.library == p.scope && it.why.isEmpty() }.map { it.id }
                    repo.preview(p.scope, ids, p.askShows.toSet())
                }
            } else {
                PrimaryButton(stringResource(R.string.nfo_write, todo.size), Modifier.firstFocus(todo.isNotEmpty()), enabled = todo.isNotEmpty()) { repo.write() }
            }
            QuietButton(stringResource(R.string.common_cancel), Modifier.firstFocus(todo.isEmpty() && !askYes)) { repo.closePreview() }
        }
    }
}

@Composable
private fun actionText(action: String): String = stringResource(
    when (action) {
        InfoFiles.FOREIGN -> R.string.nfo_act_foreign
        InfoFiles.EDITED -> R.string.nfo_act_edited
        InfoFiles.LOCKED -> R.string.nfo_act_locked
        InfoFiles.KEEP -> R.string.nfo_act_keep
        InfoFiles.ASK -> R.string.nfo_act_ask
        InfoFiles.UNSURE -> R.string.nfo_act_unsure
        InfoFiles.NO_NUMBER -> R.string.nfo_act_no_number
        else -> R.string.nfo_act_error
    },
)
