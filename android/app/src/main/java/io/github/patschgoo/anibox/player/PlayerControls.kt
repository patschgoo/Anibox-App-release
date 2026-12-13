package io.github.patschgoo.anibox.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Cast
import io.github.patschgoo.anibox.ui.NetImage
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.Forward5
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Replay30
import androidx.compose.material.icons.filled.Replay5
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.ui.AniColors
import io.github.patschgoo.anibox.ui.Field
import io.github.patschgoo.anibox.ui.Gap
import io.github.patschgoo.anibox.ui.HGap
import io.github.patschgoo.anibox.ui.PrimaryButton
import io.github.patschgoo.anibox.ui.QuietButton
import io.github.patschgoo.anibox.ui.clock
import io.github.patschgoo.anibox.ui.focusRing
import io.github.patschgoo.anibox.ui.LocalTv
import io.github.patschgoo.anibox.ui.ProgressLine
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Everything the player's controls show. */
data class PlayerUi(
    val title: String = "",
    val episode: String = "",
    val position: Double = 0.0,
    val duration: Double = 0.0,
    val paused: Boolean = false,
    val buffering: Boolean = false,
    val loading: Boolean = false,
    val controls: Boolean = true,
    val tracks: List<Track> = emptyList(),
    val decoder: String = "",
    val hasPrevious: Boolean = false,
    val hasNext: Boolean = false,
    /** Seconds until the next episode starts by itself, or null. */
    val countdown: Int? = null,
    val nextLabel: String = "",
    val finished: Boolean = false,
    val error: String? = null,
    /** A share that refused its sign-in: ask for its own user name and password. */
    val signInShare: String? = null,
    val signInHost: String? = null,
    /** On mobile data: [error] says how big the file is, and the panel asks before playing it. */
    val mobileAsk: Boolean = false,
    /** The opening or ending playing now ("Skip opening" shows), or null. */
    val skip: io.github.patschgoo.anibox.sync.SkipMark? = null,
    /** The next episode's title and picture for the Up next card. */
    val nextTitle: String = "",
    val nextImage: String = "",
    /** Several episodes started by themselves: ask before the next one. */
    val stillWatching: Boolean = false,
    /** The sleep timer: minutes chosen (0 off, [PlayerExtras.END_OF_EPISODE]) and minutes left. */
    val sleep: Int = 0,
    val sleepLeft: Int = 0,
    /** The sleep timer paused the episode. */
    val slept: Boolean = false,
    /** On a channel: nothing on air now (says until when and what comes next). */
    val offAir: String? = null,
    /** Keys for subtitles online are set up on this device. */
    val subsOnline: Boolean = false,
    /** The search for subtitles online, while its list shows. */
    val online: OnlineSubs? = null,
    /** 0.77.0: the episode's key when subtitles can be made from its speech here ("" = not for this one, e.g. a channel). */
    val speechKey: String = "",
    /** 0.77.0: the "Subtitles from speech" window is open. */
    val speechOpen: Boolean = false,
    /** Watching one of your channels: what it puts over the picture (breaks, the look, how far behind live). */
    val channel: ChannelScreen? = null,
    /** The second subtitle language (0.28.0): its code ("" = none set), the one/two switch, and whether this file has it. */
    val secondLang: String = "",
    val secondOn: Boolean = true,
    val secondAvailable: Boolean = false,
    /** "Playback info" over the picture: on/off, mpv's numbers (refreshed every second while on) and the hint. */
    val statsOn: Boolean = false,
    val stats: PlaybackStats? = null,
    val statsHint: PlaybackHint = PlaybackHint.NONE,
    /** The subtitle timing for this show (0.35.0; seconds, + = later), and whether the subtitle list offers it. */
    val subDelay: Double = 0.0,
    val subDelayOn: Boolean = false,
    /** 0.73.0: Play on TV works here (a Chromecast by AniBox itself or CastApp): the top bar has a cast button. */
    val canCast: Boolean = false,
    /** 0.76.0: counted up by the player when a hold must end (Home, screen off, focus lost): ends it like letting go. */
    val scrubStop: Int = 0,
)

/** Subtitles online for this episode: [results] null while searching; [problems] in words. */
data class OnlineSubs(
    val results: List<io.github.patschgoo.anibox.subs.SubResult>? = null,
    val problems: List<String> = emptyList(),
    val busy: Boolean = false,
)

interface PlayerControlActions {
    fun togglePause()
    fun seekTo(seconds: Double)
    fun seekBy(seconds: Double)
    fun toggleControls()
    fun showControls()
    fun next()
    fun previous()
    fun playNow()
    fun cancelCountdown()
    fun audio(track: Track)
    fun subtitle(track: Track?)
    fun close()
    fun retry()
    fun sendDebug() {}
    fun signIn(user: String, password: String)
    /** Play this (and the next episodes) on mobile data anyway, until the app closes. */
    fun playOnMobileData() {}
    /** Jump past the opening or ending playing now. */
    fun skip() {}
    /** "Still watching?" answered with yes: the next episode starts. */
    fun keepWatching() {}
    /** The sleep timer: minutes, [PlayerExtras.END_OF_EPISODE] or 0 (off). */
    fun setSleep(minutes: Int) {}
    /** Look for subtitles online for this episode. */
    fun findSubs() {}
    fun pickOnline(result: io.github.patschgoo.anibox.subs.SubResult) {}
    fun closeOnline() {}
    /** 0.77.0: the "Subtitles from speech" window. */
    fun openSpeech() {}
    fun closeSpeech() {}
    fun startSpeech() {}
    fun cancelSpeech() {}
    /** Subtitle timing: [seconds] more (+ = later), or 0.0 = back to on time; kept for this show on this device. */
    fun subDelayBy(seconds: Double) {}
    /** On a channel you're behind (paused, went back): to where the channel is now. */
    fun backToLive() {}
    /** The one/two switch for the second subtitle language. */
    fun setSecondSubs(on: Boolean) {}
    /** "Playback info" on or off (codec, decoding, dropped frames, network and buffer). */
    fun togglePlaybackInfo() {}
    /** 0.73.0: this episode to the TV from where it is now (the TV list picks the TV); the phone's player closes. */
    fun castToTv() {}
    /** 0.75.0: seconds one back/forward press jumps (Settings → Watching → Skip time). */
    fun jumpSeconds(): Double = PlayerKeys.JUMP
    /** 0.75.0: hold to rewind/fast-forward begins: pause and remember whether it played; false = no seeking here. */
    fun scrubStart(): Boolean = false
    /** The picture to the key frame near [seconds] while holding. */
    fun scrubTo(seconds: Double) {}
    /** Let go: exactly to [seconds], and play on if it played before. */
    fun scrubEnd(seconds: Double) {}
    /** 0.74.0: a small picture of the episode at [seconds] (seek previews), or null. */
    suspend fun preview(seconds: Double): android.graphics.Bitmap? = null
}

private enum class Picker { AUDIO, SUBS, SLEEP }

@Composable
fun PlayerControls(ui: PlayerUi, actions: PlayerControlActions) {
    var picker by rememberSaveable { mutableStateOf<Picker?>(null) }
    var seeking by remember { mutableStateOf<Float?>(null) }
    var seekHint by remember { mutableStateOf<String?>(null) }
    /** 0.74.0: the picture at the dragged place (seek previews). */
    var preview by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    val previewBucket = seeking?.let { (it / io.github.patschgoo.anibox.player.SeekPreview.BUCKET_S).toLong() }
    LaunchedEffect(previewBucket) {
        val at = seeking
        if (at == null) {
            preview = null
            return@LaunchedEffect
        }
        kotlinx.coroutines.delay(80) // dragging fast: only the place it rests on
        actions.preview(at.toDouble())?.let { preview = it.asImageBitmap() }
    }
    /** Jumps added up while the hint shows ("+40 s" after four quick presses). */
    var jumped by remember { mutableStateOf(0.0) }
    /** 0.75.0: the skip time (Settings → Watching) and hold to rewind/fast-forward. */
    val jumpS = remember { actions.jumpSeconds() }
    var scrub by remember { mutableStateOf<Scrub?>(null) }
    var scrubAt by remember { mutableStateOf(0.0) }
    var scrubLabel by remember { mutableStateOf("") }
    /** A long press on a phone ends with a tap too: that one doesn't show the buttons. */
    var justScrubbed by remember { mutableStateOf(false) }
    /** 0.76.0: where the last jump went (-1 = none) and when: a hold that follows it starts from there (Scrub.startFrom). */
    var jumpTarget by remember { mutableStateOf(-1.0) }
    var jumpAt by remember { mutableStateOf(0L) }
    val uiNow by rememberUpdatedState(ui)
    val scope = rememberCoroutineScope()
    /** Counts the remote's presses, so the buttons stay while it's being used. */
    var presses by remember { mutableStateOf(0) }
    val buttonsShown = ui.controls || ui.error != null
    val tv = LocalTv.current
    val rootFocus = remember { FocusRequester() }
    val primary = remember { FocusRequester() }

    // The controls hide by themselves after a few seconds of playing.
    LaunchedEffect(ui.controls, ui.paused, seeking, picker, presses) {
        if (ui.controls && !ui.paused && seeking == null && picker == null && ui.countdown == null && !ui.finished && ui.error == null && !ui.stillWatching) {
            delay(if (tv) 5000 else 4000)
            actions.toggleControls()
        }
    }
    LaunchedEffect(seekHint) {
        if (seekHint != null) {
            delay(if (tv) 1200 else 700)
            seekHint = null
            jumped = 0.0
        }
    }
    fun jump(by: Double) {
        val now = android.os.SystemClock.uptimeMillis()
        val base = Scrub.startFrom(uiNow.position, jumpTarget, now - jumpAt)
        jumpTarget = (base + by).coerceIn(0.0, maxOf(0.0, uiNow.duration))
        jumpAt = now
        actions.seekBy(by)
        jumped += by
        seekHint = PlayerKeys.jumpLabel(jumped)
    }
    fun startScrub(dir: Int) {
        val u = uiNow
        if (scrub != null || u.duration <= 0 || u.error != null || u.loading) return
        if (!actions.scrubStart()) return
        // 0.76.0: the first press's jump may not have reached the player's position yet
        val s = Scrub(Scrub.startFrom(u.position, jumpTarget, android.os.SystemClock.uptimeMillis() - jumpAt), dir, u.duration)
        jumpTarget = -1.0
        scrubAt = s.at
        scrubLabel = s.label()
        seekHint = null
        scrub = s
    }
    fun endScrub() {
        val s = scrub ?: return
        scrub = null
        justScrubbed = true
        actions.scrubEnd(s.at)
    }
    // 0.76.0: a hold ends like letting go when the player leaves the screen or loses focus, or when an error, a
    // list or loading comes up (the key's release may never arrive here then)
    LaunchedEffect(ui.scrubStop) { endScrub() }
    LaunchedEffect(ui.error, picker, ui.loading) {
        if (ui.error != null || picker != null || ui.loading) endScrub()
    }
    // While held: the place moves on, the picture follows a few times a second.
    LaunchedEffect(scrub) {
        val s = scrub ?: return@LaunchedEffect
        var sinceFrame = 0L
        while (scrub === s) {
            delay(Scrub.TICK_MS)
            scrubAt = s.tick(Scrub.TICK_MS)
            scrubLabel = s.label()
            sinceFrame += Scrub.TICK_MS
            if (sinceFrame >= Scrub.FRAME_MS) {
                sinceFrame = 0
                actions.scrubTo(s.at)
            }
        }
    }
    // The remote: hidden buttons -> the whole screen listens; shown -> the main button gets the white ring.
    val mode = when {
        ui.error != null -> if (ui.signInShare != null) "signin" else "error"
        ui.countdown != null -> "countdown"
        ui.stillWatching -> "still"
        ui.slept -> "slept"
        ui.finished -> "finished"
        else -> "playing"
    }
    LaunchedEffect(buttonsShown, mode) {
        if (buttonsShown && mode == "signin") return@LaunchedEffect // the user name box comes first
        repeat(5) {
            // The screen itself first (touch mode on phones: the buttons can't take focus, the screen can, so a
            // headset's play/pause still arrives), then the main button when the buttons show.
            val ok = runCatching {
                rootFocus.requestFocus()
                if (buttonsShown) primary.requestFocus()
            }.isSuccess
            if (ok) return@LaunchedEffect
            delay(60)
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { ev ->
                val code = ev.nativeKeyEvent.keyCode
                val held = PlayerKeys.holdDirection(code)
                if (scrub != null && held != 0) {
                    // holding: the repeats are the scrub, letting go ends it (0.76.0: also with a list or an error open)
                    if (ev.type == KeyEventType.KeyUp) endScrub()
                    return@onPreviewKeyEvent true
                }
                if (picker != null || ui.error != null) return@onPreviewKeyEvent false
                if (held != 0 && ev.type == KeyEventType.KeyDown && ev.nativeKeyEvent.repeatCount > 0 &&
                    (!buttonsShown || PlayerKeys.isMediaSeek(code))) {
                    startScrub(held)
                    return@onPreviewKeyEvent true
                }
                val key = PlayerKeys.map(code, buttonsShown)
                if (ev.type == KeyEventType.KeyDown) presses++
                if (key == null) return@onPreviewKeyEvent false
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent true // the release of a key handled here
                // The Skip button shows while the others are hidden: OK skips.
                if (ui.skip != null && !buttonsShown && key == PlayerKey.TOGGLE && PlayerKeys.isOk(ev.nativeKeyEvent.keyCode)) {
                    actions.skip()
                    return@onPreviewKeyEvent true
                }
                when (key) {
                    PlayerKey.TOGGLE -> {
                        if (!ui.paused) actions.showControls()
                        actions.togglePause()
                    }
                    PlayerKey.PLAY -> if (ui.paused) actions.togglePause()
                    PlayerKey.PAUSE -> if (!ui.paused) { actions.showControls(); actions.togglePause() }
                    PlayerKey.BACK -> jump(-jumpS)
                    PlayerKey.FORWARD -> jump(jumpS)
                    PlayerKey.NEXT -> if (ui.hasNext) actions.next()
                    PlayerKey.PREVIOUS -> if (ui.hasPrevious) actions.previous()
                    PlayerKey.SHOW -> actions.showControls()
                    PlayerKey.CLOSE -> actions.close()
                }
                true
            }
            .focusRequester(rootFocus)
            .focusable()
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = {
                        if (justScrubbed) justScrubbed = false else actions.toggleControls()
                    },
                    onDoubleTap = { o ->
                        if (o.x < size.width / 2f) {
                            actions.seekBy(-jumpS); seekHint = PlayerKeys.jumpLabel(-jumpS)
                        } else {
                            actions.seekBy(jumpS); seekHint = PlayerKeys.jumpLabel(jumpS)
                        }
                    },
                    // 0.75.0: hold the left half to rewind, the right half to fast-forward
                    onPress = { o ->
                        justScrubbed = false
                        val dir = if (o.x < size.width / 2f) -1 else 1
                        val hold = scope.launch {
                            delay(HOLD_MS)
                            startScrub(dir)
                        }
                        tryAwaitRelease()
                        hold.cancel()
                        endScrub()
                    },
                )
            },
    ) {
        ui.offAir?.let {
            Text(
                it,
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp, start = 24.dp, end = 24.dp)
                    .clip(RoundedCornerShape(12.dp)).background(Color.Black.copy(alpha = 0.6f)).padding(16.dp),
            )
        }
        val stats = ui.stats
        if (ui.statsOn && stats != null && ui.error == null) {
            PlaybackInfoOverlay(stats, ui.statsHint, Modifier.align(Alignment.TopStart).safeDrawingPadding().padding(start = 12.dp, top = 64.dp))
        }
        if (ui.loading || ui.buffering) {
            CircularProgressIndicator(Modifier.align(Alignment.Center).size(48.dp), color = AniColors.acc, strokeWidth = 3.dp)
        }
        // 0.75.0: holding back/forward: the speed and where it is, with the bar at the bottom.
        if (scrub != null && ui.duration > 0) {
            Text(
                scrubLabel,
                style = MaterialTheme.typography.headlineSmall,
                color = Color.White,
                modifier = Modifier.align(Alignment.Center).clip(RoundedCornerShape(12.dp)).background(Color.Black.copy(alpha = 0.5f)).padding(14.dp),
            )
            if (!buttonsShown) {
                Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 48.dp, vertical = 27.dp)) {
                    ProgressLine((scrubAt / ui.duration).toFloat(), Modifier.fillMaxWidth())
                    Gap(6)
                    Text(clock(scrubAt) + " / " + clock(ui.duration), style = MaterialTheme.typography.labelMedium, color = Color.White)
                }
            }
        }
        seekHint?.let {
            Text(
                it,
                style = MaterialTheme.typography.headlineSmall,
                color = Color.White,
                modifier = Modifier.align(Alignment.Center).clip(RoundedCornerShape(12.dp)).background(Color.Black.copy(alpha = 0.5f)).padding(14.dp),
            )
            // Buttons hidden (the remote's jumps): where in the episode, at the bottom.
            if (!buttonsShown && ui.duration > 0) {
                Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 48.dp, vertical = 27.dp)) {
                    ProgressLine((ui.position / ui.duration).toFloat(), Modifier.fillMaxWidth())
                    Gap(6)
                    Text(clock(ui.position) + " / " + clock(ui.duration), style = MaterialTheme.typography.labelMedium, color = Color.White)
                }
            }
        }
        AnimatedVisibility(ui.controls || ui.error != null, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {

            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)).safeDrawingPadding()) {
                // top: back, title, tracks
                Row(Modifier.align(Alignment.TopStart).fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(modifier = Modifier.focusRing(24.dp), onClick = actions::close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back), tint = Color.White) }
                    Column(Modifier.weight(1f)) {
                        Text(ui.title, style = MaterialTheme.typography.titleMedium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (ui.episode.isNotEmpty()) {
                            Text(ui.episode, style = MaterialTheme.typography.bodySmall, color = AniColors.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    ui.channel?.let { ch ->
                        ch.breakInfo?.let { (i, of, left) ->
                            Text(stringResource(R.string.chb_break, i, of, left), style = MaterialTheme.typography.labelMedium, color = AniColors.soft,
                                modifier = Modifier.padding(horizontal = 8.dp))
                        }
                        if (ch.behind >= 10) {
                            Text(stringResource(R.string.chb_behind, behindText(ch.behind)), style = MaterialTheme.typography.labelMedium, color = AniColors.soft,
                                modifier = Modifier.padding(horizontal = 8.dp))
                            TextButton(onClick = actions::backToLive, modifier = Modifier.focusRing(20.dp)) {
                                Text(stringResource(R.string.chb_back_to_live), color = AniColors.acc)
                            }
                        }
                    }
                    // Sound and subtitles say what is picked, so nobody has to open them to find out.
                    val sound = ui.tracks.firstOrNull { it.type == "audio" && it.selected }?.short
                    val subs = ui.tracks.filter { it.type == "sub" }
                    TrackButton(Icons.Filled.Audiotrack, stringResource(R.string.player_audio), sound, enabled = ui.tracks.any { it.type == "audio" }) { picker = Picker.AUDIO }
                    TrackButton(
                        Icons.Filled.Subtitles,
                        stringResource(R.string.player_subtitles),
                        if (subs.isEmpty()) null else subs.firstOrNull { it.selected }?.short ?: stringResource(R.string.player_subs_off),
                        enabled = ui.tracks.isNotEmpty(),
                    ) { picker = Picker.SUBS }
                    if (ui.sleep != 0) {
                        Text(
                            if (ui.sleep == PlayerExtras.END_OF_EPISODE) stringResource(R.string.player_sleep_end_short) else stringResource(R.string.player_sleep_left, ui.sleepLeft),
                            style = MaterialTheme.typography.labelMedium,
                            color = AniColors.acc,
                        )
                    }
                    if (ui.canCast) {
                        IconButton(modifier = Modifier.focusRing(24.dp), onClick = actions::castToTv) {
                            Icon(Icons.Filled.Cast, stringResource(R.string.player_cast), tint = Color.White)
                        }
                    }
                    IconButton(modifier = Modifier.focusRing(24.dp), onClick = actions::togglePlaybackInfo) {
                        Icon(Icons.Filled.Info, stringResource(R.string.pinfo_toggle), tint = if (ui.statsOn) AniColors.acc else Color.White)
                    }
                    IconButton(modifier = Modifier.focusRing(24.dp), onClick = { picker = Picker.SLEEP }) {
                        Icon(Icons.Filled.Bedtime, stringResource(R.string.player_sleep), tint = if (ui.sleep != 0) AniColors.acc else Color.White)
                    }
                }
                // middle: previous, back 10, play/pause, forward 10, next
                if (ui.error == null && ui.countdown == null && !ui.finished && !ui.stillWatching && !ui.slept) {
                    Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                        RoundButton(Icons.Filled.SkipPrevious, stringResource(R.string.player_previous), enabled = ui.hasPrevious, onClick = actions::previous)
                        RoundButton(backIcon(jumpS), stringResource(R.string.player_back_n, jumpS.toInt())) { jump(-jumpS) }
                        RoundButton(
                            if (ui.paused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                            stringResource(if (ui.paused) R.string.common_play else R.string.player_pause),
                            big = true,
                            modifier = Modifier.focusRequester(primary),
                            onClick = actions::togglePause,
                        )
                        RoundButton(forwardIcon(jumpS), stringResource(R.string.player_forward_n, jumpS.toInt())) { jump(jumpS) }
                        RoundButton(Icons.Filled.SkipNext, stringResource(R.string.player_next), enabled = ui.hasNext, onClick = actions::next)
                    }
                }
                // the end of the episode, or a problem
                Column(Modifier.align(Alignment.Center).widthIn(max = 460.dp).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    when {
                        ui.error != null -> ErrorPanel(ui, actions, Modifier.focusRequester(primary))
                        ui.countdown != null -> UpNextCard(ui, actions, Modifier.focusRequester(primary))
                        ui.stillWatching -> {
                            Text(stringResource(R.string.player_still_watching), style = MaterialTheme.typography.titleLarge, color = Color.White)
                            Gap(4)
                            Text(stringResource(R.string.player_still_watching_note, ui.nextLabel), style = MaterialTheme.typography.bodyMedium, color = AniColors.soft)
                            Gap(14)
                            io.github.patschgoo.anibox.ui.ButtonRow { // 0.84.0: wraps ("Aufhören" was squeezed)
                                PrimaryButton(stringResource(R.string.player_keep_watching), Modifier.focusRequester(primary), onClick = actions::keepWatching)
                                QuietButton(stringResource(R.string.player_stop), onClick = actions::close)
                            }
                        }
                        ui.slept -> {
                            Text(stringResource(R.string.player_slept), style = MaterialTheme.typography.titleMedium, color = Color.White)
                            Gap(12)
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                PrimaryButton(stringResource(R.string.player_continue), Modifier.focusRequester(primary), onClick = actions::togglePause)
                                QuietButton(stringResource(R.string.common_close), onClick = actions::close)
                            }
                        }
                        ui.finished -> {
                            Text(
                                if (ui.nextLabel.isNotEmpty()) stringResource(R.string.player_finished_next, ui.nextLabel) else stringResource(R.string.player_last),
                                style = MaterialTheme.typography.titleMedium,
                                color = Color.White,
                            )
                            Gap(12)
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (ui.nextLabel.isNotEmpty()) {
                                    PrimaryButton(stringResource(R.string.player_play_next), Modifier.focusRequester(primary), onClick = actions::playNow)
                                    QuietButton(stringResource(R.string.common_close), onClick = actions::close)
                                } else {
                                    QuietButton(stringResource(R.string.common_close), Modifier.focusRequester(primary), onClick = actions::close)
                                }
                            }
                        }
                    }
                }
                // bottom: the seek bar with the times
                if (ui.error == null && ui.duration > 0) {
                    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                        val shown = seeking?.toDouble() ?: (if (scrub != null) scrubAt else ui.position)
                        val img = preview
                        if (seeking != null && img != null && ui.duration > 0) {
                            val frac = (shown / ui.duration).toFloat().coerceIn(0f, 1f)
                            Box(Modifier.fillMaxWidth()) {
                                Column(Modifier.align(androidx.compose.ui.BiasAlignment(frac * 2f - 1f, 0f)), horizontalAlignment = Alignment.CenterHorizontally) {
                                    androidx.compose.foundation.Image(
                                        img, contentDescription = null,
                                        modifier = Modifier.width(160.dp).clip(RoundedCornerShape(8.dp)).border(1.dp, Color.White.copy(alpha = 0.6f), RoundedCornerShape(8.dp)),
                                    )
                                    Text(clock(shown), style = MaterialTheme.typography.labelMedium, color = Color.White)
                                }
                            }
                        }
                        Slider(
                            value = (shown / ui.duration).toFloat().coerceIn(0f, 1f),
                            onValueChange = { seeking = (it * ui.duration).toFloat() },
                            onValueChangeFinished = {
                                seeking?.let { actions.seekTo(it.toDouble()) }
                                seeking = null
                            },
                            colors = SliderDefaults.colors(thumbColor = AniColors.acc, activeTrackColor = AniColors.acc, inactiveTrackColor = Color.White.copy(alpha = 0.25f)),
                            // The remote on the bar: Left/Right jump 10 seconds (not 1 % of the episode).
                            modifier = Modifier.focusRing(14.dp, inset = true).onPreviewKeyEvent { ev ->
                                val dir = when (ev.nativeKeyEvent.keyCode) {
                                    android.view.KeyEvent.KEYCODE_DPAD_LEFT -> -1
                                    android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> 1
                                    else -> return@onPreviewKeyEvent false
                                }
                                if (ev.type == KeyEventType.KeyDown) {
                                    if (ev.nativeKeyEvent.repeatCount > 0) startScrub(dir) else jump(dir * jumpS)
                                }
                                true
                            },
                        )
                        Row(Modifier.fillMaxWidth()) {
                            Text(clock(shown), style = MaterialTheme.typography.labelMedium, color = Color.White)
                            Box(Modifier.weight(1f))
                            Text(stringResource(R.string.home_min_left, clock(ui.duration - shown)), style = MaterialTheme.typography.labelMedium, color = Color.White)
                        }
                        if (tv) {
                            Gap(6)
                            Text(stringResource(R.string.player_tv_hint, jumpS.toInt()), style = MaterialTheme.typography.labelMedium, color = AniColors.soft)
                        }
                    }
                }
            }
        }
        val skip = ui.skip
        if (skip != null && ui.error == null && ui.countdown == null && !ui.finished && !ui.stillWatching) {
            SkipButton(
                ending = skip.kind == PlayerExtras.ENDING,
                kind = skip.kind,
                highlighted = tv && !buttonsShown,
                modifier = Modifier.align(Alignment.BottomEnd).safeDrawingPadding().padding(end = 24.dp, bottom = if (buttonsShown) 110.dp else 32.dp),
                onClick = actions::skip,
            )
        }
    }
    when (picker) {
        Picker.AUDIO -> TrackDialog(stringResource(R.string.player_audio), ui.tracks.filter { it.type == "audio" }, allowOff = false, onPick = { t ->
            picker = null
            t?.let(actions::audio)
        }) { picker = null }
        Picker.SUBS -> TrackDialog(stringResource(R.string.player_subtitles), ui.tracks.filter { it.type == "sub" }, allowOff = true, onPick = { t ->
            picker = null
            actions.subtitle(t)
        }, onFind = if (ui.subsOnline) { { picker = null; actions.findSubs() } } else null,
            onSpeech = if (ui.speechKey.isNotEmpty()) { { picker = null; actions.openSpeech() } } else null,
            second = if (ui.secondLang.isNotEmpty() && ui.secondAvailable) (ui.secondLang to ui.secondOn) else null,
            onSecond = actions::setSecondSubs,
            delay = if (ui.subDelayOn) ui.subDelay else null, onDelay = actions::subDelayBy) { picker = null }
        Picker.SLEEP -> SleepDialog(ui.sleep, onPick = { m ->
            picker = null
            actions.setSleep(m)
        }) { picker = null }
        null -> {}
    }
    ui.online?.let { OnlineSubsDialog(it, actions) }
    if (ui.speechOpen) SpeechDialog(ui.speechKey, actions)
}

/** "4 min" / "1 h 05 min" / "40 s". */
internal fun behindText(seconds: Int): String = when {
    seconds < 60 -> "$seconds s"
    seconds < 3600 -> "${seconds / 60} min"
    else -> "%d h %02d min".format(seconds / 3600, seconds / 60 % 60)
}

/** The list of subtitles found online: pick one and it's downloaded and shown. */
@Composable
private fun OnlineSubsDialog(o: OnlineSubs, actions: PlayerControlActions) {
    AlertDialog(
        onDismissRequest = actions::closeOnline,
        title = { Text(stringResource(R.string.subs_online_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val list = o.results
                if (list == null || o.busy) {
                    CircularProgressIndicator(Modifier.size(28.dp), color = AniColors.acc, strokeWidth = 2.dp)
                    Gap(6)
                }
                for (p in o.problems) Text(p, style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
                if (list != null && list.isEmpty() && o.problems.isEmpty()) Text(stringResource(R.string.subs_online_none), color = AniColors.muted, style = MaterialTheme.typography.bodyMedium)
                for (r in list.orEmpty()) {
                    Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing(8.dp, inset = true).clickable(enabled = !o.busy) { actions.pickOnline(r) }.padding(vertical = 6.dp)) {
                        Text(r.name, style = MaterialTheme.typography.bodyMedium, color = AniColors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val site = if (r.provider == "jimaku") "Jimaku" else "OpenSubtitles"
                        Text(listOf(r.lang.uppercase(), r.format.uppercase(), site, r.note).filter { it.isNotEmpty() }.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                    }
                }
            }
        },
        confirmButton = { TextButton(modifier = Modifier.focusRing(20.dp), onClick = actions::closeOnline) { Text(stringResource(R.string.common_close)) } },
        containerColor = AniColors.s1,
    )
}

/**
 * 0.77.0: subtitles made from this episode's speech on this device: the model (quick/better), original language or
 * English, Start, then the percent with Stop. Done = the new subtitles are on.
 */
@Composable
private fun SpeechDialog(key: String, actions: PlayerControlActions) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val st by io.github.patschgoo.anibox.speech.SpeechSubs.state.collectAsState()
    var model by remember { mutableStateOf(io.github.patschgoo.anibox.speech.SpeechSubs.modelId(context)) }
    var english by remember { mutableStateOf(io.github.patschgoo.anibox.speech.SpeechSubs.english(context)) }
    val mine = st.key == key
    val other = st.key.isNotEmpty() && !mine && io.github.patschgoo.anibox.speech.SpeechSubs.busy
    val phase = if (mine) st.phase else io.github.patschgoo.anibox.speech.SpeechSubs.Phase.IDLE
    val running = phase == io.github.patschgoo.anibox.speech.SpeechSubs.Phase.DOWNLOADING || phase == io.github.patschgoo.anibox.speech.SpeechSubs.Phase.LISTENING
    AlertDialog(
        onDismissRequest = actions::closeSpeech,
        title = { Text(stringResource(R.string.speech_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                when {
                    other -> Text(stringResource(R.string.speech_busy_other, st.title), style = MaterialTheme.typography.bodyMedium, color = AniColors.soft)
                    running -> {
                        Text(
                            stringResource(if (phase == io.github.patschgoo.anibox.speech.SpeechSubs.Phase.DOWNLOADING) R.string.speech_note_downloading else R.string.speech_note_listening),
                            style = MaterialTheme.typography.bodyMedium, color = AniColors.text,
                        )
                        Gap(8)
                        androidx.compose.material3.LinearProgressIndicator(progress = { st.fraction }, modifier = Modifier.fillMaxWidth(), color = AniColors.acc)
                        Gap(4)
                        Text("${(st.fraction * 100).toInt()} %", style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                        Gap(6)
                        Text(stringResource(R.string.speech_keeps_going), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                    }
                    phase == io.github.patschgoo.anibox.speech.SpeechSubs.Phase.DONE ->
                        Text(stringResource(R.string.speech_done), style = MaterialTheme.typography.bodyMedium, color = AniColors.text)
                    else -> {
                        if (phase == io.github.patschgoo.anibox.speech.SpeechSubs.Phase.FAILED) {
                            Text(st.error.orEmpty(), style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
                            Gap(8)
                        }
                        Text(stringResource(R.string.speech_intro), style = MaterialTheme.typography.bodyMedium, color = AniColors.soft)
                        Gap(10)
                        Text(stringResource(R.string.speech_model), style = MaterialTheme.typography.labelLarge, color = AniColors.text)
                        for ((id, label) in listOf("base" to R.string.speech_model_base, "small" to R.string.speech_model_small)) {
                            TrackRow(stringResource(label), model == id) {
                                model = id
                                io.github.patschgoo.anibox.speech.SpeechSubs.setModel(context, id)
                            }
                        }
                        Gap(6)
                        Text(stringResource(R.string.speech_language), style = MaterialTheme.typography.labelLarge, color = AniColors.text)
                        TrackRow(stringResource(R.string.speech_language_spoken), !english) {
                            english = false
                            io.github.patschgoo.anibox.speech.SpeechSubs.setEnglish(context, false)
                        }
                        TrackRow(stringResource(R.string.speech_language_english), english) {
                            english = true
                            io.github.patschgoo.anibox.speech.SpeechSubs.setEnglish(context, true)
                        }
                    }
                }
            }
        },
        confirmButton = {
            when {
                running -> TextButton(modifier = Modifier.focusRing(20.dp), onClick = actions::cancelSpeech) { Text(stringResource(R.string.speech_stop)) }
                other || phase == io.github.patschgoo.anibox.speech.SpeechSubs.Phase.DONE -> {}
                else -> TextButton(modifier = Modifier.focusRing(20.dp), onClick = actions::startSpeech) { Text(stringResource(R.string.speech_start)) }
            }
        },
        dismissButton = { TextButton(modifier = Modifier.focusRing(20.dp), onClick = actions::closeSpeech) { Text(stringResource(R.string.common_close)) } },
        containerColor = AniColors.s1,
    )
}

/** The Up next card at the end of an episode: picture, title, countdown, Play now / Cancel. */
@Composable
private fun UpNextCard(ui: PlayerUi, actions: PlayerControlActions, primaryFocus: Modifier) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.clip(shape).background(AniColors.s1.copy(alpha = 0.94f)).border(1.dp, AniColors.line2, shape).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (ui.nextImage.isNotEmpty()) {
            NetImage(ui.nextImage, Modifier.width(150.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)))
            HGap(14)
        }
        Column {
            Text(stringResource(R.string.player_up_next_in, ui.countdown ?: 0), style = MaterialTheme.typography.labelMedium, color = AniColors.acc)
            Gap(2)
            Text(ui.nextLabel, style = MaterialTheme.typography.titleMedium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (ui.nextTitle.isNotEmpty()) {
                Text(ui.nextTitle, style = MaterialTheme.typography.bodySmall, color = AniColors.soft, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Gap(10)
            io.github.patschgoo.anibox.ui.ButtonRow { // 0.84.0: wraps ("Abbrechen" was squeezed)
                PrimaryButton(stringResource(R.string.player_play_now), primaryFocus, onClick = actions::playNow)
                QuietButton(stringResource(R.string.common_cancel), onClick = actions::cancelCountdown)
            }
        }
    }
}

/** "Skip opening" / "Skip ending": on a TV with the other buttons hidden it wears the white ring (OK skips). */
@Composable
private fun SkipButton(ending: Boolean, highlighted: Boolean, modifier: Modifier, onClick: () -> Unit, kind: String = "") {
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier
            .focusRing(12.dp)
            .clip(shape)
            .background(Color.Black.copy(alpha = 0.7f))
            .border(if (highlighted) 3.dp else 1.dp, if (highlighted) Color.White else Color.White.copy(alpha = 0.4f), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val label = when (kind) {
            PlayerExtras.RECAP -> R.string.fillers_skip_recap
            PlayerExtras.PREVIEW -> R.string.fillers_skip_preview
            else -> if (ending) R.string.player_skip_ending else R.string.player_skip_opening
        }
        Text(stringResource(label), style = MaterialTheme.typography.labelLarge, color = Color.White)
        HGap(6)
        Icon(Icons.Filled.SkipNext, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun SleepDialog(current: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.player_sleep)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                TrackRow(stringResource(R.string.player_sleep_off), current == 0) { onPick(0) }
                for (m in PlayerExtras.SLEEP_CHOICES) TrackRow(stringResource(R.string.player_sleep_minutes, m), current == m) { onPick(m) }
                TrackRow(stringResource(R.string.player_sleep_end), current == PlayerExtras.END_OF_EPISODE) { onPick(PlayerExtras.END_OF_EPISODE) }
            }
        },
        confirmButton = { TextButton(modifier = Modifier.focusRing(20.dp), onClick = onDismiss) { Text(stringResource(R.string.common_close)) } },
        containerColor = AniColors.s1,
    )
}

/** A top-bar button with its icon and, when there's something picked, its name next to it ("Japanese", "German · Full", "Off"). */
@Composable
private fun TrackButton(icon: androidx.compose.ui.graphics.vector.ImageVector, what: String, picked: String?, enabled: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    Row(
        Modifier
            .focusRing(24.dp)
            .clip(shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, what, tint = if (enabled) Color.White else Color.White.copy(alpha = 0.38f))
        if (picked != null && enabled) {
            HGap(6)
            Text(picked, style = MaterialTheme.typography.labelMedium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 120.dp))
        }
    }
}

@Composable
private fun ErrorPanel(ui: PlayerUi, actions: PlayerControlActions, retryFocus: Modifier) {
    Column(
        Modifier.clip(RoundedCornerShape(14.dp)).background(AniColors.s1).padding(18.dp).verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.Start,
    ) {
        Text(ui.error ?: "", style = MaterialTheme.typography.bodyMedium, color = AniColors.text)
        if (ui.signInShare != null) {
            var user by rememberSaveable { mutableStateOf("") }
            var password by rememberSaveable { mutableStateOf("") }
            Gap(10)
            Text(stringResource(R.string.player_share_signin, ui.signInShare), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            Gap(8)
            Field(user, { user = it }, stringResource(R.string.setup_user), "")
            Gap(8)
            androidx.compose.material3.OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text(stringResource(R.string.setup_password)) },
                singleLine = true,
                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
                colors = io.github.patschgoo.anibox.ui.fieldColors(),
            )
            Gap(12)
            PrimaryButton(stringResource(R.string.setup_connect)) { actions.signIn(user, password) }
        } else if (ui.mobileAsk) {
            Gap(12)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PrimaryButton(stringResource(R.string.player_play_on_mobile), retryFocus, onClick = actions::playOnMobileData)
                QuietButton(stringResource(R.string.common_close), onClick = actions::close)
            }
        } else {
            Gap(12)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PrimaryButton(stringResource(R.string.common_try_again), retryFocus, onClick = actions::retry)
                QuietButton(stringResource(R.string.common_close), onClick = actions::close)
            }
            Gap(10)
            QuietButton(stringResource(R.string.debug_send), onClick = actions::sendDebug)
        }
    }
}

/** 0.75.0: how long a finger rests before holding rewinds or fast-forwards. */
private const val HOLD_MS = 450L

private fun backIcon(s: Double): ImageVector = when (s.toInt()) {
    5 -> Icons.Filled.Replay5
    10 -> Icons.Filled.Replay10
    30 -> Icons.Filled.Replay30
    else -> Icons.Filled.FastRewind
}

private fun forwardIcon(s: Double): ImageVector = when (s.toInt()) {
    5 -> Icons.Filled.Forward5
    10 -> Icons.Filled.Forward10
    30 -> Icons.Filled.Forward30
    else -> Icons.Filled.FastForward
}

@Composable
private fun RoundButton(
    icon: ImageVector,
    description: String,
    big: Boolean = false,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val size = if (big) 68.dp else 52.dp
    Box(
        modifier
            .focusRing(size / 2)
            .size(size)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = if (big) 0.55f else 0.35f))
            // 0.79.0: stays focusable when off (Next on the last episode), so the remote's focus doesn't jump away
            .clickable { if (enabled) onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, tint = if (enabled) Color.White else Color.White.copy(alpha = 0.3f), modifier = Modifier.size(if (big) 40.dp else 28.dp))
    }
}

@Composable
private fun TrackDialog(
    title: String, tracks: List<Track>, allowOff: Boolean, onPick: (Track?) -> Unit, onFind: (() -> Unit)? = null,
    onSpeech: (() -> Unit)? = null,
    second: Pair<String, Boolean>? = null, onSecond: (Boolean) -> Unit = {},
    delay: Double? = null, onDelay: (Double) -> Unit = {}, onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (allowOff) TrackRow(stringResource(R.string.player_subs_off), tracks.none { it.selected }) { onPick(null) }
                if (tracks.isEmpty()) Text(stringResource(R.string.player_no_tracks), color = AniColors.muted, style = MaterialTheme.typography.bodyMedium)
                for (t in tracks) TrackRow(t.label, t.selected) { onPick(t) }
                if (onFind != null) TrackRow(stringResource(R.string.subs_online_find), false, onFind)
                if (onSpeech != null) TrackRow(stringResource(R.string.speech_row), false, onSpeech)
                if (second != null) {
                    val here = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
                    val name = java.util.Locale(second.first).getDisplayLanguage(here).ifEmpty { second.first }
                    TrackRow(stringResource(R.string.player_second_subs, name), second.second) { onSecond(!second.second) }
                }
                if (delay != null && tracks.isNotEmpty()) SubDelayRow(delay, onDelay)
            }
        },
        confirmButton = { TextButton(modifier = Modifier.focusRing(20.dp), onClick = onDismiss) { Text(stringResource(R.string.common_close)) } },
        containerColor = AniColors.s1,
    )
}

@Composable
private fun TrackRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing(8.dp, inset = true).clickable(onClick = onClick).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
            if (selected) Icon(Icons.Filled.Check, null, tint = AniColors.acc)
        }
        HGap(8)
        Text(label, style = MaterialTheme.typography.bodyMedium, color = if (selected) AniColors.acc else AniColors.text)
    }
}

/** Subtitle timing in the subtitle list (0.35.0): earlier / later in 0.1 s steps, and back to on time. */
@Composable
private fun SubDelayRow(delay: Double, onDelay: (Double) -> Unit) {
    val amount = io.github.patschgoo.anibox.library.SubDelay.amount(delay)
    val text = when {
        delay > 0 -> stringResource(R.string.labs_sub_later, amount)
        delay < 0 -> stringResource(R.string.labs_sub_earlier, amount)
        else -> stringResource(R.string.labs_sub_on_time)
    }
    Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Text(stringResource(R.string.labs_sub_timing), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
        Text(text, style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(modifier = Modifier.focusRing(20.dp), onClick = { onDelay(-io.github.patschgoo.anibox.library.SubDelay.STEP) }) {
                Text(stringResource(R.string.labs_sub_earlier_step))
            }
            TextButton(modifier = Modifier.focusRing(20.dp), onClick = { onDelay(io.github.patschgoo.anibox.library.SubDelay.STEP) }) {
                Text(stringResource(R.string.labs_sub_later_step))
            }
            if (delay != 0.0) TextButton(modifier = Modifier.focusRing(20.dp), onClick = { onDelay(0.0) }) {
                Text(stringResource(R.string.labs_sub_reset))
            }
        }
    }
}
