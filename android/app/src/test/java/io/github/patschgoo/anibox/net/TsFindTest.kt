package io.github.patschgoo.anibox.net

import io.github.patschgoo.anibox.lists.Answer
import io.github.patschgoo.anibox.lists.Transport
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Find your AniBoxes through Tailscale (0.56.0, map I56): the same cases as the PC (app/tests/shared/tsfind.json). */
class TsFindTest {
    private fun shared(): JSONObject {
        val f = listOf("../../app/tests/shared/tsfind.json", "../app/tests/shared/tsfind.json", "app/tests/shared/tsfind.json").map { File(it) }.first { it.exists() }
        return JSONObject(f.readText())
    }

    private fun strings(a: org.json.JSONArray) = (0 until a.length()).map { a.getString(it) }

    @Test
    fun apiLeavesOutSharedIn() {
        val s = shared()
        assertEquals(strings(s.getJSONArray("api_ips")), TsFind.peersFromApi(s.getJSONObject("api").toString()).map { it.ip })
        assertEquals(emptyList<TsFind.Peer>(), TsFind.peersFromApi("{oops"))
    }

    @Test
    fun cleanKeyAsThePc() {
        val c = shared().getJSONArray("clean_key")
        for (i in 0 until c.length()) {
            val row = c.getJSONArray(i)
            val want = row.getJSONArray(2)
            assertEquals(row.toString(), want.getString(0) to want.getString(1), TsFind.cleanKey(row.getString(0), row.getString(1)))
        }
    }

    @Test
    fun helloLinesAsThePc() {
        val h = shared().getJSONArray("hello")
        for (i in 0 until h.length()) {
            val c = h.getJSONObject(i)
            val d = TsFind.parseHello(c.getString("line"), "100.64.0.5")
            assertEquals(c.toString(), if (c.isNull("id")) null else c.getString("id"), d?.id)
            if (d != null) assertTrue(d.viaTailscale)
        }
    }

    @Test
    fun oauthTokenThenDevices() {
        val s = shared()
        var tokens = 0
        var clock = 0L
        val web = Transport { method, url, headers, body ->
            if (url.endsWith("/oauth/token")) {
                tokens++
                assertTrue(body!!.contains("client_id=k123"))
                Answer(200, """{"access_token":"tok","expires_in":3600}""")
            } else {
                assertEquals("Bearer tok", headers["Authorization"])
                Answer(200, s.getJSONObject("api").toString())
            }
        }
        val k = TsFind.ApiKey("k123", "secret-xyz", web) { clock }
        assertEquals(strings(s.getJSONArray("api_ips")), k.peers()!!.map { it.ip })
        k.peers()
        assertEquals(1, tokens)
        clock = (3600 - 60) * 1000L
        k.peers()
        assertEquals(2, tokens)
        val bad = TsFind.ApiKey("k1", "x", { _, _, _, _ -> Answer(401, "") })
        assertNull(bad.peers())
        assertEquals("ts_key", bad.problem)
    }

    @Test
    fun helloOverARealSocket() {
        val txt = NearbyInfo.txt("abc123", NearbyInfo.KIND_TV, "Shield", "0.56.0", null, askPort = 4567)
        val srv = HelloServer({ txt }, port = 0, bindLoopback = true, allowed = { true })
        try {
            val d = TsFind.askOne("127.0.0.1", srv.port)!!
            assertEquals("abc123", d.id)
            assertEquals(4567, d.askPort)
            assertEquals(NearbyInfo.canonical(txt), d.canon)
        } finally { srv.close() }
        val no = HelloServer({ txt }, port = 0, bindLoopback = true, allowed = { false })
        try { assertNull(TsFind.askOne("127.0.0.1", no.port)) } finally { no.close() }
    }

    @Test
    fun findSkipsOwnAndOddAddresses() {
        val asked = java.util.Collections.synchronizedList(ArrayList<String>())
        val got = TsFind.find(listOf(TsFind.Peer("100.64.0.1", ""), TsFind.Peer("100.64.0.2", ""), TsFind.Peer("192.168.1.5", "")), "me") { ip ->
            asked += ip
            NearbyDevice(if (ip == "100.64.0.1") "me" else "other", ip, NearbyInfo.KIND_PC, ip, null)
        }
        assertEquals(setOf("100.64.0.1", "100.64.0.2"), asked.toSet())
        assertEquals(listOf("other"), got.map { it.id })
    }
}
