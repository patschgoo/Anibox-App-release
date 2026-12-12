package io.github.patschgoo.anibox.player

import android.view.KeyEvent

/** What a key on a TV remote, a keyboard or a headset does in the player. */
enum class PlayerKey { TOGGLE, PLAY, PAUSE, BACK, FORWARD, NEXT, PREVIOUS, SHOW, CLOSE }

/**
 * The player's keys (like the TV mockup: "OK pauses · Left and Right jump 10 seconds · Up and Down show these
 * buttons · Back closes"). Media keys always work. The arrows and OK only while the buttons are hidden: when
 * they show, the arrows move between them and OK presses the one with the white ring. Back is Android's own
 * (it closes the player, the place is kept).
 */
object PlayerKeys {
    /** Seconds one press of Left/Right, rewind or fast forward jumps by default (0.75.0: Settings → Watching → Skip time). */
    const val JUMP = 10.0

    /** The skip times to pick from (the PC offers the same). */
    val JUMPS = listOf(5, 10, 15, 30, 60)

    /** A saved skip time, or 10 when it isn't one of [JUMPS]. */
    fun cleanJump(v: Int): Int = if (v in JUMPS) v else 10

    fun map(keyCode: Int, controlsShown: Boolean): PlayerKey? = when (keyCode) {
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_SPACE -> PlayerKey.TOGGLE
        KeyEvent.KEYCODE_MEDIA_PLAY -> PlayerKey.PLAY
        KeyEvent.KEYCODE_MEDIA_PAUSE -> PlayerKey.PAUSE
        KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD, KeyEvent.KEYCODE_MEDIA_STEP_FORWARD -> PlayerKey.FORWARD
        KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD, KeyEvent.KEYCODE_MEDIA_STEP_BACKWARD -> PlayerKey.BACK
        KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_CHANNEL_UP -> PlayerKey.NEXT
        KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_CHANNEL_DOWN -> PlayerKey.PREVIOUS
        KeyEvent.KEYCODE_MEDIA_STOP -> PlayerKey.CLOSE
        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> if (controlsShown) null else PlayerKey.TOGGLE
        KeyEvent.KEYCODE_DPAD_LEFT -> if (controlsShown) null else PlayerKey.BACK
        KeyEvent.KEYCODE_DPAD_RIGHT -> if (controlsShown) null else PlayerKey.FORWARD
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_INFO ->
            if (controlsShown) null else PlayerKey.SHOW
        else -> null
    }

    /** 0.75.0: -1 for a key that rewinds when held (Left, rewind), 1 for fast-forward (Right, fast forward), else 0. */
    fun holdDirection(keyCode: Int): Int = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> -1
        KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> 1
        else -> 0
    }

    /** The remote's own rewind/fast-forward keys (they seek even while the buttons show). */
    fun isMediaSeek(keyCode: Int): Boolean =
        keyCode == KeyEvent.KEYCODE_MEDIA_REWIND || keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD

    /** OK on a remote, Enter on a keyboard. */
    fun isOk(keyCode: Int): Boolean =
        keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER

    /** "+30 s" / "−10 s" for the jumps added up while the remote's button is held. */
    fun jumpLabel(total: Double): String {
        val s = Math.round(total).toInt()
        return if (s >= 0) "+$s s" else "−${-s} s"
    }
}
