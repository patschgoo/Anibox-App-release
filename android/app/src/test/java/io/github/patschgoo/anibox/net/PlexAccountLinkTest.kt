package io.github.patschgoo.anibox.net

import io.github.patschgoo.anibox.net.link.LinkCrypto
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Link by Plex account (0.55.0, map I55): the same fingerprints, client ids and proofs as the PC
 * (app/tests/shared/plexlink.json), and the question over a real socket with Plex link keys.
 */
class PlexAccountLinkTest {
    private fun shared(): JSONObject {
        val f = listOf("../../app/tests/shared/plexlink.json", "../app/tests/shared/plexlink.json", "app/tests/shared/plexlink.json").map { File(it) }.first { it.exists() }
        return JSONObject(f.readText())
    }

    private val p by lazy { shared().getJSONObject("proof") }
    private fun b(k: String) = LinkCrypto.unhex(p.getString(k))!!

    @Test
    fun sameFingerprintAndClientIdAsThePc() {
        val pub = LinkCrypto.publicKey(b("static_priv_a"))
        assertEquals(p.getString("static_pub_a"), LinkCrypto.hex(pub))
        assertEquals(p.getString("fp_a"), PlexAccountLink.fingerprint(pub))
        assertEquals(p.getString("client_id_a"), PlexAccountLink.clientId(pub))
    }

    @Test
    fun sameProofsAsThePc() {
        val nj = p.getString("nj"); val nd = p.getString("nd"); val ea = p.getString("ea"); val ed = p.getString("ed")
        assertEquals(p.getString("pm_a"), PlexAccountLink.proof(b("static_priv_a"), b("ed"), "a", nj, nd, ea, ed))
        assertEquals(p.getString("pm_d"), PlexAccountLink.proof(b("static_priv_d"), b("ea"), "d", nj, nd, ea, ed))
        assertTrue(PlexAccountLink.checkProof(b("eph_priv_d"), p.getString("static_pub_a"), "a", nj, nd, ea, ed, p.getString("pm_a")))
        assertTrue(PlexAccountLink.checkProof(b("eph_priv_a"), p.getString("static_pub_d"), "d", nj, nd, ea, ed, p.getString("pm_d")))
        assertFalse(PlexAccountLink.checkProof(b("eph_priv_d"), p.getString("static_pub_a"), "d", nj, nd, ea, ed, p.getString("pm_a")))
        assertFalse(PlexAccountLink.checkProof(b("eph_priv_d"), p.getString("static_pub_d"), "a", nj, nd, ea, ed, p.getString("pm_a")))
        assertFalse(PlexAccountLink.checkProof(b("eph_priv_d"), "zz", "a", nj, nd, ea, ed, p.getString("pm_a")))
    }

    @Test
    fun sameDeviceListAsThePc() {
        val s = shared()
        val want = s.getJSONArray("devices_fps").let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }
        assertEquals(want, PlexAccountLink.fingerprints(s.getString("devices_xml")))
        assertEquals(emptySet<String>(), PlexAccountLink.fingerprints("<oops"))
    }

    @Test
    fun mainAccountAndWhoAsks() {
        val s = shared()
        val m = s.getJSONArray("main_account")
        for (i in 0 until m.length()) {
            val c = m.getJSONArray(i)
            assertEquals(c.toString(), c.getBoolean(1), PlexAccountLink.mainAccount(c.getJSONObject(0)))
        }
        val w = s.getJSONArray("should_ask")
        for (i in 0 until w.length()) {
            val c = w.getJSONArray(i)
            assertEquals(c.toString(), c.getBoolean(2), PlexAccountLink.shouldAsk(c.getString(0), c.getString(1)))
        }
    }

    @Test
    fun announcedAndParsed() {
        val fp = shared().getJSONObject("txt").getString("fp")
        val txt = NearbyInfo.txt("abc", NearbyInfo.KIND_TV, "Shield", "0.55.0", null, askPort = 4567, plexFp = fp)
        assertEquals(fp, txt["pk"])
        assertEquals(fp, NearbyInfo.parse(txt, "192.168.1.9")!!.plexFp)
        assertFalse(NearbyInfo.txt("abc", NearbyInfo.KIND_TV, "Shield", "0.55.0", null, plexFp = fp).containsKey("pk"))
        assertEquals("", NearbyInfo.parse(txt + ("pk" to "XYZ"), "192.168.1.9")!!.plexFp)
    }

    // -- the question with Plex link keys ------------------------------------------------------------------------------

    private val ka = LinkCrypto.keypair()
    private val kd = LinkCrypto.keypair()
    private val both = setOf(PlexAccountLink.fingerprint(ka.second), PlexAccountLink.fingerprint(kd.second))
    private val g = ByteArray(32) { it.toByte() }

    private fun server(listed: Set<String> = both, mine: Boolean = true, prompt: (LinkAsk.Info) -> Boolean? = { null },
                       seen: MutableMap<String, Any?>): LinkAsk.Server {
        val via = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        return LinkAsk.Server("dev1", { i ->
            val ok = i.pk.isNotEmpty() && PlexAccountLink.fingerprint(LinkCrypto.unhex(i.pk)!!) in listed
            if (ok) { via += i.from; true } else null
        }, { i -> seen["prompt"] = i; prompt(i) }, { _, _, _ -> g }, { i, l -> seen["done"] = l; seen["info"] = i },
            bindLoopback = true, homeOnly = { true }, plexKey = { if (mine) kd else null }, viaPlex = { it in via })
    }

    private fun dev(s: LinkAsk.Server) = NearbyDevice("dev1", "Shield", NearbyInfo.KIND_TV, "127.0.0.1", null, askPort = s.port)

    @Test
    fun bothOnTheAccountLinkByThemselves() {
        val seen = HashMap<String, Any?>()
        val s = server(seen = seen)
        try {
            val r = LinkAsk.ask(dev(s), "me1", "Phone", "phone", null, plex = LinkAsk.Plex(ka, { it in both }, auto = true))
            assertEquals(LinkAsk.OK, r.result)
            assertEquals(PlexAccountLink.fingerprint(kd.second), r.plexFp)
            Thread.sleep(50)
            assertEquals(true, seen["done"])
            assertTrue((seen["info"] as LinkAsk.Info).plexOk)
            assertFalse(seen.containsKey("prompt"))
        } finally { s.close() }
    }

    @Test
    fun notOnTheAccountNeverAsksThePerson() {
        val seen = HashMap<String, Any?>()
        val s = server(listed = emptySet(), seen = seen)
        try {
            assertEquals(LinkAsk.PLEX, LinkAsk.ask(dev(s), "me1", "Phone", "phone", null, plex = LinkAsk.Plex(ka, { true }, auto = true)).result)
            assertFalse(seen.containsKey("prompt"))
        } finally { s.close() }
    }

    @Test
    fun askerRefusesADeviceNotOnItsAccount() {
        val seen = HashMap<String, Any?>()
        val s = server(seen = seen)
        try {
            assertEquals(LinkAsk.PLEX, LinkAsk.ask(dev(s), "me1", "Phone", "phone", null, plex = LinkAsk.Plex(ka, { false }, auto = true)).result)
            Thread.sleep(50)
            assertTrue(seen["done"] != true)
        } finally { s.close() }
    }

    @Test
    fun aCopiedKeyWithoutItsPrivateHalfIsRefused() {
        val seen = HashMap<String, Any?>()
        val s = server(seen = seen)
        try {
            val fake = LinkCrypto.keypair().first to ka.second
            assertEquals(LinkAsk.DECLINED, LinkAsk.ask(dev(s), "me1", "Phone", "phone", null, plex = LinkAsk.Plex(fake, { true }, auto = true)).result)
            Thread.sleep(50)
            assertEquals(false, seen["done"])
        } finally { s.close() }
    }

    @Test
    fun askedDeviceWithoutProofIsRefusedByTheAsker() {
        val seen = HashMap<String, Any?>()
        val s = server(mine = false, seen = seen)
        try {
            assertEquals(LinkAsk.PLEX, LinkAsk.ask(dev(s), "me1", "Phone", "phone", null, plex = LinkAsk.Plex(ka, { true }, auto = true)).result)
        } finally { s.close() }
    }

    @Test
    fun aTapStillWorksWithPlexKeys() {
        val seen = HashMap<String, Any?>()
        val s = server(listed = emptySet(), prompt = { true }, seen = seen)
        try {
            assertEquals(LinkAsk.OK, LinkAsk.ask(dev(s), "me1", "Phone", "phone", null, plex = LinkAsk.Plex(ka, { false })).result)
            assertTrue(seen.containsKey("prompt"))
        } finally { s.close() }
    }

    /** 0.60.0 (review A6): a removed or left device stays unlinked (by id and by Plex key) until linked by hand. */
    @Test
    fun removedDevicesStayBlocked() {
        val fp = "0123456789abcdef0123456789abcdef"
        val b = PlexAccountLink.Blocked.add(JSONObject(), listOf("aa", "bb"), JSONObject().put("aa", fp), 100)
        assertTrue(PlexAccountLink.Blocked.has(b, "aa"))
        assertTrue(PlexAccountLink.Blocked.has(b, "bb"))
        assertTrue(PlexAccountLink.Blocked.has(b, "cc", fp)) // a reinstall with a new id but the same Plex key
        assertFalse(PlexAccountLink.Blocked.has(b, "cc"))
        assertTrue(PlexAccountLink.Blocked.remove(b, "aa", fp))
        assertFalse(PlexAccountLink.Blocked.has(b, "aa", fp))
        assertFalse(PlexAccountLink.Blocked.remove(b, "aa", fp))
        assertTrue(PlexAccountLink.Blocked.has(b, "bb"))
    }
}
