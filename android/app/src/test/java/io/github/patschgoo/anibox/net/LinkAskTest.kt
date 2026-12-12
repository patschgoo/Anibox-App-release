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

/** One-tap linking (0.46.0, map I45; version 2 with a commitment since 0.48.0): the same keys and digits as the PC (app/tests/shared/linkask.json), over a real socket. */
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
            assertEquals(c.getString("commit"), LinkAsk.commit(c.getString("nj"), c.getString("pub_a")))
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
        val same = home.getJSONArray("same_net")
        for (i in 0 until same.length()) {
            val p = same.getJSONArray(i)
            assertEquals(p.toString(), p.getBoolean(2), HomeNet.sameNet(p.getString(0), p.getString(1)))
        }
    }

    @Test
    fun homesAndAutoAccept() {
        HomeNet.clearCache()
        assertEquals(listOf("router:a"), HomeNet.networkIds("192.168.1.5", { listOf("router:a") }, fresh = true))
        assertEquals(listOf("net:192.168.1.0/24"), HomeNet.networkIds("192.168.1.5", { emptyList() }, fresh = true))
        var homes = HomeNet.addHome(listOf("router:a"), emptyList())
        assertTrue(HomeNet.isHome(listOf("router:b", "router:a"), homes))
        assertFalse(HomeNet.isHome(listOf("router:b"), homes))
        // review SEC-005: once a router is home, the same /24 alone (a stranger's FRITZ!Box) isn't
        assertFalse(HomeNet.isHome(listOf("net:192.168.178.0/24"), listOf("router:a", "net:192.168.178.0/24")))
        assertTrue(HomeNet.isHome(listOf("net:10.0.0.0/24"), listOf("net:10.0.0.0/24")))
        assertEquals(emptyList<String>(), HomeNet.forget(listOf("router:a"), homes))
        repeat(20) { homes = HomeNet.addHome(listOf("router:$it"), homes) }
        assertEquals(HomeNet.MAX_HOMES, homes.size)
        // 0.48.0 (security review #2): a /24 is shown as home, but Always accept needs the router
        assertTrue(HomeNet.isHome(listOf("net:192.168.178.0/24"), listOf("net:192.168.178.0/24")))
        assertFalse(HomeNet.isHome(listOf("net:192.168.178.0/24"), listOf("net:192.168.178.0/24"), strong = true))
        assertTrue(HomeNet.isHome(listOf("router:a"), listOf("router:a"), strong = true))
        assertNull(LinkAsk.autoAccept("ask", "everywhere") { true })
        assertEquals(true, LinkAsk.autoAccept("always", "everywhere") { false })
        assertEquals(true, LinkAsk.autoAccept("always", "home") { true })
        assertNull(LinkAsk.autoAccept("always", "home") { false })
        assertNull(LinkAsk.autoAccept("always", "home") { error("no network") })
    }

    private val g = ByteArray(32) { it.toByte() }

    private fun server(decide: (LinkAsk.Info) -> Boolean?, prompt: (LinkAsk.Info) -> Boolean? = { null }, key: ByteArray? = g,
                       seen: MutableMap<String, Any?> = HashMap()) =
        LinkAsk.Server("dev1", decide, { i -> seen["prompt"] = i; prompt(i) }, { o, n, _ -> seen["offer"] = o; seen["count"] = n; key },
            { _, l -> seen["done"] = l }, bindLoopback = true, homeOnly = { true })

    private fun dev(s: LinkAsk.Server) = NearbyDevice("dev1", "Shield", NearbyInfo.KIND_TV, "127.0.0.1", null, askPort = s.port)

    @Test
    fun alwaysAcceptHandsOverTheKey() {
        val seen = HashMap<String, Any?>()
        val s = server({ true }, seen = seen)
        try {
            val digits = ArrayList<String>()
            val r = LinkAsk.ask(dev(s), "me1", "My phone", "phone", ByteArray(32) { 7 } to 3, onCheck = { digits += it })
            assertEquals(LinkAsk.OK, r.result)
            assertArrayEquals(g, r.key)
            assertArrayEquals(ByteArray(32) { 7 }, seen["offer"] as ByteArray)
            assertEquals(3, seen["count"])
            assertTrue(digits[0], Regex("\\d{3} \\d{3}").matches(digits[0]))
            assertFalse(seen.containsKey("prompt"))
        } finally { s.close() }
    }

    @Test
    fun askedPersonSeesTheSameDigits() {
        val seen = HashMap<String, Any?>()
        val s = server({ null }, { true }, seen = seen)
        try {
            val digits = ArrayList<String>()
            val r = LinkAsk.ask(dev(s), "me1", "My phone\n", "phone", null, onCheck = { digits += it })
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
            // 0.48.0: the pause also holds for the address, so a made-up new id doesn't bring the question back
            assertEquals(LinkAsk.BUSY, LinkAsk.ask(dev(s1), "me2", "Q", "phone", null).result)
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
            // the server frees the address only after its last line went out: a quick next ask may still read busy
            fun settled(ask: () -> String): String {
                repeat(40) { val r = ask(); if (r != LinkAsk.BUSY) return r; Thread.sleep(50) }
                return LinkAsk.BUSY
            }
            assertEquals(LinkAsk.UNREACHABLE, settled { LinkAsk.ask(dev(s), "dev1", "Me", "phone", null).result })
            assertEquals(LinkAsk.UNREACHABLE, settled { LinkAsk.ask(dev(s).copy(id = "other"), "me1", "P", "phone", null).result })
        } finally { s.close() }
    }

    @Test
    fun announcedAndRead() {
        val txt = NearbyInfo.txt("abc", "tv", "Shield", "0.46.0", null, askPort = 4567)
        assertEquals("4567", txt["rq2"])
        assertFalse(txt.containsKey("rq"))
        val d = NearbyInfo.parse(txt, "192.168.1.9")!!
        assertTrue(d.canAsk)
        assertFalse(d.canon.contains("4567"))
        assertFalse(NearbyInfo.parse(txt + ("pv" to "3"), "192.168.1.9")!!.canAsk)
        assertFalse(NearbyInfo.parse(txt + ("rq2" to "99999"), "192.168.1.9")!!.canAsk)
        assertFalse(NearbyInfo.parse(txt.filterKeys { it != "rq2" } + ("rq" to "4567"), "192.168.1.9")!!.canAsk) // 0.46/0.47
    }

    /** Sends lines by hand and returns what came back (null: nothing, the line ended). */
    private fun raw(s: LinkAsk.Server, lines: List<JSONObject>): List<JSONObject?> =
        java.net.Socket("127.0.0.1", s.port).use { c ->
            val r = LinkAsk.Lines(c)
            lines.map { l ->
                LinkAsk.send(c, l)
                try { r.read(2000) } catch (_: Exception) { null }
            }
        }

    @Test
    fun oldQuestionGetsUpdate() {
        val seen = HashMap<String, Any?>()
        val s = server({ true }, seen = seen)
        try {
            val out = raw(s, listOf(JSONObject().put("t", "ask").put("id", "dev1").put("from", "x").put("nj", "0".repeat(16)).put("e", "1".repeat(64))))
            assertEquals("update", out[0]!!.optString("err"))
            assertFalse(seen.containsKey("offer"))
        } finally { s.close() }
    }

    @Test
    fun aKeyThatDiffersFromThePromiseIsRefused() {
        val seen = HashMap<String, Any?>()
        val s = server({ true }, seen = seen)
        try {
            val pub = LinkCrypto.hex(LinkCrypto.keypair().second)
            val other = LinkCrypto.hex(LinkCrypto.keypair().second)
            val nj = "0123456789abcdef"
            val out = raw(s, listOf(
                JSONObject().put("t", "ask").put("v", 2).put("id", "dev1").put("from", "x").put("c", LinkAsk.commit(nj, pub)),
                JSONObject().put("nj", nj).put("e", other),
            ))
            assertTrue(out[0]!!.has("nd"))
            assertFalse(out[1]?.optBoolean("ok") == true)
            assertFalse(seen.containsKey("offer"))
        } finally { s.close() }
    }

    @Test
    fun noLinkedDevicesNoKeySentAndBothLinked() {
        val seen = HashMap<String, Any?>()
        val s = server({ true }, seen = seen)
        try {
            assertEquals(LinkAsk.OK, LinkAsk.ask(dev(s), "me1", "P", "phone", ByteArray(32) { 7 } to 0).result)
            assertNull(seen["offer"])
            assertEquals(0, seen["count"])
        } finally { s.close() }
        val both = LinkAsk.Server("dev1", { true }, { true }, { _, _, _ -> throw BothLinked() }, bindLoopback = true, homeOnly = { true })
        try {
            assertEquals(LinkAsk.BOTH, LinkAsk.ask(dev(both), "me1", "P", "phone", ByteArray(32) { 7 } to 2).result)
        } finally { both.close() }
    }

    @Test
    fun stopWaiting() {
        val gate = CountDownLatch(1)
        val s = server({ null }, { gate.await(5, TimeUnit.SECONDS); true })
        try {
            val stop = java.util.concurrent.atomic.AtomicBoolean(false)
            Thread { Thread.sleep(300); stop.set(true) }.start()
            val t0 = System.currentTimeMillis()
            assertEquals(LinkAsk.CANCELLED, LinkAsk.ask(dev(s), "me1", "P", "phone", null, cancelled = { stop.get() }).result)
            assertTrue(System.currentTimeMillis() - t0 < 3000)
        } finally { gate.countDown(); s.close() }
    }

    @Test
    fun gatewayOnlyNamesTheNetwork() {
        val ans = "HTTP/1.1 200 OK\r\nUSN: uuid:11111111-2222-3333-4444-555555555555::upnp:rootdevice\r\n\r\n".toByteArray()
        java.net.DatagramSocket(0, java.net.InetAddress.getLoopbackAddress()).use { fake ->
            for ((gw, want) in listOf("127.0.0.1" to listOf("router:11111111-2222-3333-4444-555555555555"), "192.0.2.1" to emptyList())) {
                val t = Thread {
                    runCatching {
                        fake.soTimeout = 3000
                        val p = java.net.DatagramPacket(ByteArray(2048), 2048)
                        fake.receive(p)
                        fake.send(java.net.DatagramPacket(ans, ans.size, p.socketAddress))
                    }
                }
                t.start()
                assertEquals(want, HomeNet.routerIds(gw, 500, java.net.InetSocketAddress("127.0.0.1", fake.localPort)))
                t.join()
            }
        }
    }
}
