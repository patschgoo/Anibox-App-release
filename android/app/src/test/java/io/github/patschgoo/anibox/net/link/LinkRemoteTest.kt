package io.github.patschgoo.anibox.net.link

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress

/** Link from anywhere (0.47.0, map I46): the PC's shared cases (app/tests/shared/linkremote.json) and two devices meeting
 *  only through a fake public meeting point on loopback. */
class LinkRemoteTest {
    private val shared: JSONObject by lazy {
        val f = listOf("../../app/tests/shared/linkremote.json", "../app/tests/shared/linkremote.json", "app/tests/shared/linkremote.json")
            .map { File(it) }.first { it.exists() }
        JSONObject(f.readText())
    }

    @Test fun keysMatchThePc() {
        val a = shared.getJSONArray("keys")
        for (i in 0 until a.length()) {
            val c = a.getJSONObject(i)
            val code = c.getString("code")
            assertEquals(c.getString("group"), LinkCrypto.hex(LinkRemote.groupKey(code)))
            assertEquals(c.getString("secret") to c.getString("salt"), LinkRemote.pairSecret(code))
            assertEquals(c.getString("spaced"), LinkRemote.spaced(code))
        }
    }

    /** 0.60.0 (review A5): share-with-friends codes use their own recipe (the PC's kind=guest cases). */
    @Test fun guestKeysMatchThePc() {
        val a = shared.getJSONArray("guest")
        assertTrue(a.length() > 0)
        for (i in 0 until a.length()) {
            val c = a.getJSONObject(i)
            assertEquals("guest", c.getString("kind"))
            val code = c.getString("code")
            assertEquals(c.getString("group"), LinkCrypto.hex(LinkRemote.groupKey(code, LinkRemote.KIND_GUEST)))
            assertEquals(c.getString("secret") to c.getString("salt"), LinkRemote.pairSecret(code, LinkRemote.KIND_GUEST))
            // a share code never opens Link from anywhere, nor the other way round
            assertTrue(LinkCrypto.hex(LinkRemote.groupKey(code)) != c.getString("group"))
            assertTrue(LinkRemote.pairSecret(code).second != c.getString("salt"))
        }
    }

    @Test fun normalizeMatchesThePc() {
        val a = shared.getJSONArray("normalize")
        for (i in 0 until a.length()) {
            val p = a.getJSONArray(i)
            assertEquals(p.getString(0), p.getString(1), LinkRemote.normalize(p.getString(0)))
        }
    }

    @Test fun newCodes() {
        val codes = (1..50).map { LinkRemote.newCode() }.toSet()
        assertEquals(50, codes.size)
        codes.forEach { assertEquals(it, LinkRemote.normalize(it)) }
    }

    /** A one-node public address book: stores who announced under a name and hands it out. */
    private class FakeDht {
        val sock = DatagramSocket(InetSocketAddress(InetAddress.getLoopbackAddress(), 0))
        val store = HashMap<String, MutableList<InetSocketAddress>>()

        init {
            Thread({
                val buf = ByteArray(4096)
                while (true) {
                    val pkt = DatagramPacket(buf, buf.size)
                    try { sock.receive(pkt) } catch (_: Exception) { return@Thread }
                    try { answer(buf.copyOf(pkt.length), pkt.socketAddress as InetSocketAddress) } catch (_: Exception) {}
                }
            }, "fake-dht").apply { isDaemon = true }.start()
        }

        @Suppress("UNCHECKED_CAST")
        private fun answer(data: ByteArray, from: InetSocketAddress) {
            val m = Bencode.decode(data) as Map<String, Any>
            val q = String(m["q"] as? ByteArray ?: return, Charsets.ISO_8859_1)
            val args = m["a"] as? Map<String, Any> ?: emptyMap()
            val hash = LinkCrypto.hex(args["info_hash"] as? ByteArray ?: ByteArray(0))
            val r = HashMap<String, Any>()
            r["id"] = ByteArray(20) { 'N'.code.toByte() }
            synchronized(store) {
                if (q == "get_peers") {
                    store[hash]?.takeIf { it.isNotEmpty() }?.let { list ->
                        r["values"] = list.map { a -> a.address.address + byteArrayOf((a.port shr 8).toByte(), a.port.toByte()) }
                    }
                    r["token"] = "tk".toByteArray()
                } else if (q == "announce_peer") {
                    val implied = (args["implied_port"] as? Long ?: 0L) != 0L
                    val port = if (implied) from.port else (args["port"] as Long).toInt()
                    store.getOrPut(hash) { ArrayList() } += InetSocketAddress(from.address, port)
                }
            }
            val out = Bencode.encode(mapOf("t" to (m["t"] as ByteArray), "y" to "r", "r" to r,
                "ip" to (from.address.address + byteArrayOf((from.port shr 8).toByte(), from.port.toByte()))))
            sock.send(DatagramPacket(out, out.size, from))
        }

        fun dht() = LinkDht({ _, _ -> }, bootstrap = listOf("127.0.0.1" to sock.localPort), resolve = { listOf(it) })
    }

    @Test fun linksThroughTheMeetingPoint() {
        val fake = FakeDht()
        val g = LinkCrypto.random(32)
        val done = ArrayList<String>()
        val lo = InetAddress.getLoopbackAddress()
        val host = LinkRemote.Host("Living room PC", "pc", "t", linkKey = { _, _, _ -> g }, onDone = { synchronized(done) { done += it } },
            openPort = false, bind = lo, dht = fake.dht(), ipv6 = false)
        try {
            val r = LinkRemote.join(host.code.lowercase(), "Phone", "phone", "t", waitMs = 40_000, bind = lo, dht = fake.dht(), ipv6 = false)
            assertEquals(LinkRemote.OK, r.result)
            assertTrue(g.contentEquals(r.key))
            assertEquals("Living room PC", r.name)
            assertEquals("linked", host.state)
            val end = System.currentTimeMillis() + 5000
            while (synchronized(done) { done.isEmpty() } && System.currentTimeMillis() < end) Thread.sleep(50)
            assertEquals(listOf("Phone"), synchronized(done) { done.toList() })
        } finally {
            host.close()
            fake.sock.close()
        }
    }

    @Test fun wrongCodeFindsNobody() {
        val fake = FakeDht()
        val lo = InetAddress.getLoopbackAddress()
        val host = LinkRemote.Host("PC", "pc", "t", linkKey = { _, _, _ -> LinkCrypto.random(32) }, openPort = false, bind = lo,
            dht = fake.dht(), ipv6 = false)
        try {
            val other = if (host.code == "0".repeat(12)) "1".repeat(12) else "0".repeat(12)
            assertEquals(LinkRemote.NOT_FOUND, LinkRemote.join(other, "P", "phone", "t", waitMs = 4000, bind = lo, dht = fake.dht(), ipv6 = false).result)
            assertEquals("waiting", host.state)
        } finally {
            host.close()
            fake.sock.close()
        }
    }

    @Test fun notACode() {
        assertEquals(LinkRemote.CODE, LinkRemote.join("12345", "P", "phone", "t", waitMs = 100).result)
    }
}
