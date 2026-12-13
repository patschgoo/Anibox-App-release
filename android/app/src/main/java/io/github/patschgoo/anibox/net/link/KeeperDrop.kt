package io.github.patschgoo.anibox.net.link

import org.json.JSONArray
import org.json.JSONObject

/**
 * 0.54.0 / PC 1.84.0 (uninstall follow-ups, point 3, map I54): **Stop using a key keeper** that is gone for good. The
 * wire is docs/keeper-drop-wire.md (PC `linkdrop.py`, `linkcrypto.keeper_drop_proof`); all of its encoding on this
 * side is here. Shared cases: app/tests/shared/keeperdrop.json. Old devices ignore all of it.
 *
 * S = the starter (not the keeper), K = the keeper, M = each other linked device, P = the pair key of S and M.
 * - Ask S → M (F_KEEPER): `{"ask":"drop","ts","ids":[K],"m"}`, m = keeper_ask_proof(P, "drop", S, M, ts, [K]).
 * - Digits on both screens: keeper_check(P, S, M, ts).
 * - Answer M → S: `{"answer":"yes"|"no"|"keeper_here","ts","drop":K,"m"}`, m = keeper_ask_proof(P, word, M, S, ts, [K]).
 * - New key S → M (KEY frame): `"drop": {"k": K, "ts": M's ask ts, "dp"}`, dp = keeper_drop_proof(P, S, M, ts, K, G').
 */
object KeeperDrop {
    const val KIND = "drop"
    const val DAY = 86_400L
    /** The keeper not connected for this long before a device may stop using it. */
    const val GONE_DAYS = 7
    /** How long the starter keeps the drop, and a device its yes ("dropok"). */
    const val KEEP_S = 30L * DAY
    /** How long an ask waits on the receiving device's screen (a newer ask from the same starter replaces it). */
    const val ASK_MS = DAY * 1000

    /**
     * Why this device ([me]) may not start ("" = it may): "no_keeper", "keeper_self", "running", "keeper_here"
     * (connected to it now), "too_soon" (seen within 7 days, counted from max(keeper last seen, this version's first start)).
     */
    fun startProblem(keeper: String, me: String, keeperConnected: Boolean, keeperSeenS: Long, firstStartS: Long, nowS: Long,
                     running: Boolean = false): String = when {
        keeper.isEmpty() -> "no_keeper"
        keeper == me -> "keeper_self"
        running -> "running"
        keeperConnected -> "keeper_here"
        !LinkStale.stale(nowS, keeperSeenS, firstStartS, false, GONE_DAYS) -> "too_soon"
        else -> ""
    }

    /**
     * What a device ([me], its keeper [keeperHere], "" = none) does with a drop ask from [asker] naming [askedKeeper]:
     * "ask" (its person Accepts or Declines with the 6 digits), "yes" / "no" / "keeper_here" (answered at once), or ""
     * (ignored).
     */
    fun reply(me: String, asker: String, askedKeeper: String, keeperHere: String, keeperConnected: Boolean): String = when {
        askedKeeper.isEmpty() || asker == me || me == askedKeeper || asker == askedKeeper -> ""
        keeperHere.isEmpty() -> "yes" // no keeper here: nothing to agree to, it takes keys as without one
        keeperHere != askedKeeper -> "no" // another keeper here: the starter's picture is wrong
        keeperConnected -> "keeper_here"
        else -> "ask"
    }

    fun check(pair: ByteArray, starter: ByteArray, receiver: ByteArray, ts: Long): String = LinkCrypto.keeperCheck(pair, starter, receiver, ts)

    fun askProof(pair: ByteArray, starter: ByteArray, receiver: ByteArray, ts: Long, keeper: ByteArray): ByteArray =
        LinkCrypto.keeperAskProof(pair, KIND, starter, receiver, ts, listOf(keeper))

    fun answerProof(pair: ByteArray, word: String, receiver: ByteArray, starter: ByteArray, ts: Long, keeper: ByteArray): ByteArray =
        LinkCrypto.keeperAskProof(pair, word, receiver, starter, ts, listOf(keeper))

    /** keeper_drop_proof: binds the new group key [g] to [receiver]'s Accept of [starter]'s ask [ts]. */
    fun dropProof(pair: ByteArray, starter: ByteArray, receiver: ByteArray, ts: Long, keeper: ByteArray, g: ByteArray): ByteArray =
        LinkCrypto.hm(pair, "anibox-link|keeper|drop|".toByteArray(Charsets.US_ASCII), starter, receiver,
            java.nio.ByteBuffer.allocate(8).putLong(ts).array(), keeper, g).copyOf(16)

    fun ask(ts: Long, keeper: ByteArray, m: ByteArray): JSONObject =
        JSONObject().put("ask", KIND).put("ts", ts).put("ids", JSONArray().put(LinkCrypto.hex(keeper))).put("m", LinkCrypto.hex(m))

    fun answer(word: String, ts: Long, keeper: ByteArray, m: ByteArray): JSONObject =
        JSONObject().put("answer", word).put("ts", ts).put(KIND, LinkCrypto.hex(keeper)).put("m", LinkCrypto.hex(m))

    /** The KEY frame's `drop` object for one receiver. */
    fun keyDrop(keeper: ByteArray, ts: Long, dp: ByteArray): JSONObject =
        JSONObject().put("k", LinkCrypto.hex(keeper)).put("ts", ts).put("dp", LinkCrypto.hex(dp))

    /** (keeper, ts, dp) of a KEY frame's `drop` object, or null. */
    fun parseKeyDrop(o: JSONObject?): Triple<ByteArray, Long, ByteArray>? {
        if (o == null) return null
        val k = LinkCrypto.unhex(o.optString("k"))?.takeIf { it.size == 8 } ?: return null
        val dp = LinkCrypto.unhex(o.optString("dp"))?.takeIf { it.size == 16 } ?: return null
        return Triple(k, o.optLong("ts", 0), dp)
    }
}
