package io.github.patschgoo.anibox.data

import io.github.patschgoo.anibox.sync.Library
import io.github.patschgoo.anibox.sync.LibraryParser
import io.github.patschgoo.anibox.sync.LibraryResult
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class ChannelsRepoTest {
    private fun lib(): Library {
        val root = JSONObject(javaClass.classLoader!!.getResource("library-format1.json")!!.readText())
        root.put("channels", JSONArray()
            .put(JSONObject().put("id", "c2").put("name", "Wind all day").put("number", 7)
                .put("slots", JSONArray()).put("fill", JSONArray().put(JSONObject().put("kind", "show").put("id", "Anime\\Kaze no Tabi").put("mode", "order"))))
            .put(JSONObject().put("id", "c1").put("name", "Library").put("number", 2)
                .put("slots", JSONArray()).put("fill", JSONArray().put(JSONObject().put("kind", "library").put("id", "Anime").put("mode", "order"))))
            .put(JSONObject().put("id", "broken").put("name", "Nothing on it")))
        return (LibraryParser.parse(root.toString()) as LibraryResult.Ok).library
    }

    @Test fun channelsComeFromLibraryJsonInNumberOrder() {
        val l = lib()
        assertEquals(listOf("c1", "c2"), l.channels.map { it.def.id }) // the one without a programme is left out
        assertEquals("Wind all day", l.channels[1].def.name)
    }

    @Test fun aChannelAirsTheShowsPlayableEpisodesAndKeepsItsSchedule() {
        val dir = Files.createTempDirectory("ch").toFile()
        val repo = ChannelsRepo(dir)
        val l = lib()
        val now = 1_800_000_000.0
        val on = repo.on(l, emptyMap(), "c2", now)
        assertNotNull(on)
        val item = on!!.onAir.item!!
        assertEquals("Anime\\Kaze no Tabi", item.sh)
        assertTrue(l.episode(item.k) != null && l.playable(l.episode(item.k)!!.let { (s, i) -> s.episodes[i] }))
        assertTrue(java.io.File(dir, "c2.json").isFile)
        // A new repo reads the saved schedule: the same thing is on.
        val again = ChannelsRepo(dir).on(l, emptyMap(), "c2", now + 60)!!.onAir.item!!
        assertEquals(item.k, again.k)
        assertEquals(item.s, again.s, 0.0)
    }

    @Test fun channelUpAndDownWrapRound() {
        val l = lib()
        val repo = ChannelsRepo(Files.createTempDirectory("ch").toFile())
        assertEquals("c2", repo.neighbour(l, "c1", 1))
        assertEquals("c1", repo.neighbour(l, "c2", 1))
        assertEquals("c2", repo.neighbour(l, "c1", -1))
    }
}
