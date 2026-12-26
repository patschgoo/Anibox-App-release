package io.github.patschgoo.anibox.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.data.OldSync
import io.github.patschgoo.anibox.data.OwnSync
import io.github.patschgoo.anibox.debug.CleanReset
import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.graph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings → Reset to clean install (0.45.0, map I44): a warning you accept, then AniBox starts like just installed.
 * 0.53.0 (clean uninstall): also the step before uninstalling, since it removes what Android wouldn't: it can tell the
 * linked devices to forget this one (ticked), and remove a Sync folder that Change… moved to a drive (unticked).
 * 0.54.0 (map I54): any Sync folder outside this device's own storage: its own entries or, when no other device used a
 * copy lately, the whole folder (each unticked, every file listed first), and the to-do buttons (Plex, MyAnimeList,
 * AniList pages where the access is taken back).
 */
@Composable
fun CleanResetCard() {
    var asking by rememberSaveable { mutableStateOf(false) }
    Card {
        Kicker(stringResource(R.string.reset_kicker), color = AniColors.orange)
        Gap(6)
        Text(stringResource(R.string.reset_note), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
        Gap(8)
        QuietButton(stringResource(R.string.reset_button)) { asking = true }
    }
    if (asking) CleanResetDialog { asking = false }
}

@Composable
private fun CleanResetDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext
    val graph = context.graph
    val scope = rememberCoroutineScope()
    var understood by rememberSaveable { mutableStateOf(false) }
    var keep by rememberSaveable { mutableStateOf(false) }
    // 0.53.0: linked with others: tell them (ticked); a device that keeps the keys hands that over first
    val linkState by graph.linkRepo.state.collectAsState()
    val linked = linkState.linked && linkState.members.isNotEmpty()
    val keeperMe = linkState.keeperMe
    var tell by rememberSaveable { mutableStateOf(true) }
    // 0.54.0 (map I54, point 1): the Sync folder in use outside this device's own storage (a drive, or a share an older
    // install still uses): this device's entries and, when no other device used a copy lately, the whole folder; each
    // only with its own tick, every file listed before the final yes
    var old by remember { mutableStateOf<OldView?>(null) }
    LaunchedEffect(Unit) { old = withContext(Dispatchers.IO) { readOld(app, graph) } }
    var removeOwn by rememberSaveable { mutableStateOf(false) }
    var removeWhole by rememberSaveable { mutableStateOf(false) }
    // 0.54.0 (point 6): the services AniBox was signed in to, for the to-do buttons
    val lists by graph.lists.state.collectAsState()
    var busy by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(R.string.reset_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.reset_gone), style = MaterialTheme.typography.bodyMedium)
                Gap(8)
                Text(stringResource(R.string.reset_stays), style = MaterialTheme.typography.bodyMedium)
                Gap(8)
                Text(stringResource(R.string.reset_no_undo), style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
                Gap(8)
                if (linked) {
                    if (keeperMe) Text(stringResource(R.string.leave_keeper_me), style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
                    else {
                        TickRow(stringResource(R.string.reset_tell), tell, !busy) { tell = it }
                        Text(stringResource(R.string.leave_tell_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                    }
                    Gap(6)
                }
                OldSyncPart(old, removeOwn, removeWhole, !busy, { removeOwn = it; if (it) removeWhole = false }, { removeWhole = it; if (it) removeOwn = false })
                TickRow(stringResource(R.string.reset_keep_downloads), keep, !busy) { keep = it }
                TickRow(stringResource(R.string.reset_understand), understood, !busy) { understood = it }
                TodoButtons(lists.plex.signedIn, "mal" in lists.accounts, "anilist" in lists.accounts)
                if (busy) {
                    Gap(6)
                    Text(stringResource(R.string.reset_working), style = MaterialTheme.typography.bodySmall, color = AniColors.acc)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = understood && !busy, modifier = Modifier.focusRing(20.dp), onClick = {
                busy = true
                scope.launch(Dispatchers.IO) {
                    // before the wipe: the other devices and the Sync folder outside (the wipe only reaches AniBox's own storage)
                    if (linked && tell && !keeperMe) runCatching { graph.linkRepo.leave(true) }
                        .onFailure { DebugLog.w("reset", "The linked devices couldn't be told", it) }
                    val o = old
                    val place = o?.place
                    val plan = o?.plan
                    if (place != null && plan != null) {
                        if (removeWhole && plan.wholeAllowed) {
                            // this device's own entries first (sync-id.json keeps no entry naming it, should anything stay)
                            runCatching { OldSync.removeOwn(place, plan) }
                            val left = runCatching { OldSync.removeWhole(place, plan) }.getOrDefault(-1)
                            DebugLog.i("reset", "The old Sync folder was removed (${if (left == 0) "nothing left" else "$left entries stayed"})")
                        } else if (removeOwn && plan.own.isNotEmpty()) {
                            val (done, failed) = runCatching { OldSync.removeOwn(place, plan) }.getOrDefault(emptyList<String>() to plan.own.map { it.path })
                            DebugLog.i("reset", "This device's entries in the old Sync folder: ${done.size} removed, ${failed.size} not")
                        }
                    }
                    CleanReset.request(app, keep)
                }
            }) {
                Text(stringResource(R.string.reset_yes), color = if (understood && !busy) AniColors.red else AniColors.soft)
            }
        },
        // review UX-014: the remote starts on Cancel, the safe button
        dismissButton = { TextButton(enabled = !busy, modifier = Modifier.firstFocus(LocalTv.current).focusRing(20.dp), onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

/** 0.54.0: the Sync folder outside this device's own storage, as Reset found it (null place: unreachable; outside false: none). */
private class OldView(val outside: Boolean, val display: String = "", val place: OldSync.Place? = null, val plan: OldSync.Plan? = null, val error: String = "")

private fun readOld(app: android.content.Context, graph: io.github.patschgoo.anibox.AppGraph): OldView {
    val t = graph.settings.target
    return try {
        val pp = graph.sync.outsidePlace { OwnSync.insideAppStorage(app, it) } ?: return OldView(false)
        val plan = OldSync.plan(pp.second, graph.sync.journalName, graph.home.deviceName(), System.currentTimeMillis() / 1000)
        OldView(true, pp.first, pp.second, plan)
    } catch (e: Exception) {
        DebugLog.w("reset", "The Sync folder outside couldn't be read", e)
        OldView(true, t?.display.orEmpty(), error = e.message ?: e.javaClass.simpleName)
    }
}

@Composable
private fun OldSyncPart(old: OldView?, own: Boolean, whole: Boolean, enabled: Boolean, onOwn: (Boolean) -> Unit, onWhole: (Boolean) -> Unit) {
    if (old == null) {
        Text(stringResource(R.string.reset_old_reading), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        Gap(6)
        return
    }
    if (!old.outside) return
    Text(stringResource(R.string.reset_old_sync, old.display), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
    val plan = old.plan
    if (plan == null) {
        Text(stringResource(R.string.reset_old_unreadable, old.error), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        Gap(6)
        return
    }
    if (plan.own.isNotEmpty()) TickRow(stringResource(R.string.reset_old_entries, old.display), own, enabled, onOwn)
    else Text(stringResource(R.string.reset_old_none), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
    if (own && plan.own.isNotEmpty()) FileList(plan.own.map { if (it.kind == "sync-id") "sync-id" to it.path else "" to it.path })
    if (plan.wholeAllowed) {
        TickRow(stringResource(R.string.reset_old_whole, old.display, plan.whole.size), whole, enabled, onWhole)
        if (whole) FileList(plan.whole.map { "" to it })
    } else if (plan.blockers.isNotEmpty()) {
        Text(stringResource(R.string.reset_old_blocked, plan.blockers.joinToString(", ")), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
    }
    Gap(6)
}

/** The exact files before the final yes: up to 150 by name, the rest counted per folder. */
@Composable
private fun FileList(items: List<Pair<String, String>>) {
    Text(stringResource(R.string.reset_old_files), style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
    val shown = items.take(150)
    for ((kind, path) in shown) {
        Text(if (kind == "sync-id") stringResource(R.string.reset_old_edit, path) else path,
            style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
    }
    items.drop(150).groupBy { it.second.substringBeforeLast('/', "") }.forEach { (dir, rest) ->
        Text(stringResource(R.string.reset_old_more, rest.size, dir.ifEmpty { "/" }), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
    }
}

/**
 * 0.54.0 (point 6): the web pages where the access AniBox was given is taken back (only the services it was signed in
 * to). They only open the page; nothing in the accounts is changed from here.
 */
@Composable
private fun TodoButtons(plex: Boolean, mal: Boolean, anilist: Boolean) {
    if (!plex && !mal && !anilist) return
    val context = LocalContext.current
    fun open(url: String) {
        runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { DebugLog.w("reset", "No browser for $url", it) }
    }
    Gap(8)
    Text(stringResource(R.string.todo_title), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
    Text(stringResource(R.string.todo_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
    if (plex) QuietButton(stringResource(R.string.todo_plex), Modifier.focusRing()) { open(TodoLinks.PLEX) }
    if (mal) QuietButton(stringResource(R.string.todo_mal), Modifier.focusRing()) { open(TodoLinks.MAL) }
    if (anilist) QuietButton(stringResource(R.string.todo_anilist), Modifier.focusRing()) { open(TodoLinks.ANILIST) }
}

/** 0.54.0: where the access is taken back (the same pages as the PC's Uninstall and Reset to-do list). */
object TodoLinks {
    /** Plex Web → Settings → Authorized Devices. */
    const val PLEX = "https://app.plex.tv/desktop/#!/settings/devices/all"
    /** MyAnimeList → Account Settings (its API / apps part lists the apps you allowed). */
    const val MAL = "https://myanimelist.net/apiconfig"
    /** AniList → Settings → Apps. */
    const val ANILIST = "https://anilist.co/settings/apps"
}

@Composable
internal fun TickRow(text: String, on: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing(8.dp, inset = true)
            .toggleable(value = on, enabled = enabled, role = Role.Checkbox, onValueChange = onChange).padding(end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = on, onCheckedChange = null, enabled = enabled)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

/** A plain "are you sure?" before something that can't be taken back (0.45.0: downloads, shared folders, sign-outs, keys). */
@Composable
fun AskFirstDialog(title: String, text: String, yes: String, onYes: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(modifier = Modifier.focusRing(20.dp), onClick = { onDismiss(); onYes() }) { Text(yes, color = AniColors.red) } },
        dismissButton = { TextButton(modifier = Modifier.firstFocus(LocalTv.current).focusRing(20.dp), onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } }, // review UX-014
    )
}

/** A [QuietButton] that asks with [AskFirstDialog] before [onYes]. */
@Composable
fun AskFirstButton(label: String, title: String, text: String, yes: String = label, onYes: () -> Unit) {
    var asking by rememberSaveable { mutableStateOf(false) }
    QuietButton(label) { asking = true }
    if (asking) AskFirstDialog(title, text, yes, onYes) { asking = false }
}
