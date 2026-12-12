package io.github.patschgoo.anibox.data

import io.github.patschgoo.anibox.sync.Episode
import io.github.patschgoo.anibox.sync.LocalProgress
import io.github.patschgoo.anibox.sync.Show
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Smart downloads and new-episode notices: which downloads go and come, which episodes count as new. */
class SmartDownloadsTest {
    private fun show(id: String, n: Int) = Show(
        id = "Anime\\$id", library = "Anime", folder = id, title = id,
        episodes = (1..n).map { Episode("Anime\\$id\\$it.mkv", "$it.mkv", share = "s1", path = "x/$it.mkv") },
    )
    private val a = show("A", 6)
    private fun k(s: Show, i: Int) = s.episodes[i - 1].key
    private fun watched(vararg keys: String) = keys.associateWith { LocalProgress(0.0, 1400.0, true, 1.0) }

    @Test fun aWatchedDownloadGoesAndTheNextOnesCome() {
        val p = SmartDownloads.plan(listOf(a), watched(k(a, 1)), setOf(k(a, 1), k(a, 2)), ahead = 2)
        assertEquals(listOf(k(a, 1)), p.remove)
        assertEquals(listOf(k(a, 3)), p.add.map { it.key }) // 2 is already here, 3 makes two ahead
    }

    @Test fun aDownloadYouWatchedBeforeStays() {
        // final review #11: episode 1 was watched before it was downloaded (to see it again): it stays
        val p = SmartDownloads.plan(listOf(a), watched(k(a, 1), k(a, 2)), setOf(k(a, 1), k(a, 2)), ahead = 2, unwatchedBefore = setOf(k(a, 2)))
        assertEquals(listOf(k(a, 2)), p.remove)
    }

    @Test fun showsYouNeverDownloadedAreLeftAlone() {
        val b = show("B", 3)
        val p = SmartDownloads.plan(listOf(a, b), watched(k(b, 1)), emptySet(), ahead = 2)
        assertTrue(p.remove.isEmpty() && p.add.isEmpty())
    }

    @Test fun nothingAfterTheLastEpisode() {
        val p = SmartDownloads.plan(listOf(a), watched(*(1..6).map { k(a, it) }.toTypedArray()), setOf(k(a, 6)), ahead = 3)
        assertEquals(listOf(k(a, 6)), p.remove)
        assertTrue(p.add.isEmpty())
    }

    @Test fun eachProfileKeepsWhatItSaw() {
        // review INT-011: the main profile keeps the old file, every other profile has its own
        val base = java.io.File("/x/seen-episodes.json")
        assertEquals(base, EpisodeNotices.fileFor(base, "main"))
        assertEquals(base, EpisodeNotices.fileFor(base, ""))
        assertEquals("seen-episodes-kids1.json", EpisodeNotices.fileFor(base, "kids1").name)
        assertTrue(EpisodeNotices.fileFor(base, "kids1") != EpisodeNotices.fileFor(base, "anna"))
    }

    @Test fun newEpisodesOnlyForStartedShowsAndNotTheFirstTime() {
        val b = show("B", 2)
        val before = EpisodeNotices.snapshot(listOf(a, b))
        val a2 = a.copy(episodes = a.episodes + Episode("Anime\\A\\7.mkv", "7.mkv", share = "s1", path = "x/7.mkv"))
        val b2 = b.copy(episodes = b.episodes + Episode("Anime\\B\\3.mkv", "3.mkv", share = "s1", path = "x/3.mkv"))
        val c = show("C", 1) // a whole new show isn't "new episodes"
        val progress = mapOf(k(a, 1) to LocalProgress(100.0, 1400.0, false, 5.0))
        val found = EpisodeNotices.find(before, listOf(a2, b2, c), progress)
        assertEquals(listOf("Anime\\A"), found.map { it.first.id })
        assertEquals(listOf("Anime\\A\\7.mkv"), found[0].second.map { it.key })
        assertTrue(EpisodeNotices.find(null, listOf(a2), progress).isEmpty())
    }
}
