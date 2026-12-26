package io.github.patschgoo.anibox.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** 0.53.0: Reset's "Remove this AniBox Sync folder too" takes only AniBox's own files, and only from an AniBox Sync folder. */
class OwnSyncRemoveTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun put(root: File, p: String) = File(root, p).apply { parentFile!!.mkdirs(); writeText("x") }

    @Test fun onlyAniBoxsOwnFiles() {
        val dir = tmp.newFolder("AniBox Sync")
        for (p in listOf("sync-id.json", "library.json", "progress/android-phone-1a2b.jsonl", "decisions/pc.jsonl", "posters/p1.jpg",
                "hosts/android-tv-1a2b.json", "clips/a/b.mkv", "reports/r.txt", ".library.json.anibox-1a2b3c.tmp")) put(dir, p)
        assertEquals(0, OwnSync.removeOwnFiles(dir))
        assertFalse(dir.exists()) // nothing else was in it

        val other = tmp.newFolder("x", "AniBox Sync")
        put(other, "library.json")
        put(other, "My notes.txt")
        put(other, "Movies/film.mkv")
        assertEquals(2, OwnSync.removeOwnFiles(other))
        assertTrue(File(other, "My notes.txt").isFile)
        assertTrue(File(other, "Movies/film.mkv").isFile)
        assertFalse(File(other, "library.json").exists())

        val notOurs = tmp.newFolder("Videos")
        put(notOurs, "library.json")
        assertEquals(-1, OwnSync.removeOwnFiles(notOurs))
        assertTrue(File(notOurs, "library.json").isFile)
    }
}
