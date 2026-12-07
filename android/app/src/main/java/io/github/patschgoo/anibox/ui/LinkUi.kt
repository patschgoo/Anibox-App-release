package io.github.patschgoo.anibox.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.data.LinkRepo
import io.github.patschgoo.anibox.net.link.LinkNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings → AniBox Link (0.40.0, map I42): your AniBox devices reach each other from anywhere, nobody else. Linking
 * (QR code or the 6-digit code) hands over the key; here are the switches, the linked devices and Remove.
 */
@Composable
fun AniBoxLinkCard(link: LinkRepo, plexGone: (List<String>) -> Set<String> = { emptySet() }) {
    val st by link.state.collectAsState()
    var gone by remember { mutableStateOf(emptySet<String>()) } // 0.55.0: linked through Plex, no longer listed there
    val scope = rememberCoroutineScope() // outlives the Remove dialog (the removal runs on after it closes)
    var removing by remember { mutableStateOf<LinkNode.Member?>(null) }
    var oldSelf by remember { mutableStateOf<LinkNode.Member?>(null) }
    var result by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        while (true) {
            withContext(Dispatchers.IO) { link.refreshState(); gone = plexGone(link.state.value.members.map { it.id }) }
            delay(15_000)
        }
    }
    Card {
        Kicker(stringResource(R.string.settings_linked_kicker))
        Gap(6)
        SwitchRow(stringResource(R.string.link_switch), stringResource(R.string.link_note), st.on) { link.on = it }
        // 0.66.0 (user, 2026-12-06): devices that left the link (also when this one left): greyed out, Hide / Show again
        val goneList by link.gone.collectAsState()
        for ((name, count, hidden) in goneList) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(if (hidden) R.string.link_gone_hidden else R.string.link_gone_shows, name, count),
                    Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                TextButton({ link.setHiddenGone(name, !hidden) }, Modifier.focusRing()) {
                    Text(stringResource(if (hidden) R.string.link_gone_show else R.string.link_gone_hide))
                }
            }
        }
        if (!st.on) return@Card
        Gap(6)
        if (!st.linked) {
            Text(stringResource(R.string.link_not_yet), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            Gap(6)
            QuietButton(stringResource(R.string.link_start_here)) { link.startHere() }
            return@Card
        }
        val line = when {
            st.error.isNotEmpty() -> stringResource(R.string.link_error, st.error)
            !st.running -> stringResource(R.string.link_paused)
            st.public.isNotEmpty() -> stringResource(R.string.link_running_at, st.port, st.public)
            else -> stringResource(R.string.link_running_port, st.port)
        }
        Text(line, style = MaterialTheme.typography.bodySmall, color = if (st.error.isNotEmpty()) AniColors.soft else AniColors.muted)
        if (st.running && st.meetingPoint) {
            Text(
                if (st.meetingOk) stringResource(R.string.link_meeting_ok)
                else stringResource(R.string.link_meeting_bad, st.meetingError.ifEmpty { "…" }),
                style = MaterialTheme.typography.bodySmall, color = AniColors.muted,
            )
        }
        st.router?.let { r ->
            Text(
                when (r.state) {
                    "open" -> stringResource(R.string.link_router_open, r.outside.ifEmpty { "?" })
                    "refused" -> stringResource(R.string.link_router_refused)
                    "double" -> stringResource(R.string.link_router_double, r.outside)
                    "taken" -> stringResource(R.string.link_router_taken)
                    else -> stringResource(R.string.link_router_none)
                },
                style = MaterialTheme.typography.bodySmall, color = if (r.open) AniColors.muted else AniColors.soft,
            )
        }
        Gap(8)
        Text(stringResource(R.string.link_devices), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
        if (st.members.isEmpty()) Text(stringResource(R.string.link_no_devices), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        // 0.52.0 (point 7): an offline entry with the same name and kind as a connected one is probably its old self
        // 0.53.0: also the old entries flagged after a link that Always accept took by itself (even before it connects)
        val flagged by link.flagged.collectAsState()
        val twins = remember(st.members, flagged) {
            io.github.patschgoo.anibox.net.link.OldSelf.twins(st.members).keys + flagged.keys.filter { id -> st.members.any { it.id == id && !it.connected } }
        }
        flagged.filterKeys { it in twins }.values.distinct().forEach { name ->
            Text(stringResource(R.string.link_twin_auto, name), style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
        }
        // 0.66.0 (risk check R4): a much smaller library.json from a linked device waits for the user's answer
        val held by link.held.collectAsState()
        held?.let { h ->
            val heldScope = rememberCoroutineScope()
            Text(stringResource(R.string.link_held_library, h.peer.ifEmpty { "?" }, h.theirs, h.mine),
                style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
            Row {
                TextButton({ heldScope.launch { link.answerHeld(true) } }, Modifier.focusRing()) { Text(stringResource(R.string.link_held_take)) }
                TextButton({ heldScope.launch { link.answerHeld(false) } }, Modifier.focusRing()) { Text(stringResource(R.string.link_held_keep)) }
            }
        }
        // 0.54.0 (map I54, point 2): one quiet notice per device not seen for 30 days (hidden per device; never removed by itself)
        for (m in st.stale) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.link_stale_notice, m.name), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
                TextButton({ link.hideStale(m.id) }, Modifier.focusRing()) { Text(stringResource(R.string.link_stale_hide)) }
            }
        }
        for (m in st.members) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(m.name, style = MaterialTheme.typography.bodyMedium, color = AniColors.text, maxLines = 1)
                    Text(how(m), style = MaterialTheme.typography.bodySmall, color = if (m.connected) AniColors.acc else AniColors.muted)
                    AboutLines(m)
                }
                TextButton({ removing = m }, Modifier.focusRing()) { Text(stringResource(R.string.link_remove)) }
            }
            if (m.id in twins) {
                TextButton({ oldSelf = m }, Modifier.focusRing()) { Text(stringResource(R.string.link_old_self_btn, m.name)) }
            }
            if (m.id in gone) {
                TextButton({ removing = m }, Modifier.focusRing()) { Text(stringResource(R.string.plexlink_gone_row)) }
            }
            if (link.isStale(m)) {
                // asks first (the usual Remove dialog, or the remove ask to the key keeper)
                val since = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM)
                    .format(java.util.Date(maxOf(m.lastSeen, st.seenSince) * 1000))
                TextButton({ removing = m }, Modifier.focusRing()) { Text(stringResource(R.string.link_stale_row, since)) }
            }
        }
        if (result.isNotEmpty()) Text(result, style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
    }
    removing?.let { m ->
        RemoveDialog(m, link, scope, { removing = null }) { result = it }
    }
    oldSelf?.let { m ->
        RemoveDialog(m, link, scope, { oldSelf = null }, oldSelf = true) { result = it }
    }
}

/**
 * 0.52.0 (map I50): what a linked device holds: "Libraries: Anime (812 shows), Movies (40) +2 more · Sync folder: …",
 * "as of <time>" while it's off; an older AniBox that never said: "Update AniBox there to see its libraries."
 */
@Composable
private fun AboutLines(m: LinkNode.Member) {
    val a = m.about
    if (a == null) {
        Text(stringResource(R.string.link_about_old), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        return
    }
    val libs = if (a.libs.isEmpty() && a.more == 0) stringResource(R.string.link_about_no_libs) else {
        val parts = a.libs.mapIndexed { i, l ->
            if (i == 0) stringResource(R.string.link_about_first, l.name, l.shows) else stringResource(R.string.link_about_lib, l.name, l.shows)
        }
        stringResource(R.string.link_about_libs, parts.joinToString(", ")) + if (a.more > 0) " " + stringResource(R.string.link_about_more, a.more) else ""
    }
    val line = listOfNotNull(libs, a.sync.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.link_about_sync, it) }).joinToString(" · ")
    Text(line, style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
    if (!m.connected && a.t > 0) {
        val time = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(a.t * 1000))
        Text(stringResource(R.string.link_about_asof, time), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
    }
}

/**
 * Settings → Devices and link → Advanced (0.51.0): the key keeper, Max linked devices, the meeting point, relays, the
 * router port, keep on, Link from anywhere and Leave the link (before 0.51.0 all inside the AniBox Link card).
 */
@Composable
fun AniBoxLinkAdvanced(link: LinkRepo) {
    val st by link.state.collectAsState()
    val scope = rememberCoroutineScope()
    var leaving by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { while (true) { withContext(Dispatchers.IO) { link.refreshState() }; delay(15_000) } }
    if (!st.on) return
    Card {
        Kicker(stringResource(R.string.link_kicker))
        if (!st.linked) {
            if (result.isNotEmpty()) Text(result, style = MaterialTheme.typography.bodySmall, color = AniColors.soft) // 0.53.0: what Leave did
            LinkAnywhere(link)
            return@Card
        }
        Gap(6)
        if (result.isNotEmpty()) Text(result, style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
        // 0.60.0 (D1): the key keeper, Stop using a keeper and Max linked devices moved to the Advanced fold on the
        // Devices and link page (LinkGroupSettings); the network switches stay here
        SwitchRow(stringResource(R.string.link_meet), stringResource(R.string.link_meet_note), st.meetingPoint) { link.meetingPoint = it }
        SwitchRow(stringResource(R.string.link_relay), stringResource(R.string.link_relay_note), st.relay) { link.relay = it }
        SwitchRow(stringResource(R.string.link_port), stringResource(R.string.link_port_note), st.openPort) { link.openPort = it }
        SwitchRow(stringResource(R.string.link_keep), stringResource(R.string.link_keep_note), st.keepOn) { link.keepOn = it }
        LinkAnywhere(link)
        Gap(6)
        QuietButton(stringResource(R.string.link_leave)) { leaving = true }
    }
    if (leaving) {
        // 0.53.0: Leave tells the linked devices first (ticked); a device that keeps the keys hands that over first
        val context = androidx.compose.ui.platform.LocalContext.current
        val keeperMe = st.keeperMe
        val others = st.members.isNotEmpty()
        var tell by remember { mutableStateOf(!keeperMe) }
        var busy by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { if (!busy) leaving = false },
            title = { Text(stringResource(R.string.link_leave_title)) },
            text = {
                Column {
                    Text(stringResource(R.string.link_leave_text))
                    if (others) {
                        Gap(8)
                        if (keeperMe) Text(stringResource(R.string.leave_keeper_me), style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
                        else {
                            TickLine(stringResource(R.string.leave_tell), tell) { tell = it }
                            Text(stringResource(R.string.leave_tell_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                        }
                    }
                    if (busy) { Gap(6); Text(stringResource(R.string.leave_busy), style = MaterialTheme.typography.bodySmall, color = AniColors.acc) }
                }
            },
            confirmButton = {
                val plexNote = stringResource(R.string.plex_link_removed_note)
                TextButton({
                    busy = true
                    scope.launch {
                        val plexAny = withContext(Dispatchers.IO) { link.memberIds().any { link.linkedByPlex(it) } }
                        val r = withContext(Dispatchers.IO) { link.leave(tell && others && !keeperMe) }
                        // 0.60.0 (review A6): devices linked through Plex stay on its list until removed there
                        result = listOf(leaveText(context, r), if (plexAny) plexNote else "")
                            .filter { it.isNotEmpty() }.joinToString("\n")
                        busy = false
                        leaving = false
                    }
                }, enabled = !busy) { Text(stringResource(R.string.link_leave)) }
            },
            dismissButton = { TextButton({ leaving = false }, enabled = !busy) { Text(stringResource(R.string.link_cancel)) } },
        )
    }
}

/** A tick box with its text, the whole row tappable (also with a TV remote). */
@Composable
internal fun TickLine(text: String, on: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing(8.dp, inset = true)
            .toggleable(value = on, enabled = enabled, role = Role.Checkbox, onValueChange = onChange).padding(end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = on, onCheckedChange = null, enabled = enabled)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

/** 0.53.0: what Leave the link (or a reset that told the others) did, in words. Empty: nothing to say. */
fun leaveText(c: android.content.Context, r: LinkNode.Removed?): String = when {
    r == null -> ""
    r.error == "keeper_me" -> c.getString(R.string.leave_keeper_me)
    r.error == "keeper_off" -> c.getString(R.string.leave_keeper_off, r.keeper)
    r.error.isNotEmpty() -> c.getString(R.string.leave_not_told)
    r.viaKeeper -> c.getString(R.string.leave_via_keeper, r.keeper)
    r.reached.isEmpty() -> c.getString(R.string.leave_told_none)
    else -> c.getString(R.string.leave_told, r.reached.joinToString(", ")) +
        if (r.missed.isNotEmpty()) " " + c.getString(R.string.leave_missed, r.missed.joinToString(", ")) else ""
}

@Composable
private fun RemoveDialog(m: LinkNode.Member, link: LinkRepo, scope: kotlinx.coroutines.CoroutineScope, onClose: () -> Unit,
                         oldSelf: Boolean = false, onResult: (String) -> Unit) {
    val reachedText = stringResource(R.string.link_removed_all)
    val missedFmt = stringResource(R.string.link_removed_missed)
    val laterFmt = stringResource(R.string.link_removed_later)
    val keeperOffFmt = stringResource(R.string.link_keeper_off_remove)
    val keeperItselfFmt = stringResource(R.string.link_keeper_itself)
    val byKeeperFmt = stringResource(R.string.link_removed_by_keeper)
    val plexNote = stringResource(R.string.plex_link_removed_note)
    val lostNote = stringResource(R.string.link_removed_lost_note)
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (oldSelf) stringResource(R.string.link_old_self_title, m.name) else stringResource(R.string.link_remove_title, m.name)) },
        text = { Text(if (oldSelf) stringResource(R.string.link_old_self_text, m.name) else stringResource(R.string.link_remove_text)) },
        confirmButton = {
            TextButton({
                onClose()
                scope.launch {
                    val byPlex = link.linkedByPlex(m.id)
                    val r = withContext(Dispatchers.IO) { link.remove(listOf(m.id)) }
                    val note = (if (byPlex && r != null && r.error.isEmpty()) "\n" + plexNote else "") + // 0.60.0 (review A6)
                        (if (r != null && r.error.isEmpty()) "\n" + lostNote else "") // 0.66.0 (risk check R3)
                    onResult(when {
                        r == null -> ""
                        r.error == "keeper_off" -> keeperOffFmt.format(r.keeper)
                        r.error == "keeper_itself" -> keeperItselfFmt.format(r.keeper)
                        r.viaKeeper -> byKeeperFmt.format(r.keeper)
                        r.missed.isEmpty() -> reachedText
                        else -> listOfNotNull(
                            r.catchUp.takeIf { it.isNotEmpty() }?.let { laterFmt.format(it.joinToString(", ")) },
                            (r.missed - r.catchUp.toSet()).takeIf { it.isNotEmpty() }?.let { missedFmt.format(it.joinToString(", ")) },
                        ).joinToString("\n")
                    }.let { if (it.isEmpty()) it else it + note })
                }
            }) { Text(stringResource(R.string.link_remove)) }
        },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.link_cancel)) } },
    )
}

/**
 * Link from anywhere (0.47.0, map I46): off until pressed, then a 12-character code for 10 minutes (closed after one
 * device linked, or Stop); and the field for another device's code, which works on any network.
 */
@Composable
fun LinkAnywhere(link: LinkRepo) {
    val rs by link.remote.collectAsState()
    val st0 by link.state.collectAsState()
    var typed by remember { mutableStateOf("") }
    LaunchedEffect(rs.code.isNotEmpty(), rs.join) {
        while (rs.code.isNotEmpty() || rs.join == "looking") { link.refreshRemote(); delay(1000) }
    }
    Gap(10)
    Text(stringResource(R.string.anywhere_title), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
    when {
        rs.code.isNotEmpty() && rs.state == "linked" ->
            Text(stringResource(R.string.anywhere_linked, rs.linked.ifEmpty { "?" }), style = MaterialTheme.typography.bodySmall, color = AniColors.acc)
        rs.code.isNotEmpty() -> {
            Text(stringResource(R.string.anywhere_show_note, ((rs.left + 59) / 60).coerceAtLeast(1)), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            Text(rs.code, style = MaterialTheme.typography.headlineMedium, color = AniColors.text)
            QuietButton(stringResource(R.string.anywhere_stop), Modifier.focusRing()) { link.anywhereOff() }
        }
        else -> {
            Text(stringResource(R.string.anywhere_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            Gap(4)
            QuietButton(stringResource(R.string.anywhere_show), Modifier.focusRing()) { link.anywhereOn() }
        }
    }
    Gap(6)
    val looking = rs.join == "looking"
    Field(typed, { typed = it.take(20) }, stringResource(R.string.anywhere_field), "ABCD EFGH JKMN", last = true, enabled = !looking)
    Gap(4)
    // 0.48.0 (review): while it looks, the button stops the search
    QuietButton(stringResource(if (looking) R.string.anywhere_stop else R.string.anywhere_link), Modifier.focusRing()) {
        if (looking) link.joinCancel() else link.join(typed)
    }
    val msg = when (rs.join) {
        "looking" -> stringResource(R.string.anywhere_looking)
        "ok" -> stringResource(R.string.anywhere_ok, rs.joinName.ifEmpty { "?" })
        "notfound" -> stringResource(R.string.anywhere_notfound)
        "off" -> stringResource(R.string.anywhere_off, rs.joinName.ifEmpty { "?" })
        "unreachable" -> stringResource(R.string.anywhere_unreachable, rs.joinName.ifEmpty { "?" })
        "code" -> stringResource(R.string.anywhere_bad_code)
        "both" -> stringResource(R.string.anywhere_both, rs.joinName.ifEmpty { "?" })
        "full" -> stringResource(R.string.link_full_there, rs.joinName.ifEmpty { "?" })
        "fullhere" -> stringResource(R.string.link_full_here, st0.maxDevices)
        "cancelled" -> stringResource(R.string.anywhere_cancelled)
        "nomeeting" -> stringResource(R.string.anywhere_no_meeting)
        else -> ""
    }
    if (msg.isNotEmpty()) Text(msg, style = MaterialTheme.typography.bodySmall, color = if (rs.join == "ok") AniColors.acc else AniColors.soft)
}

/** The steps of Max linked devices: 0 = no limit (0.49.0). */
private val MAX_STEPS = listOf(0, 2, 3, 4, 5, 6, 7, 8, 9, 10, 12, 15, 20, 30, 50, 99)

/**
 * 0.49.0, Max linked devices: one number for the whole link (no limit by default). The key keeper sets it; without one
 * the PC that joined first, then the Shield, then the phone the others joined (LinkNode.decider). − and + work with a
 * TV remote too.
 */
@Composable
private fun MaxDevices(st: io.github.patschgoo.anibox.data.LinkState, link: LinkRepo, onResult: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val onlyFmt = stringResource(R.string.link_max_only)
    Text(stringResource(R.string.link_max), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
    Text(stringResource(R.string.link_max_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
    Text(
        if (st.maxDevices > 0) stringResource(R.string.link_max_count, st.deviceCount, st.maxDevices)
        else stringResource(R.string.link_max_count_none, st.deviceCount),
        style = MaterialTheme.typography.bodySmall, color = if (st.full) AniColors.soft else AniColors.muted,
    )
    if (st.full) Text(stringResource(R.string.link_max_full), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
    Text(
        when {
            !st.running -> stringResource(R.string.link_max_off)
            st.canSetMax && st.maxDeciderKeeper -> stringResource(R.string.link_max_me_keeper)
            st.canSetMax -> stringResource(R.string.link_max_me)
            st.maxDeciderKeeper -> stringResource(R.string.link_max_by_keeper, st.maxDecider)
            else -> stringResource(R.string.link_max_by, st.maxDecider)
        },
        style = MaterialTheme.typography.bodySmall, color = AniColors.muted,
    )
    if (st.running && st.canSetMax) {
        val steps = (MAX_STEPS + st.maxDevices).distinct().sorted()
        val i = steps.indexOf(st.maxDevices)
        fun pick(n: Int) = scope.launch {
            val who = withContext(Dispatchers.IO) { link.setMaxDevices(n) }
            onResult(if (who != null) onlyFmt.format(who.ifEmpty { "?" }) else "")
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            QuietButton("−", Modifier.focusRing(), enabled = i > 0) { pick(steps[i - 1]) }
            Text(
                if (st.maxDevices > 0) st.maxDevices.toString() else stringResource(R.string.link_max_none),
                style = MaterialTheme.typography.bodyMedium, color = AniColors.text,
            )
            QuietButton("+", Modifier.focusRing(), enabled = i < steps.size - 1) { pick(steps[i + 1]) }
        }
    }
}

@Composable
private fun how(m: LinkNode.Member): String = when {
    !m.connected -> stringResource(R.string.link_state_offline)
    m.state.startsWith("through ") -> stringResource(R.string.link_state_through, m.state.removePrefix("through "))
    m.state == "Tailscale" -> stringResource(R.string.link_state_tailscale)
    m.state == "home network" -> stringResource(R.string.link_state_home)
    else -> stringResource(R.string.link_state_direct)
}

/**
 * 0.50.0: another linked device asks to become the key keeper. Only the key keeper, or with none yet the device that
 * decides (the PC that joined first, then the Shield, then the phone the others joined), gets this question. Shown
 * once at the top of the app (MainActivity), on any screen.
 */
@Composable
fun KeeperAskDialogs(link: LinkRepo) {
    val st by link.state.collectAsState()
    val scope = rememberCoroutineScope()
    val a = st.keeperAsks.firstOrNull() ?: run { DropAskDialog(st, link); return }
    LaunchedEffect(a.id) { while (true) { delay(5000); withContext(Dispatchers.IO) { link.refreshState() } } }
    fun answer(yes: Boolean) { scope.launch { withContext(Dispatchers.IO) { link.answerKeeperAsk(a.id, yes) } } }
    AlertDialog(
        onDismissRequest = {}, // only Accept or Decline answer it (or the two minutes run out)
        title = { Text(stringResource(R.string.link_keeper_ask_title, a.name)) },
        text = {
            Column {
                Text(stringResource(if (a.keeper) R.string.link_keeper_ask_text_handover else R.string.link_keeper_ask_text, a.name))
                Gap(10)
                Text(stringResource(R.string.ask_digits_in), color = AniColors.soft)
                Text(a.check, style = MaterialTheme.typography.headlineMedium, color = AniColors.text)
                Gap(6)
                Text(stringResource(R.string.link_keeper_ask_not_yours, a.name), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            }
        },
        confirmButton = { TextButton({ answer(true) }, Modifier.focusRing()) { Text(stringResource(R.string.ask_accept)) } },
        dismissButton = { TextButton({ answer(false) }, Modifier.firstFocus(true)) { Text(stringResource(R.string.ask_decline)) } },
    )
}

/**
 * 0.54.0 (map I54, point 3): Stop using <keeper> as key keeper, on a device that isn't the keeper once the keeper hasn't
 * been connected here for 7 days. Every other linked device is asked; the answers and digits show here.
 */
@Composable
private fun DropKeeper(st: io.github.patschgoo.anibox.data.LinkState, link: LinkRepo) {
    val scope = rememberCoroutineScope()
    var asking by remember { mutableStateOf(false) }
    if (st.keeperName.isEmpty() && st.dropResult.isEmpty()) return
    val out = st.dropOut
    if (out != null) {
        LaunchedEffect(out.devices.map { it.state + it.check }) { while (true) { delay(3000); withContext(Dispatchers.IO) { link.refreshState() } } }
        Gap(6)
        Text(stringResource(R.string.drop_running, out.keeper), style = MaterialTheme.typography.bodySmall, color = AniColors.acc)
        for (d in out.devices) {
            Text(
                when {
                    d.state == "yes" -> stringResource(R.string.drop_accepted, d.name)
                    d.check.isEmpty() -> stringResource(R.string.drop_waiting_off, d.name)
                    else -> stringResource(R.string.drop_waiting, d.name, d.check.chunked(3).joinToString(" "))
                },
                style = MaterialTheme.typography.bodySmall, color = if (d.state == "yes") AniColors.acc else AniColors.muted,
            )
        }
        if (out.canFinish && out.devices.any { it.state != "yes" }) {
            QuietButton(stringResource(R.string.drop_finish), Modifier.focusRing()) { scope.launch { withContext(Dispatchers.IO) { link.finishDrop() } } }
            Text(stringResource(R.string.drop_finish_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        }
        QuietButton(stringResource(R.string.drop_cancel), Modifier.focusRing()) { scope.launch { withContext(Dispatchers.IO) { link.cancelDrop() } } }
        return
    }
    val r = st.dropResult
    if (r.isNotEmpty()) {
        Text(
            when {
                r == "done" -> stringResource(R.string.drop_done)
                r == "keeper_here" -> stringResource(R.string.drop_keeper_here)
                r.startsWith("keeper_here:") -> stringResource(R.string.drop_keeper_here_on, r.substringAfter(':'))
                r.startsWith("declined:") -> stringResource(R.string.drop_declined, r.substringAfter(':'))
                r == "expired" -> stringResource(R.string.drop_expired)
                else -> stringResource(R.string.drop_cancelled)
            },
            style = MaterialTheme.typography.bodySmall, color = AniColors.soft,
        )
    }
    if (st.keeperName.isEmpty() || st.keeperMe) return
    when (st.dropWhy) {
        "" -> {
            Gap(6)
            QuietButton(stringResource(R.string.drop_button, st.keeperName), Modifier.focusRing()) { asking = true }
            Text(stringResource(R.string.drop_note, st.keeperName), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        }
        "too_soon" -> Text(stringResource(R.string.drop_soon, st.keeperName), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        else -> {}
    }
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text(stringResource(R.string.drop_title, st.keeperName)) },
            text = {
                Column {
                    Text(stringResource(R.string.drop_note, st.keeperName), color = AniColors.orange)
                    Gap(8)
                    Text(stringResource(R.string.drop_text, st.keeperName))
                }
            },
            confirmButton = {
                TextButton({ asking = false; scope.launch { withContext(Dispatchers.IO) { link.startDrop() } } }, Modifier.focusRing()) {
                    Text(stringResource(R.string.drop_yes), color = AniColors.red)
                }
            },
            dismissButton = { TextButton({ asking = false }, Modifier.firstFocus(true)) { Text(stringResource(R.string.link_cancel)) } },
        )
    }
}

/** 0.54.0: another device asks to stop using the key keeper (Accept / Decline with the 6 digits), on any screen. */
@Composable
private fun DropAskDialog(st: io.github.patschgoo.anibox.data.LinkState, link: LinkRepo) {
    val scope = rememberCoroutineScope()
    val a = st.dropAsks.firstOrNull() ?: return
    fun answer(yes: Boolean) { scope.launch { withContext(Dispatchers.IO) { link.answerDrop(a.id, yes) } } }
    AlertDialog(
        onDismissRequest = {}, // only Accept or Decline answer it
        title = { Text(stringResource(R.string.drop_ask_title, a.keeper)) },
        text = {
            Column {
                Text(stringResource(R.string.drop_ask_text, a.name, a.keeper))
                Gap(10)
                Text(stringResource(R.string.ask_digits_in), color = AniColors.soft)
                Text(a.check.chunked(3).joinToString(" "), style = MaterialTheme.typography.headlineMedium, color = AniColors.text)
                Gap(6)
                Text(stringResource(R.string.link_keeper_ask_not_yours, a.name), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            }
        },
        confirmButton = { TextButton({ answer(true) }, Modifier.focusRing()) { Text(stringResource(R.string.ask_accept)) } },
        dismissButton = { TextButton({ answer(false) }, Modifier.firstFocus(true)) { Text(stringResource(R.string.ask_decline)) } },
    )
}

/**
 * 0.60.0 (D1): the key keeper (+ its asks), Stop using a key keeper and Max linked devices, shown in the "Advanced
 * linking" fold of Devices and link (they were on the Advanced page before; nothing was removed).
 */
@Composable
fun LinkGroupSettings(link: LinkRepo) {
    val st by link.state.collectAsState()
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf("") }
    if (!st.on || !st.linked) return
    Column {
        if (result.isNotEmpty()) Text(result, style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
        // 0.43.0: the key keeper (optional): only it hands out a new link key while it's set
        val handOverFmt = stringResource(R.string.link_keeper_off)
        val deciderOffFmt = stringResource(R.string.link_keeper_decider_off)
        SwitchRow(stringResource(R.string.link_keeper), stringResource(R.string.link_keeper_note), st.keeperMe) { on ->
            scope.launch {
                val r = withContext(Dispatchers.IO) { link.setKeeper(on) }
                result = if (r != null && !r.ok) (if (r.error == "decider_off") deciderOffFmt else handOverFmt).format(r.keeper) else ""
            }
        }
        Text(
            when {
                st.keeperMe -> stringResource(R.string.link_keeper_me)
                st.keeperName.isNotEmpty() -> stringResource(R.string.link_keeper_is, st.keeperName) + ". " + stringResource(R.string.link_keeper_asks_keeper)
                st.keeperDecider.isNotEmpty() -> stringResource(R.string.link_keeper_none) + ". " + stringResource(R.string.link_keeper_asks, st.keeperDecider)
                else -> stringResource(R.string.link_keeper_none)
            },
            style = MaterialTheme.typography.bodySmall, color = AniColors.muted,
        )
        // 0.50.0: this device asked to become the key keeper: the digits to compare, or the answer
        st.myKeeperAsk?.let { a ->
            LaunchedEffect(a.state, a.check) { while (true) { delay(3000); withContext(Dispatchers.IO) { link.refreshState() } } }
            Text(
                if (a.state == "declined") stringResource(R.string.link_keeper_declined, a.to)
                else stringResource(R.string.link_keeper_waiting, a.to, a.check),
                style = MaterialTheme.typography.bodySmall, color = if (a.state == "declined") AniColors.red else AniColors.acc,
            )
        }
        DropKeeper(st, link)
        Gap(6)
        MaxDevices(st, link) { result = it }
        Gap(6)
    }
}
