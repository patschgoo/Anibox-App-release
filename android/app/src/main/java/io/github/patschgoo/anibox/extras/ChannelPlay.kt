package io.github.patschgoo.anibox.extras

/*
 * Watching one of your channels on this device, with breaks and the look: the PC's channelplay.py rules, without
 * Android (the player in player/PlayerActivity.kt does the playing, ui/ChannelOverlay.kt the drawing).
 *
 * Your own clock ([ChannelClock.lag]): pausing (when the channel allows it), stalls and going back shift only you;
 * everything after then plays in full, that many seconds behind the channel, until "Back to live". A channel that
 * doesn't allow seeking puts you back where it is.
 */

/** A built-in card's kind (the texts are the app's strings): back | id | fill | signon | signoff | offair | clock | pause | wait. */
data class ChCard(val kind: String, val nx: String = "", val until: Double = 0.0)

/** The card at the bottom: [kind] comingUp | afterBreak | upNext; [at] when it starts (upNext). */
data class ChNextCard(val kind: String, val text: String, val at: Double = 0.0)

/** Where a break is: part [index] of [count], [part], [into] seconds into it, [partEnd] its end (channel clock). */
data class ChBreakAt(val index: Int, val count: Int, val part: ChPart, val into: Double, val partEnd: Double, val breakEnd: Double, val nx: String)

/** What happens after a check of the position: nothing, or seek to [to] (and say [note]: ahead | noSeek). */
data class ChSeekFix(val to: Double, val note: String)

class ChannelClock(private val opts: ChOptions) {
    companion object {
        const val MAX_LAG = 5 * 3600.0
        const val SEEK_SLACK = 4.0
    }

    /** Seconds behind the channel. */
    var lag = 0.0
        private set

    fun vnow(now: Double) = now - lag

    /** Paused for [dt] seconds: the channel goes on. */
    fun paused(dt: Double) { if (dt > 0) lag += dt }

    fun backToLive() { lag = 0.0 }

    /** Before tuning in: too far behind (the schedule keeps 6 hours) = back to live. Returns true when it went back. */
    fun clamp(): Boolean {
        if (lag < -3) lag = 0.0
        if (lag > MAX_LAG) { lag = 0.0; return true }
        return false
    }

    /**
     * What played ended [gap] seconds before its scheduled end: behind the channel, catch up that much. A part that
     * ends just a moment early goes on at once too, and your clock is then that moment ahead of the channel (never
     * more than 3 seconds, see [clamp]), like on the PC: at 0 the same, finished item would still be "on".
     */
    fun catchUp(gap: Double): Boolean {
        if (lag >= gap || gap < 3) { lag -= gap; return true }
        lag = 0.0
        return false
    }

    /**
     * While an episode plays: [pos] in the file, [expect] where the channel clock says it should be. A difference
     * means you went back or forward (or it stalled). Seeking allowed: your clock follows, never ahead of the
     * channel. Not allowed: back to where the channel is (a short stall just counts as behind).
     */
    fun check(pos: Double, expect: Double): ChSeekFix? {
        val diff = pos - expect
        if (Math.abs(diff) <= SEEK_SLACK) return null
        if (opts.watch.seek) {
            lag -= diff
            if (lag < 0) {
                val to = pos + lag
                lag = 0.0
                return ChSeekFix(maxOf(0.0, to), "ahead")
            }
            return null
        }
        if (diff > 0 || diff < -15) return ChSeekFix(maxOf(0.0, expect), "noSeek")
        lag -= diff // a stall: you're that much behind now
        return null
    }
}

object ChannelPlay {
    const val UP_NEXT = 30.0
    const val TEASER = 8.0
    const val TITLE_SECONDS = 6.0

    /** Where in [item] (a break) the channel clock [vnow] is. */
    fun breakAt(item: ChItem, vnow: Double): ChBreakAt? {
        val parts = item.brk?.takeIf { it.isNotEmpty() } ?: return null
        var t = item.s
        var n = 0
        while (n < parts.size - 1 && vnow - item.s >= (t - item.s) + parts[n].d) { t += parts[n].d; n++ }
        val p = parts[n]
        return ChBreakAt(n, parts.size, p, maxOf(0.0, vnow - t), minOf(item.e, t + p.d), item.e, item.nx)
    }

    /** The card for a part that has no clip here (or is a card): its kind and words. */
    fun cardFor(part: ChPart, item: ChItem): ChCard = ChCard(part.card?.takeIf { it in setOf("back", "id", "fill", "signon", "signoff") } ?: "back", item.nx, item.e)

    /** The old-TV look now: the late-night block's own, else the channel's (off | scanlines | vhs | 43). */
    fun tvLook(o: ChOptions, late: Boolean): String = if (late && o.late.on && o.late.tv != "off") o.late.tv else o.look.tv

    /** Openings/endings on this channel: true = skip by itself, false = never (no button), null = as the profile says. */
    fun autoSkip(o: ChOptions, ending: Boolean): Boolean? = when (if (ending) o.watch.skipEd else o.watch.skipOp) {
        "always" -> true
        "never" -> false
        else -> null
    }

    /** "Kite Kings · Episode 2". */
    fun line(item: ChItem): String = listOf(item.t, item.l).filter { it.isNotEmpty() }.joinToString(" · ")

    /** The show's name at the start of an episode (not its second part). */
    fun title(o: ChOptions, item: ChItem?, vnow: Double): String? =
        if (o.look.title && item != null && item.k.isNotEmpty() && item.pt != 2 && vnow - item.s in 0.0..TITLE_SECONDS) line(item) else null

    /** "Coming up" before a break, else "Up next" in an episode's last half minute. [end]: when what plays ends. */
    fun nextCard(o: ChOptions, item: ChItem?, after: ChItem?, vnow: Double, end: Double, paused: Boolean): ChNextCard? {
        if (item == null || item.k.isEmpty() || paused || after == null) return null
        val left = end - vnow
        if (after.isBreak && o.breaks.comingUp && left > 0 && left <= TEASER && after.nx.isNotEmpty()) {
            return ChNextCard(if (after.why == "mid") "afterBreak" else "comingUp", after.nx)
        }
        if (o.look.upNext && left > 0 && left <= UP_NEXT && after.k.isNotEmpty() && after.pt != 2) {
            return ChNextCard("upNext", line(after), after.s)
        }
        return null
    }

    /** A clip of [kind] (pause | offair | logo) for the screen, by the channel's pick first. */
    fun clipOf(clips: List<ChClip>, kind: String, want: String = "", picture: Boolean? = null): ChClip? =
        clips.firstOrNull { it.id == want && want.isNotEmpty() && (picture == null || it.picture == picture) }
            ?: clips.firstOrNull { it.kind == kind && (picture == null || it.picture == picture) }
}
