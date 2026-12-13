package io.github.patschgoo.anibox.home

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * The Shield's matching gives what the PC's TitleMatcher gives (expected values from the PC's code, made-up titles).
 * A wider check against the real anime lists (31,785 folder names, all the same) was run when the port was made.
 */
class MatcherTest {
    private fun t(id: String, title: String, type: String, eps: Int, year: Int, syn: List<String> = emptyList(), rel: List<String> = emptyList()) =
        id to TitleEntry(id, title, type, eps, year, syn = syn, rel = rel)

    private val m = Matcher(mapOf(
        t("1", "Star Pirates", "TV", 24, 2019, listOf("Hoshi no Kaizoku"), listOf("2", "3")),
        t("2", "Star Pirates 2nd Season", "TV", 12, 2021, rel = listOf("1")),
        t("3", "Star Pirates Film: Strong Wind", "MOVIE", 1, 2009, rel = listOf("1")),
        t("4", "Moon Cat", "TV", 12, 2004),
        t("5", "Moon Cat", "MOVIE", 1, 2010),
        t("6", "Garden Story: Spring Days - The Blooming", "OVA", 2, 2015),
        t("7", "Kaze no Uta (TV)", "TV", 26, 2001, listOf("Kaze no Uta")),
        t("8", "Code Blue Kiseki no Tanjoubi", "OVA", 1, 2012),
        t("9", "Yuru Camp", "TV", 12, 2018),
        t("10", "Yuru Camp♪♪", "TV", 12, 2020),
    ))

    @Test fun same_as_the_pc() {
        val cases = listOf(
            Triple("Star Pirates", "Anime", 24) to ("1" to true),
            Triple("Hoshi no Kaizoku", "Anime", 3) to ("1" to true),
            Triple("Star Pirates Season 2", "Anime", 12) to ("2" to false),
            Triple("Moon Cat (2010)", "Anime Movies", 1) to ("5" to true),
            Triple("Moon Cat (2004)", "Anime", 12) to ("4" to true),
            Triple("Moon Cat", "Anime", 12) to ("4" to false),
            Triple("Moon Cat", "Anime Movies", 1) to ("5" to false),
            Triple("Garden Story Spring Days", "OVA's", 2) to ("6" to false),
            Triple("Kaze no Uta TV", "Anime", 26) to ("7" to true),
            Triple("Code Blue Kiseki Tanjoubi", "OVA's", 1) to ("8" to false),
            Triple("Yuru Camp", "Anime", 12) to ("9" to true),
            Triple("Yuru Camp 01", "Anime", 12) to ("9" to false),
            Triple("Star Pirates (1990)", "Anime", 3) to (null to false),
            Triple("Nothing Here", "Anime", 3) to (null to false),
            Triple("[Grp] Star Pirates", "Anime", 3) to ("1" to true),
            Triple("Star Pirates Film - Strong Wind", "Anime Movies", 1) to ("3" to true),
        )
        for ((c, want) in cases) {
            val got = m.match(c.first, c.second, c.third).first
            assertEquals(c.toString(), want.first, got)
            assertEquals(c.toString(), want.second, got != null && m.isCertain(c.first, got))
        }
    }

    @Test fun episode_numbers() {
        assertEquals(1 to 1, Folders.episodeNumber("Show 01.mkv"))
        assertEquals(1 to 12, Folders.episodeNumber("[Grp] Show - 12 [1080p].mkv", "Show"))
        assertEquals(2 to 10, Folders.episodeNumber("Show.S02E10.720p.x264.mkv"))
        assertEquals(1 to 5, Folders.episodeNumber("3-gatsu no Lion 05.mkv", "3-gatsu no Lion"))
        assertEquals(null, Folders.episodeNumber("Movie (2009).mkv"))
        assertEquals(1 to 1, Folders.episodeNumber("001  Romance Dawn.mp4"))
    }

    @Test fun shows_and_keys_like_the_pc() {
        val files = listOf(
            "Star Pirates/Season 01/Star Pirates 01.mkv", "Star Pirates/Season 02/Star Pirates 01.mkv", "Star Pirates/Specials/Star Pirates 01.mkv",
            "Moon Cat/Moon Cat - 10.mkv", "Moon Cat/Moon Cat - 2.mkv", "Moon Cat/Extras/Trailer.mkv", "Lone Film (2009).mkv",
        ).map { Folders.Found(it.split('/')) }
        val shows = Folders.shows("Anime", files).associateBy { it.id }
        assertEquals(setOf("Anime\\Star Pirates", "Anime\\Moon Cat", "Anime\\Lone Film (2009)"), shows.keys)
        val sp = shows.getValue("Anime\\Star Pirates").episodes
        assertEquals(listOf("Specials\\Star Pirates 01.mkv", "Season 01\\Star Pirates 01.mkv", "Season 02\\Star Pirates 01.mkv"), sp.map { it.file })
        assertEquals(listOf("Special 1", "Season 1 · Episode 1", "Season 2 · Episode 1"), sp.map { it.label })
        assertEquals("Anime\\Star Pirates\\Season 01\\Star Pirates 01.mkv", sp[1].key)
        assertEquals(listOf(2, 10), shows.getValue("Anime\\Moon Cat").episodes.map { it.number })
    }

    @Test fun search_ranks_exact_then_start_then_inside() {
        val got = m.search("star pirates").map { it.id }
        assertEquals("1", got.first())
        assertEquals(setOf("1", "2", "3"), got.toSet())
        assertEquals(listOf("1"), m.search("Hoshi no").map { it.id })
        assertEquals(listOf("9", "10"), m.search("yuru camp").map { it.id })
        assertEquals(emptyList<TitleEntry>(), m.search("  "))
    }

    @Test fun search_of_a_big_list_is_quick() {
        val big = Matcher((1..30000).associate { "$it" to TitleEntry("$it", "Show number $it", "TV", 12, 2000, syn = listOf("Alt $it a", "Alt $it b", "Alt $it c")) })
        val start = System.nanoTime()
        repeat(10) { big.search("show number 12") }
        val ms = (System.nanoTime() - start) / 1_000_000
        assert(ms < 3000) { "10 searches took $ms ms" }
    }

    // -- shared cases with the PC (app/tests/shared/episodes.json, matcher.json; review ARC-007/LOGIC-008) ----------

    private fun shared(name: String): JSONObject {
        val f = listOf("../../app/tests/shared/$name", "../app/tests/shared/$name", "app/tests/shared/$name").map(::File).first { it.exists() }
        return JSONObject(f.readText())
    }

    private fun pair(o: JSONObject, key: String): Pair<Int, Int>? =
        if (o.isNull(key)) null else o.getJSONArray(key).let { it.getInt(0) to it.getInt(1) }

    private fun strings(a: JSONArray) = (0 until a.length()).map { a.getString(it) }

    /** A case with "pending" describes a rule another change brings: left out until that key is removed. */
    private fun cases(a: JSONArray) = (0 until a.length()).map { a.getJSONObject(it) }.filter { !it.has("pending") }

    @Test fun sharedEpisodeNumbers() {
        val data = shared("episodes.json")
        for (c in cases(data.getJSONArray("episodes"))) {
            assertEquals(c.toString(), pair(c, "expect"), Folders.episodeNumber(c.getString("file"), c.getString("title")))
        }
        for (c in cases(data.getJSONArray("season_dirs"))) {
            assertEquals(c.toString(), c.getBoolean("expect"), Folders.isSeasonDir(c.getString("name"), c.getString("parent")))
        }
        for (c in cases(data.getJSONArray("season_numbers"))) {
            assertEquals(c.toString(), c.getInt("expect"), Folders.seasonNumber(c.getString("name")))
        }
        for (c in cases(data.getJSONArray("folders"))) {
            val want = c.getJSONArray("expect").let { a -> (0 until a.length()).map { a.getJSONArray(it).let { p -> p.getInt(0) to p.getInt(1) } }.toSet() }
            assertEquals(c.getString("name"), want, Folders.folderEpisodes(strings(c.getJSONArray("files")), c.getString("title")))
        }
    }

    @Test fun sharedMatches() {
        val data = shared("matcher.json")
        val list = data.getJSONArray("titles")
        val titles = (0 until list.length()).map { list.getJSONObject(it) }.associate { o ->
            o.getString("id") to TitleEntry(
                o.getString("id"), o.getString("title"), o.optString("type"),
                if (o.isNull("episodes")) null else o.getInt("episodes"),
                if (o.isNull("year")) null else o.getInt("year"),
                syn = o.optJSONArray("syn")?.let { strings(it) }.orEmpty(),
                rel = o.optJSONArray("rel")?.let { strings(it) }.orEmpty(),
            )
        }
        val matcher = Matcher(titles)
        for (c in cases(data.getJSONArray("cases"))) {
            val got = matcher.match(c.getString("folder"), c.getString("library"), c.getInt("files")).first
            val want = if (c.isNull("expect")) null else c.getString("expect")
            assertEquals(c.toString(), want, got)
            assertEquals(c.toString(), c.getBoolean("certain"), got != null && matcher.isCertain(c.getString("folder"), got))
        }
    }
}
