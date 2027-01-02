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
import kotlin.concurrent.withLock as withLockT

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

    /** 0.60.0 (review B4): an opened port is remembered; a run that ended without closing it is cleaned up next start. */
    @Test fun leftoverRouterPortIsTakenBack() {
        val calls = ArrayList<Pair<String, String>>()
        val srv = router(mutableListOf(725, 0), "203.0.113.7", calls)
        val file = java.io.File.createTempFile("upnp", ".json").apply { delete() }
        val oldRouters = Upnp.routers
        try {
            Upnp.openedFile = file
            Upnp.routers = { listOf("http://127.0.0.1:${srv.address.port}/desc.xml") }
            assertEquals("open", Upnp.openPort(40123, "192.0.2.10").state) // a router that keeps ports without an end time
            assertTrue(file.readText().contains("40123"))
            Upnp.cleanUp() // this run's own port stays
            assertTrue(calls.none { it.first == "DeletePortMapping" })
            file.writeText("[40124]") // left by an earlier run that crashed
            Upnp.cleanUp()
            assertTrue(calls.any { it.first == "DeletePortMapping" && it.second.contains("<NewExternalPort>40124</NewExternalPort>") })
            assertFalse(file.readText().contains("40124"))
            Upnp.closePort(40123)
            assertFalse(file.exists())
        } finally {
            Upnp.routers = oldRouters
            Upnp.openedFile = null
            file.delete()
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

    // -- catch-up after a removal, IPv6 (0.42.0) ---------------------------------------------------------------------
    @Test fun sharedAddresses() {
        val a = shared.getJSONArray("addr")
        for (i in 0 until a.length()) {
            val c = a.getJSONObject(i)
            val got = LinkWire.parseAddr(c.getString("text"))
            assertEquals(c.getString("text"), c.getBoolean("ok"), got != null)
            if (got != null) assertEquals(c.getString("text"), c.getString("canon"), LinkWire.addrText(got))
        }
        val p = shared.getJSONArray("private")
        for (i in 0 until p.length()) {
            val c = p.getJSONObject(i)
            assertEquals(c.getString("ip"), c.getBoolean("private"), LinkWire.privateIp(c.getString("ip")))
        }
    }

    @Test fun sharedPairKeyAndCatchup() {
        val c = shared.getJSONObject("pair")
        assertEquals(c.getString("pk_a"), LinkCrypto.hex(LinkCrypto.publicKey(h(c.getString("sk_a")))))
        assertEquals(c.getString("pk_b"), LinkCrypto.hex(LinkCrypto.publicKey(h(c.getString("sk_b")))))
        assertEquals(c.getString("pair"), LinkCrypto.hex(LinkCrypto.pairKey(h(c.getString("sk_a")), h(c.getString("pk_b")), h(c.getString("id_a")), h(c.getString("id_b")))))
        assertEquals(c.getString("pair"), LinkCrypto.hex(LinkCrypto.pairKey(h(c.getString("sk_b")), h(c.getString("pk_a")), h(c.getString("id_b")), h(c.getString("id_a")))))
        val u = shared.getJSONObject("catchup")
        val removed = (0 until u.getJSONArray("removed").length()).map { h(u.getJSONArray("removed").getString(it)) }
        val pkt = LinkWire.makeCatchup(h(u.getString("pair")), h(u.getString("old_gid")), h(u.getString("from")), h(u.getString("to")),
            u.getLong("ts"), h(u.getString("nonce")), h(u.getString("key")), removed)
        assertEquals(u.getString("packet"), LinkCrypto.hex(pkt))
        val got = LinkWire.readCatchup(h(u.getString("pair")), pkt)!!
        assertEquals(u.getString("key"), LinkCrypto.hex(got.key))
        assertEquals(removed.map { LinkCrypto.hex(it) }, got.removed.map { LinkCrypto.hex(it) })
        assertNull(LinkWire.readCatchup(LinkCrypto.random(32), pkt)) // another pair's key
        pkt[12] = (pkt[12].toInt() xor 1).toByte() // "from" changed
        assertNull(LinkWire.readCatchup(h(u.getString("pair")), pkt))
    }

    @Test fun sharedCompactIpv6() {
        val c = shared.getJSONObject("compact")
        val vals = c.getJSONArray("values")
        val peers = (0 until vals.length()).mapNotNull { LinkDht.compactAddr(h(vals.getString(it))) }.filter { LinkDht.usable(it, true) }
        assertEquals((0 until c.getJSONArray("peers").length()).map { c.getJSONArray("peers").getString(it) }, peers.map { LinkWire.addrText(it) })
        val nodes = LinkDht.compactNodes(h(c.getString("nodes6")), true)
        assertEquals((0 until c.getJSONArray("nodes6_ok").length()).map { c.getJSONArray("nodes6_ok").getString(it) }, nodes.map { LinkWire.addrText(it.second) })
    }

    @Test fun ipv6MeetingPoint() {
        val v6node = InetSocketAddress(InetAddress.getByName("2001:db8::7"), 6881)
        val v4node = InetSocketAddress(InetAddress.getByName("192.0.2.1"), 6881)
        for (ipv6 in listOf(true, false)) {
            val sent = ArrayList<Pair<String, InetSocketAddress>>()
            var d: LinkDht? = null
            d = LinkDht({ pkt, addr ->
                val m = Bencode.decode(pkt) as Map<*, *>
                val q = String(m["q"] as ByteArray)
                sent += q to addr
                val r = HashMap<String, Any>()
                r["id"] = ByteArray(20) { if (addr == v6node) 1 else 2 }
                r["token"] = "tk".toByteArray()
                if (addr == v4node && q == "get_peers") r["nodes6"] = ByteArray(20) { 1 } + InetAddress.getByName("2001:db8::7").address + byteArrayOf(0x1A, 0xE1.toByte())
                if (addr == v6node && q == "get_peers") r["values"] = listOf(InetAddress.getByName("2001:db8::99").address + byteArrayOf(0xC1.toByte(), 0xFC.toByte()))
                d!!.onPacket(Bencode.encode(mapOf("t" to m["t"], "y" to "r", "r" to r)), addr)
            }, listOf("192.0.2.1" to 6881), { listOf(it) })
            d.ipv6 = ipv6
            val found = d.lookup(ByteArray(20) { 3 }, 49660)
            if (ipv6) {
                assertEquals(listOf("[2001:db8::99]:49660"), found.map { LinkWire.addrText(it) })
                assertEquals(setOf(v4node, v6node), sent.filter { it.first == "announce_peer" }.map { it.second }.toSet()) // written to both
            } else {
                assertTrue(found.isEmpty())
                assertTrue(sent.none { it.second.address is java.net.Inet6Address })
            }
        }
    }

    /** A public address book of five nodes with one list (0.89.0), and a client that knows them all. */
    private class Book : AutoCloseable {
        val store = java.util.concurrent.ConcurrentHashMap<String, MutableSet<InetSocketAddress>>()
        val asked = java.util.concurrent.atomic.AtomicInteger()
        val socks = List(5) { java.net.DatagramSocket(InetSocketAddress(InetAddress.getLoopbackAddress(), 0)) }
        init {
            socks.forEachIndexed { i, s ->
                Thread {
                    val buf = ByteArray(2048)
                    while (!s.isClosed) try {
                        val p = java.net.DatagramPacket(buf, buf.size)
                        s.receive(p)
                        val m = Bencode.decode(buf.copyOf(p.length)) as Map<*, *>
                        val a = m["a"] as Map<*, *>
                        val from = InetSocketAddress(p.address, p.port)
                        val list = store.getOrPut(LinkCrypto.hex(a["info_hash"] as ByteArray)) { java.util.concurrent.ConcurrentHashMap.newKeySet() }
                        val r = HashMap<String, Any>()
                        r["id"] = ByteArray(20) { (i + 1).toByte() }
                        r["token"] = "tk".toByteArray()
                        if (String(m["q"] as ByteArray) == "announce_peer") list += from else {
                            asked.incrementAndGet()
                            r["values"] = list.map { it.address.address + byteArrayOf((it.port shr 8).toByte(), it.port.toByte()) }
                        }
                        val out = Bencode.encode(mapOf("t" to m["t"], "y" to "r", "r" to r))
                        s.send(java.net.DatagramPacket(out, out.size, from))
                    } catch (_: Exception) { }
                }.apply { isDaemon = true }.start()
            }
        }
        fun client() = LinkDht({ _, _ -> }, socks.map { "127.0.0.1" to it.localPort }, { listOf(it) })
        override fun close() = socks.forEach { it.close() }
    }

    /** The router of [n] lets an address in only for [ms] after [n] called it (no open port). */
    private fun behindARouter(n: LinkNode, ms: Long) {
        val called = java.util.concurrent.ConcurrentHashMap<InetSocketAddress, Long>()
        n.drop = { a ->
            if (Thread.currentThread().name == "anibox-link-recv") System.currentTimeMillis() - (called[a] ?: 0L) > ms
            else { called[a] = System.currentTimeMillis(); false }
        }
    }

    private fun away(name: String, other: String, dht: LinkDht): LinkNode =
        LinkNode(G, name, name, "tv", "test", port = 0, bind = InetAddress.getLoopbackAddress(), dht = dht, lanBroadcast = false, ipv6 = false,
            members = JSONObject().put(LinkCrypto.hex(LinkCrypto.deviceId(other)), JSONObject().put("name", other).put("addrs", JSONArray().put("127.0.0.1:9"))),
        ).also { nodes += it }

    /** 0.89.0: a device missing for over an hour is still called back within a minute (0.87.0 looked every 15 minutes). */
    @Test fun aPhoneBackAfterMonthsIsCalledBackSoon() = Book().use { book ->
        val shield = away("shield", "phone", book.client())
        behindARouter(shield, 8_000)
        shield.missingSince = System.currentTimeMillis() - 90L * 86_400_000
        shield.start()
        assertTrue(waitFor(20) { shield.meeting.optDouble("last", 0.0) > 0 })
        val phone = away("phone", "shield", book.client())
        behindARouter(phone, 8_000)
        phone.start()
        assertTrue(waitFor(50) { connected(phone, shield) && connected(shield, phone) })
    }

    @Test fun shortLooksAskOnlyTheNodesKnown() = Book().use { book ->
        val a = away("a", "b", book.client())
        a.meetingPoint = true
        val name = ByteArray(20) { 5 }
        assertNull(a.dht.recheck(name)) // never looked up whole
        a.start()
        assertTrue(waitFor(20) { a.meeting.optDouble("last", 0.0) > 0 })
        a.dht.lookup(name, a.port)
        Thread.sleep(200)
        assertEquals(listOf(a.port), a.dht.recheck(name)!!.map { it.port })
        book.socks.take(3).forEach { it.close() }
        assertNull(a.dht.recheck(name)) // too few answered: a whole look is due
    }

    /** 0.89.0: a clock that was wrong after a restart and is set back later doesn't stop the link for that long. */
    @Test fun aClockSetBackDoesntStopTheLink() {
        val b = node("b")
        val a = node("a", entry(b))
        a.clockOffset = 5 * 3_600_000L
        a.start()
        Thread.sleep(2_500) // with a clock 5 hours ahead: its hellos are refused
        b.start()
        assertFalse(waitFor(3) { connected(a, b) })
        a.clockOffset = 0L
        assertTrue(waitFor(15) { connected(a, b) })
    }

    private fun idNode(name: String, members: JSONObject = JSONObject(), group: ByteArray = G, identity: ByteArray? = null,
                       onKey: (ByteArray) -> Unit = {}, onMembers: (JSONObject) -> Unit = {}, onCatchup: (JSONObject) -> Unit = {},
                       joined: Long = 0L): LinkNode =
        LinkNode(group, name, name, "phone", "test", onKey = onKey, onMembers = onMembers, members = members, port = 0,
            bind = InetAddress.getLoopbackAddress(), meetingPoint = false, lanBroadcast = false, ipv6 = false, identity = identity,
            onCatchup = onCatchup, joined = joined).also { nodes += it }

    @Test fun aDeviceThatWasOffCatchesUp() {
        val saved = arrayOfNulls<JSONObject>(1)
        val keys = HashMap<String, ByteArray>()
        val cu = HashMap<String, JSONObject>()
        val idC = LinkCrypto.random(32)
        val c = idNode("c", identity = idC, onMembers = { saved[0] = it })
        val lost = idNode("lost")
        val a = idNode("a", entry(c, lost), onKey = { keys["a"] = it }, onCatchup = { cu["a"] = it })
        c.start(); lost.start(); a.start()
        assertTrue(waitFor { connected(a, c) && connected(a, lost) && a.peerFor(LinkCrypto.hex(c.me))?.pk?.contentEquals(c.pk) == true &&
            saved[0]?.optJSONObject(LinkCrypto.hex(a.me))?.optString("pk") == LinkCrypto.hex(a.pk) })
        val oldG = c.group
        c.stop() // c is off while the lost phone is removed
        val r = a.remove(listOf(LinkCrypto.hex(lost.me)))
        assertEquals(listOf("c"), r.catchUp)
        assertEquals(LinkCrypto.hex(oldG), cu["a"]!!.getJSONArray("old").getJSONObject(0).getString("g"))
        assertTrue(cu["a"]!!.getJSONObject("banned").has(LinkCrypto.hex(lost.me)))
        // c is back with what it saved, still on the old key
        val c2 = idNode("c", JSONObject(saved[0].toString()), group = oldG, identity = idC, onKey = { keys["c"] = it }, onCatchup = { cu["c"] = it })
        lost.drop = { it.port == a.port } // the lost phone tries c (it knows its key), never a
        c2.start()
        assertTrue(waitFor(20) { keys["c"]?.contentEquals(keys["a"]) == true })
        assertTrue(waitFor(20) { connected(a, c2) })
        assertTrue(c2.isBanned(LinkCrypto.hex(lost.me)))
        assertTrue(cu["c"]!!.getJSONObject("banned").has(LinkCrypto.hex(lost.me)))
        Thread.sleep(3000)
        assertFalse(connected(c2, lost))
        assertNull(c2.peerFor(LinkCrypto.hex(lost.me)))
    }

    @Test fun theLostDeviceCantPoseAsAnother() {
        val skA = LinkCrypto.random(32)
        val skLost = LinkCrypto.random(32)
        val a = idNode("a", identity = skA)
        val lost = idNode("lost", identity = skLost)
        val c = idNode("c", JSONObject().put(LinkCrypto.hex(a.me), JSONObject().put("name", "a").put("pk", LinkCrypto.hex(a.pk)))
            .put(LinkCrypto.hex(lost.me), JSONObject().put("name", "lost").put("pk", LinkCrypto.hex(lost.pk))))
        c.start()
        val fake = LinkCrypto.random(32)
        val gid = LinkCrypto.groupId(c.group)
        fun send(p: ByteArray) = java.net.DatagramSocket().use { it.send(java.net.DatagramPacket(p, p.size, InetSocketAddress("127.0.0.1", c.port))) }
        val now = System.currentTimeMillis() / 1000
        for (pair in listOf(LinkCrypto.pairKey(skLost, c.pk, lost.me, c.me), LinkCrypto.pairKey(skLost, a.pk, lost.me, a.me))) {
            send(LinkWire.makeCatchup(pair, gid, a.me, c.me, now, LinkCrypto.random(16), fake, listOf(a.me)))
        }
        Thread.sleep(500)
        assertFalse(c.group.contentEquals(fake))
        send(LinkWire.makeCatchup(LinkCrypto.pairKey(skA, c.pk, a.me, c.me), gid, a.me, c.me, now, LinkCrypto.random(16), fake, listOf(lost.me)))
        assertTrue(waitFor(5) { c.group.contentEquals(fake) })
        assertTrue(c.isBanned(LinkCrypto.hex(lost.me)))
        // a hello of the removed device is refused afterwards
        val (_, pub) = LinkCrypto.keypair()
        send(LinkWire.makeHello(c.group, lost.me, ByteArray(8), now, pub, LinkCrypto.random(16)))
        Thread.sleep(300)
        assertNull(c.peerFor(LinkCrypto.hex(lost.me)))
    }

    @Test fun catchupStateSurvivesARestart() {
        val a = idNode("a")
        val g0 = a.group
        val r = a.remove(listOf("0102030405060708"))
        assertTrue(r.catchUp.isEmpty())
        val st = a.catchupState()
        val a2 = LinkNode(a.group, "a", "a", "phone", "test", port = 0, bind = InetAddress.getLoopbackAddress(), meetingPoint = false,
            lanBroadcast = false, ipv6 = false, catchup = JSONObject(st.toString())).also { nodes += it }
        assertEquals(LinkCrypto.hex(g0), a2.catchupState().getJSONArray("old").getJSONObject(0).getString("g"))
        assertTrue(a2.isBanned("0102030405060708"))
        st.getJSONArray("old").getJSONObject(0).put("until", 1)
        st.put("banned", JSONObject().put("0102030405060708", 1))
        val a3 = LinkNode(a.group, "a", "a", "phone", "test", port = 0, bind = InetAddress.getLoopbackAddress(), meetingPoint = false,
            lanBroadcast = false, ipv6 = false, catchup = st).also { nodes += it }
        assertEquals(0, a3.catchupState().getJSONArray("old").length())
        assertFalse(a3.isBanned("0102030405060708"))
    }

    @Test fun parseAddrNeverLooksUpNames() {
        for (t in listOf("localhost:5", "[localhost]:5", "example.org:5", "[::1%lo]:5", "[abcd]:5")) assertNull(t, LinkWire.parseAddr(t))
        assertEquals("[2001:db8::1]:5", LinkWire.addrText(InetSocketAddress(InetAddress.getByName("2001:db8:0:0:0:0:0:1"), 5)))
    }

    // -- the key keeper (0.43.0) ---------------------------------------------------------------------------------------
    @Test fun sharedKeeperProofsAndCatchup() {
        val k = shared.getJSONObject("keeper")
        val pair = h(k.getString("pair")); val by = h(k.getString("by")); val to = h(k.getString("to")); val kpk = h(k.getString("kpk"))
        val n = k.getLong("n")
        assertEquals(k.getString("set_proof"), LinkCrypto.hex(LinkCrypto.keeperSetProof(pair, by, to, n, by, kpk)))
        assertEquals(k.getString("set_proof_none"), LinkCrypto.hex(LinkCrypto.keeperSetProof(pair, by, to, n + 1, ByteArray(0), ByteArray(0))))
        val removed = (0 until k.getJSONArray("removed").length()).map { h(k.getJSONArray("removed").getString(it)) }
        val g = h(k.getString("g"))
        assertEquals(k.getString("key_proof"), LinkCrypto.hex(LinkCrypto.keeperKeyProof(pair, by, to, k.getLong("kn"), g, removed)))
        val ids = (0 until k.getJSONArray("ids").length()).map { h(k.getJSONArray("ids").getString(it)) }
        assertEquals(k.getString("ask_take"), LinkCrypto.hex(LinkCrypto.keeperAskProof(pair, "take", to, by, k.getLong("ts"))))
        assertEquals(k.getString("ask_remove"), LinkCrypto.hex(LinkCrypto.keeperAskProof(pair, "remove", to, by, k.getLong("ts"), ids)))
        assertEquals(k.getString("check"), LinkCrypto.keeperCheck(pair, by, to, k.getLong("ts"))) // 0.50.0
        assertEquals(k.getString("ask_yes"), LinkCrypto.hex(LinkCrypto.keeperAskProof(pair, "yes", to, by, k.getLong("ts"))))
        val c = k.getJSONObject("catchup")
        val chain = listOf(LinkWire.Statement(by, by, kpk, n) to h(k.getString("set_proof")),
            LinkWire.Statement(by, ByteArray(0), ByteArray(0), n + 1) to h(k.getString("set_proof_none")))
        val pkt = LinkWire.makeCatchupK(pair, h(c.getString("old_gid")), by, to, c.getLong("ts"), h(c.getString("nonce")), g, removed,
            LinkWire.Vouch(by, k.getLong("kn"), h(k.getString("key_proof"))), chain)
        assertEquals(c.getString("packet"), LinkCrypto.hex(pkt))
        val got = LinkWire.readCatchup(pair, pkt)!!
        assertEquals(k.getLong("kn"), got.vouch!!.kn)
        assertEquals(listOf(n, n + 1), got.chain.map { it.n })
        assertEquals(0, got.chain[1].keeper.size)
        assertEquals(k.getString("set_proof"), LinkCrypto.hex(got.chain[0].proof))
        assertNull(LinkWire.readCatchup(LinkCrypto.random(32), pkt))
    }

    private val sks = HashMap<String, ByteArray>()

    /** a, b and c linked with each other, every device key pinned everywhere. */
    private fun three(): List<LinkNode> {
        // 0.50.0: a joined first, so it decides who becomes the first key keeper (and names itself at once)
        val ns = listOf("a" to 100L, "b" to 200L, "c" to 300L).map { (n, jt) -> idNode(n, identity = LinkCrypto.random(32).also { sks[n] = it }, joined = jt) }
        for (x in ns) for (y in ns) if (x !== y) x.addMember(y.me, y.name, InetSocketAddress("127.0.0.1", y.port))
        ns.forEach { it.start() }
        assertTrue(waitFor(20) { ns.all { x -> ns.all { y -> x === y || (connected(x, y) && x.peerFor(LinkCrypto.hex(y.me))?.pk?.contentEquals(y.pk) == true
            && x.peerFor(LinkCrypto.hex(y.me))?.jt == y.joined) } } })
        return ns
    }

    /** 0.50.0: [asker] asks; [to] sees the same digits and answers. */
    private fun askAndAnswer(asker: LinkNode, to: LinkNode, yes: Boolean) {
        val r = asker.setKeeper(true)
        assertTrue(r.ok && r.asked)
        assertTrue(waitFor(10) { to.keeperAsksNow().isNotEmpty() })
        assertEquals(r.check, to.keeperAsksNow()[0].check)
        assertTrue(to.answerKeeperAsk(LinkCrypto.hex(asker.me), yes))
    }

    @Test fun nobodyBecomesKeeperWithoutAnAccept() {
        val (a, b, c) = three()
        askAndAnswer(c, a, false) // no keeper yet: a decides
        assertTrue(b.keeperAsksNow().isEmpty())
        assertTrue(waitFor(10) { c.myKeeperAsk()?.state == "declined" })
        assertTrue(listOf(a, b, c).all { it.keeper() == null })
        assertFalse(a.answerKeeperAsk(LinkCrypto.hex(c.me), true)) // answered once
        // c names itself anyway (as 0.49.0 did): refused
        val n = System.currentTimeMillis() / 1000 + 50
        for (x in listOf(a, b)) {
            val proof = LinkCrypto.keeperSetProof(LinkCrypto.pairKey(sks["c"]!!, x.pk, c.me, x.me), c.me, x.me, n, c.me, c.pk)
            val st = JSONObject().put("by", LinkCrypto.hex(c.me)).put("keeper", LinkCrypto.hex(c.me)).put("kpk", LinkCrypto.hex(c.pk)).put("n", n)
                .put("p", JSONObject().put(LinkCrypto.hex(x.me), LinkCrypto.hex(proof)))
            x.lock.withLockT { x.onKeeper(x.peerFor(LinkCrypto.hex(c.me))!!, JSONObject().put("st", st).toString().toByteArray()) }
            assertNull(x.keeper())
        }
        askAndAnswer(c, a, true)
        assertTrue(keeperEverywhere(listOf(a, b, c), c))
        assertNull(c.myKeeperAsk())
    }

    private fun keeperEverywhere(ns: List<LinkNode>, k: LinkNode?): Boolean = waitFor(10) { ns.all { it.keeper()?.id == k?.let { n -> LinkCrypto.hex(n.me) } } }

    private fun injectKey(n: LinkNode, from: LinkNode, body: JSONObject) =
        n.lock.withLockT { n.onKeyFrame(n.peerFor(LinkCrypto.hex(from.me))!!, body.toString().toByteArray()) }

    @Test fun keeperSetAndKeyChanges() {
        val (a, b, c) = three()
        assertNull(a.keeper())
        assertFalse(a.catchupState().has("keeper"))
        assertTrue(a.setKeeper(true).ok)
        assertTrue(keeperEverywhere(listOf(a, b, c), a))
        assertTrue(a.keeper()!!.me)
        assertEquals("a", b.keeper()!!.name)
        // a KEY frame from c (not the keeper) is refused by b
        val g0 = b.group
        val fake = LinkCrypto.random(32)
        injectKey(b, c, JSONObject().put("key", LinkCrypto.hex(fake)).put("removed", JSONArray()))
        injectKey(b, c, JSONObject().put("key", LinkCrypto.hex(fake)).put("removed", JSONArray()).put("kid", LinkCrypto.hex(a.me)).put("kn", 1L shl 40)
            .put("kp", LinkCrypto.hex(LinkCrypto.keeperKeyProof(LinkCrypto.pairKey(sks["c"]!!, b.pk, c.me, b.me), a.me, b.me, 1L shl 40, fake, emptyList()))))
        Thread.sleep(1500)
        assertArrayEquals(g0, b.group)
        // the keeper's own removal is taken
        val r = a.remove(listOf("0102030405060708"))
        assertEquals(listOf("b", "c"), r.reached.sorted())
        assertTrue(waitFor { b.group.contentEquals(a.group) && c.group.contentEquals(a.group) })
        assertTrue(b.isBanned("0102030405060708"))
        // Remove pressed on b: the keeper does it
        val g1 = a.group
        val r2 = b.remove(listOf("1112131415161718"))
        assertTrue(r2.viaKeeper)
        assertTrue(waitFor { !a.group.contentEquals(g1) && b.group.contentEquals(a.group) && c.group.contentEquals(a.group) })
        // Remove of the keeper itself is refused
        assertEquals("keeper_itself", b.remove(listOf(LinkCrypto.hex(a.me))).error)
    }

    @Test fun keeperHandOverSwitchOffAndOff() {
        val (a, b, c) = three()
        a.setKeeper(true)
        assertTrue(keeperEverywhere(listOf(a, b, c), a))
        askAndAnswer(b, a, true) // 0.50.0: a (the keeper) accepts the hand-over
        assertTrue(keeperEverywhere(listOf(a, b, c), b))
        assertTrue(c.setKeeper(false).ok) // not the keeper: nothing changes
        assertTrue(keeperEverywhere(listOf(a, b, c), b))
        assertTrue(b.setKeeper(false).ok)
        assertTrue(keeperEverywhere(listOf(a, b, c), null))
        val g = LinkCrypto.random(32)
        val key = JSONObject().put("key", LinkCrypto.hex(g)).put("removed", JSONArray())
        injectKey(a, c, key); injectKey(b, c, key); injectKey(c, a, key) // back to 0.42.0: any device's key counts
        assertTrue(waitFor(5) { listOf(a, b, c).all { it.group.contentEquals(g) } })
        // the keeper switched off (stopped): Remove and the switch need it on
        assertTrue(waitFor(20) { connected(c, a) && connected(c, b) })
        askAndAnswer(c, a, true) // no keeper: a decides
        assertTrue(waitFor(20) { a.keeper()?.id == LinkCrypto.hex(c.me) && b.keeper()?.id == LinkCrypto.hex(c.me) })
        c.stop()
        b.lock.withLockT { b.peerFor(LinkCrypto.hex(c.me))!!.let { p -> b.dropChannel(p); p.addrs.clear() } } // b notices at once
        val r = b.remove(listOf(LinkCrypto.hex(a.me)))
        assertEquals("keeper_off", r.error)
        assertEquals("c", r.keeper)
        assertEquals("keeper_off", b.setKeeper(true).error)
    }

    @Test fun removedDeviceCantClaimKeeper() {
        val (a, _, c) = three()
        val skLost = LinkCrypto.random(32)
        val lost = idNode("lost", identity = skLost)
        c.addMember(lost.me, "lost", null, lost.pk)
        a.setKeeper(true)
        assertTrue(waitFor { c.keeper()?.id == LinkCrypto.hex(a.me) })
        val n = System.currentTimeMillis() / 1000 + 100
        val proof = LinkCrypto.keeperSetProof(LinkCrypto.pairKey(skLost, c.pk, lost.me, c.me), lost.me, c.me, n, lost.me, lost.pk)
        val st = JSONObject().put("by", LinkCrypto.hex(lost.me)).put("keeper", LinkCrypto.hex(lost.me)).put("kpk", LinkCrypto.hex(lost.pk)).put("n", n)
            .put("p", JSONObject().put(LinkCrypto.hex(c.me), LinkCrypto.hex(proof)))
        c.lock.withLockT { c.onKeeper(c.peerFor(LinkCrypto.hex(lost.me))!!, JSONObject().put("st", st).toString().toByteArray()) }
        assertEquals(LinkCrypto.hex(a.me), c.keeper()?.id)
        // a device with no keeper yet refuses a banned device's claim too
        val d = LinkNode(G, "d", "d", "phone", "test", port = 0, bind = InetAddress.getLoopbackAddress(), meetingPoint = false, lanBroadcast = false,
            ipv6 = false, catchup = JSONObject().put("banned", JSONObject().put(LinkCrypto.hex(lost.me), System.currentTimeMillis() / 1000 + 999))).also { nodes += it }
        d.addMember(lost.me, "lost", null, lost.pk)
        val p2 = LinkCrypto.keeperSetProof(LinkCrypto.pairKey(skLost, d.pk, lost.me, d.me), lost.me, d.me, n, lost.me, lost.pk)
        st.put("p", JSONObject().put(LinkCrypto.hex(d.me), LinkCrypto.hex(p2)))
        d.lock.withLockT { d.onKeeper(d.peerFor(LinkCrypto.hex(lost.me))!!, JSONObject().put("st", st).toString().toByteArray()) }
        assertNull(d.keeper())
    }

    @Test fun keeperStateSurvivesARestart() {
        val sk = LinkCrypto.random(32)
        val a = idNode("a", identity = sk)
        a.setKeeper(true)
        val a2 = LinkNode(a.group, "a", "a", "phone", "test", port = 0, bind = InetAddress.getLoopbackAddress(), meetingPoint = false,
            lanBroadcast = false, ipv6 = false, identity = sk, catchup = JSONObject(a.catchupState().toString())).also { nodes += it }
        assertTrue(a2.keeper()!!.me)
    }
}
