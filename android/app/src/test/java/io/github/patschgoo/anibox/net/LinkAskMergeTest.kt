package io.github.patschgoo.anibox.net

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

/**
 * 0.52.0 (map I51): "Put the two links together": line 1's merge fields and the "full" rule, with the PC's cases (the
 * "merge" section of app/tests/shared/linkask.json).
 */
class LinkAskMergeTest {
    private fun shared(): JSONObject {
        val dirs = listOf("../../app/tests/shared/", "../app/tests/shared/", "app/tests/shared/")
        val ask = dirs.map { File(it + "linkask.json") }.firstOrNull { it.exists() }?.let { JSONObject(it.readText()) }
        ask?.optJSONObject("merge")?.let { return it }
        error("app/tests/shared/linkask.json has no merge section")
    }

    @Test fun lineOneCarriesMerge() {
        val cases = shared().getJSONArray("line")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val why = c.getString("why")
            val o = LinkAsk.askLine("0123456789abcdef", "a1b2c3d4", "Phone", "phone", "cc", c.getBoolean("merge"), c.getInt("ln"))
            val e = c.getJSONObject("expect")
            for (k in e.keys()) assertEquals("$why: $k", e.get(k).toString(), o.get(k).toString())
            val absent = c.getJSONArray("absent")
            for (j in 0 until absent.length()) assertFalse("$why: ${absent.getString(j)}", o.has(absent.getString(j)))
        }
    }

    @Test fun fullAsThePc() {
        val cases = shared().getJSONArray("full")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            assertEquals(c.toString(), c.getBoolean("full"), LinkAsk.mergeFull(c.getInt("max"), c.getInt("own"), c.getInt("asker")))
        }
    }
}
