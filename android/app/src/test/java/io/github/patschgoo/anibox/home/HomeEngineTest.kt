package io.github.patschgoo.anibox.home

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** The Shield's own library run, with a made-up drive, made-up shows and fake sites. */
class HomeEngineTest {
    @get:Rule val tmp = TemporaryFolder()

    private val aod = JSONObject().put("data", JSONArray()
        .put(entry(9001, "Star Pirates", "TV", 3, 2019, listOf("Hoshi no Kaizoku")))
        .put(entry(9002, "Star Pirates Film: Strong Wind", "MOVIE", 1, 2009, emptyList()))
        .put(entry(9003, "Moon Cat Diaries", "TV", 12, 2021, listOf("Tsuki Neko Nikki")))
        .put(JSONObject().put("sources", JSONArray().put("https://anidb.net/anime/1")).put("title", "No MAL entry")))
        .toString()

    private fun entry(id: Int, title: String, type: String, eps: Int, year: Int, syn: List<String>) = JSONObject()
        .put("sources", JSONArray().put("https://myanimelist.net/anime/$id"))
        .put("title", title).put("type", type).put("episodes", eps)
        .put("animeSeason", JSONObject().put("season", "SPRING").put("year", year))
        .put("picture", "https://cdn.example.invalid/images/anime/$id.jpg")
        .put("synonyms", JSONArray(syn)).put("relatedAnime", JSONArray())
        .put("duration", JSONObject().put("value", 1440).put("unit", "SECONDS"))

    private inner class FakeHttp : HomeEngine.Http {
        val asked = ArrayList<String>()
        var anilistDown = false
        override fun get(url: String, accept: String): String {
            asked += url
            return when {
                url.contains("wikidata") -> JSONObject().put("results", JSONObject().put("bindings", JSONArray()
                    .put(JSONObject().put("mal", JSONObject().put("value", "9003")).put("de", JSONObject().put("value", "Mondkatzen-Tagebuch"))))).toString()
                url.contains("/mappings") -> JSONObject().put("data", JSONArray()).put("included", JSONArray().put(JSONObject().put("type", "anime").put("id", "77"))).toString()
                url.contains("/anime/77/episodes") -> JSONObject().put("data", JSONArray()
                    .put(JSONObject().put("attributes", JSONObject().put("number", 1).put("canonicalTitle", "The Wide Sea")))
                    .put(JSONObject().put("attributes", JSONObject().put("number", 2).put("canonicalTitle", "Episode 2"))))
                    .put("links", JSONObject()).toString()
                else -> throw IOException("not here: $url")
            }
        }
        override fun post(url: String, body: String): String {
            asked += url
            if (anilistDown) throw IOException("down")
            val ids = JSONObject(body).getJSONObject("variables").getJSONArray("ids")
            val media = JSONArray()
            for (i in 0 until ids.length()) {
                val id = ids.getInt(i)
                media.put(JSONObject().put("id", id + 100000).put("idMal", id)
                    .put("title", JSONObject().put("english", if (id == 9001) "Star Pirates EN" else JSONObject.NULL).put("native", "ネイティブ$id"))
                    .put("description", "Line one<br>Line <i>two</i> &amp; more").put("genres", JSONArray().put("Adventure"))
                    .put("bannerImage", "https://img.example.invalid/banner/$id.jpg")
                    .put("studios", JSONObject().put("nodes", JSONArray().put(JSONObject().put("name", "Studio Made-Up")))))
            }
            return JSONObject().put("data", JSONObject().put("Page", JSONObject().put("pageInfo", JSONObject().put("hasNextPage", false)).put("media", media))).toString()
        }
        override fun bytes(url: String, limit: Int): ByteArray? = ("poster of $url").toByteArray()
        override fun download(url: String, to: File) { to.writeText(aod) }
    }

    private fun touch(root: File, path: String) = File(root, path).apply { parentFile!!.mkdirs(); writeText("x") }

    private val device = Builder.Device("SHIELD", "AniBox for Android", "0.9.0")

    private fun setup(): Triple<File, File, HomeEngine.Drive> {
        val drive = tmp.newFolder("1A2B-3C4D")
        listOf(
            "NVIDIA_SHIELD/Anime/Star Pirates/Star Pirates 01.mkv",
            "NVIDIA_SHIELD/Anime/Star Pirates/Star Pirates 02.mkv",
            "NVIDIA_SHIELD/Anime/Moon Cat Diaries/Season 01/Moon Cat Diaries 01.mkv",
            "NVIDIA_SHIELD/Anime/Moon Cat Diaries/Extras/Trailer.mkv",
            "NVIDIA_SHIELD/Anime/Unknown Thing/Unknown Thing 01.mp4",
            "NVIDIA_SHIELD/Anime/Star Pirates/notes.txt",
            "NVIDIA_SHIELD/TV-Shows/Garden Show/Garden Show S01E01.mkv",
        ).forEach { touch(drive, it) }
        val sync = File(drive, "NVIDIA_SHIELD/AniBox Sync").apply { mkdirs() }
        val share = JSONObject().put("id", Builder.shareId("SHIELD", "External USB drive-1a2b3c4d")).put("host", "SHIELD")
            .put("share", "External USB drive-1a2b3c4d").put("address", "192.0.2.10")
        return Triple(drive, sync, HomeEngine.Drive(drive, share))
    }

    private fun shows(lib: JSONObject): Map<String, JSONObject> {
        val a = lib.getJSONArray("shows")
        return (0 until a.length()).map { a.getJSONObject(it) }.associateBy { it.getString("id") }
    }

    @Test fun run_reports_percent_steps_and_keeps_timings() {
        // 0.57.0: one percent over the whole run that never goes back; the second run knows how many files to expect
        val (drive, sync, d) = setup()
        val dir = tmp.newFolder("app")
        val engine = HomeEngine(dir, FakeHttp())
        val base = File(drive, "NVIDIA_SHIELD")
        val picks = listOf(LibraryPick(File(base, "Anime").path, "Anime"))
        val seen = ArrayList<HomeEngine.Progress>()
        engine.run(picks, listOf(d), sync, device) { seen += it }
        assertEquals(HomeEngine.PHASE_DOWNLOAD, seen.first().phase)
        assertEquals(8, seen.first().steps) // download, lists, read, AniList, Kitsu, series/films (0.63.0), posters, write
        assertEquals(HomeEngine.PHASE_WRITE, seen.last().phase)
        val known = seen.mapNotNull { it.percent }
        assertTrue(known.isNotEmpty())
        assertEquals(known, known.sorted())
        assertNull(seen.first { it.phase == HomeEngine.PHASE_READ }.percent) // first run: no file count yet
        val timing = LoadProgress.load(File(dir, HomeEngine.TIMING_FILE))
        assertEquals(5, timing.files)
        assertTrue(timing.steps.keys.containsAll(listOf("download", "lists", "read", "write")))
        seen.clear()
        engine.run(picks, listOf(d), sync, device) { seen += it }
        assertEquals(7, seen.first().steps) // the lists are fresh now: no download
        val read = seen.first { it.phase == HomeEngine.PHASE_READ }
        assertNotNull(read.percent)
        assertTrue(read.about)
    }

    @Test fun builds_a_library_without_a_pc() {
        val (drive, sync, d) = setup()
        val http = FakeHttp()
        val engine = HomeEngine(tmp.newFolder("app"), http)
        val base = File(drive, "NVIDIA_SHIELD")
        assertEquals(base.canonicalPath, engine.base(drive).canonicalPath)
        assertEquals(listOf("Anime", "TV-Shows"), engine.candidates(listOf(drive)).map { it.name })
        val picks = listOf(LibraryPick(File(base, "Anime").path, "Anime"), LibraryPick(File(base, "TV-Shows").path, "TV-Shows", lang = "original"))
        val out = engine.run(picks, listOf(d), sync, device)
        assertTrue(out.written)
        assertEquals(emptyList<String>(), out.unread)
        val lib = JSONObject(File(sync, "library.json").readText())
        assertEquals(1, lib.getInt("format"))
        val s = shows(lib)
        assertEquals(setOf("Anime\\Star Pirates", "Anime\\Moon Cat Diaries", "Anime\\Unknown Thing", "TV-Shows\\Garden Show"), s.keys)
        val sp = s.getValue("Anime\\Star Pirates")
        assertEquals("9001", sp.getString("mal_id"))
        assertEquals("Star Pirates", sp.getString("title"))
        assertEquals("anime", sp.getString("kind"))
        assertEquals("tv", sp.getString("atype"))
        assertEquals("Line one\nLine two & more", sp.getString("description"))
        assertEquals("Studio Made-Up", sp.getString("studio"))
        assertEquals("semi", sp.getString("lock")) // certain match
        assertTrue(sp.getString("poster").startsWith("sh-"))
        assertTrue(File(sync, "posters/" + sp.getString("poster")).isFile)
        val ep = sp.getJSONArray("episodes").getJSONObject(0)
        assertEquals("Anime\\Star Pirates\\Star Pirates 01.mkv", ep.getString("key"))
        assertEquals("NVIDIA_SHIELD/Anime/Star Pirates/Star Pirates 01.mkv", ep.getString("path"))
        assertEquals(d.share.getString("id"), ep.getString("share"))
        assertEquals("The Wide Sea", ep.getString("title"))
        assertEquals("", sp.getJSONArray("episodes").getJSONObject(1).getString("title")) // "Episode 2" is a placeholder
        val mc = s.getValue("Anime\\Moon Cat Diaries")
        assertEquals(1, mc.getJSONArray("episodes").length()) // the trailer in Extras is left out
        val xs = mc.getJSONArray("extras") // 0.38.0: kept apart as the show's extras
        assertEquals("trailer", xs.getJSONObject(0).getString("kind"))
        assertEquals("Extras/Trailer.mkv", xs.getJSONObject(0).getString("file"))
        assertEquals("Season 1 · Episode 1", mc.getJSONArray("episodes").getJSONObject(0).getString("label"))
        assertTrue(s.getValue("Anime\\Unknown Thing").isNull("mal_id"))
        val garden = s.getValue("TV-Shows\\Garden Show")
        assertEquals("series", garden.getString("kind"))
        assertTrue(garden.isNull("mal_id"))
        assertEquals(d.share.getString("id"), lib.getJSONArray("shares").getJSONObject(0).getString("id"))
        // the anime sites only got MyAnimeList numbers, never a folder name; a series' title goes only to TVmaze (0.63.0)
        assertFalse(http.asked.any { it.contains("Pirates") })
        assertTrue(http.asked.filter { it.contains("Garden") }.all { it.startsWith(OtherLookup.TVMAZE) })

        // nothing changed: nothing is written again
        assertFalse(engine.run(picks, listOf(d), sync, device).written)
    }

    @Test fun every_video_folder_can_be_its_own_show() {
        val (drive, sync, d) = setup()
        listOf(
            "NVIDIA_SHIELD/Collections/Moon Cat Box/Moon Cat Diaries/Moon Cat Diaries 01.mkv",
            "NVIDIA_SHIELD/Collections/Moon Cat Box/Moon Cat Diaries/Season 02/Moon Cat Diaries 01.mkv",
            "NVIDIA_SHIELD/Collections/Moon Cat Box/Moon Cat Special/Moon Cat Special 01.mkv",
            "NVIDIA_SHIELD/Collections/Moon Cat Box/Extras/Trailer.mkv",
        ).forEach { touch(drive, it) }
        val engine = HomeEngine(tmp.newFolder("app"), FakeHttp())
        val folder = File(drive, "NVIDIA_SHIELD/Collections").path
        engine.run(listOf(LibraryPick(folder, "Collections")), listOf(d), sync, device)
        var lib = JSONObject(File(sync, "library.json").readText())
        assertEquals(setOf("Collections\\Moon Cat Box"), shows(lib).keys) // one show per folder: subfolders belong to it
        assertFalse(lib.getJSONArray("libraries").getJSONObject(0).has("shows"))
        engine.run(listOf(LibraryPick(folder, "Collections", shows = "all")), listOf(d), sync, device)
        lib = JSONObject(File(sync, "library.json").readText())
        val s = shows(lib)
        assertTrue(s.keys.containsAll(setOf("Collections\\Moon Cat Diaries", "Collections\\Moon Cat Special")))
        assertEquals(2, s.getValue("Collections\\Moon Cat Diaries").getJSONArray("episodes").length()) // the season folder stays with it
        assertFalse(s.keys.any { it.contains("Extras") || it.contains("Trailer") })
        assertEquals("all", lib.getJSONArray("libraries").getJSONObject(0).getString("shows"))
    }

    @Test fun keeps_what_the_pc_wrote_and_adds_what_is_new() {
        val (drive, sync, d) = setup()
        val base = File(drive, "NVIDIA_SHIELD")
        val sid = d.share.getString("id")
        val pc = JSONObject().put("format", 1).put("pc", "DESKTOP-PC")
            .put("libraries", JSONArray().put(JSONObject().put("name", "Anime").put("kind", "anime")).put(JSONObject().put("name", "PC only").put("kind", "series")))
            .put("shares", JSONArray().put(d.share))
            .put("prefs", JSONObject().put("audioLangs", JSONArray().put("jpn")).put("subLangs", JSONArray()).put("subs", "auto"))
            .put("shows", JSONArray()
                .put(JSONObject().put("id", "Anime\\Star Pirates").put("library", "Anime").put("folder", "Star Pirates").put("title", "Matched by hand on the PC")
                    .put("mal_id", "9002").put("poster", "pc-poster.jpg").put("episodes", JSONArray()
                        .put(JSONObject().put("key", "Anime\\Star Pirates\\Star Pirates 01.mkv").put("file", "Star Pirates 01.mkv").put("title", "PC title").put("duration", 1420).put("share", sid).put("path", "NVIDIA_SHIELD/Anime/Star Pirates/Star Pirates 01.mkv"))
                        .put(JSONObject().put("key", "Anime\\Star Pirates\\Star Pirates 03.mkv").put("file", "Star Pirates 03.mkv").put("share", sid).put("path", "NVIDIA_SHIELD/Anime/Star Pirates/Star Pirates 03.mkv"))))
                .put(JSONObject().put("id", "Anime\\Gone Show").put("library", "Anime").put("folder", "Gone Show").put("episodes", JSONArray()
                    .put(JSONObject().put("key", "Anime\\Gone Show\\a.mkv").put("share", sid).put("path", "NVIDIA_SHIELD/Anime/Gone Show/a.mkv"))))
                .put(JSONObject().put("id", "PC only\\Home Video").put("library", "PC only").put("folder", "Home Video").put("episodes", JSONArray()
                    .put(JSONObject().put("key", "PC only\\Home Video\\a.mkv").put("local", true)))))
        File(sync, "library.json").writeText(pc.toString())
        val engine = HomeEngine(tmp.newFolder("app"), FakeHttp())
        val out = engine.run(listOf(LibraryPick(File(base, "Anime").path, "Anime")), listOf(d), sync, device)
        val lib = JSONObject(File(sync, "library.json").readText())
        val s = shows(lib)
        val sp = s.getValue("Anime\\Star Pirates")
        assertEquals("Matched by hand on the PC", sp.getString("title"))
        assertEquals("9002", sp.getString("mal_id"))
        assertEquals("pc-poster.jpg", sp.getString("poster"))
        assertFalse(sp.has("by"))
        val eps = sp.getJSONArray("episodes")
        assertEquals(2, eps.length()) // 01 kept with the PC's title and length, 02 is new, 03 is gone from the drive
        assertEquals("PC title", eps.getJSONObject(0).getString("title"))
        assertEquals(1420, eps.getJSONObject(0).getInt("duration"))
        assertEquals("Anime\\Star Pirates\\Star Pirates 02.mkv", eps.getJSONObject(1).getString("key"))
        assertNull(s["Anime\\Gone Show"])
        assertNotNull(s["PC only\\Home Video"]) // on the PC's own drive: not this device's business
        assertTrue(s.getValue("Anime\\Moon Cat Diaries").getString("by") == Builder.BY)
        assertEquals("DESKTOP-PC", lib.getString("pc"))
        assertEquals("jpn", lib.getJSONObject("prefs").getJSONArray("audioLangs").getString(0))
        assertEquals(listOf("Anime", "PC only"), (0 until lib.getJSONArray("libraries").length()).map { lib.getJSONArray("libraries").getJSONObject(it).getString("name") })
        assertEquals(2, out.newShows) // Moon Cat Diaries, Unknown Thing
    }

    @Test fun pc_shows_of_a_library_not_picked_here_stay() {
        val (drive, sync, d) = setup()
        val base = File(drive, "NVIDIA_SHIELD")
        val sid = d.share.getString("id")
        val pc = JSONObject().put("format", 1).put("pc", "DESKTOP-PC")
            .put("libraries", JSONArray().put(JSONObject().put("name", "TV-Shows").put("kind", "series")))
            .put("shares", JSONArray().put(d.share))
            .put("shows", JSONArray()
                .put(JSONObject().put("id", "TV-Shows\\Garden Show").put("library", "TV-Shows").put("folder", "Garden Show").put("title", "From the PC")
                    .put("episodes", JSONArray().put(JSONObject().put("key", "TV-Shows\\Garden Show\\Garden Show S01E01.mkv").put("share", sid)
                        .put("path", "NVIDIA_SHIELD/TV-Shows/Garden Show/Garden Show S01E01.mkv")))))
        File(sync, "library.json").writeText(pc.toString())
        val engine = HomeEngine(tmp.newFolder("app"), FakeHttp())
        engine.run(listOf(LibraryPick(File(base, "Anime").path, "Anime")), listOf(d), sync, device)
        val s = shows(JSONObject(File(sync, "library.json").readText()))
        assertEquals("From the PC", s.getValue("TV-Shows\\Garden Show").getString("title")) // only Anime was read here
        assertNotNull(s["Anime\\Star Pirates"])
    }

    /** 0.64.4: a phone with one library of its own keeps the shows the Shield built from the Shield's drives. */
    @Test fun another_devices_own_shows_stay() {
        val (drive, sync, d) = setup()
        val base = File(drive, "NVIDIA_SHIELD")
        val shieldShare = JSONObject().put("id", "s-shield").put("host", "SHIELD-2").put("share", "External USB drive-9f9f9f9f")
        val prev = JSONObject().put("format", 1).put("home", JSONObject().put("device", "SHIELD-2"))
            .put("libraries", JSONArray().put(JSONObject().put("name", "Films").put("kind", "movies")))
            .put("shares", JSONArray().put(shieldShare))
            .put("shows", JSONArray().put(JSONObject().put("id", "Films\\Big Film").put("library", "Films").put("by", Builder.BY)
                .put("folder", "Big Film").put("episodes", JSONArray().put(JSONObject().put("key", "Films\\Big Film\\a.mkv").put("share", "s-shield")))))
        File(sync, "library.json").writeText(prev.toString())
        val engine = HomeEngine(tmp.newFolder("app"), FakeHttp())
        engine.run(listOf(LibraryPick(File(base, "Anime").path, "Anime")), listOf(d), sync, device)
        val s = shows(JSONObject(File(sync, "library.json").readText()))
        assertNotNull(s["Films\\Big Film"])
        assertNotNull(s["Anime\\Star Pirates"])
    }

    @Test fun a_library_that_reads_empty_keeps_its_shows() {
        val (drive, sync, d) = setup()
        val base = File(drive, "NVIDIA_SHIELD")
        val engine = HomeEngine(tmp.newFolder("app"), FakeHttp())
        val picks = listOf(LibraryPick(File(base, "Anime").path, "Anime"))
        engine.run(picks, listOf(d), sync, device)
        // the drive "sleeps": the folder lists empty
        File(base, "Anime").deleteRecursively()
        File(base, "Anime").mkdirs()
        val out = engine.run(picks, listOf(d), sync, device)
        assertEquals(listOf("Anime"), out.unread)
        assertEquals(3, shows(JSONObject(File(sync, "library.json").readText())).size)
    }

    @Test fun german_titles_and_no_internet() {
        val (drive, sync, d) = setup()
        val base = File(drive, "NVIDIA_SHIELD")
        val http = FakeHttp().apply { anilistDown = true }
        val engine = HomeEngine(tmp.newFolder("app"), http)
        val out = engine.run(listOf(LibraryPick(File(base, "Anime").path, "Anime", lang = "german")), listOf(d), sync, device)
        val s = shows(JSONObject(File(sync, "library.json").readText()))
        assertEquals("Mondkatzen-Tagebuch", s.getValue("Anime\\Moon Cat Diaries").getString("title"))
        assertEquals("Star Pirates", s.getValue("Anime\\Star Pirates").getString("title")) // no German name: MyAnimeList's
        assertEquals("", s.getValue("Anime\\Star Pirates").getString("description"))
        assertTrue(out.notes.any { it.contains("AniList") })
    }

    @Test fun the_lists_survive_a_failed_download() {
        val dir = tmp.newFolder("app")
        var fail = false
        val http = object : HomeEngine.Http by FakeHttp() {
            override fun download(url: String, to: File) { if (fail) throw IOException("offline") else to.writeText(aod) }
        }
        var now = 1_000_000_000_000L
        val engine = HomeEngine(dir, http) { now }
        assertEquals(3, engine.titles(false) {}.size)
        fail = true
        now += Titles.MAX_AGE_MS * 2
        File(dir, "titles.tsv").setLastModified(1_000_000_000_000L)
        assertEquals(3, engine.titles(false) {}.size)
    }
}
