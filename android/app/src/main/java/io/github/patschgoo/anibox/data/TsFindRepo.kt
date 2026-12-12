package io.github.patschgoo.anibox.data

import android.content.Context
import androidx.core.content.edit
import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.net.Secrets
import io.github.patschgoo.anibox.net.TsFind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Find your AniBoxes through Tailscale (0.56.0 / PC 1.86.0 routes_tsfind.py, map I56): the optional read-only Tailscale
 * key (kept with Android Keystore) and the list it gives ([peers], for Nearby). Without a key the phone and the Shield
 * list nothing themselves: the PC finds and links them through its own Tailscale program.
 */
class TsFindRepo(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("tsfind", Context.MODE_PRIVATE)

    /** [problem]: "ts_key" (refused), "ts_unreachable", or ""; [devices]: what the last list held (-1 = not read yet). */
    data class State(val key: Boolean = false, val keyId: String = "", val problem: String = "", val devices: Int = -1)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    @Volatile private var api: TsFind.ApiKey? = null

    init { load(); publish(-1) }

    private fun load() {
        val sec = prefs.getString("secret", "")?.takeIf { it.isNotEmpty() }?.let { runCatching { Secrets.decrypt(it) }.getOrNull() }.orEmpty()
        val cid = prefs.getString("id", "").orEmpty()
        api = if (sec.isNotEmpty()) TsFind.ApiKey(cid, sec) else null
    }

    private fun publish(devices: Int) {
        val k = api
        _state.value = State(k != null, k?.clientId.orEmpty().take(12), k?.problem.orEmpty(), devices)
    }

    /** Saves a key and reads the list once (blocking). Returns null when saved, else what's wrong ("empty", "id"). */
    fun save(clientId: String, secret: String): String? {
        val (cid, sec) = TsFind.cleanKey(clientId, secret)
        if (sec.isEmpty()) return "empty"
        if (cid.isEmpty() && !sec.startsWith("tskey-api-")) return "id"
        prefs.edit(commit = true) { putString("id", cid); putString("secret", Secrets.encrypt(sec)) }
        load()
        DebugLog.i("link", "Tailscale key saved")
        val got = api?.peers()
        publish(got?.size ?: -1)
        return null
    }

    fun forget() {
        prefs.edit(commit = true) { remove("id"); remove("secret") }
        api = null
        publish(-1)
    }

    /** The network's own devices, or null without a key or when Tailscale didn't answer. Blocking. */
    fun peers(): List<TsFind.Peer>? {
        val k = api ?: return null
        val got = k.peers()
        publish(got?.size ?: _state.value.devices)
        return got
    }
}
