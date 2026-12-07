package io.github.patschgoo.anibox.debug

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Reset to clean install (0.45.0): a folder is emptied, the folder itself stays, downloads stay when asked. */
class CleanResetTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun emptiesTheFolderButKeepsWhatIsSpared() {
        val dir = tmp.newFolder("files")
        File(dir, "home").mkdirs(); File(dir, "home/library.json").writeText("{}")
        File(dir, "signin.json").writeText("x")
        File(dir, "downloads/abc").mkdirs(); File(dir, "downloads/abc/.done").writeText("")
        CleanReset.clear(dir) { it.name == "downloads" }
        assertEquals(listOf("downloads"), dir.list()!!.toList())
        assertTrue(File(dir, "downloads/abc/.done").isFile)
        CleanReset.clear(dir)
        assertEquals(0, dir.list()!!.size)
        assertTrue(dir.isDirectory)
        CleanReset.clear(null) // no external storage: nothing happens
    }

    /** 0.53.0: the install marker tells a real install (or one from before 0.53.0) from data that came back. */
    @Test fun restoredDataIsToldFromAnExistingInstall() {
        val data = tmp.newFolder("data")
        val files = File(data, "files").apply { mkdirs() }
        val ext = tmp.newFolder("ext")
        val prefs = File(data, "shared_prefs").apply { mkdirs() }
        val marker = File(data, "no_backup/${CleanReset.INSTALLED}")
        fun kind() = CleanReset.startKind(data, files, listOf(ext), marker)

        assertEquals(CleanReset.Start.FRESH, kind()) // a new install: nothing there
        File(files, "profileinstaller_profileWrittenFor_lastUpdateTime.dat").writeText("x")
        assertEquals(CleanReset.Start.FRESH, kind()) // Android's own file doesn't count

        File(ext, "AniBox Sync").mkdirs()
        assertEquals(CleanReset.Start.RESTORED, kind()) // an old Sync folder came back
        File(prefs, "settings.xml").writeText("<map><string name=\"host\">x</string></map>")
        assertEquals(CleanReset.Start.RESTORED, kind())

        // an install from before 0.53.0: its identity (never in a backup) holds this device's nearby id
        File(prefs, "identity.xml").writeText("<map><string name=\"nearby_id\">0123456789abcdef</string></map>")
        assertEquals(CleanReset.Start.EXISTING, kind())
        File(prefs, "identity.xml").delete()
        File(prefs, "link.xml").writeText("<map/>")
        assertEquals(CleanReset.Start.EXISTING, kind())
        File(prefs, "link.xml").delete()
        File(prefs, "settings.xml").writeText("<map><string name=\"nearby_id\">0123456789abcdef</string></map>") // 0.41.0 and older
        assertEquals(CleanReset.Start.EXISTING, kind())

        File(prefs, "settings.xml").delete()
        assertEquals(CleanReset.Start.RESTORED, kind())
        // 0.60.0 (review B18): an install that never linked but has watched progress or a library copy isn't wiped
        File(files, "progress").mkdirs(); File(files, "progress/default.json").writeText("{}")
        assertEquals(CleanReset.Start.EXISTING, kind())
        File(files, "progress").deleteRecursively()
        File(files, "library.json").writeText("{}")
        assertEquals(CleanReset.Start.EXISTING, kind())
        File(files, "library.json").delete()
        assertEquals(CleanReset.Start.RESTORED, kind())

        marker.parentFile!!.mkdirs(); marker.writeText("1")
        assertEquals(CleanReset.Start.MARKED, kind())
    }
}
