package io.github.patschgoo.anibox.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Where to watch, against the PC's own cases (app/tests/test_watch.py). Services and numbers are made up. */
class WhereTest {
    private val providers = """{"id":9001,"results":{
        "DE":{"link":"https://www.themoviedb.org/x","flatrate":[
            {"provider_id":8,"provider_name":"Netflix","logo_path":"/logo8.png","display_priority":2},
            {"provider_id":283,"provider_name":"Crunchyroll","logo_path":"/logo283.png","display_priority":1}],
          "rent":[{"provider_id":10,"provider_name":"Amazon Video","logo_path":"/x.png","display_priority":5}]},
        "US":{"link":"https://www.themoviedb.org/y","flatrate":[{"provider_id":15,"provider_name":"Hulu","logo_path":"bad path","display_priority":1}]},
        "xx":{"flatrate":[]}}}"""

    private val data = Where.parseProviders("tv", 9001, providers, 100)

    @Test fun readsEveryCountryOnce() {
        assertEquals(setOf("DE", "US"), data.results.keys)
        assertEquals("logo8.png", data.results.getValue("DE").kinds.getValue("flatrate")[0].logo)
        assertEquals("", data.results.getValue("US").kinds.getValue("flatrate")[0].logo) // not a file name: no logo
        assertEquals(data, Where.offersFrom(Where.toJson(data)))
        assertTrue(Where.parseProviders("tv", 1, "", 5).results.isEmpty()) // TMDB doesn't know it
    }

    @Test fun mineFirstAndOnlyMine() {
        val (rows, hidden) = Where.rowsFor(data, "DE", setOf(8), onlyMine = false, paid = false)
        assertEquals(listOf("Netflix", "Crunchyroll"), rows.map { it.name })
        assertEquals(0, hidden)
        val (mine, left) = Where.rowsFor(data, "DE", setOf(8), onlyMine = true, paid = false)
        assertEquals(listOf("Netflix") to 1, mine.map { it.name } to left)
    }

    @Test fun rentOnlyWhenAsked() {
        val (rows, _) = Where.rowsFor(data, "DE", emptySet(), onlyMine = false, paid = true)
        assertEquals(listOf("rent"), rows.first { it.name == "Amazon Video" }.kinds)
        assertFalse(Where.rowsFor(data, "DE", emptySet(), false, false).first.any { it.name == "Amazon Video" })
        val buyOnly = Where.parseProviders("tv", 2, """{"results":{"DE":{"buy":[{"provider_id":10,"provider_name":"Amazon Video"}]}}}""", 0)
        assertTrue(Where.paidOnly(buyOnly, "DE"))
        assertFalse(Where.paidOnly(data, "DE"))
    }

    @Test fun directLinkFromAniList() {
        val links = listOf(SiteLink("Crunchyroll", "https://www.crunchyroll.com/series/abc", "German"), SiteLink("HIDIVE", "https://www.hidive.com/x"))
        val (rows, _) = Where.rowsFor(data, "DE", emptySet(), false, false, links)
        val cr = rows.first { it.name == "Crunchyroll" }
        assertEquals(Triple("https://www.crunchyroll.com/series/abc", true, "German"), Triple(cr.url, cr.direct, cr.lang))
        assertEquals("https://www.themoviedb.org/x", rows.first { it.name == "Netflix" }.url)
        assertEquals(listOf("HIDIVE"), Where.otherSites(links, rows).map { it.site })
    }

    @Test fun names() {
        assertTrue(Where.sameSite("Disney Plus", "Disney+"))
        assertTrue(Where.sameSite("Amazon Prime Video", "Prime Video"))
        assertTrue(Where.sameSite("Netflix basic with Ads", "Netflix"))
        assertFalse(Where.sameSite("Netflix", "Crunchyroll"))
        assertEquals(listOf("com.netflix.ninja", "com.netflix.mediaclient"), OpenService.packagesFor("Netflix basic with Ads"))
        assertEquals(listOf("com.amazon.amazonvideo.livingroom", "com.amazon.avod.thirdpartyclient"), OpenService.packagesFor("Amazon Prime Video"))
        assertTrue(OpenService.packagesFor("Some Local Service").isEmpty())
    }

    @Test fun missingEpisodes() {
        assertEquals(listOf(4, 5, 6), Where.missingNumbers(setOf(1, 2, 3), 6))
        assertEquals(emptyList<Int>(), Where.missingNumbers(setOf(1, 9), 6)) // numbers that don't fit: say nothing
        assertEquals(emptyList<Int>(), Where.missingNumbers(setOf(1), null))
        assertEquals("2, 4–6, 9", Where.rangesText(listOf(2, 4, 5, 6, 9)))
        assertEquals(5, Where.firstRunEnd(listOf(5, 13, 14)))
        assertEquals(6, Where.firstRunEnd(listOf(4, 5, 6)))
        val eps = listOf(EpisodeLink(4, "Hulu", "https://h/4"), EpisodeLink(4, "Crunchyroll", "https://c/4"))
        val rows = Where.rowsFor(data, "DE", emptySet(), false, false).first
        assertEquals("Crunchyroll", Where.episodeLink(eps, 4, rows)?.site) // on one of the services here first
        assertNull(Where.episodeLink(eps, 5, rows))
    }

    @Test fun arrivalsNeedAFirstLook() {
        val before = Where.parseProviders("tv", 1, """{"results":{"DE":{"buy":[{"provider_id":8,"provider_name":"Netflix"}]}}}""", 0)
        val after = Where.parseProviders("tv", 1, """{"results":{"DE":{"flatrate":[{"provider_id":8,"provider_name":"Netflix"},{"provider_id":99,"provider_name":"Other"}]}}}""", 0)
        val seen = HashMap<String, List<Int>>()
        fun look(o: Offers) = Where.arrivals(seen, listOf(Triple("mal:1" to "A", "", o)), "DE", setOf(8), 50)
        assertTrue(look(before).isEmpty())
        assertEquals(listOf("mal:1" to "Netflix"), look(after).map { it.thing to it.name }) // 99 isn't yours
        assertTrue(look(after).isEmpty())
    }

    @Test fun servicesAndSearch() {
        val tv = """{"results":[{"provider_id":8,"provider_name":"Netflix","display_priorities":{"DE":2}},{"provider_id":283,"provider_name":"Crunchyroll","display_priorities":{"DE":1}}]}"""
        val movie = """{"results":[{"provider_id":8,"provider_name":"Netflix","display_priorities":{"DE":7}},{"provider_id":337,"provider_name":"Disney Plus","display_priorities":{"DE":3}}]}"""
        assertEquals(listOf("Crunchyroll", "Netflix", "Disney Plus"), Where.parseServices(listOf(tv, movie), "DE").map { it.name })
        assertEquals(listOf("DE" to "Germany", "US" to "United States of America"),
            Where.parseRegions("""{"results":[{"iso_3166_1":"US","english_name":"United States of America"},{"iso_3166_1":"DE","english_name":"Germany"},{"iso_3166_1":"x"}]}"""))
        val hits = Where.parseSearch("""{"results":[{"id":77,"name":"Wild Western Days","first_air_date":"2001-01-01","popularity":5,"poster_path":"/p.jpg"}]}""", "tv")
        assertEquals(TmdbHit("tv", 77, "Wild Western Days", 2001, "/p.jpg", 5.0), hits.single())
        assertEquals("https://image.tmdb.org/t/p/w342/p.jpg", Where.posterUrl("/p.jpg"))
        val d = Where.parseDetails("""{"name":"Wild Western Days","overview":" Made up. ","first_air_date":"2001-01-01","genres":[{"name":"Western"}]}""", "tv", 77)
        assertEquals(TmdbDetails("Wild Western Days", 2001, "Made up.", listOf("Western"), "", "https://www.themoviedb.org/tv/77"), d)
    }

    @Test fun aniListLinks() {
        val a = Where.parseAniList("""{"data":{"Media":{"id":5,"description":"A <i>made up</i> show.","genres":["Drama"],
            "externalLinks":[{"site":"Official Site","url":"https://x","type":"INFO"},{"site":"Crunchyroll","url":"https://cr/s","type":"STREAMING","language":"German"},
                             {"site":"Crunchyroll","url":"https://cr/s","type":"STREAMING"},{"site":"Bad","url":"http://no","type":"STREAMING"}],
            "streamingEpisodes":[{"title":"Episode 2 - Two","url":"https://cr/2","site":"Crunchyroll"},{"title":"Episode 1 - One","url":"https://cr/1","site":"Crunchyroll"},{"title":"Recap","url":"https://cr/r","site":"Crunchyroll"}]}}}""")!!
        assertEquals(listOf(SiteLink("Crunchyroll", "https://cr/s", "German")), a.links)
        assertEquals(listOf(1, 2), a.episodes.map { it.n })
        assertEquals("A made up show.", a.description)
        assertEquals(a, Where.aniListFrom(Where.aniListJson(a)))
        assertNull(Where.parseAniList("""{"data":{"Media":null}}"""))
    }

    @Test fun keysAndCountries() {
        assertEquals("v3", Where.keyKind(Where.cleanKey(" \"0123456789abcdef0123456789ABCDEF\" ")))
        assertEquals("v4", Where.keyKind(Where.cleanKey("Bearer eyJhbGciOiJIUzI1NiJ9.eyJhdWQiOiIxMjM0NTY3ODkwIn0.abcdefghij")))
        assertEquals("", Where.keyKind("hello"))
        assertEquals("DE", Where.cleanCountry(" de "))
        assertEquals("", Where.cleanCountry("Germany"))
        assertEquals("tv" to 12, Where.target("tv:12"))
        assertNull(Where.target("show:12"))
    }

    @Test fun mappingLikeThePc() {
        val json = """[{"mal_id":1,"type":"TV","themoviedb_id":30991},{"mal_id":2,"type":"MOVIE","themoviedb_id":{"tv":5,"movie":77}},
            {"mal_id":3,"type":"OVA","themoviedb_id":{"movie":9}},{"mal_id":4,"type":"MOVIE","themoviedb_id":123},{"mal_id":5,"type":"TV"},{"anidb_id":7}]"""
        val m = Where.reduceMapping(json.byteInputStream())
        assertEquals(mapOf("1" to ("tv" to 30991), "2" to ("movie" to 77), "3" to ("movie" to 9), "4" to ("movie" to 123)), m)
        val f = File.createTempFile("tmdb", ".tsv")
        try {
            Where.writeMapping(m, f)
            assertEquals(m, Where.readMapping(f))
        } finally { f.delete() }
    }
}
