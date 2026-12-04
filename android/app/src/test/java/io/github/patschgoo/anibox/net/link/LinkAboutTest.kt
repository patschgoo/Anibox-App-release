package io.github.patschgoo.anibox.net.link

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 0.52.0 (map I50/I51): the ABOUT frame with the PC's shared cases (app/tests/shared/linkabout.json), and "your old self". */
class LinkAboutTest {
    private val shared: JSONObject by lazy {
        val f = listOf("../../app/tests/shared/linkabout.json", "../app/tests/shared/linkabout.json", "app/tests/shared/linkabout.json")
            .map { File(it) }.first { it.exists() }
        JSONObject(f.readText())
    }

    private fun pairs(a: JSONArray): List<Pair<String, Int>> = (0 until a.length()).map { a.getJSONArray(it).let { p -> p.getString(0) to p.getInt(1) } }

    @Test fun encodesAndTrimsAsThePc() {
        val cases = shared.getJSONArray("encode")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val why = c.getString("why")
            val body = LinkAbout.encode(pairs(c.getJSONArray("libs")), c.getString("sync"), c.getLong("t"), c.getInt("max"))
            val e = c.optJSONObject("expect")
            if (e == null) { assertNull(why, body); continue }
            assertNotNull(why, body)
            assertEquals(why, e.getInt("size"), body!!.size)
            val a = LinkAbout.parse(body)!!
            assertEquals(why, pairs(e.getJSONArray("kept")), a.libs.map { it.name to it.shows })
            assertEquals(why, e.getInt("more"), a.more)
            assertEquals(why, e.getString("sync"), a.sync)
            assertEquals(why, c.getLong("t"), a.t)
        }
    }

    @Test fun parsesAsThePc() {
        val cases = shared.getJSONArray("parse")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val got = LinkAbout.parse(c.getString("body").toByteArray(Charsets.UTF_8))
            val e = c.optJSONObject("expect")
            if (e == null) { assertNull(c.getString("body"), got); continue }
            assertNotNull(c.getString("body"), got)
            assertEquals(e.getLong("t"), got!!.t)
            assertEquals(pairs(e.getJSONArray("libs")), got.libs.map { it.name to it.shows })
            assertEquals(e.getInt("more"), got.more)
            assertEquals(e.getString("sync"), got.sync)
        }
    }

    @Test fun savedAndReadBack() {
        val a = LinkAbout.About(1764720000L, listOf(LinkAbout.Lib("Anime", 812)), 2, "Internal storage")
        assertEquals(a, LinkAbout.fromJson(JSONObject(a.json().toString())))
        assertNull(LinkAbout.fromJson(null))
    }

    @Test fun theDefaultLimitIsOnePacket() {
        val many = (1..200).map { "Library number $it" to it }
        val body = LinkAbout.encode(many, "D:\\AniBox Sync", 1L)!!
        assertTrue(body.size <= LinkWire.INFO_MAX)
        val a = LinkAbout.parse(body)!!
        assertEquals(200, a.libs.size + a.more)
    }

    private fun m(id: String, name: String, kind: String, on: Boolean) =
        LinkNode.Member(id, name, kind, if (on) "direct" else "off", on, "", emptyList())

    @Test fun oldSelfIsAnOfflineTwin() {
        assertTrue(OldSelf.same(" Living room TV ", "tv", "living room tv", "TV"))
        assertFalse(OldSelf.same("Living room TV", "tv", "Living room TV", "phone"))
        assertFalse(OldSelf.same("", "tv", "", "tv"))
        val twins = OldSelf.twins(listOf(
            m("aaaa", "Shield", "tv", true),
            m("bbbb", "shield", "tv", false),
            m("cccc", "Shield", "phone", false),
            m("dddd", "PC", "pc", false),
        ))
        assertEquals(mapOf("bbbb" to "Shield"), twins)
        // two offline twins and no connected one: nobody is "old"
        assertEquals(emptyMap<String, String>(), OldSelf.twins(listOf(m("a", "PC", "pc", false), m("b", "PC", "pc", false))))
    }
}
