package io.github.patschgoo.anibox.net.link

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress

/**
 * 0.54.0 / PC 1.84.0 (uninstall follow-ups, points 2 and 3): "Not seen for 30 days" and "Stop using a key keeper".
 * Cases: the PC's app/tests/shared/keeperdrop.json and linkstale.json.
 */
class KeeperDropTest {
    private fun cases(name: String): JSONObject {
        val f = listOf("../../app/tests/shared/$name", "../app/tests/shared/$name", "app/tests/shared/$name").map { File(it) }.firstOrNull { it.exists() }
        val text = f?.readText() ?: error("app/tests/shared/$name not found")
        return JSONObject(text)
    }
    private fun h(s: String): ByteArray = LinkCrypto.unhex(s)!!
    private fun strings(a: JSONArray?): List<String> = (0 until (a?.length() ?: 0)).map { a!!.getString(it) }

    @Test fun whoMayStart() {
        val a = cases("keeperdrop.json").getJSONArray("cases")
        for (i in 0 until a.length()) {
            val c = a.getJSONObject(i)
            assertEquals(c.optString("name"), c.getString("problem"), KeeperDrop.startProblem(c.getString("keeper"), c.getString("me"),
                c.getBoolean("keeperConnected"), c.getLong("keeperSeen"), c.getLong("firstStart"), c.getLong("now"), c.optBoolean("running")))
        }
    }

    @Test fun whatADeviceAnswers() {
        val a = cases("keeperdrop.json").getJSONArray("reply")
        for (i in 0 until a.length()) {
            val c = a.getJSONObject(i)
            assertEquals(c.optString("name"), c.getString("reply"), KeeperDrop.reply(c.getString("me"), c.getString("asker"),
                c.getString("askedKeeper"), c.getString("keeperHere"), c.getBoolean("keeperConnected")))
        }
    }

    @Test fun checkDigitsAndProofs() {
        val p = cases("keeperdrop.json").getJSONObject("proofs")
        val pair = h(p.getString("pair")); val s = h(p.getString("starter")); val m = h(p.getString("to")); val k = h(p.getString("keeper"))
        val ts = p.getLong("ts")
        assertEquals(p.getString("check"), KeeperDrop.check(pair, s, m, ts))
        assertEquals(p.getString("ask"), LinkCrypto.hex(KeeperDrop.askProof(pair, s, m, ts, k)))
        assertEquals(p.getString("answer_yes"), LinkCrypto.hex(KeeperDrop.answerProof(pair, "yes", m, s, ts, k)))
        assertEquals(p.getString("answer_no"), LinkCrypto.hex(KeeperDrop.answerProof(pair, "no", m, s, ts, k)))
        assertEquals(p.getString("answer_keeper_here"), LinkCrypto.hex(KeeperDrop.answerProof(pair, "keeper_here", m, s, ts, k)))
        val dp = KeeperDrop.dropProof(pair, s, m, ts, k, h(p.getString("g")))
        assertEquals(p.getString("dp"), LinkCrypto.hex(dp))
        // the KEY frame's drop object goes there and back
        val (kk, t2, dp2) = KeeperDrop.parseKeyDrop(JSONObject(KeeperDrop.keyDrop(k, ts, dp).toString()))!!
        assertArrayEquals(k, kk)
        assertEquals(ts, t2)
        assertArrayEquals(dp, dp2)
    }

    @Test fun notSeenFor30Days() {
        val o = cases("linkstale.json")
        val days = o.optInt("days", LinkStale.DAYS)
        assertEquals(LinkStale.DAYS, days)
        val a = o.getJSONArray("cases")
        for (i in 0 until a.length()) {
            val c = a.getJSONObject(i)
            assertEquals(c.optString("name"), c.getBoolean("stale"),
                LinkStale.stale(c.getLong("now"), c.getLong("lastSeen"), c.getLong("firstStart"), c.getBoolean("connected")))
        }
    }

    // -- devices over loopback --------------------------------------------------------------------------------------
    private val nodes = ArrayList<LinkNode>()
    @After fun tearDown() { nodes.forEach { it.stop() } }

    private fun waitFor(seconds: Int = 15, cond: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + seconds * 1000L
        while (System.currentTimeMillis() < end) { if (cond()) return true; Thread.sleep(100) }
        return false
    }

    private fun connected(a: LinkNode, b: LinkNode) = a.members().any { it.connected && it.id == LinkCrypto.hex(b.me) }

    private fun group(names: List<Pair<String, Long>>, saved: MutableMap<String, JSONObject>): List<LinkNode> {
        val g = LinkCrypto.random(32)
        val ns = names.map { (n, jt) ->
            LinkNode(g, n, n, "phone", "test", port = 0, bind = InetAddress.getLoopbackAddress(), meetingPoint = false,
                lanBroadcast = false, ipv6 = false, identity = LinkCrypto.random(32), joined = jt,
                onCatchup = { saved[n] = it }, seenSince = 1L).also { nodes += it }
        }
        for (x in ns) for (y in ns) if (x !== y) x.addMember(y.me, y.name, InetSocketAddress("127.0.0.1", y.port))
        ns.forEach { it.start() }
        assertTrue(waitFor(20) { ns.all { x -> ns.all { y -> x === y || (connected(x, y) && x.peerFor(LinkCrypto.hex(y.me))?.pk?.contentEquals(y.pk) == true
            && x.peerFor(LinkCrypto.hex(y.me))?.jt == y.joined) } } })
        return ns
    }

    @Test fun stopUsingAKeeperThatIsGone() {
        val saved = HashMap<String, JSONObject>()
        val (k, b, c) = group(listOf("k" to 100L, "b" to 200L, "c" to 300L), saved)
        assertTrue(k.setKeeper(true).ok) // k joined first: it decides, so it names itself
        assertTrue(waitFor(10) { listOf(k, b, c).all { it.keeper()?.id == LinkCrypto.hex(k.me) } })
        // while the keeper is connected, nobody may start
        assertEquals("keeper_here", b.dropCan().first)
        assertEquals("keeper_self", k.dropCan().first)
        k.stop()
        assertTrue(waitFor(90) { !connected(b, k) && !connected(c, k) })
        // seen just now: too soon
        assertEquals("too_soon", b.dropCan().first)
        b.peerFor(LinkCrypto.hex(k.me))!!.seen = 1000L // last seen long ago
        assertEquals("", b.dropCan().first)
        assertEquals("", b.startDrop())
        assertTrue(waitFor(10) { c.dropAsksNow().isNotEmpty() })
        val ask = c.dropAsksNow()[0]
        assertEquals(b.dropOutNow()!!.devices.single().check, ask.check)
        assertEquals("k", ask.keeper)
        val g0 = c.group
        // a key from b without the drop's word is still refused (c keeps the keeper rule until it said yes)
        c.lock.lock()
        try { c.onKeyFrame(c.peerFor(LinkCrypto.hex(b.me))!!, JSONObject().put("key", LinkCrypto.hex(LinkCrypto.random(32))).put("removed", JSONArray()).toString().toByteArray()) }
        finally { c.lock.unlock() }
        Thread.sleep(1500)
        assertArrayEquals(g0, c.group)
        assertTrue(c.answerDrop(ask.id, true))
        // everyone said yes: b sends the new key, the keeper is removed, nobody keeps the keys
        assertTrue(waitFor(15) { !b.group.contentEquals(g0) && c.group.contentEquals(b.group) })
        assertNull(b.keeper())
        assertNull(c.keeper())
        assertTrue(b.isBanned(LinkCrypto.hex(k.me)) && c.isBanned(LinkCrypto.hex(k.me)))
        assertFalse(b.members().any { it.id == LinkCrypto.hex(k.me) })
        assertEquals("done", b.dropResultNow())
        assertTrue(waitFor(20) { connected(b, c) })
    }

    @Test fun aDeclineKeepsTheKeeper() {
        val saved = HashMap<String, JSONObject>()
        val (k, b, c) = group(listOf("k" to 100L, "b" to 200L, "c" to 300L), saved)
        assertTrue(k.setKeeper(true).ok)
        assertTrue(waitFor(10) { listOf(b, c).all { it.keeper()?.id == LinkCrypto.hex(k.me) } })
        k.stop()
        assertTrue(waitFor(90) { !connected(b, k) && !connected(c, k) })
        b.peerFor(LinkCrypto.hex(k.me))!!.seen = 1000L
        assertEquals("", b.startDrop())
        assertTrue(waitFor(10) { c.dropAsksNow().isNotEmpty() })
        assertTrue(c.answerDrop(c.dropAsksNow()[0].id, false))
        // a no ends the drop; nothing changes anywhere
        assertTrue(waitFor(10) { b.dropOutNow() == null })
        assertEquals("declined:c", b.dropResultNow())
        assertFalse(b.finishDrop())
        assertEquals("k", b.keeper()?.name)
        assertEquals("k", c.keeper()?.name)
    }
}
