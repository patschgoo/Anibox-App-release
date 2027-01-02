package io.github.patschgoo.anibox.extras

import io.github.patschgoo.anibox.sync.Show
import org.junit.Assert.assertEquals
import org.junit.Test

/** More like this (0.32.0): the same order and switch as the PC's discover.rank_more (tests/test_discover.py). */
class MoreLikeTest {
    private fun show(id: String, mal: String, genres: List<String> = emptyList()) = Show(id, "Anime", id, id, malId = mal, genres = genres)
    private fun pick(mal: String, rating: Int, mine: Show? = null, services: List<String> = emptyList()) =
        MoreLike.Pick(DiscoverItem(mal.toInt(), mal, "T$mal", rating = rating), mine, services)

    private val picks = listOf(
        pick("1", 5, show("a", "1")), pick("2", 90), pick("3", 40, services = listOf("StreamCo")), pick("4", 70, show("b", "4")),
    )

    @Test fun yoursFirstThenServicesThenTheRest() {
        assertEquals(listOf("4", "1", "3", "2"), MoreLike.rank(picks, "all").map { it.item.malId })
    }

    @Test fun theSwitch() {
        assertEquals(listOf("4", "1"), MoreLike.rank(picks, "server").map { it.item.malId })
        assertEquals(listOf("3", "2"), MoreLike.rank(picks, "new").map { it.item.malId })
        assertEquals(listOf("4", "1", "3"), MoreLike.rank(picks, "services").map { it.item.malId })
    }

    @Test fun serverIsToppedUpWithTheSameGenres() {
        val fill = listOf(MoreLike.Pick(DiscoverItem(0, "9", "Nine"), show("c", "9"), alike = true), MoreLike.Pick(DiscoverItem(0, "4", "Dup"), show("b", "4"), alike = true))
        assertEquals(listOf("4", "1", "9"), MoreLike.rank(picks, "server", fill).map { it.item.malId })
    }

    @Test fun genreMatchesNeedHalfOfTheShorterList() {
        val shows = listOf(show("x", "1", listOf("Action", "Fantasy")), show("y", "2", listOf("Comedy")),
            show("z", "3", listOf("Fantasy", "Drama", "Romance", "Music")), show("w", "4", listOf("Action")))
        assertEquals(listOf("1", "3"), MoreLike.genreMatches(listOf("Action", "Fantasy"), shows, setOf("4")).map { it.malId })
    }

    @Test fun answerIsRead() {
        val text = """{"data":{"Media":{"id":1,"genres":["Action"],"recommendations":{"nodes":[
            {"rating":12,"mediaRecommendation":{"id":5,"idMal":55,"title":{"romaji":"Five","english":null},"isAdult":false}},
            {"rating":3,"mediaRecommendation":{"id":6,"idMal":null,"title":{"romaji":"No MAL"},"isAdult":false}},
            {"rating":0,"mediaRecommendation":{"id":7,"idMal":77,"title":{"romaji":"Zero"},"isAdult":false}}]}}}}"""
        val (g, items) = MoreLike.parse(text)
        assertEquals(listOf("Action"), g)
        assertEquals(listOf("55"), items.map { it.malId })
    }
}
