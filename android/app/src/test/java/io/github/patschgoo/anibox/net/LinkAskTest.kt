package io.github.patschgoo.anibox.net

import io.github.patschgoo.anibox.net.link.LinkCrypto
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** One-tap linking (0.46.0, map I45): the same keys and digits as the PC (app/tests/shared/linkask.json), over a real socket. */
class LinkAskTest {
    private fun shared(): JSONObject {
        val f = listOf("../../app/tests/shared/linkask.json", "../app/tests/shared/linkask.json", "app/tests/shared/linkask.json").map { File(it) }.first { it.exists() }
        return JSONObject(f.readText())
    }

    @Test
    fun sameKeysAndDigitsAsThePc() {
        val cases = shared().getJSONArray("cases")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val pa = LinkCrypto.unhex(c.getString("priv_a"))!!
            assertEquals(c.getString("pub_a"), LinkCrypto.hex(LinkCrypto.publicKey(pa)))
            val s = LinkCrypto.shared(pa, LinkCrypto.unhex(c.getString("pub_b"))!!)
            assertEquals(c.getString("shared"), LinkCrypto.hex(s))
            val k = LinkAsk.askKey(s, c.getString("nj"), c.getString("nd"), c.getString("pub_a"), c.getString("pub_b"))
            assertEquals(c.getString("k"), LinkCrypto.hex(k))
            assertEquals(c.getString("check"), LinkAsk.checkDigits(k))
            assertEquals(c.getString("wrap"), LinkCrypto.hex(LinkCrypto.wrapSecret(k, s, c.getString("nj"), c.getString("nd"))))
        }
    }

    @Test
    fun sameNetworkNamesAsThePc() {
        val home = shared().getJSONObject("home")
        val sub = home.getJSONArray("subnet")
        for (i in 0 until sub.length()) {
            val p = sub.getJSONArray(i)
            assertEquals(p.getString(0), p.getString(1), HomeNet.subnetId(p.getString(0)))
        }
        val usn = home.getJSONArray("usn")
        for (i in 0 until usn.length()) assertEquals(usn.getJSONArray(i).getString(1), HomeNet.usnId(usn.getJSONArray(i).getString(0)))
    }

    @Test
    fun homesAndAutoAccept() {
        HomeNet.clearCache()
        assertEquals(listOf("router:a"), HomeNet.networkIds("192.168.1.5", { listOf("router:a") }, fresh = true))
        assertEquals(listOf("net:192.168.1.0/24"), HomeNet.networkIds("192.168.1.5", { emptyList() }, fresh = true))
        var homes = HomeNet.addHome(listOf("router:a"), emptyList())
        assertTrue(HomeNet.isHome(listOf("router:b", "router:a"), homes))
        assertFalse(HomeNet.isHome(listOf("router:b"), homes))
        assertEquals(emptyList<String>(), HomeNet.forget(listOf("router:a"), homes))
        repeat(20) { homes = HomeNet.addHome(listOf("router:$it"), homes) }
        assertEquals(HomeNet.MAX_HOMES, homes.size)
        assertNull(LinkAsk.autoAccept("ask", "everywhere") { true })
        assertEquals(true, LinkAsk.autoAccept("always", "everywhere") { false })
        assertEquals(true, LinkAsk.autoAccept("always", "home") { true })
        assertNull(LinkAsk.autoAccept("always", "home") { false })
        assertNull(LinkAsk.autoAccept("always", "home") { error("no network") })
    }

    private val g = ByteArray(32) { it.toByte() }

    private fun server(decide: (LinkAsk.Info) -> Boolean?, prompt: (LinkAsk.Info) -> Boolean? = { null }, key: ByteArray? = g,
                       seen: MutableMap<String, Any?> = HashMap()) =
        LinkAsk.Server("dev1", decide, { i -> seen["prompt"] = i; prompt(i) }, { o, n -> seen["offer"] = o; seen["count"] = n; key },
            { _, l -> seen["done"] = l }, bindLoopback = true, homeOnly = { true })

    private fun dev(s: LinkAsk.Server) = NearbyDevice("dev1", "Shield", NearbyInfo.KIND_TV, "127.0.0.1", null, askPort = s.port)

    @Test
    fun alwaysAcceptHandsOverTheKey() {
        val seen = HashMap<String, Any?>()
        val s = server({ true }, seen = seen)
        try {
            val digits = ArrayList<String>()
            val r = LinkAsk.ask(dev(s), "me1", "My phone", "phone", ByteArray(32) { 7 } to 3) { digits += it }
            assertEquals(LinkAsk.OK, r.result)
            assertArrayEquals(g, r.key)
            assertArrayEquals(ByteArray(32) { 7 }, seen["offer"] as ByteArray)
            assertEquals(3, seen["count"])
            assertEquals(4, digits[0].length)
            assertFalse(seen.containsKey("prompt"))
        } finally { s.close() }
    }

    @Test
    fun askedPersonSeesTheSameDigits() {
        val seen = HashMap<String, Any?>()
        val s = server({ null }, { true }, seen = seen)
        try {
            val digits = ArrayList<String>()
            val r = LinkAsk.ask(dev(s), "me1", "My phone\n", "phone", null) { digits += it }
            assertEquals(LinkAsk.OK, r.result)
            val info = seen["prompt"] as LinkAsk.Info
            assertEquals(digits[0], info.check)
            assertEquals("My phone", info.name)
        } finally { s.close() }
    }

    @Test
    fun declinedTimeoutAndOff() {
        val s1 = server({ null }, { false })
        try {
            assertEquals(LinkAsk.DECLINED, LinkAsk.ask(dev(s1), "me1", "P", "phone", null).result)
            assertEquals(LinkAsk.BUSY, LinkAsk.ask(dev(s1), "me1", "P", "phone", null).result) // paused after a no
            assertEquals(LinkAsk.DECLINED, LinkAsk.ask(dev(s1), "me2", "Q", "phone", null).result)
        } finally { s1.close() }
        val s2 = server({ null }, { null })
        try { assertEquals(LinkAsk.TIMEOUT, LinkAsk.ask(dev(s2), "me1", "P", "phone", null).result) } finally { s2.close() }
        val s3 = server({ true }, key = null)
        try { assertEquals(LinkAsk.OFF, LinkAsk.ask(dev(s3), "me1", "P", "phone", null).result) } finally { s3.close() }
    }

    @Test
    fun oneQuestionPerAddressAndOwnIdIgnored() {
        val gate = CountDownLatch(1)
        val s = server({ null }, { gate.await(5, TimeUnit.SECONDS); true })
        try {
            var first = ""
            val t = Thread { first = LinkAsk.ask(dev(s), "me1", "P", "phone", null).result }
            t.start()
            Thread.sleep(300)
            assertEquals(LinkAsk.BUSY, LinkAsk.ask(dev(s), "me2", "Q", "phone", null).result)
            gate.countDown()
            t.join(5000)
            assertEquals(LinkAsk.OK, first)
            assertEquals(LinkAsk.UNREACHABLE, LinkAsk.ask(dev(s), "dev1", "Me", "phone", null).result)
            assertEquals(LinkAsk.UNREACHABLE, LinkAsk.ask(dev(s).copy(id = "other"), "me1", "P", "phone", null).result)
        } finally { s.close() }
    }

    @Test
    fun announcedAndRead() {
        val txt = NearbyInfo.txt("abc", "tv", "Shield", "0.46.0", null, askPort = 4567)
        assertEquals("4567", txt["rq"])
        val d = NearbyInfo.parse(txt, "192.168.1.9")!!
        assertTrue(d.canAsk)
        assertFalse(d.canon.contains("4567"))
        assertFalse(NearbyInfo.parse(txt + ("pv" to "3"), "192.168.1.9")!!.canAsk)
        assertFalse(NearbyInfo.parse(txt + ("rq" to "99999"), "192.168.1.9")!!.canAsk)
    }
}
