package io.github.patschgoo.anibox.extras

import io.github.patschgoo.anibox.home.TitleEntry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class ExtrasTest {
    @Test fun summarizeLikeThePc() {
        val m = JSONObject("""{"id":5,"idMal":21,"status":"RELEASING","episodes":null,"nextAiringEpisode":{"episode":13,"airingAt":2000}}""")
        val a = Airing.summarize(m, 11 to 1000L)
        assertEquals(12, a.aired) // the schedule has a gap: the episode before the next one is out, date unknown
        assertEquals(0L, a.airedAt)
        assertEquals(13, a.next)
        val done = Airing.summarize(JSONObject("""{"id":6,"status":"FINISHED","episodes":24,"endDate":{"year":2020,"month":3,"day":1}}"""), null)
        assertEquals(24, done.aired)
        assertEquals(0, Airing.summarize(JSONObject("""{"id":7,"status":"NOT_YET_RELEASED"}"""), null).aired)
        assertEquals(a, Airing.fromJson(Airing.toJson(a)))
    }

    @Test fun noticeCountsFromYourFirstEpisode() {
        val info = AiringInfo(1, "RELEASING", null, 12, 0, 13, 0)
        val n = Airing.notice(setOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10), info)!!
        assertEquals(2, n.missingCount)
        assertEquals(listOf(11..12), n.missing)
        assertTrue(n.latestMissing)
        // a folder that starts at 1170 isn't missing 1..1169
        val big = Airing.notice(setOf(1170, 1171), AiringInfo(1, "RELEASING", null, 1172, 0, null, 0))!!
        assertEquals(1, big.missingCount)
        // a sequel numbered on from season 1
        val seq = Airing.notice(setOf(13, 14), AiringInfo(1, "RELEASING", 12, 3, 0, null, 0))!!
        assertEquals(listOf(3..3), seq.missing)
        assertNull(Airing.notice(setOf(1), AiringInfo(1, "", null, null, 0, null, 0)))
    }

    @Test fun seasonFoldersCountUp() {
        val eps = listOf(Triple("Season 01/a 01.mkv", 1, 1.0), Triple("Season 01/a 02.mkv", 1, 2.0), Triple("Season 02/b 01.mkv", 2, 1.0))
        assertEquals(listOf(1, 2, 3), Airing.absoluteNumbers(eps))
        assertEquals(setOf(1, 2), Airing.ownedNumbers(listOf(Triple("x.mkv", null, null), Triple("y.mkv", null, null))))
        assertEquals(listOf(1..3, 5..5), Airing.ranges(listOf(3, 1, 2, 5)))
    }

    @Test fun missingFollowsTheLinksAndSkipsClips() {
        val t = mapOf(
            "1" to TitleEntry("1", "Star Pirates", "TV", 24, 2001, rel = listOf("2", "9")),
            "2" to TitleEntry("2", "Star Pirates 2", "TV", 12, 2003, rel = listOf("1", "3")),
            "3" to TitleEntry("3", "Star Pirates Movie", "MOVIE", 1, 2004, rel = listOf("2")),
            "9" to TitleEntry("9", "Star Pirates ad", "SPECIAL", 1, 2002, duration = 30, rel = listOf("1")),
        )
        val m = Missing.forShow("1", t, owned = setOf("1", "2"))
        assertEquals(listOf("3"), m.map { it.malId })
    }

    @Test fun statsAndStreaks() {
        val day = 86400.0
        val now = LocalDate.of(2026, 11, 29).atTime(20, 0).toEpochSecond(ZoneOffset.UTC)
        val rows = listOf(
            Stats.ShowRows(listOf(Triple(true, 1440.0, now - 0.5 * day), Triple(true, 0.0, now - 1.2 * day), Triple(false, 0.0, 0.0)), 1440.0),
            Stats.ShowRows(listOf(Triple(true, 6000.0, now - 3.0 * day)), 6000.0),
        )
        val s = Stats.compute(rows, now, ZoneOffset.UTC)
        assertEquals(3, s.episodes)
        assertEquals(2, s.shows)
        assertEquals(1, s.finished)
        assertEquals((1440 * 2 + 6000) / 3600.0, s.hours, 0.01)
        assertEquals(2, s.streak)
        assertEquals(12, s.months.size)
        assertEquals(3, s.months.last().episodes)
        assertEquals(2 to 3, Stats.streaks(setOf(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 2), LocalDate.of(2026, 1, 3), LocalDate.of(2026, 1, 9), LocalDate.of(2026, 1, 10)), LocalDate.of(2026, 1, 11)))
    }
}
