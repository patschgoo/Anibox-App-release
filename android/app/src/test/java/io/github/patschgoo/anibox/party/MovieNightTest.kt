package io.github.patschgoo.anibox.party

import io.github.patschgoo.anibox.sync.Episode
import io.github.patschgoo.anibox.sync.Library
import io.github.patschgoo.anibox.sync.LibrarySection
import io.github.patschgoo.anibox.sync.ShareInfo
import io.github.patschgoo.anibox.sync.Show
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MovieNightTest {
    private val show = Show("Anime\\Star Pirates", "Anime", "Star Pirates", "Star Pirates",
        episodes = (1..3).map { Episode("Anime\\Star Pirates\\$it.mkv", "$it.mkv", number = it.toDouble(), label = "Episode $it", share = "s1", path = "Anime/Star Pirates/$it.mkv") })
    private val lib = Library(1, "1.56.0", 1.0, "PC", listOf(LibrarySection("Anime", "anime")), listOf(ShareInfo("s1", "SHIELD", "Drive")), null, listOf(show))

    @Test fun theListKeepsItsRules() {
        val l = PartyList()
        l.add("a", "A", "  Mia\u0000 ")
        assertEquals("Mia", l.items()[0].by)
        assertEquals("Guest", PartyList.cleanName(" "))
        try { l.add("a", "A", "Tom"); error("added twice") } catch (_: IllegalArgumentException) {}
        assertEquals("a", l.nextKey())
        l.played("a")
        assertNull(l.nextKey())
    }

    @Test fun guestsAddAndUseTheRemoteOnlyWhenAllowed() {
        val party = MovieNight({ lib }, { "192.168.0.20" })
        val (code, shows) = party.answer("GET", "/api/shows", mapOf("q" to "pirates"), JSONObject())
        assertEquals(200, code)
        assertTrue(shows.contains("Star Pirates"))
        assertEquals(200, party.answer("POST", "/api/add", emptyMap(), JSONObject().put("key", show.episodes[1].key).put("name", "Mia")).first)
        assertEquals(404, party.answer("POST", "/api/add", emptyMap(), JSONObject().put("key", "nope")).first)
        assertEquals(show.episodes[1].key, party.list.nextKey())
        var got = ""
        party.player = object : PartyPlayer {
            override fun now() = PartyNow(true, "Star Pirates", "Episode 1", 10.0, 1440.0, false)
            override fun command(cmd: String, value: Double?, key: String?) { got = "$cmd $value $key" }
        }
        assertEquals(200, party.answer("POST", "/api/cmd", emptyMap(), JSONObject().put("cmd", "seek-rel").put("value", 30)).first)
        assertEquals("seek-rel 30.0 null", got)
        assertEquals(403, party.answer("POST", "/api/cmd", emptyMap(), JSONObject().put("cmd", "quit")).first)
        party.setControl(false)
        assertEquals(403, party.answer("POST", "/api/cmd", emptyMap(), JSONObject().put("cmd", "next")).first)
        assertTrue(party.answer("GET", "/api/state", emptyMap(), JSONObject()).second.contains("\"control\":false"))
    }
}
