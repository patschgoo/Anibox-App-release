package io.github.patschgoo.anibox.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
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
import androidx.compose.ui.unit.dp
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.data.AppSettings
import io.github.patschgoo.anibox.data.LinkAskRepo
import io.github.patschgoo.anibox.net.LinkAsk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One-tap linking (0.46.0, map I45): "Link with <name>?" when another device asks (on any screen, also during the
 * setup), and the dialog while this device asks another one. Shown once at the top of the app (MainActivity).
 */
@Composable
fun LinkAskDialogs(repo: LinkAskRepo) {
    val pending by repo.pending.collectAsState()
    val outgoing by repo.outgoing.collectAsState()
    val linkedIn by repo.linkedIn.collectAsState()
    val linkedInPlex by repo.linkedInPlex.collectAsState()
    pending.firstOrNull()?.let { p ->
        val kind = stringResource(
            when (p.info.kind) {
                "tv" -> R.string.ask_kind_tv
                "pc" -> R.string.ask_kind_pc
                else -> R.string.ask_kind_phone
            },
        )
        // 0.52.0 (point 7): "This is your old …: remove the old one", ticked by default
        var removeOld by remember(p.aid) { mutableStateOf(true) }
        AlertDialog(
            onDismissRequest = {}, // only Accept or Decline answer it (or the minute runs out)
            title = { Text(if (p.info.merge) stringResource(R.string.ask_merge_title_in, p.info.name) else stringResource(R.string.ask_title_in, p.info.name)) },
            text = {
                Column {
                    if (p.info.merge) {
                        Text(stringResource(R.string.ask_merge_in, p.info.name, if (p.info.theirs >= 0) p.info.theirs.toString() else "?", p.mine))
                        Gap(6)
                    }
                    Text(stringResource(R.string.ask_text_in, p.info.name, kind, p.info.address))
                    p.oldSelf?.let { old ->
                        Gap(8)
                        Row(
                            Modifier.fillMaxWidth().focusRing(8.dp, inset = true).clickable { removeOld = !removeOld },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = removeOld, onCheckedChange = null, colors = CheckboxDefaults.colors(checkedColor = AniColors.acc, checkmarkColor = AniColors.on))
                            HGap(6)
                            Text(stringResource(R.string.ask_old_self, old.name), style = MaterialTheme.typography.bodyMedium, color = AniColors.text)
                        }
                    }
                    Gap(10)
                    Text(stringResource(R.string.ask_digits_in), color = AniColors.soft)
                    Text(p.info.check, style = MaterialTheme.typography.headlineMedium, color = AniColors.text)
                    Gap(6)
                    Text(stringResource(R.string.ask_not_yours, p.info.name), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                }
            },
            // 0.48.0 (review): Decline has the focus first, so one stray OK on the remote never links a stranger
            confirmButton = { TextButton({ repo.answer(p.aid, true, removeOld) }, Modifier.focusRing()) { Text(stringResource(R.string.ask_accept)) } },
            dismissButton = { TextButton({ repo.answer(p.aid, false) }, Modifier.firstFocus(true)) { Text(stringResource(R.string.ask_decline)) } },
        )
        return
    }
    outgoing?.let { o ->
        val thisKind = stringResource(if (LocalTv.current) R.string.ask_kind_tv else R.string.ask_kind_phone)
        val text = when (o.state) {
            "waiting" -> if (o.merge && o.check.isEmpty()) stringResource(R.string.ask_merge_waiting, o.name)
                else stringResource(if (o.check.isEmpty()) R.string.ask_asking else R.string.ask_waiting, o.name)
            LinkAsk.OK -> stringResource(R.string.ask_ok, o.name)
            LinkAsk.DECLINED -> stringResource(R.string.ask_declined, o.name)
            LinkAsk.TIMEOUT -> stringResource(R.string.ask_timeout, o.name)
            LinkAsk.BUSY -> stringResource(R.string.ask_busy, o.name)
            LinkAsk.OFF -> stringResource(R.string.ask_off, o.name)
            LinkAsk.OFF + "_here" -> stringResource(R.string.ask_off_here)
            LinkAsk.BOTH -> stringResource(R.string.ask_both, o.name, thisKind)
            LinkAskRepo.BOTH_OLD -> stringResource(R.string.ask_both_old, o.name)
            LinkAskRepo.KEEPER_OTHER -> stringResource(R.string.ask_keeper_other, o.keeper)
            LinkAsk.FULL -> stringResource(R.string.link_full_there, o.name)
            LinkAsk.FULL + "_here" -> stringResource(R.string.link_full_here, o.max)
            LinkAsk.UPDATE -> stringResource(R.string.ask_update, o.name)
            LinkAsk.CANCELLED -> stringResource(R.string.ask_cancelled)
            else -> stringResource(R.string.ask_unreachable, o.name)
        }
        AlertDialog(
            onDismissRequest = { repo.closeOutgoing() },
            title = { Text(stringResource(R.string.ask_title_out, o.name)) },
            text = {
                Column {
                    Text(text)
                    if (o.state == "waiting" && o.check.isNotEmpty()) {
                        Gap(10)
                        Text(stringResource(R.string.ask_digits_out, o.name), color = AniColors.soft)
                        Text(o.check, style = MaterialTheme.typography.headlineMedium, color = AniColors.text)
                    }
                    // 0.52.0 (points 4 + 8): both are linked with others: put the two links together
                    if (o.state == LinkAsk.BOTH && o.device != null) {
                        Gap(10)
                        QuietButton(stringResource(R.string.ask_merge_btn), Modifier.focusRing()) { repo.mergeAgain() }
                        Gap(4)
                        Text(stringResource(R.string.ask_merge_explain, o.name), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                    }
                }
            },
            confirmButton = {
                // 0.48.0 (review): while it waits, Stop calls the question off
                TextButton({ repo.closeOutgoing() }, Modifier.firstFocus(true)) {
                    Text(stringResource(if (o.state == "waiting") R.string.ask_stop else R.string.ask_close))
                }
            },
        )
        return
    }
    if (linkedIn.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { repo.clearLinkedIn() },
            title = { Text(stringResource(R.string.ask_linked_in, linkedIn)) },
            text = if (linkedInPlex) ({ Text(stringResource(R.string.plexlink_linked_note)) }) else null,
            confirmButton = { TextButton({ repo.clearLinkedIn() }, Modifier.firstFocus(true)) { Text(stringResource(R.string.ask_close)) } },
        )
    }
}

/**
 * Settings → Phones, PCs and TVs (0.46.0): this device's name for the others (Rename), and who may link without asking:
 * Ask me / Always accept, whether this network is home, and (0.48.0) "Accept everywhere for 10 min" with a warning.
 */
@Composable
fun LinkAcceptSettings(repo: LinkAskRepo, settings: AppSettings, ownName: String, version: Int, showName: Boolean = true) {
    val scope = rememberCoroutineScope()
    var renaming by remember { mutableStateOf(false) }
    var confirmEvery by remember { mutableStateOf(false) }
    var everyLeft by remember { mutableStateOf(repo.everywhereLeft()) }
    var homeState by remember { mutableStateOf<LinkAskRepo.HomeState?>(null) }
    var refresh by remember { mutableStateOf(0) }
    val accept = remember(version) { settings.linkAccept }
    val where = if (everyLeft > 0) "everywhere" else "home"
    LaunchedEffect(everyLeft > 0) {
        while (everyLeft > 0) { kotlinx.coroutines.delay(1000); everyLeft = repo.everywhereLeft() }
    }
    val shown = remember(version) { settings.deviceName.ifEmpty { ownName } }
    LaunchedEffect(accept, refresh) {
        if (accept == "always") homeState = withContext(Dispatchers.IO) { repo.homeState(fresh = refresh > 0) }
    }
    // 0.51.0: Settings shows the name on its own card (DeviceNameCard); the setup keeps it here
    if (showName) {
        Gap(10)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.ask_name_line, shown), style = MaterialTheme.typography.titleSmall, color = AniColors.text, modifier = Modifier.weight(1f))
            HGap(8)
            QuietButton(stringResource(R.string.ask_rename), Modifier.focusRing()) { renaming = true }
        }
    }
    Gap(10)
    Text(stringResource(R.string.ask_accept_title), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
    Gap(4)
    ChoiceChips(listOf("ask" to stringResource(R.string.ask_accept_ask), "always" to stringResource(R.string.ask_accept_always)), accept) { v ->
        scope.launch(Dispatchers.IO) { repo.setAccept(accept = v); refresh++ }
    }
    Text(
        when {
            accept != "always" -> stringResource(R.string.ask_accept_ask_note)
            where == "everywhere" -> stringResource(R.string.ask_accept_every_note, ((everyLeft + 59) / 60).coerceAtLeast(1))
            else -> stringResource(R.string.ask_accept_home_note)
        },
        style = MaterialTheme.typography.bodySmall, color = if (accept == "always" && where == "everywhere") AniColors.orange else AniColors.muted,
    )
    if (accept == "always") {
        Gap(8)
        Text(stringResource(R.string.ask_where_title), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
        Gap(4)
        val h = homeState
        Text(
            when {
                h == null -> stringResource(R.string.ask_home_checking)
                !h.known -> stringResource(R.string.ask_home_unknown)
                else -> stringResource(if (h.atHome) R.string.ask_home_yes else R.string.ask_home_no) +
                    if (!h.byRouter) " " + stringResource(R.string.ask_home_by_address) else ""
            },
            style = MaterialTheme.typography.bodySmall, color = AniColors.muted,
        )
        if (h != null && h.known) {
            Gap(4)
            QuietButton(stringResource(if (h.atHome) R.string.ask_home_unmark else R.string.ask_home_mark), Modifier.focusRing()) {
                scope.launch(Dispatchers.IO) { repo.markHome(!h.atHome); homeState = repo.homeState() }
            }
        }
        // 0.48.0 (security review #2): "everywhere" is a 10-minute button, never a lasting setting
        Gap(4)
        QuietButton(stringResource(if (where == "everywhere") R.string.ask_every_off else R.string.ask_every_on), Modifier.focusRing()) {
            if (where == "everywhere") { repo.setAcceptQuick(everywhere = false); everyLeft = 0 } else confirmEvery = true
        }
    }
    if (renaming) RenameDialog(repo, settings, ownName) { renaming = false }
    if (confirmEvery) {
        AlertDialog(
            onDismissRequest = { confirmEvery = false },
            title = { Text(stringResource(R.string.ask_every_confirm_title)) },
            text = { Text(stringResource(R.string.ask_every_confirm_text)) },
            confirmButton = {
                TextButton({
                    confirmEvery = false
                    repo.setAcceptQuick(everywhere = true)
                    everyLeft = repo.everywhereLeft()
                }, Modifier.focusRing()) { Text(stringResource(R.string.ask_every_confirm_yes)) }
            },
            dismissButton = { TextButton({ confirmEvery = false }, Modifier.firstFocus(true)) { Text(stringResource(R.string.link_cancel)) } },
        )
    }
}

/** Rename this device: what the other devices call it ("" = its own name). */
@Composable
private fun RenameDialog(repo: LinkAskRepo, settings: AppSettings, ownName: String, onClose: () -> Unit) {
    var name by remember { mutableStateOf(settings.deviceName) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.ask_rename_title)) },
        text = {
            Column {
                Text(stringResource(R.string.ask_rename_note, ownName), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                Gap(8)
                Field(name, { name = it.take(60) }, stringResource(R.string.ask_rename_title), ownName, last = true)
            }
        },
        confirmButton = {
            TextButton({
                onClose()
                settings.deviceName = name
                repo.renamed()
            }, Modifier.focusRing()) { Text(stringResource(R.string.ask_rename_save)) }
        },
        dismissButton = { TextButton(onClose, Modifier.focusRing()) { Text(stringResource(R.string.link_cancel)) } },
    )
}

/** Settings → Devices and link → This phone / This device (0.51.0): the name the other devices see, and Rename. */
@Composable
fun DeviceNameCard(repo: LinkAskRepo, settings: AppSettings, ownName: String, version: Int) {
    var renaming by remember { mutableStateOf(false) }
    val shown = remember(version) { settings.deviceName.ifEmpty { ownName } }
    Card {
        Kicker(stringResource(if (LocalTv.current) R.string.settings_this_device else R.string.settings_phone_kicker))
        Gap(6)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(shown, style = MaterialTheme.typography.titleMedium, color = AniColors.text, maxLines = 1)
                Text(stringResource(R.string.settings_name_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            }
            HGap(8)
            QuietButton(stringResource(R.string.ask_rename), Modifier.focusRing()) { renaming = true }
        }
    }
    if (renaming) RenameDialog(repo, settings, ownName) { renaming = false }
}
