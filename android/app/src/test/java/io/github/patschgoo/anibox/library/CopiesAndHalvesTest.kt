package io.github.patschgoo.anibox.library

import io.github.patschgoo.anibox.home.Folders
import io.github.patschgoo.anibox.player.PlaybackSession
import io.github.patschgoo.anibox.sync.Episode
import io.github.patschgoo.anibox.sync.LocalProgress
import io.github.patschgoo.anibox.sync.ProgressStore
import io.github.patschgoo.anibox.sync.Show
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Review LOGIC-001 ("06.5" is a half episode, not 5) and LOGIC-002 (01 + 01v2 are one episode), like the PC's tests. */
class CopiesAndHalvesTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun ep(file: String, number: Double?) =
        Episode("Anime\\S\\$file", file, season = if (number != null) 1 else null, number = number, label = "x", share = "s1", path = "x/$file")

    private val show = Show(id = "Anime\\S", library = "Anime", folder = "S", title = "S",
        episodes = listOf(ep("S 01.mkv", 1.0), ep("S 01v2.mkv", 1.0), ep("S 02.mkv", 2.0)))

    @Test fun sharedEpisodeNumberCases() {
        val f = listOf("../../app/tests/shared/", "../app/tests/shared/", "app/tests/shared/").map { File(it + "episodenumbers.json") }.first { it.exists() }
        val cases = JSONObject(f.readText()).getJSONArray("cases")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val n = c.optJSONArray("number")?.let { it.getInt(0) to it.getInt(1) }
            val h = c.optJSONArray("half")?.let { it.getInt(0) to it.getInt(1) }
            assertEquals(c.getString("file"), n, Folders.episodeNumber(c.getString("file"), c.getString("title")))
            assertEquals(c.getString("file"), h, Folders.halfEpisode(c.getString("file"), c.getString("title")))
        }
    }

    @Test fun aWatchedCopyIsNotNext() {
        val p = mapOf(show.episodes[0].key to LocalProgress(0.0, 1400.0, true, 10.0))
        assertEquals(show.episodes[2].key, Watching.nextUp(show, p)!!.episode.key)
        val card = Watching.card(show, p)
        assertEquals(2, card.total)
        assertEquals(1, card.watched)
    }

    @Test fun bothCopiesWatchedCountOnce() {
        val p = show.episodes.take(2).associate { it.key to LocalProgress(0.0, 1400.0, true, 10.0) } +
            (show.episodes[2].key to LocalProgress(0.0, 1400.0, true, 11.0))
        val card = Watching.card(show, p)
        assertEquals(2, card.watched)
        assertTrue(card.finished)
    }

    @Test fun autoplaySkipsTheCopy() {
        val s = PlaybackSession(show, ProgressStore(tmp.root) { 1_763_900_000.0 }, { true })
        s.begin(show.episodes[0].key, 0.0)
        assertEquals(show.episodes[2].key, s.neighbour(1)!!.key)
    }
}
