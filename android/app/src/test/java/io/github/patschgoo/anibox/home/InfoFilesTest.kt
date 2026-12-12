package io.github.patschgoo.anibox.home

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class InfoFilesTest {
    @get:Rule val tmp = TemporaryFolder()

    /** Made with app/anibox/nfo.py build_tvshow_nfo (AniBox on the PC). */
    private val pcFile = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<!-- written by AniBox -->\n<!-- AniBox checksum a7b2d527a755081c: once you edit this file, AniBox leaves it alone -->\n<tvshow>\n  <title>Star Pirates</title>\n  <thumb aspect=\"poster\">https://cdn.example/p.jpg</thumb>\n  <uniqueid type=\"mal\" default=\"true\">21</uniqueid>\n  <year>1999</year>\n</tvshow>\n"

    /** The same tree through Python's ElementTree + nfo._finish, with this device's first line. */
    private val pythonTree = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<!-- written by AniBox -->\n<!-- AniBox checksum 5f67ce8f66f9a596: once you edit this file, AniBox leaves it alone -->\n<!-- made by AniBox for Android -->\n<tvshow>\n  <title>A &amp; B &lt;c&gt; \"q\"</title>\n  <thumb aspect=\"po&quot;s&#10;ter\">x</thumb>\n  <plot>line1\nline2</plot>\n  <genre>Äction ✓</genre>\n</tvshow>\n"

    @Test fun writesTheSameBytesAsThePc() {
        val r = Nfo.El("tvshow")
        r.add("title", "A & B <c> \"q\"")
        r.add("thumb", "x", "aspect" to "po\"s\nter")
        r.add("plot", "line1\nline2")
        r.add("genre", "Äction ✓")
        assertEquals(pythonTree, r.xml())
    }

    @Test fun readsWhoAFileBelongsTo() {
        assertEquals("ours", Nfo.state(pcFile.toByteArray()))
        assertEquals("edited", Nfo.state(pcFile.replace("1999", "2000").toByteArray()))
        assertEquals("foreign", Nfo.state("<tvshow><title>Mine</title></tvshow>".toByteArray()))
        assertEquals("ours", Nfo.state(pythonTree.toByteArray()))
    }

    @Test fun sortTitleLikeThePc() {
        assertEquals("Oshi no Ko", Nfo.sortTitle("\"Oshi no Ko\""))
        assertEquals("hack//Sign", Nfo.sortTitle(".hack//Sign"))
        assertEquals("Plain", Nfo.sortTitle("Plain"))
    }

    private val star = NfoShow(id = "Anime/Star Pirates", title = "Star Pirates", malId = "21", malEpisodes = 3, type = "TV",
        plot = "Pirates in space.", picture = "https://cdn.example/p.jpg", year = 1999, genres = listOf("Action", "Action"))
    private val open = NfoRule(allowed = true, mayUpdate = true)

    private fun showFolder(vararg files: String): File {
        val f = tmp.newFolder("Anime", "Star Pirates")
        for (n in files) File(f, n).also { it.parentFile?.mkdirs() }.writeText("video")
        return f
    }

    private fun eps(folder: File, vararg files: String) = files.mapIndexed { i, n ->
        NfoEpisode(video = File(folder, n), file = n, number = (i + 1).toDouble())
    }

    @Test fun plansNewFilesAndWritesThem() {
        val f = showFolder("Star Pirates 01.mkv", "Star Pirates 02.mkv")
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 1, 2)
        val plan = InfoFiles.plan(listOf(NfoTarget(star, eps(f, "Star Pirates 01.mkv", "Star Pirates 02.mkv"), open) { jpeg }))
        assertEquals(mapOf(InfoFiles.NEW to 4), plan.counts)
        val undo = File(tmp.root, "undo.jsonl")
        val r = InfoFiles.write(plan, undo)
        assertEquals(4, r.created)
        val show = File(f, "tvshow.nfo").readText()
        assertTrue(show.contains("<uniqueid type=\"mal\" default=\"true\">21</uniqueid>"))
        assertEquals(1, Regex("<genre>").findAll(show).count())
        assertTrue(File(f, "Star Pirates 02.nfo").readText().contains("<episode>2</episode>"))
        assertTrue(File(f, "poster.jpg").isFile)
        // nothing changed: the same plan again only finds the same files
        val again = InfoFiles.plan(listOf(NfoTarget(star, eps(f, "Star Pirates 01.mkv", "Star Pirates 02.mkv"), open) { jpeg }))
        assertEquals(mapOf(InfoFiles.SAME to 3), again.counts)
        assertTrue(InfoFiles.canUndo(undo))
        val u = InfoFiles.undo(undo)
        assertEquals(4, u.removed)
        assertFalse(File(f, "tvshow.nfo").exists())
        assertFalse(File(f, "poster.jpg").exists())
        assertTrue(File(f, "Star Pirates 01.mkv").isFile)
        assertFalse(InfoFiles.canUndo(undo))
    }

    @Test fun neverTouchesYourFilesOrThePcsOrEditedOnes() {
        val f = showFolder("Star Pirates 01.mkv", "Star Pirates 02.mkv", "Star Pirates 03.mkv")
        File(f, "tvshow.nfo").writeText(pcFile)
        File(f, "Star Pirates 01.nfo").writeText("<episodedetails>mine</episodedetails>")
        val ours = InfoFiles.episodeXml(star, 1, 2, NfoEpisode(File(f, "x.mkv"), "x.mkv"), false)
        File(f, "Star Pirates 02.nfo").writeText(ours.replace("Episode 2", "My title"))
        File(f, "folder.jpg").writeText("picture")
        val plan = InfoFiles.plan(listOf(NfoTarget(star, eps(f, "Star Pirates 01.mkv", "Star Pirates 02.mkv", "Star Pirates 03.mkv"), open) { ByteArray(0) }))
        val by = plan.items.associate { it.path.name to it.action }
        assertEquals(InfoFiles.KEEP, by["tvshow.nfo"])
        assertEquals(InfoFiles.FOREIGN, by["Star Pirates 01.nfo"])
        assertEquals(InfoFiles.EDITED, by["Star Pirates 02.nfo"])
        assertEquals(InfoFiles.NEW, by["Star Pirates 03.nfo"])
        assertFalse(by.containsKey("poster.jpg"))
    }

    @Test fun updatesOnlyItsOwnFilesAndUndoPutsThemBack() {
        val f = showFolder("Star Pirates 01.mkv")
        val one = star.copy(malEpisodes = 12)
        val undo = File(tmp.root, "undo.jsonl")
        InfoFiles.write(InfoFiles.plan(listOf(NfoTarget(one, eps(f, "Star Pirates 01.mkv"), open))), undo)
        val before = File(f, "tvshow.nfo").readText()
        val changed = one.copy(plot = "A new description.")
        val semi = InfoFiles.plan(listOf(NfoTarget(changed, eps(f, "Star Pirates 01.mkv"), NfoRule(true, mayUpdate = false))))
        assertEquals(InfoFiles.KEEP, semi.items.first { it.path.name == "tvshow.nfo" }.action)
        val plan = InfoFiles.plan(listOf(NfoTarget(changed, eps(f, "Star Pirates 01.mkv"), open)))
        assertEquals(InfoFiles.UPDATE, plan.items.first { it.path.name == "tvshow.nfo" }.action)
        assertEquals(1, InfoFiles.write(plan, undo).updated)
        assertTrue(File(f, "tvshow.nfo").readText().contains("A new description."))
        val u = InfoFiles.undo(undo)
        assertEquals(1, u.restored)
        assertEquals(before, File(f, "tvshow.nfo").readText())
        // the first write is still there and can be taken back on its own
        assertEquals(2, InfoFiles.lastWrite(undo))
        assertEquals(2, InfoFiles.undo(undo).removed)
        assertFalse(File(f, "tvshow.nfo").exists())
        assertEquals(0, InfoFiles.lastWrite(undo))
    }

    @Test fun locksAskFirstAndNumbersThatDontFit() {
        val f = showFolder("Star Pirates 01.mkv", "Star Pirates 02.mkv", "Star Pirates 03.mkv", "Star Pirates 04.mkv")
        val list = eps(f, "Star Pirates 01.mkv", "Star Pirates 02.mkv", "Star Pirates 03.mkv", "Star Pirates 04.mkv").toMutableList()
        list[1] = list[1].copy(locked = true)
        val plan = InfoFiles.plan(listOf(NfoTarget(star, list, open)))
        val by = plan.items.associate { it.path.name to it.action }
        assertEquals(InfoFiles.LOCKED, by["Star Pirates 02.nfo"])
        assertEquals(InfoFiles.UNSURE, by["Star Pirates 04.nfo"])
        assertEquals(InfoFiles.NEW, by["Star Pirates 01.nfo"])
        val ask = InfoFiles.plan(listOf(NfoTarget(star, list, open.copy(ask = true))))
        assertTrue(ask.toWrite.isEmpty())
        assertTrue(ask.items.any { it.action == InfoFiles.ASK })
        val locked = InfoFiles.plan(listOf(NfoTarget(star, list, NfoRule(false, false, reason = "locked"))))
        assertTrue(locked.toWrite.isEmpty())
        val unmatched = InfoFiles.plan(listOf(NfoTarget(star.copy(malId = null), list, open)))
        assertEquals(listOf(InfoFiles.UNMATCHED), unmatched.items.map { it.action })
    }

    @Test fun theSameNumberInEveryFileIsNoEpisodeNumber() {
        val f = showFolder("a.mkv", "b.mkv", "c.mkv")
        val list = listOf("a.mkv", "b.mkv", "c.mkv").map { NfoEpisode(File(f, it), it, number = 7.0) }
        assertEquals(listOf(null, null, null), InfoFiles.numbering(star, list))
        val film = star.copy(type = "MOVIE", malEpisodes = 1)
        assertEquals(listOf(1 to 1), InfoFiles.numbering(film, listOf(NfoEpisode(File(f, "a.mkv"), "a.mkv"))))
    }

    @Test fun aFilmGetsItsOwnMovieFile() {
        val f = showFolder("Star Pirates The Movie.mkv")
        val film = star.copy(type = "MOVIE", malEpisodes = 1, movie = true)
        val plan = InfoFiles.plan(listOf(NfoTarget(film, listOf(NfoEpisode(File(f, "Star Pirates The Movie.mkv"), "Star Pirates The Movie.mkv")), open)))
        assertEquals(listOf("Star Pirates The Movie.nfo"), plan.toWrite.map { it.path.name })
        assertTrue(String(plan.toWrite[0].content!!).contains("<movie>"))
    }

    @Test fun aFileThatAppearsAfterThePreviewIsLeftAlone() {
        val f = showFolder("Star Pirates 01.mkv")
        val plan = InfoFiles.plan(listOf(NfoTarget(star, eps(f, "Star Pirates 01.mkv"), open)))
        File(f, "tvshow.nfo").writeText("mine")
        val r = InfoFiles.write(plan, File(tmp.root, "undo.jsonl"))
        assertEquals(1, r.aborted)
        assertEquals("mine", File(f, "tvshow.nfo").readText())
        assertTrue(f.list()!!.none { it.endsWith(".anibox-tmp") })
    }

    // -- shared cases with the PC (app/tests/shared/nfo.json; review ARC-007) -------------------------------------

    private fun sharedNfo(): JSONObject {
        val f = listOf("../../app/tests/shared/nfo.json", "../app/tests/shared/nfo.json", "app/tests/shared/nfo.json").map(::File).first { it.exists() }
        return JSONObject(f.readText())
    }

    private fun el(o: JSONObject): Nfo.El {
        val a = o.optJSONArray("attrs")
        val attrs = if (a == null) emptyList() else (0 until a.length()).map { a.getJSONArray(it).let { p -> p.getString(0) to p.getString(1) } }
        val e = Nfo.El(o.getString("tag"), if (o.has("text")) o.getString("text") else null, attrs)
        o.optJSONArray("children")?.let { c -> for (i in 0 until c.length()) e.children += el(c.getJSONObject(i)) }
        return e
    }

    @Test fun sharedDocumentsAreTheSameBytes() {
        val data = sharedNfo()
        assertEquals(data.getString("device_line"), Nfo.DEVICE_LINE)
        val docs = data.getJSONArray("documents")
        for (i in 0 until docs.length()) {
            val c = docs.getJSONObject(i)
            val root = el(c.getJSONObject("tree"))
            val got = if (c.getBoolean("device_line")) root.xml() else Nfo.finish(StringBuilder().also { root.write(it, 0) }.toString())
            assertEquals(c.getString("name"), c.getString("expect"), got)
        }
    }

    @Test fun sharedOwnerStates() {
        val states = sharedNfo().getJSONArray("states")
        for (i in 0 until states.length()) {
            val c = states.getJSONObject(i)
            assertEquals(c.getString("name"), c.getString("expect"), Nfo.state(c.getString("text").toByteArray(Charsets.UTF_8)))
        }
    }

    @Test fun sharedTextsAndSortTitles() {
        val data = sharedNfo()
        val texts = data.getJSONArray("texts")
        for (i in 0 until texts.length()) texts.getJSONObject(i).let { assertEquals(it.getString("in"), it.getString("out"), Nfo.text(it.getString("in"))) }
        val sorts = data.getJSONArray("sort_titles")
        for (i in 0 until sorts.length()) sorts.getJSONObject(i).let { assertEquals(it.getString("in"), it.getString("out"), Nfo.sortTitle(it.getString("in"))) }
    }
}
