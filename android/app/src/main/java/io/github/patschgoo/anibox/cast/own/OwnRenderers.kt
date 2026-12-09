package io.github.patschgoo.anibox.cast.own

import android.content.Context
import io.github.patschgoo.anibox.castkit.airplay.AndroidAirPlayStore
import io.github.patschgoo.anibox.castkit.discovery.CastDevice
import io.github.patschgoo.anibox.castkit.discovery.DeviceKind
import io.github.patschgoo.anibox.castkit.render.AirPlayRenderer
import io.github.patschgoo.anibox.castkit.render.CastRenderer
import io.github.patschgoo.anibox.castkit.render.DlnaRenderer
import io.github.patschgoo.anibox.castkit.render.MediaRenderer
import io.github.patschgoo.anibox.castkit.render.RokuRenderer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull

/** 0.77.0: the player on the TV for each kind of TV (CastApp 4.10.1's renderers, without CastApp). */
object OwnRenderers {
    fun create(context: Context, device: CastDevice): MediaRenderer = when (device.kind) {
        DeviceKind.CAST -> CastRenderer(device)
        DeviceKind.DLNA -> DlnaRenderer(device)
        DeviceKind.ROKU -> RokuRenderer(device)
        DeviceKind.AIRPLAY -> AirPlayRenderer(device, AndroidAirPlayStore(context), AirPlayPin::ask)
    }
}

/**
 * 0.77.0: an Apple TV that wants a code shows 4 digits; AniBox asks for them once ([AirPlayPinDialog] on any
 * screen) and remembers the pairing (Android Keystore). No answer within 2 minutes = cancelled.
 */
object AirPlayPin {
    data class Ask(val device: String)

    private val _asking = MutableStateFlow<Ask?>(null)
    val asking: StateFlow<Ask?> = _asking.asStateFlow()
    @Volatile private var waiting: CompletableDeferred<String?>? = null

    suspend fun ask(deviceName: String): String? {
        val d = CompletableDeferred<String?>()
        synchronized(this) {
            waiting?.complete(null)
            waiting = d
            _asking.value = Ask(deviceName)
        }
        return try {
            withTimeoutOrNull(120_000) { d.await() }
        } finally {
            synchronized(this) {
                if (waiting === d) {
                    waiting = null
                    _asking.value = null
                }
            }
        }
    }

    /** The typed code, or null = cancelled. */
    fun answer(pin: String?) {
        synchronized(this) {
            waiting?.complete(pin?.trim()?.takeIf { it.isNotEmpty() })
            waiting = null
            _asking.value = null
        }
    }
}
