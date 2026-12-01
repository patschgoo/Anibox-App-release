package io.github.patschgoo.anibox.sync

import io.github.patschgoo.anibox.net.HostLink
import io.github.patschgoo.anibox.net.HostShareServer
import io.github.patschgoo.anibox.net.HttpSource
import io.github.patschgoo.anibox.stream.MediaSource
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream

/** Share my files (0.36.0, step 3): hosts in library.json, other devices' hosts files, and the file server. Made-up names. */
class HostedTest {
    private fun lib(text: String): Library = (LibraryParser.parse(text) as LibraryResult.Ok).library

    private val pcLib = """{"format":1,"pc":"FAKE-PC","libraries":[{"name":"Anime","kind":"anime"}],
        "hosts":[{"id":"pc-1a2b","name":"FAKE-PC","kind":"pc","address":"192.168.50.20","port":49640,"key":"made-up-key","on":true}],
        "shows":[{"id":"Anime\\Show","library":"Anime","folder":"Show","episodes":[
          {"key":"Anime\\Show\\Show 01.mkv","file":"Show 01.mkv","local":true,"host":"pc-1a2b","subFiles":["Show 01.en.srt","../x.srt","Show 01.txt"]},
          {"key":"Anime\\Show\\Show 02.mkv","file":"Show 02.mkv","local":true}]}]}"""

    @Test fun thePcsOwnEpisodesPlayThroughIt() {
        val l = lib(pcLib)
        val (show, _) = l.episode("Anime\\Show\\Show 01.mkv")!!
        val e1 = show.episodes[0]
        val e2 = show.episodes[1]
        assertFalse(l.playable(e1)) // not on a share: casting and downloads still can't use it
        assertTrue(l.canPlay(e1))
        assertEquals("pc-1a2b", l.hosted(e1)!!.id)
        assertEquals("Anime\\Show\\Show 01.mkv", e1.hostRef)
        assertEquals(listOf("Show 01.en.srt"), e1.subFiles)
        assertFalse(l.canPlay(e2)) // only on the PC, and the PC doesn't give it out
        val off = lib(pcLib.replace("\"on\":true", "\"on\":false"))
        assertNull(off.hosted(off.shows[0].episodes[0]))
        assertEquals("http://192.168.50.20:49640/anibox/file?id=Anime%5CShow%5CShow+01.mkv&k=made-up-key&sub=a+b.srt",
            HostLink.fileUrl("192.168.50.20", l.hosts[0], e1.hostRef, "a b.srt"))
    }

    @Test fun otherDevicesFilesBecomeShows() {
        val phone = HostFile(
            HostInfo("dev-phone-1a2b", "Made-up phone", "phone", "192.168.50.30", "", 49640, "k2", true),
            listOf(HostVideo("aa11", "Clip", "Camera", "Clip.mp4", 10), HostVideo("bb22", "Other", "", "Other.mkv", 20)), 1.0,
        )
        val back = Hosted.parse(phone.encode())
        assertEquals(phone, back)
        val off = phone.copy(info = phone.info.copy(on = false))
        val merged = Hosted.merge(lib(pcLib), listOf(phone, off.copy(info = off.info.copy(id = "dev-tv-9f"))), ownId = "dev-me")
        assertEquals(listOf("Anime", "From Made-up phone"), merged.libraries.map { it.name })
        val camera = merged.show("From Made-up phone\\Camera")!!
        assertEquals("dev-phone-1a2b", camera.episodes[0].host)
        assertEquals("aa11", camera.episodes[0].hostRef)
        assertTrue(merged.canPlay(camera.episodes[0]))
        assertNotNull(merged.show("From Made-up phone\\Made-up phone")) // files right in the shared folder
        assertEquals(3, merged.hosts.size) // the switched-off one stays known (greyed), without shows
        assertEquals(merged.shows.size, Hosted.merge(lib(pcLib), listOf(phone), ownId = "dev-phone-1a2b").shows.size + 2)
        assertNull(Hosted.parse("""{"id":"../x","port":1}""".toByteArray()))
    }

    @Test fun serverAnswersOnlyWithTheKey() {
        val data = "0123456789".toByteArray()
        val src = object : MediaSource {
            override val length = data.size.toLong()
            override fun open(offset: Long): InputStream = ByteArrayInputStream(data, offset.toInt(), data.size - offset.toInt())
        }
        val server = HostShareServer("made-up-key", { id -> if (id == "aa11") src to "Clip.mp4" else null }, port = 0)
        server.start()
        try {
            val h = HostInfo("dev-x", "X", "phone", "", "", server.boundPort, "made-up-key", true)
            assertTrue(HostLink.answers("127.0.0.1", h))
            assertFalse(HostLink.answers("127.0.0.1", h.copy(key = "wrong")))
            val url = HostLink.fileUrl("127.0.0.1", h, "aa11")
            assertEquals(10L, HostLink.size(url))
            assertEquals(-1L, HostLink.size(HostLink.fileUrl("127.0.0.1", h, "nope")))
            assertArrayEquals("789".toByteArray(), HttpSource(url, 10).open(7).use { it.readBytes() })
            assertFalse(HostShareServer.allowed(java.net.InetAddress.getByName("8.8.8.8")))
            assertTrue(HostShareServer.allowed(java.net.InetAddress.getByName("100.101.102.103")))
        } finally {
            server.stop()
        }
    }
}
