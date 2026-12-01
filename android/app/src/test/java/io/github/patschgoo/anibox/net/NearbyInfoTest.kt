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
        val txt = NearbyInfo.txt("tv1", NearbyInfo.KIND_TV, "SHIELD", "0.33.0", target.copy(address = "", tailscale = ""))
        assertEquals("192.0.2.20", NearbyInfo.parse(txt, "192.0.2.20")!!.target!!.address)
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
        // what this app announces, the PC (and the other app) can check
        val mine = NearbyInfo.txt("tv9", NearbyInfo.KIND_TV, "SHIELD", "0.35.0", SyncTarget("SHIELD", "Drive-A", "x", "", "192.0.2.10", ""), "111222", "abcd1234")
        assertTrue(NearbyInfo.parse(mine, "192.0.2.10")!!.verify("111 222"))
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
