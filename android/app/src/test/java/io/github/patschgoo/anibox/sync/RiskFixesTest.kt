package io.github.patschgoo.anibox.sync

import io.github.patschgoo.anibox.data.HomeGate
import io.github.patschgoo.anibox.live.TunerServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.nio.file.Files

/** The risk check of 6 Dec 2026 (0.66.0 / PC 1.94): R4 held library.json, R5 HomeGate helpers, R6 tuner, gone devices. */
class RiskFixesTest {
    private fun lib(n: Int) = JSONObject().put("shows", org.json.JSONArray().apply { repeat(n) { put(JSONObject().put("id", "s$it")) } })
        .toString().toByteArray()

    @Test fun sharedShrinkCases() {
        val f = listOf("../../app/tests/shared/", "../app/tests/shared/", "app/tests/shared/").map { File(it + "libraryshrink.json") }.first { it.exists() }
        val cases = JSONObject(f.readText()).getJSONArray("cases")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            assertEquals(c.getString("note"), c.getBoolean("smaller"),
                LinkSync.muchSmaller(c.getString("before").toByteArray(), c.getString("after").toByteArray()))
        }
    }

    @Test fun heldAndAnswered() {
        val dir = Files.createTempDirectory("held").toFile()
        val own = File(dir, "own").apply { mkdirs() }
        val keep = File(dir, "keep")
        File(own, SyncEngine.LIBRARY).writeBytes(lib(40))
        val stage = File(dir, "stage").apply { mkdirs() }
        File(stage, SyncEngine.LIBRARY).apply { writeBytes(lib(3)); setLastModified(System.currentTimeMillis() + 60_000) }
        File(own, SyncEngine.LIBRARY).setLastModified(System.currentTimeMillis() - 600_000)
        LinkSync.apply(stage, own, "", 1, true, keep = keep, peer = "PC")
        assertEquals(40, LinkSync.showCount(File(own, SyncEngine.LIBRARY).readBytes()))
        val h = LinkSync.held(keep)
        assertNotNull(h)
        assertEquals(3, h!!.theirs)
        assertEquals("PC", h.peer)
        assertTrue(LinkSync.answerHeld(keep, own, take = true))
        assertEquals(3, LinkSync.showCount(File(own, SyncEngine.LIBRARY).readBytes()))
        assertNull(LinkSync.held(keep))
        assertEquals(1, File(keep, LinkSync.BACKUPS).listFiles()!!.size)
        dir.deleteRecursively()
    }

    /** 0.71.0: the user's phone took PC 1.99.0's empty library.json by hand; then the Shield's (older) never came back. */
    @Test fun emptyNeverTakenAndAnEmptiedOneComesBack() {
        val dir = Files.createTempDirectory("empty").toFile()
        val own = File(dir, "own").apply { mkdirs() }
        val keep = File(dir, "keep")
        val stage = File(dir, "stage").apply { mkdirs() }
        // a newer empty one over 40 shows: not taken, not held
        File(own, SyncEngine.LIBRARY).apply { writeBytes(lib(40)); setLastModified(System.currentTimeMillis() - 600_000) }
        File(stage, SyncEngine.LIBRARY).apply { writeBytes(lib(0)); setLastModified(System.currentTimeMillis() + 60_000) }
        LinkSync.apply(stage, own, "", 1, true, keep = keep, peer = "PC")
        assertEquals(40, LinkSync.showCount(File(own, SyncEngine.LIBRARY).readBytes()))
        assertNull(LinkSync.held(keep))
        // this folder emptied, the other device's is older but has shows: taken
        File(own, SyncEngine.LIBRARY).apply { writeBytes(lib(0)); setLastModified(System.currentTimeMillis()) }
        File(stage, SyncEngine.LIBRARY).apply { writeBytes(lib(25)); setLastModified(System.currentTimeMillis() - 3_600_000) }
        LinkSync.apply(stage, own, "", 1, true, keep = keep, peer = "SHIELD")
        assertEquals(25, LinkSync.showCount(File(own, SyncEngine.LIBRARY).readBytes()))
        dir.deleteRecursively()
    }

    @Test fun homeGateHelpers() {
        assertEquals("Router aaaa1111", HomeGate.label("router:aaaa-1111"))
        assertEquals("Network 192.168.1.0/24", HomeGate.label("net:192.168.1.0/24"))
        assertTrue(HomeGate.tailnet(InetAddress.getByName("100.101.1.2")))
        assertFalse(HomeGate.tailnet(InetAddress.getByName("192.168.1.2")))
        val now = 1_000_000_000_000L
        assertEquals(now / 1000 + 3600, HomeGate.until("hour", now))
        assertTrue(HomeGate.until("today", now) > now / 1000)
    }

    @Test fun tunerOnlyForPlex() {
        assertTrue(TunerServer.fromPlex(InetAddress.getByName("127.0.0.1")))
        assertFalse(TunerServer.fromPlex(InetAddress.getByName("192.0.2.77")))
        assertTrue(TunerServer.fromPlex(InetAddress.getByName("192.0.2.77"), "192.0.2.5, 192.0.2.77"))
    }

    @Test fun goneDevicesGreyedAndHidden() {
        val shares = listOf(ShareInfo("sh1", "SHIELD", "Anime"), ShareInfo("nas", "NAS", "Films"))
        fun show(id: String, share: String) = Show(id, "Anime", id, id, episodes = listOf(Episode("k-$id", "f.mkv", share = share, path = "a/f.mkv")))
        val l = Library(1, "1.94.0", 1.0, "PC", emptyList(), shares, null, listOf(show("a", "sh1"), show("b", "nas")))
        // SHIELD was linked once and left; NAS never was an AniBox device
        val r = GoneDevices.apply(l, setOf("shield", "pc"), setOf("pc"), setOf("Phone"), emptySet())
        assertEquals(listOf(Triple("SHIELD", 1, false)), r.gone)
        assertFalse(r.library.canPlay(r.library.shows.first { it.id == "a" }.episodes[0]))
        assertTrue(r.library.canPlay(r.library.shows.first { it.id == "b" }.episodes[0]))
        val hidden = GoneDevices.apply(l, setOf("shield"), emptySet(), setOf("Phone"), setOf("shield"))
        assertEquals(listOf("b"), hidden.library.shows.map { it.id })
        assertEquals(listOf(Triple("SHIELD", 1, true)), hidden.gone)
        // still linked: nothing changes
        assertEquals(l, GoneDevices.apply(l, setOf("shield"), setOf("shield"), setOf("Phone"), emptySet()).library)
    }
}
