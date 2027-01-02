package io.github.patschgoo.anibox.castkit.airplay

import android.content.Context
import androidx.core.content.edit
import io.github.patschgoo.anibox.net.Secrets

/** Apple TV pairings, encrypted with a key from the Android Keystore (AniBox 0.77.0, from CastApp 4.10.1). */
class AndroidAirPlayStore(context: Context) : AirPlayPairingStore {
    private val prefs = context.applicationContext.getSharedPreferences("airplay_pairings", Context.MODE_PRIVATE)

    override fun load(deviceId: String): AirPlayCredentials? =
        prefs.getString(deviceId, null)?.let { Secrets.decrypt(it) }?.takeIf { it.isNotEmpty() }?.let { AirPlayCredentials.fromJson(it) }

    override fun save(deviceId: String, credentials: AirPlayCredentials) {
        prefs.edit { putString(deviceId, Secrets.encrypt(credentials.toJson())) }
    }

    override fun clear(deviceId: String) {
        prefs.edit { remove(deviceId) }
    }
}
