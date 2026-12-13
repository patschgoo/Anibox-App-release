package io.github.patschgoo.anibox.cast

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import io.github.patschgoo.anibox.cast.own.OwnCast
import io.github.patschgoo.anibox.debug.DebugLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 0.73.0: what plays on the TV now (from CastApp's PLAYBACK reports), for the "Playing on TV" bar and the
 * notification. The user's report (7 Dec): after "Am TV" nothing on the phone could control the video.
 */
data class TvNowState(
    val active: Boolean = false,
    /** The queue's request_id: CastApp 4.10+ takes controls for the queue with it (its "owner" key). */
    val request: String = "",
    val show: String = "",
    /** The episode that plays ("Episode 23 · Weregarurumon's Diner"), "" until CastApp says which. */
    val episode: String = "",
    val device: String = "",
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val paused: Boolean = false,
    /** Waiting for the TV: not started yet, or between two episodes. */
    val waiting: Boolean = true,
    /** SystemClock.elapsedRealtime() of [positionMs]. */
    val at: Long = 0,
    /** 0.76.0: AniBox's own casting plays this list (no CastApp involved). */
    val own: Boolean = false,
    /** 0.81.0: the library key of the episode that plays ("" until the TV says), for its Skip button. */
    val key: String = "",
) {
    /** Where it plays at [now], counted on from the last report while it plays. */
    fun positionAt(now: Long): Long {
        if (!active || paused || waiting || at == 0L) return positionMs
        val p = positionMs + (now - at).coerceAtLeast(0)
        return if (durationMs > 0) p.coerceAtMost(durationMs) else p
    }
}

/** The pure part: how a report or a button changes [TvNowState] (JVM tests in CastQueueTest). */
object TvNowRules {
    /** 0.75.0: holding back/forward on the bar: the first repeat after this long, then one jump each. */
    const val HOLD_FIRST_MS = 500L
    const val HOLD_REPEAT_MS = 700L

    fun started(request: String, show: String, now: Long, own: Boolean = false) = TvNowState(active = true, request = request, show = show, at = now, own = own)

    /**
     * 0.76.0: a remote's OK held on back/forward: Android repeats the key every ~50 ms; the bar jumps on the press
     * ([repeatCount] 0), then after [HOLD_FIRST_MS] and every [HOLD_REPEAT_MS], like holding the button with a finger.
     * Returns when the next jump is due ([nowMs]-based), or null when this key event doesn't jump.
     */
    fun keyJump(repeatCount: Int, nowMs: Long, nextAtMs: Long): Long? = when {
        repeatCount == 0 -> nowMs + HOLD_FIRST_MS
        nextAtMs in 1..nowMs -> nowMs + HOLD_REPEAT_MS
        else -> null
    }

    fun report(s: TvNowState, state: String, episode: String?, device: String?, positionMs: Long, durationMs: Long, now: Long, key: String? = null): TvNowState {
        if (!s.active) return s
        val base = s.copy(
            key = key?.takeIf { it.isNotEmpty() } ?: s.key,
            episode = episode?.takeIf { it.isNotEmpty() } ?: s.episode,
            device = device?.takeIf { it.isNotEmpty() } ?: s.device,
            durationMs = if (durationMs > 0) durationMs else s.durationMs,
        )
        return when (state) {
            "started", "resumed", "progress" -> base.copy(positionMs = positionMs, at = now, paused = false, waiting = false)
            "paused" -> base.copy(positionMs = positionMs, at = now, paused = true, waiting = false)
            // the next episode comes (or the list ends: then the service ends it)
            "stopped", "finished", "failed" -> base.copy(positionMs = positionMs, at = now, waiting = true)
            else -> s
        }
    }

    /** A button pressed here: shown at once, before the TV's next report says it. */
    fun pressed(s: TvNowState, button: String, now: Long, byMs: Long = 0, toMs: Long = 0): TvNowState = when (button) {
        PLAY_PAUSE -> s.copy(positionMs = s.positionAt(now), at = now, paused = !s.paused)
        SEEK_BY -> s.copy(positionMs = (s.positionAt(now) + byMs).coerceIn(0, if (s.durationMs > 0) s.durationMs else Long.MAX_VALUE), at = now)
        SEEK_TO -> s.copy(positionMs = toMs.coerceAtLeast(0), at = now)
        NEXT, PREVIOUS -> s.copy(waiting = true, positionMs = 0, at = now)
        else -> s
    }

    /**
     * 0.81.0: the opening, ending, recap or preview playing on the TV at [posMs] (the bar's Skip button), from the
     * episode's [marks] (the PC's or found by sound) plus the preview after the ending.
     */
    fun skipAt(marks: List<io.github.patschgoo.anibox.sync.SkipMark>, posMs: Long, durMs: Long): io.github.patschgoo.anibox.sync.SkipMark? {
        if (marks.isEmpty()) return null
        val all = io.github.patschgoo.anibox.player.PlayerExtras.withPreview(marks, durMs / 1000.0)
        return io.github.patschgoo.anibox.player.PlayerExtras.skipAt(all, posMs / 1000.0, io.github.patschgoo.anibox.player.PlayerExtras.ALL_KINDS)
    }

    /** Where Skip jumps to: the part's end, or the episode's last second when it runs to the end (the TV goes on). */
    fun skipTo(mark: io.github.patschgoo.anibox.sync.SkipMark, durMs: Long): Long =
        if (io.github.patschgoo.anibox.player.PlayerExtras.endingIsEnd(mark, durMs / 1000.0)) maxOf(0L, durMs - 1000) else (mark.end * 1000).toLong()

    const val PLAY_PAUSE = "PLAY_PAUSE"
    const val SEEK_BY = "SEEK_BY"
    const val SEEK_TO = "SEEK_TO"
    const val NEXT = "NEXT"
    const val PREVIOUS = "PREVIOUS"
    const val STOP = "STOP"

    /** "1:02:03" / "4:05". */
    fun time(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return if (s >= 3600) String.format(java.util.Locale.ROOT, "%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60) else String.format(java.util.Locale.ROOT, "%d:%02d", s / 60, s % 60)
    }
}

/** Sends the bar's buttons to CastApp, and holds what plays. */
object TvRemote {
    private val _now = MutableStateFlow(TvNowState())
    val now: StateFlow<TvNowState> = _now.asStateFlow()

    /** CastApp's versionCode from which it takes controls by request_id (4.10.0). */
    const val CONTROLS_FROM = 33L

    /** The player's cast button opens AniBox's main screen with this action (show, episode, at_ms). */
    const val ACTION_CAST_FROM_PLAYER = "io.github.patschgoo.anibox.CAST_FROM_PLAYER"
    private const val RECEIVER = "io.github.patschgoo.castapp.automation.AutomationReceiver"
    private const val PREFIX = "io.github.patschgoo.castapp.automation."

    fun started(request: String, show: String, own: Boolean = false) {
        _now.value = TvNowRules.started(request, show, SystemClock.elapsedRealtime(), own)
    }

    fun report(state: String, episode: String?, device: String?, positionMs: Long, durationMs: Long, key: String? = null) {
        _now.value = TvNowRules.report(_now.value, state, episode, device, positionMs, durationMs, SystemClock.elapsedRealtime(), key)
    }

    fun ended() {
        _now.value = TvNowState()
    }

    /** Whether this phone's CastApp takes the controls (4.10.0 or newer); else only "Open CastApp" works. */
    fun canControl(context: Context): Boolean {
        if (OwnCast.active) return true // 0.74.0: AniBox's own casting
        val pkg = TvCast.castApp(context) ?: return false
        return try {
            val info = context.packageManager.getPackageInfo(pkg, 0)
            val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
            code >= CONTROLS_FROM
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    fun playPause(context: Context) = press(context, TvNowRules.PLAY_PAUSE, "PLAY_PAUSE", own = { it.playPause() })
    fun seekBy(context: Context, ms: Long) = press(context, TvNowRules.SEEK_BY, "SEEK", byMs = ms, own = { it.seekBy(ms) }) { it.putExtra("by_ms", ms) }
    fun seekTo(context: Context, ms: Long) = press(context, TvNowRules.SEEK_TO, "SEEK", toMs = ms, own = { it.seekTo(ms) }) { it.putExtra("position_ms", ms) }
    fun next(context: Context) = press(context, TvNowRules.NEXT, "NEXT", own = { it.next() })
    fun previous(context: Context) = press(context, TvNowRules.PREVIOUS, "PREVIOUS", own = { it.previous() })

    /** Stops the TV and ends "Playing on TV" here. */
    fun stop(context: Context) {
        val own = OwnCast.session
        if (own != null && own.active) own.stop() else send(context, "STOP") {}
        ended()
    }

    /** CastApp's own screen (its casting card has the volume and the rest). */
    fun openCastApp(context: Context) {
        if (OwnCast.active) return
        val pkg = TvCast.castApp(context) ?: return
        try {
            context.packageManager.getLaunchIntentForPackage(pkg)?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        } catch (e: Exception) {
            DebugLog.w("cast", "Couldn't open CastApp", e)
        }
    }

    private fun press(
        context: Context, button: String, action: String, byMs: Long = 0, toMs: Long = 0,
        own: (io.github.patschgoo.anibox.cast.own.OwnCastSession) -> Unit = {}, extras: (Intent) -> Unit = {},
    ) {
        val session = OwnCast.session
        if (session != null && session.active) {
            own(session)
            DebugLog.i("cast", "TV control: $action (AniBox's own casting)")
        } else if (!send(context, action, extras)) return
        _now.value = TvNowRules.pressed(_now.value, button, SystemClock.elapsedRealtime(), byMs, toMs)
    }

    private fun send(context: Context, action: String, extras: (Intent) -> Unit): Boolean {
        val pkg = TvCast.castApp(context) ?: return false
        val request = _now.value.request.ifEmpty { return false }
        return try {
            val i = Intent(PREFIX + action).setClassName(pkg, RECEIVER).putExtra("request_id", request)
            extras(i)
            if (Build.VERSION.SDK_INT >= 34) {
                // CastApp checks on Android 14+ that the control comes from the app that started the list
                context.sendBroadcast(i, null, android.app.BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle())
            } else {
                context.sendBroadcast(i)
            }
            DebugLog.i("cast", "TV control: $action")
            true
        } catch (e: Exception) {
            DebugLog.w("cast", "Couldn't send $action to CastApp", e)
            false
        }
    }
}
