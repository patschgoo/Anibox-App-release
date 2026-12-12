package io.github.patschgoo.anibox.sync

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 0.78.0 / PC 1.107: Only this device folders stay out even with the drive password; private PC libraries aren't "empty". */
class SharedWithFoldersTest {
    private fun shared(): JSONObject {
        val f = listOf("../../app/tests/shared/", "../app/tests/shared/", "app/tests/shared/").map { File(it + "privatefolders.json") }.first { it.exists() }
        return JSONObject(f.readText())
    }

    @Test fun sharedCases() {
        val d = shared()
        val lib = d.getJSONObject("library")
        val private = SharedWith.privateFolders(lib, d.getString("self"))
        val want = d.getJSONArray("private").let { a -> (0 until a.length()).map { a.getJSONArray(it).let { p -> p.getString(0) to p.getString(1) } }.toSet() }
        assertEquals(want, private)
        val names = SharedWith.shareNames(lib)
        val cases = d.getJSONArray("cases")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val show = JSONObject().put("episodes", org.json.JSONArray().put(JSONObject().put("share", c.getString("share")).put("path", c.getString("path"))))
            assertEquals(c.getString("note"), c.getBoolean("hidden"), SharedWith.inPrivate(show, names, private))
        }
    }

    @Test fun parseLeavesOutAPcShowInAKeptFolder() {
        val lib = shared().getJSONObject("library")
        lib.put("format", 1)
        lib.getJSONArray("shows").put(JSONObject().put("id", "Anime\\Secret Show").put("library", "Anime")
            .put("episodes", org.json.JSONArray().put(JSONObject().put("key", "Anime\\Secret Show\\a.mkv").put("share", "s22222222")
                .put("path", "Private/Secret Show/a.mkv").put("file", "a.mkv"))))
        val before = LibraryParser.selfId
        try {
            LibraryParser.selfId = "dev-phone1"
            val ok = LibraryParser.parse(lib.toString()) as LibraryResult.Ok
            assertEquals(listOf("Mine\\My Own"), ok.library.shows.map { it.id })
            LibraryParser.selfId = "dev-shield1" // the device that keeps it sees both
            val own = LibraryParser.parse(lib.toString()) as LibraryResult.Ok
            assertTrue(own.library.shows.any { it.id == "Anime\\Secret Show" })
        } finally {
            LibraryParser.selfId = before
        }
    }

    @Test fun privateLibraryIsNotEmpty() {
        assertTrue(LinkSync.listsNothing("{\"shows\": []}".toByteArray()))
        assertFalse(LinkSync.listsNothing("{\"shows\": [], \"leftOut\": 30}".toByteArray()))
        assertFalse(LinkSync.listsNothing("{\"shows\": [{\"id\": \"a\"}]}".toByteArray()))
    }
}
