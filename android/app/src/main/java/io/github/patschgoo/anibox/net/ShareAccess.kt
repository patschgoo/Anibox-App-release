package io.github.patschgoo.anibox.net

import io.github.patschgoo.anibox.debug.DebugLog
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

/**
 * The addresses saved per host on this phone (Settings → Host addresses): one home-network address and
 * one Tailscale address each. Remembering one never replaces the other kind.
 */
interface AddressBook {
    /** What is saved for [host] (also when [host] is one of the saved addresses): home first, then Tailscale. */
    fun savedFor(host: String): List<String>
    fun remember(host: String, address: String, how: Found)
}

/**
 * What a connection is for. Each gets its own, so a failed progress write or poster download (which
 * closes the sync connection), a download that drops, or Play on TV never cuts off the episode that is
 * playing here (review R15).
 */
enum class Use { SYNC, PLAYER, DOWNLOAD, CAST, LIVE }

/**
 * Opens and keeps the SMB connections: finds each host's address ([HostResolver]), takes the sign-in
 * for the share ([Credentials]: the share's own, else the host's) and keeps one connection per share.
 */
class ShareAccess(
    private val credentials: Credentials,
    private val addresses: AddressBook,
    private val resolver: HostResolver,
    private val link: () -> Link = { Link.UNKNOWN },
) {
    /**
     * AniBox Link (0.40.0): when no address of a host answers, a linked device that reaches that host's shares
     * (the Shield itself, or the PC at home) carries the connection. Gets the host and its known addresses, gives a
     * local port, or null.
     */
    @Volatile var viaLink: (String, List<String>) -> Int? = { _, _ -> null }

    /**
     * Does this local port of AniBox Link still lead anywhere (0.41.0)? The link gives out new ports each time it
     * starts again (a setting changed, the app came back after a while): a remembered one is then dead.
     */
    @Volatile var linkAlive: (Int) -> Boolean = { true }

    private fun stale(c: Candidate): Boolean = c.how == Found.LINK && !(try { linkAlive(c.port) } catch (_: Exception) { true })

    private val lock = Any()
    private val open = HashMap<String, SmbConnection>()
    /** One lock per connection being made, so two callers at once don't both look up the host and sign in. */
    private val making = HashMap<String, Any>()
    private val resolved = HashMap<String, Candidate>()
    private val notFound = HashMap<String, Long>()
    /** The network the addresses were found on: after a change (Wi-Fi → mobile data, Tailscale on) they're looked up again. */
    private var resolvedOn: Link? = null
    /** The network the sync connections were made on. */
    private var syncOn: Link? = null

    private fun key(host: String, share: String, use: Use) = host.trim().lowercase() + "\\" + share.trim().lowercase() + "#" + use.name

    /**
     * The host's address (the first candidate that answers); throws [SmbProblem] HOST_NOT_FOUND (a name
     * nothing answered for) or NO_ANSWER (an address that doesn't answer), worded by how the phone is
     * connected ([Reach]).
     */
    @Throws(SmbProblem::class)
    fun address(host: String, hints: List<String>): Candidate {
        val h = host.lowercase()
        val now = safeLink()
        synchronized(lock) {
            if (resolvedOn != null && now != resolvedOn) {
                DebugLog.i("shares", "The network changed ($resolvedOn → $now): addresses are looked up again")
                resolved.clear()
                notFound.clear()
            }
            resolvedOn = now
            resolved[h]?.let { if (stale(it)) { resolved.remove(h); null } else it }
        }?.let { return it }
        fun missing() = Reach.notReached(host, safeLink())
        // Looked for in vain a moment ago (each look takes seconds): don't look again right away.
        if (synchronized(lock) { notFound[h] }?.let { System.currentTimeMillis() - it < RETRY_AFTER_MS } == true) throw missing()
        val began = System.currentTimeMillis()
        val c = resolver.resolve(host, hints) ?: try {
            viaLink(host, hints)?.let { Candidate("127.0.0.1", Found.LINK, it) }
        } catch (_: Exception) {
            null
        }
        if (c == null) {
            DebugLog.w("shares", "No address for $host answered (hints ${hints.size}, ${System.currentTimeMillis() - began} ms, ${safeLink()})")
            synchronized(lock) { notFound[h] = System.currentTimeMillis() }
            throw missing()
        }
        DebugLog.i("shares", "$host is at ${c.address} (${c.how}, ${System.currentTimeMillis() - began} ms)")
        synchronized(lock) { notFound.remove(h) }
        if (c.how != Found.LITERAL && c.how != Found.SAVED && c.how != Found.LINK) addresses.remember(host, c.address, c.how)
        synchronized(lock) { resolved[host.lowercase()] = c }
        return c
    }

    /** The address [host] is reached at right now (the one that answered on this network), or null when not looked up yet. */
    fun inUse(host: String): Candidate? {
        val now = safeLink()
        return synchronized(lock) { if (resolvedOn != null && now != resolvedOn) null else resolved[host.trim().lowercase()]?.takeUnless { stale(it) } }
    }

    private fun safeLink(): Link = try {
        link()
    } catch (_: Exception) {
        Link.UNKNOWN
    }

    /** A connection to [share] on [host] for [use] (made on first use, kept for later). */
    @Throws(IOException::class)
    fun connection(host: String, share: String, hints: List<String>, use: Use = Use.SYNC): SmbConnection {
        val k = key(host, share, use)
        if (use == Use.SYNC) dropAfterNetworkChange()
        synchronized(lock) { open[k] }?.let { return it }
        val gate = synchronized(lock) { making.getOrPut(k) { Any() } }
        synchronized(gate) {
            synchronized(lock) { open[k] }?.let { return it }
            return make(k, host, share, hints, use)
        }
    }

    private fun make(k: String, host: String, share: String, hints: List<String>, use: Use): SmbConnection {
        // 0.53.0: no saved sign-in: the password is asked for at once (never a guest sign-in, never tried at every
        // address as if the device were the wrong one)
        val signIn = credentials.forShare(host, share)
            ?: throw SmbConnection.noSignIn(SmbTarget(host, "", share, null))
        val first = address(host, hints)
        // Signed in right away: an address that answers can be another device (the same home address on someone
        // else's Wi-Fi). When that one refuses the sign-in or has no such share, the host's other address is tried.
        val (at, conn) = resolver.openAt(first, host, hints, { (it as? SmbProblem)?.problem in WRONG_DEVICE }) { c ->
            SmbConnection(SmbTarget(host, c.address, share, signIn, c.port)).also { conn ->
                try { conn.share() } catch (e: Exception) { conn.retire(); throw e }
            }
        }
        val address = at.address
        if (at != first) {
            DebugLog.i("shares", "${first.address} answered but isn't $host (sign-in or share refused): using ${at.address}")
            synchronized(lock) { resolved[host.lowercase()] = at }
        }
        DebugLog.i("shares", "New ${use.name.lowercase()} connection to \\\\$host\\$share ($address)")
        synchronized(lock) {
            open[k]?.let { conn.close(); return it }
            open[k] = conn
        }
        return conn
    }

    /**
     * After Wi-Fi ↔ mobile data or Tailscale on/off, sync connections still point at the old address until
     * they fail once: they're closed so the next sync looks the host up again (R26). The player's and Play on
     * TV's connections stay: they reopen by themselves when a read fails.
     */
    private fun dropAfterNetworkChange() {
        val now = safeLink()
        val gone = synchronized(lock) {
            if (syncOn == null || syncOn == now) {
                syncOn = now
                return
            }
            syncOn = now
            open.keys.filter { it.endsWith("#" + Use.SYNC.name) }.mapNotNull { open.remove(it) }
        }
        if (gone.isNotEmpty()) DebugLog.i("shares", "The network changed: ${gone.size} sync connection(s) closed")
        gone.forEach { it.retire() }
    }

    /**
     * Forgets connections and found addresses (after a new sign-in or a new address). [only]: just the
     * connections for that use (a failed sync closes its own, never the player's).
     */
    fun reset(host: String? = null, only: Use? = null) {
        val gone = synchronized(lock) {
            val keys = open.keys.filter {
                (host == null || it.startsWith(host.trim().lowercase() + "\\")) && (only == null || it.endsWith("#" + only.name))
            }
            if (host == null) {
                resolved.clear()
                notFound.clear()
            } else {
                resolved.remove(host.lowercase())
                notFound.remove(host.lowercase())
            }
            keys.mapNotNull { open.remove(it) }
        }
        if (gone.isNotEmpty()) DebugLog.i("shares", "Closed ${gone.size} connection(s)${if (host != null) " to $host" else ""}")
        gone.forEach { it.retire() }
    }

    companion object {
        const val SMB_PORT = 445
        const val RETRY_AFTER_MS = 30_000L
        /** What the wrong device at the right address would say. */
        private val WRONG_DEVICE = setOf(Problem.WRONG_SIGN_IN, Problem.NO_SHARE, Problem.ACCESS_DENIED)

        /** A quick look whether [address] takes connections on the SMB port. */
        fun answers(address: String, timeoutMs: Int = 2500): Boolean = try {
            Socket().use { it.connect(InetSocketAddress(address, SMB_PORT), timeoutMs) }
            true
        } catch (_: IOException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
    }
}
