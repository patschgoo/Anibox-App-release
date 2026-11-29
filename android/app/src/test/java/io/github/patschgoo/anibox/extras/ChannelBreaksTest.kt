package io.github.patschgoo.anibox.extras

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/** Breaks on this device's schedule are made like the PC's (app/anibox/channelbreaks.py). */
class ChannelBreaksTest {
    private val zone = ZoneId.of("Europe/Berlin")

    private fun show(name: String, n: Int) = ChShow("Anime\\$name", name,
        (1..n).map { ChEpisode("Anime\\$name\\$name %02d.mkv".format(it), "Episode $it", "$name %02d.mkv".format(it)) })

    private val shows = listOf(show("Kite Kings", 3), show("Paper Sky", 4))
    private val clipList = listOf(ChClip("aaaaaaaaaaa1", "ad", 30.0, "a.mp4", false), ChClip("bbbbbbbbbbb1", "bumper", 5.0, "b.mp4", false),
        ChClip("ccccccccccc1", "id", 6.0, "c.mp4", false), ChClip("eeeeeeeeeee1", "signoff", 8.0, "e.mp4", false))

    private val lib = object : ChannelLibrary {
        override fun shows(src: ChSource) = shows.filter { src.kind != "show" || it.id == src.id }
        override fun length(show: ChShow, ep: ChEpisode) = 1440.0
        override fun label(src: ChSource) = src.id
        override fun clips() = clipList
    }

    // made by the PC (channels.py + channelbreaks.py) for the same channel, clips and episodes, from Mon 2 Nov 2026 17:00
    private val channelJson = """{"name": "Mix", "number": 1, "slots": [{"days": [0, 1, 2, 3, 4, 5, 6], "time": "20:00", "count": 2, "kind": "show", "id": "Anime\\Paper Sky", "mode": "order"}], "fill": [{"kind": "show", "id": "Anime\\Kite Kings", "mode": "order"}], "record": false, "breaks": {"mid": true, "shows": true, "len": 60, "fill": true, "ids": true, "signOn": true, "signOff": true}, "id": "29c3d941ed"}"""
    private val pcItems = """[{"s": 1793635200.0, "e": 1793635920.0, "k": "Anime\\Kite Kings\\Kite Kings 01.mkv", "to": 720.0}, {"s": 1793635920.0, "e": 1793635955.0, "brk": [{"c": "bbbbbbbbbbb1", "d": 5.0}, {"c": "aaaaaaaaaaa1", "d": 30.0}], "why": "mid"}, {"s": 1793635955.0, "e": 1793636675.0, "k": "Anime\\Kite Kings\\Kite Kings 01.mkv", "o": 720.0, "pt": 2}, {"s": 1793636675.0, "e": 1793637395.0, "k": "Anime\\Kite Kings\\Kite Kings 02.mkv", "to": 720.0}, {"s": 1793637395.0, "e": 1793637430.0, "brk": [{"c": "bbbbbbbbbbb1", "d": 5.0}, {"c": "aaaaaaaaaaa1", "d": 30.0}], "why": "mid"}, {"s": 1793637430.0, "e": 1793638150.0, "k": "Anime\\Kite Kings\\Kite Kings 02.mkv", "o": 720.0, "pt": 2}, {"s": 1793638150.0, "e": 1793638870.0, "k": "Anime\\Kite Kings\\Kite Kings 03.mkv", "to": 720.0}, {"s": 1793638870.0, "e": 1793638905.0, "brk": [{"c": "bbbbbbbbbbb1", "d": 5.0}, {"c": "aaaaaaaaaaa1", "d": 30.0}], "why": "mid"}, {"s": 1793638905.0, "e": 1793639625.0, "k": "Anime\\Kite Kings\\Kite Kings 03.mkv", "o": 720.0, "pt": 2}, {"s": 1793639625.0, "e": 1793640345.0, "k": "Anime\\Kite Kings\\Kite Kings 01.mkv", "to": 720.0}, {"s": 1793640345.0, "e": 1793640380.0, "brk": [{"c": "bbbbbbbbbbb1", "d": 5.0}, {"c": "aaaaaaaaaaa1", "d": 30.0}], "why": "mid"}, {"s": 1793640380.0, "e": 1793641100.0, "k": "Anime\\Kite Kings\\Kite Kings 01.mkv", "o": 720.0, "pt": 2}, {"s": 1793641100.0, "e": 1793641820.0, "k": "Anime\\Kite Kings\\Kite Kings 02.mkv", "to": 720.0}, {"s": 1793641820.0, "e": 1793641855.0, "brk": [{"c": "bbbbbbbbbbb1", "d": 5.0}, {"c": "aaaaaaaaaaa1", "d": 30.0}], "why": "mid"}, {"s": 1793641855.0, "e": 1793642575.0, "k": "Anime\\Kite Kings\\Kite Kings 02.mkv", "o": 720.0, "pt": 2}, {"s": 1793642575.0, "e": 1793643295.0, "k": "Anime\\Kite Kings\\Kite Kings 03.mkv", "to": 720.0}, {"s": 1793643295.0, "e": 1793643330.0, "brk": [{"c": "bbbbbbbbbbb1", "d": 5.0}, {"c": "aaaaaaaaaaa1", "d": 30.0}], "why": "mid"}, {"s": 1793643330.0, "e": 1793644050.0, "k": "Anime\\Kite Kings\\Kite Kings 03.mkv", "o": 720.0, "pt": 2}, {"s": 1793644050.0, "e": 1793644770.0, "k": "Anime\\Kite Kings\\Kite Kings 01.mkv", "to": 720.0}, {"s": 1793644770.0, "e": 1793644805.0, "brk": [{"c": "bbbbbbbbbbb1", "d": 5.0}, {"c": "aaaaaaaaaaa1", "d": 30.0}], "why": "mid"}, {"s": 1793644805.0, "e": 1793645525.0, "k": "Anime\\Kite Kings\\Kite Kings 01.mkv", "o": 720.0, "pt": 2}, {"s": 1793645525.0, "e": 1793646000.0, "brk": [{"c": "bbbbbbbbbbb1", "d": 5.0}, {"c": "aaaaaaaaaaa1", "d": 30.0}, {"c": "card:fill", "d": 434.0}, {"c": "ccccccccccc1", "d": 6.0}], "why": "fill"}, {"s": 1793646000.0, "e": 1793646720.0, "k": "Anime\\Paper Sky\\Paper Sky 01.mkv", "to": 720.0}, {"s": 1793646720.0, "e": 1793646755.0, "brk": [{"c": "bbbbbbbbbbb1", "d": 5.0}, {"c": "aaaaaaaaaaa1", "d": 30.0}], "why": "mid"}, {"s": 1793646755.0, "e": 1793647475.0, "k": "Anime\\Paper Sky\\Paper Sky 01.mkv", "o": 720.0, "pt": 2}, {"s": 1793647475.0, "e": 1793648195.0, "k": "Anime\\Paper Sky\\Paper Sky 02.mkv", "to": 720.0}, {"s": 1793648195.0, "e": 1793648230.0, "brk": [{"c": "bbbbbbbbbbb1", "d": 5.0}, {"c": "aaaaaaaaaaa1", "d": 30.0}], "why": "mid"}, {"s": 1793648230.0, "e": 1793648950.0, "k": "Anime\\Paper Sky\\Paper Sky 02.mkv", "o": 720.0, "pt": 2}, {"s": 1793648950.0, "e": 1793648991.0, "brk": [{"c": "bbbbbbbbbbb1", "d": 5.0}, {"c": "aaaaaaaaaaa1", "d": 30.0}, {"c": "ccccccccccc1", "d": 6.0}], "why": "show"}, {"s": 1793648991.0, "e": 1793649711.0, "k": "Anime\\Kite Kings\\Kite Kings 02.mkv", "to": 720.0}, {"s": 1793649711.0, "e": 1793649746.0, "brk": [{"c": "bbbbbbbbbbb1", "d": 5.0}, {"c": "aaaaaaaaaaa1", "d": 30.0}], "why": "mid"}, {"s": 1793649746.0, "e": 1793650466.0, "k": "Anime\\Kite Kings\\Kite Kings 02.mkv", "o": 720.0, "pt": 2}, {"s": 1793650466.0, "e": 1793651186.0, "k": "Anime\\Kite Kings\\Kite Kings 03.mkv", "to": 720.0}, {"s": 1793651186.0, "e": 1793651221.0, "brk": [{"c": "bbbbbbbbbbb1", "d": 5.0}, {"c": "aaaaaaaaaaa1", "d": 30.0}], "why": "mid"}, {"s": 1793651221.0, "e": 1793651941.0, "k": "Anime\\Kite Kings\\Kite Kings 03.mkv", "o": 720.0, "pt": 2}, {"s": 1793651941.0, "e": 1793652661.0, "k": "Anime\\Kite Kings\\Kite Kings 01.mkv", "to": 720.0}, {"s": 1793652661.0, "e": 1793652696.0, "brk": [{"c": "bbbbbbbbbbb1", "d": 5.0}, {"c": "aaaaaaaaaaa1", "d": 30.0}], "why": "mid"}, {"s": 1793652696.0, "e": 1793653416.0, "k": "Anime\\Kite Kings\\Kite Kings 01.mkv", "o": 720.0, "pt": 2}, {"s": 1793653416.0, "e": 1793654136.0, "k": "Anime\\Kite Kings\\Kite Kings 02.mkv", "to": 720.0}, {"s": 1793654136.0, "e": 1793654171.0, "brk": [{"c": "bbbbbbbbbbb1", "d": 5.0}, {"c": "aaaaaaaaaaa1", "d": 30.0}], "why": "mid"}]"""

    @Test fun theFingerprintWithBreaksIsThePcs() {
        val ch = Channels.parse(JSONObject(channelJson))!!
        assertEquals("dbe23cae02190f8d", Channels.programmeHash(ch))
        assertTrue(ch.options.breaks.mid && ch.options.breaks.signOff)
        assertEquals(60, ch.options.breaks.len)
    }

    @Test fun theScheduleWithBreaksIsThePcs() {
        val ch = Channels.parse(JSONObject(channelJson))!!
        val (st, _) = Channels.ensure(ch, null, null, 1793635200.0, lib, 36 * 3600.0, zone)
        val want = JSONArray(pcItems)
        for (i in 0 until want.length()) {
            val w = want.getJSONObject(i)
            val got = st.items[i]
            val at = "item $i"
            assertEquals(at, w.getDouble("s"), got.s, 0.05)
            assertEquals(at, w.getDouble("e"), got.e, 0.05)
            assertEquals(at, w.optString("k"), got.k)
            assertEquals(at, w.optBoolean("off"), got.off)
            assertEquals(at, w.optString("why"), got.why)
            val brk = w.optJSONArray("brk")
            assertEquals(at, brk?.let { b -> (0 until b.length()).map { ChPart(b.getJSONObject(it).getString("c"), b.getJSONObject(it).getDouble("d")) } }, got.brk)
            assertEquals(at, if (w.has("to")) w.getDouble("to") else null, got.to)
            assertEquals(at, if (w.has("o")) w.getDouble("o") else null, got.o)
            assertEquals(at, w.optInt("pt"), got.pt)
        }
    }

    @Test fun theGuideSeesNoBreaks() {
        val ch = Channels.parse(JSONObject(channelJson))!!
        val (st, _) = Channels.ensure(ch, null, null, 1793635200.0, lib, 36 * 3600.0, zone)
        val guide = ChannelBreaks.merged(st.items)
        assertTrue(guide.none { it.isBreak || it.pt == 2 || it.to != null })
        val first = guide.first()
        assertEquals("Anime\\Kite Kings\\Kite Kings 01.mkv", first.k)
        assertEquals(st.items[2].e, first.e, 0.01) // the first part, the break and the rest are one item
        // the player sees the break; the guide shows the episode
        val inBreak = st.items[1].s + 5
        assertTrue(Channels.now(ch, st, inBreak, lib, zone, raw = true).item!!.isBreak)
        assertEquals(first.k, Channels.now(ch, st, inBreak, lib, zone).item!!.k)
        assertEquals("Anime\\Kite Kings\\Kite Kings 02.mkv", Channels.now(ch, st, inBreak, lib, zone, raw = true).next!!.k)
    }

    @Test fun midPointTakesTheChapterNearestTheMiddle() {
        assertEquals(660.0, ChannelBreaks.midPoint(1440.0, listOf(0.0, 90.0, 660.0, 1320.0))!!, 0.01)
        assertEquals(720.0, ChannelBreaks.midPoint(1440.0, listOf(0.0, 90.0, 1320.0))!!, 0.01)
        assertNull(ChannelBreaks.midPoint(300.0, null))
    }

    @Test fun windowsWrapPastMidnight() {
        fun at(h: Int, m: Int) = java.time.LocalDateTime.of(2026, 11, 2, h, m).atZone(zone).toEpochSecond().toDouble()
        assertTrue(ChannelBreaks.inWindow(at(23, 30), "23:00", "05:00", zone))
        assertTrue(ChannelBreaks.inWindow(at(2, 0), "23:00", "05:00", zone))
        assertTrue(!ChannelBreaks.inWindow(at(12, 0), "23:00", "05:00", zone))
        assertTrue(ChannelBreaks.inWindow(at(12, 0), "", "", zone))
    }
}
