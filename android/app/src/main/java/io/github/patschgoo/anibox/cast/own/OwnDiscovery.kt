package io.github.patschgoo.anibox.cast.own

import android.content.Context
import android.net.wifi.WifiManager
import io.github.patschgoo.anibox.castkit.discovery.CastDevice
import io.github.patschgoo.anibox.castkit.discovery.MdnsBrowser
import io.github.patschgoo.anibox.castkit.discovery.NsdBrowser
import io.github.patschgoo.anibox.debug.DebugLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * 0.74.0: finds Chromecasts (and TVs and boxes with Chromecast built in, the Shield's own receiver too) on the
 * home network without CastApp: Android's DNS-SD plus castkit's own mDNS browser (CastApp's two ways, together
 * far more reliable than either). Runs while the TV list is open or a cast is starting.
 */
object OwnDiscovery {
    private val _devices = MutableStateFlow<List<CastDevice>>(emptyList())
    val devices: StateFlow<List<CastDevice>> = _devices.asStateFlow()

    private var nsd: NsdBrowser? = null
    private var mdns: MdnsBrowser? = null
    private var lock: WifiManager.MulticastLock? = null
    private var users = 0

    @Synchronized
    fun start(context: Context) {
        users++
        if (users > 1) return
        val app = context.applicationContext
        val own = ownAddresses()
        val found = { d: CastDevice -> add(d, own) }
        try {
            lock = (app.getSystemService(Context.WIFI_SERVICE) as? WifiManager)?.createMulticastLock("anibox-cast")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (e: Exception) {
            DebugLog.w("owncast", "No multicast lock", e)
        }
        nsd = NsdBrowser(app, found).also { it.start() }
        mdns = MdnsBrowser(found).also { it.start(interfaces()) }
        DebugLog.i("owncast", "Looking for Chromecasts")
    }

    @Synchronized
    fun stop() {
        if (users == 0) return
        users--
        if (users > 0) return
        nsd?.stop(); nsd = null
        mdns?.stop(); mdns = null
        try { lock?.release() } catch (_: Exception) {}
        lock = null
    }

    fun find(id: String): CastDevice? = _devices.value.firstOrNull { it.id == id }

    private fun add(d: CastDevice, own: Set<String>) {
        // only TVs (not speakers or groups), and never this device's own receiver (the Shield finds itself)
        if (!d.video || d.group || d.host in own) return
        // 0.76.0: the two browsers find on their own threads: one read-modify-write at a time
        var isNew = false
        _devices.update { list ->
            val i = list.indexOfFirst { it.id == d.id }
            isNew = i < 0
            OwnRules.sorted(if (i >= 0) list.toMutableList().also { it[i] = d } else list + d)
        }
        if (isNew) DebugLog.i("owncast", "Found ${d.name} (${d.model ?: "?"})")
    }

    private fun interfaces(): List<NetworkInterface> = try {
        NetworkInterface.getNetworkInterfaces().toList().filter { n ->
            n.isUp && !n.isLoopback && n.supportsMulticast() && n.inetAddresses.toList().any { it is Inet4Address }
        }
    } catch (_: Exception) {
        emptyList()
    }

    private fun ownAddresses(): Set<String> = try {
        NetworkInterface.getNetworkInterfaces().toList().flatMap { n -> n.inetAddresses.toList().mapNotNull { it.hostAddress?.substringBefore('%') } }.toSet()
    } catch (_: Exception) {
        emptySet()
    }
}
