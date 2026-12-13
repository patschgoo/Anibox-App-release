package io.github.patschgoo.anibox.ui

import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.data.LinkRepo
import io.github.patschgoo.anibox.net.link.LinkDoctor
import io.github.patschgoo.anibox.net.link.LinkRemote
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 0.60.0 (review D1): "Use a code" on Devices and link: ONE box for every code. Typing the 6 digits another device shows
 * on the same Wi-Fi links as before ([onHomeCode], the same as in "Link a phone or PC"); a 12-character code links
 * from anywhere ([LinkRepo.join]). "Show this device's code" opens the link window (QR + 6 digits), "Link from anywhere"
 * shows a 12-character code for 10 minutes.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UseCodeCard(
    link: LinkRepo,
    onHomeCode: (String, String?, Boolean, (CodeResult) -> Unit) -> Unit,
    onShowMine: () -> Unit,
) {
    val st by link.state.collectAsState()
    val rs by link.remote.collectAsState()
    var typed by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(rs.code.isNotEmpty(), rs.join) {
        while (rs.code.isNotEmpty() || rs.join == "looking") { link.refreshRemote(); delay(1000) }
    }
    val badCode = stringResource(R.string.usecode_bad)
    Card {
        Kicker(stringResource(R.string.usecode_kicker))
        Gap(4)
        Text(stringResource(R.string.usecode_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        if (!st.on) {
            Gap(4)
            Text(stringResource(R.string.usecode_link_off), style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
        }
        Gap(6)
        val looking = rs.join == "looking"
        Field(typed, { typed = it.take(20); error = null }, stringResource(R.string.usecode_field), "482 913 · ABCD EFGH JKMN",
            last = true, enabled = !looking && !busy)
        Gap(4)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (looking) QuietButton(stringResource(R.string.anywhere_stop), Modifier.focusRing()) { link.joinCancel() }
            else PrimaryButton(stringResource(R.string.usecode_link), Modifier.focusRing(), enabled = !busy && typed.isNotBlank()) {
                error = null; info = null
                val t = typed
                val digits = t.filter { it.isDigit() }
                when {
                    // the 6 digits of a device on the same Wi-Fi (its link window is open)
                    digits.length == 6 && t.all { it.isDigit() || it == ' ' } -> {
                        busy = true
                        onHomeCode(t, null, false) { r -> error = r.error; info = r.info; busy = false; if (r.error == null) typed = "" }
                    }
                    // 12 characters: Link from anywhere
                    LinkRemote.normalize(t).isNotEmpty() -> { link.join(t); typed = "" }
                    else -> error = badCode
                }
            }
            QuietButton(stringResource(R.string.usecode_show), Modifier.focusRing()) { onShowMine() }
            if (rs.code.isEmpty() && st.on) QuietButton(stringResource(R.string.anywhere_show), Modifier.focusRing()) { link.anywhereOn() }
        }
        if (busy) Text(stringResource(R.string.pair_code_checking), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = AniColors.orange) }
        info?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = AniColors.acc) }
        // the code shown for Link from anywhere, and what a typed 12-character code did
        when {
            rs.code.isNotEmpty() && rs.state == "linked" ->
                Text(stringResource(R.string.anywhere_linked, rs.linked.ifEmpty { "?" }), style = MaterialTheme.typography.bodySmall, color = AniColors.acc)
            rs.code.isNotEmpty() -> {
                Gap(6)
                Text(stringResource(R.string.anywhere_show_note, ((rs.left + 59) / 60).coerceAtLeast(1)), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                Text(rs.code, style = MaterialTheme.typography.headlineMedium, color = AniColors.text)
                QuietButton(stringResource(R.string.anywhere_stop), Modifier.focusRing()) { link.anywhereOff() }
            }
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
            "fullhere" -> stringResource(R.string.link_full_here, st.maxDevices)
            "cancelled" -> stringResource(R.string.anywhere_cancelled)
            "nomeeting" -> stringResource(R.string.anywhere_no_meeting)
            else -> ""
        }
        if (msg.isNotEmpty()) Text(msg, style = MaterialTheme.typography.bodySmall, color = if (rs.join == "ok") AniColors.acc else AniColors.soft)
    }
}

/**
 * 0.60.0 (review D1): "Advanced linking", closed by default; it opens by itself when a setting in it isn't the default
 * ([changed]): the key keeper, Stop using a keeper, Max linked devices, Always accept (+ everywhere for 10 minutes),
 * the Tailscale key. A TV remote reaches the header like any row.
 */
@Composable
fun LinkAdvancedFold(changed: Boolean, content: @Composable () -> Unit) {
    var open by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val shown = open ?: changed
    Card {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing(8.dp, inset = true).clickable { open = !shown }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.linkfold_title), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
                Text(stringResource(if (changed) R.string.linkfold_changed else R.string.linkfold_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            }
            Icon(if (shown) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = AniColors.muted)
        }
        if (shown) {
            Gap(6)
            content()
        }
    }
}

/** Whether Android may stop AniBox in the background on this phone (battery optimization on); null on a TV / unknown. */
fun batteryOptimized(context: Context): Boolean? {
    if (isTv(context)) return null
    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return null
    return runCatching { !pm.isIgnoringBatteryOptimizations(context.packageName) }.getOrNull()
}

/**
 * 0.60.0 (review D2): Link doctor. "Check linking" runs the local checks ([LinkDoctor]) and names the one thing to fix
 * first; the chip on top says how many linked devices are reached now. No new wire format.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LinkDoctorCard(link: LinkRepo) {
    val st by link.state.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var checks by remember { mutableStateOf<List<LinkDoctor.Check>?>(null) }
    var running by remember { mutableStateOf(false) }
    val devices = st.members.map { LinkDoctor.Device(it.name, it.connected, it.lastSeen, it.state, it.otherVersion) }
    Card {
        Kicker(stringResource(R.string.doctor_kicker))
        Gap(4)
        val reached = LinkDoctor.reached(devices)
        Pill(
            when {
                !st.on -> stringResource(R.string.settings_st_link_off)
                reached == null -> stringResource(R.string.settings_st_link_none)
                else -> stringResource(R.string.doctor_chip, reached.first, reached.second)
            },
            color = when {
                !st.on || reached == null -> AniColors.muted
                reached.first == reached.second -> AniColors.green
                reached.first > 0 -> AniColors.gold
                else -> AniColors.orange
            },
        )
        Gap(6)
        QuietButton(stringResource(if (running) R.string.doctor_running else R.string.doctor_run), Modifier.focusRing(), enabled = !running) {
            running = true
            scope.launch {
                withContext(Dispatchers.IO) { link.refreshState() }
                val s = link.state.value
                val input = LinkDoctor.Input(
                    on = s.on, running = s.running, port = s.port, linked = s.linked, meetingPoint = s.meetingPoint,
                    meetingOk = s.meetingOk, meetingError = s.meetingError, router = s.router?.state.orEmpty(), askedForPort = s.openPort,
                    devices = s.members.map { LinkDoctor.Device(it.name, it.connected, it.lastSeen, it.state, it.otherVersion) },
                    batteryOptimized = batteryOptimized(context), now = System.currentTimeMillis() / 1000,
                )
                checks = LinkDoctor.checks(input)
                running = false
            }
        }
        checks?.let { list ->
            Gap(6)
            val first = LinkDoctor.first(list)
            Text(
                if (first == null) stringResource(R.string.doctor_all_ok) else stringResource(R.string.doctor_first, checkText(first)),
                style = MaterialTheme.typography.bodyMedium, color = if (first == null) AniColors.green else AniColors.orange,
            )
            Gap(4)
            if (first == null && list.any { LinkDoctor.soft(it) }) {
                Text(stringResource(R.string.doctor_soft_notes), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            }
            for (c in list) {
                val soft = LinkDoctor.soft(c)
                val mark = when { soft -> "! "; c.ok == true -> "✓ "; c.ok == false -> "✗ "; else -> "· " }
                Text(mark + checkText(c), style = MaterialTheme.typography.bodySmall,
                    color = when { soft -> AniColors.gold; c.ok == true -> AniColors.soft; c.ok == false -> AniColors.orange; else -> AniColors.muted })
            }
            if (list.any { it.id == LinkDoctor.BATTERY && it.ok == false }) {
                Gap(4)
                QuietButton(stringResource(R.string.doctor_battery_open), Modifier.focusRing()) {
                    runCatching { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }
            }
            if (list.any { it.id == LinkDoctor.DEVICE && it.ok == false }) {
                Gap(4)
                Text(stringResource(R.string.doctor_unreached_hint), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            }
        }
    }
}

/** One check in words. */
@Composable
private fun checkText(c: LinkDoctor.Check): String = when (c.id) {
    LinkDoctor.ON -> stringResource(if (c.ok == true) R.string.doctor_on_ok else R.string.doctor_on_bad)
    LinkDoctor.PORT -> if (c.ok == true) stringResource(R.string.doctor_port_ok, c.arg) else stringResource(R.string.doctor_port_bad)
    LinkDoctor.MEETING -> if (c.ok == true) stringResource(R.string.doctor_meeting_ok)
        else stringResource(R.string.doctor_meeting_bad) + (if (c.arg.isNotEmpty()) " (${c.arg})" else "")
    LinkDoctor.ROUTER -> when {
        c.ok == null -> stringResource(R.string.doctor_router_off)
        c.ok == true -> stringResource(R.string.doctor_router_ok)
        c.arg == "double" -> stringResource(R.string.doctor_router_double)
        else -> stringResource(R.string.doctor_router_bad)
    }
    LinkDoctor.BATTERY -> stringResource(if (c.ok == true) R.string.doctor_battery_ok else R.string.doctor_battery_bad)
    LinkDoctor.NO_DEVICES -> stringResource(R.string.doctor_none)
    LinkDoctor.DEVICE -> stringResource(if (c.ok == true) R.string.doctor_device_ok else R.string.doctor_device_bad, c.arg)
    LinkDoctor.VERSION -> stringResource(R.string.doctor_device_version, c.arg)
    LinkDoctor.VERSION_HERE -> stringResource(R.string.doctor_device_version_here, c.arg)
    else -> c.id
}

/**
 * 0.60.0 (review D4): on the first screen, next to adding folders: "Already have AniBox on another device? Link it",
 * which opens Devices and link.
 */
@Composable
fun WelcomeLinkButton(modifier: Modifier = Modifier, onLink: () -> Unit) {
    Column(modifier) {
        Text(stringResource(R.string.welcome_link_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        Gap(4)
        QuietButton(stringResource(R.string.welcome_link), Modifier.focusRing()) { onLink() }
    }
}
