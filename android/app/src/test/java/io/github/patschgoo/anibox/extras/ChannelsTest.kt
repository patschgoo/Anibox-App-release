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

    @Test fun repeatsMarathonsAndWeeksHaveThePcsFingerprint() {
        val ch = Channels.parse(JSONObject("""{"id":"w","name":"W","number":2,"slots":[{"days": [0, 1, 2, 3, 4], "time": "18:00", "count": 2, "kind": "show", "id": "Anime\\Star Pirätes", "mode": "order"}, {"days": [5, 6], "time": "10:00", "count": 50, "weeks": "first", "from": "2026-12-01", "until": "22:00", "kind": "show", "id": "Anime\\Star Pirätes", "mode": "order", "own": true}, {"days": [0, 1, 2, 3, 4, 5, 6], "time": "20:00", "count": 1, "off": true, "repeat": {"slot": 0, "ago": 1}}, {"days": [6], "time": "14:00", "count": 10, "to": "2027-01-31", "catchup": {"slot": "all", "days": 7, "skipWatched": false}}], "fill": [{"kind": "library", "id": "Anime", "mode": "shuffle", "off": true}], "labels": false}"""))!!
        assertEquals("d973030b214a3728", Channels.programmeHash(ch)) // app/anibox/channels.py programme_hash
        assertFalse(ch.labels)
        assertTrue(ch.missed)
        assertEquals(4, ch.slots.size)
        assertEquals(null, ch.slots[3].catchup!!.slot)
    }

    private val many = listOf(ChShow("Anime\\Sky", "Sky", (1..30).map { ChEpisode("Anime\\Sky\\$it", "Episode $it", "Sky $it.mkv") }))
    private val watched = HashSet<String>()
    private val manyLib = object : ChannelLibrary {
        override fun shows(src: ChSource) = many
        override fun length(show: ChShow, ep: ChEpisode) = 1440.0
        override fun label(src: ChSource) = src.id
        override fun watched(key: String) = key in watched
    }
    private fun ts(d: Int, h: Int, m: Int = 0) = LocalDateTime.of(2026, 11, d, h, m).atZone(zone).toEpochSecond().toDouble()
    private fun onAt(st: ChState, at: Double) = st.items.first { it.s <= at && at < it.e }
    private val sky = ChSource("show", "Anime\\Sky", "order")
    private val everyDay = (0..6).toList()

    @Test fun aRepeatShowsTheSameEpisodeAndMovesNothingOn() {
        val ch = ChannelDef("r", "R", 1, listOf(
            ChSlot(everyDay, "18:00", 1, sky),
            ChSlot(everyDay, "22:00", 1, null, repeat = ChRepeat(0, 0)),
            ChSlot(everyDay, "12:00", 1, null, repeat = ChRepeat(0, 1)),
        ), emptyList(), false)
        val (st, _) = Channels.ensure(ch, null, null, ts(2, 17), manyLib, 48 * 3600.0, zone)
        assertEquals("Episode 1", onAt(st, ts(2, 18, 5)).l)
        val again = onAt(st, ts(2, 22, 5))
        assertEquals("Episode 1", again.l); assertTrue(again.rep); assertTrue(again.c.isEmpty())
        assertEquals("Episode 1", onAt(st, ts(3, 12, 5)).l)
        assertEquals("Episode 2", onAt(st, ts(3, 18, 5)).l)
        val back = Channels.stateFromJson(Channels.stateToJson(st))!!
        assertEquals(st.items, back.items); assertEquals(st.aired, back.aired)
    }

    @Test fun catchUpLeavesOutWhatYouWatched() {
        val ch = ChannelDef("c", "C", 1, listOf(
            ChSlot(listOf(0, 1, 2, 3, 4), "18:00", 1, sky),
            ChSlot(listOf(6), "14:00", 10, null, catchup = ChCatchup(null, 7)),
        ), emptyList(), false)
        watched += "Anime\\Sky\\2"
        val (st, _) = Channels.ensure(ch, null, null, ts(2, 17), manyLib, 7 * 86400.0, zone)
        val got = st.items.filter { it.rep && it.s >= ts(8, 14) && it.s < ts(8, 16) }.map { it.l }
        assertEquals(listOf("Episode 1", "Episode 3", "Episode 4", "Episode 5"), got)
    }

    @Test fun aFirstWeekendMarathonRunsUntilItsTimeFromEpisodeOne() {
        val ch = ChannelDef("m", "M", 1, listOf(
            ChSlot(listOf(0, 1, 2, 3, 4), "18:00", 2, sky),
            ChSlot(listOf(5, 6), "10:00", 50, sky, weeks = "first", until = "12:00", own = true),
        ), emptyList(), false)
        val (st, _) = Channels.ensure(ch, null, null, ts(2, 17), manyLib, 13 * 86400.0, zone)
        val sat = st.items.filter { !it.off && it.s >= ts(7, 10) && it.s < ts(7, 12) }
        assertEquals((1..5).map { "Episode $it" }, sat.map { it.l })
        assertEquals("Episode 11", onAt(st, ts(9, 18, 5)).l)
        assertTrue(st.items.none { !it.off && it.s >= ts(14, 10) && it.s < ts(14, 12) }) // the second weekend: no marathon
    }

    @Test fun whichWeeksAndDates() {
        val sat = ChSlot(listOf(5, 6), "10:00", 1, sky)
        fun runs(s: ChSlot, d: Int) = Channels.slotRuns(s, java.time.LocalDate.of(2026, 11, d))
        assertTrue(runs(sat.copy(weeks = "first"), 7) && runs(sat.copy(weeks = "first"), 8))
        assertFalse(runs(sat.copy(weeks = "first"), 14))
        assertTrue(runs(sat.copy(weeks = "last"), 29)); assertFalse(runs(sat.copy(weeks = "last"), 22))
        assertTrue(runs(sat.copy(weeks = "last"), 1)) // Sun 1 Nov goes with Sat 31 Oct
        assertFalse(runs(sat.copy(from = "2026-11-10"), 8))
        assertTrue(runs(sat.copy(from = "2026-11-10", to = "2026-11-15"), 14))
        assertFalse(runs(sat.copy(off = true), 7))
        assertEquals(runs(sat.copy(weeks = "odd"), 7), !runs(sat.copy(weeks = "even"), 7))
    }

    @Test fun aGuideThatMustReachThreeDaysIsBuiltThatFarAtOnce() {
        val ch = ChannelDef("c", "C", 1, emptyList(), listOf(ChSource("library", "Anime", "turns")), false)
        val now = 1_800_000_000.0
        val (short, _) = Channels.ensure(ch, null, null, now, lib, zone = zone)
        assertTrue(short.until < now + 72 * 3600)
        // Plex reads the guide about once a day: 72 hours are there, and half a day more so the next looks don't build again
        val (long, changed) = Channels.ensure(ch, short, null, now, lib, zone = zone, least = 72 * 3600.0)
        assertTrue(changed)
        assertTrue(long.until >= now + 84 * 3600)
        assertEquals(short.items.first(), long.items.first()) // the same schedule, only longer
        val (same, again) = Channels.ensure(ch, long, null, now + 6 * 3600, lib, zone = zone, least = 72 * 3600.0)
        assertFalse(again)
        assertEquals(long.until, same.until, 0.01)
        assertEquals(Channels.programmeHash(ch), long.hash) // nothing about the programme's fingerprint changed
    }
}
