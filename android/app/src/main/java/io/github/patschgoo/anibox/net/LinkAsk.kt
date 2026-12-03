package io.github.patschgoo.anibox.net

import io.github.patschgoo.anibox.net.link.LinkCrypto
import org.json.JSONObject
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap

/**
 * One-tap linking on the same network (0.46.0 / PC 1.75.0, map I45), the same as the PC's `linkask.py`: tap a device
 * in the list, it asks "Link with <name>?" with 4 check digits both screens show, then the link keys travel as after a
 * typed code. Lines (one JSON object each):
 * 1. asker → device `{"t":"ask","id","from","name","kind","nj","e"}`
 * 2. device → asker `{"nd","e","wait"}` or `{"err":"busy"}`
 * 3. device → asker `{"ok":true}` or `{"err":"declined"|"timeout"|"off"}`
 * 4. asker → device `{"lk","lm","ln"}`, 5. device → asker `{"lk","lm"}`.
 * Shared cases: app/tests/shared/linkask.json.
 */
object LinkAsk {
    const val ASK_MS = 60_000
    const val LINE_MS = 6_000
    const val DECLINE_PAUSE_MS = 60_000L
    const val MAX_OPEN = 3
    private const val MAX_LINE = 1024
    private val HEX16 = Regex("[0-9a-f]{16}")
    private val HEX64 = Regex("[0-9a-f]{64}")

    const val OK = "ok"
    const val DECLINED = "declined"
    const val TIMEOUT = "timeout"
    const val BUSY = "busy"
    const val OFF = "off"
    const val UNREACHABLE = "unreachable"

    private fun a(s: String) = s.toByteArray(Charsets.US_ASCII)

    /** K for an ask: the X25519 result with both nonces and one-time keys (linkask.ask_key). */
    fun askKey(shared: ByteArray, nj: String, nd: String, ea: String, ed: String): ByteArray =
        LinkCrypto.hm(shared, a("anibox-ask|v1|"), a(nj), a("|"), a(nd), a("|"), a(ea), a("|"), a(ed))

    /** The 4 digits both screens show (linkask.check_digits). */
    fun checkDigits(k: ByteArray): String {
        val h = LinkCrypto.hm(k, a("anibox-ask|check"))
        val n = ((h[0].toLong() and 0xff) shl 24) or ((h[1].toLong() and 0xff) shl 16) or ((h[2].toLong() and 0xff) shl 8) or (h[3].toLong() and 0xff)
        return (n % 10000).toString().padStart(4, '0')
    }

    fun cleanText(text: String?, limit: Int = 60): String = text.orEmpty().filter { it.code >= 0x20 && it.code != 0x7f }.trim().take(limit)

    /** True = accept by itself, null = ask the person (linkask.auto_accept). */
    fun autoAccept(setting: String, where: String, atHome: () -> Boolean): Boolean? = when {
        setting != "always" -> null
        where == "everywhere" -> true
        else -> if (runCatching(atHome).getOrDefault(false)) true else null
    }

    /** One line at a time, keeping what came after it (two lines can arrive in one piece). */
    internal class Lines(private val input: InputStream) {
        private var rest = ByteArray(0)

        fun read(): JSONObject {
            var data = rest
            while (data.indexOf('\n'.code.toByte()) < 0 && data.size < MAX_LINE) {
                val chunk = ByteArray(MAX_LINE)
                val n = input.read(chunk)
                if (n <= 0) break
                data += chunk.copyOf(n)
            }
            val i = data.indexOf('\n'.code.toByte())
            val line = if (i >= 0) data.copyOf(i) else data
            rest = if (i >= 0) data.copyOfRange(i + 1, data.size) else ByteArray(0)
            return try { JSONObject(String(line, Charsets.UTF_8).ifEmpty { "{}" }) } catch (_: Exception) { JSONObject() }
        }
    }

    internal fun send(s: Socket, o: JSONObject) {
        s.getOutputStream().apply { write((o.toString() + "\n").toByteArray(Charsets.UTF_8)); flush() }
    }

    data class Result(val result: String, val key: ByteArray? = null)

    /**
     * Asks a found device to link (blocking, up to about a minute while the other side decides). [onCheck] gets the
     * 4 check digits as soon as they're known. [linkOffer]: this device's (link key, linked count), or null.
     */
    fun ask(d: NearbyDevice, myId: String, myName: String, myKind: String, linkOffer: Pair<ByteArray, Int>?,
            onCheck: (String) -> Unit = {}): Result {
        if (!io.github.patschgoo.anibox.sync.QrCode.isIpv4(d.address) || d.askPort !in 1..65535) return Result(UNREACHABLE)
        return try {
            askOn(d, myId, myName, myKind, linkOffer, onCheck)
        } catch (_: Exception) {
            Result(UNREACHABLE)
        }
    }

    private fun askOn(d: NearbyDevice, myId: String, myName: String, myKind: String, linkOffer: Pair<ByteArray, Int>?,
                      onCheck: (String) -> Unit): Result {
        Socket().use { s ->
            s.connect(InetSocketAddress(d.address, d.askPort), LINE_MS)
            s.soTimeout = LINE_MS
            val lines = Lines(s.getInputStream())
            val (priv, pub) = LinkCrypto.keypair()
            val nj = NearbyInfo.nonce()
            val ea = LinkCrypto.hex(pub)
            send(s, JSONObject().put("t", "ask").put("id", d.id).put("from", myId).put("name", cleanText(myName))
                .put("kind", myKind).put("nj", nj).put("e", ea))
            val ans = lines.read()
            if (ans.optString("err") == BUSY) return Result(BUSY)
            val nd = ans.optString("nd")
            val ed = ans.optString("e")
            if (!HEX16.matches(nd) || !HEX64.matches(ed)) return Result(UNREACHABLE)
            val shared = LinkCrypto.shared(priv, LinkCrypto.unhex(ed) ?: return Result(UNREACHABLE))
            val k = askKey(shared, nj, nd, ea, ed)
            onCheck(checkDigits(k))
            s.soTimeout = if (ans.optBoolean("wait")) ASK_MS + 10_000 else LINE_MS
            val verdict = lines.read()
            if (!verdict.optBoolean("ok")) {
                val err = verdict.optString("err")
                return Result(if (err in listOf(DECLINED, TIMEOUT, OFF, BUSY)) err else UNREACHABLE)
            }
            s.soTimeout = LINE_MS
            val wrap = LinkCrypto.wrapSecret(k, shared, nj, nd)
            val more = JSONObject()
            linkOffer?.takeIf { it.first.size == 32 }?.let { (g, n) ->
                val (lk, lm) = LinkCrypto.wrapKey(wrap, nj, NearbyInfo.JOIN_NONCE, g)
                more.put("lk", lk).put("lm", lm).put("ln", n)
            }
            send(s, more)
            val last = lines.read()
            if (last.optString("err") == OFF) return Result(OFF)
            val g = LinkCrypto.unwrapKey(wrap, nj, nd, last.optString("lk"), last.optString("lm"))
            return if (g != null) Result(OK, g) else Result(UNREACHABLE)
        }
    }

    /** What the asked device shows: who asks, from where, and the 4 digits. */
    data class Info(val from: String, val name: String, val kind: String, val address: String, val check: String)

    /**
     * Answers "Link with me?" on the home network (linkask.AskServer). [decide]: true = accept now, false = no,
     * null = ask the person; [prompt] then blocks (at most [ASK_MS]) for true/false/null. [linkKey]: the key to hand
     * over, as for a typed code. [done]: after each question.
     */
    class Server(
        private val id: String,
        private val decide: (Info) -> Boolean?,
        private val prompt: (Info) -> Boolean?,
        private val linkKey: (ByteArray?, Int) -> ByteArray?,
        private val done: (Info, Boolean) -> Unit = { _, _ -> },
        bindLoopback: Boolean = false,
        private val homeOnly: (java.net.InetAddress) -> Boolean = NearbyInfo::homePeer,
    ) {
        private val sock = if (bindLoopback) ServerSocket(0, 4, java.net.InetAddress.getLoopbackAddress()) else ServerSocket(0)
        val port: Int = sock.localPort
        @Volatile private var closed = false
        private val open = ConcurrentHashMap<String, Long>()
        private val declined = ConcurrentHashMap<String, Long>()

        init {
            Thread({ loop() }, "anibox-ask").apply { isDaemon = true }.start()
        }

        fun close() {
            closed = true
            runCatching { sock.close() }
        }

        private fun loop() {
            while (!closed) {
                val c = try { sock.accept() } catch (_: Exception) { return }
                val ip = c.inetAddress.hostAddress.orEmpty()
                if (!homeOnly(c.inetAddress)) { runCatching { c.close() }; continue }
                val busy = synchronized(open) {
                    (open.containsKey(ip) || open.size >= MAX_OPEN).also { if (!it) open[ip] = System.currentTimeMillis() }
                }
                if (busy) {
                    runCatching { send(c, JSONObject().put("err", BUSY)) }
                    runCatching { c.close() }
                    continue
                }
                Thread({
                    try {
                        c.use { answer(it, ip) }
                    } catch (_: Exception) {
                        // an odd caller never stops the server
                    } finally {
                        open.remove(ip)
                    }
                }, "anibox-ask-one").apply { isDaemon = true }.start()
            }
        }

        internal fun answer(c: Socket, ip: String) {
            c.soTimeout = LINE_MS
            val lines = Lines(c.getInputStream())
            val req = lines.read()
            val nj = req.optString("nj")
            val ea = req.optString("e")
            val from = NearbyInfo.cleanId(req.optString("from"))
            if (closed || req.optString("t") != "ask" || req.optString("id") != id || from.isEmpty() || from == id ||
                !HEX16.matches(nj) || !HEX64.matches(ea)) return
            declined[from]?.let { if (System.currentTimeMillis() - it < DECLINE_PAUSE_MS) { send(c, JSONObject().put("err", BUSY)); return } }
            val (priv, pub) = LinkCrypto.keypair()
            val shared = LinkCrypto.shared(priv, LinkCrypto.unhex(ea) ?: return)
            val nd = NearbyInfo.nonce()
            val ed = LinkCrypto.hex(pub)
            val k = askKey(shared, nj, nd, ea, ed)
            val kind = req.optString("kind").takeIf { it in listOf(NearbyInfo.KIND_TV, NearbyInfo.KIND_PHONE, NearbyInfo.KIND_PC) } ?: NearbyInfo.KIND_PHONE
            val info = Info(from, cleanText(req.optString("name")).ifEmpty { ip }, kind, ip, checkDigits(k))
            var verdict = decide(info)
            send(c, JSONObject().put("nd", nd).put("e", ed).put("wait", verdict == null))
            if (verdict == null) {
                c.soTimeout = ASK_MS + LINE_MS
                verdict = prompt(info)
                c.soTimeout = LINE_MS
            }
            if (verdict != true) {
                if (verdict == false) declined[from] = System.currentTimeMillis()
                send(c, JSONObject().put("err", if (verdict == false) DECLINED else TIMEOUT))
                done(info, false)
                return
            }
            send(c, JSONObject().put("ok", true))
            val wrap = LinkCrypto.wrapSecret(k, shared, nj, nd)
            val more = lines.read()
            val offer = LinkCrypto.unwrapKey(wrap, nj, NearbyInfo.JOIN_NONCE, more.optString("lk"), more.optString("lm"))
            val count = more.optInt("ln", 0).coerceIn(0, 1000)
            val g = runCatching { linkKey(offer, count) }.getOrNull()?.takeIf { it.size == 32 }
            if (g == null) {
                send(c, JSONObject().put("err", OFF))
                done(info, false)
                return
            }
            val (lk, lm) = LinkCrypto.wrapKey(wrap, nj, nd, g)
            send(c, JSONObject().put("lk", lk).put("lm", lm))
            done(info, true)
        }
    }
}
