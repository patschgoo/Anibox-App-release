package io.github.patschgoo.anibox.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.data.PlexLinkRepo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings → Devices and link → Link automatically (0.55.0, map I55): "Link devices on my Plex account" (sign in once,
 * adds "AniBox Link" under Plex → Authorized Devices) and "My Tailscale network counts as home". Phone and TV alike.
 */
@Composable
fun PlexLinkSettings(repo: PlexLinkRepo) {
    val st by repo.state.collectAsState()
    val sign by repo.signIn.collectAsState()
    var confirm by remember { mutableStateOf(false) }
    var signOut by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { repo.refreshState() } }
    Gap(14)
    Text(stringResource(R.string.plexlink_title), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
    Gap(4)
    if (st.signedIn) {
        SwitchRow(stringResource(R.string.plexlink_switch), stringResource(R.string.plexlink_note), st.on) { repo.setOn(it) }
    } else {
        Text(stringResource(R.string.plexlink_switch), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
        Text(stringResource(R.string.plexlink_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
    }
    val line = when {
        !st.signedIn -> stringResource(R.string.plexlink_not_signed)
        st.problem == "plex_signin" -> stringResource(R.string.plexlink_problem_signin)
        st.problem.isNotEmpty() -> stringResource(R.string.plexlink_problem_reach)
        st.checked > 0 -> stringResource(R.string.plexlink_status, st.user.ifEmpty { "Plex" }, st.devices)
        else -> stringResource(R.string.plexlink_status_new, st.user.ifEmpty { "Plex" })
    }
    Text(line, style = MaterialTheme.typography.bodySmall, color = if (st.problem.isNotEmpty()) AniColors.orange else AniColors.muted)
    when (st.note) {
        "plex_both" -> Text(stringResource(R.string.plexlink_note_both, st.noteName), style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
        "plex_full" -> Text(stringResource(R.string.plexlink_note_full, st.noteName), style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
    }
    Gap(4)
    if (st.signedIn) QuietButton(stringResource(R.string.plexlink_sign_out), Modifier.focusRing()) { signOut = true }
    else QuietButton(stringResource(R.string.plexlink_sign_in), Modifier.focusRing()) { confirm = true }
    Gap(10)
    SwitchRow(stringResource(R.string.plexlink_ts_switch), stringResource(R.string.plexlink_ts_note), st.tsHome) { repo.setTsHome(it) }

    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.plexlink_sign_in)) },
            text = { Text(stringResource(R.string.plexlink_sign_in_text)) },
            confirmButton = { TextButton({ confirm = false; repo.startSignIn() }, Modifier.focusRing()) { Text(stringResource(R.string.plexlink_sign_in_go)) } },
            dismissButton = { TextButton({ confirm = false }, Modifier.firstFocus(true)) { Text(stringResource(R.string.link_cancel)) } },
        )
    }
    if (sign.state != "idle") {
        AlertDialog(
            onDismissRequest = { repo.closeSignIn() },
            title = { Text(stringResource(R.string.plexlink_sign_in)) },
            text = {
                when (sign.state) {
                    "waiting" -> if (sign.code.isEmpty()) Text(stringResource(R.string.plexlink_asking))
                        else androidx.compose.foundation.layout.Column {
                            Text(stringResource(R.string.plexlink_code_line))
                            Gap(6)
                            Text(sign.code, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = AniColors.acc)
                        }
                    "done" -> Text(stringResource(R.string.plexlink_done))
                    "expired" -> Text(stringResource(R.string.plexlink_expired))
                    else -> Text(stringResource(if (sign.message == "plex_home") R.string.plexlink_home_member else R.string.plexlink_problem_reach))
                }
            },
            confirmButton = { TextButton({ repo.closeSignIn() }, Modifier.firstFocus(true)) { Text(stringResource(R.string.ask_close)) } },
        )
    }
    if (signOut) {
        AlertDialog(
            onDismissRequest = { signOut = false },
            title = { Text(stringResource(R.string.plexlink_sign_out)) },
            text = { Text(stringResource(R.string.plexlink_sign_out_text)) },
            confirmButton = { TextButton({ signOut = false; repo.signOut() }, Modifier.focusRing()) { Text(stringResource(R.string.plexlink_sign_out)) } },
            dismissButton = { TextButton({ signOut = false }, Modifier.firstFocus(true)) { Text(stringResource(R.string.link_cancel)) } },
        )
    }
}

/**
 * Settings → Devices and link → Link automatically → Find my devices through Tailscale (0.56.0, map I56): an optional
 * read-only Tailscale key, so this device finds your AniBoxes on Tailscale by itself (TsFindRepo).
 */
@Composable
fun TsFindSettings(repo: io.github.patschgoo.anibox.data.TsFindRepo) {
    val st by repo.state.collectAsState()
    var adding by remember { mutableStateOf(false) }
    var forgetting by remember { mutableStateOf(false) }
    Gap(10)
    Text(stringResource(R.string.tsfind_title), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
    Text(stringResource(R.string.tsfind_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
    if (st.key) {
        Text(stringResource(R.string.tsfind_using, st.keyId.ifEmpty { "API" }) +
            (if (st.devices >= 0) " " + stringResource(R.string.tsfind_devices, st.devices) else ""),
            style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
    }
    when (st.problem) {
        "ts_key" -> Text(stringResource(R.string.tsfind_problem_key), style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
        "ts_unreachable" -> Text(stringResource(R.string.tsfind_problem_reach), style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
    }
    Text(stringResource(R.string.tsfind_shared), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
    Gap(4)
    if (st.key) QuietButton(stringResource(R.string.tsfind_forget), Modifier.focusRing()) { forgetting = true }
    else QuietButton(stringResource(R.string.tsfind_add), Modifier.focusRing()) { adding = true }

    if (forgetting) {
        AlertDialog(
            onDismissRequest = { forgetting = false },
            title = { Text(stringResource(R.string.tsfind_forget)) },
            text = { Text(stringResource(R.string.tsfind_forget_text)) },
            confirmButton = { TextButton({ forgetting = false; repo.forget() }, Modifier.focusRing()) { Text(stringResource(R.string.tsfind_forget)) } },
            dismissButton = { TextButton({ forgetting = false }, Modifier.firstFocus(true)) { Text(stringResource(R.string.link_cancel)) } },
        )
    }
    if (adding) {
        var cid by remember { mutableStateOf("") }
        var sec by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var err by remember { mutableStateOf<String?>(null) }
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        val emptyText = stringResource(R.string.tsfind_err_empty)
        val idText = stringResource(R.string.tsfind_err_id)
        AlertDialog(
            onDismissRequest = { if (!busy) adding = false },
            title = { Text(stringResource(R.string.tsfind_add)) },
            text = {
                androidx.compose.foundation.layout.Column {
                    Text(stringResource(R.string.tsfind_steps), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
                    Gap(8)
                    Field(cid, { cid = it.take(100) }, stringResource(R.string.tsfind_id), "", enabled = !busy)
                    Gap(6)
                    Field(sec, { sec = it.take(200) }, stringResource(R.string.tsfind_secret), "", last = true, enabled = !busy)
                    Gap(6)
                    Text(stringResource(R.string.tsfind_kept), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                    err?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = AniColors.orange) }
                }
            },
            confirmButton = {
                TextButton({
                    busy = true; err = null
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { repo.save(cid, sec) }
                        busy = false
                        when (r) {
                            null -> adding = false
                            "id" -> err = idText
                            else -> err = emptyText
                        }
                    }
                }, Modifier.focusRing(), enabled = !busy) { Text(stringResource(R.string.tsfind_save)) }
            },
            dismissButton = { TextButton({ adding = false }, Modifier.firstFocus(true), enabled = !busy) { Text(stringResource(R.string.link_cancel)) } },
        )
    }
}
