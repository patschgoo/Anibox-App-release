package io.github.patschgoo.anibox.net

import io.github.patschgoo.anibox.sync.QrCode
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Where an address for a host came from. */
enum class Found(val label: String) {
    LITERAL("typed as an address"),
    SAVED("saved on this phone"),
    PC("from the PC"),
    DNS("from the network's name server"),
    NETBIOS("found by its Windows name"),
    LINK("through AniBox Link"),
}

/** [port]: the SMB port (445), or a local port of AniBox Link that leads to the share host (0.40.0). */
data class Candidate(val address: String, val how: Found, val port: Int = 445)

/**
 * Finds the address of a share's host (the device that holds the files: the Shield, or a PC). The PC
 * knows the Shield by its Windows name ("MEDIABOX"), which Android's name lookup often can't resolve.
 *
 * A device can have two addresses: its home-network one (192.168…, 172.16…, 10…) and its Tailscale one
 * (100.64/10). Both are kept, and the quick ones are tried **at the same time**; whichever answers is
 * used, the home one when both do. So at home it works with Tailscale off, and away from home it works
 * through Tailscale, without typing anything again.
 *
 * Quick, all at once:
 * 1. the host itself when it is an address;
 * 2. the addresses saved on this phone for that host (typed in Settings or at the setup, or the ones
 *    that worked before: one home and one Tailscale address);
 * 3. the addresses the code or library.json gave (home + Tailscale) and what is saved for those.
 *
 * Then one after the other, only for a name: DNS (also "<host>.local"), a NetBIOS name query on the
 * Wi-Fi network. None: the app asks you to type it (and saves it).
 */
class HostResolver(
    private val saved: (String) -> List<String>,
    private val dns: (String) -> List<String>,
    private val netbios: (String) -> String?,
    private val reachable: (String) -> Boolean,
) {
    /** The addresses tried at once: the host if it is one, what is saved, the hints. Each address once. */
    fun quick(host: String, hints: List<String>): List<Candidate> {
        val h = host.trim()
        val out = LinkedHashMap<String, Candidate>()
        fun add(a: String?, how: Found) {
            val t = a?.trim() ?: return
            if (QrCode.isIpv4(t) && t !in out) out[t] = Candidate(t, how)
        }
        if (QrCode.isIpv4(h)) add(h, Found.LITERAL)
        for (a in safe { saved(h) }.orEmpty()) add(a, Found.SAVED)
        val pc = hints.map { it.trim() }.filter { QrCode.isIpv4(it) }
        for (a in pc) add(a, Found.PC)
        for (a in pc) for (s in safe { saved(a) }.orEmpty()) add(s, Found.SAVED)
        return out.values.toList()
    }

    /** The first candidate that answers, or null (then ask for the address). Each address is tried once. */
    fun resolve(host: String, hints: List<String>, skip: Set<String> = emptySet()): Candidate? {
        val h = host.trim()
        val quick = quick(h, hints).filter { it.address !in skip }
        race(quick)?.let { return it }
        if (QrCode.isIpv4(h)) return null
        val tried = quick.mapTo(HashSet(skip)) { it.address }
        val names = if (h.contains('.')) listOf(h) else listOf(h, "$h.local")
        for (n in names) {
            for (a in safe { dns(n) } ?: emptyList()) {
                if (QrCode.isIpv4(a) && tried.add(a) && reachable(a)) return Candidate(a, Found.DNS)
            }
        }
        safe { netbios(h) }?.takeIf { QrCode.isIpv4(it) && tried.add(it) && reachable(it) }?.let { return Candidate(it, Found.NETBIOS) }
        return null
    }

    /**
     * Opens [host] at [first]. An address that answers isn't proof it's the right device: on someone else's Wi-Fi
     * another box can hold the same home address. When the device there says no in a way the wrong device would
     * ([wrongDevice]: the sign-in is refused, it has no such share), the host's other addresses are tried (its
     * Tailscale one). None works: the first answer's problem is the one to show.
     */
    fun <T> openAt(first: Candidate, host: String, hints: List<String>, wrongDevice: (Exception) -> Boolean, open: (Candidate) -> T): Pair<Candidate, T> {
        try {
            return first to open(first)
        } catch (e: Exception) {
            if (!wrongDevice(e)) throw e
            val skip = hashSetOf(first.address)
            repeat(2) {
                val other = resolve(host, hints, skip) ?: throw e
                try {
                    return other to open(other)
                } catch (_: Exception) {
                    skip += other.address
                }
            }
            throw e
        }
    }

    /**
     * Tries [cands] at the same time. A home address that answers wins at once; a Tailscale one that
     * answers first still waits [PREFER_HOME_MS] for a home one (at home with Tailscale on, both answer).
     */
    private fun race(cands: List<Candidate>): Candidate? {
        if (cands.isEmpty()) return null
        if (cands.size == 1) return cands[0].takeIf { safe { reachable(it.address) } == true }
        val done = ExecutorCompletionService<Pair<Candidate, Boolean>>(POOL)
        val futures = cands.map { c -> done.submit { c to (safe { reachable(c.address) } == true) } }
        try {
            var left = cands.size
            var fallback: Candidate? = null
            var deadline = Long.MAX_VALUE
            while (left > 0) {
                val wait = deadline - System.currentTimeMillis()
                val f = if (deadline == Long.MAX_VALUE) done.take() else if (wait <= 0) null else done.poll(wait, TimeUnit.MILLISECONDS)
                if (f == null) break
                left--
                val (c, ok) = try { f.get() } catch (_: Exception) { continue }
                if (!ok) continue
                if (!Reach.isTailscale(c.address)) return c
                if (fallback == null) {
                    fallback = c
                    deadline = System.currentTimeMillis() + PREFER_HOME_MS
                }
            }
            return fallback
        } finally {
            futures.forEach { it.cancel(true) }
        }
    }

    private inline fun <T> safe(block: () -> T): T? = try {
        block()
    } catch (_: Exception) {
        null
    }

    companion object {
        const val PREFER_HOME_MS = 400L
        private val POOL = Executors.newCachedThreadPool { r -> Thread(r, "anibox-reach").apply { isDaemon = true } }
    }
}
