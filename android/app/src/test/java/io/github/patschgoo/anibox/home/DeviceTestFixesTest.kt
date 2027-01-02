package io.github.patschgoo.anibox.home

import io.github.patschgoo.anibox.debug.DebugReport
import io.github.patschgoo.anibox.sync.LibraryParser
import io.github.patschgoo.anibox.sync.LibraryResult
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** 0.60.1: the user's Shield device test (5 Dec 2026): 0 shows without "All files access", the Home line, the folders. */
class DeviceTestFixesTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun anyVideoNeedsAVideoFileNotJustFolders() {
        val drive = tmp.newFolder("drive")
        File(drive, "NVIDIA_SHIELD/Anime/Star Pirates").mkdirs()
        File(drive, "NVIDIA_SHIELD/Anime/Star Pirates/notes.txt").writeText("x")
        // folders only (what Android shows without the access): nothing to scan
        assertFalse(HomeEngine.anyVideo(listOf(drive)))
        File(drive, "NVIDIA_SHIELD/Anime/Star Pirates/Star Pirates 01.mkv").writeText("x")
        assertTrue(HomeEngine.anyVideo(listOf(drive)))
        // a video only inside a system folder doesn't count
        val other = tmp.newFolder("other")
        File(other, "\$RECYCLE.BIN").mkdirs()
        File(other, "\$RECYCLE.BIN/old.mkv").writeText("x")
        assertFalse(HomeEngine.anyVideo(listOf(other)))
        assertFalse(HomeEngine.anyVideo(listOf(File(tmp.root, "missing"))))
    }

    @Test fun androidFolderIsNoLibraryCandidate() {
        val card = tmp.newFolder("card")
        for (n in listOf("Android", "Aniyomi", "Documents", "Handy Videos")) File(card, n).mkdirs()
        val engine = HomeEngine(tmp.newFolder("app"))
        assertEquals(listOf("Aniyomi", "Documents", "Handy Videos"), engine.candidates(listOf(card)).map { it.name })
    }

    @Test fun homeLineNamesTheDeviceThatWroteTheLibrary() {
        fun madeOn(o: JSONObject) = ((LibraryParser.parse(o.toString()) as LibraryResult.Ok).library).madeOn
        val base = { JSONObject().put("format", 1).put("generated", 1.0).put("pc", "DESKTOP-TEST").put("shows", org.json.JSONArray()) }
        assertEquals("DESKTOP-TEST", madeOn(base().put("app", "AniBox")))
        assertEquals("SHIELD", madeOn(base().put("app", "AniBox for Android").put("home", JSONObject().put("device", "SHIELD"))))
        assertEquals("DESKTOP-TEST", madeOn(base().put("app", "AniBox for Android")))
    }

    @Test fun phonePageEscapesTheReport() {
        val page = DebugReport.phonePage("a <b> & \"c\"")
        assertTrue(page.contains("a &lt;b&gt; &amp; &quot;c&quot;"))
        assertFalse(page.contains("<b>"))
        assertTrue(page.contains("Copy all"))
        assertFalse(page.contains("Save as file"))
        val withFile = DebugReport.phonePage("x", "T", "/k/file", "t.txt")
        assertTrue(withFile.contains("href=\"/k/file\" download=\"t.txt\""))
    }

    /** 0.67.1: Save as file is a real file from the TV's page (a blob link did nothing on the user's phone). */
    @Test fun phonePageServesTheFile() {
        val server = io.github.patschgoo.anibox.lists.SignInServer { _ -> "page" }
        server.file = "r.txt" to "hello ä"
        val port = server.start()
        try {
            val c = java.net.URL("http://127.0.0.1:$port/${server.key}/file").openConnection() as java.net.HttpURLConnection
            assertEquals(200, c.responseCode)
            assertTrue(c.getHeaderField("Content-Disposition").contains("attachment; filename=\"r.txt\""))
            assertEquals("hello ä", c.inputStream.readBytes().toString(Charsets.UTF_8))
            val wrong = java.net.URL("http://127.0.0.1:$port/nope/file").openConnection() as java.net.HttpURLConnection
            assertEquals(404, wrong.responseCode)
        } finally {
            server.stop()
        }
    }
}
