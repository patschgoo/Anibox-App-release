package io.github.patschgoo.anibox.player

import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.ui.Txt
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Bundle
import android.util.Rational
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import io.github.patschgoo.anibox.AppGraph
import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.debug.DebugReport
import io.github.patschgoo.anibox.extras.ChCard
import io.github.patschgoo.anibox.extras.ChItem
import io.github.patschgoo.anibox.extras.ChannelBreaks
import io.github.patschgoo.anibox.extras.ChannelClock
import io.github.patschgoo.anibox.extras.ChannelDef
import io.github.patschgoo.anibox.extras.ChannelPlay
import io.github.patschgoo.anibox.graph
import io.github.patschgoo.anibox.net.Link
import io.github.patschgoo.anibox.net.Problem
import io.github.patschgoo.anibox.net.SignIn
import io.github.patschgoo.anibox.net.SmbConnection
import io.github.patschgoo.anibox.net.SmbProblem
import io.github.patschgoo.anibox.net.Use
import io.github.patschgoo.anibox.stream.LocalServer
import io.github.patschgoo.anibox.net.LocalDrives
import io.github.patschgoo.anibox.sync.Episode
import io.github.patschgoo.anibox.sync.Library
import io.github.patschgoo.anibox.ui.AniBoxTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

/**
 * Full screen, landscape player for one show's episodes. The episode is read from the Shield's share
 * through [LocalServer] (mpv can't open smb:// here); the progress goes to [PlaybackSession].
 */
class PlayerActivity : ComponentActivity(), MpvPlayer.Events {
    /** 0.74.0: the small picture over the bar while dragging it. */
    private val seekPreview = SeekPreview()
    /** 0.75.0: the episode played before hold-to-scrub paused it. */
    private var scrubResume = false

    private val g by lazy { graph }
    /** Every mpv call runs on this one thread, so mpv is never destroyed while a call is still running. */
    private val mpvExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "anibox-mpv").apply { isDaemon = true } }
    private val mpvThread = mpvExecutor.asCoroutineDispatcher()
    private val server = LocalServer(log = { DebugLog.i("http", it) })
    private var mpv: MpvPlayer? = null
    private var session: PlaybackSession? = null
    private var library: Library? = null
    private var pendingLoad: (() -> Unit)? = null
    private var ticker: Job? = null
    private var countdownJob: Job? = null
    private var tracksRead = false
    /** "Playback info": watches dropped frames and the cache over the last seconds for its hint. */
    private val playWatch = PlaybackWatch()
    /** The track at the top now (second subtitle language), or null. */
    private var secondSid: Int? = null
    /** A new file: set the top line again even when it looks the same. */
    private var secondFresh = true
    private var resumeOnFocus = false
    private var focusRequest: AudioFocusRequest? = null
    private var lastFlush = 0L
    private var ended = false
    /** mpv couldn't start (e.g. no build for this phone's processor). */
    private var startError: String? = null
    /** The address given to mpv for the episode the session is on: ticks from any other file are ignored. */
    @Volatile private var currentUrl = ""
    /** Right after a seek mpv may still say "at the end" for a moment. */
    private var ignoreEofUntil = 0L
    /** Loads the current episode into mpv again (after a failure, with the safe outputs). */
    private var reload: (() -> Unit)? = null
    /** The safe outputs were tried for this episode already. */
    private var triedSafe = false
    /** The episode being opened (a second tap on Next cancels the first). */
    private var openJob: Job? = null
    /** The next episode, opened on the share during the countdown so it starts at once (key to addresses). */
    private var preloaded: Pair<String, Pair<String, List<String>>>? = null
    private var preloadJob: Job? = null
    /** Size of the file [prepare] opened last (for the mobile data question). */
    @Volatile private var lastSize = 0L
    private var openSeq = 0
    /** The stream ended before the episode's end (Wi-Fi or the share dropped): it's loaded again at that place. */
    private var drops = 0
    /** Loads the current episode again at a place, with the usual outputs (after a drop). */
    private var resume: ((Double) -> Unit)? = null

    /** Episodes started by themselves in a row since the last press (for "Still watching?"). */
    private var autoStarted = 0
    /** Openings/endings skipped in this episode (their starts): seeking back into one doesn't skip it again. */
    private val skipped = mutableSetOf<Double>()

    /** Openings/endings from aniskip.com for the episode playing now (only when it has no marks of its own). */
    private var aniskipMarks: List<io.github.patschgoo.anibox.sync.SkipMark> = emptyList()
    private val aniSkip by lazy { AniSkip(java.io.File(filesDir, "aniskip")) }
    private var sleepJob: Job? = null

    val ui = MutableStateFlow(PlayerUi())
    /** Headset, Bluetooth and lock-screen buttons (A4). */
    private var media: PlayerSession? = null
    private var mediaJob: Job? = null
    /** Watching one of your own channels (null: a show's episodes). */
    private var channelId: String? = null
    private var channelLabel: String? = null
    /** Tunes in again when what's on ends (or the break does). */
    private var channelJob: Job? = null
    /** When the item on air ends (unix seconds). */
    private var onAirUntil = 0.0
    private var onAirStart = 0.0

    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) pause(true)
        }
    }

    /** "Watch again" (0.30.0): this one episode, then stop (nothing plays on by itself). */
    private var once = false
    /** Playing one of a show's extras (0.38.0): the session holds the extras, not the episodes. */
    private var extraMode = false
    /** The episode asked for last ([open]): Try again opens it, even when it never got as far as playing. */
    private var opening: Episode? = null

    /** 0.86.0 (kids lock 9 A): "bedtime" or "limit" while the "Time's up" screen shows. */
    private val timesUp = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    /** Whose player this is. Once someone else watches (back to the kids profile), it closes (0.88.0). */
    private var who = ""

    /** Closes the player when the profile changed since it opened; its place is already kept for who opened it. */
    private fun closeIfSwitched(): Boolean {
        if (io.github.patschgoo.anibox.sync.ProgressStore.sameProfile(who, g.settings.profile)) return false
        if (!isFinishing) {
            DebugLog.i("player", "Someone else watches now: the player closes")
            if (mpv != null && !ui.value.paused) pause(true)
            finish()
        }
        return true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        io.github.patschgoo.anibox.ui.AniLook.darkHold++ // the player stays dark in the light look
        once = intent.getBooleanExtra(EXTRA_ONCE, false)
        extraMode = intent.getBooleanExtra(EXTRA_EXTRA, false)
        if (extraMode) once = true // an extra (0.38.0): nothing plays on by itself
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideBars()
        ContextCompat.registerReceiver(this, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)

        val showId = intent.getStringExtra(EXTRA_SHOW).orEmpty()
        val key = savedInstanceState?.getString(STATE_KEY) ?: intent.getStringExtra(EXTRA_KEY).orEmpty()
        val fromStart = savedInstanceState == null && intent.getBooleanExtra(EXTRA_FROM_START, false)
        who = savedInstanceState?.getString(STATE_WHO) ?: g.settings.profile
        if (closeIfSwitched()) return // opened again by Android after the kids lock
        if (g.sync.library.value == null) g.sync.awaitLoaded(3_000) // reopened after Android closed the app: the copy is read in the background
        val lib = g.sync.library.value
        channelId = intent.getStringExtra(EXTRA_CHANNEL)?.takeIf { id -> lib?.channels?.any { it.def.id == id } == true }
        // an extra: its show with the extras in place of the episodes, and nothing is saved (PlaybackSession keep = false)
        val show = lib?.show(showId)?.let { if (extraMode) it.copy(episodes = it.extras) else it }
        if (lib == null || (show == null && channelId == null)) {
            finish()
            return
        }
        library = lib
        if (show != null) session = PlaybackSession(show, g.store, { lib.canPlay(it) }, g.settings.resumeBack, passOver = passOver(lib), keep = !extraMode)
        if (channelId == null && !extraMode) g.party.player = partyPlayer
        if (!extraMode) timesUp.value = g.kids.blockedNow() // 0.86.0: bedtime or the limit before it even starts
        server.start()
        DebugLog.secret(server.token)
        mpv = try {
            MpvPlayer(this, g.settings.hardwareDecoding, this).also { it.soundOptions(g.settings.evenLoudness, g.settings.passthrough) }
        } catch (e: Throwable) {
            DebugLog.e("player", "mpv couldn't start", e)
            startError = Txt.sOr(R.string.err_player_start, "The player couldn't start on this phone (%1\$s).", e.javaClass.simpleName)
            null
        }

        setContent {
            AniBoxTheme(zoom = false) {
                val state by ui.collectAsState()
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    AndroidView(factory = { ctx -> SurfaceView(ctx).also { it.holder.addCallback(surfaceCallback) } }, modifier = Modifier.fillMaxSize())
                    state.channel?.let { ChannelOverlay(it) }
                    PlayerControls(state, controls)
                    // 0.86.0 (kids lock 9 A): bedtime or the daily limit
                    val up by timesUp.collectAsState()
                    up?.let { reason ->
                        val me = g.sync.profiles.firstOrNull { io.github.patschgoo.anibox.sync.ProgressStore.sameProfile(it.id, g.settings.profile) }
                        io.github.patschgoo.anibox.ui.TimesUpScreen(me?.name ?: "", reason, me?.bedtime ?: "", g.kids.waitLeft(),
                            grant = { pin -> withContext(kotlinx.coroutines.Dispatchers.Default) { g.kids.grant(pin) } },
                            onMore = { timesUp.value = null; pause(false) },
                            onClose = { finish() })
                    }
                }
            }
        }
        // 0.73.0: the cast button (episodes only: not a channel, an extra or a party's player); 0.74.0: also without
        // CastApp (AniBox casts by itself) and on the Shield (to another TV)
        if (channelId == null && !extraMode) {
            ui.update { it.copy(canCast = true) }
        }
        media = PlayerSession(this, controls)
        mediaJob = lifecycleScope.launch { ui.collect { media?.update(it) } }
        // 0.77.0: subtitles made from speech for the episode playing now are added (and shown) once they're done
        lifecycleScope.launch {
            var added = ""
            io.github.patschgoo.anibox.speech.SpeechSubs.state.collect { st ->
                val f = st.file
                if (st.phase != io.github.patschgoo.anibox.speech.SpeechSubs.Phase.DONE || f == null || f == added) return@collect
                if (st.key != ui.value.speechKey) return@collect
                added = f
                mpv?.let { m -> withContext(mpvThread) { m.addSub(f) } }
                tracksRead = false
            }
        }
        if (channelId != null) tune() else show?.episodes?.firstOrNull { it.key == key }?.let { open(it, fromStart) } ?: finish()
    }

    // -- your own channels -------------------------------------------------------------------------------

    /** Your own clock on this channel (behind live after a pause), its options, and what plays now. */
    private var clock: ChannelClock? = null
    private var chDef: ChannelDef? = null
    private var chItem: ChItem? = null
    private var chAfter: ChItem? = null
    /** When the part on screen ends (channel clock): an episode part, one clip of a break. */
    private var chEnd = 0.0
    private var chLate = false
    /** Seconds skipped ahead in this item (openings/endings): the file is that much further than the clock. */
    private var chSkipped = 0.0
    private var chLoadedAt = 0L
    /** The episode on screen was put where the channel is once its file was open. */
    private var chSynced = true
    private var tuneJob: Job? = null
    private var chCropped = ""
    /** Paused by you (the clock counts it); mpv's own state isn't read during breaks. */
    private var userPaused = false
    private var noteJob: Job? = null

    private fun nowS() = System.currentTimeMillis() / 1000.0

    /**
     * Opens what's on the channel at your own clock (now, or [ChannelClock.lag] behind): an episode at its place, a
     * break's clip or card, or off air. [finished]: what played ended (its file or its part); when the schedule still
     * says it's on, it ended early: behind the channel you catch up, else it waits for what's next.
     */
    private fun tune(finished: Boolean = false, depth: Int = 0) {
        val lib = library ?: return
        val id = channelId ?: return
        channelJob?.cancel()
        countdownJob?.cancel()
        opening = null // a channel always opens what's on air now
        val def = lib.channels.firstOrNull { it.def.id == id }?.def ?: run { finish(); return }
        if (chDef?.id != def.id || clock == null) {
            clock = ChannelClock(def.options); chItem = null; chCropped = ""
        }
        chDef = def
        val c = clock!!
        if (c.clamp()) note(R.string.chb_went_live)
        val vnow = c.vnow(nowS())
        val progress = g.store.all()
        tuneJob?.cancel()
        tuneJob = lifecycleScope.launch {
            // Working out the schedule (and saving it when it grew) stays off the screen's thread.
            val on = withContext(Dispatchers.Default) { g.channels.on(lib, progress, id, vnow, raw = true) }
            if (on == null) finish() else tuned(lib, def, c, on, vnow, finished, depth)
        }
    }

    private fun tuned(lib: Library, def: ChannelDef, c: ChannelClock, on: io.github.patschgoo.anibox.data.ChannelNow, vnow: Double, finished: Boolean, depth: Int) {
        channelLabel = listOf(if (def.number > 0) def.number.toString() else "", def.name).filter { it.isNotEmpty() }.joinToString(" · ")
        val was = chItem
        val item = on.onAir.item
        chItem = item
        chAfter = on.onAir.after
        chSkipped = 0.0
        chLate = ChannelBreaks.lateOn(def.options, vnow)
        if (finished && item != null && item.k.isNotEmpty() && was?.k == item.k && was.s == item.s && depth < 3) {
            if (c.catchUp(item.e - vnow)) { tune(false, depth + 1); return }
            offAir(item.e, on.onAir.after?.takeIf { !it.isBreak } ?: on.onAir.next, wait = true)
            return
        }
        val show = item?.takeIf { it.k.isNotEmpty() }?.let { lib.show(it.sh) }
        val ep = show?.episodes?.firstOrNull { it.key == item?.k }
        when {
            item != null && show != null && ep != null -> {
                onAirStart = item.s
                onAirUntil = item.e
                chEnd = item.e
                chLoadedAt = System.currentTimeMillis()
                chSynced = false
                // Watched only when you saw it from before its middle: tuning in during the last minute keeps only the
                // place. The next part of the same episode (after a break) goes on with the part before's right.
                val before = session
                val goesOn = before != null && before.episode?.key == ep.key && before.mayMark
                session = PlaybackSession(show, g.store, { lib.playable(it) }, g.settings.resumeBack, keep = def.record,
                    markFromBefore = if (goesOn) 1.0 else PlaybackSession.CHANNEL_MARK_BEFORE)
                ui.update { it.copy(channel = screen()) }
                open(ep, false, startAt = item.fileStart + maxOf(0.0, vnow - item.s))
                watchEpisode()
            }
            item != null && item.isBreak -> playBreak(item, vnow)
            else -> offAir(item?.e ?: on.onAir.next?.s ?: (nowS() + 600), on.onAir.next)
        }
    }

    /** While an episode (or its part) plays: your clock, the seek rule, the overlays, and what comes next on time. */
    private fun watchEpisode() {
        channelJob = lifecycleScope.launch {
            var last = nowS()
            while (isActive) {
                delay(500)
                val c = clock ?: return@launch
                val item = chItem ?: return@launch
                val now = nowS()
                val dt = now - last
                last = now
                val st = ui.value
                if (st.paused || st.error != null) c.paused(dt) // you pause; the channel goes on (stalls: the check below)
                if (!chSynced && !st.loading && st.position > 0) {
                    // The file is open: opening took a moment and the channel went on. Once, go to where it is now,
                    // so no boundary costs the seconds the opening took.
                    chSynced = true
                    val expect = item.fileStart + (c.vnow(now) - item.s) + chSkipped
                    if (!st.paused && st.error == null && expect - st.position in 0.7..60.0 && (item.to == null || expect < item.to - 1)) {
                        chLoadedAt = System.currentTimeMillis()
                        mpv?.let { m -> lifecycleScope.launch(mpvThread) { m.seekTo(expect + 0.2) } }
                    }
                }
                if (!st.loading && !st.paused && !ended && st.position > 0 && System.currentTimeMillis() - chLoadedAt > 2500) {
                    val expect = item.fileStart + (c.vnow(now) - item.s) + chSkipped
                    c.check(st.position, expect)?.let { fix ->
                        mpv?.let { m -> lifecycleScope.launch(mpvThread) { m.seekTo(fix.to) } }
                        note(if (fix.note == "ahead") R.string.chb_ahead else R.string.chb_no_seek)
                    }
                }
                cropIfNeeded()
                ui.update { it.copy(channel = screen()) }
                val vnow = c.vnow(now)
                val partDone = item.to != null && st.position >= item.to - 0.3
                if (partDone || (vnow >= item.e && !st.paused)) { // at the end, not just before: the item must be over when tuning
                    if (!ended) session?.pauseOrStop(st.position, st.duration)
                    if (ui.value.sleep == PlayerExtras.END_OF_EPISODE && item.to == null) {
                        sleepJob?.cancel()
                        ui.update { it.copy(finished = true, controls = true, sleep = 0, sleepLeft = 0) }
                        return@launch
                    }
                    tune(finished = partDone)
                    return@launch
                }
            }
        }
    }

    /** A break: the clip (or card) the clock is at, then the next one, then what comes after. */
    private fun playBreak(item: ChItem, vnow: Double) {
        val lib = library ?: return
        val at = ChannelPlay.breakAt(item, vnow) ?: run { offAir(item.e, null); return }
        chEnd = at.partEnd
        ticker?.cancel()
        val m = mpv
        val clip = lib.clips.firstOrNull { it.id == at.part.c }
        channelJob = lifecycleScope.launch {
            val file = clip?.let { g.sync.clip(it.file) }
            val playUrl = file?.takeIf { clip?.picture == false }?.path
            if (playUrl != null && m != null) {
                withContext(mpvThread) { m.loadClip(playUrl, at.into, false, "$channelLabel · Break") }
            } else if (currentUrl.isNotEmpty() || m != null) {
                m?.let { withContext(mpvThread) { it.stop() } }
            }
            currentUrl = ""
            chLoadedAt = System.currentTimeMillis()
            chCropped = ""
            val card = if (file == null) ChannelPlay.cardFor(at.part, item) else null
            val picture = file?.takeIf { clip?.picture == true }?.path
            ui.update {
                it.copy(title = channelLabel.orEmpty(), episode = "", loading = false, paused = userPaused, skip = null, offAir = null,
                    duration = 0.0, position = 0.0, tracks = emptyList(),
                    channel = screen(card = card, picture = picture, breakInfo = Triple(at.index + 1, at.count, 0)))
            }
            var last = nowS()
            while (isActive) {
                delay(250)
                val c = clock ?: return@launch
                val now = nowS()
                if (userPaused) c.paused(now - last)
                last = now
                val vnow2 = c.vnow(now)
                if (playUrl != null) cropIfNeeded()
                ui.update { u -> u.copy(channel = u.channel?.copy(breakInfo = Triple(at.index + 1, at.count, maxOf(0, (at.breakEnd - vnow2).toInt())), behind = c.lag.toInt(),
                    card = if (userPaused && chDef?.options?.watch?.pause == "screen") ChCard("pause") else card)) }
                if (!userPaused && vnow2 >= at.partEnd) { tune(); return@launch }
            }
        }
    }

    /** Off air (or a short wait when what played ended early) until [until] on the channel clock. */
    private fun offAir(until: Double, next: ChItem?, wait: Boolean = false) {
        val lib = library ?: return
        val opts = chDef?.options ?: return
        val m = mpv
        ticker?.cancel()
        val lag = clock?.lag ?: 0.0
        val many = lib.channels.size > 1
        val kind = if (wait) "black" else opts.look.offAir
        val clip = if (kind == "clip") ChannelPlay.clipOf(lib.clips, "offair", opts.look.offAirClip) else null
        channelJob = lifecycleScope.launch {
            val file = clip?.let { g.sync.clip(it.file) }
            if (file != null && clip?.picture == false && m != null) {
                withContext(mpvThread) { m.loadClip(file.path, 0.0, true, "$channelLabel · Off air") }
            } else if (m != null) {
                withContext(mpvThread) { m.stop() }
            }
            currentUrl = ""
            chCropped = ""
            val zoneClock = java.time.format.DateTimeFormatter.ofLocalizedTime(java.time.format.FormatStyle.SHORT)
                .format(java.time.Instant.ofEpochSecond((until + lag).toLong()).atZone(java.time.ZoneId.systemDefault()))
            val nextText = next?.takeIf { it.t.isNotEmpty() }?.let { n -> "\n" + Txt.sOr(R.string.ch_next, "Next: %1\$s", listOf(n.t, n.l).filter { it.isNotEmpty() }.joinToString(" · ")) } ?: ""
            val card = when {
                file != null -> null
                kind == "card" -> ChCard("offair", until = until + lag)
                kind == "clock" -> ChCard("clock", until = until + lag)
                else -> null
            }
            ui.update {
                PlayerUi(
                    title = channelLabel.orEmpty(), loading = false, controls = card == null && file == null, hasPrevious = many, hasNext = many,
                    offAir = if (card == null && file == null) Txt.sOr(R.string.ch_off_air, "Off air until %1\$s.", zoneClock) + nextText else null,
                    sleep = it.sleep, sleepLeft = it.sleepLeft,
                    channel = screen(card = card, picture = file?.takeIf { clip?.picture == true }?.path),
                )
            }
            delay((((until + lag) - nowS()).coerceIn(2.0, 3600.0) * 1000).toLong())
            tune()
        }
    }

    /** What the channel puts over the picture now. */
    private fun screen(card: ChCard? = null, picture: String? = null, breakInfo: Triple<Int, Int, Int>? = null): ChannelScreen? {
        val def = chDef ?: return null
        val o = def.options
        val c = clock
        val vnow = c?.vnow(nowS()) ?: nowS()
        val item = chItem
        val st = ui.value
        val playing = item != null && item.k.isNotEmpty()
        val lib = library
        val logoPic = o.look.logoClip.takeIf { it.isNotEmpty() }?.let { id -> lib?.clips?.firstOrNull { it.id == id && it.picture } }
            ?.let { File(g.sync.clipDir, it.file).takeIf { f -> f.isFile }?.path }
        val pausedScreen = playing && st.paused && o.watch.pause == "screen"
        val pausePic = if (pausedScreen) lib?.clips?.let { ChannelPlay.clipOf(it, "pause", picture = true) }?.let { File(g.sync.clipDir, it.file).takeIf { f -> f.isFile }?.path } else null
        return ChannelScreen(
            number = def.number, name = def.name,
            logo = o.look.logo, logoPicture = logoPic,
            card = card ?: if (pausedScreen && pausePic == null) ChCard("pause") else null,
            picture = picture ?: pausePic,
            title = if (playing) ChannelPlay.title(o, item, vnow) else null,
            next = if (playing) ChannelPlay.nextCard(o, item, chAfter, vnow, chEnd, st.paused) else null,
            tv = ChannelPlay.tvLook(o, chLate),
            behind = c?.lag?.toInt() ?: 0,
            breakInfo = breakInfo,
            note = st.channel?.note,
        )
    }

    /** 4:3: mpv cuts the picture once the file's size is known (once per file); other looks: the whole picture. */
    private fun cropIfNeeded() {
        val m = mpv ?: return
        val want = chDef?.options?.let { ChannelPlay.tvLook(it, chLate) } == "43"
        val tag = "$want:$chLoadedAt"
        if (chCropped == tag) return
        lifecycleScope.launch(mpvThread) { if (m.crop43(want)) chCropped = tag }
    }

    private fun note(res: Int) {
        noteJob?.cancel()
        ui.update { it.copy(channel = it.channel?.copy(note = res)) }
        noteJob = lifecycleScope.launch {
            delay(2500)
            ui.update { it.copy(channel = it.channel?.copy(note = null)) }
        }
    }

    // -- picture in picture (phones; a TV has no use for it) ---------------------------------------------

    private val canPip: Boolean by lazy {
        packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) &&
            !packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
    }

    private fun pipParams(): PictureInPictureParams = PictureInPictureParams.Builder()
        .setAspectRatio(Rational(16, 9))
        .build()

    /** Home or another app while an episode plays: it goes on in a small window instead of pausing. */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val st = ui.value
        if (canPip && !st.paused && st.error == null && !st.finished && session?.episode != null) {
            try {
                enterPictureInPictureMode(pipParams())
            } catch (e: IllegalStateException) {
                DebugLog.w("player", "Picture in picture refused", e)
            }
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        // In the small window only the picture shows; the buttons come back with the full screen.
        ui.update { it.copy(controls = !isInPictureInPictureMode) }
    }

    private val surfaceCallback = object : SurfaceHolder.Callback {
        override fun surfaceCreated(holder: SurfaceHolder) {
            mpv?.attach(holder.surface)
            pendingLoad?.let { pendingLoad = null; it() }
        }

        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            mpv?.surfaceSize(width, height)
        }

        override fun surfaceDestroyed(holder: SurfaceHolder) {
            mpv?.detach()
        }
    }

    // -- opening an episode ---------------------------------------------------------------------------------

    private fun open(e: Episode, fromStart: Boolean, startAt: Double? = null) {
        val s = session ?: return
        val lib = library ?: return
        opening = e
        startError?.let { msg ->
            ui.update { it.copy(title = s.show.title, error = msg, controls = true) }
            return
        }
        countdownJob?.cancel()
        openJob?.cancel()
        val seq = ++openSeq
        ended = false
        val playing = currentUrl.isNotEmpty()
        currentUrl = ""
        ignoreEofUntil = System.currentTimeMillis() + 3000
        tracksRead = false
        secondSid = null
        secondFresh = true
        triedSafe = false
        drops = 0
        reload = null
        resume = null
        val start = startAt ?: s.startFor(e.key, fromStart)
        DebugLog.i("player", "Opening ${s.show.title} · ${e.label}: share ${e.share}, path ${e.path}, start at ${start.toInt()} s")
        ui.update {
            PlayerUi(
                title = channelLabel ?: s.show.title,
                episode = listOfNotNull(if (channelId != null) s.show.title else null, e.label, e.title).filter { it.isNotEmpty() }.joinToString(" · "),
                loading = true,
                controls = true,
                hasPrevious = if (channelId != null) lib.channels.size > 1 else hasNeighbour(e, -1),
                hasNext = if (channelId != null) lib.channels.size > 1 else hasNeighbour(e, 1),
                sleep = it.sleep,
                sleepLeft = it.sleepLeft,
                subsOnline = g.subtitles.ready,
                // 0.77.0: subtitles from speech for library episodes (not channels)
                speechKey = if (channelId == null) e.key else "",
                channel = it.channel,
                canCast = it.canCast,
            )
        }
        skipped.clear()
        openJob = lifecycleScope.launch {
            // The episode before ends first (quietly: "stop", not an error), so its addresses can go.
            if (playing) mpv?.let { m -> withContext(mpvThread) { m.stop() } }
            val share = lib.share(e.share)
            val alt = lib.hosted(e)
            // 0.65.0: a library its device gives out (Share my files) plays from there when this device has no
            // sign-in for the share; with one, the share comes first and the device is the way when it fails.
            val host = if (!lib.playable(e)) alt
                else alt?.takeIf { share != null && g.credentials.forShare(share.host, share.share) == null }
            val began = System.currentTimeMillis()
            // 0.72.0 (gap review G10): on mobile data Plex's smaller stream comes first (Settings → Watching → Away
            // from home), unless the episode is on this device (a download, its own drive)
            // Low fixes 8 Dec: a Wi-Fi that HomeGate knows isn't one of the homes counts as away too (only once
            // the network was checked, so a fresh start at home never takes Plex's smaller stream)
            val linkKind = AppGraph.link(this@PlayerActivity).kind
            val away = linkKind == Link.Kind.MOBILE || (linkKind == Link.Kind.WIFI && g.homeGate.let { hg ->
                hg.atHome() // starts a check in the background when the last one is a minute old
                val st = hg.state.value
                st.known && !st.atHome
            })
            if (away && PlexAway.quality(g.settings.plexAway) != null &&
                withContext(Dispatchers.IO) { g.downloads.video(e.key) == null && (share == null || LocalDrives.file(share.share, e.path) == null) } &&
                openFromPlex(e, s, start, seq, began)) return@launch
            if ((share == null || !lib.playable(e)) && host == null) {
                if (openFromPlex(e, s, start, seq, began)) return@launch
                ui.update { it.copy(loading = false, error = Txt.sOr(R.string.err_only_pc, "This episode is only on the PC.")) }
                return@launch
            }
            val early = preloaded?.takeIf { it.first == e.key }?.second
            preloadJob?.cancel()
            preloaded = null
            if (host != null) { // given out by its own device (Share my files, 0.36.0)
                val got = early ?: withContext(Dispatchers.IO) { prepareHosted(host, e) }
                if (got == null) {
                    if (openFromPlex(e, s, start, seq, began)) return@launch
                    ui.update { it.copy(loading = false, error = Txt.sOr(R.string.share_host_off, "%1\$s doesn't answer right now. AniBox has to be open there, with this library shared under Shared with.", host.name)) }
                    return@launch
                }
                openPrepared(e, s, start, seq, got, began)
                return@launch
            }
            share ?: return@launch
            val opened = try {
                early ?: withContext(Dispatchers.IO) { prepare(share.host, share.share, share.address, e) }
            } catch (p: SmbProblem) {
                DebugLog.w("player", "Couldn't open the episode on \\${share.host}\${share.share} (${p.problem})", p)
                if (alt != null && openFromHost(alt, e, s, start, seq, began)) return@launch
                if (p.problem != Problem.WRONG_SIGN_IN && p.problem != Problem.ACCESS_DENIED && openFromPlex(e, s, start, seq, began)) return@launch
                ui.update {
                    it.copy(
                        loading = false,
                        error = p.message ?: Txt.sOr(R.string.err_episode_open, "The episode couldn't be opened."),
                        signInShare = if (p.problem == Problem.WRONG_SIGN_IN || p.problem == Problem.ACCESS_DENIED) share.share else null,
                        signInHost = share.host,
                    )
                }
                g.shares.reset(share.host)
                return@launch
            } catch (x: IOException) {
                DebugLog.w("player", "Couldn't open the episode on \\${share.host}\${share.share}", x)
                g.shares.reset(share.host)
                if (alt != null && openFromHost(alt, e, s, start, seq, began)) return@launch
                if (openFromPlex(e, s, start, seq, began)) return@launch
                ui.update { it.copy(loading = false, error = x.message ?: Txt.sOr(R.string.err_episode_open, "The episode couldn't be opened.")) }
                return@launch
            }
            openPrepared(e, s, start, seq, opened, began)
        }
    }

    /** 0.65.0: the share failed; the device that holds the file gives it out (Share my files by library). True = it plays. */
    private suspend fun openFromHost(h: io.github.patschgoo.anibox.sync.HostInfo, e: Episode, s: PlaybackSession, start: Double, seq: Int, began: Long): Boolean {
        val got = withContext(Dispatchers.IO) { prepareHosted(h, e) } ?: return false
        DebugLog.i("player", "The share didn't open: playing from ${h.kind} ${h.name}'s shared libraries instead")
        openPrepared(e, s, start, seq, got, began)
        return true
    }

    /**
     * 0.72.0 (gap review G10): Plex's own smaller stream of [e] (Settings → Watching → Away from home), when this device
     * is signed in to Plex and Plex has the file. True = it plays.
     */
    private suspend fun openFromPlex(e: Episode, s: PlaybackSession, start: Double, seq: Int, began: Long): Boolean {
        val q = PlexAway.quality(g.settings.plexAway) ?: return false
        if (channelId != null || !g.lists.plexSignedIn()) return false
        val url = withContext(Dispatchers.IO) {
            try {
                val px = g.lists.plexForPlaying() ?: return@withContext null
                val rk = PlexAway.ratingKey(px, e.path) ?: return@withContext null
                px.streamUrl(rk, q.first, q.second, java.util.UUID.randomUUID().toString())
            } catch (x: Exception) {
                DebugLog.w("player", "Plex couldn't give this episode", x)
                null
            }
        }
        if (url == null) {
            DebugLog.i("player", "Plex: not reached, or the episode isn't in Plex")
            return false
        }
        DebugLog.i("player", "Playing through Plex at ${q.first}p (the file itself isn't the way here)")
        io.github.patschgoo.anibox.debug.RouteUsed.note("plex") // decision 2 A: the device test's report names the way
        openPrepared(e, s, start, seq, url to emptyList(), began, small = true)
        return true
    }

    /** The rest of [open] once the file is ready: [opened] = the address for mpv and its subtitle files. */
    private suspend fun openPrepared(e: Episode, s: PlaybackSession, start: Double, seq: Int, opened: Pair<String, List<String>>, began: Long,
                                     /** 0.72.0: Plex's smaller stream, not the whole file: no mobile data question. */
                                     small: Boolean = false) {
        val lib = library ?: return
        if (seq != openSeq) return // another episode was asked for meanwhile
        val link = AppGraph.link(this@PlayerActivity)
        if (link.kind == Link.Kind.MOBILE && !mobileOk && !small && !opened.first.startsWith("/")) {
            val mb = lastSize / 1024 / 1024
            ui.update {
                it.copy(
                    loading = false, mobileAsk = true,
                    error = Txt.sOr(
                        R.string.rvp_mobile_ask,
                        "You're on mobile data. This episode is the original file, %1\$s, and it all comes over your phone's data plan.",
                        if (mb >= 1024) "%.1f GB".format(mb / 1024.0) else "$mb MB",
                    ),
                )
            }
            return
        }
        server.keepOnly(listOf(opened.first) + opened.second)
        // subtitles you downloaded online for this episode before (this app's own storage)
        val got = withContext(Dispatchers.IO) { g.subtitles.saved(e.key).map { it.absolutePath } }
        val prepared = if (got.isEmpty()) opened else opened.first to (opened.second + got)
        DebugLog.i("player", "Share ready in ${System.currentTimeMillis() - began} ms, ${prepared.second.size} subtitle file(s); handing it to mpv")
        val prefs = g.settings.effectiveLanguages(lib.prefs)
        val choice = TrackPrefs.choose(prefs.audio, prefs.subs, prefs.mode, g.settings.showLanguage(s.show.id))
        val title = "${s.show.title} · ${e.label}"
        // Anime4K (Settings → Player → Sharper picture): not on channels' clips, only episodes.
        val shaders = withContext(Dispatchers.IO) { runCatching { Upscale.value(this@PlayerActivity, g.settings.upscale) }.getOrDefault("") }
        aniskipMarks = emptyList()
        val malId = s.show.malId
        // also with the PC's own marks: AniSkip may know a recap, or a kind the PC didn't find (like the PC's aniskip.add_to)
        if (g.settings.aniskip && malId != null && e.number != null && e.number % 1.0 == 0.0 && channelId == null) {
            lifecycleScope.launch {
                val len = e.duration ?: run { var d = 0.0; repeat(30) { if (d <= 0) { delay(1000); d = ui.value.duration } }; d }
                val got = withContext(Dispatchers.IO) { aniSkip.marks(malId, e.number.toInt(), len) }
                if (seq == openSeq) { aniskipMarks = got; if (got.isNotEmpty()) DebugLog.i("player", "AniSkip: ${got.size} part(s) for this episode") }
            }
        }
        // 0.81.0: no marks from the PC: this device finds the opening/ending by sound (this and the next episodes)
        if (channelId == null) SkipFinder.request(this@PlayerActivity, lib, s.show, e, "player")
        s.begin(e.key, start)
        requestFocus()
        currentUrl = prepared.first
        // Subtitle timing for this show (0.35.0): this device's own, else the PC's
        val subDelay = io.github.patschgoo.anibox.library.SubDelay.effective(g.settings.subDelay(s.show.id), s.show.subDelay)
        ui.update { it.copy(subDelay = subDelay, subDelayOn = true) }
        // 0.76.0: no seek previews from Plex's smaller stream away from home (each picture would cost a transcode)
        val previewUrl = if (g.settings.seekPreviews && !small) prepared.first else null
        val load = {
            lifecycleScope.launch(mpvThread) {
                mpv?.useNormalOutputs()
                mpv?.clearProblems()
                mpv?.shaders = shaders
                mpv?.look = g.settings.subLook
                mpv?.subDelay = ui.value.subDelay
                seekPreview.use(previewUrl)
                mpv?.load(prepared.first, start, prepared.second, title, choice)
            }
            startTicker()
        }
        resume = { at ->
            lifecycleScope.launch(mpvThread) {
                mpv?.clearProblems()
                mpv?.shaders = shaders
                mpv?.look = g.settings.subLook
                mpv?.subDelay = ui.value.subDelay
                seekPreview.use(previewUrl)
                mpv?.load(prepared.first, at, prepared.second, title, choice)
            }
        }
        reload = {
            val at = ui.value.position.takeIf { it > 1 } ?: start
            lifecycleScope.launch(mpvThread) {
                mpv?.useSafeOutputs()
                mpv?.clearProblems()
                mpv?.shaders = shaders
                mpv?.look = g.settings.subLook
                mpv?.subDelay = ui.value.subDelay
                seekPreview.use(previewUrl)
                mpv?.load(prepared.first, at, prepared.second, title, choice)
            }
        }
        if (mpv?.surfaceReady == true) load() else pendingLoad = load
    }

    /** A file its own device gives out (Share my files): through the player's server, like a share's. Null: it doesn't answer. */
    private fun prepareHosted(h: io.github.patschgoo.anibox.sync.HostInfo, e: Episode): Pair<String, List<String>>? {
        val addr = if (h.id == g.share.id) "127.0.0.1" else io.github.patschgoo.anibox.net.HostLink.reach(h) ?: return null
        val url = io.github.patschgoo.anibox.net.HostLink.fileUrl(addr, h, e.hostRef)
        val size = io.github.patschgoo.anibox.net.HostLink.size(url)
        if (size < 0) return null
        lastSize = size
        DebugLog.i("player", "Playing from ${h.kind} ${h.name}'s shared files (${size / 1024 / 1024} MB)")
        // decision 2 A (audit PROD-004): which way it came, for the device test's report
        when {
            h.id == g.share.id -> io.github.patschgoo.anibox.debug.RouteUsed.note("local")
            addr.startsWith("127.0.0.1:") -> io.github.patschgoo.anibox.debug.RouteUsed.note("link", g.linkRepo.state.value.members.firstOrNull { it.name == h.name }?.state.orEmpty())
            else -> io.github.patschgoo.anibox.debug.RouteUsed.note("share", addr)
        }
        val prefs = g.settings.effectiveLanguages(library?.prefs)
        val subs = Sidecars.find(e.fileName, e.subFiles, "", prefs.subs)
        val video = server.add(io.github.patschgoo.anibox.net.HttpSource(url, size), e.fileName)
        val subUrls = subs.mapNotNull { sub ->
            val u = io.github.patschgoo.anibox.net.HostLink.fileUrl(addr, h, e.hostRef, sub.name)
            io.github.patschgoo.anibox.net.HostLink.size(u).takeIf { it >= 0 }?.let { server.add(io.github.patschgoo.anibox.net.HttpSource(u, it), sub.name) }
        }
        return video to subUrls
    }

    /** Opens [next] on the share while the countdown runs; a failure is simply tried again when it opens. */
    private fun preload(next: Episode) {
        val lib = library ?: return
        val share = lib.share(next.share) ?: return
        if (!lib.playable(next)) return
        preloadJob?.cancel()
        preloaded = null
        preloadJob = lifecycleScope.launch {
            try {
                val p = withContext(Dispatchers.IO) { prepare(share.host, share.share, share.address, next) }
                preloaded = next.key to p
                DebugLog.i("player", "Next episode ready on the share: ${next.label}")
            } catch (x: IOException) {
                DebugLog.w("player", "Couldn't get the next episode ready early (it's opened again when it starts)", x)
            }
        }
    }

    private fun hasNeighbour(e: Episode, step: Int): Boolean {
        val s = session ?: return false
        val lib = library ?: return false
        val i = s.show.episodes.indexOfFirst { it.key == e.key }
        var j = i + step
        while (j in s.show.episodes.indices) {
            if (lib.canPlay(s.show.episodes[j])) return true
            j += step
        }
        return false
    }

    /** The episode's address on the local server and its subtitle files' addresses. */
    private fun prepare(host: String, shareName: String, address: String, e: Episode): Pair<String, List<String>> {
        // Kept on this phone: no share needed at all (A5).
        g.downloads.video(e.key)?.let { f ->
            lastSize = f.length()
            DebugLog.i("player", "Playing the download on this phone (${f.length() / 1024 / 1024} MB)")
            io.github.patschgoo.anibox.debug.RouteUsed.note("local")
            val prefs = g.settings.effectiveLanguages(library?.prefs)
            val subs = Sidecars.find(e.fileName, g.downloads.files(e.key), "", prefs.subs)
            return f.path to subs.mapNotNull { s -> File(f.parentFile, s.name).takeIf { it.isFile }?.path }
        }
        // On the Shield the drive is plugged in here: mpv opens the file itself (A3), no network, no password.
        LocalDrives.file(shareName, e.path)?.let { f ->
            lastSize = f.length()
            DebugLog.i("player", "Playing from this device's own drive (${f.length() / 1024 / 1024} MB)")
            io.github.patschgoo.anibox.debug.RouteUsed.note("local")
            val dir = f.parentFile
            val names = dir?.listFiles()?.filter { it.isFile }?.map { it.name }.orEmpty()
            val folder = e.path.substringBeforeLast('/', "")
            val prefs = g.settings.effectiveLanguages(library?.prefs)
            val subs = Sidecars.find(e.fileName, names, folder, prefs.subs)
            val subFiles = subs.mapNotNull { s -> dir?.let { File(it, s.name) }?.takeIf { it.isFile }?.path }
            return f.path to subFiles
        }
        // The player's own connection: a failed progress write (which closes the sync one) can't cut it off.
        val conn: SmbConnection = g.shares.connection(host, shareName, g.sync.hints(host, address), Use.PLAYER)
        val size = conn.size(e.path)
        lastSize = size
        DebugLog.i("player", "File size ${size / 1024 / 1024} MB (${e.fileName.substringAfterLast('.', "?")})")
        g.shares.inUse(host)?.address?.let { io.github.patschgoo.anibox.debug.RouteUsed.note("share", it) } // decision 2 A: home, Tailscale or another address
        val folder = e.path.substringBeforeLast('/', "")
        val names = try { conn.list(folder).filter { !it.folder }.map { it.name } } catch (_: IOException) { emptyList() }
        val prefs = g.settings.effectiveLanguages(library?.prefs)
        val subs = Sidecars.find(e.fileName, names, folder, prefs.subs)
        val video = server.add(conn.mediaSource(e.path, size), e.fileName)
        val subUrls = subs.map { server.add(conn.mediaSource(it.path), it.name) }
        return video to subUrls
    }

    // -- while playing -------------------------------------------------------------------------------------

    private fun startTicker() {
        ticker?.cancel()
        ticker = lifecycleScope.launch {
            var tick = 0
            while (isActive) {
                delay(500)
                if (closeIfSwitched()) break
                val m = mpv ?: break
                val st = withContext(mpvThread) { m.state() }
                val s = session ?: break
                if (st.path != currentUrl) continue // the file before is still open, or the next one isn't yet
                if (!st.idle && st.duration > 0) {
                    if (ui.value.loading) ui.update { it.copy(loading = false) }
                    if (!st.paused && !ended) s.tick(st.position, st.duration)
                    // 0.86.0 (kids lock): watching counts as using AniBox; a kids profile's minutes count for its daily limit
                    if (!st.paused && !ended && !extraMode) {
                        g.kids.touched()
                        g.kids.played(0.5)
                        if (timesUp.value != null) pause(true)
                        else if (tick % 10 == 0) g.kids.blockedNow()?.let { why ->
                            timesUp.value = why
                            pause(true)
                        }
                    }
                }
                if (!tracksRead && st.duration > 0) {
                    tracksRead = true
                    val list = withContext(mpvThread) { m.tracks() }
                    val decoder = withContext(mpvThread) { m.decoder() }
                    // The player no longer shows this; "Send debug info" carries it.
                    io.github.patschgoo.anibox.debug.DebugLog.i("player", "Decoder: " + decoder.ifEmpty { "software" })
                    ui.update { it.copy(tracks = list, decoder = decoder) }
                    if (g.settings.matchFrameRate) {
                        val fps = withContext(mpvThread) { m.fps() }
                        runCatching { FrameRateMatch.apply(this@PlayerActivity, fps.toFloat()) }
                    }
                }
                // "Playback info": every second while it shows, else every 5 s for the debug report while playing
                if ((ui.value.statsOn && tick % 2 == 0) || tick % 10 == 0) {
                    val stats = withContext(mpvThread) { m.stats() }
                    val hint = playWatch.add(stats)
                    PlaybackInfo.latest = PlaybackInfo.reportLines(stats, hint)
                    if (ui.value.statsOn) ui.update { it.copy(stats = stats, statsHint = hint) }
                }
                if (tick++ % 4 == 0 && tracksRead) {
                    val raw = withContext(mpvThread) { m.tracks() }
                    val decoder = withContext(mpvThread) { m.decoder() }
                    val lang = g.settings.secondSubLang
                    val on = g.settings.secondSubOn
                    val want = SecondSubs.wanted(raw, lang, on, secondSid)
                    if (want != secondSid || secondFresh) {
                        secondSid = want
                        secondFresh = false
                        withContext(mpvThread) { m.setSecondSub(want) }
                    }
                    val list = SecondSubs.forList(raw, secondSid)
                    val available = SecondSubs.pick(raw, list.firstOrNull { it.type == "sub" && it.selected }?.id, lang) != null
                    val u = ui.value
                    if (list != u.tracks || decoder != u.decoder || u.secondLang != lang || u.secondOn != on || u.secondAvailable != available)
                        ui.update { it.copy(tracks = list, decoder = decoder, secondLang = lang, secondOn = on, secondAvailable = available) }
                }
                ui.update { it.copy(position = st.position, duration = st.duration, paused = st.paused, buffering = st.buffering) }
                if (!st.idle && st.duration > 0 && !ended) checkSkip(st.position, st.duration, st.paused)
                if (st.eof && !ended && st.duration > 0 && System.currentTimeMillis() > ignoreEofUntil) {
                    // mpv says "end of file" too when the share or the Wi-Fi drops: only the real end counts.
                    if (PlaybackSession.reachedEnd(st.position, st.duration)) endOfEpisode(st.duration) else streamDropped(st.position, st.duration)
                }
                // The queue goes out about once a minute while playing.
                if (System.currentTimeMillis() - lastFlush > 60_000) {
                    lastFlush = System.currentTimeMillis()
                    g.scope.launch { g.sync.flush() }
                }
            }
        }
    }

    /** The stream stopped before the episode's end: load it again at that place (twice), then say so; never "watched". */
    private fun streamDropped(position: Double, duration: Double) {
        val again = resume
        DebugLog.w("player", "The stream ended at ${position.toInt()} s of ${duration.toInt()} s, before the episode's end (drop ${drops + 1})")
        if (drops < MAX_DROPS && again != null) {
            drops++
            ignoreEofUntil = System.currentTimeMillis() + 8000
            ui.update { it.copy(buffering = true) }
            again(maxOf(0.0, position - 2))
            return
        }
        ended = true
        session?.pauseOrStop(position, duration)
        g.scope.launch { g.sync.flush() }
        ui.update {
            it.copy(
                controls = true,
                error = Txt.sOr(R.string.err_dropped, "The connection to the share dropped at %1\$s. Your place is kept: tap Retry when the Shield answers again.", clock(position)),
            )
        }
    }

    private fun clock(seconds: Double): String {
        val t = seconds.toInt()
        return if (t >= 3600) "%d:%02d:%02d".format(t / 3600, t / 60 % 60, t % 60) else "%d:%02d".format(t / 60, t % 60)
    }

    private fun endOfEpisode(duration: Double) {
        ended = true
        if (channelId != null) {
            // On a channel: whatever is on air now comes next (nothing to pick, no countdown).
            session?.ended(duration)
            g.scope.launch { g.sync.flush() }
            ui.update { it.copy(skip = null) }
            if (ui.value.sleep == PlayerExtras.END_OF_EPISODE) {
                sleepJob?.cancel(); channelJob?.cancel()
                ui.update { it.copy(finished = true, controls = true, sleep = 0, sleepLeft = 0) }
                return
            }
            tune(finished = true)
            return
        }
        val next = session?.ended(duration)?.takeUnless { once }
        g.scope.launch { g.sync.flush() }
        ui.update { it.copy(skip = null) }
        // Movie night: what the guests picked comes first (the sleep timer still wins)
        // (not after "Watch again" or an extra: those play one thing and stop)
        if (ui.value.sleep != PlayerExtras.END_OF_EPISODE && !once && !extraMode) g.party.next()?.let { k -> if (playKey(k)) return }
        if (next == null) {
            ui.update { it.copy(finished = true, controls = true) }
            return
        }
        // The sleep timer was "end of this episode": stop here, the next one waits.
        if (ui.value.sleep == PlayerExtras.END_OF_EPISODE) {
            sleepJob?.cancel()
            ui.update { it.copy(finished = true, controls = true, nextLabel = next.label, sleep = 0, sleepLeft = 0) }
            return
        }
        if (!g.settings.autoplay) {
            ui.update { it.copy(finished = true, controls = true, nextLabel = next.label) }
            return
        }
        preload(next)
        if (PlayerExtras.askStillWatching(autoStarted)) {
            ui.update { it.copy(stillWatching = true, controls = true, nextLabel = next.label) }
            return
        }
        countdownJob = lifecycleScope.launch {
            for (left in PlaybackSession.COUNTDOWN downTo 1) {
                // spoiler-free mode (0.35.0): the next episode's title and picture wait until it's watched
                val spoil = g.settings.spoilerFree(library?.prefs)
                ui.update { it.copy(countdown = left, nextLabel = next.label, nextTitle = if (spoil) "" else next.title, nextImage = if (spoil) "" else next.image, controls = true) }
                delay(1000)
            }
            ui.update { it.copy(countdown = null) }
            autoStarted++
            open(next, false)
        }
    }

    /** Filler/recap episodes "next" passes over (Settings, else the PC's choice); asked each time, so a change counts at once. */
    private fun passOver(lib: Library): (Episode) -> Boolean = { e ->
        io.github.patschgoo.anibox.library.EpisodeSkip.passOver(e, g.settings.skipFillers(lib.prefs), g.settings.skipRecaps(lib.prefs))
    }

    /** The Skip button while an opening, ending, recap or preview plays; skipped by itself when the setting says so. */
    private fun checkSkip(position: Double, duration: Double, paused: Boolean) {
        // the PC's marks, else what this device found by sound (0.81.0)
        val own = session?.episode?.let { SkipFinder.marks(this, it) }.orEmpty()
        // AniSkip's parts for kinds the PC didn't find; a channel keeps its own rules (only openings and endings)
        val merged = (own + aniskipMarks.filter { a -> own.none { it.kind == a.kind } }).sortedBy { it.start }
        val onChannel = channelId != null
        val marks = if (onChannel) merged else PlayerExtras.withPreview(merged, duration)
        if (marks.isEmpty()) return
        val seg = PlayerExtras.skipAt(marks, position, if (onChannel) setOf(PlayerExtras.OPENING, PlayerExtras.ENDING) else PlayerExtras.ALL_KINDS)
        // On a channel its own rule wins: never (no button either), always, or as your profile says.
        val rule = chDef?.takeIf { channelId != null }?.options?.let { o -> seg?.let { ChannelPlay.autoSkip(o, it.kind == "ending") } }
        if (rule == false) { if (ui.value.skip != null) ui.update { it.copy(skip = null) }; return }
        val autoOp = if (rule == true) true else g.settings.skipOpenings
        val autoEd = if (rule == true) true else g.settings.skipEndings
        val pc = library?.prefs
        val auto = seg != null && PlayerExtras.autoSkip(seg, autoOp, autoEd, skipped,
            recaps = g.settings.skipRecapPart(pc), previews = g.settings.skipPreviewPart(pc))
        if (seg != null && !paused && auto) {
            DebugLog.i("player", "Skipping the ${seg.kind} by itself (${seg.start.toInt()}–${seg.end.toInt()} s)")
            skipPart(seg, duration)
            return
        }
        if (seg != ui.value.skip) ui.update { it.copy(skip = seg) }
    }

    private fun skipPart(seg: io.github.patschgoo.anibox.sync.SkipMark, duration: Double) {
        val m = mpv ?: return
        skipped += seg.start
        ui.update { it.copy(skip = null) }
        // An ending that runs to the end: the same as the episode's end (watched, then the next one).
        val to = if (PlayerExtras.endingIsEnd(seg, duration)) duration - 0.5 else seg.end
        if (channelId != null) chSkipped += maxOf(0.0, to - ui.value.position) // the file runs ahead of the channel's clock
        lifecycleScope.launch(mpvThread) { m.seekTo(to) }
    }

    private fun startSleep(minutes: Int) {
        sleepJob?.cancel()
        ui.update { it.copy(sleep = minutes, sleepLeft = maxOf(minutes, 0), slept = false) }
        if (minutes <= 0) return
        sleepJob = lifecycleScope.launch {
            var left = minutes
            while (left > 0) {
                ui.update { it.copy(sleepLeft = left) }
                delay(60_000)
                left--
            }
            DebugLog.i("player", "The sleep timer paused the episode")
            ui.update { it.copy(sleep = 0, sleepLeft = 0, slept = true, controls = true) }
            if (!ui.value.paused) pause(true)
        }
    }

    private fun pause(paused: Boolean) {
        val m = mpv ?: return
        userPaused = paused
        if (channelId != null) ui.update { it.copy(paused = paused) }
        if (!paused && ui.value.slept) ui.update { it.copy(slept = false) }
        lifecycleScope.launch(mpvThread) { m.setPaused(paused) }
        if (paused) saveNow()
    }

    private fun saveNow() {
        val st = ui.value
        if (channelId != null && chItem?.k.isNullOrEmpty()) return // a break or off air: no episode to keep a place for
        if (!ended) session?.pauseOrStop(st.position, st.duration)
        g.scope.launch { g.sync.flush() } // not the screen's scope: closing the player would cancel it
    }

    private val controls = object : PlayerControlActions {
        override fun togglePause() {
            autoStarted = 0
            if (channelId != null && chDef?.options?.watch?.pause == "off" && !ui.value.paused) { note(R.string.chb_no_pause); return }
            pause(!ui.value.paused)
        }

        override fun backToLive() {
            if (channelId == null) return
            val st = ui.value
            if (!ended && chItem?.k?.isNotEmpty() == true) session?.pauseOrStop(st.position, st.duration)
            clock?.backToLive()
            userPaused = false
            tune()
        }

        override fun skip() {
            autoStarted = 0
            val seg = ui.value.skip ?: return
            skipPart(seg, ui.value.duration)
        }

        override fun keepWatching() {
            autoStarted = 0
            val s = session ?: return
            ui.update { it.copy(stillWatching = false) }
            s.neighbour(1)?.let { open(it, false) }
        }

        override fun setSleep(minutes: Int) = startSleep(minutes)

        override fun seekTo(seconds: Double) {
            autoStarted = 0
            if (!seekAllowed()) return
            val m = mpv ?: return
            stopCountdown()
            lifecycleScope.launch(mpvThread) { m.seekTo(seconds) }
        }

        override fun jumpSeconds(): Double = g.settings.skipSeconds.toDouble()

        override fun scrubStart(): Boolean {
            autoStarted = 0
            if (!seekAllowed()) return false
            val m = mpv ?: return false
            stopCountdown()
            scrubResume = !ui.value.paused
            lifecycleScope.launch(mpvThread) { m.setPaused(true) }
            return true
        }

        override fun scrubTo(seconds: Double) {
            val m = mpv ?: return
            lifecycleScope.launch(mpvThread) { m.seekFast(seconds) }
        }

        override fun scrubEnd(seconds: Double) {
            val m = mpv ?: return
            val resume = scrubResume
            scrubResume = false
            lifecycleScope.launch(mpvThread) {
                m.seekTo(seconds)
                if (resume) m.setPaused(false)
            }
        }

        override fun seekBy(seconds: Double) {
            autoStarted = 0
            if (!seekAllowed()) return
            val m = mpv ?: return
            stopCountdown()
            lifecycleScope.launch(mpvThread) { m.seekBy(seconds) }
        }

        override fun toggleControls() = ui.update { it.copy(controls = !it.controls) }
        override fun showControls() = ui.update { it.copy(controls = true) }

        override fun next() = step(1)
        override fun previous() = step(-1)

        override fun playNow() {
            autoStarted = 0
            countdownJob?.cancel()
            val s = session ?: return
            s.neighbour(1)?.let { ui.update { u -> u.copy(countdown = null) }; open(it, false) }
        }

        override fun cancelCountdown() {
            countdownJob?.cancel()
            ui.update { it.copy(countdown = null, finished = true) }
        }

        override fun audio(track: Track) {
            val m = mpv ?: return
            lifecycleScope.launch(mpvThread) { m.setAudio(track.id) }
            if (track.lang.isNotEmpty()) session?.let { g.settings.setShowLanguage(it.show.id, audio = track.lang) }
            tracksRead = false
        }

        override fun subtitle(track: Track?) {
            val m = mpv ?: return
            lifecycleScope.launch(mpvThread) { m.setSub(track?.id) }
            session?.let { g.settings.setShowLanguage(it.show.id, sub = track?.lang?.ifEmpty { null } ?: if (track == null) "no" else "") }
            tracksRead = false
        }

        override fun subDelayBy(seconds: Double) {
            val s = session ?: return
            val v = if (seconds == 0.0) 0.0 else io.github.patschgoo.anibox.library.SubDelay.step(ui.value.subDelay, seconds)
            g.settings.setSubDelay(s.show.id, v)
            ui.update { it.copy(subDelay = v) }
            val m = mpv ?: return
            lifecycleScope.launch(mpvThread) { m.moveSubtitles(v) }
        }

        override fun setSecondSubs(on: Boolean) {
            g.settings.secondSubOn = on
            ui.update { it.copy(secondOn = on) }
        }

        override fun togglePlaybackInfo() {
            val on = !ui.value.statsOn
            ui.update { it.copy(statsOn = on, stats = if (on) it.stats else null, statsHint = PlaybackHint.NONE) }
            if (!on) return
            val m = mpv ?: return
            lifecycleScope.launch {
                val stats = withContext(mpvThread) { m.stats() }
                val hint = playWatch.add(stats)
                if (ui.value.statsOn) ui.update { it.copy(stats = stats, statsHint = hint) }
            }
        }

        override fun findSubs() {
            val s = session ?: return
            val e = s.episode ?: return
            val lib = library ?: return
            ui.update { it.copy(online = OnlineSubs()) }
            lifecycleScope.launch {
                val problems = ArrayList<String>()
                val langs = g.settings.effectiveLanguages(lib.prefs).subs
                val found = withContext(Dispatchers.IO) { g.subtitles.search(s.show, e, langs, problems) }
                if (ui.value.online != null) ui.update { it.copy(online = OnlineSubs(found, problems)) }
            }
        }

        override fun pickOnline(result: io.github.patschgoo.anibox.subs.SubResult) {
            val e = session?.episode ?: return
            val o = ui.value.online ?: return
            ui.update { it.copy(online = o.copy(busy = true, problems = emptyList())) }
            lifecycleScope.launch {
                try {
                    val f = withContext(Dispatchers.IO) { g.subtitles.download(e, result) }
                    mpv?.let { m -> withContext(mpvThread) { m.addSub(f.absolutePath) } }
                    tracksRead = false
                    ui.update { it.copy(online = null) }
                } catch (x: java.io.IOException) {
                    DebugLog.w("subs", "Subtitle download failed", x)
                    ui.update { it.copy(online = it.online?.copy(busy = false, problems = listOf((x as? io.github.patschgoo.anibox.subs.SubError)?.shown ?: x.message ?: Txt.sOr(R.string.rvp_download_failed, "The download failed.")))) }
                }
            }
        }

        override fun closeOnline() = ui.update { it.copy(online = null) }

        override fun openSpeech() {
            io.github.patschgoo.anibox.speech.SpeechSubs.clear()
            ui.update { it.copy(speechOpen = true) }
        }

        override fun closeSpeech() = ui.update { it.copy(speechOpen = false) }

        override fun startSpeech() {
            val s = session ?: return
            val e = s.episode ?: return
            val lib = library ?: return
            io.github.patschgoo.anibox.speech.SpeechSubs.start(this@PlayerActivity, lib, s.show, e)
        }

        override fun cancelSpeech() = io.github.patschgoo.anibox.speech.SpeechSubs.cancel()

        override fun close() {
            saveNow()
            finish()
        }

        override suspend fun preview(seconds: Double): android.graphics.Bitmap? = seekPreview.frame(seconds)

        override fun castToTv() {
            val s = session ?: return
            val e = s.episode ?: return
            val at = (ui.value.position * 1000).toLong()
            pause(true) // saves the place too
            DebugLog.i("cast", "From the player to the TV at ${at / 1000} s")
            startActivity(
                Intent(this@PlayerActivity, io.github.patschgoo.anibox.MainActivity::class.java)
                    .setAction(io.github.patschgoo.anibox.cast.TvRemote.ACTION_CAST_FROM_PLAYER)
                    .putExtra("show", s.show.id).putExtra("episode", e.key).putExtra("at_ms", at)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            )
            finish()
        }

        override fun sendDebug() {
            try {
                DebugReport.send(this@PlayerActivity, "from the player: ${ui.value.error.orEmpty().take(120)}", PlaybackInfo.latest.orEmpty())
            } catch (e: Exception) {
                DebugLog.e("debug", "Couldn't make the debug info", e)
                val why = Txt.sOr(R.string.rvp_debug_failed, "The debug info couldn't be made (%1\$s).", e.javaClass.simpleName)
                ui.update { it.copy(error = (it.error ?: "") + "\n\n" + why) }
            }
        }

        override fun playOnMobileData() {
            mobileOk = true
            retry()
        }

        override fun retry() {
            if (channelId != null) {
                ui.update { it.copy(error = null, signInShare = null, mobileAsk = false) }
                tune()
                return
            }
            // the episode asked for last: the session only moves on once a file is open and handed to mpv
            val e = opening ?: session?.episode ?: return
            ui.update { it.copy(error = null, signInShare = null, mobileAsk = false) }
            open(e, false)
        }

        override fun signIn(user: String, password: String) {
            val st = ui.value
            val host = st.signInHost ?: return
            val share = st.signInShare ?: return
            if (!g.credentials.setShare(host, share, SignIn(user.trim(), password))) {
                ui.update { it.copy(error = Txt.sOr(R.string.err_keystore_short, "This phone couldn't keep the password safely. Nothing was saved.")) }
                return
            }
            g.shares.reset(host)
            retry()
        }
    }

    /** On a channel: only when it allows seeking, and never in a break or off air. */
    private fun seekAllowed(): Boolean {
        if (channelId == null) return true
        val ok = chDef?.options?.watch?.seek != false && chItem?.k?.isNotEmpty() == true
        if (!ok) note(R.string.chb_no_seek)
        return ok
    }

    /** Seeking after the end (or during the countdown): watching on, no next episode by itself. */
    private fun stopCountdown() {
        ended = false
        ignoreEofUntil = System.currentTimeMillis() + 1500
        if (countdownJob?.isActive == true || ui.value.finished) {
            countdownJob?.cancel()
            ui.update { it.copy(countdown = null, finished = false, nextLabel = "") }
        }
        if (ui.value.stillWatching) ui.update { it.copy(stillWatching = false, nextLabel = "") }
    }

    /** Movie night: the guests' page sees this player and may use it (when the host allows it). */
    private val partyPlayer = object : io.github.patschgoo.anibox.party.PartyPlayer {
        override fun now(): io.github.patschgoo.anibox.party.PartyNow {
            val st = ui.value
            val s = session ?: return io.github.patschgoo.anibox.party.PartyNow(false)
            return io.github.patschgoo.anibox.party.PartyNow(s.episode != null, s.show.title, st.episode, st.position, st.duration, st.paused)
        }

        override fun command(cmd: String, value: Double?, key: String?) {
            runOnUiThread {
                when (cmd) {
                    "play-pause" -> controls.togglePause()
                    "seek-rel" -> controls.seekBy(value ?: 0.0)
                    "next" -> controls.next()
                    "prev" -> controls.previous()
                    "play-episode" -> key?.let { playKey(it) }
                }
            }
        }
    }

    /** Plays [key] from the party list now (another show too); false when it isn't in the library. */
    private fun playKey(key: String): Boolean {
        val lib = library ?: return false
        val (show, i) = lib.episode(key) ?: run { g.party.played(key); return false }
        val e = show.episodes[i]
        if (!lib.playable(e)) { g.party.played(key); return false }
        val st = ui.value
        if (!ended && session?.episode != null) session?.pauseOrStop(st.position, st.duration)
        countdownJob?.cancel()
        // a show's own episodes (never the extras' session, which saves nothing)
        if (extraMode || session?.show?.id != show.id) session = PlaybackSession(show, g.store, { lib.canPlay(it) }, g.settings.resumeBack, passOver = passOver(lib))
        extraMode = false
        g.party.played(key)
        autoStarted = 0
        open(e, false)
        return true
    }

    private fun step(dir: Int) {
        autoStarted = 0
        channelId?.let { id ->
            // Channel up / down.
            val st = ui.value
            if (!ended && !chItem?.k.isNullOrEmpty()) session?.pauseOrStop(st.position, st.duration)
            g.scope.launch { g.sync.flush() }
            channelId = library?.let { g.channels.neighbour(it, id, dir) } ?: id
            ended = false
            userPaused = false
            tune()
            return
        }
        val s = session ?: return
        val target = s.neighbour(dir) ?: return
        countdownJob?.cancel()
        if (!ended) {
            val st = ui.value
            s.pauseOrStop(st.position, st.duration)
        }
        g.scope.launch { g.sync.flush() }
        open(target, false)
    }

    // -- sound focus -----------------------------------------------------------------------------------------

    private fun requestFocus() {
        val am = getSystemService(AudioManager::class.java) ?: return
        val req = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
            .setOnAudioFocusChangeListener { change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_LOSS -> pause(true)
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> if (!ui.value.paused) {
                        resumeOnFocus = true
                        pause(true)
                    }
                    AudioManager.AUDIOFOCUS_GAIN -> if (resumeOnFocus) {
                        resumeOnFocus = false
                        pause(false)
                    }
                }
            }
            .build().also { focusRequest = it }
        am.requestAudioFocus(req)
    }

    // -- the activity's life -----------------------------------------------------------------------------

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        (opening ?: session?.episode)?.key?.let { outState.putString(STATE_KEY, it) }
        outState.putString(STATE_WHO, who)
    }

    override fun onStart() {
        super.onStart()
        closeIfSwitched() // before its picture shows again
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideBars() else stopScrub()
    }

    /** 0.76.0: a hold to rewind/fast-forward ends like letting go (its key's release may never come here). */
    private fun stopScrub() {
        ui.update { it.copy(scrubStop = it.scrubStop + 1) }
    }

    override fun onPause() {
        super.onPause()
        stopScrub()
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        g.kids.touched()
    }

    override fun onStop() {
        super.onStop()
        g.kids.flushWatch() // 0.86.0: today's watching goes out with the next sync
        // 0.76.0: a hold that was on doesn't start playing again in the background when its end catches up
        scrubResume = false
        stopScrub()
        // Gone to the background (or the screen went off): pause and keep the place.
        if (!isChangingConfigurations && !ui.value.paused) pause(true) else saveNow()
    }

    override fun onDestroy() {
        super.onDestroy()
        seekPreview.release()
        PlaybackInfo.latest = null // the debug report only carries playback numbers while something plays
        runCatching { FrameRateMatch.restore(this) }
        io.github.patschgoo.anibox.ui.AniLook.darkHold = (io.github.patschgoo.anibox.ui.AniLook.darkHold - 1).coerceAtLeast(0)
        if (g.party.player === partyPlayer) g.party.player = null
        mediaJob?.cancel()
        media?.release()
        media = null
        try { unregisterReceiver(noisy) } catch (_: IllegalArgumentException) {}
        focusRequest?.let { getSystemService(AudioManager::class.java)?.abandonAudioFocusRequest(it) }
        if (!ended && session?.episode != null && (channelId == null || !chItem?.k.isNullOrEmpty())) {
            val st = ui.value
            session?.pauseOrStop(st.position, st.duration)
            g.scope.launch { g.sync.flush() }
        }
        ticker?.cancel()
        val m = mpv
        mpv = null
        server.stop()
        // After every call already waiting for mpv's thread.
        mpvExecutor.execute { m?.destroy() }
        mpvExecutor.shutdown()
    }

    private fun hideBars() {
        val c = WindowInsetsControllerCompat(window, window.decorView)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        c.hide(WindowInsetsCompat.Type.systemBars())
    }

    // -- mpv's events (on mpv's thread) --------------------------------------------------------------------

    override fun fileLoaded() {
        tracksRead = false
    }

    override fun endFile(error: Boolean, code: Int) {
        if (!error || currentUrl.isEmpty()) return // not the episode before, while the next one is being opened
        val said = mpv?.problems().orEmpty()
        DebugLog.w("player", "mpv couldn't play the file (${MpvPlayer.errorName(code)}). Its last warnings: ${said.joinToString(" | ").ifEmpty { "none" }}")
        lifecycleScope.launch {
            val again = reload
            if (!triedSafe && again != null) {
                triedSafe = true
                again()
                return@launch
            }
            ui.update { it.copy(loading = false, error = errorText(code, said)) }
        }
    }

    /** What the error box says: mpv's reason in words, its last message, and what to do. */
    private fun errorText(code: Int, said: List<String>): String {
        val why = when (code) {
            dev.jdtech.mpv.MPVLib.MpvError.MPV_ERROR_LOADING_FAILED -> Txt.sOr(R.string.rvp_why_loading, "it couldn't read the file. Is the Shield still on, and is the file all there?")
            dev.jdtech.mpv.MPVLib.MpvError.MPV_ERROR_VO_INIT_FAILED -> Txt.sOr(R.string.rvp_why_vo, "the picture output didn't start on this phone.")
            dev.jdtech.mpv.MPVLib.MpvError.MPV_ERROR_AO_INIT_FAILED -> Txt.sOr(R.string.rvp_why_ao, "the sound output didn't start on this phone.")
            dev.jdtech.mpv.MPVLib.MpvError.MPV_ERROR_NOTHING_TO_PLAY -> Txt.sOr(R.string.rvp_why_nothing, "it found no picture or sound it can play in this file.")
            dev.jdtech.mpv.MPVLib.MpvError.MPV_ERROR_UNKNOWN_FORMAT -> Txt.sOr(R.string.rvp_why_format, "it doesn't know this file type, or the file isn't all there.")
            else -> Txt.sOr(R.string.rvp_why_other, "it stopped with an error (%1\$s).", MpvPlayer.errorName(code))
        }
        val last = said.lastOrNull { it.contains("error", ignoreCase = true) || it.contains("fail", ignoreCase = true) } ?: said.lastOrNull()
        return buildString {
            append(Txt.sOr(R.string.rvp_mpv_failed, "mpv couldn't play this file: %1\$s", why))
            if (last != null) append("\n\n").append(Txt.sOr(R.string.rvp_mpv_said, "mpv said: %1\$s", DebugLog.scrub(last).take(220)))
            append("\n\n").append(Txt.sOr(R.string.rvp_mpv_send, "Tap “Send debug info” to send us what happened."))
        }
    }

    companion object {
        /** Said yes to mobile data once: not asked again until the app closes. */
        @Volatile private var mobileOk = false
        private const val EXTRA_SHOW = "show"
        private const val EXTRA_KEY = "key"
        private const val EXTRA_FROM_START = "fromStart"
        private const val EXTRA_CHANNEL = "channel"
        private const val EXTRA_ONCE = "once"
        private const val EXTRA_EXTRA = "extra"
        private const val STATE_KEY = "playing"
        private const val STATE_WHO = "who"
        private const val MAX_DROPS = 2

        fun intent(context: Context, showId: String, key: String, fromStart: Boolean): Intent =
            Intent(context, PlayerActivity::class.java)
                .putExtra(EXTRA_SHOW, showId)
                .putExtra(EXTRA_KEY, key)
                .putExtra(EXTRA_FROM_START, fromStart)

        /** "Watch again": [key] from the start, and nothing after it. */
        fun again(context: Context, showId: String, key: String): Intent = intent(context, showId, key, true).putExtra(EXTRA_ONCE, true)
        /** One of a show's extras (0.38.0): from the start, never saved as watched, nothing plays on after it. */
        fun extra(context: Context, showId: String, key: String): Intent = intent(context, showId, key, true).putExtra(EXTRA_EXTRA, true)

        /** Tunes in to one of your own channels. */
        fun channel(context: Context, channelId: String): Intent =
            Intent(context, PlayerActivity::class.java).putExtra(EXTRA_CHANNEL, channelId)
    }
}
