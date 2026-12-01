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
        // Only an older TV (no pv=2): one that can pair is never reached where its answer came from (security review #1).
        val old = NearbyInfo.txt("tv1", NearbyInfo.KIND_TV, "SHIELD", "0.33.0", target.copy(address = "", tailscale = "")) - "pv"
        assertEquals("192.0.2.20", NearbyInfo.parse(old, "192.0.2.20")!!.target!!.address)
        val txt = NearbyInfo.txt("tv1", NearbyInfo.KIND_TV, "SHIELD", "0.36.0", target.copy(address = "", tailscale = ""), "111222", "abcd1234")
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

    /** Cross-check of review #3 (0.35): the code on a device's screen proves its announcement, the same maths as the PC. */
    @Test fun samePairingProofAsThePc() {
        val f = listOf("../../app/tests/shared/nearby.json", "../app/tests/shared/nearby.json", "app/tests/shared/nearby.json").map { File(it) }.first { it.exists() }
        val pair = JSONObject(f.readText()).getJSONObject("pair")
        val t = pair.getJSONObject("txt")
        val txt = t.keys().asSequence().associateWith { t.getString(it) }
        assertEquals(pair.getString("canonical"), NearbyInfo.canonical(txt))
        assertEquals(pair.getString("proof"), NearbyInfo.proof(pair.getString("secret"), pair.getString("salt"), txt.getValue("id"), pair.getString("canonical")))
        val d = NearbyInfo.parse(txt, "192.0.2.10")!!
        assertTrue(d.verify(pair.getString("secret")))
        assertFalse(d.verify(pair.getString("wrong")))
        val forged = NearbyInfo.parse(txt + mapOf("host" to "EVIL", "share" to "Steal"), "192.0.2.66")!!
        assertFalse(forged.verify(pair.getString("secret")))
        assertFalse(NearbyInfo.parse(txt + ("name" to "Living room"), "192.0.2.10")!!.verify(pair.getString("secret"))) // v2: the name is proven
        // Security review #3: every candidate per id is checked, a made-up twin doesn't hide the real one
        assertEquals(d, NearbyInfo.matching(listOf(forged, d), "abc123", pair.getString("secret")))
        assertNull(NearbyInfo.matching(listOf(forged), "abc123", pair.getString("secret")))
        // Older (v1) proofs, closed windows and odd proofs are never checked
        val oldV1 = pair.getJSONObject("oldV1")
        val old = NearbyInfo.parse(oldV1.keys().asSequence().associateWith { oldV1.getString(it) }, "192.0.2.10")!!
        assertFalse(old.canPair)
        assertFalse(old.pairable)
        val closedTxt = pair.getJSONObject("closedTxt")
        val closed = NearbyInfo.parse(closedTxt.keys().asSequence().associateWith { closedTxt.getString(it) }, "192.0.2.10")!!
        assertTrue(closed.pairable)
        assertFalse(closed.canPair)
        val bad = pair.getJSONArray("badProofs")
        for (i in 0 until bad.length()) {
            val b = bad.getJSONObject(i)
            val odd = NearbyInfo.parse(txt + mapOf("salt" to b.getString("salt"), "proof" to b.getString("proof")), "192.0.2.10")!!
            assertFalse(b.toString(), odd.canPair)
            assertFalse(odd.copy(salt = b.getString("salt"), proof = b.getString("proof")).verify(pair.getString("secret")))
        }
        // what this app announces, the PC (and the other app) can check
        val mine = NearbyInfo.txt("tv9", NearbyInfo.KIND_TV, "SHIELD", "0.35.0", SyncTarget("SHIELD", "Drive-A", "x", "", "192.0.2.10", ""), "111222", "abcd1234")
        assertTrue(NearbyInfo.parse(mine, "192.0.2.10")!!.verify("111 222"))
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
        assertTrue(d.verify(o.getJSONObject("pair").getString("secret")))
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
