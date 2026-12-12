package io.github.patschgoo.anibox.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryParserTest {
    private fun sample(): String = javaClass.classLoader!!.getResource("library-format1.json")!!.readText()

    private fun ok(text: String): Library = (LibraryParser.parse(text) as LibraryResult.Ok).library

    @Test fun readsFormat1() {
        val lib = ok(sample())
        assertEquals(1, lib.format)
        assertEquals("DESKTOP-TEST", lib.pc)
        assertEquals(listOf("Anime", "TV-Shows", "Movies"), lib.libraries.map { it.name })
        assertEquals("series", lib.kindOf("TV-Shows"))
        assertEquals(2, lib.shares.size)
        assertEquals("192.0.2.10", lib.share("s1a2b3c4d")!!.address)
        assertEquals("", lib.share("s5e6f7a8b")!!.address) // optional
        assertEquals(listOf("jpn", "ger"), lib.prefs!!.audioLangs)
        assertEquals("auto", lib.prefs!!.subs)

        val show = lib.show("Anime\\Kaze no Tabi")!!
        assertEquals("Journey of the Wind", show.englishTitle)
        assertEquals("風の旅", show.originalTitle)
        assertEquals("99901", show.malId)
        assertEquals("tv", show.atype)
        assertEquals(2021, show.year)
        assertEquals(listOf("Adventure", "Fantasy"), show.genres)
        assertEquals("0123456789ab-89abcdef.jpg", show.poster)
        assertEquals(1440.0, show.episodeLength!!, 0.0)
        assertEquals(3, show.episodes.size)

        val e1 = show.episodes[0]
        assertEquals("Kaze no Tabi 01.mkv", e1.fileName)
        assertEquals("The First Wind", e1.title)
        assertEquals(1420.0, e1.duration!!, 0.0)
        assertEquals("Anime/Kaze no Tabi/Kaze no Tabi 01.mkv", e1.path)
        assertTrue(lib.playable(e1))
        assertNull(show.episodes[1].duration) // null in the file

        val local = show.episodes[2]
        assertTrue(local.local)
        assertNull(local.share)
        assertFalse(lib.playable(local))

        val movie = lib.show("Anime\\Hoshi Movie")!!
        assertNull(movie.malId) // JSON null, not the text "null"
        assertNull(movie.year)
        assertEquals("", movie.poster)
        assertEquals(movie to 0, lib.episode("Anime\\Hoshi Movie\\Hoshi Movie.mkv"))

        val series = lib.show("TV-Shows\\Example Street")!!
        assertEquals(1, series.episodes[0].season)
        assertEquals("Example Street S01E01.mkv", series.episodes[0].fileName)
    }

    @Test fun missingOptionalFields() {
        val lib = ok(
            """{"format":1,"shows":[{"id":"Anime\\Solo","episodes":[{"key":"Anime\\Solo\\Solo 01.mkv","share":"sX","path":"a/b.mkv"}]}]}""",
        )
        assertNull(lib.prefs)
        assertTrue(lib.shares.isEmpty())
        val s = lib.shows.single()
        assertEquals("Solo", s.title) // falls back to the folder
        assertEquals("Anime", s.library)
        val e = s.episodes.single()
        assertEquals("Solo 01.mkv", e.file)
        assertFalse(lib.playable(e)) // the share isn't listed
    }

    @Test fun skipsBrokenEntries() {
        val lib = ok("""{"format":1,"shows":[{"title":"no id"},{"id":"A\\B","episodes":[{"file":"no key"},{"key":"A\\B\\c.mkv"}]}, 5]}""")
        assertEquals(1, lib.shows.size)
        assertEquals(1, lib.shows[0].episodes.size)
    }

    @Test fun badPosterNamesAreDropped() {
        val lib = ok("""{"format":1,"shows":[{"id":"A\\B","poster":"../../etc/passwd"},{"id":"A\\C","poster":".hidden.jpg"}]}""")
        assertTrue(lib.shows.all { it.poster.isEmpty() })
    }

    @Test fun newerFormat() {
        assertEquals(LibraryResult.TooNew(3), LibraryParser.parse("""{"format":3,"shows":[]}"""))
    }

    /** DATA-008: format 2 (shows marked "only") is read; the marked show of another device stays hidden. */
    @Test fun formatTwoWithPrivateShows() {
        val before = LibraryParser.selfId
        try {
            LibraryParser.selfId = "dev-0000bbbb"
            val lib = ok("""{"format":2,"shows":[{"id":"A\\Open"},{"id":"A\\Mine","only":"dev-0000aaaa"}]}""")
            assertEquals(listOf("A\\Open"), lib.shows.map { it.id })
        } finally {
            LibraryParser.selfId = before
        }
    }

    @Test fun formatFollowsTheOnlyMark() {
        val open = org.json.JSONObject().put("id", "A\\Open")
        val mine = org.json.JSONObject().put("id", "A\\Mine").put("only", "dev-0000aaaa")
        assertEquals(1, LibraryParser.formatFor(listOf(open)))
        assertEquals(2, LibraryParser.formatFor(listOf(open, mine)))
    }

    @Test fun brokenFile() {
        assertTrue(LibraryParser.parse("{not json") is LibraryResult.Broken)
        assertTrue(LibraryParser.parse("""{"shows":[]}""") is LibraryResult.Broken) // no format number
    }

    @Test fun badAddressesAreIgnored() {
        val lib = ok("""{"format":1,"shares":[{"id":"s1","host":"MEDIABOX","share":"Drive A","address":"not-an-ip"}],"shows":[]}""")
        assertEquals("", lib.shares[0].address)
    }

    @Test fun readsTheExtrasForThePhone() {
        val text = """{"format":1,"shows":[{"id":"Anime\\Vela","banner":"https://img.example/b.jpg",
            "audio":["ja"],"subs":["de","en"],"badges":["JA","SUB DE·EN"],"subWarn":true,
            "tv":{"plex":"convert","castapp":"ok"},"lock":"semi",
            "episodes":[{"key":"Anime\\Vela\\Vela 01.mkv","plot":"Something happens.","image":"http://not-https/x.jpg",
              "skip":[["opening",80.5,170.0],["ending",1300,1200],"bad"]}]}]}"""
        val show = ok(text).shows.single()
        assertEquals("https://img.example/b.jpg", show.banner)
        assertEquals(listOf("JA", "SUB DE·EN"), show.badges)
        assertTrue(show.subWarn)
        assertEquals(mapOf("plex" to "convert", "castapp" to "ok"), show.tv)
        assertEquals("semi", show.lock)
        val e = show.episodes.single()
        assertEquals("Something happens.", e.plot)
        assertEquals("", e.image) // only https pictures
        assertEquals(listOf(SkipMark("opening", 80.5, 170.0)), e.skip) // an end before its start is dropped
        val bare = ok("""{"format":1,"shows":[{"id":"A\\B","lock":"whatever","episodes":[]}]}""").shows.single()
        assertEquals("open", bare.lock)
        assertTrue(bare.tv.isEmpty())
    }

    @Test fun profilePickNeverFallsBackToEverything() {
        val two = """{"format":1,"profilesLeftOut":1,"profiles":[
            {"id":"main","name":"Me"},{"id":"kid","name":"Kid","kids":true,"shows":["A\\B"]}],
            "shows":[{"id":"A\\B","episodes":[]},{"id":"A\\C","episodes":[]}]}"""
        val lib = ok(two)
        assertEquals("main", lib.pickProfile("main")?.id)
        assertEquals("kid", lib.pickProfile("gone")?.id) // an unknown saved profile gets the most limited one
        assertEquals(listOf("A\\B"), lib.forProfile(lib.pickProfile("gone")).shows.map { it.id })
        val pinned = ok("""{"format":1,"profilesLeftOut":2,"profiles":[],"shows":[{"id":"A\\B","episodes":[]}]}""")
        assertNull(pinned.pickProfile("main"))
        assertTrue(pinned.forProfile(null).shows.isEmpty()) // every profile has a PIN: nothing, never everything
        val old = ok("""{"format":1,"shows":[{"id":"A\\B","episodes":[]}]}""")
        assertEquals(1, old.forProfile(old.pickProfile("main")).shows.size) // an older PC: as before
    }

    /** INT-002: shows the PC's list doesn't name (the Shield found them after the PC's export) follow the profile's
     *  limits, never wider than the PC: other libraries, hidden ones and (with hideAdult) matched ones stay out. */
    @Test fun kidsRuleCoversShowsThePcDidNotList() {
        val text = """{"format":1,"profiles":[{"id":"main","name":"Me"},
            {"id":"kid","name":"Kid","kids":true,"shows":["Anime\\Listed"],"hidden":["Anime\\Hidden"],
             "rule":{"libraries":["Anime"],"hideAdult":true}},
            {"id":"kid2","name":"Kid 2","kids":true,"shows":[],"rule":{"libraries":[]}},
            {"id":"old","name":"Old","kids":true,"shows":["Anime\\Listed"]}],
            "shows":[{"id":"Anime\\Listed","library":"Anime","mal_id":"1","episodes":[]},
                     {"id":"Anime\\New Unmatched","library":"Anime","episodes":[]},
                     {"id":"Anime\\New Matched","library":"Anime","mal_id":"2","episodes":[]},
                     {"id":"Anime\\Hidden","library":"Anime","episodes":[]},
                     {"id":"Grown\\Other","library":"Grown","episodes":[]}]}"""
        val lib = ok(text)
        fun ids(p: String) = lib.forProfile(lib.allProfiles.first { it.id == p }).shows.map { it.id }.sorted()
        assertEquals(listOf("Anime\\Listed", "Anime\\New Unmatched"), ids("kid"))
        assertEquals(listOf("Anime\\New Unmatched", "Grown\\Other", "Anime\\Hidden").sorted(), ids("kid2")) // hideAdult missing = on
        assertEquals(listOf("Anime\\Listed"), ids("old")) // an older PC sends no rule: only its list
        assertEquals(5, lib.forProfile(lib.allProfiles.first { it.id == "main" }).shows.size)
    }

    @Test fun pathsWithDotDotAreLeftOut() {
        val lib = ok("""{"format":1,"shares":[{"id":"s1","host":"H","share":"S"}],"shows":[{"id":"A\\B","episodes":[
            {"key":"A\\B\\1.mkv","share":"s1","path":"A/B/1.mkv"},
            {"key":"A\\B\\2.mkv","share":"s1","path":"A/../../etc/2.mkv"}]}]}""")
        assertEquals(listOf("A\\B\\1.mkv"), lib.shows.single().episodes.map { it.key })
    }
}
