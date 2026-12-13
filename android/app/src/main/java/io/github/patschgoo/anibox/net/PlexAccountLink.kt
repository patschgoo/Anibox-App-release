package io.github.patschgoo.anibox.net

import io.github.patschgoo.anibox.lists.Answer
import io.github.patschgoo.anibox.lists.Transport
import io.github.patschgoo.anibox.lists.Web
import io.github.patschgoo.anibox.net.link.LinkCrypto
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Link by Plex account (0.55.0 / PC 1.85.0, map I55), the same as the PC's `plexlink.py`: AniBoxes signed into the same
 * Plex account link by themselves.
 *
 * Each device makes a key pair of its own for this and signs into Plex once more with the client id
 * `anibox-link-<fingerprint of its public key>` ([clientId]), which adds one entry "AniBox Link" under Plex → Authorized
 * Devices. Only someone signed into your Plex account can put an entry there, so a device whose key is listed is
 * yours. In a one-tap question ([LinkAsk]) each side sends its public key and proves it holds the private half
 * ([proof]); the other reads its own account's device list (`/devices.xml`, community-documented, not an official API)
 * and only links a listed device. Main account only ([mainAccount]). Shared cases: app/tests/shared/plexlink.json.
 */
object PlexAccountLink {
    const val PLEX_TV = "https://plex.tv"
    const val PRODUCT = "AniBox Link"
    const val CLIENT_PREFIX = "anibox-link-"
    const val LIST_EVERY_MS = 300_000L
    const val LIST_SOON_MS = 60_000L
    const val LIST_OLD_MS = 3_600_000L
    private val FP = Regex("[0-9a-f]{32}")
    private val DEVICE_ID = Regex("<Device\\b[^>]*?\\bclientIdentifier=\"([^\"]*)\"")

    private fun a(s: String) = s.toByteArray(Charsets.US_ASCII)

    fun fingerprint(pub: ByteArray): String =
        LinkCrypto.hex(java.security.MessageDigest.getInstance("SHA-256").digest(a("anibox-plex-link|") + pub).copyOf(16))

    fun clientId(pub: ByteArray): String = CLIENT_PREFIX + fingerprint(pub)

    fun isFingerprint(s: String): Boolean = FP.matches(s)

    /**
     * 0.60.0 (review A6, as the PC's routes_plexlink): devices removed or left behind, by device id ("id:<hex>") and by
     * Plex link key ("fp:<fingerprint>"): never asked or accepted by themselves until they are linked by hand.
     */
    object Blocked {
        /** [map] with [hexIds] added, and the Plex fingerprints [members] (hex id → fp) names for them. */
        fun add(map: JSONObject, hexIds: List<String>, members: JSONObject, now: Long): JSONObject {
            for (id in hexIds) {
                map.put("id:$id", now)
                members.optString(id).takeIf { it.isNotEmpty() }?.let { map.put("fp:$it", now) }
            }
            return map
        }

        /** Takes [hexId] (and [fp]) off [map]; true when something changed. */
        fun remove(map: JSONObject, hexId: String, fp: String = ""): Boolean {
            val a = map.remove("id:$hexId") != null
            val b = fp.isNotEmpty() && map.remove("fp:$fp") != null
            return a || b
        }

        fun has(map: JSONObject, hexId: String, fp: String = ""): Boolean =
            map.has("id:$hexId") || (fp.isNotEmpty() && map.has("fp:$fp"))
    }

    /** Proof for one question ([role] "a" = the asking device, "d" = the asked one), as plexlink.proof. */
    fun proof(myPriv: ByteArray, theirEph: ByteArray, role: String, nj: String, nd: String, ea: String, ed: String): String {
        val s = LinkCrypto.shared(myPriv, theirEph)
        return LinkCrypto.hex(LinkCrypto.hm(s, a("anibox-ask|plex|"), a(role), a("|"), a(nj), a("|"), a(nd), a("|"), a(ea), a("|"), a(ed)))
    }

    fun checkProof(ephPriv: ByteArray, theirPubHex: String, role: String, nj: String, nd: String, ea: String, ed: String, pm: String): Boolean {
        val pub = LinkCrypto.unhex(theirPubHex)?.takeIf { it.size == 32 } ?: return false
        val want = runCatching { proof(ephPriv, pub, role, nj, nd, ea, ed) }.getOrNull() ?: return false
        return java.security.MessageDigest.isEqual(a(want), a(pm))
    }

    /** Only the account's owner: not a managed user, and in a Plex Home only its admin. */
    fun mainAccount(user: JSONObject?): Boolean {
        if (user == null || user.optString("uuid").isEmpty()) return false
        if (user.optBoolean("restricted", false)) return false
        if (user.optBoolean("home", false) && !user.optBoolean("homeAdmin", false)) return false
        return true
    }

    /** The fingerprints of every AniBox Link entry in plex.tv's device list (XML, or JSON). */
    fun fingerprints(body: String): Set<String> {
        val t = body.trimStart()
        val ids: List<String> = if (t.startsWith("{") || t.startsWith("[")) {
            runCatching {
                val arr = if (t.startsWith("[")) JSONArray(t) else JSONObject(t).let { o ->
                    (o.optJSONObject("MediaContainer") ?: o).optJSONArray("Device") ?: JSONArray()
                }
                (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("clientIdentifier") }
            }.getOrDefault(emptyList())
        } else DEVICE_ID.findAll(t).map { it.groupValues[1] }.toList()
        return ids.filter { it.startsWith(CLIENT_PREFIX) && FP.matches(it.removePrefix(CLIENT_PREFIX)) }
            .map { it.removePrefix(CLIENT_PREFIX) }.toSet()
    }

    /** Of two devices that find each other, only the one with the smaller id asks. */
    fun shouldAsk(myId: String, theirId: String): Boolean = myId.isNotEmpty() && theirId.isNotEmpty() && myId < theirId

    /** The plex.tv requests this needs. */
    class Tv(private val cid: String, private val web: Transport = Web, private val base: String = PLEX_TV) {
        private fun headers(token: String? = null, accept: String = "application/json") = buildMap {
            put("Accept", accept)
            put("X-Plex-Client-Identifier", cid)
            put("X-Plex-Product", PRODUCT)
            put("X-Plex-Device-Name", PRODUCT)
            put("X-Plex-Platform", "Android")
            token?.let { put("X-Plex-Token", it) }
        }

        fun pin(): Pair<Long, String> {
            val r = web.send("POST", "$base/api/v2/pins?strong=false", headers(), "")
            if (r.code !in 200..299) throw java.io.IOException("plex.tv answered ${r.code}.")
            val o = JSONObject(r.text)
            return o.optLong("id") to o.optString("code")
        }

        /** The token once the code was typed, "" before; "expired" when the code ran out. */
        fun poll(id: Long, code: String): String {
            val r = web.send("GET", "$base/api/v2/pins/$id?code=${URLEncoder.encode(code, "UTF-8")}", headers(), null)
            if (r.code == 404) return "expired"
            if (r.code !in 200..299) return ""
            return runCatching { JSONObject(r.text).optString("authToken") }.getOrDefault("").takeIf { it != "null" }.orEmpty()
        }

        fun user(token: String): JSONObject? {
            val r = web.send("GET", "$base/api/v2/user", headers(token), null)
            return if (r.code in 200..299) runCatching { JSONObject(r.text) }.getOrNull() else null
        }

        fun devices(token: String): Answer = web.send("GET", "$base/devices.xml", headers(token, "application/xml"), null)
    }

    /** The account's AniBox Link entries, read again every [LIST_EVERY_MS] (an unknown one: at most once a minute). */
    class Account(val token: String, private val tv: Tv, private val now: () -> Long = System::currentTimeMillis) {
        private val lock = Any()
        private var fps: Set<String> = emptySet()
        private var at = Long.MIN_VALUE / 2
        private var tried = Long.MIN_VALUE / 2
        @Volatile var wall = 0L
        @Volatile var problem = ""

        fun refresh(force: Boolean = false): Boolean {
            synchronized(lock) {
                if (!force && now() - tried < LIST_SOON_MS) return now() - at < LIST_OLD_MS
                tried = now()
            }
            val r = try { tv.devices(token) } catch (e: Exception) { problem = "plex_unreachable"; return false }
            if (r.code == 401 || r.code == 403) { problem = "plex_signin"; return false }
            if (r.code !in 200..299) { problem = "plex_unreachable"; return false }
            val got = fingerprints(r.text)
            synchronized(lock) { fps = got; at = now(); wall = System.currentTimeMillis() / 1000; problem = "" }
            return true
        }

        fun listed(fp: String, refresh: Boolean = true): Boolean {
            if (!FP.matches(fp)) return false
            var known: Boolean
            val stale: Boolean
            synchronized(lock) { known = fp in fps; stale = now() - at > LIST_EVERY_MS }
            if ((!known || stale) && refresh) {
                refresh(force = stale && !known)
                synchronized(lock) { known = fp in fps }
            }
            return known
        }

        fun gone(fp: String): Boolean = synchronized(lock) { fp.isNotEmpty() && now() - at < LIST_OLD_MS && fp !in fps }

        fun count(): Int = synchronized(lock) { fps.size }
    }
}
