package io.github.patschgoo.anibox.cast.own

import android.content.Context
import android.net.wifi.WifiManager
import io.github.patschgoo.anibox.castkit.discovery.CastDevice
import io.github.patschgoo.anibox.castkit.discovery.DeviceKind
import io.github.patschgoo.anibox.castkit.dlna.SsdpBrowser
import io.github.patschgoo.anibox.castkit.render.RokuRenderer
import io.github.patschgoo.anibox.castkit.discovery.MdnsBrowser
import io.github.patschgoo.anibox.castkit.discovery.NsdBrowser
import io.github.patschgoo.anibox.debug.DebugLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * 0.74.0: finds Chromecasts (and TVs and boxes with Chromecast built in, the Shield's own receiver too) on the
 * home network without CastApp: Android's DNS-SD plus castkit's own mDNS browser (CastApp's two ways, together
 * far more reliable than either). Runs while the TV list is open or a cast is starting.
 * 0.77.0: also smart TVs (DLNA, CastApp TV among them) and Roku by SSDP, Apple TVs by mDNS: no CastApp needed.
 */
object OwnDiscovery {
    private val _devices = MutableStateFlow<List<CastDevice>>(emptyList())
    val devices: StateFlow<List<CastDevice>> = _devices.asStateFlow()

    private var nsd: NsdBrowser? = null
    private var mdns: MdnsBrowser? = null
    private var ssdp: SsdpBrowser? = null
    private var roku: SsdpBrowser? = null
    /** Everything found, before one TV that answers in several ways is listed once ([OwnRules.listed]). */
    private val all = LinkedHashMap<String, CastDevice>()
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
        val ifaces = interfaces()
        mdns = MdnsBrowser(found).also { it.start(ifaces) }
        ssdp = SsdpBrowser { location, d -> SsdpBrowser.rendererDevice(location, d)?.let(found) }.also { it.start(ifaces) }
        roku = SsdpBrowser(RokuRenderer.SSDP_TARGET) { location, _ -> RokuRenderer.deviceFrom(location)?.let(found) }.also { it.start(ifaces) }
        DebugLog.i("owncast", "Looking for TVs")
    }

    @Synchronized
    fun stop() {
        if (users == 0) return
        users--
        if (users > 0) return
        nsd?.stop(); nsd = null
        mdns?.stop(); mdns = null
        ssdp?.stop(); ssdp = null
        roku?.stop(); roku = null
        try { lock?.release() } catch (_: Exception) {}
        lock = null
    }

    fun find(id: String): CastDevice? = _devices.value.firstOrNull { it.id == id }

    private fun add(d: CastDevice, own: Set<String>) {
        // only TVs (not speakers or groups), and never this device's own receiver (the Shield finds itself)
        if (!d.video || d.group || d.host in own) return
        // 0.76.0: the browsers find on their own threads: one read-modify-write at a time
        val isNew = synchronized(all) {
            val fresh = d.id !in all
            all[d.id] = d
            _devices.value = OwnRules.listed(all.values.toList())
            fresh
        }
        if (isNew) DebugLog.i("owncast", "Found ${d.name} (${d.kind.name.lowercase()}, ${d.model ?: "?"})")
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
