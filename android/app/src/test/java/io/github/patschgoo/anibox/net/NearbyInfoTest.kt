package io.github.patschgoo.anibox.net

import io.github.patschgoo.anibox.sync.SyncTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONObject
import java.io.File

class NearbyInfoTest {
    private val target = SyncTarget("SHIELD", "External USB drive-1a2b3c4d", "NVIDIA_SHIELD/Anime/AniBox Sync", "DESKTOP-TEST", "192.0.2.10", "100.64.0.7")

    @Test fun codeIsSixDigitsAndStable() {
        val c = NearbyInfo.code("abc123")
        assertEquals(6, c.length)
        assertTrue(c.all { it.isDigit() })
        assertEquals(c, NearbyInfo.code("abc123"))
        assertEquals("482 913", NearbyInfo.spaced("482913"))
        assertTrue(NearbyInfo.sameCode("482 913", "482913"))
        assertFalse(NearbyInfo.sameCode("", ""))
    }

    @Test fun whatOneDeviceAnnouncesTheOtherReads() {
        val txt = NearbyInfo.txt("abc123", NearbyInfo.KIND_TV, "SHIELD", "0.33.0", target)
        assertFalse(txt.values.any { it.contains("password", ignoreCase = true) })
        val d = NearbyInfo.parse(txt, "192.0.2.10")!!
        assertEquals("abc123", d.id)
        assertEquals("SHIELD", d.name)
        assertTrue(d.isTv)
        assertFalse("code" in txt) // 1.63/0.35: the pairing code is never announced
        assertEquals(target, d.target)
    }

    @Test fun aTvWithoutAnAddressGivesWhereItAnswered() {
        // Only an older TV (no pv): one that can pair is never reached where its answer came from (security review #1).
        val old = NearbyInfo.txt("tv1", NearbyInfo.KIND_TV, "SHIELD", "0.33.0", target.copy(address = "", tailscale = "")) - "pv"
        assertEquals("192.0.2.20", NearbyInfo.parse(old, "192.0.2.20")!!.target!!.address)
        val txt = NearbyInfo.txt("tv1", NearbyInfo.KIND_TV, "SHIELD", "0.36.0", target.copy(address = "", tailscale = ""), "abcd1234", 49999)
        assertEquals("", NearbyInfo.parse(txt, "192.0.2.20")!!.target!!.address)
        // A phone's answer address isn't the drives' address.
        val phone = NearbyInfo.txt("p1", NearbyInfo.KIND_PHONE, "Pixel", "0.33.0", target.copy(address = "", tailscale = ""))
        assertEquals("", NearbyInfo.parse(phone, "192.0.2.30")!!.target!!.address)
    }

    @Test fun deviceWithoutLibraryAndForeignRecords() {
        val d = NearbyInfo.parse(NearbyInfo.txt("pc1", NearbyInfo.KIND_PC, "DESKTOP-TEST", "1.59.0", null), "192.0.2.40")!!
        assertNull(d.target)
        assertTrue(d.isPc)
        assertNull(NearbyInfo.parse(mapOf("name" to "x"), "192.0.2.1"))
        assertNull(NearbyInfo.parse(mapOf("id" to "a", "v" to "2"), "192.0.2.1"))
    }
}

/** The PC (nearby.py) and the apps make the same codes and read the same lines (app/tests/shared/nearby.json). */
class NearbySharedTest {
    @Test fun sameCodesAsThePc() {
        val f = listOf("../../app/tests/shared/nearby.json", "../app/tests/shared/nearby.json", "app/tests/shared/nearby.json").map { File(it) }.first { it.exists() }
        val o = JSONObject(f.readText())
        val codes = o.getJSONArray("codes")
        for (i in 0 until codes.length()) {
            val c = codes.getJSONObject(i)
            assertEquals(c.getString("code"), NearbyInfo.code(c.getString("id")))
        }
        val t = o.getJSONObject("txt")
        val d = NearbyInfo.parse(t.keys().asSequence().associateWith { t.getString(it) }, "192.0.2.99")!!
        assertEquals("SHIELD", d.target!!.host)
        assertEquals("192.0.2.10", d.target!!.address)
    }

    /** 0.35.2 / PC 1.63.3: the code on a device's screen is checked live by that device, the same maths as the PC. */
    @Test fun sameLiveCheckAsThePc() {
        val f = listOf("../../app/tests/shared/nearby.json", "../app/tests/shared/nearby.json", "app/tests/shared/nearby.json").map { File(it) }.first { it.exists() }
        val pair = JSONObject(f.readText()).getJSONObject("pair")
        val t = pair.getJSONObject("txt")
        val txt = t.keys().asSequence().associateWith { t.getString(it) }
        val canon = pair.getString("canonical")
        assertEquals(canon, NearbyInfo.canonical(txt))
        val key = NearbyInfo.pairKey(pair.getString("secret"), pair.getString("salt"), txt.getValue("id"))
        assertEquals(pair.getString("key"), key.joinToString("") { "%02x".format(it) })
        assertEquals(pair.getString("m1"), NearbyInfo.joinMac(key, pair.getString("nj"), canon))
        assertEquals(pair.getString("m2"), NearbyInfo.deviceMac(key, pair.getString("nj"), pair.getString("nd"), canon))
        val d = NearbyInfo.parse(txt, "192.0.2.10")!!
        assertTrue(d.canPair)
        assertEquals(49999, d.port)
        assertFalse(txt.values.any { it.contains(pair.getString("secret")) }) // nothing from the code is announced
        // Older (pv=2) proofs, closed windows and odd lines are never used
        val oldV2 = pair.getJSONObject("oldV2")
        val old = NearbyInfo.parse(oldV2.keys().asSequence().associateWith { oldV2.getString(it) }, "192.0.2.10")!!
        assertFalse(old.canPair)
        assertFalse(old.pairable)
        val closedTxt = pair.getJSONObject("closedTxt")
        val closed = NearbyInfo.parse(closedTxt.keys().asSequence().associateWith { closedTxt.getString(it) }, "192.0.2.10")!!
        assertTrue(closed.pairable)
        assertFalse(closed.canPair)
        val bad = pair.getJSONArray("badPorts")
        for (i in 0 until bad.length()) {
            val b = bad.getJSONObject(i)
            val odd = NearbyInfo.parse(txt + mapOf("salt" to b.getString("salt"), "pp" to b.getString("pp")), "192.0.2.10")!!
            assertFalse(b.toString(), odd.canPair)
        }
        // Two answers that both pass but name different folders: neither is used
        val twin = NearbyInfo.parse(txt + mapOf("host" to "EVIL", "share" to "Steal"), "192.0.2.66")!!
        assertEquals(null to NearbyInfo.CONFLICT, NearbyInfo.matching(listOf(twin, d), "abc123", "482913") { _, _, _ -> NearbyInfo.OK })
        assertEquals(d to NearbyInfo.OK, NearbyInfo.matching(listOf(twin, d), "abc123", "482913") { x, _, _ -> if (x === d) NearbyInfo.OK else NearbyInfo.UNREACHABLE })
    }

    /** 0.40.0 review: AniBox Link's key over the code check; the side with more linked devices keeps its key. */
    @Test fun linkKeyGoesToTheSmallerGroup() {
        val mine = ByteArray(32) { 1 }
        val theirs = ByteArray(32) { 2 }
        val seen = ArrayList<Pair<ByteArray?, Int>>()
        var lines: Map<String, String> = emptyMap()
        val server = PairServer("dev1", "123456", "a1b2c3d4", { NearbyInfo.canonical(lines) }, {}, bindLoopback = true,
            linkKey = { o, n, _ -> seen += o to n; if (o != null && n > 0) o else mine })
        try {
            lines = NearbyInfo.txt("dev1", NearbyInfo.KIND_TV, "SHIELD", "0.40.0", SyncTarget("SHIELD", "Drive-A", "x", "", "192.0.2.10", ""), "a1b2c3d4", server.port)
            val real = NearbyInfo.parse(lines, "127.0.0.1")!!
            NearbyInfo.linkOffer = { theirs to 3 }
            assertEquals(NearbyInfo.OK, NearbyInfo.check(real, "123456"))
            assertTrue(seen.last().first!!.contentEquals(theirs))
            assertEquals(3, seen.last().second)
            assertTrue(NearbyInfo.linkKeys.remove("dev1")!!.contentEquals(theirs))
            NearbyInfo.linkOffer = { null }
            assertEquals(NearbyInfo.OK, NearbyInfo.check(real, "123456"))
            assertTrue(NearbyInfo.linkKeys.remove("dev1")!!.contentEquals(mine))
        } finally {
            NearbyInfo.linkOffer = { null }
            server.close()
        }
    }

    /** 0.41.0 (pv=4): a check without a one-time key (0.40.0's) is answered, but no link key travels with it. */
    @Test fun oldStyleCheckGetsNoLinkKey() {
        var lines: Map<String, String> = emptyMap()
        val server = PairServer("dev1", "123456", "a1b2c3d4", { NearbyInfo.canonical(lines) }, {}, bindLoopback = true,
            linkKey = { _, _, _ -> ByteArray(32) { 7 } })
        try {
            lines = NearbyInfo.txt("dev1", NearbyInfo.KIND_TV, "SHIELD", "0.41.0", SyncTarget("SHIELD", "Drive-A", "x", "", "192.0.2.10", ""), "a1b2c3d4", server.port)
            assertEquals("5", lines["pv"])
            val key = NearbyInfo.pairKey("123456", "a1b2c3d4", "dev1")
            val nj = "00112233aabbccdd"
            val (lk, lm) = io.github.patschgoo.anibox.net.link.LinkCrypto.wrapKey(key, nj, NearbyInfo.JOIN_NONCE, ByteArray(32) { 9 })
            val req = JSONObject().put("id", "dev1").put("nj", nj).put("m1", NearbyInfo.joinMac(key, nj, NearbyInfo.canonical(lines)))
                .put("lk", lk).put("lm", lm).put("ln", 3)
            val ans = java.net.Socket("127.0.0.1", server.port).use { s ->
                s.soTimeout = 4000
                s.getOutputStream().apply { write((req.toString() + "\n").toByteArray()); flush() }
                JSONObject(NearbyInfo.readLine(s.getInputStream()))
            }
            assertTrue(ans.has("m2"))
            assertFalse(ans.has("lk"))
            assertFalse(ans.has("e"))
            // a one-time key that isn't vouched for with the code's key isn't used either
            val pub = io.github.patschgoo.anibox.net.link.LinkCrypto.hex(io.github.patschgoo.anibox.net.link.LinkCrypto.keypair().second)
            val req2 = JSONObject().put("id", "dev1").put("nj", nj).put("m1", NearbyInfo.joinMac(key, nj, NearbyInfo.canonical(lines)))
                .put("e", pub).put("me", NearbyInfo.ephJoinMac(key, nj, "00".repeat(32)))
            val ans2 = java.net.Socket("127.0.0.1", server.port).use { s ->
                s.soTimeout = 4000
                s.getOutputStream().apply { write((req2.toString() + "\n").toByteArray()); flush() }
                JSONObject(NearbyInfo.readLine(s.getInputStream()))
            }
            assertTrue(ans2.has("m2"))
            assertFalse(ans2.has("e"))
        } finally {
            server.close()
        }
    }

    /** The live check over a real socket: the right code passes, a forged folder or wrong code doesn't, 5 wrong ones close it. */
    @Test fun liveCheckOverARealSocket() {
        var lines: Map<String, String> = emptyMap()
        var closed = 0
        val server = PairServer("dev1", "123456", "a1b2c3d4", { NearbyInfo.canonical(lines) }, { closed++ }, bindLoopback = true)
        try {
            lines = NearbyInfo.txt("dev1", NearbyInfo.KIND_TV, "SHIELD", "0.35.2", SyncTarget("SHIELD", "Drive-A", "x", "", "192.0.2.10", ""), "a1b2c3d4", server.port)
            val real = NearbyInfo.parse(lines, "127.0.0.1")!!
            assertEquals(NearbyInfo.OK, NearbyInfo.check(real, "123 456"))
            assertEquals(real to NearbyInfo.OK, NearbyInfo.matching(listOf(real), "dev1", "123456"))
            assertEquals(NearbyInfo.WRONG, NearbyInfo.check(real, "654321"))
            val forged = NearbyInfo.parse(lines + ("share" to "Steal"), "127.0.0.1")!!
            assertEquals(NearbyInfo.WRONG, NearbyInfo.check(forged, "123456"))
            repeat(NearbyInfo.MAX_WRONG) { NearbyInfo.check(real, "000000") }
            assertEquals(1, closed)
            assertFalse(NearbyInfo.check(real, "123456") == NearbyInfo.OK)
        } finally {
            server.close()
        }
    }

    /** Security review #1: a device that can pair, repeated from another address, isn't reached there. */
    @Test fun replayFromAnotherAddressIsntUsed() {
        val f = listOf("../../app/tests/shared/nearby.json", "../app/tests/shared/nearby.json", "app/tests/shared/nearby.json").map { File(it) }.first { it.exists() }
        val r = JSONObject(f.readText()).getJSONObject("replay")
        val t = r.getJSONObject("txt")
        val d = NearbyInfo.parse(t.keys().asSequence().associateWith { t.getString(it) }, r.getString("from"))!!
        assertEquals("", d.target!!.address)
    }

    /** Security review #3: a made-up answer can't make the reader loop or keep more than its limits. */
    @Test fun craftedAnswersAreCapped() {
        val loop = ByteArray(12) + byteArrayOf(0xC0.toByte(), 12) // a name pointing at itself
        loop[5] = 1 // one question
        assertTrue(UnicastMdns.parse(loop, "192.0.2.1").isEmpty())
        assertTrue(UnicastMdns.parse(ByteArray(3), "192.0.2.1").isEmpty())
        // 20 instances with TXT lines in one packet: at most MAX_INSTANCES are read
        val out = java.io.ByteArrayOutputStream()
        out.write(byteArrayOf(0, 0, 0x84.toByte(), 0, 0, 0, 0, 20, 0, 0, 0, 0))
        for (i in 0 until 20) {
            for (label in "i$i._anibox._tcp.local".split('.')) { out.write(label.length); out.write(label.toByteArray()) }
            out.write(0)
            val line = "id=x$i".toByteArray()
            out.write(byteArrayOf(0, 16, 0, 1, 0, 0, 0, 120, 0, (line.size + 1).toByte(), line.size.toByte()))
            out.write(line)
        }
        assertEquals(NearbyInfo.MAX_INSTANCES, UnicastMdns.parse(out.toByteArray(), "192.0.2.1").size)
        // a name longer than 255 bytes is not read
        val long = java.io.ByteArrayOutputStream()
        long.write(byteArrayOf(0, 0, 0x84.toByte(), 0, 0, 0, 0, 1, 0, 0, 0, 0))
        repeat(5) { long.write(63); long.write(ByteArray(63) { 'a'.code.toByte() }) }
        for (label in "_anibox._tcp.local".split('.')) { long.write(label.length); long.write(label.toByteArray()) }
        long.write(0)
        long.write(byteArrayOf(0, 16, 0, 1, 0, 0, 0, 120, 0, 5, 4) + "id=y".toByteArray())
        assertTrue(UnicastMdns.parse(long.toByteArray(), "192.0.2.1").isEmpty())
    }

    /** Review #7 (0.35): an answer to the direct (unicast) question reads like a multicast one. */
    @Test fun unicastAnswerIsRead() {
        val f = listOf("../../app/tests/shared/nearby.json", "../app/tests/shared/nearby.json", "app/tests/shared/nearby.json").map { File(it) }.first { it.exists() }
        val o = JSONObject(f.readText())
        val hex = o.getString("unicast_answer_hex")
        val bytes = ByteArray(hex.length / 2) { hex.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
        val answers = UnicastMdns.parse(bytes, o.getString("unicast_answer_from"))
        assertEquals(1, answers.size)
        val d = NearbyInfo.parse(answers[0].txt, answers[0].address)!!
        assertEquals("abc123", d.id)
        assertTrue(d.canPair)
        assertEquals(36, UnicastMdns.query().size) // header, _anibox._tcp.local, PTR, QU
        assertEquals(253, UnicastMdns.targets("192.168.178.20").size)
        assertTrue(UnicastMdns.targets("8.8.8.8").isEmpty())
    }

    /** Final review #3, #20, #27: the same cleaning on both sides. */
    @Test fun sameCleaningAsThePc() {
        val f = listOf("../../app/tests/shared/nearby.json", "../app/tests/shared/nearby.json", "app/tests/shared/nearby.json").map { File(it) }.first { it.exists() }
        val o = JSONObject(f.readText())
        val ids = o.getJSONArray("ids")
        for (i in 0 until ids.length()) assertEquals(ids.getJSONObject(i).getString("clean"), NearbyInfo.cleanId(ids.getJSONObject(i).getString("raw")))
        val refused = o.getJSONArray("refused")
        for (i in 0 until refused.length()) {
            val r = refused.getJSONObject(i)
            assertNull(NearbyInfo.parse(mapOf("id" to "a1", "host" to r.getString("host"), "share" to r.getString("share")), "192.0.2.10")!!.target)
        }
        val paths = o.getJSONArray("paths")
        for (i in 0 until paths.length()) assertEquals(paths.getJSONObject(i).getString("clean"), SyncTarget.cleanPath(paths.getJSONObject(i).getString("raw")))
        val long = NearbyInfo.txt("a1", NearbyInfo.KIND_TV, "SHIELD", "0.34.0", SyncTarget("SHIELD", "D", o.getString("longPath"), "", "", ""))
        assertFalse("path" in long)
        assertFalse("host" in long)
    }
}
