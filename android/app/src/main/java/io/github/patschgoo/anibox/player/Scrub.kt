package io.github.patschgoo.anibox.player

/**
 * 0.75.0: hold to rewind or fast-forward. While back/forward is held (the remote's Left/Right or its rewind/fast-forward
 * keys, or a long press on the left/right half of a phone's screen), the player pauses and the place moves on by
 * itself at 2×, then 4×, 8×, 16× and 32× the longer it is held; the picture follows by key frames ([MpvPlayer.seekFast]).
 * Letting go plays on from there (or stays paused when it was paused before). Pure, so it is tested on the JVM.
 */
class Scrub(start: Double, val dir: Int, private val duration: Double) {
    var at: Double = start.coerceIn(0.0, maxOf(0.0, duration - 1.0))
        private set
    var heldMs: Long = 0
        private set

    /** 2×, 4×, 8×, 16×, 32×: one step up after 1.5, 3, 5 and 8 seconds of holding. */
    val speed: Int get() = speedFor(heldMs)

    /** Moves on by [dtMs] of holding; returns the new place. */
    fun tick(dtMs: Long): Double {
        val dt = dtMs.coerceIn(0, 1000)
        heldMs += dt
        at = (at + dir * speedFor(heldMs) * dt / 1000.0).coerceIn(0.0, maxOf(0.0, duration - 1.0))
        return at
    }

    /** "◀◀ 4×" / "8× ▶▶". */
    fun label(): String = if (dir < 0) "◀◀ ${speed}×" else "${speed}× ▶▶"

    companion object {
        fun speedFor(heldMs: Long): Int = when {
            heldMs < 1500 -> 2
            heldMs < 3000 -> 4
            heldMs < 5000 -> 8
            heldMs < 8000 -> 16
            else -> 32
        }

        /** 0.76.0: a jump this recent may not be in the player's position yet. */
        const val JUMP_FRESH_MS = 1500L

        /**
         * 0.76.0: where a hold (or the next jump) starts: from the last jump's target when it was sent less than
         * [JUMP_FRESH_MS] ago ([jumpTarget] -1 = none), else from the player's [position]. A D-pad hold's first
         * press jumps, and its jump was lost when the hold started from the older position.
         */
        fun startFrom(position: Double, jumpTarget: Double, jumpAgeMs: Long): Double =
            if (jumpTarget >= 0 && jumpAgeMs in 0 until JUMP_FRESH_MS) jumpTarget else position

        /** How often the picture is moved while holding. */
        const val FRAME_MS = 250L
        const val TICK_MS = 50L
    }
}
