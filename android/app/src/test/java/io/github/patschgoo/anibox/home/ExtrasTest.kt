package io.github.patschgoo.anibox.home

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** Extras (0.38.0) follow the same cases as the PC (app/tests/shared/extras.json, test_shared_fixtures.py). */
class ExtrasTest {
    private fun shared(name: String): JSONObject {
        val f = listOf("../../app/tests/shared/$name", "../app/tests/shared/$name", "app/tests/shared/$name").map(::File).first { it.exists() }
        return JSONObject(f.readText())
    }

    private fun strings(a: JSONArray) = (0 until a.length()).map { a.getString(it) }

    @Test fun classifyAndLabelFollowTheSharedCases() {
        val cases = shared("extras.json").getJSONArray("cases")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val name = c.getString("name")
            val kind = Extras.classify(strings(c.getJSONArray("inside")), name, c.getString("show"))
            assertEquals(name, if (c.isNull("kind")) null else c.getString("kind"), kind)
            if (kind != null && kind != "sample") assertEquals(name, c.getString("label"), Extras.label(kind, name, c.getString("show")))
        }
    }

    @Test fun placesFollowTheSharedCases() {
        val places = shared("extras.json").getJSONArray("places")
        for (i in 0 until places.length()) {
            val p = places.getJSONObject(i)
            val rel = strings(p.getJSONArray("rel"))
            val got = Folders.placeOf(rel, "Anime", p.getString("mode"))?.toList()
            val expect = if (p.isNull("expect")) null else strings(p.getJSONArray("expect"))
            assertEquals(rel.toString(), expect, got)
        }
    }

    @Test fun showsKeepExtrasApartFromEpisodes() {
        val files = listOf(
            listOf("Made Up Show", "Made Up Show 01.mkv"), listOf("Made Up Show", "Made Up Show 02.mkv"),
            listOf("Made Up Show", "NCOP", "NCOP1.mkv"), listOf("Made Up Show", "Made Up Show PV.mkv"),
            listOf("Made Up Show", "Samples", "Sample.mkv"), listOf("Only Extras", "Extras", "Bonus.mkv"),
        ).map { Folders.Found(it) }
        val shows = Folders.shows("Anime", files)
        assertEquals(listOf("Anime\\Made Up Show"), shows.map { it.id })
        val s = shows.single()
        assertEquals(listOf("Made Up Show 01.mkv", "Made Up Show 02.mkv"), s.episodes.map { it.file })
        assertEquals(listOf("op" to "Opening 1", "trailer" to "PV"), s.extras.map { it.kind to it.label })
        assertEquals("Anime\\Made Up Show\\NCOP\\NCOP1.mkv", s.extras.first().key)
    }
}
