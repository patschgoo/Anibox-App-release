package io.github.patschgoo.anibox.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.data.ListsRepo
import io.github.patschgoo.anibox.data.ListsState
import io.github.patschgoo.anibox.data.TrackCard
import io.github.patschgoo.anibox.lists.Change
import io.github.patschgoo.anibox.lists.Rules
import io.github.patschgoo.anibox.sync.LocalProgress
import io.github.patschgoo.anibox.sync.Show
import kotlinx.coroutines.launch

private val SITES = listOf("mal" to "MyAnimeList", "anilist" to "AniList")

/** Settings card: MyAnimeList, AniList and Plex signed in on this device. */
@Composable
fun ListsCard(repo: ListsRepo) {
    val s by repo.state.collectAsState()
    Card {
        Kicker(stringResource(R.string.lists_kicker))
        Gap(6)
        Text(stringResource(R.string.lists_intro), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        for ((src, name) in SITES) {
            Gap(14)
            val a = s.accounts[src]
            Text(name, style = MaterialTheme.typography.titleSmall, color = AniColors.text)
            if (a == null) {
                Text(stringResource(R.string.lists_not_signed_in), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                Gap(8)
                PrimaryButton(stringResource(R.string.lists_sign_in)) { repo.startSignIn(src) }
            } else {
                Text(
                    if (a.user.isNotEmpty()) stringResource(R.string.lists_signed_in_as, a.user) else stringResource(R.string.lists_signed_in),
                    style = MaterialTheme.typography.bodySmall, color = AniColors.soft,
                )
                Gap(6)
                ListsSwitch(stringResource(R.string.lists_sync, name), stringResource(R.string.lists_sync_note), a.sync) { repo.setSync(src, it) }
                Gap(6)
                AskFirstButton(stringResource(R.string.lists_sign_out), stringResource(R.string.ask_signout_title, name), stringResource(R.string.ask_signout_text)) { repo.signOut(src) }
            }
        }
        if (s.pending > 0) {
            Gap(8)
            Text(stringResource(R.string.lists_pending, s.pending), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
        }
        if (s.lastError.isNotEmpty()) {
            Gap(6)
            Text(s.lastError, style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
        }

        // -- Plex
        Gap(18)
        Text("Plex", style = MaterialTheme.typography.titleSmall, color = AniColors.text)
        val p = s.plex
        if (!p.signedIn) {
            Text(stringResource(R.string.plex_intro), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            Gap(8)
            PrimaryButton(stringResource(R.string.plex_sign_in), enabled = !p.busy) { repo.plexSignIn() }
        } else {
            Text(stringResource(R.string.plex_signed_in, p.server), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
            Gap(8)
            Row(verticalAlignment = Alignment.CenterVertically) {
                PrimaryButton(stringResource(R.string.plex_marks), enabled = !p.busy) { repo.plexMarks() }
                if (p.busy) {
                    HGap(12)
                    CircularProgressIndicator(Modifier.size(18.dp), color = AniColors.acc, strokeWidth = 2.dp)
                }
            }
            Text(stringResource(R.string.plex_marks_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            if (p.result.isNotEmpty()) Text(p.result, style = MaterialTheme.typography.bodySmall, color = AniColors.green)
            Gap(8)
            ListsSwitch(stringResource(R.string.plex_scan_new), stringResource(R.string.plex_scan_new_note), p.scanNew) { repo.setPlexOption(scanNew = it) }
            ListsSwitch(stringResource(R.string.plex_old), stringResource(R.string.plex_old_note), p.oldLibraries) { repo.setPlexOption(old = it) }
            Gap(6)
            QuietButton(stringResource(R.string.lists_sign_out)) { repo.plexSignOut() }
        }
        if (p.error.isNotEmpty() && p.code.isEmpty()) {
            Gap(6)
            Text(p.error, style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
        }
        Gap(10)
        Text(stringResource(R.string.lists_privacy), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
    }
    s.signIn?.let { SignInDialog(s, repo) }
    if (s.plex.code.isNotEmpty()) PlexCodeDialog(s.plex.code) { repo.plexCancel() }
}

@Composable
private fun ListsSwitch(title: String, note: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().focusRing(8.dp, inset = true).clickable { onChange(!on) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = AniColors.text)
            if (note.isNotEmpty()) Text(note, style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        }
        HGap(12)
        Switch(checked = on, onCheckedChange = null, colors = SwitchDefaults.colors(checkedTrackColor = AniColors.acc, checkedThumbColor = AniColors.on))
    }
}

@Composable
internal fun DialogBox(onClose: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onClose) {
        val shape = RoundedCornerShape(16.dp)
        Column(
            Modifier.clip(shape).background(AniColors.s1).border(1.dp, AniColors.line2, shape).padding(20.dp).widthIn(max = 560.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) { content() }
    }
}

/** The QR code for the phone: it opens a small page on this device (home network only, gone after 15 minutes). */
@Composable
private fun SignInDialog(s: ListsState, repo: ListsRepo) {
    val si = s.signIn ?: return
    val name = SITES.firstOrNull { it.first == si.src }?.second.orEmpty()
    DialogBox({ repo.stopSignIn() }) {
        Text(stringResource(R.string.lists_qr_title, name), style = MaterialTheme.typography.titleLarge, color = AniColors.text)
        when {
            si.error.isNotEmpty() -> Text(si.error, style = MaterialTheme.typography.bodyMedium, color = AniColors.orange)
            si.done -> Text(stringResource(R.string.lists_qr_done), style = MaterialTheme.typography.bodyMedium, color = AniColors.green)
            else -> {
                Box(Modifier.background(Color.White).padding(12.dp)) { QrImage(si.url, Modifier.size(220.dp)) }
                Text(stringResource(R.string.lists_qr_note, name), style = MaterialTheme.typography.bodyMedium, color = AniColors.soft)
                Text(si.url, style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            }
        }
        PrimaryButton(stringResource(R.string.common_close), Modifier.firstFocus(true)) { repo.stopSignIn() }
    }
}

@Composable
private fun PlexCodeDialog(code: String, onClose: () -> Unit) {
    DialogBox(onClose) {
        Text(stringResource(R.string.plex_code_title), style = MaterialTheme.typography.titleLarge, color = AniColors.text)
        Text("plex.tv/link", style = MaterialTheme.typography.titleMedium, color = AniColors.acc)
        Text(code, style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold, color = AniColors.text)
        Text(stringResource(R.string.plex_code_note), style = MaterialTheme.typography.bodyMedium, color = AniColors.soft)
        QuietButton(stringResource(R.string.common_cancel), Modifier.firstFocus(true)) { onClose() }
    }
}

/**
 * The tracking box on the show page: one card per signed-in list (status, episodes, score), changed by hand here.
 * Only for a show whose MyAnimeList match is sure (else the entry could be the wrong one).
 */
@Composable
fun TrackingBox(show: Show, progress: Map<String, LocalProgress>, repo: ListsRepo, modifier: Modifier = Modifier) {
    val st by repo.state.collectAsState()
    if (st.accounts.isEmpty() || show.malId == null) return
    val sure = show.certain || show.manual || show.review == "approved"
    var cards by remember(show.id) { mutableStateOf<List<TrackCard>?>(null) }
    var reload by remember(show.id) { mutableIntStateOf(0) }
    var note by remember(show.id) { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    LaunchedEffect(show.id, reload, st.accounts.keys) { if (sure) cards = repo.track(show) }
    val here = show.episodes.filter { progress[it.key]?.watched == true }
        .mapNotNull { e -> e.number?.takeIf { it == Math.floor(it) && it > 0 }?.toInt() }.maxOrNull() ?: 0
    Box(modifier) {
        Card {
            Kicker(stringResource(R.string.track_kicker))
            if (!sure) {
                Gap(6)
                Text(stringResource(R.string.track_unsure), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
                return@Card
            }
            val list = cards
            if (list == null) {
                Gap(8)
                CircularProgressIndicator(Modifier.size(18.dp), color = AniColors.acc, strokeWidth = 2.dp)
                return@Card
            }
            fun send(c: TrackCard, change: Change) {
                scope.launch {
                    note = repo.edit(c.src, show, c.entry, change).orEmpty()
                    reload++
                }
            }
            for (c in list) {
                Gap(10)
                Text(c.name, style = MaterialTheme.typography.titleSmall, color = AniColors.text)
                if (c.error.isNotEmpty()) {
                    Text(c.error, style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
                    continue
                }
                val e = c.entry
                if (e == null) {
                    Text(stringResource(R.string.track_not_on_list), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                    Gap(6)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        QuietButton(stringResource(R.string.track_add_plan)) { send(c, Change(status = "plan_to_watch")) }
                        QuietButton(stringResource(R.string.track_add_watching)) { send(c, Change(status = Rules.WATCHING, progress = here)) }
                    }
                    continue
                }
                val total = c.total ?: e.episodes
                Text(
                    if (total != null) stringResource(R.string.track_progress_of, e.progress, total) else stringResource(R.string.track_progress, e.progress),
                    style = MaterialTheme.typography.bodyMedium, color = AniColors.soft,
                )
                if (here > e.progress) Text(stringResource(R.string.track_behind, here - e.progress), style = MaterialTheme.typography.bodySmall, color = AniColors.acc)
                Gap(6)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (status in Rules.STATUSES) {
                        FilterChip(
                            selected = e.status == status, onClick = { if (e.status != status) send(c, Change(status = status)) },
                            modifier = Modifier.focusRing(8.dp), label = { Text(statusName(status), maxLines = 1) },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = AniColors.s1, labelColor = AniColors.soft,
                                selectedContainerColor = AniColors.acc.copy(alpha = 0.16f), selectedLabelColor = AniColors.acc,
                            ),
                        )
                    }
                }
                Gap(6)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    QuietButton("−", enabled = e.progress > 0) { send(c, Change(progress = e.progress - 1)) }
                    QuietButton("+", enabled = total == null || e.progress < total) { send(c, Change(progress = e.progress + 1)) }
                    if (here != e.progress && here > 0) QuietButton(stringResource(R.string.track_set_to, here)) { send(c, Change(progress = here)) }
                }
                Gap(6)
                val step = if (c.src == "anilist") 10 else 1
                val max = if (c.src == "anilist") 100 else 10
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (e.score > 0) stringResource(R.string.track_score, e.score, max) else stringResource(R.string.track_no_score),
                        style = MaterialTheme.typography.bodyMedium, color = AniColors.soft,
                    )
                    QuietButton("−", enabled = e.score > 0) { send(c, Change(score = (e.score - step).coerceAtLeast(0))) }
                    QuietButton("+", enabled = e.score < max) { send(c, Change(score = (e.score + step).coerceAtMost(max))) }
                }
            }
            if (note.isNotEmpty()) {
                Gap(8)
                Text(note, style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
            }
        }
    }
}

@Composable
private fun statusName(status: String): String = stringResource(
    when (status) {
        "watching" -> R.string.track_st_watching
        "completed" -> R.string.track_st_completed
        "on_hold" -> R.string.track_st_on_hold
        "dropped" -> R.string.track_st_dropped
        else -> R.string.track_st_plan
    },
)
