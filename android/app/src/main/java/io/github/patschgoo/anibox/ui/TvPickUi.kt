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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.cast.own.OwnDiscovery
import io.github.patschgoo.anibox.castkit.discovery.CastDevice
import io.github.patschgoo.anibox.sync.Episode
import io.github.patschgoo.anibox.sync.Show
import kotlinx.coroutines.flow.MutableStateFlow

/** 0.74.0: "Play on TV" asks which TV first (AniBox casts by itself; CastApp is one more choice when it's there). */
data class TvPickRequest(val show: Show, val episode: Episode, val fromStart: Boolean, val atMs: Long?)

object TvPick {
    val request = MutableStateFlow<TvPickRequest?>(null)
}

/**
 * The TV list: the Chromecasts found on this network (found while the list is open), and "Through CastApp"
 * when CastApp is on this device (CastApp TV, DLNA TVs and its own controls).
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
                for (d in devices) {
                    TextButton(modifier = Modifier.fillMaxWidth().focusRing(12.dp), onClick = { onPick(d) }) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(d.name, style = MaterialTheme.typography.titleSmall, color = AniColors.text)
                            Text(d.model ?: stringResource(R.string.owncast_chromecast), style = MaterialTheme.typography.labelMedium, color = AniColors.soft)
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
        dismissButton = { TextButton(modifier = Modifier.focusRing(20.dp), onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}
