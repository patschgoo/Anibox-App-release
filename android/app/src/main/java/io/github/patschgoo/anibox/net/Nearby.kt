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
    /** The pairing proof it announces (1.63) and what it covers; empty from older apps. */
    val salt: String = "",
    val proof: String = "",
    val canon: String = "",
) {
    val isPc: Boolean get() = kind == NearbyInfo.KIND_PC
    val isTv: Boolean get() = kind == NearbyInfo.KIND_TV
    /** Can a typed code prove this announcement is the device's own? (Older apps announce no proof.) */
    val canPair: Boolean get() = proof.isNotEmpty() && salt.isNotEmpty()

    /** Does the code someone typed (the one on that device's screen) fit what it announces? Slow (PBKDF2): not on the main thread. */
    fun verify(typed: String): Boolean {
        val digits = typed.filter { it.isDigit() }
        if (digits.length != 6 || !canPair) return false
        return java.security.MessageDigest.isEqual(NearbyInfo.proof(digits, salt, id, canon).toByteArray(), proof.toByteArray())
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
    private val CANON_KEYS = listOf("id", "kind", "host", "share", "path", "addr", "ts", "pc")

    /** This device's own pairing code: 6 random digits, shown on its screen only, never announced. */
    fun newSecret(): String = java.security.SecureRandom().nextInt(1_000_000).toString().padStart(6, '0')

    fun newSalt(): String = ByteArray(4).also { java.security.SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

    /** The announced lines a proof covers (nearby.py `canonical`). */
    fun canonical(txt: Map<String, String>): String = (listOf("v1") + CANON_KEYS.map { txt[it].orEmpty() }).joinToString("|")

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
        val out = linkedMapOf("v" to "1", "id" to id, "kind" to kind, "name" to name.take(60), "ver" to version.take(20))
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
        val target = if (host.isNotEmpty() && share.isNotEmpty()) {
            val addr = txt["addr"].orEmpty().trim().takeIf { QrCode.isIpv4(it) }
                // A TV announcing its own drives: where its answer came from is the drives' address.
                ?: address.takeIf { kind == KIND_TV && QrCode.isIpv4(it) && !Reach.isTailscale(it) }.orEmpty()
            SyncTarget(host, share, SyncTarget.cleanPath(txt["path"].orEmpty()), txt["pc"].orEmpty().trim(), addr,
                txt["ts"].orEmpty().trim().takeIf { QrCode.isIpv4(it) && Reach.isTailscale(it) }.orEmpty())
        } else null
        val name = txt["name"].orEmpty().trim().ifEmpty { host.ifEmpty { address } }
        return NearbyDevice(id, name, kind, address, target, txt["ver"].orEmpty(),
            salt = txt["salt"].orEmpty().take(16), proof = txt["proof"].orEmpty().take(16).lowercase(), canon = canonical(txt + ("id" to id)))
    }
}

/**
 * Finds the other AniBox devices on the home Wi-Fi and announces this one, while the app is open
 * ([start]/[stop] from the activity). Android's own NsdManager does the multicast DNS.
 */
class Nearby(context: Context, private val own: () -> Own) {
    data class Own(val show: Boolean, val id: String, val kind: String, val name: String, val version: String, val target: SyncTarget?,
                   val secret: String = "", val salt: String = "")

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
    /** Service name -> device id, so a device that leaves the Wi-Fi leaves the list (final review #15). */
    private val names = java.util.concurrent.ConcurrentHashMap<String, String>()

    @Synchronized
    fun start() {
        if (running || nsd == null) return
        running = true
        announce()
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
        names.clear()
        _found.value = emptyList()
    }

    /** Asks every address of the home network directly (multicast blocked); blocking, a few seconds. */
    fun sweep(): List<NearbyDevice> {
        val me = own().id
        return UnicastMdns.sweep().mapNotNull { NearbyInfo.parse(it.txt, it.address) }.filter { it.id != me }.distinctBy { it.id }
    }

    /** The sync folder or the setting changed: announce the new lines. */
    @Synchronized
    fun refresh() {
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
        val info = NsdServiceInfo().apply {
            serviceName = "AniBox on ${o.name}".take(60)
            serviceType = NearbyInfo.TYPE
            port = NearbyInfo.PORT
            for ((k, v) in NearbyInfo.txt(o.id, o.kind, o.name, o.version, o.target, o.secret, o.salt)) runCatching { setAttribute(k, v) }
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
                val id = names.remove(info.serviceName) ?: return
                if (id !in names.values) _found.value = _found.value.filter { it.id != id }
            }
        }
        try {
            nsd?.discoverServices(NearbyInfo.TYPE, NsdManager.PROTOCOL_DNS_SD, l)
            discovery = l
        } catch (e: Exception) {
            DebugLog.w("nearby", "Couldn't look for other devices", e)
        }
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
                        if (d != null && d.id != me) {
                            names[info.serviceName] = d.id
                            _found.value = (_found.value.filter { it.id != d.id } + d).sortedBy { it.name.lowercase() }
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
