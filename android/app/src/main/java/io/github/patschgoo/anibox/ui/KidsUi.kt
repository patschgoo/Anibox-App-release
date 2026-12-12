package io.github.patschgoo.anibox.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.data.KidsLock
import io.github.patschgoo.anibox.sync.KidsRules
import io.github.patschgoo.anibox.sync.ProfileInfo
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/** 0.86.0, kids lock: the PIN window for switching profiles: a grown-up's PIN to leave Kids (1 A), else the profile's. */
@Composable
fun SwitchPinDialog(profile: ProfileInfo, kind: String, waitLeft: Int, check: suspend (String) -> KidsLock.Check, onDismiss: () -> Unit) {
    if (kind == "grownup") {
        PinPad(stringResource(R.string.klock_pin_grownup), stringResource(R.string.klock_pin_grownup_note), profile.id, check, {}, onDismiss, waitLeft)
    } else {
        PinPad(stringResource(R.string.pin_title, profile.label), null, profile.id, check, {}, onDismiss, waitLeft)
    }
}

/** The profile page's PIN card (12 A): a grown-up changes their own PIN here; it reaches every linked device. */
@Composable
fun PinCard(hasPin: Boolean, checkOld: suspend (String) -> KidsLock.Check, change: suspend (old: String, new: String) -> KidsLock.Check) {
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SectionTitle(stringResource(R.string.klock_pin_card))
        Text(stringResource(if (hasPin) R.string.klock_pin_card_note else R.string.klock_pin_card_none), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        QuietButton(stringResource(if (hasPin) R.string.klock_pin_change else R.string.klock_pin_set), Modifier.focusRing()) { open = true }
    }
    if (open) ChangePinDialog(hasPin, checkOld, change) { open = false }
}

/** Old PIN (when there is one), the new one twice, a warning for an easy one (11 B: it may still be kept). */
@Composable
private fun ChangePinDialog(hasPin: Boolean, checkOld: suspend (String) -> KidsLock.Check, change: suspend (String, String) -> KidsLock.Check, onClose: () -> Unit) {
    var step by remember { mutableStateOf(if (hasPin) 0 else 1) }
    var old by remember { mutableStateOf("") }
    var first by remember { mutableStateOf("") }
    var easy by remember { mutableStateOf(false) }
    var mismatch by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    when {
        done -> AlertDialog(
            onDismissRequest = onClose, containerColor = AniColors.s1,
            title = { Text(stringResource(R.string.klock_pin_done), color = AniColors.text) },
            text = { Text(stringResource(R.string.klock_pin_done_note), color = AniColors.soft) },
            confirmButton = { TextButton(modifier = Modifier.focusRing(20.dp), onClick = onClose) { Text(stringResource(R.string.common_close)) } },
        )
        easy -> AlertDialog(
            onDismissRequest = { easy = false; first = ""; step = 1 }, containerColor = AniColors.s1,
            title = { Text(stringResource(R.string.klock_pin_easy), color = AniColors.text) },
            text = { Text(stringResource(R.string.klock_pin_easy_note), color = AniColors.soft) },
            confirmButton = { TextButton(modifier = Modifier.focusRing(20.dp), onClick = { easy = false; step = 2 }) { Text(stringResource(R.string.klock_pin_easy_keep)) } },
            dismissButton = { TextButton(modifier = Modifier.focusRing(20.dp), onClick = { easy = false; first = ""; step = 1 }) { Text(stringResource(R.string.klock_pin_easy_change)) } },
        )
        step == 0 -> PinPad(stringResource(R.string.klock_pin_old), null, "old", { pin ->
            withContext(Dispatchers.Default) { checkOld(pin) }.also { if (it == KidsLock.Check.Ok) old = pin }
        }, { step = 1 }, onClose)
        step == 1 -> PinPad(stringResource(R.string.klock_pin_new), if (mismatch) stringResource(R.string.klock_pin_mismatch) else stringResource(R.string.klock_pin_new_note), "new", { pin ->
            first = pin
            mismatch = false
            KidsLock.Check.Ok
        }, { if (KidsRules.easyPin(first)) easy = true else step = 2 }, onClose)
        else -> PinPad(stringResource(R.string.klock_pin_again), null, "again", { pin ->
            if (pin != first) {
                mismatch = true
                KidsLock.Check.Ok
            } else withContext(Dispatchers.Default) { change(old, pin) }
        }, {
            if (mismatch) { first = ""; step = 1 } else done = true
        }, onClose)
    }
}

/** Bedtime or the daily limit reached (9 A), over the player: a grown-up's PIN gives 30 more minutes. */
@Composable
fun TimesUpScreen(name: String, reason: String, bedtime: String, waitLeft: Int, grant: suspend (String) -> KidsLock.Check, onMore: () -> Unit, onClose: () -> Unit) {
    var asking by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().background(Color(0xF0070A0E)), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 520.dp).padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(if (reason == "bedtime") R.string.klock_bedtime_title else R.string.klock_limit_title, name),
                style = MaterialTheme.typography.headlineMedium, color = AniColors.text, textAlign = TextAlign.Center)
            Text(if (reason == "bedtime") stringResource(R.string.klock_bedtime_note, bedtime) else stringResource(R.string.klock_limit_note),
                style = MaterialTheme.typography.bodyLarge, color = AniColors.muted, textAlign = TextAlign.Center)
            Gap(8)
            PrimaryButton(stringResource(R.string.klock_more), Modifier.focusRing().firstFocus(true)) { asking = true }
            QuietButton(stringResource(R.string.common_close), Modifier.focusRing(), onClick = onClose)
        }
    }
    if (asking) PinPad(stringResource(R.string.klock_more_title), stringResource(R.string.klock_more_note), "grant", grant, { asking = false; onMore() }, { asking = false }, waitLeft)
}

/** Wrong PINs since a grown-up last looked (10 A): shown once to the next grown-up. */
@Composable
fun PinAlertsDialog(alerts: List<Triple<String, Double, Int>>, onHistory: () -> Unit, onClose: () -> Unit) {
    val f = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
    AlertDialog(
        onDismissRequest = onClose, containerColor = AniColors.s1,
        title = { Text(stringResource(R.string.klock_alerts_title), color = AniColors.text) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                alerts.take(5).forEach { (device, t, n) ->
                    Text(stringResource(R.string.klock_alerts_line, n, device.ifEmpty { "?" }, f.format(Date((t * 1000).toLong()))), color = AniColors.soft)
                }
            }
        },
        confirmButton = { TextButton(modifier = Modifier.focusRing(20.dp), onClick = onHistory) { Text(stringResource(R.string.klock_alerts_history)) } },
        dismissButton = { TextButton(modifier = Modifier.focusRing(20.dp), onClick = onClose) { Text(stringResource(R.string.common_close)) } },
    )
}

/**
 * Round 2, pick 2 A: one window to ask a grown-up for a show the kids profile can't watch yet. The PIN pad with
 * Allow once (also the pad's OK) and Always, and under it, for when no grown-up is around, Send the ask to <grown-up>.
 */
@Composable
fun AskShowDialog(
    title: String, kidName: String, grownup: String, waitLeft: Int,
    allow: suspend (pin: String, always: Boolean) -> KidsLock.Check,
    onAllowed: () -> Unit, onSend: () -> Unit, onDismiss: () -> Unit,
) {
    var pin by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var wait by remember { mutableStateOf(waitLeft) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    androidx.compose.runtime.LaunchedEffect(wait > 0) {
        while (wait > 0) { kotlinx.coroutines.delay(1000); wait-- }
    }
    fun submit(always: Boolean) {
        if (pin.length < 4 || busy || wait > 0) return
        busy = true
        scope.launch {
            val r = withContext(Dispatchers.Default) { allow(pin, always) }
            busy = false
            when (r) {
                KidsLock.Check.Ok -> onAllowed()
                KidsLock.Check.Wrong -> { wrong = true; pin = "" }
                is KidsLock.Check.Wait -> { wrong = false; pin = ""; wait = r.seconds }
            }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = AniColors.s1,
        title = { Text(stringResource(R.string.klock_ask_title, title), color = AniColors.text) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.klock_ask_note, kidName), style = MaterialTheme.typography.bodyMedium, color = AniColors.muted,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp))
                Text("•".repeat(pin.length).ifEmpty { " " }, style = MaterialTheme.typography.headlineMedium, color = AniColors.text)
                if (wait > 0) Text(stringResource(R.string.klock_pin_wait, wait), style = MaterialTheme.typography.bodySmall, color = AniColors.red)
                else if (wrong) Text(stringResource(R.string.pin_wrong), style = MaterialTheme.typography.bodySmall, color = AniColors.red)
                Gap(8)
                PinKeys(busy) { k ->
                    if (busy || wait > 0) return@PinKeys
                    wrong = false
                    when (k) {
                        "⌫" -> pin = pin.dropLast(1)
                        "OK" -> submit(false)
                        else -> if (pin.length < 8) pin += k
                    }
                }
                Gap(8)
                ButtonRow {
                    PrimaryButton(stringResource(R.string.klock_ask_once), Modifier.focusRing()) { submit(false) }
                    QuietButton(stringResource(R.string.klock_ask_always), Modifier.focusRing()) { submit(true) }
                }
                if (grownup.isNotEmpty()) {
                    Gap(10)
                    Text(stringResource(R.string.klock_ask_none), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                    QuietButton(stringResource(R.string.klock_ask_send, grownup), Modifier.focusRing(), onClick = onSend)
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(modifier = Modifier.focusRing(20.dp), onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

/** A kid's ask, shown to the next grown-up on this device (round 2, pick 2 A): Allow (for good) or Not now. */
@Composable
fun KidAskDialog(kidName: String, title: String, onAnswer: (Boolean) -> Unit, onLater: () -> Unit) {
    AlertDialog(
        onDismissRequest = onLater, containerColor = AniColors.s1,
        title = { Text(stringResource(R.string.klock_asks_title, kidName), color = AniColors.text) },
        text = { Text(stringResource(R.string.klock_asks_line, kidName, title), color = AniColors.soft) },
        confirmButton = { TextButton(modifier = Modifier.focusRing(20.dp).firstFocus(true), onClick = { onAnswer(true) }) { Text(stringResource(R.string.klock_asks_allow)) } },
        dismissButton = { TextButton(modifier = Modifier.focusRing(20.dp), onClick = { onAnswer(false) }) { Text(stringResource(R.string.klock_asks_no)) } },
    )
}

/** Settings → Watching (round 2, pick 1 A): "This device starts as": Who's watching? or one kids profile. */
@Composable
fun StartAsCard(kids: List<ProfileInfo>, current: String, onPick: (String) -> Unit) {
    if (kids.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.klock_start_as), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
        Text(stringResource(R.string.klock_start_as_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        ButtonRow {
            val who = current.isEmpty() || kids.none { it.id == current }
            if (who) PrimaryButton(stringResource(R.string.klock_start_as_who), Modifier.focusRing()) { onPick("") }
            else QuietButton(stringResource(R.string.klock_start_as_who), Modifier.focusRing()) { onPick("") }
            kids.forEach { k ->
                if (k.id == current) PrimaryButton(k.name, Modifier.focusRing()) { onPick(k.id) }
                else QuietButton(k.name, Modifier.focusRing()) { onPick(k.id) }
            }
        }
    }
}

/** Under a kids profile's search results (round 2, pick 2 A): shows it may ask a grown-up for, each with a lock. */
@Composable
fun AskSearchBlock(query: String, locked: List<io.github.patschgoo.anibox.sync.Show>, onAsk: (io.github.patschgoo.anibox.sync.Show) -> Unit) {
    if (query.isBlank() || locked.isEmpty()) return
    val found = androidx.compose.runtime.remember(query, locked) {
        io.github.patschgoo.anibox.library.Browse.filter(locked, null, "", query).take(12)
    }
    if (found.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.klock_ask_section), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
        found.forEach { s -> QuietButton("🔒 " + s.title, Modifier.focusRing()) { onAsk(s) } }
    }
}
