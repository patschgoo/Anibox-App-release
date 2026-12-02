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
import java.net.ServerSocket
import java.net.Socket

/** AniBox Link (0.40.0, map I42): the PC's shared cases (app/tests/shared/link.json) and devices talking over loopback. */
class LinkTest {
    private val shared: JSONObject by lazy {
        val f = listOf("../../app/tests/shared/link.json", "../app/tests/shared/link.json", "app/tests/shared/link.json").map { File(it) }.first { it.exists() }
        JSONObject(f.readText())
    }
    private fun h(s: String): ByteArray = LinkCrypto.unhex(s)!!
    private val nodes = ArrayList<LinkNode>()
    private val servers = ArrayList<ServerSocket>()

    @After fun tearDown() {
        nodes.forEach { it.stop() }
        servers.forEach { runCatching { it.close() } }
    }

    @Test fun x25519() {
        val a = shared.getJSONArray("x25519")
        for (i in 0 until a.length()) {
            val c = a.getJSONObject(i)
            assertEquals(c.getString("out"), LinkCrypto.hex(LinkCrypto.x25519(h(c.getString("k")), h(c.getString("u")))))
        }
        val (privA, pubA) = LinkCrypto.keypair()
        val (privB, pubB) = LinkCrypto.keypair()
        assertArrayEquals(LinkCrypto.shared(privA, pubB), LinkCrypto.shared(privB, pubA))
    }

    @Test fun groupValues() {
        val g = shared.getJSONObject("group")
        val key = h(g.getString("g"))
        assertEquals(g.getString("gid"), LinkCrypto.hex(LinkCrypto.groupId(key)))
        assertEquals(g.getString("hello_key"), LinkCrypto.hex(LinkCrypto.helloKey(key)))
        assertEquals(g.getString("relay_key"), LinkCrypto.hex(LinkCrypto.relayKey(key)))
        assertEquals(g.getString("topic"), LinkCrypto.hex(LinkCrypto.topic(key, g.getString("topic_day"))))
        val d = shared.getJSONObject("device_id")
        assertEquals(d.getString("id"), LinkCrypto.hex(LinkCrypto.deviceId(d.getString("nearby"))))
    }

    @Test fun sessionAndSeal() {
        val s = shared.getJSONObject("session")
        val k = LinkCrypto.sessionKeys(h(s.getString("s")), h(s.getString("n_init")), h(s.getString("n_resp")), h(s.getString("init_id")), h(s.getString("resp_id")))
        assertEquals(s.getString("i2r"), LinkCrypto.hex(k.i2r))
        assertEquals(s.getString("r2i"), LinkCrypto.hex(k.r2i))
        assertEquals(s.getString("tag_i"), LinkCrypto.hex(k.tagI))
        assertEquals(s.getString("tag_r"), LinkCrypto.hex(k.tagR))
        val c = shared.getJSONObject("seal")
        val sealer = LinkCrypto.Sealer(h(c.getString("key")))
        val sealed = sealer.seal(h(c.getString("header")), c.getLong("counter"), h(c.getString("plain")))
        assertEquals(c.getString("sealed"), LinkCrypto.hex(sealed))
        assertEquals(c.getString("plain"), LinkCrypto.hex(sealer.open(h(c.getString("header")), c.getLong("counter"), sealed)!!))
        sealed[3] = (sealed[3].toInt() xor 1).toByte()
        assertNull(sealer.open(h(c.getString("header")), c.getLong("counter"), sealed))
    }

    @Test fun packets() {
        val x = shared.getJSONObject("hello")
        val g = h(x.getString("g"))
        val pkt = LinkWire.makeHello(g, h(x.getString("me")), h(x.getString("boot")), x.getLong("ts"), h(x.getString("eph")), h(x.getString("nonce")))
        assertEquals(x.getString("packet"), LinkCrypto.hex(pkt))
        val got = LinkWire.readHello(g, pkt)!!
        assertEquals(x.getString("me"), LinkCrypto.hex(got.from))
        assertEquals(x.getLong("ts"), got.ts)
        assertFalse(got.welcome)
        assertNull(LinkWire.readHello(LinkCrypto.random(32), pkt)) // another group's key
        val w = LinkWire.readHello(g, h(x.getString("welcome")))!!
        assertArrayEquals(ByteArray(16) { 4 }, w.echo)
        val r = shared.getJSONObject("relay")
        val rp = LinkWire.makeRelay(h(r.getString("g")), h(r.getString("to")), h(r.getString("from")), r.getInt("ttl"), h(r.getString("inner")))
        assertEquals(r.getString("packet"), LinkCrypto.hex(rp))
        assertEquals(r.getString("inner"), LinkCrypto.hex(LinkWire.readRelay(h(r.getString("g")), rp)!!.inner))
        val f = shared.getJSONObject("frame")
        val fb = LinkWire.frame(f.getInt("type"), f.getInt("sid"), h(f.getString("body")))
        assertEquals(f.getString("bytes"), LinkCrypto.hex(fb))
        val two = LinkWire.readFrames(fb + fb)
        assertEquals(2, two.size)
        assertEquals("hello", String(two[1].third))
    }

    @Test fun wrapKey() {
        val w = shared.getJSONObject("wrap")
        val (lk, lm) = LinkCrypto.wrapKey(h(w.getString("pair_key")), w.getString("nj"), w.getString("nd"), h(w.getString("g")))
        assertEquals(w.getString("lk"), lk)
        assertEquals(w.getString("lm"), lm)
        assertEquals(w.getString("g"), LinkCrypto.hex(LinkCrypto.unwrapKey(h(w.getString("pair_key")), w.getString("nj"), w.getString("nd"), lk, lm)!!))
        assertNull(LinkCrypto.unwrapKey(h(w.getString("pair_key")), w.getString("nj"), "ffffffffffffffff", lk, lm))
    }

    @Test fun bencodeAndAddresses() {
        val b = shared.getJSONArray("bencode").getJSONObject(0)
        val d = Bencode.decode(h(b.getString("bytes"))) as Map<*, *>
        assertEquals("ping", String(d["q"] as ByteArray))
        assertEquals(b.getString("bytes"), LinkCrypto.hex(Bencode.encode(d)))
        val a = shared.getJSONArray("addr")
        for (i in 0 until a.length()) {
            val c = a.getJSONObject(i)
            assertEquals(c.getString("text"), c.getBoolean("ok"), LinkWire.parseAddr(c.getString("text")) != null)
        }
    }

    // -- devices talking over loopback -----------------------------------------------------------------------------
    private val G = LinkCrypto.random(32)
    private val data = LinkCrypto.random(400_000)

    private fun serveBytes(): ServerSocket = ServerSocket(0, 8, InetAddress.getLoopbackAddress()).also { ss ->
        servers += ss
        Thread {
            while (!ss.isClosed) {
                val c = try { ss.accept() } catch (_: Exception) { return@Thread }
                Thread { c.use { it.getOutputStream().write(data) } }.start()
            }
        }.apply { isDaemon = true }.start()
    }

    private fun node(name: String, members: JSONObject = JSONObject(), group: ByteArray = G, offer: ServerSocket? = null, relay: Boolean = true): LinkNode =
        LinkNode(
            group, name, name, "phone", "test",
            targets = { t -> if (offer != null && t == "files") InetSocketAddress(InetAddress.getLoopbackAddress(), offer.localPort) else null },
            offersFn = { if (offer != null) listOf("files") else emptyList() },
            members = members, port = 0, bind = InetAddress.getLoopbackAddress(), meetingPoint = false, relay = relay,
            lanBroadcast = false, ipv6 = false,
        ).also { nodes += it }

    private fun entry(vararg ns: LinkNode): JSONObject = JSONObject().also { o ->
        for (n in ns) o.put(LinkCrypto.hex(n.me), JSONObject().put("name", n.name).put("addrs", JSONArray().put("127.0.0.1:${n.port}")))
    }

    private fun waitFor(seconds: Int = 15, cond: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + seconds * 1000L
        while (System.currentTimeMillis() < end) { if (cond()) return true; Thread.sleep(100) }
        return false
    }

    private fun connected(a: LinkNode, b: LinkNode) = a.members().any { it.connected && it.id == LinkCrypto.hex(b.me) }

    private fun fetch(port: Int): ByteArray = Socket("127.0.0.1", port).use { s -> s.soTimeout = 20_000; s.getInputStream().readBytes() }

    @Test fun directStream() {
        val b = node("b", offer = serveBytes())
        val a = node("a", entry(b))
        b.start(); a.start()
        assertTrue(waitFor { connected(a, b) && a.offering("files").isNotEmpty() })
        assertArrayEquals(data, fetch(a.forward(LinkCrypto.hex(b.me), "files")))
        // a name the device doesn't offer is refused: the connection just ends
        assertEquals(0, fetch(a.forward(LinkCrypto.hex(b.me), "smb:10.0.0.9")).size)
    }

    @Test fun throughAThirdDevice() {
        val b = node("b") // passes data along
        val c = node("c", entry(b), offer = serveBytes())
        val a = node("a", entry(b, c))
        // the "router" keeps a and c apart
        a.drop = { it.port == c.port }
        c.drop = { it.port == a.port }
        b.start(); c.start(); a.start()
        assertTrue(waitFor(25) { connected(a, c) && a.offering("files").isNotEmpty() })
        assertTrue(a.members().first { it.id == LinkCrypto.hex(c.me) }.state.startsWith("through"))
        assertArrayEquals(data, fetch(a.forward(LinkCrypto.hex(c.me), "files")))
    }

    @Test fun strangerGetsNoAnswer() {
        val b = node("b", offer = serveBytes())
        val x = node("x", entry(b), group = LinkCrypto.random(32))
        b.start(); x.start()
        assertFalse(waitFor(4) { connected(x, b) || connected(b, x) })
    }

    @Test fun removingALostDevice() {
        val keys = ArrayList<ByteArray>()
        val b = node("b", offer = serveBytes())
        val lost = node("lost", entry(b))
        val a = LinkNode(G, "a", "a", "phone", "test", onKey = { keys += it }, members = entry(b, lost), port = 0,
            bind = InetAddress.getLoopbackAddress(), meetingPoint = false, lanBroadcast = false, ipv6 = false).also { nodes += it }
        b.start(); lost.start(); a.start()
        assertTrue(waitFor { connected(a, b) && connected(a, lost) && connected(b, lost) })
        val r = a.remove(listOf(LinkCrypto.hex(lost.me)))
        assertEquals(listOf("b"), r.reached)
        assertEquals(1, keys.size)
        assertTrue(waitFor { b.group.contentEquals(keys[0]) })
        assertTrue(waitFor(20) { connected(a, b) })
        assertFalse(lost.group.contentEquals(keys[0]))
        assertTrue(waitFor { a.offering("files").isNotEmpty() })
        assertArrayEquals(data, fetch(a.forward(LinkCrypto.hex(b.me), "files")))
        // the lost device gets nothing any more (its old connection only goes quiet)
        val got = try { Socket("127.0.0.1", lost.forward(LinkCrypto.hex(b.me), "files")).use { s -> s.soTimeout = 8000; s.getInputStream().readBytes() } } catch (_: Exception) { ByteArray(0) }
        assertEquals(0, got.size)
    }

    // -- the fixes after the review of 0.40.0 (0.41.0) -----------------------------------------------------------------
    @Test fun wrapSecret() {
        val w = shared.getJSONObject("wrap_secret")
        assertEquals(w.getString("out"), LinkCrypto.hex(LinkCrypto.wrapSecret(h(w.getString("pair_key")), h(w.getString("shared")), w.getString("nj"), w.getString("nd"))))
    }

    @Test fun oneSideStartingItsChannelAnewIsNoticed() {
        val b = node("b", offer = serveBytes())
        val a = node("a", entry(b))
        b.start(); a.start()
        val port = a.forward(LinkCrypto.hex(b.me), "files")
        assertArrayEquals(data, fetch(port))
        val pa = a.peerFor(LinkCrypto.hex(b.me))!!
        a.lock.lock()
        try { a.dropChannel(pa) } finally { a.lock.unlock() } // what 14 unanswered tries do, on this side only
        val began = System.currentTimeMillis()
        assertArrayEquals(data, fetch(port)) // before 0.41.0: nothing for a minute and more
        assertTrue(System.currentTimeMillis() - began < 15_000)
    }

    @Test fun newestAddressesAreTriedFirst() {
        val b = node("b")
        val a = node("a", entry(b))
        val p = a.peerFor(LinkCrypto.hex(b.me))!!
        for (i in 0 until 40) { p.hear(InetSocketAddress(InetAddress.getByAddress(byteArrayOf(10, 0, 0, i.toByte())), 49660)); Thread.sleep(2) }
        assertTrue(p.addrs.size <= 32)
        assertEquals("10.0.0.39:49660", LinkWire.addrText(p.best(1)[0]))
        p.worked(InetSocketAddress(InetAddress.getByAddress(byteArrayOf(10, 0, 0, 20)), 49660))
        assertEquals(listOf("10.0.0.20:49660", "10.0.0.39:49660"), p.best(2).map { LinkWire.addrText(it) })
    }

    @Test fun routerAnswersAreReadOverAPlainSocket() {
        val chunked = ("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n5\r\n<root\r\n2\r\n/>\r\n0\r\n\r\n").toByteArray()
        assertEquals(200 to "<root/>", Upnp.parse(chunked))
        val fault = ("HTTP/1.1 500 Internal Server Error\r\nContent-Length: 28\r\n\r\n<errorCode>718</errorCode>!!extra").toByteArray()
        assertEquals(500 to "<errorCode>718</errorCode>!!", Upnp.parse(fault))
        // only routers at home addresses are asked (nothing on the internet, no names)
        for (bad in listOf("http://203.0.113.7:49000/igd.xml", "http://fritz.box:49000/igd.xml", "https://192.168.178.1/igd.xml")) {
            assertTrue(runCatching { Upnp.http(bad) }.exceptionOrNull() is java.io.IOException)
        }
    }

    // -- the router's port (review of 0.40.0) --------------------------------------------------------------------
    private fun router(faults: MutableList<Int>, outside: String, calls: MutableList<Pair<String, String>>): com.sun.net.httpserver.HttpServer {
        val srv = com.sun.net.httpserver.HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        srv.createContext("/") { ex ->
            val body: String
            var code = 200
            if (ex.requestMethod == "GET") {
                body = "<root><device><serviceList><service><serviceType>urn:schemas-upnp-org:service:WANIPConnection:1</serviceType>" +
                    "<controlURL>/ctl</controlURL></service></serviceList></device></root>"
            } else {
                val req = ex.requestBody.readBytes().toString(Charsets.UTF_8)
                val action = ex.requestHeaders.getFirst("SOAPAction").orEmpty().substringAfter('#').trim('"')
                synchronized(calls) { calls += action to req }
                body = when (action) {
                    "GetExternalIPAddress" -> "<r><NewExternalIPAddress>$outside</NewExternalIPAddress></r>"
                    "AddPortMapping" -> {
                        val f = synchronized(faults) { if (faults.isEmpty()) 0 else faults.removeAt(0) }
                        if (f != 0) { code = 500; "<s:Fault><detail><UPnPError><errorCode>$f</errorCode></UPnPError></detail></s:Fault>" } else "<ok/>"
                    }
                    else -> "<ok/>"
                }
            }
            val b = body.toByteArray()
            ex.sendResponseHeaders(code, b.size.toLong())
            ex.responseBody.use { it.write(b) }
        }
        srv.start()
        return srv
    }

    private fun openWith(faults: List<Int>, outside: String = "203.0.113.7"): Pair<Upnp.Result, List<Pair<String, String>>> {
        val calls = ArrayList<Pair<String, String>>()
        val srv = router(faults.toMutableList(), outside, calls)
        try {
            return Upnp.openAt("http://127.0.0.1:${srv.address.port}/desc.xml", LinkWire.PORT, "192.0.2.10", "AniBox Link") to calls
        } finally {
            srv.stop(0)
        }
    }

    @Test fun routerPort() {
        val (ok, calls) = openWith(listOf(0))
        assertEquals("open", ok.state)
        assertEquals("203.0.113.7", ok.outside)
        val add = calls.first { it.first == "AddPortMapping" }.second
        assertTrue(add.contains("<NewLeaseDuration>3600</NewLeaseDuration>"))
        assertTrue(add.contains("<NewInternalClient>127.0.0.1</NewInternalClient>")) // the address toward this router
        val (perm, calls2) = openWith(listOf(725, 0))
        assertEquals("open", perm.state)
        assertTrue(calls2.filter { it.first == "AddPortMapping" }[1].second.contains("<NewLeaseDuration>0</NewLeaseDuration>"))
        assertEquals("taken", openWith(listOf(718)).first.state)
        assertEquals("refused", openWith(listOf(606)).first.state)
        assertEquals("double", openWith(listOf(0), outside = "192.168.178.20").first.state)
    }

    @Test fun rememberedOffers() {
        val saved = arrayOfNulls<JSONObject>(1)
        val b = node("b", offer = serveBytes())
        val a = LinkNode(G, "a", "a", "phone", "test", onMembers = { saved[0] = it }, members = entry(b), port = 0,
            bind = InetAddress.getLoopbackAddress(), meetingPoint = false, lanBroadcast = false, ipv6 = false).also { nodes += it }
        b.start(); a.start()
        assertTrue(waitFor { a.offering("files").isNotEmpty() && saved[0]?.optJSONObject(LinkCrypto.hex(b.me))?.optJSONArray("offers")?.length() == 1 })
        a.stop()
        val a2 = LinkNode(G, "a", "a", "phone", "test", members = JSONObject(saved[0].toString()), port = 0,
            bind = InetAddress.getLoopbackAddress(), meetingPoint = false, lanBroadcast = false, ipv6 = false).also { nodes += it }
        assertTrue(a2.knownOffering("files").isNotEmpty()) // known before any packet
        a2.start()
        assertArrayEquals(data, fetch(a2.forward(LinkCrypto.hex(b.me), "files")))
    }

    @Test fun handOverKeepsConnectedDevicesTogether() {
        val b = node("b", offer = serveBytes())
        val a = node("a", entry(b))
        b.start(); a.start()
        assertTrue(waitFor { a.offering("files").isNotEmpty() })
        val g2 = LinkCrypto.random(32)
        assertEquals(listOf("b"), a.handOver(g2))
        a.setGroup(g2)
        assertTrue(waitFor(20) { b.group.contentEquals(g2) && a.offering("files").isNotEmpty() })
        assertArrayEquals(data, fetch(a.forward(LinkCrypto.hex(b.me), "files")))
    }
}
