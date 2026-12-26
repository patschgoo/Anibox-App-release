package io.github.patschgoo.anibox.tv

import io.github.patschgoo.anibox.sync.Episode
import io.github.patschgoo.anibox.sync.LocalProgress
import io.github.patschgoo.anibox.sync.Show
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The TV home screen's Continue watching row: the same shows as AniBox's own Continue watching. */
class WatchNextTest {
    private fun show(id: String, n: Int, local: Boolean = false) = Show(
        id = "Anime\\$id", library = "Anime", folder = id, title = id, poster = "$id.jpg",
        episodes = (1..n).map { Episode("Anime\\$id\\$id %02d.mkv".format(it), "$id %02d.mkv".format(it), label = "Episode $it", title = if (it == 2) "The Road" else "", duration = 1400.0, share = "s1", path = "x/$it.mkv", local = local) },
    )

    private val link: (String, String) -> String = { s, e -> "anibox://play?show=$s&ep=$e" }

    @Test fun newestFirstWithPositionAndNextEpisode() {
        val a = show("Kaze", 3)
        val b = show("Umi", 3)
        val p = mapOf(
            a.episodes[0].key to LocalProgress(0.0, 1400.0, true, 10.0),
            b.episodes[1].key to LocalProgress(700.0, 1400.0, false, 20.0),
        )
        val rows = WatchNext.rows(listOf(a, b), p, link)
        assertEquals(listOf("Anime\\Umi", "Anime\\Kaze"), rows.map { it.showId })
        val umi = rows[0]
        assertTrue(umi.continuing)
        assertEquals(700_000L, umi.positionMs)
        assertEquals(1_400_000L, umi.durationMs)
        assertEquals("The Road", umi.episodeTitle)
        assertEquals(20_000L, umi.lastPlayedMs)
        assertEquals("anibox://play?show=Anime\\Umi&ep=${b.episodes[1].key}", umi.link)
        val kaze = rows[1]
        assertFalse(kaze.continuing) // finished episode 1: episode 2 is "next", from the start
        assertEquals(a.episodes[1].key, kaze.episodeKey)
        assertEquals("Kaze.jpg", kaze.poster)
    }

    @Test fun untouchedAndFinishedAndPcOnlyShowsStayOff() {
        val untouched = show("A", 2)
        val done = show("B", 1)
        val pcOnly = show("C", 2, local = true)
        val p = mapOf(
            done.episodes[0].key to LocalProgress(0.0, 1400.0, true, 5.0),
            pcOnly.episodes[0].key to LocalProgress(300.0, 1400.0, false, 6.0),
        )
        assertTrue(WatchNext.rows(listOf(untouched, done, pcOnly), p, link).isEmpty())
    }

    @Test fun atMostTen() {
        val shows = (1..15).map { show("S$it", 2) }
        val p = shows.mapIndexed { i, s -> s.episodes[0].key to LocalProgress(100.0, 1400.0, false, i + 1.0) }.toMap()
        assertEquals(WatchNext.MAX_ROWS, WatchNext.rows(shows, p, link).size)
    }
}

/** 0.64.3: the Shield refused every Watch Next write ("Permission Denial … WRITE_EPG_DATA") without this line. */
class WatchNextPermissionTest {
    @Test fun manifestAsksForTheTvProviderWrite() {
        val text = listOf("src/main/AndroidManifest.xml", "app/src/main/AndroidManifest.xml", "android/app/src/main/AndroidManifest.xml")
            .map { java.io.File(it) }.first { it.exists() }.readText()
        assertTrue(text.contains("<uses-permission android:name=\"com.android.providers.tv.permission.WRITE_EPG_DATA\" />"))
    }
}
