package io.github.patschgoo.anibox.net

import io.github.patschgoo.anibox.net.link.LinkCrypto
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap

/**
 * One-tap linking on the same network (0.46.0 / PC 1.75.0, map I45), the same as the PC's `linkask.py`: tap a device
 * in the list, it asks "Link with <name>?" with 6 check digits both screens show, then the link keys travel as after a
 * typed code. 0.48.0 / PC 1.78.0 (security review #1), version 2: the asking device first sends only a commitment to
 * its key and nonce, so someone in between can't pick keys that make the digits match. Lines (one JSON object each):
 * 1. asker → device `{"t":"ask","v":2,"id","from","name","kind","c"}`
 * 2. device → asker `{"nd","e","wait"}` or `{"err":"busy"|"update"}`
 * 3. asker → device `{"nj","e"}` (checked against `c`)
 * 4. device → asker `{"ok":true}` or `{"err":"declined"|"timeout"|"off"}`
 * 5. asker → device `{"ln"}` plus `{"lk","lm"}` only when `ln` > 0, 6. device → asker `{"lk","lm"}` or `{"err":"off"|"both"|"full"}`.
 * 0.52.0 / PC 1.82.0 (map I51): line 1 may carry `"merge":true` (and `"ln"`, the asker's linked count, for the question):
 * "Put the two links together". VERSION stays 2; an older device ignores it and answers "both". A device that knows it
 * never accepts a merge by itself and hands over its own key (the asker's devices move over), or "full".
 * 0.55.0 / PC 1.85.0 (map I55, [PlexAccountLink]): a device signed into Plex for linking adds `"pk"` (its Plex link key)
 * to line 1 or 2 and proves it with `"pm"` in line 3 (asker) or line 4 (asked device). A device whose key is on this
 * device's own Plex account is accepted by itself; a proof that doesn't hold then ends the question. A question started
 * by itself (`"auto":true`) never asks the person: `{"err":"plex"}` unless accepted at once.
 * Shared cases: app/tests/shared/linkask.json, app/tests/shared/plexlink.json.
 */
object LinkAsk {
    const val ASK_MS = 60_000
    const val LINE_MS = 6_000
    const val DECLINE_PAUSE_MS = 60_000L
    const val MAX_OPEN = 3
    const val VERSION = 2
    private const val MAX_LINE = 1024
    private val HEX16 = Regex("[0-9a-f]{16}")
    private val HEX64 = Regex("[0-9a-f]{64}")

    const val OK = "ok"
    const val DECLINED = "declined"
    const val TIMEOUT = "timeout"
    const val BUSY = "busy"
    const val OFF = "off"
    const val BOTH = "both"
    /** 0.49.0: the link the asked device is in is full. */
    const val FULL = "full"
    const val UPDATE = "update"
    const val CANCELLED = "cancelled"
    const val UNREACHABLE = "unreachable"
    /** 0.55.0: an ask started by itself that wasn't proved on the same Plex account. */
    const val PLEX = "plex"

    private fun a(s: String) = s.toByteArray(Charsets.US_ASCII)

    /** Line 1's commitment to the asking device's nonce and one-time key (linkask.commit). */
    fun commit(nj: String, ea: String): String = LinkCrypto.hex(LinkCrypto.hm(a("anibox-ask|v2|commit"), a(nj), a("|"), a(ea)))

    /** K for an ask: the X25519 result with both nonces and one-time keys (linkask.ask_key). */
    fun askKey(shared: ByteArray, nj: String, nd: String, ea: String, ed: String): ByteArray =
        LinkCrypto.hm(shared, a("anibox-ask|v2|"), a(nj), a("|"), a(nd), a("|"), a(ea), a("|"), a(ed))

    /** The 6 digits both screens show, as "123 456" (linkask.check_digits). */
    fun checkDigits(k: ByteArray): String {
        val h = LinkCrypto.hm(k, a("anibox-ask|check2"))
        val n = ((((h[0].toLong() and 0xff) shl 24) or ((h[1].toLong() and 0xff) shl 16) or ((h[2].toLong() and 0xff) shl 8) or (h[3].toLong() and 0xff)) % 1_000_000).toInt()
        return (n / 1000).toString().padStart(3, '0') + " " + (n % 1000).toString().padStart(3, '0')
    }

    /** Control characters out, at most [limit] characters, never half of an emoji (0.48.0, review). */
    fun cleanText(text: String?, limit: Int = 60): String {
        val t = text.orEmpty().filter { it.code >= 0x20 && it.code != 0x7f }.trim()
        if (t.length <= limit) return t
        val cut = if (Character.isHighSurrogate(t[limit - 1])) limit - 1 else limit
        return t.substring(0, cut)
    }

    /** True = accept by itself, null = ask the person (linkask.auto_accept). */
    fun autoAccept(setting: String, where: String, atHome: () -> Boolean): Boolean? = when {
        setting != "always" -> null
        where == "everywhere" -> true
        else -> if (runCatching(atHome).getOrDefault(false)) true else null
    }

    /**
     * One line at a time, keeping what came after it (two lines can arrive in one piece). 0.48.0 (review): [read]'s
     * time is for the whole line, however slowly it trickles in.
     */
    internal class Lines(private val sock: Socket) {
        private var rest = ByteArray(0)

        fun read(ms: Int = LINE_MS): JSONObject {
            val end = System.currentTimeMillis() + ms
            var data = rest
            while (data.indexOf('\n'.code.toByte()) < 0 && data.size < MAX_LINE) {
                val left = end - System.currentTimeMillis()
                if (left <= 0) { rest = data; throw java.net.SocketTimeoutException("too slow") }
                sock.soTimeout = left.toInt().coerceAtLeast(1)
                val chunk = ByteArray(MAX_LINE)
                val n = try { sock.getInputStream().read(chunk) } catch (e: java.net.SocketTimeoutException) { rest = data; throw e }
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

    /** [plexFp] (0.55.0): the other device proved a Plex link key that is on this device's account. */
    data class Result(val result: String, val key: ByteArray? = null, val plexFp: String = "")

    /** Line 1 (0.52.0: with [merge] it says "put the two links together" and carries the asker's linked count [ln]). */
    fun askLine(id: String, from: String, name: String, kind: String, c: String, merge: Boolean = false, ln: Int = 0): JSONObject =
        JSONObject().put("t", "ask").put("v", VERSION).put("id", id).put("from", from).put("name", cleanText(name))
            .put("kind", kind).put("c", c).apply { if (merge) { put("merge", true); put("ln", maxOf(0, ln)) } }

    /**
     * 0.52.0: the asked device with a merge ask: whether the two links together are too many (1 + its own linked devices + 1 (the asker) +
     * the asker's [askerCount] > [max]; [max] 0 = no limit).
     */
    fun mergeFull(max: Int, ownMembers: Int, askerCount: Int): Boolean = max > 0 && 1 + ownMembers + 1 + maxOf(0, askerCount) > max

    /** A linked device as [twinFull] sees it. */
    data class Linked(val name: String, val kind: String, val connected: Boolean)

    /**
     * 0.53.0 / PC 1.83.0 (shared cases `twin_full` in app/tests/shared/linkask.json): Max linked devices when [name] of
     * [kind] asks to link. A linked device that isn't connected, with the asker's name and kind, is probably its old self
     * (a reinstall) and doesn't count: full = [max] > 0 and 1 + [members] - twins >= [max].
     */
    fun twinFull(max: Int, members: List<Linked>, name: String, kind: String): Boolean {
        if (max <= 0) return false
        val twins = members.count { !it.connected && io.github.patschgoo.anibox.net.link.OldSelf.same(it.name, it.kind, name, kind) }
        return 1 + members.size - twins >= max
    }

    /**
     * Asks a found device to link (blocking, up to about a minute while the other side decides). [onCheck] gets the
     * 6 check digits as soon as they're known. [linkOffer]: this device's (link key, linked count), or null.
     * [cancelled]: the person stopped waiting.
     */
    /** 0.55.0: this device's Plex link key (private, public), and whether a fingerprint is on its account. */
    class Plex(val key: Pair<ByteArray, ByteArray>, val listed: (String) -> Boolean, val auto: Boolean = false)

    /**
     * 0.90.0: [d], or the same device at another address it is announced with, when [d]'s address takes no connection
     * (a device with two network connections, or an address it no longer has). Nothing is sent; blocking.
     */
    fun answering(d: NearbyDevice, all: List<NearbyDevice>, ms: Int = 2_000): NearbyDevice {
        val places = (listOf(d) + all.filter { it.id == d.id && it.canAsk }).distinctBy { it.address to it.askPort }.take(NearbyInfo.MAX_VERIFY)
        if (places.size < 2) return d
        return places.firstOrNull { p ->
            runCatching { Socket().use { it.connect(InetSocketAddress(p.address, p.askPort), ms) } }.isSuccess
        } ?: d
    }

    fun ask(d: NearbyDevice, myId: String, myName: String, myKind: String, linkOffer: Pair<ByteArray, Int>?,
            onCheck: (String) -> Unit = {}, cancelled: () -> Boolean = { false }, merge: Boolean = false, plex: Plex? = null): Result {
        if (!io.github.patschgoo.anibox.sync.QrCode.isIpv4(d.address) || d.askPort !in 1..65535) return Result(UNREACHABLE)
        return try {
            askOn(d, myId, myName, myKind, linkOffer, onCheck, cancelled, merge, if (merge) null else plex)
        } catch (_: Exception) {
            Result(UNREACHABLE)
        }
    }

    private fun askOn(d: NearbyDevice, myId: String, myName: String, myKind: String, linkOffer: Pair<ByteArray, Int>?,
                      onCheck: (String) -> Unit, cancelled: () -> Boolean, merge: Boolean, plex: Plex?): Result {
        Socket().use { s ->
            s.connect(InetSocketAddress(d.address, d.askPort), LINE_MS)
            val lines = Lines(s)
            val (priv, pub) = LinkCrypto.keypair()
            val nj = NearbyInfo.nonce()
            val ea = LinkCrypto.hex(pub)
            val line1 = askLine(d.id, myId, myName, myKind, commit(nj, ea), merge, linkOffer?.second ?: 0)
            if (plex != null) { line1.put("pk", LinkCrypto.hex(plex.key.second)); if (plex.auto) line1.put("auto", true) }
            send(s, line1)
            val ans = lines.read()
            ans.optString("err").takeIf { it == BUSY || it == UPDATE || it == PLEX }?.let { return Result(it) }
            val nd = ans.optString("nd")
            val ed = ans.optString("e")
            if (!HEX16.matches(nd) || !HEX64.matches(ed)) return Result(UNREACHABLE)
            val line3 = JSONObject().put("nj", nj).put("e", ea)
            if (plex != null) line3.put("pm", PlexAccountLink.proof(plex.key.first, LinkCrypto.unhex(ed)!!, "a", nj, nd, ea, ed))
            send(s, line3)
            val shared = LinkCrypto.shared(priv, LinkCrypto.unhex(ed) ?: return Result(UNREACHABLE))
            val k = askKey(shared, nj, nd, ea, ed)
            onCheck(checkDigits(k))
            val end = System.currentTimeMillis() + if (ans.optBoolean("wait")) ASK_MS + 10_000 else LINE_MS
            var verdict = JSONObject()
            while (true) {
                if (cancelled()) return Result(CANCELLED)
                try {
                    verdict = lines.read((end - System.currentTimeMillis()).coerceIn(50, 1000).toInt())
                    break
                } catch (_: java.net.SocketTimeoutException) {
                    if (System.currentTimeMillis() >= end) return Result(TIMEOUT)
                }
            }
            if (!verdict.optBoolean("ok")) {
                val err = verdict.optString("err")
                return Result(if (err in listOf(DECLINED, TIMEOUT, OFF, BUSY)) err else UNREACHABLE)
            }
            // 0.55.0: did the asked device prove a Plex link key on this device's account?
            val their = ans.optString("pk")
            val proved = plex != null && HEX64.matches(their) &&
                PlexAccountLink.checkProof(priv, their, "d", nj, nd, ea, ed, verdict.optString("pm"))
            val fp = if (proved) PlexAccountLink.fingerprint(LinkCrypto.unhex(their)!!) else ""
            val onAccount = fp.isNotEmpty() && plex!!.listed(fp)
            if (plex?.auto == true && !onAccount) return Result(PLEX) // never take a key by itself from anyone else
            val wrap = LinkCrypto.wrapSecret(k, shared, nj, nd)
            send(s, NearbyInfo.offerLine(wrap, nj, linkOffer))
            val last = lines.read()
            last.optString("err").takeIf { it == OFF || it == BOTH || it == FULL }?.let { return Result(it) }
            val g = LinkCrypto.unwrapKey(wrap, nj, nd, last.optString("lk"), last.optString("lm"))
            return if (g != null) Result(OK, g, if (onAccount) fp else "") else Result(UNREACHABLE)
        }
    }

    /**
     * What the asked device shows: who asks, from where, and the 6 digits. 0.52.0: [merge] = it asks to put the two
     * links together, [theirs] = how many devices are linked with it (-1: not said).
     */
    data class Info(val from: String, val name: String, val kind: String, val address: String, val check: String,
                    val merge: Boolean = false, val theirs: Int = -1,
                    /** 0.55.0: the asker's Plex link key (hex), and whether it proved it holds the private half. */
                    val pk: String = "", val plexOk: Boolean = false)

    /**
     * Answers "Link with me?" on the home network (linkask.AskServer). [decide]: true = accept now, false = no,
     * null = ask the person; [prompt] then blocks (at most [ASK_MS]) for true/false/null. [linkKey]: the key to hand
     * over, as for a typed code. [done]: after each question.
     */
    class Server(
        private val id: String,
        private val decide: (Info) -> Boolean?,
        private val prompt: (Info) -> Boolean?,
        private val linkKey: (ByteArray?, Int, String) -> ByteArray?,
        private val done: (Info, Boolean) -> Unit = { _, _ -> },
        bindLoopback: Boolean = false,
        private val homeOnly: (java.net.InetAddress) -> Boolean = NearbyInfo::nearPeer,
        /** 0.52.0: the key to hand over for a merge ask (its own key, or [LinkFull]); null = merges are answered "both". */
        private val mergeKey: ((ByteArray?, Int, String) -> ByteArray?)? = null,
        /** 0.55.0: this device's Plex link key while linking by Plex is on (else null: nothing sent). */
        private val plexKey: () -> Pair<ByteArray, ByteArray>? = { null },
        /** 0.55.0: whether [decide] accepted this asker (by its id) because its key is on the Plex account. */
        private val viaPlex: (String) -> Boolean = { false },
    ) {
        // 0.48.0 (review): IPv4 only, so no endless made-up IPv6 addresses get past the one-question-per-address rule
        private val sock = ServerSocket(0, 4, if (bindLoopback) Loopback.V4 else java.net.InetAddress.getByName("0.0.0.0"))
        val port: Int = sock.localPort
        @Volatile private var closed = false
        private val open = ConcurrentHashMap<String, Long>()
        /** Asker id, and "@" + its address -> when it was declined (0.48.0: a new made-up id doesn't bring it back). */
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
                val c = try {
                    sock.accept()
                } catch (_: Exception) {
                    if (closed) return
                    Thread.sleep(200) // 0.48.0 (review): a passing error never ends the server
                    continue
                }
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

        private fun paused(from: String, ip: String): Boolean {
            val now = System.currentTimeMillis()
            return listOf(from, "@$ip").any { k -> declined[k]?.let { now - it < DECLINE_PAUSE_MS } == true }
        }

        internal fun answer(c: Socket, ip: String) {
            val lines = Lines(c)
            val req = lines.read()
            val from = NearbyInfo.cleanId(req.optString("from"))
            if (closed || req.optString("t") != "ask" || req.optString("id") != id || from.isEmpty() || from == id) return
            val commitment = req.optString("c")
            if (req.optInt("v", 1) != VERSION || !HEX64.matches(commitment)) {
                send(c, JSONObject().put("err", UPDATE)) // an AniBox from before 0.48 / 1.78 asks the old way
                return
            }
            if (paused(from, ip)) { send(c, JSONObject().put("err", BUSY)); return }
            val (priv, pub) = LinkCrypto.keypair()
            val nd = NearbyInfo.nonce()
            val ed = LinkCrypto.hex(pub)
            val kind = req.optString("kind").takeIf { it in listOf(NearbyInfo.KIND_TV, NearbyInfo.KIND_PHONE, NearbyInfo.KIND_PC) } ?: NearbyInfo.KIND_PHONE
            val merge = req.optBoolean("merge", false) && mergeKey != null
            val pk = req.optString("pk").takeIf { HEX64.matches(it) }.orEmpty()
            val auto = req.optBoolean("auto", false) && !merge
            val first = Info(from, cleanText(req.optString("name")).ifEmpty { ip }, kind, ip, "", merge,
                if (merge && req.has("ln")) req.optInt("ln", 0).coerceIn(0, 1000) else -1, pk = pk)
            // 0.52.0: putting two links together is never accepted by itself (Always accept doesn't count)
            var verdict = if (merge) null else decide(first)
            if (auto && verdict != true) { send(c, JSONObject().put("err", PLEX)); return } // 0.55.0: never waits for a person
            val mine = if (pk.isNotEmpty()) plexKey() else null
            val line2 = JSONObject().put("nd", nd).put("e", ed).put("wait", verdict == null)
            if (mine != null) line2.put("pk", LinkCrypto.hex(mine.second))
            send(c, line2)
            val reveal = lines.read()
            val nj = reveal.optString("nj")
            val ea = reveal.optString("e")
            if (!HEX16.matches(nj) || !HEX64.matches(ea) ||
                !java.security.MessageDigest.isEqual(a(commit(nj, ea)), a(commitment))) return // not what line 1 promised
            val shared = LinkCrypto.shared(priv, LinkCrypto.unhex(ea) ?: return)
            val k = askKey(shared, nj, nd, ea, ed)
            val plexOk = pk.isNotEmpty() && PlexAccountLink.checkProof(priv, pk, "a", nj, nd, ea, ed, reveal.optString("pm"))
            val info = first.copy(check = checkDigits(k), plexOk = plexOk)
            if (verdict == true && pk.isNotEmpty() && !plexOk && viaPlex(from)) {
                send(c, JSONObject().put("err", DECLINED)) // named a key on the account but couldn't prove it
                done(info, false)
                return
            }
            if (verdict == null) verdict = prompt(info) // the asker waits for the person meanwhile
            if (verdict != true) {
                if (verdict == false) {
                    val now = System.currentTimeMillis()
                    declined[from] = now
                    declined["@$ip"] = now
                }
                send(c, JSONObject().put("err", if (verdict == false) DECLINED else TIMEOUT))
                done(info, false)
                return
            }
            val ok = JSONObject().put("ok", true)
            if (mine != null) ok.put("pm", PlexAccountLink.proof(mine.first, LinkCrypto.unhex(ea)!!, "d", nj, nd, ea, ed))
            send(c, ok)
            val wrap = LinkCrypto.wrapSecret(k, shared, nj, nd)
            val more = lines.read()
            if (!more.has("ln")) { done(info, false); return } // the asking device left before the end
            val offer = LinkCrypto.unwrapKey(wrap, nj, NearbyInfo.JOIN_NONCE, more.optString("lk"), more.optString("lm"))
            val count = more.optInt("ln", 0).coerceIn(0, 1000)
            val g = try {
                (if (merge) mergeKey!! else linkKey)(offer, count, NearbyInfo.whoOf(more))?.takeIf { it.size == 32 }
            } catch (_: BothLinked) {
                send(c, JSONObject().put("err", BOTH))
                done(info, false)
                return
            } catch (_: LinkFull) {
                send(c, JSONObject().put("err", FULL))
                done(info, false)
                return
            } catch (_: Exception) {
                null
            }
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
