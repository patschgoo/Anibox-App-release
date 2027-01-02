package io.github.patschgoo.anibox.player

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class SubLookTest {
    private fun shared(name: String): JSONObject {
        val f = listOf("../../app/tests/shared/$name", "../app/tests/shared/$name", "app/tests/shared/$name").map(::File).first { it.exists() }
        return JSONObject(f.readText())
    }

    @Test fun sameLookAsThePc() {
        val cases = shared("sub_look.json").getJSONArray("cases")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val s = c.getJSONObject("settings")
            val look = SubLook(s.optString("tv_sub_size"), s.optString("tv_sub_colour"), s.optString("tv_sub_back"),
                s.optString("tv_sub_pos"), s.optString("tv_sub_font")).clean()
            val l = c.getJSONObject("look")
            assertEquals(s.toString(), SubLook(l.getString("size"), l.getString("colour"), l.getString("back"), l.getString("pos"), l.getString("font")), look)
            val m = c.getJSONObject("mpv")
            val expect = m.keys().asSequence().associateWith { m.getString(it) }
            assertEquals(s.toString(), expect, look.mpvProperties() - "sub-font")
        }
    }

    @Test fun fontsHaveNames() {
        assertEquals("Noto Serif", SubLook(font = "serif").mpvProperties()["sub-font"])
        assertEquals("Inter", SubLook().mpvProperties()["sub-font"])
    }
}
