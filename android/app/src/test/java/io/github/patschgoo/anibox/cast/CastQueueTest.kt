package io.github.patschgoo.anibox.cast

import io.github.patschgoo.anibox.sync.Episode
import io.github.patschgoo.anibox.sync.ProgressStore
import io.github.patschgoo.anibox.sync.Show
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CastQueueTest {
    @get:Rule val tmp = TemporaryFolder()
    private var time = 1000.0
    private fun store() = ProgressStore(tmp.root) { time }

    private val show = Show(
        id = "Anime\\Kaze", library = "Anime", folder = "Kaze", title = "Kaze",
        episodes = (1..5).map {
            Episode("Anime\\Kaze\\Kaze %02d.mkv".format(it), "Kaze %02d.mkv".format(it), label = "Episode $it", share = "s1",
                path = "Anime/Kaze/Kaze %02d.mkv".format(it), local = it == 3)
        },
    )
    private fun k(i: Int) = show.episodes[i - 1].key

    @Test fun theQueueStartsAtTheEpisodeAndSkipsWhatOnlyThePcHas() {
        val eps = CastQueue.episodes(show, show.episodes[1], { !it.local })
        assertEquals(listOf(k(2), k(4), k(5)), eps.map { it.key })
        assertEquals(listOf(k(2), k(4)), CastQueue.episodes(show, show.episodes[1], { !it.local }, max = 2).map { it.key })
    }

    @Test fun startsAtTheResumePlaceUnlessWatched() {
        val s = store()
        s.savePosition(k(1), 600.0, 1400.0, journal = false)
        assertEquals(590_000L, CastQueue.startMs(s, k(1), fromStart = false, back = 10))
        assertEquals(0L, CastQueue.startMs(s, k(1), fromStart = true, back = 10))
        assertEquals(0L, CastQueue.startMs(s, k(2), fromStart = false, back = 10))
        s.finished(k(1), 1400.0)
        assertEquals(0L, CastQueue.startMs(s, k(1), fromStart = false, back = 10))
    }

    @Test fun theItemCarriesAShortIdAndFitsCastAppsLimits() {
        val o = CastQueue.item(show.episodes[0], show, "content://x/1/a.mkv", "video/x-matroska", listOf(Triple("content://x/2/a.en.srt", "en", "a.en.srt")))
        assertEquals(CastQueue.itemId(k(1)), o.getString("id"))
        assertTrue(o.getString("id").length <= 200)
        assertEquals(CastQueue.itemId(k(1)), CastQueue.itemId(k(1)))
        assertFalse(CastQueue.itemId(k(1)) == CastQueue.itemId(k(2)))
        assertEquals("English (signs)", CastQueue.subLabel("en", true))
        assertEquals("Subtitles (full)", CastQueue.subLabel("", false))
        val long = show.copy(title = "x".repeat(400))
        assertTrue(CastQueue.item(show.episodes[0], long, "u", "m", listOf(Triple("u2", "en", "y".repeat(300))))
            .let { it.getString("title").length <= 300 && it.getJSONArray("subtitles").getJSONObject(0).getString("label").length <= 100 })
        assertEquals("Kaze · Episode 1", o.getString("title"))
        assertEquals("en", o.getJSONArray("subtitles").getJSONObject(0).getString("language"))
        assertFalse(CastQueue.item(show.episodes[0], show, "u", "m", emptyList()).has("subtitles"))
    }

    @Test fun reportsKeepThePlaceAndOnlyTheRealEndMarksWatched() {
        val s = store()
        assertFalse(CastQueue.report(s, k(1), "started", 0, 0)) // nothing played yet
        assertNull(s.get(k(1)))
        assertTrue(CastQueue.report(s, k(1), "progress", 300_000, 1_400_000))
        assertEquals(300.0, s.get(k(1))!!.position, 0.01)
        // CastApp says "finished" at 90 %: AniBox's 95 % rule keeps it a place.
        assertTrue(CastQueue.report(s, k(1), "finished", 1_260_000, 1_400_000))
        assertFalse(s.get(k(1))!!.watched)
        assertTrue(CastQueue.report(s, k(1), "finished", 1_390_000, 1_400_000))
        assertTrue(s.get(k(1))!!.watched)
        assertFalse(CastQueue.report(s, k(2), "failed", 10_000, 1_400_000))
        assertNull(s.get(k(2)))
    }

    @Test fun typesForTheTv() {
        assertEquals("video/x-matroska", CastFiles.mime("A 01.MKV"))
        assertEquals("text/x-ssa", CastFiles.mime("A 01.en.ass"))
        assertEquals("application/octet-stream", CastFiles.mime("noext"))
    }

    // 0.81.0: skip marks go with the queue item, and the TV bar's Skip button
    @Test fun skipMarksGoWithTheItem() {
        val marks = listOf(
            io.github.patschgoo.anibox.sync.SkipMark("ending", 1300.0, 1390.0),
            io.github.patschgoo.anibox.sync.SkipMark("opening", 0.0, 89.5),
            io.github.patschgoo.anibox.sync.SkipMark("odd", 5.0, 50.0),
            io.github.patschgoo.anibox.sync.SkipMark("recap", 10.0, 12.0), // too short
        )
        val o = CastQueue.item(show.episodes[0], show, "u", "m", emptyList(), skip = marks)
        val a = o.getJSONArray("skip")
        assertEquals(2, a.length())
        assertEquals("opening", a.getJSONObject(0).getString("kind"))
        assertEquals(89_500L, a.getJSONObject(0).getLong("end_ms"))
        assertEquals(1_300_000L, a.getJSONObject(1).getLong("start_ms"))
        assertFalse(CastQueue.item(show.episodes[0], show, "u", "m", emptyList()).has("skip"))
    }

    @Test fun spoilerFreeLeavesOutTheEpisodeTitle() {
        // review INT-005: CastApp's list, the TV and the Playing on TV bar show only "Episode N" while it's hidden
        val e = show.episodes[0].copy(label = "Episode 1", title = "The Big Reveal")
        assertTrue(CastQueue.item(e, show, "u", "m", emptyList()).getString("title").contains("The Big Reveal"))
        val hidden = CastQueue.item(e, show, "u", "m", emptyList(), hideTitle = true).getString("title")
        assertFalse(hidden.contains("The Big Reveal"))
        assertTrue(hidden.endsWith("Episode 1"))
        assertEquals("Episode 1", CastQueue.titleLine("", e, true))
    }

    @Test fun theTvBarFindsThePartPlayingNow() {
        val marks = listOf(io.github.patschgoo.anibox.sync.SkipMark("opening", 30.0, 120.0), io.github.patschgoo.anibox.sync.SkipMark("ending", 1300.0, 1380.0))
        assertNull(TvNowRules.skipAt(marks, 20_000, 1_420_000))
        assertEquals("opening", TvNowRules.skipAt(marks, 60_000, 1_420_000)?.kind)
        assertNull(TvNowRules.skipAt(marks, 119_000, 1_420_000)) // the last 1.5 s: no button
        assertEquals(120_000L, TvNowRules.skipTo(marks[0], 1_420_000))
        // the preview after the ending (40 s left) and an ending that runs to the end
        assertEquals("preview", TvNowRules.skipAt(marks, 1_400_000, 1_420_000)?.kind)
        val toEnd = io.github.patschgoo.anibox.sync.SkipMark("ending", 1300.0, 1415.0)
        assertEquals(1_419_000L, TvNowRules.skipTo(toEnd, 1_420_000))
        assertNull(TvNowRules.skipAt(emptyList(), 60_000, 1_420_000))
    }

    @Test fun reportsCarryTheEpisodeKey() {
        val s = TvNowRules.started("r", "Kaze", 0)
        val r = TvNowRules.report(s, "started", "Episode 1", "TV", 0, 1_420_000, 10, key = k(1))
        assertEquals(k(1), r.key)
        assertEquals(k(1), TvNowRules.report(r, "progress", null, null, 30_000, 0, 40).key)
    }
}
