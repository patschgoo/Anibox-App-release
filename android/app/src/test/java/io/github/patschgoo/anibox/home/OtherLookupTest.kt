package io.github.patschgoo.anibox.home

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** 0.63.0: series from TVmaze, films from Wikidata + Wikipedia, pictures already in the folders. All made up. */
class OtherLookupTest {
    @get:Rule val tmp = TemporaryFolder()

    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 1, 2, 3)

    private inner class Sites : HomeEngine.Http {
        val asked = ArrayList<String>()
        override fun get(url: String, accept: String): String {
            asked += url
            return when {
                url.startsWith(OtherLookup.TVMAZE + "/search/shows") -> JSONArray()
                    .put(JSONObject().put("show", JSONObject().put("id", 501).put("name", "Garden Show").put("premiered", "2011-04-01")
                        .put("summary", "<p>About <b>gardens</b>.</p>").put("genres", JSONArray().put("Family"))
                        .put("image", JSONObject().put("medium", "https://static.tvmaze.com/uploads/m/501.jpg").put("original", "https://static.tvmaze.com/uploads/o/501.jpg"))))
                    .put(JSONObject().put("show", JSONObject().put("id", 502).put("name", "Garden Show Extra").put("premiered", "2015-01-01"))).toString()
                url.contains("action=wbsearchentities") -> JSONObject().put("search", JSONArray().put(JSONObject().put("id", "Q901")).put(JSONObject().put("id", "Q902")).put(JSONObject().put("id", "Q903")).put(JSONObject().put("id", "Q906"))).toString()
                url.contains("action=wbgetentities") -> JSONObject().put("entities", JSONObject()
                    .put("Q901", entity("Some Film", 2019, "Some Film (2019 film)"))
                    .put("Q902", entity("Some Film", 1971, null))
                    .put("Q903", entity("Other Film", 2001, "Other Film"))
                    .put("Q904", entity("Bionicle: Mask of Light", 2003, null))
                    .put("Q905", entity("The Drawn Together Movie: The Movie!", 2010, null))
                    // 0.64.2: the film's soundtrack album, same name and year, not a film
                    .put("Q906", entity("Some Film", 2019, null, "2019 soundtrack album of the film", "Q482994"))).toString()
                // 0.64.1: the word search among films
                url.contains("list=search") && url.contains("haswbstatement") && url.contains("Mask+of+Light") ->
                    JSONObject().put("query", JSONObject().put("search", JSONArray().put(JSONObject().put("title", "Q904")))).toString()
                url.contains("list=search") && url.contains("Drawn+Together") ->
                    JSONObject().put("query", JSONObject().put("search", JSONArray().put(JSONObject().put("title", "Q905")))).toString()
                url.contains("wikipedia.org") && url.contains("pilicense=any") && url.contains("Some+Film+%282019+film%29") -> JSONObject().put("query", JSONObject().put("pages", JSONObject()
                    .put("7", JSONObject().put("original", JSONObject().put("source", "https://upload.wikimedia.org/wikipedia/en/a/ab/Some_Film.jpg"))))).toString()
                // 0.63.5: no page image, but the infobox names its file
                url.contains("prop=pageimages") -> JSONObject().put("query", JSONObject().put("pages", JSONObject().put("8", JSONObject().put("title", "Other Film")))).toString()
                url.contains("action=parse") && url.contains("page=Other+Film") -> JSONObject().put("parse", JSONObject()
                    .put("wikitext", "{{Infobox film\n| name = Other Film\n| image = Other Film (2001) poster.jpg\n| caption = Poster\n}}")).toString()
                url.contains("prop=imageinfo") && url.contains("File%3AOther+Film+%282001%29+poster.jpg") -> JSONObject().put("query", JSONObject().put("pages", JSONObject()
                    .put("-1", JSONObject().put("imageinfo", JSONArray().put(JSONObject().put("url", "https://upload.wikimedia.org/wikipedia/en/c/cd/Other_Film_poster.jpg")))))).toString()
                else -> throw IOException("not here: $url")
            }
        }
        override fun post(url: String, body: String): String = throw IOException("no")
        override fun bytes(url: String, limit: Int): ByteArray? { asked += url; return jpeg }
        override fun download(url: String, to: File) {
            // one made-up anime, so the list isn't empty (an empty list is refused)
            to.writeText(JSONObject().put("data", JSONArray().put(JSONObject().put("sources", JSONArray().put("https://myanimelist.net/anime/9001"))
                .put("title", "Star Pirates").put("type", "TV").put("episodes", 3).put("synonyms", JSONArray())
                .put("animeSeason", JSONObject().put("year", 2019)))).toString())
        }
    }

    private fun entity(label: String, year: Int, enwiki: String?, about: String = "$year made-up film", kind: String = "Q11424") = JSONObject()
        .put("labels", JSONObject().put("en", JSONObject().put("value", label)))
        .put("descriptions", JSONObject().put("en", JSONObject().put("value", about)))
        .put("claims", JSONObject()
            .put("P31", JSONArray().put(JSONObject().put("mainsnak", JSONObject().put("datavalue", JSONObject().put("value", JSONObject().put("id", kind))))))
            .put("P577", JSONArray().put(JSONObject().put("mainsnak", JSONObject().put("datavalue", JSONObject().put("value", JSONObject().put("time", "+$year-05-01T00:00:00Z")))))))
        .apply { if (enwiki != null) put("sitelinks", JSONObject().put("enwiki", JSONObject().put("title", enwiki))) }

    @Test fun folderNamesAreRead() {
        assertEquals("Some Film" to 2019, OtherLookup.parseFolder("Some Film (2019)"))
        assertEquals("Some Film" to 2019, OtherLookup.parseFolder("Some.Film.2019.1080p"))
        assertEquals("Garden Show" to null, OtherLookup.parseFolder("Garden Show [German]"))
    }

    @Test fun seriesFromTvmazeAndFilmsFromWikidata() {
        val l = OtherLookup(tmp.newFile("other.json"), Sites(), pause = {})
        val g = l.lookUp("TV\\Garden Show", "Garden Show", "series")!!
        assertEquals(listOf("tvmaze", "501", "Garden Show", "About gardens."), listOf(g.source, g.id, g.title, g.description))
        assertEquals(2011, g.year)
        assertEquals("https://static.tvmaze.com/uploads/o/501.jpg", g.poster)
        val f = l.lookUp("Movies\\Some Film (2019)", "Some Film (2019)", "movie")!!
        assertEquals("Q901" to "https://upload.wikimedia.org/wikipedia/en/a/ab/Some_Film.jpg", f.id to f.poster)
        assertNull(l.lookUp("Movies\\Some Film", "Some Film", "movie")) // two films of that name, no year: none
        assertNull(l.lookUp("Movies\\Some Film (2005)", "Some Film (2005)", "movie")) // no year fits
        // 0.64.0: the reasons are kept
        assertTrue(l.why("Movies\\Some Film"), l.why("Movies\\Some Film").startsWith("2 films on Wikidata have this name"))
        assertEquals("the name fits, but not the year 2005 (Wikidata: 1971, 2019)", l.why("Movies\\Some Film (2005)"))
        // 0.64.1: punctuation in the name, and the start of a longer name with the same year
        assertEquals("Q904", l.lookUp("Movies\\Bionicle Mask of Light (2003)", "Bionicle Mask of Light (2003)", "movie")!!.id)
        assertEquals("Q905", l.lookUp("Movies\\The Drawn Together Movie (2010)", "The Drawn Together Movie (2010)", "movie")!!.id)
        assertNull(l.lookUp("Movies\\The Drawn Together Movie (2004)", "The Drawn Together Movie (2004)", "movie"))
        assertNull(l.lookUp("Movies\\Nope (2001)", "Nope (2001)", "movie"))
        assertTrue(l.why("Movies\\Nope (2001)"), l.why("Movies\\Nope (2001)").startsWith("no film on Wikidata is called exactly that"))
        assertEquals("Q902", l.lookUp("Movies\\Some Film (1971)", "Some Film (1971)", "movie")!!.id)
        assertEquals("", l.cached("Movies\\Some Film (1971)")!!.poster) // no article: no poster
        assertEquals("https://upload.wikimedia.org/wikipedia/en/c/cd/Other_Film_poster.jpg", l.lookUp("Movies\\Other Film (2001)", "Other Film (2001)", "movie")!!.poster)
        assertTrue(l.filmLine(), l.filmLine().contains("with a picture") && l.filmLine().contains("no Wikipedia article 3x"))
        l.save()
        val again = OtherLookup(File(tmp.root, "other.json"), Sites(), pause = {})
        assertEquals("501", again.cached("TV\\Garden Show")!!.id)
        assertFalse(again.isDue("TV\\Garden Show", "series"))
        assertTrue(again.isDue("TV\\Garden Show", "movie"))
    }

    @Test fun theShieldUsesPicturesInTheFoldersAndTheSites() {
        val drive = tmp.newFolder("1A2B-3C4D")
        fun put(path: String, data: ByteArray) = File(drive, path).apply { parentFile!!.mkdirs(); writeBytes(data) }
        put("NVIDIA_SHIELD/TV-Shows/Garden Show/Garden Show S01E01.mkv", byteArrayOf(1))
        put("NVIDIA_SHIELD/TV-Shows/Garden Show/Garden Show S01E01.jpg", jpeg) // Plex's episode picture
        put("NVIDIA_SHIELD/Movies/Some Film (2019)/Some Film (2019).mkv", byteArrayOf(1))
        put("NVIDIA_SHIELD/Movies/Home Made (2020)/Home Made (2020).mkv", byteArrayOf(1))
        put("NVIDIA_SHIELD/Movies/Plex Only (2001)/Plex Only (2001).mkv", byteArrayOf(1))
        val own = put("NVIDIA_SHIELD/Movies/Home Made (2020)/folder.jpg", jpeg + byteArrayOf(9, 9))
        val sync = File(drive, "NVIDIA_SHIELD/AniBox Sync").apply { mkdirs() }
        val share = JSONObject().put("id", Builder.shareId("SHIELD", "External USB drive-1a2b3c4d")).put("host", "SHIELD").put("share", "External USB drive-1a2b3c4d")
        val sites = Sites()
        val engine = HomeEngine(tmp.newFolder("app"), sites, pause = {})
        val base = File(drive, "NVIDIA_SHIELD")
        // 0.64.0: Plex knows the film the sites don't
        val plex = object : HomeEngine.PlexInfo {
            var folders: Set<String> = emptySet()
            override fun byFile(folders: Set<String>): Map<String, io.github.patschgoo.anibox.lists.PlexServer.Info> {
                this.folders = folders
                return mapOf("movies/plex only (2001)/plex only (2001).mkv" to
                    io.github.patschgoo.anibox.lists.PlexServer.Info("77", "Plex Only", 2001, "Found by Plex.", listOf("Drama"), "/library/metadata/77/thumb/1"))
            }
            override fun picture(thumb: String): ByteArray? = if (thumb == "/library/metadata/77/thumb/1") jpeg + byteArrayOf(7) else null
        }
        engine.run(listOf(LibraryPick(File(base, "TV-Shows").path, "TV-Shows", kind = "series"), LibraryPick(File(base, "Movies").path, "Movies", kind = "movies")),
            listOf(HomeEngine.Drive(drive, share)), sync, Builder.Device("SHIELD", "AniBox for Android", "0.63.0"), plex = plex)
        assertTrue(plex.folders.toString(), "movies" in plex.folders)
        val lib = JSONObject(File(sync, "library.json").readText())
        val a = lib.getJSONArray("shows")
        val s = (0 until a.length()).map { a.getJSONObject(it) }.associateBy { it.getString("id") }
        val garden = s.getValue("TV-Shows\\Garden Show")
        assertEquals("tvmaze:501", garden.getString("other"))
        assertEquals("About gardens.", garden.getString("description"))
        assertTrue(File(sync, "posters/" + garden.getString("poster")).isFile)
        val pic = garden.getJSONArray("episodes").getJSONObject(0).getString("picture")
        assertTrue(pic.startsWith("ep-") && File(sync, "posters/$pic").isFile)
        val film = s.getValue("Movies\\Some Film (2019)")
        assertEquals("Some Film", film.getString("title"))
        assertEquals("wikidata:Q901", film.getString("other"))
        assertTrue(File(sync, "posters/" + film.getString("poster")).isFile)
        val po = s.getValue("Movies\\Plex Only (2001)")
        assertEquals("plex:77", po.getString("other"))
        assertEquals("Found by Plex.", po.getString("description"))
        assertTrue(File(sync, "posters/" + po.getString("poster")).readBytes().contentEquals(jpeg + byteArrayOf(7)))
        // a picture in the folder wins and is copied as it is; the folder itself is never written
        val home = s.getValue("Movies\\Home Made (2020)")
        assertTrue(File(sync, "posters/" + home.getString("poster")).readBytes().contentEquals(own.readBytes()))
        assertEquals(setOf("Home Made (2020).mkv", "folder.jpg"), File(base, "Movies/Home Made (2020)").list()!!.toSet())
    }
}
