package io.github.patschgoo.anibox.sync

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Copies of the Sync folder (0.36.0): the PC's rules (app/anibox/syncmirror.py) and the shared journal cases. */
class MirrorTest {
    @Test fun sameJournalMergesAsThePc() {
        val f = listOf("../../app/tests/shared/mirror.json", "../app/tests/shared/mirror.json", "app/tests/shared/mirror.json").map { File(it) }.first { it.exists() }
        val cases = JSONObject(f.readText()).getJSONArray("cases")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val got = Mirror.mergeJournal(c.getString("a").toByteArray(), c.getString("b").toByteArray(), c.optString("newer", "a") == "a")
            assertEquals(c.getString("name"), c.getString("merged"), String(got))
        }
    }

    @Test fun libraryHeldBackLikeThePc() {
        // review RED-003 / DATA-005: the shared libraryCases (PC: syncmirror.hold_library)
        val f = listOf("../../app/tests/shared/mirror.json", "../app/tests/shared/mirror.json", "app/tests/shared/mirror.json").map { File(it) }.first { it.exists() }
        val cases = JSONObject(f.readText()).getJSONArray("libraryCases")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val older = if (c.isNull("older")) null else c.getString("older").toByteArray()
            assertEquals(c.getString("name"), c.getBoolean("held"), Mirror.holdLibrary(c.getString("newer").toByteArray(), older))
        }
    }

    @Test fun emptyLibraryIsntCopiedOverTheOtherCopy() {
        val ra = Files.createTempDirectory("sync-a").toFile()
        val rb = Files.createTempDirectory("sync-b").toFile()
        try {
            val full = "{\"shows\":[{\"id\":\"s0\"}]}"
            File(rb, "library.json").apply { writeText(full); setLastModified(System.currentTimeMillis() - 100_000) }
            File(ra, "library.json").writeText("{\"shows\":[]}") // newer, but empty
            val c = Mirror.mirror(FileSyncFolder(ra), FileSyncFolder(rb), holdLibrary = true)
            assertEquals(full, File(rb, "library.json").readText())
            assertEquals(0 to 1, c.heldLibrary)
        } finally {
            ra.deleteRecursively(); rb.deleteRecursively()
        }
    }

    @Test fun journalsBothWaysPostersOneWay() {
        val a = FakeFolder()
        val b = FakeFolder()
        a.put("progress/android-phone-1a2b.jsonl", "l1\nl2\n")
        b.put("progress/android-phone-1a2b.jsonl", "l1\n")
        b.put("progress/android-tv-9f9f.jsonl", "t1\n")
        b.put("decisions/android-tv-9f9f.jsonl", "d1\n")
        a.put("posters/p1.jpg", "A")
        b.put("posters/p2.jpg", "B")
        a.put("progress/.android-x.jsonl.anibox-1.tmp", "x\n")
        val c = Mirror.mirror(a, b)
        for (f in listOf(a, b)) {
            assertEquals("l1\nl2\n", f.text("progress/android-phone-1a2b.jsonl"))
            assertEquals("t1\n", f.text("progress/android-tv-9f9f.jsonl"))
            assertEquals("d1\n", f.text("decisions/android-tv-9f9f.jsonl"))
        }
        assertEquals("A", b.text("posters/p1.jpg"))
        assertNull(a.text("posters/p2.jpg")) // posters only go from the folder just read
        assertNull(b.text("progress/.android-x.jsonl.anibox-1.tmp"))
        assertTrue(c.any)
        assertTrue("append progress/android-phone-1a2b.jsonl" in b.writes) // only the missing end, no rewrite
        assertFalse(b.writes.any { it.startsWith("replace progress/android-phone-1a2b.jsonl") })
        assertFalse(Mirror.mirror(a, b).any)
    }

    @Test fun compactedJournalWinsByTime() {
        val ra = Files.createTempDirectory("sync-a").toFile()
        val rb = Files.createTempDirectory("sync-b").toFile()
        try {
            val name = "progress/android-phone-1a2b.jsonl"
            File(ra, "progress").mkdirs(); File(rb, "progress").mkdirs()
            File(rb, name).apply { writeText("1\n2\n3\n1\n"); setLastModified(System.currentTimeMillis() - 100_000) }
            File(ra, name).writeText("3\n1\n") // the owner just rewrote it
            Mirror.mirror(FileSyncFolder(ra), FileSyncFolder(rb))
            assertEquals("3\n1\n", File(ra, name).readText())
            assertEquals("3\n1\n", File(rb, name).readText())
            assertFalse(Mirror.mirror(FileSyncFolder(ra), FileSyncFolder(rb)).any)
        } finally {
            ra.deleteRecursively(); rb.deleteRecursively()
        }
    }

    @Test fun newerWholeFileWins() {
        val ra = Files.createTempDirectory("sync-a").toFile()
        val rb = Files.createTempDirectory("sync-b").toFile()
        try {
            File(ra, "progress").mkdirs(); File(rb, "progress").mkdirs()
            File(ra, "library.json").apply { writeText("{\"v\":\"old\"}"); setLastModified(System.currentTimeMillis() - 100_000) }
            File(rb, "library.json").writeText("{\"v\":\"new\"}")
            File(rb, "progress/pc.jsonl").apply { writeText("old\n"); setLastModified(System.currentTimeMillis() - 100_000) }
            File(ra, "progress/pc.jsonl").writeText("new\n")
            Mirror.mirror(FileSyncFolder(ra), FileSyncFolder(rb))
            assertEquals("{\"v\":\"new\"}", File(ra, "library.json").readText())
            assertEquals("new\n", File(rb, "progress/pc.jsonl").readText()) // replaced, never joined
            // the copy keeps the source's time, so it doesn't look newer than it is
            assertEquals(File(rb, "library.json").lastModified(), File(ra, "library.json").lastModified())
        } finally {
            ra.deleteRecursively(); rb.deleteRecursively()
        }
    }

    @Test fun idsAndCopies() {
        val a = FakeFolder()
        val b = FakeFolder()
        val ia = Mirror.ensureId(a, SyncCopy("", "share", "fake-shield", "Drive-A", "Anime/AniBox Sync"), now = 1000)
        val ib = Mirror.ensureId(b, SyncCopy("", "pc", pc = "FAKE-PC", folder = "D:\\AniBox Sync backup"), ia.library, now = 2000)
        assertEquals(ia.library, ib.library)
        assertNotEquals(ia.copyId, ib.copyId)
        Mirror.mirror(a, b)
        val ra = SyncId.parse(a.read(Mirror.SYNC_ID))!!
        val rb = SyncId.parse(b.read(Mirror.SYNC_ID))!!
        assertEquals(ia.copyId, ra.copyId)
        assertEquals(ib.copyId, rb.copyId)
        assertEquals(setOf(ia.copyId, ib.copyId), ra.copies.map { it.id }.toSet())
        val share = ra.copies.first { it.kind == "share" }
        assertEquals("\\\\fake-shield\\Drive-A\\Anime\\AniBox Sync", share.display)
        assertNull(ra.copies.first { it.kind == "pc" }.target) // a PC's own disk: nobody else opens it
        assertEquals(ia.library, Mirror.ensureId(a, null).library)
    }

    @Test fun readsThePcsFile() {
        val text = """{"copies":[{"id":"aa11","kind":"share","host":"fake-shield","share":"Drive-A","path":"Anime/AniBox Sync","address":"192.0.2.10","seen":5},
            {"id":"bb22","kind":"pc","pc":"FAKE-PC","folder":"D:\\AniBox Sync backup","seen":4}],"copy":"aa11","format":1,"library":"0123456789ab"}"""
        val id = SyncId.parse(text.toByteArray())!!
        assertEquals("0123456789ab", id.library)
        assertEquals("192.0.2.10", id.copies[0].target!!.address)
        assertArrayEquals(id.encode(), SyncId.parse(id.encode())!!.encode())
        assertNull(SyncId.parse("{}".toByteArray()))
        assertNull(SyncId.parse("not json".toByteArray()))
    }
}
