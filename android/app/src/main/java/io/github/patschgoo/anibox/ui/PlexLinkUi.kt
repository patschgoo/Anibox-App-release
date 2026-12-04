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
