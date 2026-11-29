package io.github.patschgoo.anibox.data

import android.content.Context
import io.github.patschgoo.anibox.AppGraph
import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.extras.ChannelPlay
import io.github.patschgoo.anibox.live.Codec
import io.github.patschgoo.anibox.live.ExtractorReader
import io.github.patschgoo.anibox.live.FrameReader
import io.github.patschgoo.anibox.live.LiveChannel
import io.github.patschgoo.anibox.live.LiveSource
import io.github.patschgoo.anibox.live.LiveStream
import io.github.patschgoo.anibox.live.Programme
import io.github.patschgoo.anibox.live.Slate
import io.github.patschgoo.anibox.live.Slot
import io.github.patschgoo.anibox.live.TrackFormat
import io.github.patschgoo.anibox.live.TunerBackend
import io.github.patschgoo.anibox.live.TunerServer
import io.github.patschgoo.anibox.net.LocalDrives
import io.github.patschgoo.anibox.net.Use
import io.github.patschgoo.anibox.sync.Library
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicInteger

/** What the Settings card shows. */
data class LiveTvState(
    val on: Boolean = false,
    val running: Boolean = false,
    val error: String = "",
    val address: String = "",
    val watching: Int = 0,
    val channels: Int = 0,
    /** The last few things that happened (tuned in, on air, gaps), newest last. */
    val events: List<String> = emptyList(),
)

/**
 * "Show my channels in Plex" (a test): this device acts as a network TV tuner for Plex Live TV & DVR, with your
 * channels and their guide. Plex on the same Shield adds it by address; nothing on the drives or in Plex changes
 * until you add it there. Files are passed on unchanged, so a channel should hold H.264 (or HEVC) with AAC, AC-3
 * or E-AC-3 sound.
 */
/** A break's clip in the tuner's stream: "clip:" + the file on this device. */
private const val CLIP = "clip:"

class LiveTvRepo(private val app: Context, private val graph: AppGraph) {
    private val prefs = app.getSharedPreferences("live_tv", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(LiveTvState(on = prefs.getBoolean("on", false)))
    val state: StateFlow<LiveTvState> = _state.asStateFlow()
    private var server: TunerServer? = null
    private val watching = AtomicInteger()
    private val events = ArrayDeque<String>()

    val enabled get() = prefs.getBoolean("on", false)

    /** This install's tuner id (Plex remembers a tuner by it). */
    private val deviceId: String
        get() = prefs.getString("id", null) ?: TunerServer.makeId(java.security.SecureRandom().nextLong() and 0x0FFFFFFFL shl 4)
            .also { prefs.edit().putString("id", it).apply() }

    fun address(): String = graph.home.ownAddress().let { if (it.isEmpty()) "" else "http://$it:${TunerServer.DEFAULT_PORT}" }

    private fun note(text: String) {
        DebugLog.i("livetv", text)
        synchronized(events) {
            val clock = java.time.LocalTime.now().withNano(0).toString()
            events.addLast("$clock  $text")
            while (events.size > 8) events.removeFirst()
        }
        refresh()
    }

    private fun refresh() {
        val s = server
        _state.value = LiveTvState(
            on = enabled, running = s?.isRunning == true, error = _state.value.error.takeIf { s?.isRunning != true }.orEmpty(),
            address = address(), watching = watching.get(), channels = graph.sync.library.value?.channels?.size ?: 0,
            events = synchronized(events) { events.toList() },
        )
    }

    fun setOn(on: Boolean) {
        prefs.edit().putBoolean("on", on).apply()
        if (on) io.github.patschgoo.anibox.live.LiveTvService.start(app) else io.github.patschgoo.anibox.live.LiveTvService.stop(app)
        refresh()
    }

    /** Called by the service. */
    @Synchronized
    fun startServer() {
        if (server?.isRunning == true) return
        val s = TunerServer(backend, deviceId, log = { DebugLog.i("livetv", it) })
        try {
            s.start()
            server = s
            _state.value = _state.value.copy(error = "")
            note("Tuner on at ${address().ifEmpty { "port ${TunerServer.DEFAULT_PORT}" }}")
        } catch (e: Exception) {
            DebugLog.w("livetv", "Couldn't start the tuner", e)
            _state.value = _state.value.copy(error = e.message ?: e.javaClass.simpleName)
            refresh()
        }
    }

    @Synchronized
    fun stopServer() {
        server?.stop()
        server = null
        refresh()
    }

    private fun library(): Library? {
        graph.sync.awaitLoaded()
        return graph.sync.library.value
    }

    private fun channelList(lib: Library): List<LiveChannel> = lib.channels.mapIndexed { i, c ->
        LiveChannel(if (c.def.number > 0) c.def.number else i + 1, c.def.name.ifEmpty { "AniBox ${i + 1}" }, c.def.id)
    }

    private val slate: Slate? by lazy {
        try {
            val frame = app.assets.open("live/black-1080.h264").use { it.readBytes() }
            val silence = app.assets.open("live/silence-48k-stereo.aac").use { it.readBytes() }
            Slate(TrackFormat(Codec.H264), frame, TrackFormat(Codec.AAC, emptyList(), 48000, 2), silence)
        } catch (e: Exception) {
            DebugLog.w("livetv", "No black picture for the gaps", e); null
        }
    }

    private val backend = object : TunerBackend {
        override fun channels(): List<LiveChannel> = library()?.let(::channelList).orEmpty()

        override fun guide(channel: LiveChannel): List<Programme> {
            val lib = library() ?: return emptyList()
            val def = lib.channels.firstOrNull { it.def.id == channel.id }?.def ?: return emptyList()
            return graph.channels.guide(lib, graph.store.all(), channel.id, hours = 36).filter { !it.off }.map { it ->
                val show = lib.show(it.sh)
                val ep = show?.episodes?.firstOrNull { e -> e.key == it.k }
                val film = show != null && (show.kind == "movie" || show.type.equals("MOVIE", true))
                Programme(
                    start = it.s, stop = it.e,
                    title = show?.title ?: it.t,
                    episode = if (film) "" else listOf(ep?.label ?: it.l, ep?.title.orEmpty()).filter { s -> s.isNotEmpty() }.joinToString(" · "),
                    description = ep?.plot?.takeIf { p -> p.isNotEmpty() } ?: show?.description.orEmpty(),
                    season = ep?.season, number = ep?.number?.toInt(),
                    isNew = def.labels && it.isNew, repeat = def.labels && it.rep, film = film,
                )
            }
        }

        override fun stream(channel: LiveChannel, out: OutputStream, stillWanted: () -> Boolean) {
            val lib = library() ?: return
            val source = object : LiveSource {
                override fun slot(now: Double): Slot {
                    val current = library() ?: lib
                    // The schedule as it plays (breaks and an episode's two parts as they are); the guide shows it without breaks.
                    val on = graph.channels.on(current, graph.store.all(), channel.id, now, raw = true) ?: return Slot(null, 0.0, now + 600)
                    val item = on.onAir.item
                    if (item != null && item.isBreak) {
                        // A break: your clip (a video copied into the sync folder's clips/), else black and silence.
                        val at = ChannelPlay.breakAt(item, now) ?: return Slot(null, 0.0, item.e)
                        val clip = current.clips.firstOrNull { it.id == at.part.c && !it.picture }
                        val file = clip?.let { c -> try { runBlocking { graph.sync.clip(c.file) } } catch (_: Exception) { null } }
                        return if (file != null) Slot(CLIP + file.path, at.into, at.partEnd, "Break ${at.index + 1}/${at.count}")
                        else Slot(null, 0.0, at.partEnd)
                    }
                    val ep = item?.takeIf { !it.off && it.k.isNotEmpty() }?.let { current.episode(it.k) }
                    if (item == null || ep == null || !current.playable(ep.first.episodes[ep.second])) {
                        return Slot(null, 0.0, item?.e ?: on.onAir.next?.s ?: (now + 600))
                    }
                    return Slot(item.k, item.fileStart + on.onAir.offset, item.e, "${ep.first.title} · ${item.l}")
                }

                override fun open(id: String, offset: Double): FrameReader {
                    val current = library() ?: lib
                    if (id.startsWith(CLIP)) return ExtractorReader.file(id.removePrefix(CLIP), offset, graph.settings.effectiveLanguages(current.prefs).audio)
                    val (show, i) = current.episode(id) ?: throw IllegalStateException("not in the library any more")
                    val e = show.episodes[i]
                    val share = current.share(e.share) ?: throw IllegalStateException("only on the PC")
                    val langs = graph.settings.effectiveLanguages(current.prefs).audio
                    val reader = LocalDrives.file(share.share, e.path)?.let { f -> ExtractorReader.file(f.path, offset, langs) } ?: run {
                        val conn = graph.shares.connection(share.host, share.share, graph.sync.hints(share.host, share.address, share.tailscale), Use.LIVE)
                        ExtractorReader.source(conn.mediaSource(e.path), offset, langs)
                    }
                    if (reader.soundNote.isNotEmpty()) note("${channel.number}: sound ${reader.soundNote}")
                    return reader
                }
            }
            val stream = LiveStream(source, out, slate, log = { note("${channel.number}: $it") })
            val wake = (app.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager)
                ?.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "AniBox:livetv")
            watching.incrementAndGet()
            note("Plex tuned in to ${channel.number} ${channel.name}")
            val watcher = Thread {
                try { while (stillWanted()) Thread.sleep(2000) } catch (_: InterruptedException) {}
                stream.stop()
            }.apply { isDaemon = true; start() }
            try {
                wake?.acquire(12 * 3600 * 1000L)
                stream.run()
            } catch (e: Exception) {
                note("${channel.number}: stream ended (${e.javaClass.simpleName})")
            } finally {
                watcher.interrupt()
                try { if (wake?.isHeld == true) wake.release() } catch (_: Exception) {}
                watching.decrementAndGet()
                note("Plex left ${channel.number}")
            }
        }
    }
}
