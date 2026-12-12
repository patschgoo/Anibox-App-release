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
    /** "Test the tuner": running, and what the last test found. */
    val testing: Boolean = false,
    val test: TunerTest? = null,
)

/** What "Test the tuner" found. [problem]: discover | lineup | none | busy | stream | "" (the stream was read). */
data class TunerTest(
    val address: String,
    val problem: String = "",
    val detail: String = "",
    val channels: Int = 0,
    val channel: String = "",
    val firstByteMs: Long = 0,
    val probe: io.github.patschgoo.anibox.live.TsProbe.Result? = null,
) {
    val ok: Boolean get() = problem.isEmpty() && probe?.ok == true
}

/**
 * "Show my channels in Plex" (a test): this device acts as a network TV tuner for Plex Live TV & DVR, with your
 * channels and their guide. Plex on the same Shield adds it by address; nothing on the drives or in Plex changes
 * until you add it there. The picture is passed on unchanged, so a channel should hold H.264 (or HEVC) files; the
 * sound always goes out as AAC (other kinds are converted on the way).
 */
/** A break's clip in the tuner's stream: "clip:" + the file on this device. */
private const val CLIP = "clip:"

/** Plex reads a tuner's guide about once a day: three days are always in it. */
private const val GUIDE_HOURS = 72

class LiveTvRepo(private val app: Context, private val graph: AppGraph) {
    private val prefs = app.getSharedPreferences("live_tv", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(LiveTvState(on = prefs.getBoolean("on", false)))
    val state: StateFlow<LiveTvState> = _state.asStateFlow()
    private var server: TunerServer? = null
    private val watching = AtomicInteger()
    private val events = ArrayDeque<String>()
    /** More of the same for the debug info (the card shows the last 8). */
    private val history = ArrayDeque<String>()

    val enabled get() = prefs.getBoolean("on", false)

    /** How many channels Plex is watching right now (an automatic update waits for them, [InUse]). */
    val watchingNow: Int get() = watching.get()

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
            history.addLast("$clock  $text")
            while (history.size > 60) history.removeFirst()
        }
        refresh()
    }

    private fun refresh() {
        val s = server
        _state.value = _state.value.copy(
            on = enabled, running = s?.isRunning == true, error = _state.value.error.takeIf { s?.isRunning != true }.orEmpty(),
            address = address(), watching = watching.get(), channels = graph.sync.library.value?.channels?.size ?: 0,
            events = synchronized(events) { events.toList() },
        )
    }

    /** 0.66.0 (risk check R6): the address of a Plex server on another device that may use the tuner ("" = this device only). */
    var plexElsewhere: String
        get() = prefs.getString("plex_elsewhere", "") ?: ""
        set(v) { prefs.edit().putString("plex_elsewhere", v.trim().take(200)).apply() }

    fun setOn(on: Boolean) {
        prefs.edit().putBoolean("on", on).apply()
        if (on) io.github.patschgoo.anibox.live.LiveTvService.start(app) else io.github.patschgoo.anibox.live.LiveTvService.stop(app)
        refresh()
    }

    /** Called by the service. */
    @Synchronized
    fun startServer() {
        if (server?.isRunning == true) return
        val s = TunerServer(backend, deviceId, log = { DebugLog.i("livetv", it) }, plexElsewhere = { plexElsewhere })
        try {
            s.start()
            server = s
            _state.value = _state.value.copy(error = "")
            note("Tuner on at ${address().ifEmpty { "port ${TunerServer.DEFAULT_PORT}" }}")
        } catch (e: Exception) {
            DebugLog.w("livetv", "Couldn't start the tuner", e)
            // review UX-012: the sentence in the phone's language, the system's own reason after it
            _state.value = _state.value.copy(error = io.github.patschgoo.anibox.ui.Txt.sOr(io.github.patschgoo.anibox.R.string.live_err_start,
                "The tuner couldn't start: %1\$s", e.message ?: e.javaClass.simpleName))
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

    private fun channelList(lib: Library): List<LiveChannel> {
        // A channel without a number gets a free one, never another channel's.
        val numbers = TunerServer.guideNumbers(lib.channels.map { it.def.number })
        return lib.channels.mapIndexed { i, c -> LiveChannel(numbers[i], c.def.name.ifEmpty { "AniBox ${i + 1}" }, c.def.id) }
    }

    /** For the debug info: the state, what Plex asked the tuner lately and what the streams did. */
    fun debugLines(): List<String> {
        val st = _state.value
        val out = ArrayList<String>()
        out += "Plex Live TV: ${if (st.on) "on" else "off"}, tuner ${if (st.running) "running" else "not running"}" +
            (if (st.error.isNotEmpty()) ", error: ${st.error}" else "") + ", ${st.watching} watching, ${st.channels} channels"
        st.test?.let { t ->
            val p = t.probe
            out += "  Last tuner test: " + (if (t.problem.isNotEmpty()) "${t.problem} ${t.detail}" else if (p == null) "nothing read" else
                "${if (t.ok) "fine" else "not fine"}: ${p.videoName()} ${p.width}x${p.height}, ${p.audioName()}, ${p.kbit} kbit/s, " +
                "${p.videoFrames} pictures (${p.keyFrames} key), ${p.audioFrames} sound frames, PCR ${p.pcrs} (longest gap ${p.pcrMaxGapMs} ms, " +
                "${p.pcrBackwards} back), ${p.continuityErrors} packets missing, ${p.pmtVersions} table versions, first byte after ${t.firstByteMs} ms")
        }
        val asked = server?.requests().orEmpty()
        out += "  What the tuner was asked (${asked.size}):"
        asked.forEach { out += "    $it" }
        val did = synchronized(events) { history.toList() }
        out += "  What the streams did (${did.size}):"
        did.forEach { out += "    $it" }
        return out
    }

    /**
     * "Test the tuner": asks this device's own tuner what Plex would ask (discover.json, lineup.json), reads five
     * seconds of the first channel's stream and looks at it ([io.github.patschgoo.anibox.live.TsProbe]). Takes one
     * of the two tuners for those seconds. Changes nothing.
     */
    fun testTuner() {
        if (_state.value.testing) return
        _state.value = _state.value.copy(testing = true)
        Thread({
            val result = try { runTest() } catch (e: Exception) { TunerTest("", "stream", e.message ?: e.javaClass.simpleName) }
            DebugLog.i("livetv", "Tuner test: ${if (result.ok) "fine" else "not fine"} ${result.problem} ${result.detail}")
            _state.value = _state.value.copy(testing = false, test = result)
        }, "anibox-tuner-test").start()
    }

    /** A plain GET over a socket (this device's own tuner; HttpURLConnection may not use plain HTTP to a home address). */
    private fun get(host: String, path: String, seconds: Double, max: Int): Triple<Int, ByteArray, Long> {
        java.net.Socket().use { s ->
            s.connect(java.net.InetSocketAddress(host, TunerServer.DEFAULT_PORT), 4000)
            s.soTimeout = 6000
            s.getOutputStream().write("GET $path HTTP/1.1\r\nHost: $host:${TunerServer.DEFAULT_PORT}\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
            val input = java.io.BufferedInputStream(s.getInputStream(), 64 * 1024)
            val head = StringBuilder()
            while (head.length < 8192 && !head.endsWith("\r\n\r\n")) { val c = input.read(); if (c < 0) break; head.append(c.toChar()) }
            val code = head.lineSequence().firstOrNull()?.split(' ')?.getOrNull(1)?.toIntOrNull() ?: 0
            val body = java.io.ByteArrayOutputStream()
            val buf = ByteArray(32 * 1024)
            val start = System.currentTimeMillis()
            var first = -1L
            try {
                while (body.size() < max && System.currentTimeMillis() - start < seconds * 1000) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (first < 0) first = System.currentTimeMillis() - start
                    body.write(buf, 0, n)
                }
            } catch (_: java.net.SocketTimeoutException) {}
            return Triple(code, body.toByteArray(), first.coerceAtLeast(0))
        }
    }

    /** For "Check my setup": null when this device's tuner answers at its address, else what went wrong. */
    fun answers(): String? = try {
        val r = get(graph.home.ownAddress().ifEmpty { "127.0.0.1" }, "/discover.json", 4.0, 1 shl 16)
        if (r.first == 200) null else "HTTP ${r.first}"
    } catch (e: Exception) {
        e.message ?: e.javaClass.simpleName
    }

    private fun runTest(): TunerTest {
        val host = graph.home.ownAddress().ifEmpty { "127.0.0.1" }
        val address = "$host:${TunerServer.DEFAULT_PORT}"
        val discover = try { get(host, "/discover.json", 5.0, 1 shl 20) } catch (e: Exception) { return TunerTest(address, "discover", e.message ?: e.javaClass.simpleName) }
        val okDiscover = discover.first == 200 && try { org.json.JSONObject(String(discover.second)).optString("DeviceID").isNotEmpty() } catch (_: Exception) { false }
        if (!okDiscover) return TunerTest(address, "discover", "HTTP ${discover.first}")
        val lineup = try {
            val l = get(host, "/lineup.json", 5.0, 1 shl 20)
            if (l.first != 200) return TunerTest(address, "lineup", "HTTP ${l.first}")
            org.json.JSONArray(String(l.second))
        } catch (e: Exception) { return TunerTest(address, "lineup", e.message ?: e.javaClass.simpleName) }
        if (lineup.length() == 0) return TunerTest(address, "none")
        val first = lineup.getJSONObject(0)
        val number = first.optString("GuideNumber")
        val name = "$number ${first.optString("GuideName")}"
        val stream = get(host, "/stream/$number", 5.0, 64 shl 20)
        if (stream.first == 503) return TunerTest(address, "busy", channels = lineup.length(), channel = name)
        if (stream.first != 200 || stream.second.isEmpty()) return TunerTest(address, "stream", "HTTP ${stream.first}", lineup.length(), name)
        val whole = stream.second.size - stream.second.size % 188
        return TunerTest(address, "", "", lineup.length(), name, stream.third, io.github.patschgoo.anibox.live.TsProbe.read(stream.second.copyOf(whole)))
    }

    private val slate: Slate? by lazy {
        try {
            val frame = app.assets.open("live/black-1080.h264").use { it.readBytes() }
            val silence = app.assets.open("live/silence-48k-stereo.aac").use { it.readBytes() }
            // The same black picture as HEVC, so a gap on a channel of HEVC files keeps the stream's kind of video.
            val hevc = try { app.assets.open("live/black-1080.hevc").use { it.readBytes() } } catch (_: Exception) { null }
            Slate(TrackFormat(Codec.H264), frame, TrackFormat(Codec.AAC, emptyList(), 48000, 2), silence,
                if (hevc != null) mapOf(Codec.HEVC to hevc) else emptyMap())
        } catch (e: Exception) {
            DebugLog.w("livetv", "No black picture for the gaps", e); null
        }
    }

    private val backend = object : TunerBackend {
        override fun channels(): List<LiveChannel> = library()?.let(::channelList).orEmpty()

        override fun guide(channel: LiveChannel): List<Programme> {
            val lib = library() ?: return emptyList()
            val def = lib.channels.firstOrNull { it.def.id == channel.id }?.def ?: return emptyList()
            return graph.channels.guide(lib, graph.store.all(), channel.id, hours = GUIDE_HOURS).filter { !it.off }.map { it ->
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
                    return try {
                        LocalDrives.file(share.share, e.path)?.let { f -> ExtractorReader.file(f.path, offset, langs) } ?: run {
                            val conn = graph.shares.connection(share.host, share.share, graph.sync.hints(share.host, share.address, share.tailscale), Use.LIVE)
                            ExtractorReader.source(conn.mediaSource(e.path), offset, langs)
                        }
                    } catch (ex: io.github.patschgoo.anibox.live.NotForLive) {
                        // "What happened last" names the file and says why it can't be shown.
                        throw io.github.patschgoo.anibox.live.NotForLive("${e.file.ifEmpty { e.path.substringAfterLast('/') }}: ${ex.message}")
                    }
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
