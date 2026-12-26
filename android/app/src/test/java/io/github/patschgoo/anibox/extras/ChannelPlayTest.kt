package io.github.patschgoo.anibox.extras

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChannelPlayTest {
    private val brk = ChItem(1000.0, 1041.0, brk = listOf(ChPart("bbbbbbbbbbb1", 5.0), ChPart("aaaaaaaaaaa1", 30.0), ChPart("card:id", 6.0)), why = "show", nx = "Moon · Episode 1")

    @Test fun theBreakIsAtTheRightClip() {
        assertEquals(0, ChannelPlay.breakAt(brk, 1000.0)!!.index)
        val b = ChannelPlay.breakAt(brk, 1012.0)!!
        assertEquals(1, b.index)
        assertEquals(7.0, b.into, 0.01)
        assertEquals(1035.0, b.partEnd, 0.01)
        assertEquals(2, ChannelPlay.breakAt(brk, 1040.0)!!.index)
        assertEquals("id", ChannelPlay.cardFor(ChPart("card:id", 6.0), brk).kind)
        assertEquals("back", ChannelPlay.cardFor(ChPart("aaaaaaaaaaa1", 30.0), brk).kind) // a clip that isn't here
    }

    @Test fun pausingPutsYouBehindAndSeekingFollowsTheRules() {
        val free = ChannelClock(ChOptions())
        free.paused(60.0)
        assertEquals(60.0, free.lag, 0.01)
        assertNull(free.check(102.0, 100.0)) // a moment off: nothing
        assertNull(free.check(80.0, 100.0)) // went back 20 s: 20 s more behind
        assertEquals(80.0, free.lag, 0.01)
        val fix = free.check(300.0, 100.0)!! // forward past live: back to where the channel is
        assertEquals("ahead", fix.note)
        assertEquals(0.0, free.lag, 0.01)
        assertEquals(180.0, fix.to, 0.01) // live = where you were + how far behind
        val strict = ChannelClock(ChOptions(watch = ChWatch(seek = false)))
        assertEquals("noSeek", strict.check(160.0, 100.0)!!.note)
        assertNull(strict.check(92.0, 100.0)) // a stall counts as behind
        assertEquals(8.0, strict.lag, 0.01)
        assertEquals(ChSeekFix(100.0, "noSeek"), strict.check(70.0, 100.0))
    }

    @Test fun endedEarlyCatchesUpWhenBehind() {
        val c = ChannelClock(ChOptions())
        c.paused(100.0)
        assert(c.catchUp(40.0))
        assertEquals(60.0, c.lag, 0.01)
        val live = ChannelClock(ChOptions())
        assert(!live.catchUp(40.0)) // live: wait for what's next
        // Live and the file ends a moment early: on at once, that moment ahead of the channel (as the PC does),
        // so the next look at the schedule finds what comes after and not the finished item again.
        assert(live.catchUp(2.0))
        assertEquals(-2.0, live.lag, 0.01)
        assertEquals(1002.0, live.vnow(1000.0), 0.01)
        assert(live.catchUp(2.5)) // moments add up …
        assert(!live.clamp())     // … and past 3 seconds the clock is the channel's again
        assertEquals(0.0, live.lag, 0.01)
        c.paused(6 * 3600.0)
        assert(c.clamp())
        assertEquals(0.0, c.lag, 0.01)
    }

    @Test fun cardsAndTheLook() {
        val o = ChOptions(look = ChLook(title = true, upNext = true, tv = "scanlines"), late = ChLate(on = true, tv = "vhs"))
        val ep = ChItem(0.0, 1440.0, k = "a", t = "Kite Kings", l = "Episode 1")
        val next = ChItem(1440.0, 2880.0, k = "b", t = "Kite Kings", l = "Episode 2")
        assertEquals("Kite Kings · Episode 1", ChannelPlay.title(o, ep, 3.0))
        assertNull(ChannelPlay.title(o, ep, 10.0))
        assertEquals("upNext", ChannelPlay.nextCard(o, ep, next, 1420.0, 1440.0, false)!!.kind)
        assertNull(ChannelPlay.nextCard(o, ep, next, 1300.0, 1440.0, false))
        assertEquals("comingUp", ChannelPlay.nextCard(o, ep, brk, 1435.0, 1440.0, false)!!.kind)
        assertEquals("afterBreak", ChannelPlay.nextCard(o, ep, brk.copy(why = "mid"), 1435.0, 1440.0, false)!!.kind)
        assertEquals("vhs", ChannelPlay.tvLook(o, true))
        assertEquals("scanlines", ChannelPlay.tvLook(o, false))
        assertEquals(null, ChannelPlay.autoSkip(o, false))
        assertEquals(false, ChannelPlay.autoSkip(ChOptions(watch = ChWatch(skipOp = "never")), false))
        assertEquals(true, ChannelPlay.autoSkip(ChOptions(watch = ChWatch(skipEd = "always")), true))
    }
}
