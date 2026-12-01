package io.github.patschgoo.anibox.net

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.sync.QrCode
import io.github.patschgoo.anibox.sync.SyncTarget
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors

/**
 * Another AniBox on the home Wi-Fi (the Shield, a phone, the PC): what it announces about itself.
 * [target]: its sync folder when it has one (the same as its QR code says); its 6-digit code is never announced,
 * only a proof that fits it ([verify]).
 */
data class NearbyDevice(
    val id: String,
    val name: String,
    val kind: String,
    val address: String,
    val target: SyncTarget?,
    val version: String = "",
    /** The pairing proof it announces (1.63) and what it covers; empty from older apps and outside its pairing window. */
    val salt: String = "",
    val proof: String = "",
    val canon: String = "",
    /** It can pair at all (`pv=2`): without a proof now, its "Link a phone or PC" isn't open. */
    val pairable: Boolean = false,
) {
    val isPc: Boolean get() = kind == NearbyInfo.KIND_PC
    val isTv: Boolean get() = kind == NearbyInfo.KIND_TV
    /** Can a typed code prove this announcement is the device's own? (Older apps, and closed windows, announce no proof.) */
    val canPair: Boolean get() = proof.isNotEmpty() && salt.isNotEmpty()

    /** Does the code someone typed (the one on that device's screen) fit what it announces? Slow (PBKDF2): not on the main thread. */
    fun verify(typed: String): Boolean = try {
        val digits = typed.filter { it in '0'..'9' }
        if (digits.length != 6 || !NearbyInfo.proofOk(proof) || !NearbyInfo.saltOk(salt)) false
        else java.security.MessageDigest.isEqual(NearbyInfo.proof(digits, salt, id, canon).toByteArray(Charsets.US_ASCII), proof.toByteArray(Charsets.US_ASCII))
    } catch (_: Exception) {
        false
    }
}

/**
 * What AniBox devices tell each other on the home Wi-Fi (multicast DNS, `_anibox._tcp`), the same on the
 * phone, the Shield and the PC (`nearby.py`). TXT keys: v, id, kind (tv/phone/pc), name, ver, salt, proof, and when
 * a sync folder is set: host, share, path, addr, ts, pc. No password, no token: the same as the QR code.
 */
object NearbyInfo {
    const val TYPE = "_anibox._tcp"
    /** mDNS needs a port number; nothing listens on it (the devices only read each other's TXT lines). */
    const val PORT = 49652
    const val KIND_TV = "tv"
    const val KIND_PHONE = "phone"
    const val KIND_PC = "pc"

    /** Rounds of PBKDF2 for the pairing key (the same as nearby.py PAIR_ITERS). */
    const val PAIR_ITERS = 100_000
    /** TXT `pv`: proofs over canonical v2 (security review #1; older v1 proofs are never checked). */
    const val PAIR_VERSION = "2"
    private val CANON_KEYS = listOf("id", "kind", "name", "host", "share", "path", "addr", "ts", "pc")
    /** A pairing window lives this long (nearby.py PAIR_WINDOW); a new code after it. */
    const val PAIR_WINDOW_MS = 10 * 60 * 1000L
    /** Security review #3: limits against made-up answers (the same as nearby.py). */
    const val MAX_CANDIDATES = 32
    const val MAX_INSTANCES = 8
    const val MAX_VERIFY = 8
    private val PROOF_OK = Regex("[0-9a-f]{16}")
    private val SALT_OK = Regex("[0-9A-Za-z]{4,32}")

    fun proofOk(p: String): Boolean = PROOF_OK.matches(p)

    fun saltOk(s: String): Boolean = SALT_OK.matches(s)

    /** The candidate with [id] (any id when null) whose proof fits [typed]; at most [MAX_VERIFY] proofs checked. Slow. */
    fun matching(found: List<NearbyDevice>, id: String?, typed: String): NearbyDevice? {
        val fits = found.filter { (id == null || it.id == id) && it.canPair }.take(MAX_VERIFY).filter { it.verify(typed) }
        // Two answers that fit the code but point to different places: one is made up, so neither is used (1.63.2 re-check #1).
        return fits.firstOrNull()?.takeIf { f -> fits.all { it.id == f.id && it.target == f.target } }
    }

    /** This device's own pairing code: 6 random digits, shown on its screen only, never announced. */
    fun newSecret(): String = java.security.SecureRandom().nextInt(1_000_000).toString().padStart(6, '0')

    fun newSalt(): String = ByteArray(4).also { java.security.SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

    /** The announced lines a proof covers (nearby.py `canonical`). */
    fun canonical(txt: Map<String, String>): String = (listOf("v2") + CANON_KEYS.map { txt[it].orEmpty() }).joinToString("|")

    /**
     * The pairing proof (cross-check of review #3, PC 1.63 / Android 0.35): HMAC-SHA256 over [canon] with a key
     * made from the code by PBKDF2 (salt = [salt] + [id]), first 16 hex digits. Shared cases: app/tests/shared/nearby.json.
     */
    fun proof(secret: String, salt: String, id: String, canon: String): String {
        val spec = javax.crypto.spec.PBEKeySpec(secret.filter { it.isDigit() }.toCharArray(), (salt + id).toByteArray(Charsets.UTF_8), PAIR_ITERS, 256)
        val key = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        val mac = javax.crypto.Mac.getInstance("HmacSHA256")
        mac.init(javax.crypto.spec.SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(canon.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }.take(16)
    }

    /** The old 6-digit code made from the id (before 1.63; only for older devices' screens). */
    fun code(id: String): String {
        var h = 1125899906842597L
        for (c in id) h = 31 * h + c.code
        return (Math.floorMod(h, 1_000_000L)).toString().padStart(6, '0')
    }

    /** "482913" → "482 913" for the screen. */
    fun spaced(code: String): String = if (code.length == 6) code.substring(0, 3) + " " + code.substring(3) else code

    /** Typed codes match with or without spaces. */
    fun sameCode(typed: String, code: String): Boolean = typed.filter { it.isDigit() } == code && code.isNotEmpty()

    /** One TXT line holds at most 255 bytes ("key=value"): a longer folder isn't announced (final review #20). */
    const val MAX_PATH_BYTES = 250

    /** Letters and digits as the PC keeps them in an id (nearby.py: `[0-9A-Za-z]`), final review #27. */
    fun cleanId(text: String): String = text.filter { it in '0'..'9' || it in 'a'..'z' || it in 'A'..'Z' }.take(40)

    private val HOST_OK = Regex("[0-9A-Za-z][0-9A-Za-z._-]{0,62}")
    private val SHARE_BAD = Regex("[\\\\/:?*\"<>|\\x00-\\x1f]")

    /** A host name the PC would open too (no backslash, colon or "?"), final review #3. */
    fun hostOk(host: String): Boolean = HOST_OK.matches(host)

    fun shareOk(share: String): Boolean = share.isNotEmpty() && share != "." && share != ".." && !SHARE_BAD.containsMatchIn(share)

    fun txt(id: String, kind: String, name: String, version: String, target: SyncTarget?, secret: String = "", salt: String = ""): Map<String, String> {
        val out = linkedMapOf("v" to "1", "id" to id, "kind" to kind, "name" to name.take(60), "ver" to version.take(20), "pv" to PAIR_VERSION)
        if (target != null && target.path.toByteArray(Charsets.UTF_8).size <= MAX_PATH_BYTES) {
            out["host"] = target.host.take(60)
            out["share"] = target.share.take(80)
            out["path"] = target.path // at most MAX_PATH_BYTES (checked above): never cut, a cut path names another folder
            if (target.address.isNotEmpty()) out["addr"] = target.address
            if (target.tailscale.isNotEmpty()) out["ts"] = target.tailscale
            if (target.pc.isNotEmpty()) out["pc"] = target.pc.take(60)
        }
        if (secret.isNotEmpty() && salt.isNotEmpty()) {
            out["salt"] = salt
            out["proof"] = proof(secret, salt, id, canonical(out))
        }
        return out
    }

    /** The device a TXT record describes ([address]: where its answer came from), or null when it isn't AniBox's. */
    fun parse(txt: Map<String, String>, address: String): NearbyDevice? {
        val id = cleanId(txt["id"].orEmpty())
        if (id.isEmpty() || (txt["v"]?.toIntOrNull() ?: 1) > 1) return null
        val kind = txt["kind"].orEmpty().takeIf { it == KIND_TV || it == KIND_PHONE || it == KIND_PC } ?: KIND_PHONE
        val host = txt["host"].orEmpty().trim().trim('\\', '/').takeIf { hostOk(it) }.orEmpty()
        val share = txt["share"].orEmpty().trim().trim('\\', '/').takeIf { shareOk(it) }.orEmpty()
        val pairable = txt["pv"] == PAIR_VERSION
        var salt = txt["salt"].orEmpty().trim()
        var proof = txt["proof"].orEmpty().trim()
        if (!pairable || !saltOk(salt) || !proofOk(proof)) { salt = ""; proof = "" } // a v1 or odd proof is never checked
        val target = if (host.isNotEmpty() && share.isNotEmpty()) {
            val addr = txt["addr"].orEmpty().trim().takeIf { QrCode.isIpv4(it) }
                // A TV announcing its own drives: where its answer came from is the drives' address. Never for a device
                // that can pair (security review #1): that address isn't in its proof, anyone could answer for it.
                ?: address.takeIf { kind == KIND_TV && !pairable && QrCode.isIpv4(it) && !Reach.isTailscale(it) }.orEmpty()
            SyncTarget(host, share, SyncTarget.cleanPath(txt["path"].orEmpty()), txt["pc"].orEmpty().trim(), addr,
                txt["ts"].orEmpty().trim().takeIf { QrCode.isIpv4(it) && Reach.isTailscale(it) }.orEmpty())
        } else null
        val name = txt["name"].orEmpty().trim().ifEmpty { host.ifEmpty { address } }.take(60)
        return NearbyDevice(id, name, kind, address, target, txt["ver"].orEmpty().take(20),
            salt = salt, proof = proof, canon = canonical(txt + ("id" to id)), pairable = pairable)
    }
}

/**
 * Finds the other AniBox devices on the home Wi-Fi and announces this one, while the app is open
 * ([start]/[stop] from the activity). Android's own NsdManager does the multicast DNS.
 */
class Nearby(context: Context, private val own: () -> Own) {
    data class Own(val show: Boolean, val id: String, val kind: String, val name: String, val version: String, val target: SyncTarget?)

    private val app = context.applicationContext
    private val nsd: NsdManager? = app.getSystemService(NsdManager::class.java)
    private val wifi: WifiManager? = app.getSystemService(WifiManager::class.java)
    private val resolver = Executors.newSingleThreadExecutor { r -> Thread(r, "nearby").apply { isDaemon = true } }
    private val _found = MutableStateFlow<List<NearbyDevice>>(emptyList())
    val found: StateFlow<List<NearbyDevice>> = _found.asStateFlow()

    private var registration: NsdManager.RegistrationListener? = null
    private var discovery: NsdManager.DiscoveryListener? = null
    private var lock: WifiManager.MulticastLock? = null
    private var running = false
    /**
     * Service name -> what it announced, so a device that leaves the Wi-Fi leaves the list (final review #15). Every
     * answer is kept (at most [NearbyInfo.MAX_CANDIDATES]): a later made-up one with the same id doesn't replace the
     * real one, a typed code is checked against each (security review #3).
     */
    private val byName = java.util.concurrent.ConcurrentHashMap<String, NearbyDevice>()

    // -- the pairing window (security review #2): a code only while "Link a phone or PC" is open, a new one each time
    private class Window(val secret: String, val salt: String)
    private var window: Window? = null
    private var holders = 0
    private val _pairCode = MutableStateFlow<String?>(null)
    /** This device's code while its pairing window is open, else null (then nothing it announces can be paired with). */
    val pairCode: StateFlow<String?> = _pairCode.asStateFlow()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val rotate = Runnable { renewWindow() }
    /** Closing waits a moment, so turning the phone (the dialog is made again) keeps the same code. */
    private val closeLater = Runnable { closeNow() }
    /** The proof takes a PBKDF2 (100,000 rounds): announced from here, never on the main thread. */
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "nearby-announce").apply { isDaemon = true } }

    /** "Link a phone or PC" is showing: a new code and salt, announced with a proof (for at most 10 minutes, then a new code). */
    @Synchronized
    fun openPairing() {
        main.removeCallbacks(closeLater)
        holders++
        if (window == null) renewWindow()
    }

    /** It closed: the code is gone, the announcement carries no proof any more. */
    @Synchronized
    fun closePairing() {
        holders = (holders - 1).coerceAtLeast(0)
        if (holders > 0) return
        main.removeCallbacks(closeLater)
        main.postDelayed(closeLater, 3_000)
    }

    @Synchronized
    private fun closeNow() {
        if (holders > 0) return
        main.removeCallbacks(rotate)
        window = null
        _pairCode.value = null
        worker.execute { refreshNow() }
    }

    @Synchronized
    private fun renewWindow() {
        if (holders == 0) return
        window = Window(NearbyInfo.newSecret(), NearbyInfo.newSalt())
        _pairCode.value = window?.secret
        main.removeCallbacks(rotate)
        main.postDelayed(rotate, NearbyInfo.PAIR_WINDOW_MS)
        worker.execute { refreshNow() }
    }

    /** Every answer found by multicast (all candidates per id; see [byName]). */
    fun candidates(): List<NearbyDevice> = byName.values.toList()

    @Synchronized
    fun start() {
        if (running || nsd == null) return
        running = true
        worker.execute { refreshNow() }
        browse()
    }

    @Synchronized
    fun stop() {
        if (!running) return
        running = false
        registration?.let { r -> runCatching { nsd?.unregisterService(r) } }
        registration = null
        discovery?.let { d -> runCatching { nsd?.stopServiceDiscovery(d) } }
        discovery = null
        runCatching { lock?.release() }
        lock = null
        // Found again on the next start: a device that closed meanwhile isn't offered with its old folder.
        byName.clear()
        _found.value = emptyList()
    }

    /**
     * Asks every address of the home network directly (multicast blocked); blocking, a few seconds. Every different
     * answer is kept (at most [NearbyInfo.MAX_CANDIDATES]), also several for one id (security review #3).
     */
    fun sweep(): List<NearbyDevice> {
        val me = own().id
        return UnicastMdns.sweep(UnicastMdns.ownAddress(app)).mapNotNull { NearbyInfo.parse(it.txt, it.address) }
            .filter { it.id != me }.distinct().take(NearbyInfo.MAX_CANDIDATES)
    }

    /** The sync folder or the setting changed: announce the new lines (off the main thread: the proof is a PBKDF2). */
    fun refresh() = worker.execute { refreshNow() }

    @Synchronized
    private fun refreshNow() {
        if (!running) return
        registration?.let { r -> runCatching { nsd?.unregisterService(r) } }
        registration = null
        announce()
    }

    /** "Show this device" was turned off: stop announcing, keep looking. */
    @Synchronized
    fun hide() {
        registration?.let { r -> runCatching { nsd?.unregisterService(r) } }
        registration = null
    }

    private fun announce() {
        val o = own()
        if (!o.show) return
        val w = window
        val info = NsdServiceInfo().apply {
            serviceName = "AniBox on ${o.name}".take(60)
            serviceType = NearbyInfo.TYPE
            port = NearbyInfo.PORT
            for ((k, v) in NearbyInfo.txt(o.id, o.kind, o.name, o.version, o.target, w?.secret.orEmpty(), w?.salt.orEmpty())) runCatching { setAttribute(k, v) }
        }
        val l = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) = DebugLog.i("nearby", "Shown on the home Wi-Fi")
            override fun onRegistrationFailed(info: NsdServiceInfo, code: Int) = DebugLog.w("nearby", "Couldn't show this device on the Wi-Fi ($code)")
            override fun onServiceUnregistered(info: NsdServiceInfo) {}
            override fun onUnregistrationFailed(info: NsdServiceInfo, code: Int) {}
        }
        try {
            nsd?.registerService(info, NsdManager.PROTOCOL_DNS_SD, l)
            registration = l
        } catch (e: Exception) {
            DebugLog.w("nearby", "Couldn't show this device on the Wi-Fi", e)
        }
    }

    private fun browse() {
        lock = runCatching { wifi?.createMulticastLock("anibox-nearby")?.apply { setReferenceCounted(false); acquire() } }.getOrNull()
        val me = own().id
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) {}
            override fun onDiscoveryStopped(type: String) {}
            override fun onStartDiscoveryFailed(type: String, code: Int) = DebugLog.w("nearby", "Couldn't look for other devices ($code)")
            override fun onStopDiscoveryFailed(type: String, code: Int) {}
            override fun onServiceFound(info: NsdServiceInfo) {
                resolver.execute { resolve(info, me) }
            }
            override fun onServiceLost(info: NsdServiceInfo) {
                byName.remove(info.serviceName) ?: return
                publish()
            }
        }
        try {
            nsd?.discoverServices(NearbyInfo.TYPE, NsdManager.PROTOCOL_DNS_SD, l)
            discovery = l
        } catch (e: Exception) {
            DebugLog.w("nearby", "Couldn't look for other devices", e)
        }
    }

    /** The list on screen: one entry per id (the first that can pair, else any). */
    private fun publish() {
        _found.value = byName.values.groupBy { it.id }.values.map { same -> same.firstOrNull { it.canPair } ?: same.first() }
            .sortedBy { it.name.lowercase() }
    }

    /** One resolve at a time (older Android refuses a second one while one runs). */
    @Suppress("DEPRECATION") // resolveService: the one call that works on every Android version the app runs on
    private fun resolve(info: NsdServiceInfo, me: String, retry: Boolean = true) {
        val done = java.util.concurrent.CountDownLatch(1)
        var failed = false
        try {
            nsd?.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, code: Int) { failed = true; done.countDown() }
                override fun onServiceResolved(info: NsdServiceInfo) {
                    try {
                        val txt = info.attributes.mapValues { (_, v) -> v?.toString(Charsets.UTF_8).orEmpty() }
                        val address = (info.host as? java.net.Inet4Address)?.hostAddress.orEmpty()
                        val d = NearbyInfo.parse(txt, address)
                        if (d != null && d.id != me && (byName.containsKey(info.serviceName) || byName.size < NearbyInfo.MAX_CANDIDATES)) {
                            byName[info.serviceName] = d
                            publish()
                        }
                    } finally {
                        done.countDown()
                    }
                }
            })
            if (!done.await(8, java.util.concurrent.TimeUnit.SECONDS)) failed = true
        } catch (e: Exception) {
            DebugLog.w("nearby", "Couldn't read another device's details", e)
            failed = true
        }
        // One more try a moment later (a busy resolver or a device still starting), final review #15
        if (failed && retry && running) {
            Thread.sleep(1500)
            resolve(info, me, retry = false)
        }
    }
}
