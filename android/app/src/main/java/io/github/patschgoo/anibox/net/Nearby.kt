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
 * [target]: its sync folder when it has one (the same as its QR code says); its 6-digit code is never announced in
 * any form: while its pairing window is open it announces [salt] and [port], where it checks a typed code live
 * ([NearbyInfo.check], 0.35.2 / PC 1.63.3).
 */
/**
 * 0.48.0 (security review #3): both devices already have linked devices of their own. Nothing is linked; the person
 * leaves the link on one of them first, so no device can move a whole group over to its key (nearby.py BothLinked).
 */
class BothLinked : Exception("both linked")

/** 0.49.0: the link already has as many devices as Max linked devices allows (nearby.py LinkFull). Nothing is linked. */
class LinkFull : Exception("link full")

data class NearbyDevice(
    val id: String,
    val name: String,
    val kind: String,
    val address: String,
    val target: SyncTarget?,
    val version: String = "",
    /** Salt and port of its live code check, and the lines that check covers; empty outside its pairing window. */
    val salt: String = "",
    val port: Int = 0,
    val canon: String = "",
    /** It can pair at all (`pv=3`): without a port now, its "Link a phone or PC" isn't open. */
    val pairable: Boolean = false,
    /** 0.46.0: where it answers "Link with me?" (one-tap linking, [LinkAsk]); 0 = only by its code. */
    val askPort: Int = 0,
    /** 0.55.0: its Plex link key's fingerprint while it links by Plex account ([PlexAccountLink]); "" = none. */
    val plexFp: String = "",
    /** 0.56.0 (I56): found on your Tailscale network ([TsFind]), not on the Wi-Fi. */
    val viaTailscale: Boolean = false,
) {
    val isPc: Boolean get() = kind == NearbyInfo.KIND_PC
    val isTv: Boolean get() = kind == NearbyInfo.KIND_TV
    /** Can a typed code be checked with it now? (Older apps, and closed windows, announce no port.) */
    val canPair: Boolean get() = port > 0 && salt.isNotEmpty()
    /** Can it be asked with one tap? (0.46.0 / PC 1.75.0 and newer.) */
    val canAsk: Boolean get() = askPort > 0
}

/**
 * What AniBox devices tell each other on the home Wi-Fi (multicast DNS, `_anibox._tcp`), the same on the
 * phone, the Shield and the PC (`nearby.py`). TXT keys: v, id, kind (tv/phone/pc), name, ver, pv, salt, pp, and when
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
    /**
     * TXT `pv`: live check over canonical v3 (0.35.2; older apps' announced proofs are never used). 4 (0.41.0):
     * AniBox Link's key only goes over one-time X25519 keys (nearby.py PAIR_VERSION).
     */
    const val PAIR_VERSION = "5" // 5 (0.66.0 / PC 1.94, risk check R2): Link v3 (AES-GCM)
    private val CANON_KEYS = listOf("id", "kind", "name", "host", "share", "path", "addr", "ts", "pc")
    /** A pairing window lives this long (nearby.py PAIR_WINDOW); a new code after it. */
    const val PAIR_WINDOW_MS = 10 * 60 * 1000L
    /** Security review #3: limits against made-up answers (the same as nearby.py). */
    const val MAX_CANDIDATES = 32
    const val MAX_INSTANCES = 8
    const val MAX_VERIFY = 8
    /** Wrong codes one window takes before it closes (nearby.py MAX_WRONG). */
    const val MAX_WRONG = 5
    const val CHECK_MS = 4_000
    /** 0.48.0 (review): a whole check, all lines, never holds the window longer than this (nearby.py CHECK_WHOLE). */
    const val CHECK_WHOLE_MS = 12_000L
    /** Checks answered at the same time (nearby.py MAX_CHECKS). */
    const val MAX_CHECKS = 4
    private const val MAX_LINE = 1024
    private val HEX16 = Regex("[0-9a-f]{16}")
    private val MAC_OK = Regex("[0-9a-f]{32}")
    private val HEX64 = Regex("[0-9a-f]{64}")
    private val SALT_OK = Regex("[0-9A-Za-z]{4,32}")

    fun saltOk(s: String): Boolean = SALT_OK.matches(s)

    const val OK = "ok"
    const val WRONG = "wrong"
    const val UNREACHABLE = "unreachable"
    const val CONFLICT = "conflict"

    /**
     * The candidate with [id] (any id when null) that passes the live check for [typed], and why: [OK], [WRONG],
     * [UNREACHABLE] or [CONFLICT] (two passed but name different folders: neither is used). At most [MAX_VERIFY] asked.
     * Blocking (network): not on the main thread.
     */
    fun matching(found: List<NearbyDevice>, id: String?, typed: String,
                 checker: (NearbyDevice, String, MutableMap<String, ByteArray>) -> String = { d, t, k -> check(d, t, k) }): Pair<NearbyDevice?, String> {
        val cands = found.filter { (id == null || it.id == id) && it.canPair }.distinctBy { Triple(it.address, it.port, it.canon) }.take(MAX_VERIFY)
        val cache = HashMap<String, ByteArray>()
        val results = cands.map { it to checker(it, typed, cache) }
        val fits = results.filter { it.second == OK }.map { it.first }
        if (fits.isNotEmpty()) {
            val f = fits.first()
            return if (fits.all { it.id == f.id && it.target == f.target }) f to OK else null to CONFLICT
        }
        return null to (if (results.any { it.second == WRONG }) WRONG else UNREACHABLE)
    }

    /** K: PBKDF2-HMAC-SHA256 of the 6 digits, salt = [salt] + [id], 32 bytes (nearby.py pair_key). Slow. */
    fun pairKey(secret: String, salt: String, id: String): ByteArray {
        val spec = javax.crypto.spec.PBEKeySpec(secret.filter { it.isDigit() }.toCharArray(), (salt + id).toByteArray(Charsets.UTF_8), PAIR_ITERS, 256)
        return javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    private fun mac(key: ByteArray, text: String): String {
        val m = javax.crypto.Mac.getInstance("HmacSHA256")
        m.init(javax.crypto.spec.SecretKeySpec(key, "HmacSHA256"))
        return m.doFinal(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }.take(32)
    }

    /** m1, sent by the device that wants to link. */
    fun joinMac(key: ByteArray, nj: String, canon: String): String = mac(key, "join|$nj|$canon")

    /** m2, the device's answer once m1 fitted. */
    fun deviceMac(key: ByteArray, nj: String, nd: String, canon: String): String = mac(key, "device|$nj|$nd|$canon")

    /** pv=4: vouches for the joining device's one-time key [ej] (hex), so nobody in between can swap it. */
    fun ephJoinMac(key: ByteArray, nj: String, ej: String): String = mac(key, "link-e|join|$nj|$ej")

    /** pv=4: vouches for both one-time keys in the device's answer. */
    fun ephDeviceMac(key: ByteArray, nj: String, nd: String, ej: String, ed: String): String = mac(key, "link-e|device|$nj|$nd|$ej|$ed")

    fun hex64(s: String): Boolean = HEX64.matches(s)
    fun macOk(s: String): Boolean = MAC_OK.matches(s)

    fun nonce(): String = ByteArray(8).also { java.security.SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

    internal fun readLine(input: java.io.InputStream): String {
        val buf = java.io.ByteArrayOutputStream()
        while (buf.size() < MAX_LINE) {
            val b = input.read()
            if (b < 0 || b == '\n'.code) break
            buf.write(b)
        }
        return buf.toString(Charsets.UTF_8.name())
    }

    /**
     * One line that has to be complete by [deadline] (System.currentTimeMillis), however slowly it trickles in
     * (0.48.0, review: a caller sending one byte every few seconds no longer holds a check open for minutes).
     */
    internal fun readLine(sock: java.net.Socket, deadline: Long): String {
        val input = sock.getInputStream()
        val buf = java.io.ByteArrayOutputStream()
        while (buf.size() < MAX_LINE) {
            val left = deadline - System.currentTimeMillis()
            if (left <= 0) throw java.net.SocketTimeoutException("too slow")
            sock.soTimeout = left.coerceAtMost(CHECK_MS.toLong()).toInt().coerceAtLeast(1)
            val b = input.read()
            if (b < 0 || b == '\n'.code) break
            buf.write(b)
        }
        return buf.toString(Charsets.UTF_8.name())
    }

    /**
     * What the joining device says about its own link (nearby.py offer_line): how many devices it's linked with, and
     * its key only when that's more than none (0.48.0, security review #3).
     */
    fun offerLine(wrap: ByteArray, nj: String, offer: Pair<ByteArray, Int>?): org.json.JSONObject {
        val more = org.json.JSONObject().put("ln", 0)
        // 0.49.0: who is asking, so a device that's linked already isn't counted twice against the limit
        runCatching { myId() }.getOrNull()?.takeIf { WHO_OK.matches(it) }?.let { more.put("who", it) }
        offer?.takeIf { it.first.size == 32 }?.let { (g, n) ->
            more.put("ln", n.coerceAtLeast(0))
            if (n > 0) {
                val (lk, lm) = io.github.patschgoo.anibox.net.link.LinkCrypto.wrapKey(wrap, nj, JOIN_NONCE, g)
                more.put("lk", lk).put("lm", lm)
            }
        }
        return more
    }

    private fun same(a: String, b: String) = java.security.MessageDigest.isEqual(a.toByteArray(Charsets.US_ASCII), b.toByteArray(Charsets.US_ASCII))

    /** The live check of [typed] against [d] (nearby.py check_code): [OK], [WRONG] or [UNREACHABLE]. Blocking. */
    fun check(d: NearbyDevice, typed: String, keys: MutableMap<String, ByteArray> = HashMap(), checkMs: Int = CHECK_MS,
              /** 0.59.0 (shared links): false = this device's own link key never goes out, whatever it has. */
              offerOwn: Boolean = true): String = try {
        val digits = typed.filter { it in '0'..'9' }
        if (digits.length != 6 || !saltOk(d.salt) || d.port !in 1..65535 || !QrCode.isIpv4(d.address)) UNREACHABLE
        else {
            val key = keys.getOrPut("$digits|${d.salt}|${d.id}") { pairKey(digits, d.salt, d.id) }
            val nj = nonce()
            java.net.Socket().use { sock ->
                sock.connect(java.net.InetSocketAddress(d.address, d.port), checkMs)
                sock.soTimeout = checkMs
                // 0.41.0 (pv=4): a one-time X25519 key for AniBox Link's key (nearby.py check_code). This device's own
                // link key is sent only after the other device has proven that it knows the code (m2), and never
                // hidden with the code's key alone: someone who recorded the check could try all 6-digit codes at home.
                val (priv, pub) = io.github.patschgoo.anibox.net.link.LinkCrypto.keypair()
                val ej = io.github.patschgoo.anibox.net.link.LinkCrypto.hex(pub)
                val reqJ = org.json.JSONObject().put("id", d.id).put("nj", nj).put("m1", joinMac(key, nj, d.canon))
                    .put("e", ej).put("me", ephJoinMac(key, nj, ej))
                val req = reqJ.toString() + "\n"
                sock.getOutputStream().apply { write(req.toByteArray(Charsets.US_ASCII)); flush() }
                val ans = org.json.JSONObject(readLine(sock, System.currentTimeMillis() + checkMs).ifEmpty { "{}" })
                val nd = ans.optString("nd")
                val m2 = ans.optString("m2")
                when {
                    ans.optString("err") == "code" -> WRONG
                    HEX16.matches(nd) && MAC_OK.matches(m2) && same(deviceMac(key, nj, nd, d.canon), m2) -> {
                        // the code fitted; the link key's two more lines may still fail (then there's just no key)
                        linkErrors.remove(d.id)
                        try {
                            linkLines(sock, key, nj, nd, priv, ej, ans, offerOwn)?.let { linkKeys[d.id] = it }
                        } catch (_: BothLinked) {
                            linkErrors[d.id] = "both"
                        } catch (_: LinkFull) {
                            linkErrors[d.id] = "full"
                        } catch (_: Exception) {
                            linkErrors[d.id] = "broken" // 0.48.0 (review #2): a dropped line isn't "Link is off there"
                        }
                        OK
                    }
                    else -> WRONG // an answer that doesn't fit: not the device whose code this is
                }
            }
        }
    } catch (_: Exception) {
        UNREACHABLE
    }

    /**
     * The two more lines of a code check that fitted (pv=4, nearby.py _link_lines): this device's link key goes out,
     * the other's comes back, both hidden with K and the X25519 result. Returns the key to use, or null.
     */
    private fun linkLines(sock: java.net.Socket, key: ByteArray, nj: String, nd: String, priv: ByteArray, ej: String, ans: org.json.JSONObject,
                          offerOwn: Boolean = true): ByteArray? {
        val ed = ans.optString("e")
        val me = ans.optString("me")
        if (!HEX64.matches(ed) || !MAC_OK.matches(me) || !same(ephDeviceMac(key, nj, nd, ej, ed), me)) return null
        val theirs = io.github.patschgoo.anibox.net.link.LinkCrypto.unhex(ed) ?: return null
        val wrap = io.github.patschgoo.anibox.net.link.LinkCrypto.wrapSecret(key, io.github.patschgoo.anibox.net.link.LinkCrypto.shared(priv, theirs), nj, nd)
        val more = offerLine(wrap, nj, if (offerOwn) runCatching { linkOffer() }.getOrNull() else null)
        sock.getOutputStream().apply { write((more.toString() + "\n").toByteArray(Charsets.US_ASCII)); flush() }
        val last = org.json.JSONObject(readLine(sock, System.currentTimeMillis() + CHECK_WHOLE_MS).ifEmpty { "{}" })
        if (last.optString("err") == "both") throw BothLinked()
        if (last.optString("err") == "full") throw LinkFull()
        return io.github.patschgoo.anibox.net.link.LinkCrypto.unwrapKey(wrap, nj, nd, last.optString("lk"), last.optString("lm"))
    }

    /** Stands in for the device's nonce when the joining device hides its own link key (nearby.py JOIN_NONCE). */
    const val JOIN_NONCE = "join"

    /** This device's (link key, number of linked devices) to send along with a code check, or null. */
    @Volatile var linkOffer: () -> Pair<ByteArray, Int>? = { null }

    /** 0.49.0: this device's nearby id, sent as "who" with its offer line. */
    @Volatile var myId: () -> String = { "" }
    private val WHO_OK = Regex("[A-Za-z0-9_.:-]{1,64}")

    /** The joining device's nearby id from its offer line, or "" (nearby.py who_of). */
    fun whoOf(more: org.json.JSONObject): String = more.optString("who").takeIf { WHO_OK.matches(it) }.orEmpty()

    /** AniBox Link keys received from code checks that fitted, by device id (taken by whoever uses the device). */
    val linkKeys = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()

    /** 0.48.0: true while no new pairing code shows after too many wrong ones (the link screen says so). */
    val pairLocked = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** 0.48.0: why a code check that fitted brought no key, by device id: "both" or "broken" (taken like [linkKeys]). */
    val linkErrors = java.util.concurrent.ConcurrentHashMap<String, String>()

    @Volatile private var tsCheck = Pair(0L, false)

    /** Whether this device has a Tailscale address of its own (100.64.0.0/10), looked at once a minute. */
    fun tailscaleUp(): Boolean {
        val c = tsCheck
        if (System.currentTimeMillis() - c.first < 60_000) return c.second
        val up = runCatching {
            java.net.NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().any { nif ->
                nif.isUp && nif.inetAddresses.toList().any { it is java.net.Inet4Address && Reach.isTailscale(it.hostAddress.orEmpty()) }
            }
        }.getOrDefault(false)
        tsCheck = Pair(System.currentTimeMillis(), up)
        return up
    }

    /** Is [ip] on the home network (or Tailscale)? Only those may ask this device's live check. */
    fun homePeer(ip: java.net.InetAddress): Boolean {
        val a = if (ip is java.net.Inet6Address && ip.address.size == 16 && (0 until 10).all { ip.address[it] == 0.toByte() } &&
            ip.address[10] == 0xff.toByte() && ip.address[11] == 0xff.toByte()) java.net.InetAddress.getByAddress(ip.address.copyOfRange(12, 16)) else ip
        // 0.48.0 (review): 100.64/10 is also mobile carriers' shared space: it counts only while Tailscale is on here
        if (a is java.net.Inet4Address && Reach.isTailscale(a.hostAddress.orEmpty())) return tailscaleUp()
        return a.isSiteLocalAddress || a.isLinkLocalAddress || a.isLoopbackAddress ||
            (a is java.net.Inet6Address && (a.address[0].toInt() and 0xfe) == 0xfc)
    }

    private val MOBILE_IF = Regex("^(rmnet|ccmni|wwan|pdp|v4-rmnet|seth|ppp)", RegexOption.IGNORE_CASE)

    /**
     * 0.48.0 (review): who may ask "Link with me?": a device on the same /24 as this device's Wi-Fi or wired address
     * (never its mobile data, whose carrier addresses can look private too), loopback, or Tailscale while it's on.
     */
    fun nearPeer(ip: java.net.InetAddress): Boolean {
        if (ip.isLoopbackAddress) return true
        if (ip !is java.net.Inet4Address) return false
        val a = ip.hostAddress.orEmpty()
        if (Reach.isTailscale(a)) return tailscaleUp()
        if (!Reach.isHome(a)) return false
        val net = a.substringBeforeLast('.')
        return runCatching {
            java.net.NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().any { nif ->
                nif.isUp && !MOBILE_IF.containsMatchIn(nif.name.orEmpty()) &&
                    nif.inetAddresses.toList().any { it is java.net.Inet4Address && it.hostAddress.orEmpty().substringBeforeLast('.') == net }
            }
        }.getOrDefault(false)
    }

    /** This device's own pairing code: 6 random digits, shown on its screen only, never announced. */
    fun newSecret(): String = java.security.SecureRandom().nextInt(1_000_000).toString().padStart(6, '0')

    fun newSalt(): String = ByteArray(4).also { java.security.SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

    /** The announced lines the live check covers (nearby.py `canonical`, v3). */
    fun canonical(txt: Map<String, String>): String = (listOf("v3") + CANON_KEYS.map { txt[it].orEmpty() }).joinToString("|")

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

    fun txt(id: String, kind: String, name: String, version: String, target: SyncTarget?, salt: String = "", port: Int = 0, askPort: Int = 0,
            plexFp: String = "", ips: List<String> = emptyList()): Map<String, String> {
        val out = linkedMapOf("v" to "1", "id" to id, "kind" to kind, "name" to name.take(60), "ver" to version.take(20), "pv" to PAIR_VERSION)
        if (target != null && target.path.toByteArray(Charsets.UTF_8).size <= MAX_PATH_BYTES) {
            out["host"] = target.host.take(60)
            out["share"] = target.share.take(80)
            out["path"] = target.path // at most MAX_PATH_BYTES (checked above): never cut, a cut path names another folder
            if (target.address.isNotEmpty()) out["addr"] = target.address
            if (target.tailscale.isNotEmpty()) out["ts"] = target.tailscale
            if (target.pc.isNotEmpty()) out["pc"] = target.pc.take(60)
        }
        if (salt.isNotEmpty() && port > 0) {
            out["salt"] = salt
            out["pp"] = port.toString()
        }
        if (askPort > 0) {
            out["rq2"] = askPort.toString() // 0.46.0: one-tap linking (not part of canonical); 0.48.0: version 2
            if (PlexAccountLink.isFingerprint(plexFp)) out["pk"] = plexFp // 0.55.0: linking by Plex account is on
            // 0.90.0: all its home addresses, so a device on Wi-Fi and cable isn't taken for two (PC: nearby.same_device)
            val home = ips.filter { QrCode.isIpv4(it) && !Reach.isTailscale(it) }.distinct().sorted().take(8)
            if (home.size > 1) out["ips"] = home.joinToString(",")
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
        val pp = txt["pp"].orEmpty().trim()
        var port = if (pp.length in 1..5 && pp.all { it in '0'..'9' }) pp.toInt().takeIf { it in 1..65535 } ?: 0 else 0
        if (!pairable || !saltOk(salt) || port == 0) { salt = ""; port = 0 } // an older app's proof, or odd lines, are never used
        val rq = txt["rq2"].orEmpty().trim() // 0.48.0: "rq" of 0.46/0.47 asks the old way: not used
        val askPort = if (pairable && rq.length in 1..5 && rq.all { it in '0'..'9' }) rq.toInt().takeIf { it in 1..65535 } ?: 0 else 0
        val target = if (host.isNotEmpty() && share.isNotEmpty()) {
            val addr = txt["addr"].orEmpty().trim().takeIf { QrCode.isIpv4(it) }
                // A TV announcing its own drives: where its answer came from is the drives' address. Never for a device
                // that can pair (security review #1): that address isn't in its lines, anyone could answer for it.
                ?: address.takeIf { kind == KIND_TV && !pairable && QrCode.isIpv4(it) && !Reach.isTailscale(it) }.orEmpty()
            SyncTarget(host, share, SyncTarget.cleanPath(txt["path"].orEmpty()), txt["pc"].orEmpty().trim(), addr,
                txt["ts"].orEmpty().trim().takeIf { QrCode.isIpv4(it) && Reach.isTailscale(it) }.orEmpty())
        } else null
        val name = txt["name"].orEmpty().trim().ifEmpty { host.ifEmpty { address } }.take(60)
        return NearbyDevice(id, name, kind, address, target, txt["ver"].orEmpty().take(20),
            salt = salt, port = port, canon = canonical(txt + ("id" to id)), pairable = pairable, askPort = askPort,
            plexFp = txt["pk"].orEmpty().trim().takeIf { askPort > 0 && PlexAccountLink.isFingerprint(it) }.orEmpty())
    }
}

/**
 * Finds the other AniBox devices on the home Wi-Fi and announces this one, while the app is open
 * ([start]/[stop] from the activity). Android's own NsdManager does the multicast DNS.
 */
class Nearby(context: Context, private val own: () -> Own) {
    data class Own(val show: Boolean, val id: String, val kind: String, val name: String, val version: String, val target: SyncTarget?)

    /** AniBox Link's key for a device whose code fitted (made on demand), or null while the link is off. */
    @Volatile var linkKey: (ByteArray?, Int, String) -> ByteArray? = { _, _, _ -> null }

    /** 0.46.0: the port of the one-tap question server while it runs (0 = none); started and stopped with [start]/[stop]. */
    @Volatile var askPort: () -> Int = { 0 }
    /** 0.55.0: the Plex link key's fingerprint to announce ("" while linking by Plex is off). */
    @Volatile var plexFp: () -> String = { "" }
    /** 0.56.0 (I56): your Tailscale network's devices (null = no way to list them here, see [TsFind]). Blocking. */
    @Volatile var tsPeers: () -> List<TsFind.Peer>? = { null }
    @Volatile var askStart: () -> Unit = {}
    @Volatile var askStop: () -> Unit = {}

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
    /** 0.56.0 (I56): AniBoxes found on your Tailscale network, by address. */
    private val byTs = java.util.concurrent.ConcurrentHashMap<String, NearbyDevice>()
    private var hello: HelloServer? = null
    private var tsLoop: Thread? = null

    // -- the pairing window (security review #2): a code only while "Link a phone or PC" is open, a new one each time
    private class Window(val secret: String, val salt: String) { @Volatile var server: PairServer? = null }
    /** What this device announced last: the lines its live check vouches for. */
    @Volatile private var lastTxt: Map<String, String> = emptyMap()
    private var window: Window? = null
    private var holders = 0
    private val _pairCode = MutableStateFlow<String?>(null)
    /** 0.48.0 (security review #5): too many wrong codes: no new code for a while (10 minutes, doubling). */
    private val _pairLocked = NearbyInfo.pairLocked
    private var strikes = 0
    private val unlock = Runnable { synchronized(this) { _pairLocked.value = false; if (holders > 0 && window == null) renewWindow() } }
    /** This device's code while its pairing window is open, else null (then nothing it announces can be paired with). */
    val pairCode: StateFlow<String?> = _pairCode.asStateFlow()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val rotate = Runnable { renewWindow() }
    /** Closing waits a moment, so turning the phone (the dialog is made again) keeps the same code. */
    private val closeLater = Runnable { closeNow() }
    /** The pairing key takes a PBKDF2 (100,000 rounds): made and announced from here, never on the main thread. */
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "nearby-announce").apply { isDaemon = true } }

    /** "Link a phone or PC" is showing: a new code and salt, checked live (for at most 10 minutes, then a new code). */
    @Synchronized
    fun openPairing() {
        main.removeCallbacks(closeLater)
        holders++
        if (window == null && !_pairLocked.value) renewWindow()
    }

    /** It closed: the code and its live check are gone. */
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
        window?.server?.close()
        window = null
        _pairCode.value = null
        worker.execute { refreshNow() }
    }

    /**
     * Too many wrong codes: this code is closed, and no new one shows for 10 minutes, doubling each time (0.48.0,
     * security review #5: each new code used to give a guesser five more tries at once).
     */
    private fun tooManyWrong() = main.post {
        synchronized(this) {
            strikes++
            main.removeCallbacks(rotate)
            window?.server?.close()
            window = null
            _pairCode.value = null
            _pairLocked.value = true
            main.removeCallbacks(unlock)
            main.postDelayed(unlock, (NearbyInfo.PAIR_WINDOW_MS shl (strikes - 1).coerceAtMost(7)).coerceAtMost(86_400_000L))
            worker.execute { refreshNow() }
        }
    }

    /** A device linked with this code (0.48.0, security review #4): the code is used up, a new one shows. */
    private fun linkedWithCode() = main.post { synchronized(this) { strikes = 0; if (window != null) renewWindow() } }

    @Synchronized
    private fun renewWindow() {
        if (holders == 0 || _pairLocked.value) return
        window?.server?.close()
        val w = Window(NearbyInfo.newSecret(), NearbyInfo.newSalt())
        window = w
        _pairCode.value = w.secret
        main.removeCallbacks(rotate)
        main.postDelayed(rotate, NearbyInfo.PAIR_WINDOW_MS)
        worker.execute {
            val own = own().id
            val server = runCatching { PairServer(own, w.secret, w.salt, { NearbyInfo.canonical(lastTxt) }, ::tooManyWrong, linkKey = { o, n, who -> linkKey(o, n, who) },
                onLinked = { sent -> if (sent) linkedWithCode() }) }
                .onFailure { DebugLog.w("nearby", "No live code check on the Wi-Fi", it) }.getOrNull()
            synchronized(this) {
                if (window === w) w.server = server else server?.close()
            }
            refreshNow()
        }
    }

    /** Every answer found by multicast (all candidates per id; see [byName]). */
    fun candidates(): List<NearbyDevice> = byName.values.toList() + byTs.values

    /** 0.56.0 (I56): looks on your Tailscale network once (blocking, a few seconds). */
    fun lookTailscale() {
        val peers = runCatching { tsPeers() }.getOrNull()
        if (peers == null) {
            if (byTs.isNotEmpty()) { byTs.clear(); publish() }
            return
        }
        val got = TsFind.find(peers, own().id)
        byTs.clear()
        for (d in got.take(NearbyInfo.MAX_CANDIDATES)) byTs[d.address] = d
        publish()
    }

    @Synchronized
    fun start() {
        if (running || nsd == null) return
        running = true
        worker.execute { runCatching { askStart() }; refreshNow() }
        browse()
        tsLoop = Thread({
            while (running) {
                runCatching { lookTailscale() }.onFailure { DebugLog.w("nearby", "Tailscale look", it) }
                try { Thread.sleep(45_000) } catch (_: InterruptedException) { return@Thread }
            }
        }, "nearby-tailscale").apply { isDaemon = true; start() }
    }

    @Synchronized
    fun stop() {
        if (!running) return
        running = false
        registration?.let { r -> runCatching { nsd?.unregisterService(r) } }
        registration = null
        tsLoop?.interrupt()
        tsLoop = null
        hello?.close()
        hello = null
        byTs.clear()
        worker.execute { runCatching { askStop() } }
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
        hello?.close() // 0.56.0: nor found through Tailscale
        hello = null
    }

    private fun announce() {
        val o = own()
        if (!o.show) return
        val w = window
        val server = w?.server
        val txt = NearbyInfo.txt(o.id, o.kind, o.name, o.version, o.target, if (server != null) w.salt else "", server?.port ?: 0, askPort(),
            runCatching { plexFp() }.getOrDefault(""),
            io.github.patschgoo.anibox.net.link.LinkWire.localAddresses().mapNotNull { (it as? java.net.Inet4Address)?.hostAddress })
        lastTxt = txt
        if (hello == null) hello = runCatching { HelloServer({ lastTxt.takeIf { own().show } }) }  // 0.56.0 (I56)
            .onFailure { DebugLog.w("nearby", "Can't answer on port ${TsFind.HELLO_PORT}", it) }.getOrNull()
        val info = NsdServiceInfo().apply {
            serviceName = "AniBox on ${o.name}".take(60)
            serviceType = NearbyInfo.TYPE
            port = NearbyInfo.PORT
            for ((k, v) in txt) runCatching { setAttribute(k, v) }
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
        // the Wi-Fi's answer first, one found through Tailscale only when there's none (0.56.0)
        _found.value = (byName.values.toList() + byTs.values).groupBy { it.id }.values.map { all ->
            val same = all.sortedBy { it.viaTailscale }
            same.firstOrNull { it.canPair } ?: same.firstOrNull { it.canAsk } ?: same.first()
        }.sortedBy { it.name.lowercase() }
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

/**
 * Answers live code checks while this device's pairing window is open (nearby.py PairServer): only from the home
 * network, [NearbyInfo.MAX_WRONG] wrong codes and it closes ([onTooMany]). 0.48.0 (review): each check in its own
 * thread with a deadline for all of it, at most [NearbyInfo.MAX_CHECKS] at once; [onLinked] after a key was handed
 * out (true once its line went out, false when it didn't).
 */
class PairServer(
    private val id: String, secret: String, salt: String,
    private val canon: () -> String, private val onTooMany: () -> Unit,
    bindLoopback: Boolean = false,
    private val linkKey: (ByteArray?, Int, String) -> ByteArray? = { _, _, _ -> null },
    private val onLinked: (Boolean) -> Unit = {},
) {
    private val key = NearbyInfo.pairKey(secret, salt, id) // once per window: a check costs one HMAC
    private val sock = if (bindLoopback) java.net.ServerSocket(0, 4, Loopback.V4) else java.net.ServerSocket(0)
    val port: Int = sock.localPort
    private val wrong = java.util.concurrent.atomic.AtomicInteger(0)
    private val slots = java.util.concurrent.Semaphore(NearbyInfo.MAX_CHECKS)
    @Volatile private var closed = false

    init {
        Thread({ loop() }, "anibox-pair").apply { isDaemon = true }.start()
    }

    fun close() {
        closed = true
        runCatching { sock.close() }
    }

    private fun loop() {
        while (!closed) {
            val c = try {
                sock.accept()
            } catch (_: Exception) {
                if (closed) return
                Thread.sleep(200) // a passing error never ends the window
                continue
            }
            if (!NearbyInfo.homePeer(c.inetAddress) || !slots.tryAcquire()) { runCatching { c.close() }; continue }
            Thread({
                try {
                    c.use { answer(it) }
                } catch (_: Exception) {
                    // an odd caller never stops the window
                } finally {
                    slots.release()
                }
            }, "anibox-pair-one").apply { isDaemon = true }.start()
        }
    }

    private fun answer(c: java.net.Socket) {
        val deadline = System.currentTimeMillis() + NearbyInfo.CHECK_WHOLE_MS
        val req = try { org.json.JSONObject(NearbyInfo.readLine(c, deadline)) } catch (_: Exception) { return }
        val nj = req.optString("nj")
        val m1 = req.optString("m1")
        if (closed || req.optString("id") != id || !Regex("[0-9a-f]{16}").matches(nj) || !Regex("[0-9a-f]{32}").matches(m1)) return
        if (wrong.get() >= NearbyInfo.MAX_WRONG) return
        val text = canon()
        val out = c.getOutputStream()
        if (!java.security.MessageDigest.isEqual(NearbyInfo.joinMac(key, nj, text).toByteArray(), m1.toByteArray())) {
            val n = wrong.incrementAndGet()
            out.write("{\"err\":\"code\"}\n".toByteArray(Charsets.US_ASCII))
            out.flush()
            if (n == NearbyInfo.MAX_WRONG) {
                DebugLog.i("nearby", "$n wrong codes: this code is closed")
                close()
                onTooMany()
            }
            return
        }
        val nd = NearbyInfo.nonce()
        val ans = org.json.JSONObject().put("nd", nd).put("m2", NearbyInfo.deviceMac(key, nj, nd, text))
        // 0.41.0 (pv=4): AniBox Link's key is never hidden with the code's key K alone (K comes from 6 digits: someone
        // who recorded the check could try all codes at home). Both devices add a one-time X25519 key, vouched for
        // with K; the link keys travel in two more lines, hidden with K and the X25519 result (nearby.py).
        var wrap: ByteArray? = null
        val ej = req.optString("e")
        val me = req.optString("me")
        if (NearbyInfo.hex64(ej) && NearbyInfo.macOk(me) && java.security.MessageDigest.isEqual(NearbyInfo.ephJoinMac(key, nj, ej).toByteArray(), me.toByteArray())) {
            try {
                val (priv, pub) = io.github.patschgoo.anibox.net.link.LinkCrypto.keypair()
                val theirs = io.github.patschgoo.anibox.net.link.LinkCrypto.unhex(ej)
                if (theirs != null) {
                    wrap = io.github.patschgoo.anibox.net.link.LinkCrypto.wrapSecret(key, io.github.patschgoo.anibox.net.link.LinkCrypto.shared(priv, theirs), nj, nd)
                    val ed = io.github.patschgoo.anibox.net.link.LinkCrypto.hex(pub)
                    ans.put("e", ed).put("me", NearbyInfo.ephDeviceMac(key, nj, nd, ej, ed))
                }
            } catch (_: Exception) {
                wrap = null
            }
        }
        out.write((ans.toString() + "\n").toByteArray(Charsets.US_ASCII))
        out.flush()
        val w = wrap ?: return
        // line 3, from the joining device once it has checked m2: how many devices it's linked with, and its key
        // only when that's more than none (0.48.0)
        val more = try { org.json.JSONObject(NearbyInfo.readLine(c, deadline)) } catch (_: Exception) { return }
        if (closed) return
        val offer = io.github.patschgoo.anibox.net.link.LinkCrypto.unwrapKey(w, nj, NearbyInfo.JOIN_NONCE, more.optString("lk"), more.optString("lm"))
        val count = more.optInt("ln", 0).coerceIn(0, 1000)
        val last = org.json.JSONObject()
        var given = false
        try {
            linkKey(offer, count, NearbyInfo.whoOf(more))?.takeIf { it.size == 32 }?.let { g ->
                val (lk, lm) = io.github.patschgoo.anibox.net.link.LinkCrypto.wrapKey(w, nj, nd, g)
                last.put("lk", lk).put("lm", lm)
                given = true
            }
        } catch (_: BothLinked) {
            last.put("err", "both")
        } catch (_: LinkFull) {
            last.put("err", "full")
        } catch (_: Exception) {
        }
        try {
            out.write((last.toString() + "\n").toByteArray(Charsets.US_ASCII))
            out.flush()
        } catch (e: Exception) {
            if (given) onLinked(false)
            throw e
        }
        if (given) onLinked(true)
    }
}
