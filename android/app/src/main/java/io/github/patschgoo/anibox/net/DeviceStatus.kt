package io.github.patschgoo.anibox.net

import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.sync.Episode
import io.github.patschgoo.anibox.sync.Library
import io.github.patschgoo.anibox.sync.ShareInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Where an episode's file is (the device's name) and whether that device answers right now. */
data class EpisodePlace(val name: String, val off: Boolean)

/**
 * Which device holds each file and whether it answers (0.36.0, "Every device a host", step 2). Per share of
 * library.json: a drive plugged in here is there while it's mounted (unplugged = off); a share elsewhere is asked
 * on the SMB port at its known addresses, once per device. A share with no known address counts as there, so
 * nothing greys out by mistake. Checked after every sync and when the app comes back to the front, at most every
 * [MIN_GAP_MS].
 */
class DeviceStatus(private val scope: CoroutineScope, private val hints: (String) -> List<String>) {
    private val _off = MutableStateFlow<Set<String>>(emptySet())
    /** Share ids that didn't answer at the last check. */
    val off: StateFlow<Set<String>> = _off.asStateFlow()
    private val mutex = Mutex()
    @Volatile private var last = 0L

    fun refresh(lib: Library?, force: Boolean = false) {
        if (lib == null) return
        if (!force && System.currentTimeMillis() - last < MIN_GAP_MS) return
        last = System.currentTimeMillis()
        scope.launch(Dispatchers.IO) {
            mutex.withLock {
                val down = check(lib.shares) + hostsDown(lib)
                if (down != _off.value) {
                    DebugLog.i("devices", "Not answering now: ${down.size} of ${lib.shares.size + lib.hosts.size} drive(s) and device(s)")
                    _off.value = down
                }
            }
        }
    }

    private suspend fun check(shares: List<ShareInfo>): Set<String> = kotlinx.coroutines.coroutineScope {
        val down = HashSet<String>()
        val remote = ArrayList<ShareInfo>()
        for (s in shares) {
            when {
                LocalDrives.root(s.share) != null -> Unit // plugged in here and mounted
                isLocalHost(s) -> down += s.id // this device's own drive, not mounted now (unplugged or the enclosure is off)
                else -> remote += s
            }
        }
        val byHost = remote.groupBy { it.host.lowercase() }
        val answers = byHost.map { (_, list) ->
            async {
                val addrs = (list.flatMap { listOf(it.address, it.tailscale) } + hints(list.first().host)).filter { it.isNotEmpty() }.distinct()
                if (addrs.isEmpty()) list to true else list to addrs.any { ShareAccess.answers(it, 1500) }
            }
        }.awaitAll()
        for ((list, ok) in answers) if (!ok) list.forEach { down += it.id }
        down
    }

    /** Devices that share their own files (0.36.0, step 3) and don't answer now (their switch off counts too). */
    private suspend fun hostsDown(lib: Library): Set<String> = kotlinx.coroutines.coroutineScope {
        lib.hosts.filter { it.id != ownHostId }.map { h -> async { h.id to (h.on && HostLink.reach(h) != null) } }.awaitAll()
            .filter { !it.second }.mapTo(HashSet()) { it.first }
    }

    /** This device's own id in hosts (its own shared files are always there). */
    @Volatile var ownHostId: String = ""

    /** A share of this device itself (its own drives are named "External USB drive-…" and read directly). */
    @Volatile var isLocalHost: (ShareInfo) -> Boolean = { false }

    companion object {
        const val MIN_GAP_MS = 60_000L

        /** The device an episode is on: its share's host, or the PC's name for a file only on the PC. */
        fun deviceOf(lib: Library, e: Episode, pcName: String): String =
            e.host?.let { h -> lib.hosts.firstOrNull { it.id == h }?.takeIf { it.kind != "pc" }?.name?.uppercase() }
                ?: if (e.local) pcName else lib.share(e.share)?.host?.uppercase() ?: pcName

        /** The id [off] uses for the device that holds [e]: its host when it shares the file itself, else its share. */
        fun placeId(e: Episode): String = e.host ?: e.share ?: ""

        /** The devices a show's files are on (the tag shows only when there's more than one). */
        fun devicesOf(lib: Library, episodes: List<Episode>, pcName: String): Set<String> =
            episodes.mapTo(HashSet()) { deviceOf(lib, it, pcName) }
    }
}
