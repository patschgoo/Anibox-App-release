package io.github.patschgoo.anibox.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** 0.54.0 (map I54, point 1): Reset's cleanup of a Sync folder outside this device's own storage. */
class OldSyncTest {
    @get:Rule val tmp = TemporaryFolder()
    private val now = 1_767_225_600L

    private fun folder(copies: JSONArray, libraryBy: String = "MEDIABOX"): File {
        val d = File(tmp.root, "AniBox Sync").apply { mkdirs() }
        File(d, "progress").mkdirs(); File(d, "hosts").mkdirs(); File(d, "posters/12").mkdirs()
        File(d, "progress/pixel-7-ab12.jsonl").writeText("{}\n")
        File(d, "progress/pc.jsonl").writeText("{}\n")
        File(d, "hosts/pixel-7-ab12.json").writeText("{}")
        File(d, "posters/12/a.jpg").writeText("x")
        File(d, "library.json").writeText(JSONObject().put("format", 1).put("pc", libraryBy).toString())
        File(d, "sync-id.json").writeText(JSONObject().put("format", 1).put("library", "lib1").put("copy", "c0").put("copies", copies).toString())
        File(d, "My notes.txt").writeText("not AniBox's")
        return d
    }

    private fun copy(id: String, host: String, seen: Long) =
        JSONObject().put("id", id).put("kind", "share").put("host", host).put("share", "Drive A").put("path", "AniBox Sync").put("seen", seen)

    @Test fun ownEntriesOnly() {
        val d = folder(JSONArray().put(copy("c0", "SHIELD", now)).put(copy("c1", "Pixel 7", now)).put(copy("c2", "OTHER", now - 86_400)))
        val place = OldSync.FilePlace(d)
        val plan = OldSync.plan(place, "pixel-7-ab12.jsonl", "Pixel 7", now)
        assertEquals(listOf("progress/pixel-7-ab12.jsonl", "hosts/pixel-7-ab12.json", "sync-id.json"), plan.own.map { it.path })
        assertEquals(listOf("c1"), plan.copies)
        assertFalse(plan.wholeAllowed) // OTHER's copy was seen yesterday
        assertEquals(1, plan.blockers.size)
        OldSync.removeOwn(place, plan)
        assertFalse(File(d, "progress/pixel-7-ab12.jsonl").exists())
        assertTrue(File(d, "progress/pc.jsonl").exists())
        assertTrue(File(d, "library.json").exists()) // written by another device
        val ids = JSONObject(File(d, "sync-id.json").readText()).getJSONArray("copies").let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("id") } }
        assertEquals(listOf("c0", "c2"), ids)
    }

    @Test fun wholeFolderWhenNoOtherCopyIsRecent() {
        val d = folder(JSONArray().put(copy("c0", "SHIELD", now)).put(copy("c2", "OTHER", now - 40 * 86_400)), libraryBy = "Pixel 7")
        val place = OldSync.FilePlace(d)
        val plan = OldSync.plan(place, "pixel-7-ab12.jsonl", "Pixel 7", now)
        assertTrue(plan.own.any { it.path == "library.json" })
        assertTrue(plan.wholeAllowed)
        assertEquals(setOf("sync-id.json", "library.json", "progress/pixel-7-ab12.jsonl", "progress/pc.jsonl", "hosts/pixel-7-ab12.json", "posters/12/a.jpg"), plan.whole.toSet())
        assertEquals(1, OldSync.removeWhole(place, plan)) // only "My notes.txt" stays
        assertTrue(File(d, "My notes.txt").exists())
        assertFalse(File(d, "posters").exists())
    }

    @Test fun onlyAFolderCalledAniBoxSync() {
        val d = File(tmp.root, "Anime").apply { mkdirs() }
        File(d, "library.json").writeText("{}")
        val plan = OldSync.plan(OldSync.FilePlace(d), "pixel-7-ab12.jsonl", "Pixel 7", now)
        assertTrue(plan.whole.isEmpty() && plan.own.isEmpty())
        assertEquals(-1, OldSync.removeWhole(OldSync.FilePlace(d), plan))
    }
}
