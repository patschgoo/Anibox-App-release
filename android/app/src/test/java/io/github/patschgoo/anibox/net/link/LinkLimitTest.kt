package io.github.patschgoo.anibox.net.link

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlin.concurrent.withLock as withLockT

/**
 * Max linked devices (0.49.0, as the PC's 1.79 test_link_limit.py): the shared cases ("limit" in
 * app/tests/shared/link.json) and devices over loopback: who decides, the limit spreads, a full link answers nobody new.
 */
class LinkLimitTest {
    private val shared: JSONObject by lazy {
        val f = listOf("../../app/tests/shared/link.json", "../app/tests/shared/link.json", "app/tests/shared/link.json").map { File(it) }.first { it.exists() }
        JSONObject(f.readText())
    }
    private fun h(s: String): ByteArray = LinkCrypto.unhex(s)!!
    private val nodes = ArrayList<LinkNode>()
    private val G = LinkCrypto.random(32)

    @After fun tearDown() { nodes.forEach { it.stop() } }

    @Test fun sharedProof() {
        val k = shared.getJSONObject("keeper")
        val l = shared.getJSONObject("limit")
        val pair = h(k.getString("pair")); val by = h(k.getString("by")); val to = h(k.getString("to"))
        assertEquals(l.getString("proof"), LinkCrypto.hex(LinkCrypto.limitProof(pair, by, to, l.getLong("n"), l.getLong("v"))))
        assertEquals(l.getString("proof_none"), LinkCrypto.hex(LinkCrypto.limitProof(pair, by, to, 0, l.getLong("n0_v"))))
    }

    @Test fun sharedDecider() {
        val cases = shared.getJSONObject("limit").getJSONArray("decider")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val ds = c.getJSONArray("devices")
            val cands = (0 until ds.length()).map { j -> ds.getJSONObject(j).let { Triple(h(it.getString("id")), it.getString("kind"), it.getLong("jt")) } }
            assertEquals(c.getString("want"), LinkCrypto.hex(pickDecider(cands)))
        }
    }

    @Test fun cleanLimit() {
        assertEquals(0, LinkNode.Limit.of(null).n)
        assertEquals(0, LinkNode.Limit.of(JSONObject().put("n", 500).put("v", 5).put("by", "00".repeat(8))).n)
        assertEquals(4, LinkNode.Limit.of(JSONObject().put("n", 4).put("v", 5).put("by", "01".repeat(8))).n)
    }

    private fun node(name: String, kind: String, joined: Long, saved: MutableMap<String, JSONObject>? = null, members: JSONObject = JSONObject()): LinkNode =
        LinkNode(G, name, name, kind, "test", members = members, port = 0, bind = InetAddress.getLoopbackAddress(),
            meetingPoint = false, lanBroadcast = false, ipv6 = false, identity = LinkCrypto.random(32), joined = joined,
            onLimit = { l -> if (saved != null) synchronized(saved) { saved[name] = l } }).also { nodes += it }

    private fun waitFor(seconds: Int = 15, cond: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + seconds * 1000L
        while (System.currentTimeMillis() < end) { if (cond()) return true; Thread.sleep(100) }
        return false
    }

    private fun connected(a: LinkNode, b: LinkNode) = a.members().any { it.connected && it.id == LinkCrypto.hex(b.me) }

    private fun link(ns: List<LinkNode>) {
        for (x in ns) for (y in ns) if (x !== y) x.addMember(y.me, y.name, InetSocketAddress("127.0.0.1", y.port))
        ns.forEach { it.start() }
        assertTrue(waitFor(20) { ns.all { x -> ns.all { y -> x === y || (connected(x, y) && x.peerFor(LinkCrypto.hex(y.me))?.pk?.contentEquals(y.pk) == true) } } })
    }

    @Test fun whoDecidesAndAFullLink() {
        val saved = HashMap<String, JSONObject>()
        val phone = node("phone", "phone", 100, saved)
        val shield = node("shield", "tv", 200, saved)
        val pc = node("pc", "pc", 300, saved)
        link(listOf(phone, shield, pc))
        assertTrue(waitFor(10) { listOf(phone, shield, pc).all { it.decider().contentEquals(pc.me) } })
        assertTrue(pc.limitInfo().canSet)
        assertFalse(phone.limitInfo().canSet)
        assertEquals("pc", phone.setLimit(5))
        assertNull(pc.setLimit(3))
        assertTrue(waitFor(10) { phone.limit.n == 3 && shield.limit.n == 3 })
        assertEquals(3, synchronized(saved) { saved["phone"]!!.getInt("n") })
        assertTrue(phone.full())
        // a fourth device with the link key that nobody linked gets no answer while the link is full
        val extra = node("extra", "phone", 0, members = JSONObject().put(LinkCrypto.hex(phone.me),
            JSONObject().put("name", "phone").put("addrs", org.json.JSONArray().put("127.0.0.1:${phone.port}"))))
        extra.start()
        Thread.sleep(3000)
        assertFalse(connected(extra, phone))
        // a limit made up by the phone (not the one that decides) isn't taken
        shield.lock.withLockT {
            shield.takeLimit(shield.peerFor(LinkCrypto.hex(phone.me))!!, JSONObject().put("lim",
                JSONObject().put("n", 9).put("v", System.currentTimeMillis() / 1000 + 5).put("by", LinkCrypto.hex(phone.me))))
        }
        assertEquals(3, shield.limit.n)
        // no limit again: the fourth device gets in
        assertNull(pc.setLimit(0))
        assertTrue(waitFor(10) { phone.limit.n == 0 })
        assertTrue(waitFor(15) { connected(extra, phone) })
    }

    @Test fun theKeyKeeperDecidesWithAProof() {
        val a = node("a", "phone", 50)
        val b = node("b", "pc", 60)
        val c = node("c", "phone", 70)
        link(listOf(a, b, c))
        assertTrue(waitFor(15) { a.peerFor(LinkCrypto.hex(b.me))?.jt == 60L && a.peerFor(LinkCrypto.hex(b.me))?.pk?.size == 32
            && b.peerFor(LinkCrypto.hex(a.me))?.pk?.contentEquals(a.pk) == true && c.peerFor(LinkCrypto.hex(b.me))?.jt == 60L })
        val r = a.setKeeper(true) // 0.50.0: b (the first PC) decides who becomes the first keeper and has to accept
        assertTrue(r.asked)
        assertTrue(waitFor(10) { b.keeperAsksNow().isNotEmpty() })
        assertEquals(r.check, b.keeperAsksNow()[0].check)
        assertTrue(b.answerKeeperAsk(LinkCrypto.hex(a.me), true))
        assertTrue(waitFor(10) { listOf(a, b, c).all { it.keeper()?.id == LinkCrypto.hex(a.me) } })
        assertEquals("a", b.setLimit(4)) // the first PC no longer decides
        assertNull(a.setLimit(4))
        assertTrue(waitFor(10) { b.limit.n == 4 && c.limit.n == 4 })
        assertTrue(b.limitInfo().deciderKeeper)
        val v = System.currentTimeMillis() / 1000 + 9
        b.lock.withLockT {
            b.takeLimit(b.peerFor(LinkCrypto.hex(c.me))!!, JSONObject().put("lim", JSONObject().put("n", 50).put("v", v).put("by", LinkCrypto.hex(a.me))))
            b.takeLimit(b.peerFor(LinkCrypto.hex(a.me))!!, JSONObject().put("lim", JSONObject().put("n", 50).put("v", v).put("by", LinkCrypto.hex(a.me))).put("lp", "00".repeat(16)))
        }
        assertEquals(4, b.limit.n)
    }
}
