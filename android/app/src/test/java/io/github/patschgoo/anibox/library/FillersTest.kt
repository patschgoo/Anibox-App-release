package io.github.patschgoo.anibox.library

import io.github.patschgoo.anibox.sync.Episode
import io.github.patschgoo.anibox.sync.LibraryParser
import io.github.patschgoo.anibox.sync.LibraryResult
import io.github.patschgoo.anibox.sync.LocalProgress
import io.github.patschgoo.anibox.sync.Show
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Filler/recap episodes and the time left: the same cases as the PC's tests/test_fillers.py. */
class FillersTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val now = LocalDateTime.of(2026, 12, 1, 20, 0).atZone(zone).toEpochSecond().toDouble()

    private fun show(n: Int, filler: Set<Int> = emptySet(), recap: Set<Int> = emptySet(), length: Double? = null) = Show(
        id = "Anime\\X", library = "Anime", folder = "X", title = "X", episodeLength = length,
        episodes = (1..n).map {
            Episode("Anime\\X\\X %02d.mkv".format(it), "X %02d.mkv".format(it), number = it.toDouble(), label = "Episode $it",
                share = "s1", path = "x/$it.mkv", filler = it in filler, recap = it in recap)
        },
    )

    private fun k(s: Show, i: Int) = s.episodes[i - 1].key

    @Test fun libraryJsonCarriesTheMarksAndPrefs() {
        val text = """{"format":1,"prefs":{"subs":"auto","skipFillers":true,"skipPreview":true},
            "shows":[{"id":"Anime\\X","episodes":[{"key":"Anime\\X\\X 01.mkv","filler":true},{"key":"Anime\\X\\X 02.mkv","recap":true},{"key":"Anime\\X\\X 03.mkv"}]}]}"""
        val lib = (LibraryParser.parse(text) as LibraryResult.Ok).library
        val eps = lib.shows[0].episodes
        assertTrue(eps[0].filler); assertFalse(eps[0].recap)
        assertTrue(eps[1].recap); assertFalse(eps[2].filler || eps[2].recap)
        assertTrue(lib.prefs!!.skipFillers); assertFalse(lib.prefs!!.skipRecaps)
        assertFalse(lib.prefs!!.skipRecap); assertTrue(lib.prefs!!.skipPreview)
    }

    @Test fun passOverFollowsTheSwitches() {
        val s = show(3, filler = setOf(2), recap = setOf(3))
        assertFalse(EpisodeSkip.passOver(s.episodes[1], fillers = false, recaps = true))
        assertTrue(EpisodeSkip.passOver(s.episodes[1], fillers = true, recaps = false))
        assertTrue(EpisodeSkip.passOver(s.episodes[2], fillers = false, recaps = true))
        assertFalse(EpisodeSkip.passOver(s.episodes[0], fillers = true, recaps = true))
    }

    @Test fun nextUpPassesOverSkipped() {
        val s = show(5, filler = setOf(2, 3))
        val skip: (Episode) -> Boolean = { it.filler }
        val p = mapOf(k(s, 1) to LocalProgress(0.0, 1400.0, true, 10.0))
        assertEquals(k(s, 2), Watching.nextUp(s, p)!!.episode.key)
        assertEquals(k(s, 4), Watching.nextUpSkipping(s, p, { true }, skip)!!.episode.key)
        // in the middle of a filler: it stays
        val mid = p + (k(s, 2) to LocalProgress(300.0, 1400.0, false, 20.0))
        assertEquals(k(s, 2), Watching.nextUpSkipping(s, mid, { true }, skip)!!.episode.key)
        // only skipped episodes left: they still count
        assertEquals(k(s, 2), Watching.nextUpSkipping(s, p, { true }, { true })!!.episode.key)
    }

    @Test fun nothingLeft() {
        val s = show(2)
        assertNull(TimeLeft.of(s, s.episodes.associate { it.key to LocalProgress(0.0, 1400.0, true, now - 100) }, now, zone))
    }

    @Test fun lengthsAndDefaultPace() {
        val base = show(4, length = 1380.0)
        val s = base.copy(episodes = base.episodes.mapIndexed { i, e -> if (i == 1) e.copy(duration = 1500.0) else e })
        val p = mapOf(
            k(s, 1) to LocalProgress(0.0, 1400.0, true, now - 30 * 86_400), // too old for the pace
            k(s, 3) to LocalProgress(600.0, 1440.0, false, now - 40 * 86_400),
        )
        val t = TimeLeft.of(s, p, now, zone)!!
        assertEquals(3, t.episodes)
        assertEquals(1500.0 + 840.0 + 1380.0, t.seconds, 0.001)
        assertEquals(3, t.pace); assertFalse(t.ownPace)
        assertEquals(LocalDate.of(2026, 12, 1), t.finish)
        val plain = TimeLeft.of(show(4), emptyMap(), now, zone)!!
        assertEquals(4 * 24 * 60.0, plain.seconds, 0.001)
        assertEquals(LocalDate.of(2026, 12, 2), plain.finish)
    }

    @Test fun ownPace() {
        val s = show(20)
        val p = (1..8).associate { i -> k(s, i) to LocalProgress(0.0, 1400.0, true, if (i <= 4) now - 2 * 86_400 else now - 3600) }
        val t = TimeLeft.of(s, p, now, zone)!!
        assertEquals(12, t.episodes); assertEquals(4, t.pace); assertTrue(t.ownPace)
        assertEquals(LocalDate.of(2026, 12, 3), t.finish)
        assertEquals(1, TimeLeft.of(s, mapOf(k(s, 1) to LocalProgress(0.0, 1400.0, true, now - 10 * 86_400)), now, zone)!!.pace)
    }

    /** 0.60.0 (review D5): Continue watching passes over fillers with the setting on, like Play. */
    @Test fun continueWatchingPassesOverFillers() {
        val s = show(5, filler = setOf(3, 4))
        val p = mapOf(k(s, 1) to LocalProgress(0.0, 1400.0, true, 10.0), k(s, 2) to LocalProgress(0.0, 1400.0, true, 20.0))
        val skip: (Episode) -> Boolean = { e -> EpisodeSkip.passOver(e, true, false) }
        assertEquals(k(s, 3), Watching.continueWatching(listOf(s), p).single().next!!.episode.key)
        assertEquals(k(s, 5), Watching.continueWatching(listOf(s), p, skip = skip).single().next!!.episode.key)
        // a filler you're in the middle of stays
        val mid = p + (k(s, 3) to LocalProgress(600.0, 1400.0, false, 30.0))
        assertEquals(k(s, 3), Watching.continueWatching(listOf(s), mid, skip = skip).single().next!!.episode.key)
    }
}
