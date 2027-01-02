package io.github.patschgoo.anibox.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.cast.own.OwnDiscovery
import io.github.patschgoo.anibox.castkit.discovery.CastDevice
import io.github.patschgoo.anibox.castkit.discovery.DeviceKind
import io.github.patschgoo.anibox.sync.Episode
import io.github.patschgoo.anibox.sync.Show
import kotlinx.coroutines.flow.MutableStateFlow

/** 0.77.0: what the TV is, under its name ("Samsung QE55 · Smart TV (DLNA)"). */
@Composable
private fun kindLine(d: CastDevice): String {
    val kind = when {
        d.isCastAppTv -> stringResource(R.string.owncast_kind_castapp_tv)
        d.kind == DeviceKind.DLNA -> stringResource(R.string.owncast_kind_dlna)
        d.kind == DeviceKind.ROKU -> stringResource(R.string.owncast_kind_roku)
        d.kind == DeviceKind.AIRPLAY -> stringResource(R.string.owncast_kind_airplay)
        else -> stringResource(R.string.owncast_chromecast)
    }
    val model = d.model?.takeIf { it.isNotBlank() && !it.equals(kind, true) && !d.isCastAppTv }
    return if (model != null) "$model · $kind" else kind
}

/** 0.77.0: an Apple TV's 4-digit code, asked on any screen while a cast waits for it. */
@Composable
fun AirPlayPinDialog() {
    val ask by io.github.patschgoo.anibox.cast.own.AirPlayPin.asking.collectAsState()
    val a = ask ?: return
    var pin by androidx.compose.runtime.saveable.rememberSaveable(a) { androidx.compose.runtime.mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { io.github.patschgoo.anibox.cast.own.AirPlayPin.answer(null) },
        title = { Text(stringResource(R.string.owncast_pin_title, a.device)) },
        text = {
            Column {
                Text(stringResource(R.string.owncast_pin_text), style = MaterialTheme.typography.bodyMedium)
                androidx.compose.material3.OutlinedTextField(
                    value = pin,
                    onValueChange = { v -> pin = v.filter { it.isDigit() }.take(8) },
                    singleLine = true,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                )
            }
        },
        confirmButton = {
            TextButton(modifier = Modifier.focusRing(20.dp), enabled = pin.length >= 4, onClick = { io.github.patschgoo.anibox.cast.own.AirPlayPin.answer(pin) }) {
                Text(stringResource(R.string.owncast_pin_ok))
            }
        },
        dismissButton = { TextButton(modifier = Modifier.firstFocus(LocalTv.current).focusRing(20.dp), onClick = { io.github.patschgoo.anibox.cast.own.AirPlayPin.answer(null) }) { Text(stringResource(R.string.common_cancel)) } }, // review UX-014
    )
}

/** 0.74.0: "Play on TV" asks which TV first (AniBox casts by itself; CastApp is one more choice when it's there). */
data class TvPickRequest(val show: Show, val episode: Episode, val fromStart: Boolean, val atMs: Long?)

object TvPick {
    val request = MutableStateFlow<TvPickRequest?>(null)
}

/**
 * The TV list: the TVs found on this network while the list is open (0.77.0: Chromecasts, smart TVs over DLNA,
 * CastApp TV, Roku and Apple TV, all without CastApp), and "Through CastApp" when CastApp is on this device.
 */
@Composable
fun TvPickDialog(onPick: (CastDevice) -> Unit, onCastApp: (() -> Unit)?, onDismiss: () -> Unit) {
    val context = LocalContext.current
    DisposableEffect(Unit) {
        OwnDiscovery.start(context)
        onDispose { OwnDiscovery.stop() }
    }
    val devices by OwnDiscovery.devices.collectAsState()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.owncast_pick_title)) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                for ((i, d) in devices.withIndex()) {
                    TextButton(modifier = Modifier.fillMaxWidth().firstFocus(LocalTv.current && i == 0, d.id).focusRing(12.dp), onClick = { onPick(d) }) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(d.name, style = MaterialTheme.typography.titleSmall, color = AniColors.text)
                            Text(kindLine(d), style = MaterialTheme.typography.labelMedium, color = AniColors.soft)
                        }
                    }
                }
                Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    HGap(10)
                    Text(
                        stringResource(if (devices.isEmpty()) R.string.owncast_looking else R.string.owncast_looking_more),
                        style = MaterialTheme.typography.bodySmall, color = AniColors.soft,
                    )
                }
                if (onCastApp != null) {
                    Gap(4)
                    TextButton(modifier = Modifier.fillMaxWidth().focusRing(12.dp), onClick = onCastApp) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.owncast_through_castapp), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
                            Text(stringResource(R.string.owncast_through_castapp_note), style = MaterialTheme.typography.labelMedium, color = AniColors.soft)
                        }
                    }
                }
            }
        },
        confirmButton = {},
        // review UX-014: the remote starts on Cancel until a TV shows up, then on the first TV
        dismissButton = { TextButton(modifier = Modifier.firstFocus(LocalTv.current && devices.isEmpty()).focusRing(20.dp), onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}
