package io.github.patschgoo.anibox.cast.own

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import io.github.patschgoo.anibox.castkit.capture.SourceDataSource
import io.github.patschgoo.anibox.castkit.capture.TranscodeInput
import io.github.patschgoo.anibox.castkit.capture.Transcoder
import io.github.patschgoo.anibox.castkit.discovery.CastDevice
import io.github.patschgoo.anibox.castkit.render.CastRenderer
import io.github.patschgoo.anibox.castkit.render.MediaRenderer
import io.github.patschgoo.anibox.castkit.render.PlayState
import io.github.patschgoo.anibox.castkit.render.RendererMedia
import io.github.patschgoo.anibox.castkit.render.RendererStatus
import io.github.patschgoo.anibox.castkit.render.TvSessionGoneException
import io.github.patschgoo.anibox.castkit.service.CastLocks
import io.github.patschgoo.anibox.castkit.stream.FragmentedMp4
import io.github.patschgoo.anibox.castkit.stream.InterleavingQueue
import io.github.patschgoo.anibox.castkit.stream.MediaServer
import io.github.patschgoo.anibox.castkit.stream.Mp4FragmentSerializer
import io.github.patschgoo.anibox.castkit.stream.Subtitles
import io.github.patschgoo.anibox.castkit.stream.StreamHub
import io.github.patschgoo.anibox.castkit.subtitles.Cue
import io.github.patschgoo.anibox.castkit.subtitles.CueBuilder
import io.github.patschgoo.anibox.castkit.subtitles.CueParser
import io.github.patschgoo.anibox.castkit.subtitles.EmbeddedSubtitles
import io.github.patschgoo.anibox.castkit.subtitles.SubtitleBurner
import io.github.patschgoo.anibox.castkit.subtitles.SubtitleStyle
import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.player.Languages
import io.github.patschgoo.anibox.stream.MediaSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** A subtitle file next to an episode. */
class OwnSub(val name: String, val lang: String, val forced: Boolean, val source: MediaSource)

/** One episode of an own cast (built by [OwnCast.start] from the library). */
class OwnItem(
    /** The id the reports carry (CastQueue.itemId), mapped back to the episode key like CastApp's. */
    val itemId: String,
    val title: String,
    val fileName: String,
    val mime: String,
    val source: MediaSource,
    /** Sidecars, best first (Sidecars.find). */
    val subs: List<OwnSub>,
    /** Subtitle timing for this show in ms (positive = later). */
    val subOffsetMs: Long,
)

/** What the session needs from AniBox's settings (read once when the cast starts). */
data class OwnOptions(
    /** Subtitles wanted at all (Settings → Subtitles not Off, the show not set to none). */
    val subsOn: Boolean,
    /** Wanted subtitle languages, first first (two letters or names). */
    val subLangs: List<String>,
    /** Wanted sound languages, first first. */
    val audioLangs: List<String>,
    val style: SubtitleStyle,
    /** Styled subtitles and those inside the file are burned into the picture (the picture is converted then). */
    val burn: Boolean,
    val evenLoudness: Boolean,
    /** The poster for the TV's "now playing" screen (JPEG/PNG bytes), or null. */
    val poster: ByteArray? = null,
    val posterMime: String = "image/jpeg",
)

/**
 * 0.74.0: AniBox plays a list of episodes on a Chromecast by itself, without CastApp (user, 7 Dec: "I don't want
 * AniBox to be dependent on CastApp"). castkit is CastApp 4.10's code for this, copied in: the Cast connection,
 * the converter (picture copied where it can be, sound as AAC, TV recordings' sound always fresh, Dolby decoded
 * with FFmpeg), WebVTT subtitles with AniBox's subtitle look, and burned-in styled subtitles.
 *
 * Reports go to [onReport] with CastApp's PLAYBACK names (started, progress, paused, resumed, stopped, finished,
 * failed), so the "Playing on TV" bar, the notification and the saved places work as they do with CastApp.
 */
class OwnCastSession(
    internal val context: Context,
    val device: CastDevice,
    private val items: List<OwnItem>,
    private val startIndex: Int,
    private val startMs: Long,
    private val options: OwnOptions,
    private val onReport: (state: String, index: Int, positionMs: Long, durationMs: Long, reason: String?, message: String?) -> Unit,
) {
    /** 0.76.0: an error nothing caught is logged, never the end of the app (a refused LOAD crashed it before). */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, e ->
        DebugLog.w("owncast", "Casting hit an error", e)
    })
    private val lock = Mutex()
    /** 0.76.0: CPU and Wi-Fi stay awake while this device serves and converts (screen off, Wi-Fi power saving). */
    private val locks = CastLocks(context, "AniBox:owncast")
    private val ended = AtomicBoolean(false)
    private lateinit var server: MediaServer
    @Volatile private var renderer: MediaRenderer? = null
    /** 0.77.0: which kind of TV this is (Chromecast, CastApp TV, DLNA, Roku, AirPlay). */
    private val tv = OwnRules.tvOf(device)

    @Volatile var index = startIndex
        private set
    @Volatile private var way = OwnRules.Way.CONVERT
    @Volatile private var streamStartMs = 0L
    @Volatile private var durationMs = 0L
    @Volatile private var lastTvMs = 0L
    @Volatile private var state = PlayState.BUFFERING
    @Volatile private var startedReported = false
    @Volatile private var loadedAt = 0L
    private var progressJob: Job? = null

    /** 0.76.0: counts the loads; an end or error from the TV counts only for the load it came with (OwnRules.endCounts). */
    @Volatile private var loadSeq = 0
    /** This load's end (or error) was handled: the TV's repeats of it change nothing. */
    @Volatile private var endHandled = false
    /** A LOAD is on its way to the TV: what the TV says meanwhile is about the item before. */
    @Volatile private var loading = false
    @Volatile private var loadFailures = 0
    /** 0.76.0: the TV was lost and is being joined again (the media server keeps running meanwhile). */
    @Volatile private var reconnecting = false
    /** 0.76.0: a seek on a converted stream waiting for the presses to stop ([OwnRules.SEEK_QUIET_MS]), -1 = none. */
    private var seekTarget = -1L
    private var seekGen = 0
    private val seekLock = Any()

    /** 0.77.0: items a DLNA/AirPlay TV refused as they are: converted next time. */
    private val directRefused = ConcurrentHashMap.newKeySet<Int>()
    /** Items whose copied picture didn't play: converted fully next time (like CastApp's copyRefused). */
    private val copyRefused = ConcurrentHashMap.newKeySet<Int>()
    /** Subtitles read out of the file (burning off), by item. */
    private val embeddedCues = ConcurrentHashMap<Int, List<Cue>>()
    private val probes = ConcurrentHashMap<Int, OwnRules.Probe>()

    val positionMs: Long get() = OwnRules.position(way, streamStartMs, lastTvMs)

    fun start() {
        locks.acquire()
        scope.launch {
            try {
                server = MediaServer(0)
                registerRoutes()
                server.start()
                val r = OwnRenderers.create(context, device)
                r.listener = listenerFor(r)
                r.connect()
                renderer = r
                lock.withLock { play(startIndex, startMs) }
                progressJob = scope.launch { tick() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DebugLog.w("owncast", "Casting to ${device.name} failed", e)
                onReport("failed", index, 0, 0, "cast_failed", e.message)
                finish()
            }
        }
    }

    // ---- controls ---------------------------------------------------------------------------------

    fun playPause() = control {
        val r = renderer ?: return@control
        if (state == PlayState.PAUSED) r.play() else r.pause()
    }

    fun seekBy(ms: Long) {
        val base = synchronized(seekLock) { OwnRules.seekBase(seekTarget, positionMs) }
        seekTo((base + ms).coerceAtLeast(0))
    }

    fun seekTo(ms: Long) {
        if (ended.get()) return
        val to = OwnRules.clampSeek(ms, durationMs)
        if (way == OwnRules.Way.DIRECT && OwnRules.canSeek(tv)) {
            control { renderer?.seek(to) }
            return
        }
        // 0.76.0: a converted stream starts again there (a new LOAD and a new conversion): held or quick presses
        // load once, after [OwnRules.SEEK_QUIET_MS] without another, at the last wanted place
        val item = index
        val gen = synchronized(seekLock) {
            seekTarget = to
            ++seekGen
        }
        scope.launch {
            delay(OwnRules.SEEK_QUIET_MS)
            if (synchronized(seekLock) { gen != seekGen }) return@launch
            lock.withLock {
                val at = synchronized(seekLock) {
                    if (gen != seekGen) return@withLock
                    seekTarget.also { seekTarget = -1 }
                }
                if (at >= 0 && !ended.get() && index == item) play(item, at)
            }
        }
    }

    private fun dropPendingSeek() {
        synchronized(seekLock) {
            seekTarget = -1
            seekGen++
        }
    }

    fun next() = control { if (index + 1 < items.size) { dropPendingSeek(); reportStop(); play(index + 1, 0) } }

    fun previous() = control {
        dropPendingSeek()
        // back to the start of this episode, or the one before when it only just began (like a remote)
        if (positionMs > 5_000 || index == 0) seekToNow(0) else { reportStop(); play(index - 1, 0) }
    }

    private suspend fun seekToNow(ms: Long) {
        if (way == OwnRules.Way.DIRECT && OwnRules.canSeek(tv)) renderer?.seek(ms) else play(index, ms)
    }

    /** Stops the TV and ends the session. */
    fun stop() {
        if (ended.get()) return
        scope.launch {
            reportStop()
            try { renderer?.stop() } catch (_: Exception) {}
            finish()
        }
    }

    val active: Boolean get() = !ended.get()

    private fun control(block: suspend () -> Unit) {
        if (ended.get()) return
        scope.launch {
            lock.withLock {
                try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { DebugLog.w("owncast", "A control didn't reach the TV", e) }
            }
        }
    }

    // ---- playing ----------------------------------------------------------------------------------

    /**
     * Loads item [i] at [atMs] (called holding [lock]). 0.76.0: never throws: a LOAD the TV refuses (or that times
     * out) goes to [loadFailed], like an error from the TV.
     */
    private suspend fun play(i: Int, atMs: Long) {
        try {
            load(i, atMs)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            loadFailed(i, e)
        }
    }

    private suspend fun load(i: Int, atMs: Long) {
        if (ended.get()) return
        val item = items.getOrNull(i) ?: return finishList()
        val r = renderer ?: return
        index = i
        loadSeq++
        endHandled = false
        startedReported = false
        lastTvMs = 0
        val probe = probes[i] ?: probe(item.source).also { p -> p?.let { probes[i] = it } }
        durationMs = probe?.durationMs ?: 0
        val sub = pickSubtitle(i, item)
        val burnIt = OwnRules.burns(options.burn, sub.sidecar?.name, sub.embedded >= 0, tv)
        way = if (i in directRefused) OwnRules.Way.CONVERT else OwnRules.way(item.fileName, probe, burnIt, options.evenLoudness, tv)
        if (probe?.tenBit == true) DebugLog.i("owncast", "${item.fileName}: 10-bit picture, converted on this device")
        streamStartMs = if (way == OwnRules.Way.CONVERT) atMs else 0
        val audio = 0
        val url = when (way) {
            OwnRules.Way.DIRECT -> server.urlFor(local(r), "/${server.token}/file/$i/${MediaServer.safeName(item.fileName)}")
            OwnRules.Way.CONVERT -> server.urlFor(local(r), "/${server.token}/tx/$i/$atMs/$audio/${if (burnIt) 1 else 0}.mp4")
        }
        // plain subtitles go as WebVTT (with AniBox's look), burned ones are in the picture already
        val hasText = !burnIt && (sub.sidecar != null || embeddedCues[i] != null)
        val vtt = if (hasText && tv == OwnRules.Tv.CHROMECAST) server.urlFor(local(r), "/${server.token}/st/$i/$streamStartMs.vtt") else null
        // 0.77.0: DLNA TVs and CastApp TV take SRT
        val srt = if (hasText && tv != OwnRules.Tv.CHROMECAST && OwnRules.showsSubtitleFiles(tv)) server.urlFor(local(r), "/${server.token}/st/$i/$streamStartMs.srt") else null
        val poster = options.poster?.let { server.urlFor(local(r), "/${server.token}/poster") }
        DebugLog.i("owncast", "Playing ${item.fileName} on ${device.name}: ${way.name.lowercase()}" +
            (if (atMs > 0) " from ${atMs / 1000} s" else "") + (if (burnIt) ", subtitles burned in" else if (vtt != null || srt != null) ", subtitles as text" else ""))
        loadedAt = System.currentTimeMillis()
        state = PlayState.BUFFERING
        loading = true
        val status = try {
            r.load(RendererMedia(
                url = url,
                mimeType = if (way == OwnRules.Way.DIRECT) item.mime else "video/mp4",
                title = item.title,
                subtitle = device.name,
                subtitleUrl = vtt,
                subtitleSrtUrl = srt,
                subtitlesOn = true,
                startMs = if (way == OwnRules.Way.DIRECT) atMs else 0,
                subtitleStyle = options.style,
                image = poster,
                live = way == OwnRules.Way.CONVERT && tv != OwnRules.Tv.CHROMECAST,
                // CastApp TV levels the sound itself (the file goes as it is)
                evenLoudness = options.evenLoudness && tv == OwnRules.Tv.CASTAPP_TV,
            ))
        } finally {
            // what the TV said during the LOAD was about the item before: this load counts from here
            loadSeq++
            loading = false
        }
        loadFailures = 0
        onStatus(r, status)
        // burning off and a subtitle inside the file: read it out in the background, then load again with it
        if (!burnIt && sub.embedded >= 0 && embeddedCues[i] == null) readEmbedded(i, item, sub.embedded)
    }

    /**
     * 0.76.0: the TV refused a LOAD or didn't answer. A converted stream with the picture copied gets one more try
     * converted fully (like an error from the TV); otherwise this item failed and the next one plays.
     */
    private suspend fun loadFailed(i: Int, e: Exception) {
        if (ended.get() || reconnecting) return
        DebugLog.w("owncast", "${device.name} didn't take ${items.getOrNull(i)?.fileName ?: "item $i"}", e)
        if (++loadFailures >= OwnRules.MAX_LOAD_FAILURES) {
            onReport("failed", i, positionMs, durationMs, "cast_failed", e.message)
            finish()
            return
        }
        if (way == OwnRules.Way.DIRECT && tv != OwnRules.Tv.CHROMECAST && directRefused.add(i)) {
            DebugLog.w("owncast", "Trying ${items.getOrNull(i)?.fileName} again, converted on this device")
            play(i, positionMs)
            return
        }
        if (way == OwnRules.Way.CONVERT && copyRefused.add(i)) {
            DebugLog.w("owncast", "Trying ${items.getOrNull(i)?.fileName} again, converted fully")
            play(i, streamStartMs)
            return
        }
        onReport("failed", i, positionMs, durationMs, "cannot_play", e.message)
        if (i + 1 < items.size) play(i + 1, 0) else finishList()
    }

    private fun local(r: MediaRenderer) = r.localAddress ?: java.net.InetAddress.getByName("127.0.0.1")

    private data class SubPick(val sidecar: OwnSub? = null, val embedded: Int = -1)

    private fun pickSubtitle(i: Int, item: OwnItem): SubPick {
        if (!options.subsOn) return SubPick()
        val want = options.subLangs.map { Languages.two(it) }.filter { it.isNotEmpty() }
        item.subs.firstOrNull { it.name.substringAfterLast('.').lowercase() != "sup" }?.let { return SubPick(sidecar = it) }
        val tracks = try { EmbeddedSubtitles.list(item.source) } catch (e: Exception) {
            DebugLog.w("owncast", "Couldn't list the subtitles inside ${item.fileName}", e)
            emptyList()
        }
        if (tracks.isEmpty()) return SubPick()
        val usable = if (options.burn || !OwnRules.showsSubtitleFiles(tv)) tracks else tracks.filter { it.supported }
        val best = usable.sortedWith(compareBy({ t -> want.indexOf(Languages.two(t.language.orEmpty())).takeIf { it >= 0 } ?: want.size }, { it.forced }))
            .firstOrNull() ?: return SubPick()
        return SubPick(embedded = best.ordinal)
    }

    private fun readEmbedded(i: Int, item: OwnItem, ordinal: Int) {
        scope.launch {
            val cues = try { EmbeddedSubtitles.extract(item.source, ordinal, cancelled = { ended.get() || index != i }) } catch (e: Exception) {
                DebugLog.w("owncast", "Couldn't read the subtitles inside ${item.fileName}", e)
                return@launch
            }
            if (cues.isEmpty() || ended.get() || index != i) return@launch
            embeddedCues[i] = cues
            DebugLog.i("owncast", "Subtitles of ${item.fileName} read: loading again with them")
            lock.withLock { if (index == i && !ended.get()) play(i, positionMs) }
        }
    }

    private fun probe(source: MediaSource): OwnRules.Probe? {
        val ex = MediaExtractor()
        return try {
            ex.setDataSource(SourceDataSource(source))
            var video: MediaFormat? = null
            var audio: MediaFormat? = null
            for (t in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(t)
                val m = f.getString(MediaFormat.KEY_MIME).orEmpty()
                if (m.startsWith("video/") && video == null) video = f
                if (m.startsWith("audio/") && audio == null) audio = f
            }
            val v = video
            val profile = if (v != null && v.containsKey(MediaFormat.KEY_PROFILE)) v.getInteger(MediaFormat.KEY_PROFILE) else 0
            val vMime = v?.getString(MediaFormat.KEY_MIME)
            val dur = listOfNotNull(v, audio).maxOfOrNull { if (it.containsKey(MediaFormat.KEY_DURATION)) it.getLong(MediaFormat.KEY_DURATION) else 0L } ?: 0L
            OwnRules.Probe(
                video = vMime,
                audio = audio?.getString(MediaFormat.KEY_MIME),
                width = v?.takeIf { it.containsKey(MediaFormat.KEY_WIDTH) }?.getInteger(MediaFormat.KEY_WIDTH) ?: 0,
                height = v?.takeIf { it.containsKey(MediaFormat.KEY_HEIGHT) }?.getInteger(MediaFormat.KEY_HEIGHT) ?: 0,
                tenBit = vMime == "video/avc" && profile == android.media.MediaCodecInfo.CodecProfileLevel.AVCProfileHigh10,
                durationMs = dur / 1000,
            )
        } catch (e: Exception) {
            DebugLog.w("owncast", "Couldn't read what the file holds", e)
            null
        } finally {
            ex.release()
        }
    }

    // ---- what this device serves ------------------------------------------------------------------

    private fun registerRoutes() {
        // file/<index>/<name>: the file as it is (byte ranges, so the TV can seek)
        server.addPrefixRoute("file/") { request, socket, out ->
            val i = request.path.substringAfter("/file/").substringBefore('/').toIntOrNull()
            val item = i?.let { items.getOrNull(it) } ?: return@addPrefixRoute notFound(out)
            server.ranged(item.source, item.mime).handle(request, socket, out)
        }
        // tx/<index>/<startMs>/<audio>/<burn>.mp4: a conversion per request
        server.addPrefixRoute("tx/") { request, socket, out ->
            val parts = request.path.substringAfter("/tx/").removeSuffix(".mp4").split('/')
            val i = parts.getOrNull(0)?.toIntOrNull() ?: return@addPrefixRoute notFound(out)
            val item = items.getOrNull(i) ?: return@addPrefixRoute notFound(out)
            val start = parts.getOrNull(1)?.toLongOrNull() ?: 0
            val burn = parts.getOrNull(3) == "1"
            serveConverted(i, item, start, burn, request, socket, out)
        }
        // st/<index>/<streamStartMs>.vtt (.srt for DLNA TVs): the subtitles, moved to the stream's clock and by the show's timing
        server.addPrefixRoute("st/") { request, socket, out ->
            val srt = request.path.endsWith(".srt")
            val parts = request.path.substringAfter("/st/").removeSuffix(".vtt").removeSuffix(".srt").split('/')
            val i = parts.getOrNull(0)?.toIntOrNull() ?: return@addPrefixRoute notFound(out)
            val item = items.getOrNull(i) ?: return@addPrefixRoute notFound(out)
            val from = parts.getOrNull(1)?.toLongOrNull() ?: 0
            server.bytes(if (srt) "application/x-subrip" else "text/vtt") {
                val cues = embeddedCues[i] ?: item.subs.firstOrNull { it.name.substringAfterLast('.').lowercase() != "sup" }?.let { sidecarCues(it) } ?: return@bytes null
                val timed = OwnRules.timed(cues, from, item.subOffsetMs)
                (if (srt) CueBuilder.toSrt(timed) else CueBuilder.toWebVtt(timed)).toByteArray()
            }.handle(request, socket, out)
        }
        server.addPrefixRoute("poster") { request, socket, out ->
            val data = options.poster ?: return@addPrefixRoute notFound(out)
            server.bytes(options.posterMime) { data }.handle(request, socket, out)
        }
    }

    private fun notFound(out: java.io.OutputStream) = server.writeResponseHead(out, 404, "Not Found", "text/plain", 0, emptyMap())

    private fun sidecarCues(s: OwnSub): List<Cue>? = try {
        val text = Subtitles.decode(readAll(s.source))
        CueParser.parse(text)
    } catch (e: Exception) {
        DebugLog.w("owncast", "Couldn't read ${s.name}", e)
        null
    }

    private fun readAll(source: MediaSource): ByteArray = source.open(0).use { input ->
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (out.size() < MAX_SUBTITLE_BYTES) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
        }
        out.toByteArray()
    }

    private fun burnerFor(i: Int, item: OwnItem): SubtitleBurner? {
        val sub = pickSubtitle(i, item)
        val feed = when {
            sub.sidecar != null -> SubtitleBurner.file(
                readAll(sub.sidecar.source).let { b -> if (sub.sidecar.name.endsWith(".srt", true) || sub.sidecar.name.endsWith(".vtt", true)) Subtitles.decode(b).toByteArray() else b },
                sub.sidecar.name,
            )
            sub.embedded >= 0 -> SubtitleBurner.track(item.source, sub.embedded)
            else -> return null
        }
        return SubtitleBurner(context, options.style, item.subOffsetMs * 1000, feed)
    }

    private fun serveConverted(
        i: Int,
        item: OwnItem,
        startMs: Long,
        burn: Boolean,
        request: io.github.patschgoo.anibox.castkit.stream.TokenHttpServer.Request,
        socket: java.net.Socket,
        out: java.io.OutputStream,
    ) {
        val queue = InterleavingQueue(setOf(FragmentedMp4.VIDEO_TRACK_ID, FragmentedMp4.AUDIO_TRACK_ID))
        val burner = if (burn) try { burnerFor(i, item) } catch (e: Exception) {
            DebugLog.w("owncast", "Can't burn in the subtitles of ${item.fileName}", e)
            null
        } else null
        val transcoder = try {
            Transcoder(
                context, TranscodeInput.FromSource(item.source), startMs * 1000, queue, maxHeight = 1080,
                audioTrackOrdinal = audioOrdinal(i, item), allowCopy = i !in copyRefused, burner = burner,
                evenLoudness = options.evenLoudness, freshSound = OwnRules.freshSound(item.fileName, item.mime),
            )
        } catch (e: IOException) {
            DebugLog.w("owncast", "Can't convert ${item.fileName}", e)
            server.writeResponseHead(out, 500, "Conversion failed", "text/plain", 0, emptyMap())
            return
        }
        // CastApp 4.10.1 (audit CODE-001): a sound conversion that breaks off mid-way leaves a line in the debug log
        transcoder.onAudioFailed = {
            DebugLog.w("owncast", "${item.fileName}: the sound stopped working during conversion, the rest plays without sound (${transcoder.audioError})")
        }
        transcoder.hub.subscribe(queue)
        try {
            transcoder.start()
        } catch (e: Exception) {
            DebugLog.w("owncast", "Can't convert ${item.fileName}", e)
            server.writeResponseHead(out, 500, "Conversion failed", "text/plain", 0, emptyMap())
            // Low fixes 8 Dec: not reported from this HTTP thread any more (the TV's ERROR for the same load
            // reported it a second time): the same failed() as the TV's ERROR, so only the first of them counts
            // (endHandled/loadSeq), and the list goes on to the next item
            if (i == index) {
                val seq = loadSeq
                scope.launch { lock.withLock { failed(i, seq) } }
            }
            return
        }
        transcoder.droppedAudioMime?.let { DebugLog.w("owncast", "No decoder for the sound ($it): ${item.fileName} plays without sound") }
        if (durationMs <= 0 && transcoder.durationUs > 0) durationMs = transcoder.durationUs / 1000
        try {
            server.stream("video/mp4") { body ->
                // 0.80.1: the sound gets up to 15 s (it was 2.5 s: over a slow share the copied picture was ready
                // long before the freshly encoded sound, and the stream started without a sound track at all)
                val waitFrom = System.currentTimeMillis()
                val init = transcoder.hub.awaitInitSegment(
                    25_000, audioGraceMs = StreamHub.FILE_AUDIO_GRACE_MS, failed = { transcoder.error != null || ended.get() },
                ) ?: run {
                    DebugLog.w("owncast", "${item.fileName}: the converted stream didn't start (${transcoder.error ?: "no picture in 25 s"})")
                    return@stream
                }
                val waited = System.currentTimeMillis() - waitFrom
                if (transcoder.hub.initWithSound) {
                    DebugLog.i("owncast", "${item.fileName}: stream ready after $waited ms, picture ${if (transcoder.copying) "copied" else "converted"}, with sound")
                } else {
                    DebugLog.w("owncast", "${item.fileName}: stream ready after $waited ms WITHOUT sound (${transcoder.audioError ?: transcoder.droppedAudioMime?.let { "no decoder for $it" } ?: "no sound within ${StreamHub.FILE_AUDIO_GRACE_MS / 1000} s"})")
                }
                body.write(init)
                val serializer = Mp4FragmentSerializer(transcoder.hub.publishedAudioRate)
                var unflushed = 0
                while (!queue.isFinished && !ended.get()) {
                    val sample = queue.take(500) ?: continue
                    val bytes = serializer.serialize(sample) ?: continue
                    body.write(bytes)
                    unflushed += bytes.size
                    if (unflushed > 256 * 1024) {
                        body.flush()
                        unflushed = 0
                    }
                }
                body.flush()
            }.handle(request, socket, out)
        } finally {
            transcoder.stop()
        }
    }

    /** The sound track in the wanted language (its place among the file's sound tracks), else the first. */
    private fun audioOrdinal(i: Int, item: OwnItem): Int {
        val want = options.audioLangs.map { Languages.two(it) }.filter { it.isNotEmpty() }
        if (want.isEmpty()) return 0
        val ex = MediaExtractor()
        return try {
            ex.setDataSource(SourceDataSource(item.source))
            val langs = (0 until ex.trackCount).map { ex.getTrackFormat(it) }
                .filter { it.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/") }
                .map { if (it.containsKey(MediaFormat.KEY_LANGUAGE)) Languages.two(it.getString(MediaFormat.KEY_LANGUAGE).orEmpty()) else "" }
            OwnRules.pickAudio(langs, want)
        } catch (_: Exception) {
            0
        } finally {
            ex.release()
        }
    }

    // ---- what the TV says -------------------------------------------------------------------------

    /** 0.76.0: one listener per connection; a closed connection's late words change nothing. */
    private fun listenerFor(r: MediaRenderer) = object : MediaRenderer.Listener {
        override fun onStatus(status: RendererStatus) = this@OwnCastSession.onStatus(r, status)

        override fun onLost(error: Throwable?) {
            if (r !== renderer || ended.get()) return
            DebugLog.w("owncast", "Lost ${device.name}: joining it again", error)
            scope.launch { reconnect(r, error) }
        }

        override fun onClosedOnDevice() {
            if (r !== renderer || ended.get() || reconnecting) return
            DebugLog.i("owncast", "The video was closed on ${device.name}")
            reportStop()
            finish()
        }
    }

    private fun onStatus(r: MediaRenderer, status: RendererStatus) {
        if (r !== renderer || ended.get() || loading || reconnecting) return
        // 0.76.0: the item and load this word is about, taken now (not once the lock is free)
        val i = index
        val seq = loadSeq
        status.positionMs?.let { lastTvMs = it }
        if (way == OwnRules.Way.DIRECT) status.durationMs?.let { if (it > 0) durationMs = it }
        val before = state
        state = status.state
        when (status.state) {
            PlayState.PLAYING -> {
                if (!startedReported) {
                    startedReported = true
                    onReport("started", i, positionMs, durationMs, null, null)
                } else if (before == PlayState.PAUSED) {
                    onReport("resumed", i, positionMs, durationMs, null, null)
                }
            }
            PlayState.PAUSED -> if (before != PlayState.PAUSED) onReport("paused", i, positionMs, durationMs, null, null)
            PlayState.FINISHED -> scope.launch { lock.withLock { onEnded(i, seq) } }
            PlayState.ERROR -> scope.launch { lock.withLock { failed(i, seq) } }
            else -> {}
        }
    }

    /** 0.76.0: the TV went away (Wi-Fi drop, TV restart): joined again for up to [OwnRules.RECONNECT_MS], like CastApp 4.10. */
    private suspend fun reconnect(old: MediaRenderer, error: Throwable?) {
        if (ended.get() || reconnecting) return
        reconnecting = true
        val resumeAt = positionMs
        val wasPaused = state == PlayState.PAUSED
        // only joined again while the TV still runs this video (not after it was unplugged or the video closed there)
        val oldSession = (old as? CastRenderer)?.sessionId
        try { old.close() } catch (_: Exception) {}
        val deadline = System.currentTimeMillis() + OwnRules.RECONNECT_MS
        var attempt = 0
        while (!ended.get() && System.currentTimeMillis() < deadline) {
            attempt++
            delay(if (attempt == 1) 1_500 else 4_000)
            val r = OwnRenderers.create(context, device)
            r.listener = listenerFor(r)
            (r as? CastRenderer)?.rejoinSession = oldSession
            try {
                r.connect()
            } catch (e: CancellationException) {
                throw e
            } catch (e: TvSessionGoneException) {
                DebugLog.i("owncast", "${device.name} is back but no longer plays the video: the cast ends")
                reconnecting = false
                onReport("failed", index, positionMs, durationMs, "connection_lost", e.message)
                finish()
                return
            } catch (e: Exception) {
                try { r.close() } catch (_: Exception) {}
                DebugLog.i("owncast", "Joining ${device.name} again, try $attempt: ${e.message}")
                continue
            }
            lock.withLock {
                if (ended.get()) {
                    try { r.close() } catch (_: Exception) {}
                    return
                }
                renderer = r
                reconnecting = false
                DebugLog.i("owncast", "${device.name} is back: going on at ${resumeAt / 1000} s")
                dropPendingSeek()
                play(index, resumeAt)
                if (wasPaused) try { r.pause() } catch (e: CancellationException) { throw e } catch (_: Exception) {}
            }
            return
        }
        reconnecting = false
        if (ended.get()) return
        DebugLog.w("owncast", "${device.name} didn't come back", error)
        onReport("failed", index, positionMs, durationMs, "connection_lost", error?.message)
        finish()
    }

    private suspend fun onEnded(i: Int, seq: Int) {
        if (ended.get() || i != index || !OwnRules.endCounts(seq, loadSeq, endHandled)) return
        endHandled = true
        val at = positionMs
        if (!OwnRules.reallyEnded(at, durationMs) && way == OwnRules.Way.CONVERT && startedReported) {
            DebugLog.w("owncast", "The stream ended at ${at / 1000} s of ${durationMs / 1000} s: going on from there")
            play(i, at)
            return
        }
        onReport("finished", i, if (durationMs > 0) durationMs else at, durationMs, null, null)
        if (i + 1 < items.size) play(i + 1, 0) else finishList()
    }

    private suspend fun failed(i: Int, seq: Int) {
        if (ended.get() || i != index || !OwnRules.endCounts(seq, loadSeq, endHandled)) return
        endHandled = true
        if (way == OwnRules.Way.DIRECT && tv != OwnRules.Tv.CHROMECAST && !startedReported && directRefused.add(i)) {
            // 0.77.0: a smart TV that can't play the file as it is gets it converted
            DebugLog.w("owncast", "${device.name} didn't play the file as it is: converting it on this device")
            play(i, positionMs)
            return
        }
        if (way == OwnRules.Way.CONVERT && !startedReported && copyRefused.add(i)) {
            // like CastApp: a copied picture this TV won't play is converted fully on the second try
            DebugLog.w("owncast", "${device.name} didn't play the copied picture: converting it fully")
            play(i, streamStartMs)
            return
        }
        onReport("failed", i, positionMs, durationMs, "cannot_play", null)
        if (i + 1 < items.size) play(i + 1, 0) else finishList()
    }

    private fun reportStop() {
        if (startedReported) onReport("stopped", index, positionMs, durationMs, null, null)
    }

    private suspend fun tick() {
        var n = 0
        while (scope.isActive && !ended.get()) {
            delay(5_000)
            if (!reconnecting) try { renderer?.refresh() } catch (e: CancellationException) { throw e } catch (_: Exception) {}
            if (++n % 6 == 0 && state == PlayState.PLAYING) onReport("progress", index, positionMs, durationMs, null, null)
        }
    }

    private fun finishList() {
        DebugLog.i("owncast", "The list on ${device.name} is over")
        finish()
    }

    private fun finish() {
        if (!ended.compareAndSet(false, true)) return
        progressJob?.cancel()
        locks.release()
        try { renderer?.close() } catch (_: Exception) {}
        try { if (::server.isInitialized) server.stop() } catch (_: Exception) {}
        OwnCast.ended(this)
        scope.cancel()
    }

    companion object {
        private const val MAX_SUBTITLE_BYTES = 8 * 1024 * 1024
    }
}
