package io.github.patschgoo.anibox.player

import io.github.patschgoo.anibox.lists.Answer
import io.github.patschgoo.anibox.lists.Transport
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** AniSkip and Anime4K on the phone and TV follow the same cases as the PC (app/tests/shared, shared with
 *  app/tests/test_shared_fixtures.py). */
class AniSkipTest {
    private fun shared(name: String): JSONObject {
        val f = listOf("../../app/tests/shared/$name", "../app/tests/shared/$name", "app/tests/shared/$name").map(::File).first { it.exists() }
        return JSONObject(f.readText())
    }

    @Test fun fitFollowsTheSharedCases() {
        val cases = shared("aniskip_fit.json").getJSONArray("cases")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val expect = c.getJSONArray("expect").let { a -> (0 until a.length()).map { a.getJSONArray(it).let { s -> Triple(s.getString(0), s.getDouble(1), s.getDouble(2)) } } }
            val got = AniSkip.fit(c.getJSONArray("results"), c.getDouble("length")).map { Triple(it.kind, it.start, it.end) }
            assertEquals(c.getString("name"), expect, got)
        }
    }

    @Test fun previewFollowsTheSharedCases() {
        val cases = shared("aniskip_fit.json").getJSONArray("preview")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            fun marks(a: JSONArray) = (0 until a.length()).map { a.getJSONArray(it).let { s -> io.github.patschgoo.anibox.sync.SkipMark(s.getString(0), s.getDouble(1), s.getDouble(2)) } }
            assertEquals(c.getString("name"), marks(c.getJSONArray("expect")), PlayerExtras.withPreview(marks(c.getJSONArray("segments")), c.getDouble("length")))
        }
    }

    @Test fun upscaleSetsEqualThePc() {
        val modes = shared("upscale_modes.json").getJSONObject("modes")
        val pc = modes.keys().asSequence().associateWith { k -> modes.getJSONArray(k).let { a -> (0 until a.length()).map(a::getString) } }
        assertEquals(pc, Upscale.MODES)
    }

    @Test fun asksOnceAndKeepsTheAnswer() {
        val dir = Files.createTempDirectory("aniskip").toFile()
        var calls = 0
        val answer = JSONObject().put("found", true).put("results", JSONArray().put(
            JSONObject().put("skipType", "op").put("episodeLength", 1420).put("interval", JSONObject().put("startTime", 80).put("endTime", 170))))
        val web = Transport { _, url, _, _ -> calls++; assertTrue(url.startsWith("https://api.aniskip.com/v2/skip-times/123/4?")); Answer(200, answer.toString()) }
        val a = AniSkip(dir, web)
        assertEquals(1, a.marks("123", 4, 1420.0).size)
        assertEquals(1, a.marks("123", 4, 1420.0).size)
        assertEquals(1, calls)
        assertEquals(0, a.marks("12x", 4, 1420.0).size)
        assertEquals(1, calls)
        dir.deleteRecursively()
    }

    @Test fun nothingFoundIsKeptAndErrorsAreAskedAgain() {
        val dir = Files.createTempDirectory("aniskip").toFile()
        var calls = 0
        var code = 404
        val a = AniSkip(dir, Transport { _, _, _, _ -> calls++; Answer(code, "") })
        assertEquals(0, a.marks("5", 1, 1400.0).size)
        a.marks("5", 1, 1400.0)
        assertEquals(1, calls)
        code = 500
        a.marks("5", 2, 1400.0); a.marks("5", 2, 1400.0)
        assertEquals(3, calls)
        dir.deleteRecursively()
    }
}
