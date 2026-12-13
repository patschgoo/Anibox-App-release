package io.github.patschgoo.anibox.sync

import io.github.patschgoo.anibox.cast.CastQueue
import io.github.patschgoo.anibox.home.Builder
import io.github.patschgoo.anibox.home.Folders
import io.github.patschgoo.anibox.home.LibraryPick
import io.github.patschgoo.anibox.home.ScannedLibrary
import io.github.patschgoo.anibox.home.TitleEntry
import io.github.patschgoo.anibox.lists.PlexServer
import io.github.patschgoo.anibox.net.link.LinkDoctor
import io.github.patschgoo.anibox.player.PlexAway
import io.github.patschgoo.anibox.player.ShowLanguage
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** 0.72.0: fixes from the gap review of 7 Dec (plans against code on every device), G1-G12. */
class GapReviewTest {
    private val device = Builder.Device("SHIELD", "AniBox for Android", "0.72.0")
    private val show = Folders.FoundShow("Anime", "Example Show", listOf(Folders.FoundEpisode("Anime\\Example Show\\01", "Example Show 01.mkv", 1, 1, "Episode 1", 0L)), 1)
    private val scanned = listOf(ScannedLibrary(LibraryPick("/storage/X/Anime", "Anime", kind = "anime"), "s1", "Anime", listOf(show)))

    private fun build(previous: JSONObject?, decisions: List<Decision> = emptyList()) = Builder.build(
        previous, scanned, null, mapOf("123" to TitleEntry("123", "Example Show")), { null }, { _, _ -> "" },
        setOf("s1"), emptyList(), device, 1000.0, decisions = decisions,
    ).library

    private fun showOf(lib: JSONObject): JSONObject = lib.getJSONArray("shows").getJSONObject(0)

    @Test
    fun shieldDecisionsStayAfterTheyWereRead() { // G1
        val id = show.id
        val ds = listOf(
            Decision(10.0, "phone", Decision.MATCH, show = id, value = "123"),
            Decision(11.0, "phone", Decision.LOCK, show = id, value = "locked"),
            Decision(12.0, "phone", Decision.ASK, show = id, value = "1"),
        )
        val s = showOf(build(null, ds))
        assertEquals("123", s.optString("mal_id"))
        assertTrue(s.optBoolean("manual"))
        assertEquals("locked", s.optString("lock"))
        assertEquals("locked", s.optString("review"))
        assertTrue(s.optBoolean("ask"))
        // the next run without the PC's "unread" overlay still has them (they come from the journals)
        val again = showOf(build(build(null, ds), ds))
        assertEquals("locked", again.optString("lock"))
        assertTrue(again.optBoolean("ask"))
    }

    @Test
    fun askFirstNeedsItsOwnYes() { // G1: the PC's rule
        val id = show.id
        val ds = listOf(
            Decision(10.0, "tv", Decision.LOCK, show = id, value = "locked"),
            Decision(11.0, "tv", Decision.ASK, show = id, value = "1"),
            Decision(12.0, "tv", Decision.LOCK, show = id, value = "open"),
        )
        assertEquals("locked", showOf(build(null, ds)).optString("lock"))
        val yes = ds + Decision(13.0, "tv", Decision.LOCK, show = id, value = "open", confirmAsk = true)
        assertEquals("open", showOf(build(null, yes)).optString("lock"))
    }

    @Test
    fun libraryLockAndHostsKept() { // G1 + G2
        val prev = JSONObject().put("hosts", JSONArray().put(JSONObject().put("id", "pc-abc").put("name", "DESKTOP")))
            .put("leftOut", 4)
        val lib = build(prev, listOf(Decision(5.0, "pc", Decision.LIBRARY, library = "Anime", value = "semi")))
        assertEquals("semi", showOf(lib).optString("lock"))
        assertEquals("pc-abc", lib.getJSONArray("hosts").getJSONObject(0).optString("id"))
        assertEquals(4, lib.optInt("leftOut"))
    }

    @Test
    fun friendsOnlyWhenTheirDeviceSaysSo() { // G4
        val lib = JSONObject().put("libraries", JSONArray().put(JSONObject().put("name", "Anime")).put(JSONObject().put("name", "Films").put("friends", true)))
        assertEquals(setOf("Films"), SharedWith.friendsLibraries(lib))
        assertTrue(SharedWith.markFriends(lib, friends = setOf("Anime"), own = setOf("Anime", "Films")))
        assertEquals(setOf("Anime"), SharedWith.friendsLibraries(lib))
        assertFalse(SharedWith.markFriends(lib, friends = setOf("Anime"), own = setOf("Anime", "Films")))
    }

    @Test
    fun leftOutCountsAsThere() { // G5
        val before = JSONObject().put("shows", JSONArray().apply { repeat(40) { put(JSONObject().put("id", "s$it")) } }).toString().toByteArray()
        val after = JSONObject().put("shows", JSONArray().apply { repeat(10) { put(JSONObject().put("id", "s$it")) } })
        assertTrue(LinkSync.muchSmaller(before, after.toString().toByteArray()))
        assertFalse(LinkSync.muchSmaller(before, after.put("leftOut", 30).toString().toByteArray()))
    }

    @Test
    fun reportsGoOverTheLinkAndArePruned() { // G3
        assertTrue(LinkSync.allowed("reports/android-shield-20261207-101500.txt"))
        val dir = Files.createTempDirectory("reports").toFile()
        try {
            for (i in 0 until 7) File(dir, "android-shield-2026120$i-101500.txt").writeText("r")
            File(dir, "pc-20261201-090000.txt").writeText("r")
            assertEquals(2, LinkSync.pruneReports(dir))
            assertFalse(File(dir, "android-shield-20261200-101500.txt").exists())
            assertTrue(File(dir, "pc-20261201-090000.txt").exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun queueGoesOnAfterOneStoppedOrFailed() { // G8
        assertEquals(CastQueue.SOON, CastQueue.after("stopped", 1, 5))
        assertEquals(CastQueue.SOON, CastQueue.after("failed", 1, 5))
        assertEquals(CastQueue.END, CastQueue.after("failed", 5, 5))
        assertEquals(CastQueue.END, CastQueue.after("finished", 5, 5))
        assertEquals(CastQueue.ON, CastQueue.after("finished", 2, 5))
        assertEquals(CastQueue.ON, CastQueue.after("progress", 2, 5))
    }

    @Test
    fun languagesForTheTv() { // G9
        assertEquals("de" to "en", CastQueue.languages(listOf("ja"), listOf("en"), "auto", ShowLanguage("de", "")))
        assertEquals("ja" to "off", CastQueue.languages(listOf("ja"), listOf("en"), "off", ShowLanguage()))
        assertEquals("ja" to "off", CastQueue.languages(listOf("ja"), listOf("en"), "auto", ShowLanguage(sub = "no")))
        assertEquals(null to null, CastQueue.languages(emptyList(), emptyList(), "auto", ShowLanguage()))
        val item = CastQueue.item(
            io.github.patschgoo.anibox.sync.Episode(key = "k", file = "a.mkv", path = "a.mkv", share = "s1", label = "Episode 1"),
            Show(id = "A\\B", library = "A", folder = "B", title = "B"), "content://x/1", "video/x-matroska", emptyList(), "ja" to "de",
        )
        assertEquals("ja", item.optString("audio_language"))
        assertEquals("de", item.optString("subtitle_language"))
    }

    @Test
    fun plexFindsTheEpisodeByItsPath() { // G10
        val files = listOf(
            PlexServer.PlexEpisode("11", "1", "/storage/ABCD-1234/Anime/Example Show/Example Show 01.mkv", false),
            PlexServer.PlexEpisode("12", "1", "/storage/ABCD-1234/Anime/Twice/Twice 01.mkv", false),
            PlexServer.PlexEpisode("13", "2", "/storage/EF01-5678/Anime/Twice/Twice 01.mkv", false),
        )
        val by = PlexAway.byTail(files)
        assertEquals("11", by["anime/example show/example show 01.mkv"])
        assertNull(by["anime/twice/twice 01.mkv"]) // twice the same: not sure which, left out
        assertEquals(720 to 3000, PlexAway.quality("720"))
        assertNull(PlexAway.quality("off"))
        val url = PlexServer("https://plex.example:32400", "tok", "client").streamUrl("11", 720, 3000, "sess")
        assertTrue(url.startsWith("https://plex.example:32400/video/:/transcode/universal/start.m3u8?"))
        assertTrue(url.contains("path=%2Flibrary%2Fmetadata%2F11"))
        assertTrue(url.contains("videoResolution=1280x720"))
        assertTrue(url.contains("maxVideoBitrate=3000"))
        assertEquals("…&a=1", io.github.patschgoo.anibox.debug.DebugLog.scrub("X-Plex-Token=tok&a=1").replace("X-Plex-Token=", ""))
    }

    @Test
    fun otherLinkVersionIsNamed() { // G11
        val i = LinkDoctor.Input(true, true, 1, true, false, false, "", "", false,
            listOf(LinkDoctor.Device("Shield", false, 0, "offline", otherVersion = 2), LinkDoctor.Device("Phone", false, 0, "offline")), null, 0)
        val checks = LinkDoctor.checks(i)
        assertTrue(checks.any { it.id == LinkDoctor.VERSION && it.arg == "Shield" && it.ok == false })
        assertTrue(checks.any { it.id == LinkDoctor.DEVICE && it.arg == "Phone" })
        assertTrue(LinkDoctor.reportLine(LinkDoctor.VERSION, false, "Shield").contains("another AniBox Link version"))
    }
}
