package io.github.patschgoo.anibox.net

import io.github.patschgoo.anibox.lists.Transport
import io.github.patschgoo.anibox.lists.Web
import io.github.patschgoo.anibox.sync.QrCode
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Find your AniBoxes through Tailscale (0.56.0 / PC 1.86.0 tsfind.py, map I56): the other AniBoxes on your own Tailscale
 * network show up like the ones on the Wi-Fi, at home or away, and link with one tap.
 *
 * Android's Tailscale app doesn't tell other apps which devices are on the network, so the phone and the Shield list
 * them with an optional read-only Tailscale key ([ApiKey]: an OAuth client with `devices:core:read`, or a plain API
 * key). Without one, the PC (which asks its own Tailscale program) finds and links them. Devices shared in from
 * someone else's network (`isExternal`) are left out. Each address is asked on [HELLO_PORT]: an AniBox answers one
 * line, `{"txt":{…}}`, its Wi-Fi lines (nothing secret; only home and Tailscale addresses get an answer).
 * Shared cases: app/tests/shared/tsfind.json.
 */
object TsFind {
    const val HELLO_PORT = 49655
    const val HELLO_MAX = 4096
    const val ASK_MS = 1_500
    const val MAX_PEERS = 64
    const val API = "https://api.tailscale.com"
    private const val TOKEN_SLACK_MS = 120_000L

    data class Peer(val ip: String, val name: String)

    private fun tsIpv4(addresses: JSONArray?): String {
        if (addresses == null) return ""
        for (i in 0 until addresses.length()) {
            val a = addresses.optString(i).substringBefore('/')
            if (Reach.isTailscale(a) && QrCode.isIpv4(a)) return a
        }
        return ""
    }

    /** From `GET /api/v2/tailnet/-/devices`: the network's own devices (shared-in ones are left out). */
    fun peersFromApi(text: String): List<Peer> {
        val devs = runCatching { JSONObject(text).optJSONArray("devices") }.getOrNull() ?: return emptyList()
        val out = ArrayList<Peer>()
        for (i in 0 until devs.length()) {
            val p = devs.optJSONObject(i) ?: continue
            if (p.optBoolean("isExternal", false)) continue
            val ip = tsIpv4(p.optJSONArray("addresses"))
            if (ip.isNotEmpty()) out += Peer(ip, p.optString("hostname").ifEmpty { p.optString("name") }.take(60))
        }
        return out.take(MAX_PEERS)
    }

    /** The typed or pasted key without spaces; ("", "") when it can't be one (as tsfind.clean_key). */
    fun cleanKey(clientId: String, secret: String): Pair<String, String> {
        val cid = clientId.filterNot { it.isWhitespace() }.take(100)
        val sec = secret.filterNot { it.isWhitespace() }.take(200)
        if (sec.isEmpty() || (cid + sec).any { it.code < 33 || it.code > 126 }) return "" to ""
        return cid to sec
    }

    /** An OAuth client (id + secret: access tokens for an hour at a time) or a plain API key (`tskey-api-…`). */
    class ApiKey(clientId: String, secret: String, private val web: Transport = Web, private val now: () -> Long = System::currentTimeMillis) {
        val clientId: String
        val secret: String
        init { val (c, s) = cleanKey(clientId, secret); this.clientId = c; this.secret = s }
        @Volatile private var token = ""
        @Volatile private var until = 0L
        /** Why the last list failed: "ts_key" (refused) or "ts_unreachable"; "" when it worked. */
        @Volatile var problem = ""

        private fun bearer(): String {
            if (secret.startsWith("tskey-api-") || clientId.isEmpty()) return secret
            if (token.isNotEmpty() && now() < until - TOKEN_SLACK_MS) return token
            fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
            val body = "client_id=${enc(clientId)}&client_secret=${enc(secret)}&grant_type=client_credentials&scope=${enc("devices:core:read")}"
            val r = web.send("POST", "$API/api/v2/oauth/token", mapOf("Content-Type" to "application/x-www-form-urlencoded"), body)
            if (r.code in listOf(400, 401, 403)) { problem = "ts_key"; return "" }
            if (r.code != 200) { problem = "ts_unreachable"; return "" }
            val o = runCatching { JSONObject(r.text) }.getOrNull()
            val t = o?.optString("access_token").orEmpty()
            if (t.isEmpty()) { problem = "ts_unreachable"; return "" }
            token = t
            until = now() + (o!!.optLong("expires_in", 3600).coerceAtLeast(60)) * 1000
            return t
        }

        /** The network's devices, or null (then [problem] says why). Blocking. */
        fun peers(): List<Peer>? {
            if (secret.isEmpty()) { problem = "ts_key"; return null }
            return try {
                val tok = bearer().ifEmpty { return null }
                val r = web.send("GET", "$API/api/v2/tailnet/-/devices", mapOf("Authorization" to "Bearer $tok"), null)
                when {
                    r.code == 401 || r.code == 403 -> { token = ""; problem = "ts_key"; null }
                    r.code != 200 -> { problem = "ts_unreachable"; null }
                    else -> { problem = ""; peersFromApi(r.text) }
                }
            } catch (e: Exception) {
                problem = "ts_unreachable"
                null
            }
        }
    }

    fun helloLine(txt: Map<String, String>): ByteArray = (JSONObject().put("txt", JSONObject(txt)).toString() + "\n").toByteArray(Charsets.UTF_8)

    /** The device one hello line describes, or null. */
    fun parseHello(line: String, address: String): NearbyDevice? {
        val o = runCatching { JSONObject(line.substringBefore('\n')).optJSONObject("txt") }.getOrNull() ?: return null
        val txt = HashMap<String, String>()
        for (k in o.keys()) txt[k] = o.opt(k)?.toString().orEmpty()
        return NearbyInfo.parse(txt, address)?.copy(viaTailscale = true)
    }

    /** The AniBox at [ip], or null. Blocking, at most about [timeoutMs]. */
    fun askOne(ip: String, port: Int = HELLO_PORT, timeoutMs: Int = ASK_MS): NearbyDevice? = try {
        java.net.Socket().use { s ->
            s.connect(java.net.InetSocketAddress(ip, port), timeoutMs)
            s.soTimeout = timeoutMs
            val buf = java.io.ByteArrayOutputStream()
            val input = s.getInputStream()
            val chunk = ByteArray(1024)
            while (buf.size() < HELLO_MAX) {
                val n = input.read(chunk, 0, minOf(chunk.size, HELLO_MAX - buf.size()))
                if (n <= 0) break
                buf.write(chunk, 0, n)
                if (chunk.copyOf(n).contains('\n'.code.toByte())) break
            }
            parseHello(buf.toString("UTF-8"), ip)
        }
    } catch (_: Exception) {
        null
    }

    /** Asks every address at once; leaves out this device ([ownId]). */
    fun find(peers: List<Peer>, ownId: String, ask: (String) -> NearbyDevice? = { askOne(it) }): List<NearbyDevice> {
        val ips = peers.map { it.ip }.filter { Reach.isTailscale(it) }.distinct().take(MAX_PEERS)
        if (ips.isEmpty()) return emptyList()
        val pool = java.util.concurrent.Executors.newFixedThreadPool(minOf(16, ips.size)) { r -> Thread(r, "tsfind").apply { isDaemon = true } }
        try {
            return ips.map { ip -> pool.submit<NearbyDevice?> { ask(ip) } }.mapNotNull { runCatching { it.get() }.getOrNull() }
                .filter { it.id != ownId }
        } finally {
            pool.shutdown()
        }
    }
}

/** Answers "which AniBox are you?" on [TsFind.HELLO_PORT] with this device's Wi-Fi lines (home and Tailscale only). */
class HelloServer(
    private val txt: () -> Map<String, String>?,
    port: Int = TsFind.HELLO_PORT,
    bindLoopback: Boolean = false,
    private val allowed: (java.net.InetAddress) -> Boolean = { NearbyInfo.homePeer(it) },
) {
    private val sock = java.net.ServerSocket().apply {
        reuseAddress = true
        bind(if (bindLoopback) java.net.InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), port) else java.net.InetSocketAddress(port), 16)
    }
    val port: Int = sock.localPort
    @Volatile private var closed = false

    init {
        Thread({ loop() }, "anibox-hello").apply { isDaemon = true }.start()
    }

    private fun loop() {
        while (!closed) {
            val c = try { sock.accept() } catch (_: Exception) { if (closed) return; Thread.sleep(200); continue }
            try {
                c.soTimeout = 2_000
                if (allowed(c.inetAddress)) txt()?.takeIf { it.isNotEmpty() }?.let { t ->
                    c.getOutputStream().apply { write(TsFind.helloLine(t)); flush() }
                }
            } catch (_: Exception) {
            } finally {
                runCatching { c.close() }
            }
        }
    }

    fun close() {
        closed = true
        runCatching { sock.close() }
    }
}
