package io.github.patschgoo.anibox.sync

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

/**
 * 0.52.0 (map I52): the Sync folder over AniBox Link: the read-only server on 127.0.0.1 behind its preamble, and the
 * puller that brings another device's files into this device's own Sync folder without writing anything there.
 */
class LinkSyncTest {
    private val dirs = ArrayList<File>()
    private val servers = ArrayList<LinkSync.Server>()

    @After fun tearDown() {
        servers.forEach { it.close() }
        dirs.forEach { it.deleteRecursively() }
    }

    private fun dir(): File = Files.createTempDirectory("anibox-linksync").toFile().also { dirs += it }

    private fun put(root: File, p: String, text: String, mtime: Long = 0L) {
        val f = File(root, p)
        f.parentFile.mkdirs()
        f.writeText(text)
        if (mtime > 0) f.setLastModified(mtime)
    }

    private fun syncId(library: String, copy: String) = SyncId(library, copy, emptyList()).encode().toString(Charsets.UTF_8)

    /** Every file under [root] with its bytes: what a pull must leave alone on the other device. */
    private fun snapshot(root: File): Map<String, List<Byte>> =
        root.walkTopDown().filter { it.isFile }.associate { it.relativeTo(root).path.replace('\\', '/') to it.readBytes().toList() }

    @Test fun onlyTheListedDirs() {
        for (p in listOf("sync-id.json", "library.json", "progress/android-tv-1a2b.jsonl", "decisions/pc.jsonl", "posters/p1.jpg", "hosts/pc.json"))
            assertTrue(p, LinkSync.allowed(p))
        for (p in listOf("../x", "progress/../library.json", "clips/a.mkv", "reports/r.txt", "progress/a.txt", "posters/.p.jpg.anibox-1.tmp",
                "posters/sub/p.jpg", "posters/", "", "progress/a\u0001.jsonl", "library.json/x"))
            assertFalse(p, LinkSync.allowed(p))
        assertTrue(LinkSync.isJournal("progress/android-tv-1a2b.jsonl"))
        assertFalse(LinkSync.isJournal("progress/pc.jsonl"))
        assertFalse(LinkSync.isJournal("library.json"))
    }

    @Test fun listingRoundTrip() {
        val root = dir()
        put(root, Mirror.SYNC_ID, syncId("lib-1", "copy-1"))
        put(root, "library.json", "{}")
        put(root, "clips/a.mkv", "too big to send")
        put(root, "posters/p1.jpg", "P")
        val l = LinkSync.listing(root)
        assertEquals("lib-1", l.library)
        assertEquals("copy-1", l.copy)
        assertEquals(listOf(Mirror.SYNC_ID, "library.json", "posters/p1.jpg"), l.files.map { it.p })
        assertEquals(l, LinkSync.parseListing(LinkSync.encode(l)))
        assertNull(LinkSync.parseListing("nope".toByteArray()))
    }

    @Test fun theServerWantsThePreamble() {
        val root = dir()
        put(root, "library.json", "{\"shows\":[]}")
        val s = LinkSync.Server("secret-token") { root }.also { servers += it }
        val ok = LinkSync.Client(s.port, firstLine = LinkSync.preamble("secret-token"))
        assertEquals(listOf("library.json"), ok.list().files.map { it.p })
        assertEquals("{\"shows\":[]}", String(ok.file("library.json", 0)))
        assertEquals("\"shows\":[]}", String(ok.file("library.json", 1)))
        for (bad in listOf(null, LinkSync.preamble("wrong-token"), "GET /sync/list HTTP/1.1\r\n".toByteArray())) {
            try {
                LinkSync.Client(s.port, firstLine = bad).list()
                fail("answered without the right preamble")
            } catch (_: IOException) {
            }
        }
        try {
            ok.file("../secret.txt", 0)
            fail("a path outside the listed dirs was answered")
        } catch (_: IOException) {
        }
    }

    @Test fun noSyncFolderNoAnswer() {
        val s = LinkSync.Server("t") { null }.also { servers += it }
        try {
            LinkSync.Client(s.port, firstLine = LinkSync.preamble("t")).list()
            fail("listed without a Sync folder")
        } catch (_: IOException) {
        }
    }

    @Test fun pullBringsTheirFilesAndWritesNothingThere() {
        val theirs = dir()
        val mine = dir()
        val stage = dir()
        val t0 = 1_700_000_000_000L
        put(theirs, Mirror.SYNC_ID, syncId("0aaa", "their-copy"))
        put(theirs, "library.json", "{\"from\":\"them\"}", t0 + 60_000)
        put(theirs, "progress/android-tv-1a2b.jsonl", "t1\nt2\n")
        put(theirs, "decisions/android-tv-1a2b.jsonl", "d1\n")
        put(theirs, "posters/p1.jpg", "THEIRS")
        put(theirs, "posters/p2.jpg", "NEW")
        put(theirs, "hosts/android-tv-1a2b.json", "{\"h\":1}")
        put(theirs, "clips/c.mkv", "not sent")
        put(mine, Mirror.SYNC_ID, syncId("zzzz", "my-copy"))
        put(mine, "library.json", "{\"from\":\"me\"}", t0)
        put(mine, "progress/android-phone-9f9f.jsonl", "p1\n")
        put(mine, "posters/p1.jpg", "MINE")
        val before = snapshot(theirs)
        val s = LinkSync.Server("tok") { theirs }.also { servers += it }
        val remote = LinkSync.Client(s.port, firstLine = LinkSync.preamble("tok"))

        val r = LinkSync.pull(remote, stage, mine)
        assertTrue(r.changed)
        assertTrue(r.tookLibraryId)
        assertEquals(before, snapshot(theirs))
        assertEquals("{\"from\":\"them\"}", File(mine, "library.json").readText()) // newer wins
        assertEquals("t1\nt2\n", File(mine, "progress/android-tv-1a2b.jsonl").readText())
        assertEquals("d1\n", File(mine, "decisions/android-tv-1a2b.jsonl").readText())
        assertEquals("p1\n", File(mine, "progress/android-phone-9f9f.jsonl").readText())
        assertEquals("MINE", File(mine, "posters/p1.jpg").readText()) // posters are only added
        assertEquals("NEW", File(mine, "posters/p2.jpg").readText())
        assertEquals("{\"h\":1}", File(mine, "hosts/android-tv-1a2b.json").readText())
        assertFalse(File(mine, "clips/c.mkv").exists())
        val id = SyncId.parse(File(mine, Mirror.SYNC_ID).readBytes())!!
        assertEquals("0aaa", id.library) // the smaller library id
        assertEquals("my-copy", id.copyId)
        assertFalse(File(stage, "posters/p2.jpg").exists()) // not kept twice

        // a journal that grew: only the new part comes, the rest stays
        File(theirs, "progress/android-tv-1a2b.jsonl").appendText("t3\n")
        val again = LinkSync.pull(remote, stage, mine)
        assertTrue(again.changed)
        assertEquals("t1\nt2\nt3\n", File(mine, "progress/android-tv-1a2b.jsonl").readText())
        assertEquals("t1\nt2\nt3\n", File(stage, "progress/android-tv-1a2b.jsonl").readText())

        // nothing new: nothing fetched, nothing changed
        val quiet = LinkSync.pull(remote, stage, mine)
        assertEquals(0, quiet.fetched)
        assertFalse(quiet.changed)

        // a journal its owner rewrote (same length or shorter, other bytes): fetched whole
        put(theirs, "progress/android-tv-1a2b.jsonl", "x1\nx2\nx3\nx4\n")
        LinkSync.pull(remote, stage, mine)
        assertEquals("x1\nx2\nx3\nx4\n", File(stage, "progress/android-tv-1a2b.jsonl").readText())
        assertArrayEquals(File(theirs, "progress/android-tv-1a2b.jsonl").readBytes(), File(stage, "progress/android-tv-1a2b.jsonl").readBytes())
    }

    /** 0.60.0 (review B16): a library.json dated in the future over there doesn't win against a newer one here later. */
    @Test fun theirFutureTimeIsCappedAtNow() {
        assertEquals(5L, LinkSync.clampTime(5L, now = 10L))
        assertEquals(10L, LinkSync.clampTime(99L, now = 10L))
        val theirs = dir()
        val mine = dir()
        val stage = dir()
        val future = System.currentTimeMillis() + 365L * 86_400_000L
        put(theirs, Mirror.SYNC_ID, syncId("0aaa", "their-copy"))
        put(theirs, "library.json", "{\"from\":\"them\"}", future)
        put(mine, Mirror.SYNC_ID, syncId("0aaa", "my-copy"))
        put(mine, "library.json", "{\"from\":\"me\"}", 1_700_000_000_000L)
        val s = LinkSync.Server("tok") { theirs }.also { servers += it }
        LinkSync.pull(LinkSync.Client(s.port, firstLine = LinkSync.preamble("tok")), stage, mine)
        assertTrue(File(stage, "library.json").lastModified() <= System.currentTimeMillis())
        assertTrue(File(mine, "library.json").lastModified() <= System.currentTimeMillis())
    }

    /** 0.53.0 / PC 1.83.0: the PC's cases (app/tests/shared/libraryid.json). */
    @Test fun libraryIdAsThePc() {
        val f = listOf("../../app/tests/shared/", "../app/tests/shared/", "app/tests/shared/").map { File(it + "libraryid.json") }.firstOrNull { it.exists() }
            ?: error("app/tests/shared/libraryid.json is missing")
        val cases = org.json.JSONObject(f.readText()).getJSONArray("cases")
        assertTrue(cases.length() > 0)
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            assertEquals(c.getString("why"), c.getString("keep"),
                LinkSync.keptLibraryId(c.getString("own"), c.getBoolean("own_has"), c.getString("remote"), c.getBoolean("remote_has")))
        }
    }

    /** 0.53.0: a fresh device (no library.json yet) takes the linked device's id, even a larger one, and never renames it. */
    @Test fun aFreshDeviceTakesTheLibrarysId() {
        val theirs = dir()
        val fresh = dir()
        val stage = dir()
        put(theirs, Mirror.SYNC_ID, syncId("zzzz", "their-copy"))
        put(theirs, "library.json", "{\"from\":\"them\"}")
        put(fresh, Mirror.SYNC_ID, syncId("0aaa", "fresh-copy"))
        val before = snapshot(theirs)
        val s = LinkSync.Server("tok") { theirs }.also { servers += it }
        val r = LinkSync.pull(LinkSync.Client(s.port, firstLine = LinkSync.preamble("tok")), stage, fresh)
        assertTrue(r.tookLibraryId)
        assertEquals("zzzz", SyncId.parse(File(fresh, Mirror.SYNC_ID).readBytes())!!.library)
        assertEquals(before, snapshot(theirs))
        // the other way round: the side with the library keeps its id
        val mine = dir()
        put(mine, Mirror.SYNC_ID, syncId("zzzz", "c"))
        put(mine, "library.json", "{}")
        assertFalse(LinkSync.takeLibraryId(FileSyncFolder(mine), "0aaa", ownHas = true, remoteHas = false))
        assertEquals("zzzz", SyncId.parse(File(mine, Mirror.SYNC_ID).readBytes())!!.library)
    }

    /** 0.64.4: the user's Shield lost its 1,103 shows when a linked PC's empty, newer library.json came in. */
    @Test fun aNewerEmptyLibraryKeepsThisDevicesOwnShows() {
        val theirs = dir()
        val mine = dir()
        val stage = dir()
        val shield = """{"format":1,"home":{"device":"SHIELD"},"libraries":[{"name":"Anime","kind":"anime"}],
            "shares":[{"id":"s1","host":"SHIELD","share":"External USB drive-1a2b3c4d"},{"id":"s9","host":"OTHER","share":"x"}],
            "shows":[{"id":"Anime\\Star Pirates","library":"Anime","by":"home","episodes":[{"key":"k1","share":"s1"}]},
                     {"id":"Anime\\Elsewhere","library":"Anime","by":"home","episodes":[{"key":"k2","share":"s9"}]},
                     {"id":"Anime\\From the PC","library":"Anime","episodes":[{"key":"k3","share":"s1"}]}]}"""
        put(theirs, Mirror.SYNC_ID, syncId("0aaa", "their-copy"))
        put(theirs, "library.json", """{"format":1,"pc":"PC","libraries":[],"shares":[],"shows":[]}""")
        put(mine, Mirror.SYNC_ID, syncId("0aaa", "my-copy"))
        put(mine, "library.json", shield, 1_700_000_000_000L)
        val s = LinkSync.Server("tok") { theirs }.also { servers += it }
        val (l, n) = LinkSync.fetch(LinkSync.Client(s.port, firstLine = LinkSync.preamble("tok")), stage, mine)
        LinkSync.apply(stage, mine, l.library, n, LinkSync.hasLibrary(l)) { it.optString("host") == "SHIELD" }
        val lib = org.json.JSONObject(File(mine, "library.json").readText())
        val ids = (0 until lib.getJSONArray("shows").length()).map { lib.getJSONArray("shows").getJSONObject(it).getString("id") }
        assertEquals(listOf("Anime\\Star Pirates"), ids) // own shows kept; another device's and the PC's are the newer file's call
        assertEquals("PC", lib.getString("pc"))
        assertEquals("SHIELD", lib.getJSONObject("home").getString("device"))
        assertEquals("Anime", lib.getJSONArray("libraries").getJSONObject(0).getString("name"))
        assertEquals("s1", lib.getJSONArray("shares").getJSONObject(0).getString("id"))
        assertTrue(File(mine, "library.json").lastModified() > 1_700_000_000_000L) // new, so the other device takes them too
        // nothing of its own missing: the newer file stays as it came
        assertNull(LinkSync.keepOwnShows(File(mine, "library.json").readBytes(), File(mine, "library.json").readBytes()) { true })
        assertNull(LinkSync.keepOwnShows(null, "{}".toByteArray()) { true })
    }

    @Test fun theLargerIdStays() {
        val mine = dir()
        put(mine, Mirror.SYNC_ID, syncId("0aaa", "c"))
        assertFalse(LinkSync.smallerLibraryId(FileSyncFolder(mine), "zzzz"))
        assertFalse(LinkSync.smallerLibraryId(FileSyncFolder(mine), ""))
        assertEquals("0aaa", SyncId.parse(File(mine, Mirror.SYNC_ID).readBytes())!!.library)
        assertTrue(LinkSync.smallerLibraryId(FileSyncFolder(mine), "0000"))
        assertEquals("0000", SyncId.parse(File(mine, Mirror.SYNC_ID).readBytes())!!.library)
    }

    @Test fun oneWayMirrorNeverWritesTheSource() {
        val a = FakeFolder()
        val b = FakeFolder()
        a.put("progress/android-tv-1a2b.jsonl", "t1\n")
        b.put("progress/android-tv-1a2b.jsonl", "t1\nt2\n")
        b.put("progress/android-phone-9f9f.jsonl", "p1\n")
        b.put("library.json", "{}")
        b.put("posters/p1.jpg", "B")
        a.put("posters/p2.jpg", "A")
        val c = Mirror.mirror(a, b, oneWay = true)
        assertTrue(c.any)
        assertTrue(a.writes.toString(), a.writes.isEmpty())
        assertEquals("t1\n", a.text("progress/android-tv-1a2b.jsonl"))
        assertNull(a.text("library.json"))
        assertNull(a.text("posters/p1.jpg"))
        assertEquals("A", b.text("posters/p2.jpg"))
        assertEquals("t1\nt2\n", b.text("progress/android-tv-1a2b.jsonl"))
    }

    @Test fun ownFolderReadsLikeThePlace() {
        assertEquals("Internal storage/Android/data/x/files/AniBox Sync", SyncTarget.hereDisplay("/storage/emulated/0/Android/data/x/files/AniBox Sync"))
        assertEquals("USB drive 1A2B-3C4D/AniBox Sync", SyncTarget.hereDisplay("/storage/1A2B-3C4D/AniBox Sync"))
        assertEquals("/data/user/0/x/files/AniBox Sync", SyncTarget.hereDisplay("/data/user/0/x/files/AniBox Sync"))
        val t = SyncTarget.here(File("/storage/emulated/0/AniBox Sync"))
        assertTrue(t.isHere)
        assertEquals(File("/storage/emulated/0/AniBox Sync"), t.hereDir)
        assertEquals("Internal storage/AniBox Sync", t.display)
        assertFalse(SyncTarget("SHIELD", "Drive", "AniBox Sync").isHere)
        assertNull(SyncTarget("SHIELD", "Drive", "AniBox Sync").hereDir)
    }
}
