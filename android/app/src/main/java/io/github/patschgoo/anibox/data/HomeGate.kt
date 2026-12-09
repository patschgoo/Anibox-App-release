package io.github.patschgoo.anibox.data

import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.net.HomeNet
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import java.net.InetAddress
import java.util.Calendar

/** What Settings shows: at home now, "Home for now" seconds left, the home networks (id, label, added, this one). */
data class HomeGateState(
    val atHome: Boolean = true,
    val known: Boolean = false,
    val forNowLeft: Long = 0,
    val homes: List<HomeGate.Home> = emptyList(),
)

/**
 * 0.66.0 / PC 1.94 (risk check R5): Share my files and the party page answer only at home (or over Tailscale): this
 * device's network is one of the homes ([AppSettings.linkHomeNets], the same list as Always accept's) or "Home for now"
 * hasn't ended. The network is checked in the background at most once a minute, so a request never waits for the
 * router. The first check after the update makes the network of that moment home, so nothing stops at home.
 */
class HomeGate(private val settings: AppSettings, private val ids: () -> List<String>) {
    data class Home(val id: String, val label: String, val added: Long, val here: Boolean)

    @Volatile private var current: List<String> = emptyList()
    @Volatile private var checked = 0L
    @Volatile private var busy = false
    private val _state = MutableStateFlow(HomeGateState())
    val state: StateFlow<HomeGateState> = _state.asStateFlow()

    fun refresh(): List<String> {
        val now = runCatching { ids() }.getOrDefault(emptyList())
        if (!settings.homeGateSeeded && now.isNotEmpty()) {
            settings.linkHomeNets = HomeNet.addHome(now, settings.linkHomeNets)
            settings.homeNetAdded = settings.homeNetAdded + now.filter { it !in settings.homeNetAdded }.associateWith { System.currentTimeMillis() / 1000 }
            settings.homeGateSeeded = true
            DebugLog.i("homegate", "This network counts as home (the first check after the update)")
        }
        current = now
        checked = System.currentTimeMillis()
        busy = false
        publish()
        return now
    }

    private fun maybeRefresh() {
        if (busy || System.currentTimeMillis() - checked < 60_000) return
        busy = true
        Thread({ refresh() }, "anibox-homegate").apply { isDaemon = true }.start()
    }

    fun forNowLeft(now: Long = System.currentTimeMillis() / 1000): Long = maxOf(0L, settings.homeForNowUntil - now)

    fun atHome(): Boolean {
        maybeRefresh()
        if (forNowLeft() > 0) return true
        if (!settings.homeGateSeeded) return true // not checked yet since the update: as before
        return HomeNet.isHome(current, settings.linkHomeNets)
    }

    /** A request from [a] (already a home-network or Tailscale address) may be answered. */
    fun allows(a: InetAddress?): Boolean = a != null && (a.isLoopbackAddress || tailnet(a) || atHome())

    fun publish() {
        val added = settings.homeNetAdded
        _state.value = HomeGateState(
            atHome(), current.isNotEmpty(), forNowLeft(),
            settings.linkHomeNets.map { Home(it, label(it), added[it] ?: 0L, it in current) },
        )
    }

    fun markHome(): Boolean {
        val now = refresh()
        if (now.isEmpty()) return false
        settings.linkHomeNets = HomeNet.addHome(now, settings.linkHomeNets)
        settings.homeNetAdded = settings.homeNetAdded + now.filter { it !in settings.homeNetAdded }.associateWith { System.currentTimeMillis() / 1000 }
        settings.homeForNowUntil = 0
        publish()
        return true
    }

    /** [choice] "hour", "today", "3days" or "off". */
    fun homeForNow(choice: String) {
        settings.homeForNowUntil = if (choice == "off") 0 else until(choice)
        publish()
    }

    fun remove(id: String) {
        settings.linkHomeNets = settings.linkHomeNets.filter { it != id }
        settings.homeNetAdded = settings.homeNetAdded - id
        publish()
    }

    companion object {
        fun tailnet(a: InetAddress): Boolean {
            val b = (a as? Inet4Address)?.address ?: return false
            return (b[0].toInt() and 0xFF) == 100 && (b[1].toInt() and 0xC0) == 64
        }

        /** When "Home for now" ends (Unix seconds): an hour, the end of today here, or three days from [now]. */
        fun until(choice: String, now: Long = System.currentTimeMillis()): Long = when (choice) {
            "hour" -> now / 1000 + 3600
            "3days" -> now / 1000 + 3 * 86400
            "today" -> Calendar.getInstance().apply {
                timeInMillis = now; set(Calendar.HOUR_OF_DAY, 23); set(Calendar.MINUTE, 59); set(Calendar.SECOND, 59); set(Calendar.MILLISECOND, 0)
            }.timeInMillis / 1000
            else -> throw IllegalArgumentException("hour, today or 3days")
        }

        /** "Router 1a2b3c4d" or "Network 192.168.178.0/24", as the PC shows it. */
        fun label(id: String): String = when {
            id.startsWith("router:") -> "Router " + id.removePrefix("router:").replace("-", "").take(8)
            id.startsWith("net:") -> "Network " + id.removePrefix("net:")
            else -> id
        }
    }
}
