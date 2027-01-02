package io.github.patschgoo.anibox.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.cast.TvNowRules
import io.github.patschgoo.anibox.cast.TvRemote
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import io.github.patschgoo.anibox.graph
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type

/**
 * 0.73.0: "Playing on TV" over the bottom bar while CastApp plays a queue from AniBox: the episode, the TV,
 * and buttons that control it (CastApp 4.10+). Tap the line for the seek bar and previous/next. With an
 * older CastApp only "Open CastApp" works (its casting card has the controls).
 */
@Composable
fun TvNowBar(modifier: Modifier = Modifier) {
    val s by TvRemote.now.collectAsState()
    if (!s.active) return
    val context = LocalContext.current
    // 0.76.0: AniBox's own casting always takes the controls (no "update CastApp" for it)
    val controls = remember(s.request, s.own) { s.own || TvRemote.canControl(context) }
    /** 0.76.0: "Open CastApp" only for CastApp's lists, and only with CastApp on this device. */
    val hasCastApp = remember(s.request, s.own) { !s.own && io.github.patschgoo.anibox.cast.TvCast.castApp(context) != null }
    /** 0.75.0: the skip time (Settings → Watching). */
    val skipS = remember { context.graph.settings.skipSeconds }
    var open by rememberSaveable { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(s.paused, s.waiting) {
        while (true) {
            now = SystemClock.elapsedRealtime()
            delay(1000)
        }
    }
    val pos = s.positionAt(now)
    // 0.81.0: Skip opening/ending/recap/preview on the TV, from the episode's marks (the PC's or found by sound)
    val found by io.github.patschgoo.anibox.player.SkipFinder.version.collectAsState()
    val marks = remember(s.key, found) {
        val lib = context.graph.sync.library.value
        lib?.episode(s.key)?.let { (sh, i) -> sh.episodes.getOrNull(i) }?.let { io.github.patschgoo.anibox.player.SkipFinder.marks(context, it) }.orEmpty()
    }
    val skip = if (controls && !s.waiting && s.durationMs > 0) TvNowRules.skipAt(marks, pos, s.durationMs) else null
    // skipped by itself when Watching's settings say so (once per part and episode, as in the player)
    val autoDone = remember(s.key) { mutableSetOf<Double>() }
    LaunchedEffect(skip) {
        val k = skip ?: return@LaunchedEffect
        val st = context.graph.settings
        val prefs = context.graph.sync.library.value?.prefs
        if (io.github.patschgoo.anibox.player.PlayerExtras.autoSkip(k, st.skipOpenings, st.skipEndings, autoDone,
                recaps = st.skipRecapPart(prefs), previews = st.skipPreviewPart(prefs))) {
            autoDone += k.start
            TvRemote.seekTo(context, TvNowRules.skipTo(k, s.durationMs))
        }
    }
    Column(
        modifier.fillMaxWidth().background(AniColors.s2).padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Row(Modifier.fillMaxWidth().clickable { open = !open }, verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Cast, null, tint = AniColors.acc, modifier = Modifier.size(20.dp))
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Text(
                    listOf(s.show, s.episode).filter { it.isNotEmpty() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium, color = AniColors.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                val where = if (s.device.isNotEmpty()) stringResource(R.string.tvr_on_tv, s.device) else stringResource(R.string.cast_playing)
                val state = when {
                    s.waiting -> stringResource(R.string.tvr_waiting)
                    s.durationMs > 0 -> TvNowRules.time(pos) + " / " + TvNowRules.time(s.durationMs)
                    else -> TvNowRules.time(pos)
                }
                Text("$where · $state", style = MaterialTheme.typography.labelSmall, color = AniColors.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (controls) {
                HoldBtn(if (skipS == 10) Icons.Filled.Replay10 else Icons.Filled.FastRewind, stringResource(R.string.tvr_back_n, skipS)) {
                    TvRemote.seekBy(context, -skipS * 1000L)
                }
                Btn(if (s.paused) Icons.Filled.PlayArrow else Icons.Filled.Pause, stringResource(if (s.paused) R.string.tvr_play else R.string.tvr_pause)) {
                    TvRemote.playPause(context)
                }
                HoldBtn(if (skipS == 10) Icons.Filled.Forward10 else Icons.Filled.FastForward, stringResource(R.string.tvr_fwd_n, skipS)) {
                    TvRemote.seekBy(context, skipS * 1000L)
                }
            }
            Btn(if (open) Icons.Filled.ExpandMore else Icons.Filled.ExpandLess, stringResource(R.string.tvr_more)) { open = !open }
        }
        if (skip != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End) {
                TextButton(onClick = { TvRemote.seekTo(context, TvNowRules.skipTo(skip, s.durationMs)) }) {
                    Text(stringResource(when (skip.kind) {
                        io.github.patschgoo.anibox.player.PlayerExtras.RECAP -> R.string.fillers_skip_recap
                        io.github.patschgoo.anibox.player.PlayerExtras.PREVIEW -> R.string.fillers_skip_preview
                        io.github.patschgoo.anibox.player.PlayerExtras.ENDING -> R.string.player_skip_ending
                        else -> R.string.player_skip_opening
                    }), color = AniColors.acc)
                }
            }
        }
        if (open) {
            if (controls) {
                if (s.durationMs > 0) {
                    var drag by remember { mutableFloatStateOf(-1f) }
                    Slider(
                        value = if (drag >= 0) drag else (pos.toFloat() / s.durationMs).coerceIn(0f, 1f),
                        onValueChange = { drag = it },
                        onValueChangeFinished = {
                            if (drag >= 0) TvRemote.seekTo(context, (drag * s.durationMs).toLong())
                            drag = -1f
                        },
                        colors = SliderDefaults.colors(thumbColor = AniColors.acc, activeTrackColor = AniColors.acc),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Btn(Icons.Filled.SkipPrevious, stringResource(R.string.tvr_previous)) { TvRemote.previous(context) }
                    Btn(Icons.Filled.SkipNext, stringResource(R.string.tvr_next)) { TvRemote.next(context) }
                    Btn(Icons.Filled.Close, stringResource(R.string.cast_stop)) { TvRemote.stop(context) }
                    if (hasCastApp) TextButton(onClick = { TvRemote.openCastApp(context) }) { Text(stringResource(R.string.tvr_open_castapp), color = AniColors.acc) }
                }
            } else {
                Text(stringResource(R.string.tvr_update_castapp), style = MaterialTheme.typography.bodySmall, color = AniColors.soft, modifier = Modifier.padding(vertical = 4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (hasCastApp) TextButton(onClick = { TvRemote.openCastApp(context) }) { Text(stringResource(R.string.tvr_open_castapp), color = AniColors.acc) }
                    TextButton(onClick = { TvRemote.ended() }) { Text(stringResource(R.string.tvr_hide), color = AniColors.soft) }
                }
            }
        }
    }
}

@Composable
private fun Btn(icon: ImageVector, label: String, onClick: () -> Unit) {
    IconButton(onClick = onClick) { Icon(icon, label, tint = AniColors.text) }
}

/**
 * 0.75.0: a tap jumps once; holding jumps again every [TvNowRules.HOLD_REPEAT_MS] until let go (the TV's player
 * can't scrub, so holding is repeated jumps).
 */
@Composable
private fun HoldBtn(icon: ImageVector, label: String, onJump: () -> Unit) {
    val scope = rememberCoroutineScope()
    val jump by rememberUpdatedState(onJump)
    /** 0.76.0: when a held remote key jumps next (TvNowRules.keyJump), 0 = not held. */
    var keyNextAt by remember { mutableLongStateOf(0L) }
    Box(
        Modifier.size(48.dp).clip(CircleShape).semantics(mergeDescendants = true) { role = Role.Button }
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    jump()
                    val repeat = scope.launch {
                        delay(TvNowRules.HOLD_FIRST_MS)
                        while (true) {
                            jump()
                            delay(TvNowRules.HOLD_REPEAT_MS)
                        }
                    }
                    tryAwaitRelease()
                    repeat.cancel()
                })
            }
            // a remote's OK: each press jumps; held, it repeats at the finger's pace (0.76.0: not at Android's key repeat)
            .onKeyEvent { ev ->
                val ok = ev.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER ||
                    ev.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_ENTER
                if (ok && ev.type == KeyEventType.KeyDown) {
                    TvNowRules.keyJump(ev.nativeKeyEvent.repeatCount, SystemClock.uptimeMillis(), keyNextAt)?.let { next ->
                        keyNextAt = next
                        jump()
                    }
                } else if (ok && ev.type == KeyEventType.KeyUp) {
                    keyNextAt = 0L
                }
                ok
            }
            .focusable(),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, tint = AniColors.text) }
}
