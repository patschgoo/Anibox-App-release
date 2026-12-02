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
}
