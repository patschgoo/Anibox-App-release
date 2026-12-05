package io.github.patschgoo.anibox.net

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 0.53.0 / PC 1.83.0 (clean uninstall): a reinstalled device's old self (same name and kind, not connected) doesn't
 * count toward Max linked devices. The PC's cases: the "twin_full" section of app/tests/shared/linkask.json.
 */
class LinkAskTwinTest {
    private fun shared(): JSONObject {
        val dirs = listOf("../../app/tests/shared/", "../app/tests/shared/", "app/tests/shared/")
        val ask = dirs.map { File(it + "linkask.json") }.firstOrNull { it.exists() }?.let { JSONObject(it.readText()) }
        ask?.optJSONObject("twin_full")?.let { return it }
        error("app/tests/shared/linkask.json has no twin_full section")
    }

    @Test fun twinsDontCountAsThePc() {
        val cases = shared().getJSONArray("cases")
        assertTrue(cases.length() > 0)
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val a = c.getJSONArray("members")
            val members = (0 until a.length()).map { a.getJSONObject(it) }
                .map { LinkAsk.Linked(it.getString("name"), it.getString("kind"), it.getBoolean("connected")) }
            assertEquals(c.optString("why"), c.getBoolean("full"), LinkAsk.twinFull(c.getInt("max"), members, c.getString("name"), c.getString("kind")))
        }
    }
}
