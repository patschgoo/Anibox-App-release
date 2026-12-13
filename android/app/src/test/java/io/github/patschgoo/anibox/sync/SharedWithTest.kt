package io.github.patschgoo.anibox.sync

import io.github.patschgoo.anibox.net.PlaysFrom
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.68.0: "Shared with" per library (ideas A + B): the marks in library.json, who hides what, and "Plays from". */
class SharedWithTest {
    @After fun reset() { LibraryParser.selfId = "" }

    private fun lib() = JSONObject(
        """{"format":1,"pc":"PC","shares":[{"id":"s1","host":"SHIELD","share":"External USB drive-1A2B"}],
        "hosts":[{"id":"pc-1","name":"PC","kind":"pc","port":49640,"key":"k","on":true}],
        "shows":[
          {"id":"Anime\\A","library":"Anime","by":"home","episodes":[{"key":"a1","share":"s1","path":"a/1.mkv"}]},
          {"id":"Films\\F","library":"Films","by":"home","episodes":[{"key":"f1","share":"s1","path":"f/1.mkv"}]},
          {"id":"Home\\H","library":"Home","episodes":[{"key":"h1","local":true,"host":"pc-1"}]},
          {"id":"Phone\\P","library":"Phone","by":"home","only":"dev-phone","episodes":[{"key":"p1","share":"s9","path":"p/1.mkv"}]}
        ]}""",
    )

    private fun show(o: JSONObject, id: String) = (0 until o.getJSONArray("shows").length()).map { o.getJSONArray("shows").getJSONObject(it) }.first { it.getString("id") == id }

    @Test fun levelsAndDefaults() {
        assertEquals(SharedWith.HERE, SharedWith.level(emptyMap(), "New"))
        assertEquals(SharedWith.DEVICES, SharedWith.level(mapOf("Anime" to "devices"), "Anime"))
        assertEquals(SharedWith.HERE, SharedWith.level(mapOf("Anime" to "nonsense"), "Anime"))
        assertTrue(SharedWith.shared(SharedWith.FRIENDS))
        assertFalse(SharedWith.shared(SharedWith.HERE))
    }

    @Test fun marksOnlyThisDevicesShowsOfPrivateLibraries() {
        val o = lib()
        assertTrue(SharedWith.mark(o, "dev-shield", setOf("Films"), setOf("s1")))
        assertEquals("dev-shield", show(o, "Films\\F").optString("only"))
        assertEquals("", show(o, "Anime\\A").optString("only"))
        assertEquals("", show(o, "Home\\H").optString("only")) // the PC's show: never touched
        assertEquals("dev-phone", show(o, "Phone\\P").optString("only")) // another device's mark stays
        assertEquals(2, o.optInt("format")) // DATA-008: marked shows make it format 2
        assertFalse(SharedWith.mark(o, "dev-shield", setOf("Films"), setOf("s1"))) // nothing new
        // back to "My devices": the mark goes
        assertTrue(SharedWith.mark(o, "dev-shield", emptySet(), setOf("s1")))
        assertEquals("", show(o, "Films\\F").optString("only"))
        // a show on a drive that isn't plugged in here isn't this device's
        assertFalse(SharedWith.mark(o, "dev-shield", setOf("Anime"), setOf("s7")))
    }

    @Test fun otherDevicesLeaveMarkedShowsOut() {
        val text = lib().toString()
        LibraryParser.selfId = "dev-shield"
        val onShield = (LibraryParser.parse(text) as LibraryResult.Ok).library
        assertFalse(onShield.shows.any { it.id == "Phone\\P" })
        LibraryParser.selfId = "dev-phone"
        val onPhone = (LibraryParser.parse(text) as LibraryResult.Ok).library
        assertTrue(onPhone.shows.any { it.id == "Phone\\P" })
        LibraryParser.selfId = "" // before start-up: everything
        assertEquals(4, (LibraryParser.parse(text) as LibraryResult.Ok).library.shows.size)
    }

    @Test fun playsFromFollowsThePlayersOrder() {
        LibraryParser.selfId = "dev-phone"
        val l = (LibraryParser.parse(lib().toString()) as LibraryResult.Ok).library
        val a = l.shows.first { it.id == "Anime\\A" }.episodes[0]
        val h = l.shows.first { it.id == "Home\\H" }.episodes[0]
        fun way(e: Episode, off: Boolean = false, down: Boolean = false, signed: Boolean = false, here: Boolean = false) =
            PlaysFrom.of(l, e, off, down, { signed }, { here }, "PC")
        assertEquals(PlaysFrom.Way(PlaysFrom.DOWNLOADED), way(a, down = true))
        assertEquals(PlaysFrom.Way(PlaysFrom.HERE), way(a, here = true))
        assertEquals(PlaysFrom.Way(PlaysFrom.DRIVE, "SHIELD"), way(a, signed = true))
        assertEquals(PlaysFrom.Way(PlaysFrom.PASSWORD, "SHIELD"), way(a))
        assertEquals(PlaysFrom.Way(PlaysFrom.DEVICE, "PC"), way(h))
        assertEquals(PlaysFrom.DEVICE, way(h).kind)
        assertEquals(PlaysFrom.Way(PlaysFrom.OFF, "PC"), way(h, off = true))
    }
}
