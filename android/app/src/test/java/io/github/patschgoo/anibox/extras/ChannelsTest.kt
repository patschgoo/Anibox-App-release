package io.github.patschgoo.anibox.extras

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONObject
import java.time.LocalDateTime
import java.time.ZoneId

class ChannelsTest {
    private val zone = ZoneId.of("Europe/Berlin")

    private val shows = listOf(
        ChShow("Anime\\Star Pirates", "Star Pirates", (1..3).map { ChEpisode("Anime\\Star Pirates\\$it", "Episode $it", "Star Pirates 0$it.mkv") } +
            ChEpisode("Anime\\Star Pirates\\x", "Trailer", "Star Pirates-trailer.mkv")),
        ChShow("Anime\\Moon", "Moon", (1..2).map { ChEpisode("Anime\\Moon\\$it", "Episode $it", "Moon 0$it.mkv") }),
    )

    private val lib = object : ChannelLibrary {
        override fun shows(src: ChSource) = when (src.kind) {
            "show" -> shows.filter { it.id == src.id }
            else -> shows
        }
        override fun length(show: ChShow, ep: ChEpisode) = 1440.0
        override fun label(src: ChSource) = src.id
    }

    @Test fun theProgrammeFingerprintIsThePcs() {
        val ch = Channels.parse(JSONObject("""{"id":"c1","name":"Abend","number":1,"slots":[{"days":[0,1,2,3,4],"time":"18:00","count":2,"kind":"show","id":"Anime\\Star Pirätes","mode":"order"}],"fill":[{"kind":"library","id":"Anime","mode":"shuffle"}]}"""))!!
        assertEquals("7f2c5c8dfcfe887f", Channels.programmeHash(ch)) // app/anibox/channels.py programme_hash
    }

    @Test fun slotsAndFillByTheClock() {
        val ch = ChannelDef("c", "C", 1, listOf(ChSlot(listOf(0, 1, 2, 3, 4, 5, 6), "18:00", 2, ChSource("show", "Anime\\Star Pirates", "order"))),
            listOf(ChSource("show", "Anime\\Moon", "order")), false)
        val now = LocalDateTime.of(2026, 11, 29, 17, 0).atZone(zone).toEpochSecond().toDouble()
        val (st, changed) = Channels.ensure(ch, null, null, now, lib, 6 * 3600.0, zone)
        assertTrue(changed)
        val at18 = now + 3600
        // 17:00 Moon 1 (24 min), 17:24 Moon 2, then nothing fits before 18:00 (Moon 1 again would run to 18:12): off air
        assertEquals(listOf("Anime\\Moon\\1", "Anime\\Moon\\2"), st.items.take(2).map { it.k })
        assertTrue(st.items[2].off)
        val slot = st.items.first { it.s == at18 }
        assertEquals("Anime\\Star Pirates\\1", slot.k)
        assertEquals("Anime\\Star Pirates\\2", st.items[st.items.indexOf(slot) + 1].k)
        assertFalse(st.items.any { it.k.endsWith("\\x") }) // the trailer never airs
        val on = Channels.now(ch, st, at18 + 600, lib, zone)
        assertEquals("Anime\\Star Pirates\\1", on.item!!.k)
        assertEquals(600.0, on.offset, 0.01)
        assertEquals("Anime\\Star Pirates\\2", on.next!!.k)
        // the JSON is the PC's format and reads back the same
        val back = Channels.stateFromJson(Channels.stateToJson(st))!!
        assertEquals(st.items, back.items)
    }

    @Test fun goesOnFromThePcsScheduleAndRestartsOnANewProgramme() {
        val ch = ChannelDef("c", "C", 1, emptyList(), listOf(ChSource("library", "Anime", "turns")), false)
        val now = 1_800_000_000.0
        val (pc, _) = Channels.ensure(ch, null, null, now, lib, 3 * 3600.0, zone)
        val (mine, changed) = Channels.ensure(ch, null, pc, now + 2 * 3600, lib, 6 * 3600.0, zone)
        assertTrue(changed)
        assertEquals(pc.items.first(), mine.items.first()) // the same past as the PC's
        assertTrue(mine.until >= now + 8 * 3600)
        // turns: one show, then the other
        assertEquals(listOf("Anime\\Star Pirates", "Anime\\Moon", "Anime\\Star Pirates"), mine.items.take(3).map { it.sh })
        val other = ch.copy(fill = listOf(ChSource("library", "Anime", "order")))
        val (fresh, _) = Channels.ensure(other, mine, pc, now + 3 * 3600, lib, 3600.0, zone)
        assertEquals(Math.floor(now + 3 * 3600), fresh.items.first().s, 0.01)
    }

    @Test fun shuffleShowsEveryEpisodeOnce() {
        val src = ChSource("library", "Anime", "shuffle")
        val cur = HashMap<String, JSONObject>()
        val seen = (1..5).map { val (_, ep, c) = Channels.pick(src, cur, lib)!!; cur.putAll(c); ep.key }
        assertEquals(5, seen.toSet().size)
        assertNotNull(cur[src.key])
    }
}
