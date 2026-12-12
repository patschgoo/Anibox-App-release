package io.github.patschgoo.anibox.extras

import io.github.patschgoo.anibox.home.TitleEntry
import io.github.patschgoo.anibox.sync.Episode
import io.github.patschgoo.anibox.sync.Library
import io.github.patschgoo.anibox.sync.LibrarySection
import io.github.patschgoo.anibox.sync.LocalProgress
import io.github.patschgoo.anibox.sync.Show
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class DiscoverTest {
    private fun show(id: String, mal: String, n: Int) = Show(id, "Anime", id, id, malId = mal,
        episodes = (1..n).map { Episode("Anime\\$id\\$it.mkv", "$it.mkv", number = it.toDouble(), label = "Episode $it", duration = 1440.0) })
    private fun lib(vararg s: Show) = Library(1, "1.56.0", 100.0, "PC", listOf(LibrarySection("Anime", "anime")), emptyList(), null, s.toList())

    @Test fun seasonsLikeAniList() {
        assertEquals(2027 to "WINTER", DiscoverQ.seasonOf(LocalDate.of(2026, 12, 3)))
        assertEquals(2026 to "FALL", DiscoverQ.seasonOf(LocalDate.of(2026, 11, 30)))
        assertEquals(2026 to "WINTER", DiscoverQ.seasonOf(LocalDate.of(2026, 2, 1)))
        assertEquals(2025 to "FALL", DiscoverQ.neighbour(2026, "WINTER", -1))
        assertEquals(2027 to "WINTER", DiscoverQ.neighbour(2026, "FALL", 1))
    }

    @Test fun recommendationsAddUpAndSkipWhatYouHave() {
        val a = DiscoverItem(1, "100", "Alpha", rating = 50)
        val b = DiscoverItem(2, "200", "Beta", rating = 400)
        val owned = DiscoverItem(3, "300", "Mine", rating = 999)
        val noMal = DiscoverItem(4, "", "Nothing", rating = 10)
        val out = DiscoverQ.rank(listOf("1" to "First", "2" to "Second"), mapOf("1" to listOf(a, b, owned, noMal), "2" to listOf(a)), setOf("300"))
        assertEquals(listOf("100", "200"), out.map { it.malId })
        assertEquals(listOf("First", "Second"), out[0].because)
    }

    @Test fun seasonAnswerIsRead() {
        val text = """{"data":{"Page":{"pageInfo":{"hasNextPage":true},"media":[
            {"id":5,"idMal":55,"title":{"romaji":"Hoshi","english":null},"format":"TV","episodes":12,"averageScore":81,"genres":["Action"],"isAdult":false,
             "coverImage":{"large":"https://img/x.jpg"},"startDate":{"year":2026},"studios":{"nodes":[{"name":"Studio A"}]},"description":"One<br>two <i>three</i>"},
            {"id":6,"idMal":66,"title":{"romaji":"Adult"},"isAdult":true}]}}}"""
        val (items, more) = DiscoverQ.parseSeason(text)
        assertTrue(more)
        assertEquals(1, items.size)
        assertEquals("55", items[0].malId)
        assertEquals("", items[0].english)
        assertEquals("One two three", items[0].text)
        assertEquals("Studio A", items[0].studio)
    }

    @Test fun onlyYouTubeTrailerIds() {
        val ok = ShowPeople.parse("""{"data":{"Media":{"trailer":{"id":"abc_DEF-12","site":"youtube"},"characters":{"edges":[]},"staff":{"edges":[]}}}}""")
        assertEquals("abc_DEF-12", ok.trailer)
        val bad = ShowPeople.parse("""{"data":{"Media":{"trailer":{"id":"https://evil/x","site":"youtube"}}}}""")
        assertNull(bad.trailer)
        val other = ShowPeople.parse("""{"data":{"Media":{"trailer":{"id":"abcdefgh","site":"dailymotion"}}}}""")
        assertNull(other.trailer)
    }

    @Test fun watchOrderAndWhatComesNext() {
        val titles = mapOf(
            "1" to TitleEntry("1", "Part One", "TV", 12, 2010, rel = listOf("2", "3")),
            "2" to TitleEntry("2", "Part Two", "TV", 12, 2012, rel = listOf("1", "4")),
            "3" to TitleEntry("3", "Side OVA", "OVA", 1, 2011, rel = listOf("1"), duration = 1500),
            "4" to TitleEntry("4", "The Movie", "MOVIE", 1, 2014, rel = listOf("2")),
        )
        val one = show("One", "1", 2)
        val two = show("Two", "2", 2)
        val p = one.episodes.associate { it.key to LocalProgress(watched = true, updated = 1.0) }
        val order = WatchOrder.build("1", titles, lib(one, two), p)
        assertEquals(listOf("1", "3", "2", "4"), order.map { it.malId })
        assertEquals(listOf("watched", "", "unwatched", ""), order.map { it.watch })
        assertTrue(order[1].optional)
        // the main story before the optional OVA
        assertEquals("2" to true, WatchOrder.next(order, "1")!!.let { it.first.malId to it.second })
    }

    @Test fun yourYear() {
        val one = show("One", "1", 3)
        val at = LocalDate.of(2026, 3, 1).atStartOfDay().toEpochSecond(ZoneOffset.UTC).toDouble()
        val p = mapOf(
            one.episodes[0].key to LocalProgress(watched = true, updated = at),
            one.episodes[1].key to LocalProgress(watched = true, updated = at + 86400),
            one.episodes[2].key to LocalProgress(watched = true, updated = at - 400 * 86400.0),
        )
        val r = YearReview.compute(lib(one), p, 2026, ZoneOffset.UTC)
        assertEquals(2, r.episodes)
        assertEquals(2, r.longest)
        assertEquals(2, r.busiestMonth)
        assertEquals(0.8, r.hours, 0.001)
        assertEquals(1, r.top.size)
    }
}
