package io.github.patschgoo.anibox.ui

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.RadioButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.data.GuestEpisode
import io.github.patschgoo.anibox.data.GuestOut
import io.github.patschgoo.anibox.data.GuestRepo
import io.github.patschgoo.anibox.data.GuestShelf
import io.github.patschgoo.anibox.data.GuestShow
import io.github.patschgoo.anibox.net.link.LinkRemote
import io.github.patschgoo.anibox.player.GuestPlayerActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings → Devices and link → Share with friends (0.59.0, map I57; PC guest.js): share this device with ONE friend's
 * device (only the libraries ticked, a code for 10 minutes, Accept once it joined; Change, Remove), and what friends
 * share with this device (type their code, Open, Remove). Phone and TV alike.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GuestSettings(repo: GuestRepo) {
    val st by repo.state.collectAsState()
    val tv = LocalTv.current
    val context = LocalContext.current
    var picking by remember { mutableStateOf<List<String>?>(null) }
    var changing by remember { mutableStateOf<GuestOut?>(null) }
    var removing by remember { mutableStateOf<GuestOut?>(null) }
    var forgetting by remember { mutableStateOf<Pair<String, String>?>(null) }
    var opening by remember { mutableStateOf<String?>(null) }
    var typed by remember { mutableStateOf("") }
    var scanning by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf("") }
    val busy = st.code.isNotEmpty() || st.joining == "looking" || st.out.any { it.state == "asked" }
    LaunchedEffect(busy) {
        while (true) {
            withContext(Dispatchers.IO) { repo.wake(); repo.publish() }
            delay(if (busy) 3_000 else 20_000)
        }
    }
    Card {
        Kicker(stringResource(R.string.guest_kicker))
        Gap(6)
        Text(stringResource(R.string.guest_out_title), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
        Text(stringResource(R.string.guest_out_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        // 0.60.0 (review B3): shares follow the AniBox Link switch
        if (st.linkOff) Text(stringResource(R.string.guest_link_off), style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
        Gap(6)
        val pick = picking
        when {
            st.code.isNotEmpty() -> {
                Text(stringResource(R.string.guest_code_note, maxOf(1, (st.left + 59) / 60), st.inviteLibs.joinToString(", ")),
                    style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
                Gap(6)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Box(Modifier.background(Color.White).padding(8.dp)) { QrImage(LinkRemote.normalize(st.code), Modifier.size(tvOr(150, 120))) }
                    Text(st.code, style = MaterialTheme.typography.headlineSmall, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = AniColors.acc)
                }
                Gap(6)
                QuietButton(stringResource(R.string.guest_stop), Modifier.focusRing()) { repo.stopInvite() }
            }
            pick != null -> {
                Text(stringResource(R.string.guest_pick), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
                val ticked = remember { mutableStateListOf<String>().apply { addAll(pick) } }
                LibTicks(st.libraries, ticked)
                // risk check R8 (0.77.0): an end date from the start (30 days unless picked otherwise) and a word on the law
                var newDays by remember { mutableIntStateOf(GuestRepo.Share.DEFAULT_DAYS) }
                Text(stringResource(R.string.guest_ends_title), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for ((d, label) in listOf(0 to stringResource(R.string.guest_ends_none), 7 to stringResource(R.string.guest_ends_days, 7),
                        30 to stringResource(R.string.guest_ends_days, 30), 90 to stringResource(R.string.guest_ends_days, 90))) {
                        Row(
                            Modifier.heightIn(min = 48.dp).focusRing(8.dp, inset = true)
                                .selectable(selected = newDays == d, role = Role.RadioButton, onClick = { newDays = d }).padding(end = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = newDays == d, onClick = null)
                            Text(label, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                Text(stringResource(R.string.guest_own_media), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                if (problem.isNotEmpty()) Text(problem, style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
                val errLibs = stringResource(R.string.guest_err_libs)
                val errFull = stringResource(R.string.guest_err_full)
                val errStart = stringResource(R.string.guest_err_start)
                val errLink = stringResource(R.string.guest_link_off)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton(stringResource(R.string.guest_make), Modifier.focusRing()) {
                        val libs = ticked.toList()
                        val d = newDays
                        problem = ""
                        scopeLaunch(repo) {
                            when (repo.invite(libs, d)) {
                                null -> { picking = null }
                                "libs" -> problem = errLibs
                                "full" -> problem = errFull
                                "link" -> problem = errLink
                                else -> problem = errStart
                            }
                        }
                    }
                    QuietButton(stringResource(R.string.link_cancel), Modifier.focusRing()) { picking = null; problem = "" }
                }
            }
            else -> {
                if (st.joined.isNotEmpty()) Text(stringResource(R.string.guest_joined, st.joined), style = MaterialTheme.typography.bodySmall, color = AniColors.green)
                if (st.syncReady) QuietButton(stringResource(R.string.guest_share), Modifier.focusRing()) { picking = st.libraries.take(1) }
                else Text(stringResource(R.string.guest_no_sync), style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
            }
        }
        Gap(10)
        Text(stringResource(R.string.guest_out_list), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
        if (st.out.isEmpty()) Text(stringResource(R.string.guest_none), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        for (x in st.out) {
            Gap(6)
            val state = when {
                x.state == "asked" -> stringResource(R.string.guest_wants)
                x.ended -> stringResource(R.string.guest_ended)
                x.connected -> stringResource(R.string.guest_reachable)
                else -> stringResource(R.string.guest_not_reached)
            }
            Text("${x.name} · $state", style = MaterialTheme.typography.bodyMedium, color = if (x.state == "asked" || x.ended) AniColors.orange else AniColors.text)
            Text(stringResource(R.string.guest_sees, x.libs.joinToString(", ")), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            // 0.60.0 (D10): when their device was last connected, and the end date
            if (x.state != "asked") {
                val fmt = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM)
                val seen = when {
                    x.connected -> stringResource(R.string.guest_seen_now)
                    x.lastSeen > 0 -> stringResource(R.string.guest_seen_at, fmt.format(java.util.Date(x.lastSeen * 1000)))
                    else -> stringResource(R.string.guest_seen_never)
                }
                val ends = when {
                    x.ends <= 0 -> stringResource(R.string.guest_ends_never)
                    x.ended -> stringResource(R.string.guest_ended_on, fmt.format(java.util.Date(x.ends * 1000)))
                    else -> stringResource(R.string.guest_ends_on, fmt.format(java.util.Date(x.ends * 1000)))
                }
                Text("$seen · $ends", style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (x.state == "asked") {
                    PrimaryButton(stringResource(R.string.guest_accept), Modifier.focusRing()) { scopeLaunch(repo) { repo.answer(x.id, true) } }
                    QuietButton(stringResource(R.string.guest_decline), Modifier.focusRing()) { scopeLaunch(repo) { repo.answer(x.id, false) } }
                } else {
                    QuietButton(stringResource(R.string.guest_change), Modifier.focusRing()) { changing = x }
                    QuietButton(stringResource(R.string.guest_remove), Modifier.focusRing()) { removing = x }
                }
            }
        }

        Gap(14)
        Text(stringResource(R.string.guest_in_title), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
        val looking = st.joining == "looking"
        Field(typed, { typed = it.take(20) }, stringResource(R.string.guest_code_field), "ABCD EFGH JKMN", last = true, enabled = !looking)
        Gap(4)
        val camera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) scanning = true }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (looking) QuietButton(stringResource(R.string.guest_stop), Modifier.focusRing()) { repo.cancelJoin() }
            else {
                PrimaryButton(stringResource(R.string.guest_join), Modifier.focusRing()) { val t = typed; typed = ""; repo.join(t) }
                if (!tv) QuietButton(stringResource(R.string.guest_scan), Modifier.focusRing()) {
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) scanning = true
                    else camera.launch(Manifest.permission.CAMERA)
                }
            }
        }
        val msg = when (st.joining) {
            "looking" -> stringResource(R.string.guest_looking)
            "ok" -> stringResource(R.string.guest_join_ok, st.joiningName.ifEmpty { "?" })
            "notfound" -> stringResource(R.string.guest_join_notfound)
            "unreachable" -> stringResource(R.string.guest_join_unreachable)
            "cancelled" -> stringResource(R.string.guest_join_cancelled)
            "code" -> stringResource(R.string.guest_join_code)
            "link" -> stringResource(R.string.guest_link_off)
            else -> ""
        }
        if (msg.isNotEmpty()) Text(msg, style = MaterialTheme.typography.bodySmall,
            color = when (st.joining) { "ok" -> AniColors.green; "looking" -> AniColors.muted; else -> AniColors.orange })
        for (x in st.inn) {
            Gap(6)
            val state = when {
                !x.accepted && !x.fetched -> stringResource(R.string.guest_waiting_accept)
                x.connected -> stringResource(R.string.guest_reachable)
                else -> stringResource(R.string.guest_not_reached)
            }
            Text("${x.name} · $state", style = MaterialTheme.typography.bodyMedium, color = AniColors.text)
            Text(if (x.fetched) context.resources.getQuantityString(R.plurals.guest_shows, x.shows, x.shows) else stringResource(R.string.guest_nothing_yet),
                style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton(stringResource(R.string.guest_open), Modifier.focusRing(), enabled = x.accepted || x.fetched) { opening = x.id }
                QuietButton(stringResource(R.string.guest_remove), Modifier.focusRing()) { forgetting = x.id to x.name }
            }
        }
    }

    changing?.let { x ->
        val ticked = remember(x.id) { mutableStateListOf<String>().apply { addAll(x.libs) } }
        // 0.60.0 (D10): -1 = keep the end date; 0 = no end; else days from today (Change can extend an ended share)
        var days by remember(x.id) { mutableIntStateOf(if (x.ended) 0 else -1) }
        AlertDialog(
            onDismissRequest = { changing = null },
            title = { Text(stringResource(R.string.guest_change_title, x.name)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    LibTicks(st.libraries, ticked)
                    Gap(8)
                    Text(stringResource(R.string.guest_ends_title), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
                    val labels = listOf(-1 to stringResource(R.string.guest_ends_keep), 0 to stringResource(R.string.guest_ends_none),
                        7 to stringResource(R.string.guest_ends_days, 7), 30 to stringResource(R.string.guest_ends_days, 30),
                        90 to stringResource(R.string.guest_ends_days, 90))
                    for ((d, label) in labels) {
                        if (d == -1 && x.ended) continue
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing(8.dp, inset = true)
                                .selectable(selected = days == d, role = Role.RadioButton, onClick = { days = d }).padding(end = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = days == d, onClick = null)
                            Text(label, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton({ val libs = ticked.toList(); val d = days; changing = null; scopeLaunch(repo) { repo.change(x.id, libs, d) } }, Modifier.focusRing(),
                    enabled = ticked.isNotEmpty()) { Text(stringResource(R.string.guest_save)) }
            },
            dismissButton = { TextButton({ changing = null }, Modifier.firstFocus(true)) { Text(stringResource(R.string.link_cancel)) } },
        )
    }
    removing?.let { x ->
        AskFirstDialog(stringResource(R.string.guest_remove), stringResource(R.string.guest_remove_text, x.name), stringResource(R.string.guest_remove),
            onYes = { scopeLaunch(repo) { repo.remove(x.id) } }, onDismiss = { removing = null })
    }
    forgetting?.let { (id, name) ->
        AskFirstDialog(stringResource(R.string.guest_remove), stringResource(R.string.guest_forget_text, name), stringResource(R.string.guest_remove),
            onYes = { scopeLaunch(repo) { repo.forget(id) } }, onDismiss = { forgetting = null })
    }
    opening?.let { id -> GuestShelfDialog(repo, id) { opening = null } }
    if (scanning) {
        Dialog(onDismissRequest = { scanning = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Column(Modifier.fillMaxSize().background(AniColors.bg).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.guest_scan_note), style = MaterialTheme.typography.bodyMedium, color = AniColors.soft)
                QrScanner(Modifier.fillMaxWidth().aspectRatio(1f)) { text ->
                    val code = LinkRemote.normalize(text)
                    if (code.isEmpty()) false else { scanning = false; repo.join(code); true }
                }
                QuietButton(stringResource(R.string.link_cancel), Modifier.focusRing()) { scanning = false }
            }
        }
    }
}

/** Runs a repo call off the main thread (they read and write the Keystore-sealed list). */
private fun scopeLaunch(repo: GuestRepo, block: suspend () -> Unit) {
    kotlinx.coroutines.CoroutineScope(Dispatchers.Main).launch { withContext(Dispatchers.IO) { block() } }
}

@Composable
private fun LibTicks(all: List<String>, ticked: MutableList<String>) {
    if (all.isEmpty()) { Text(stringResource(R.string.guest_no_libs), style = MaterialTheme.typography.bodySmall, color = AniColors.muted); return }
    for (l in all) {
        val on = l in ticked
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing(8.dp, inset = true)
                .toggleable(value = on, role = Role.Checkbox, onValueChange = { v -> if (v) ticked.add(l) else ticked.remove(l) }).padding(end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = on, onCheckedChange = null)
            Text(l, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** A friend's shared shows: posters by library, then a show's episodes with Play. */
@Composable
fun GuestShelfDialog(repo: GuestRepo, sid: String, onClose: () -> Unit) {
    val tv = LocalTv.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var shelf by remember { mutableStateOf<GuestShelf?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var showId by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(reload) {
        shelf = withContext(Dispatchers.IO) { repo.shelf(sid) }
        loaded = true
    }
    val notReached = stringResource(R.string.guest_play_unreached)
    fun play(show: GuestShow, e: GuestEpisode) {
        scope.launch {
            val u = withContext(Dispatchers.IO) { repo.urls(sid, e) }
            if (u == null) { Toast.makeText(context, notReached, Toast.LENGTH_LONG).show(); return@launch }
            val start = if (e.watched) 0.0 else e.position
            context.startActivity(GuestPlayerActivity.intent(context, e.key, u.first, u.second, "${show.title} · ${e.label}", start, e.duration))
            delay(4_000)
            reload++ // the marks this device saved show up when you come back
        }
    }
    Dialog(onDismissRequest = { if (showId != null) showId = null else onClose() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        CompositionLocalProvider(LocalPosters provides PosterLoader { name ->
            // named "guest:<id>/<poster>" so they never mix with this device's own posters of the same name
            val file = withContext(Dispatchers.IO) { repo.posterFile(sid, name.removePrefix("guest:$sid/")) }
            PosterMemory.decode(name, file)
        }) {
            Column(Modifier.fillMaxSize().background(AniColors.bg).padding(horizontal = if (tv) 48.dp else 16.dp, vertical = 20.dp)) {
                val s = shelf
                Text(stringResource(R.string.guest_shared_by, s?.name.orEmpty()), style = MaterialTheme.typography.headlineSmall, color = AniColors.text)
                if (s != null && !s.reached) Text(stringResource(if (s.waiting) R.string.guest_shelf_waiting else R.string.guest_shelf_off, s.name),
                    style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
                Gap(8)
                val open = s?.shows?.firstOrNull { it.id == showId }
                when {
                    !loaded -> CircularProgressIndicator(Modifier.size(22.dp), color = AniColors.acc, strokeWidth = 2.dp)
                    s == null -> Text(stringResource(R.string.guest_shelf_gone), color = AniColors.muted)
                    open != null -> {
                        QuietButton(stringResource(R.string.guest_all_shows), Modifier.focusRing()) { showId = null }
                        Gap(6)
                        Text(open.title, style = MaterialTheme.typography.titleLarge, color = AniColors.text)
                        if (open.description.isNotEmpty()) Text(open.description, style = MaterialTheme.typography.bodySmall, color = AniColors.muted,
                            maxLines = 4, overflow = TextOverflow.Ellipsis)
                        Gap(6)
                        LazyColumn(Modifier.weight(1f)) {
                            items(open.episodes, key = { it.key }) { e ->
                                val mark = if (e.watched) "✓ " else if (e.position > 30) "▸ " else ""
                                Row(Modifier.fillMaxWidth().focusRing(8.dp, inset = true).clickable { play(open, e) }.padding(vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(mark + e.label, style = MaterialTheme.typography.bodyMedium, color = if (e.watched) AniColors.muted else AniColors.text)
                                        if (e.title.isNotEmpty()) Text(e.title, style = MaterialTheme.typography.bodySmall, color = AniColors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Text(stringResource(R.string.guest_play), color = AniColors.acc, style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                    }
                    s.shows.isEmpty() -> Text(stringResource(R.string.guest_shelf_empty), color = AniColors.muted)
                    else -> {
                        val byLib = s.shows.groupBy { it.library }
                        LazyVerticalGrid(GridCells.Adaptive(if (tv) 150.dp else 110.dp), Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            for ((lib, shows) in byLib) {
                                item(span = { GridItemSpan(maxLineSpan) }) { Text(lib, style = MaterialTheme.typography.titleSmall, color = AniColors.acc) }
                                items(shows, key = { it.id }) { sh ->
                                    Column(Modifier.focusRing(12.dp).clickable { showId = sh.id }) {
                                        Poster(if (sh.poster.isEmpty()) "" else "guest:$sid/${sh.poster}", sh.title, Modifier.fillMaxWidth().aspectRatio(2f / 3f))
                                        Text(sh.title, style = MaterialTheme.typography.labelMedium, color = AniColors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        Text(listOf(sh.year, context.resources.getQuantityString(R.plurals.guest_episodes, sh.episodes.size, sh.episodes.size))
                                            .filter { it.isNotEmpty() }.joinToString(" · "), style = MaterialTheme.typography.labelSmall, color = AniColors.muted)
                                    }
                                }
                            }
                        }
                    }
                }
                Gap(8)
                QuietButton(stringResource(R.string.ask_close), Modifier.focusRing().width(160.dp)) { onClose() }
            }
        }
    }
}
