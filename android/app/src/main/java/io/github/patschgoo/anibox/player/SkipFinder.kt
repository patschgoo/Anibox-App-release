package io.github.patschgoo.anibox.player

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import io.github.patschgoo.anibox.AppGraph
import io.github.patschgoo.anibox.castkit.capture.SourceDataSource
import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.graph
import io.github.patschgoo.anibox.net.Link
import io.github.patschgoo.anibox.net.LocalDrives
import io.github.patschgoo.anibox.net.Use
import io.github.patschgoo.anibox.speech.PcmConverter
import io.github.patschgoo.anibox.stream.MediaSource
import io.github.patschgoo.anibox.sync.Episode
import io.github.patschgoo.anibox.sync.Library
import io.github.patschgoo.anibox.sync.Show
import io.github.patschgoo.anibox.sync.SkipMark
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/**
 * 0.81.0: Skip buttons for episodes without marks (the user's report, 8 Dec: German-dub TV recordings on the Shield
 * had no Skip intro/outro at all; the library the Shield builds has no marks, AniSkip is off by default and its times
 * are for the Japanese release). When an episode starts (in the player or on a TV) and has no opening/ending marks,
 * this device listens to the first [SoundSkip.Params.startWindow] and last [SoundSkip.Params.endWindow] seconds of it
 * and of the nearest episodes of the same folder and finds what they share ([SoundSkip]). Each file is read once (its
 * print is kept in `files/skip-prints`), results in `files/skip-found.json`, by episode key + file size. Never on mobile
 * data or away from home, unless the file is on this device. Setting: Watching → Find openings and endings by sound.
 */
object SkipFinder {
    /** Episodes found per run: the one that starts and the next ones. */
    const val AHEAD = 3
    /** An episode where nothing was found is looked at again after this long (more episodes may be there by then). */
    const val RETRY_MS = 7L * 86_400_000

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val queued = HashSet<String>()
    @Volatile private var found: MutableMap<String, JSONObject>? = null

    /** Changes when new marks were found (the player and the TV bar read [marks] again). */
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version.asStateFlow()

    /** Marks for [e]: the library's own (the PC's), else what this device found by sound. */
    fun marks(context: Context, e: Episode): List<SkipMark> {
        if (e.skip.isNotEmpty()) return e.skip
        val o = load(context)[e.key] ?: return emptyList()
        return listOfNotNull(markOf(o, SoundSkip.OPENING), markOf(o, SoundSkip.ENDING))
    }

    /** The episode's length as this device read it (seconds, 0 = unknown). */
    fun duration(context: Context, e: Episode): Double = load(context)[e.key]?.optDouble("dur", 0.0) ?: 0.0

    private fun markOf(o: JSONObject, kind: String): SkipMark? {
        val a = o.optJSONArray(kind) ?: return null
        val s = a.optDouble(0); val en = a.optDouble(1)
        return if (s.isNaN() || en.isNaN() || en - s < 10) null else SkipMark(kind, s, en)
    }

    /**
     * [e] starts playing (here or on a TV): finds its and the next episodes' openings/endings in the background
     * when they have none yet.
     */
    fun request(context: Context, lib: Library, show: Show, e: Episode, why: String) {
        val app = context.applicationContext
        val g = app.graph
        if (!g.settings.findSkips || e.extraKind.isNotEmpty() || show.kind == "movies") return
        if (e.skip.any { it.kind == SoundSkip.OPENING } && e.skip.any { it.kind == SoundSkip.ENDING }) return
        val group = folderOf(show, e)
        val at = group.indexOfFirst { it.key == e.key }
        if (at < 0 || group.size < 2) return
        val targets = group.subList(at, minOf(group.size, at + AHEAD)).filter { needs(app, it) }
        if (targets.isEmpty()) return
        val tag = show.id + "|" + e.key
        synchronized(queued) { if (!queued.add(tag)) return }
        scope.launch {
            try {
                mutex.withLock { run(app, lib, show, group, targets, why) }
            } catch (x: kotlinx.coroutines.CancellationException) {
                throw x
            } catch (x: Throwable) {
                DebugLog.w("skipfind", "Finding openings/endings stopped", x)
            } finally {
                synchronized(queued) { queued.remove(tag) }
            }
        }
    }

    private fun needs(context: Context, e: Episode): Boolean {
        if (e.skip.any { it.kind == SoundSkip.OPENING } && e.skip.any { it.kind == SoundSkip.ENDING }) return false
        val o = load(context)[e.key] ?: return true
        val any = o.has(SoundSkip.OPENING) && o.has(SoundSkip.ENDING)
        return !any && System.currentTimeMillis() - o.optLong("at") > RETRY_MS
    }

    /** The show's episodes in the same folder as [e] (season folders on their own), in the library's order. */
    fun folderOf(show: Show, e: Episode): List<Episode> {
        fun dir(x: Episode) = x.file.replace('\\', '/').substringBeforeLast('/', "")
        val d = dir(e)
        return show.episodes.filter { it.extraKind.isEmpty() && dir(it) == d && it.share == e.share && it.host == null }
    }

    private suspend fun run(context: Context, lib: Library, show: Show, group: List<Episode>, targets: List<Episode>, why: String) {
        val p = SoundSkip.PARAMS
        val tIdx = targets.map { t -> group.indexOfFirst { it.key == t.key } }.filter { it >= 0 }
        val needed = sortedSetOf<Int>()
        for (i in tIdx) { needed.add(i); needed.addAll(SoundSkip.pickPartners(group.size, i, p.partners)) }
        if (!allowed(context, lib, group[tIdx.first()])) return
        val began = System.currentTimeMillis()
        DebugLog.i("skipfind", "Looking for openings/endings of ${targets.size} episode(s) of ${show.title} ($why), reading ${needed.size} file(s)")
        val prints = MutableList(group.size) { emptyMap<String, SoundSkip.Print?>() }
        val durations = MutableList(group.size) { 0.0 }
        var read = 0
        for (i in needed) {
            coroutineContext.ensureActive()
            val ep = group[i]
            val got = try {
                printsOf(context, lib, ep)
            } catch (x: Exception) {
                DebugLog.i("skipfind", "Couldn't listen to ${ep.fileName}: ${x.message}")
                null
            } ?: continue
            prints[i] = mapOf(SoundSkip.OPENING to got.opening, SoundSkip.ENDING to got.ending)
            durations[i] = got.duration
            read++
        }
        val results = SoundSkip.analyse(prints, durations, tIdx, p)
        val all = load(context)
        var n = 0
        for (i in tIdx) {
            val ep = group[i]
            val r = results[i]
            val o = JSONObject().put("at", System.currentTimeMillis()).put("dur", durations[i]).put("partners", r?.partners ?: 0)
            r?.opening?.let { o.put(SoundSkip.OPENING, JSONArray().put(it.start).put(it.end)).put("opConf", it.conf); n++ }
            r?.ending?.let { o.put(SoundSkip.ENDING, JSONArray().put(it.start).put(it.end)).put("edConf", it.conf); n++ }
            if (r == null) o.put("note", "unreadable")
            all[ep.key] = o
            DebugLog.i("skipfind", "${ep.fileName}: opening ${r?.opening?.let { "${it.start}-${it.end} s" } ?: "none"}, ending ${r?.ending?.let { "${it.start}-${it.end} s" } ?: "none"} (${r?.partners ?: 0} partner(s))")
        }
        save(context, all)
        DebugLog.i("skipfind", "Done in ${(System.currentTimeMillis() - began) / 1000} s: $n part(s), $read file(s) read")
        _version.value = _version.value + 1
    }

    /** Never over mobile data or away from home, unless the file is on this device. */
    private fun allowed(context: Context, lib: Library, e: Episode): Boolean {
        val g = context.graph
        if (localFile(context, lib, e) != null) return true
        val kind = AppGraph.link(context).kind
        if (kind == Link.Kind.MOBILE || kind == Link.Kind.NONE) { DebugLog.i("skipfind", "Not on mobile data: openings/endings wait for Wi-Fi"); return false }
        if (kind == Link.Kind.WIFI && !g.homeGate.atHome()) { DebugLog.i("skipfind", "Away from home: openings/endings wait until you're home"); return false }
        return true
    }

    private fun localFile(context: Context, lib: Library, e: Episode): File? {
        val g = context.graph
        g.downloads.video(e.key)?.let { return it }
        val share = lib.share(e.share) ?: return null
        return LocalDrives.file(share.share, e.path)
    }

    private fun sourceOf(context: Context, lib: Library, e: Episode): MediaSource? {
        localFile(context, lib, e)?.let { f ->
            return object : MediaSource {
                override val length: Long get() = f.length()
                override fun open(offset: Long): InputStream = FileInputStream(f).also { if (offset > 0) it.channel.position(offset) }
            }
        }
        val g = context.graph
        val share = lib.share(e.share) ?: return null
        val conn = g.shares.connection(share.host, share.share, g.sync.hints(share.host, share.address, share.tailscale), Use.DOWNLOAD)
        return conn.mediaSource(e.path)
    }

    private class Prints(val opening: SoundSkip.Print?, val ending: SoundSkip.Print?, val duration: Double)

    /** The episode's two prints: kept ones when the file's size is the same, else read now. */
    private suspend fun printsOf(context: Context, lib: Library, e: Episode): Prints? {
        val source = sourceOf(context, lib, e) ?: return null
        val size = source.length
        val dir = File(context.filesDir, "skip-prints").apply { mkdirs() }
        val f = File(dir, sha1(e.key) + ".bin")
        if (f.isFile) runCatching { readKept(f, size) }.getOrNull()?.let { return it }
        val p = SoundSkip.PARAMS
        val dur = durationOf(source, e)
        if (dur < p.minDuration) {
            DebugLog.i("skipfind", "${e.fileName}: too short or length unknown (${dur.toInt()} s)")
            return null
        }
        val start = readWindow(source, 0.0, minOf(p.startWindow, dur))
        val endFrom = maxOf(0.0, dur - p.endWindow)
        val end = readWindow(source, endFrom, dur - endFrom)
        val got = Prints(start, end, dur)
        runCatching { writeKept(f, size, got) }
        return got
    }

    private fun readKept(f: File, size: Long): Prints? {
        val b = java.nio.ByteBuffer.wrap(f.readBytes())
        if (b.long != size) return null
        val dur = b.double
        fun part(): SoundSkip.Print? { val n = b.int; if (n == 0) return null; val x = ByteArray(n); b.get(x); return SoundSkip.decode(x) }
        return Prints(part(), part(), dur)
    }

    private fun writeKept(f: File, size: Long, p: Prints) {
        val a = p.opening?.let(SoundSkip::encode) ?: ByteArray(0)
        val c = p.ending?.let(SoundSkip::encode) ?: ByteArray(0)
        val b = java.nio.ByteBuffer.allocate(8 + 8 + 4 + a.size + 4 + c.size)
        b.putLong(size).putDouble(p.duration).putInt(a.size).put(a).putInt(c.size).put(c)
        val tmp = File(f.path + ".tmp")
        tmp.writeBytes(b.array())
        tmp.renameTo(f)
    }

    /** The file's length in seconds: the sound track's, else the library's. */
    private fun durationOf(source: MediaSource, e: Episode): Double {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(SourceDataSource(source))
            for (t in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(t)
                if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true && f.containsKey(MediaFormat.KEY_DURATION)) {
                    val us = f.getLong(MediaFormat.KEY_DURATION)
                    if (us > 0) return us / 1_000_000.0
                }
            }
            for (t in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(t)
                if (f.containsKey(MediaFormat.KEY_DURATION) && f.getLong(MediaFormat.KEY_DURATION) > 0) return f.getLong(MediaFormat.KEY_DURATION) / 1_000_000.0
            }
        } finally {
            ex.release()
        }
        return e.duration ?: 0.0
    }

    /** Decodes [length] s of the first sound track from [from] s to 16 kHz mono and makes its print. */
    private suspend fun readWindow(source: MediaSource, from: Double, length: Double): SoundSkip.Print? {
        val ex = MediaExtractor()
        var dec: MediaCodec? = null
        try {
            ex.setDataSource(SourceDataSource(source))
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                ?: return null
            ex.selectTrack(track)
            val format = ex.getTrackFormat(track)
            val fromUs = (from * 1_000_000).toLong()
            val toUs = ((from + length) * 1_000_000).toLong()
            if (fromUs > 0) ex.seekTo(fromUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val d = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            dec = d
            d.configure(format, null, null, 0)
            d.start()
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var isFloat = false
            var conv: PcmConverter? = null
            val cap = ((length + 2) * SoundSkip.RATE).toInt()
            val mono = FloatArray(cap)
            var count = 0
            var firstUs = -1L
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            while (count < cap) {
                coroutineContext.ensureActive()
                if (!inputDone) {
                    val inIdx = d.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        // a seek that landed early: skip what comes before the window without decoding it
                        while (fromUs > 2_000_000 && ex.sampleTime in 0 until fromUs - 2_000_000) if (!ex.advance()) break
                        val size = ex.readSampleData(d.getInputBuffer(inIdx)!!, 0)
                        if (size < 0 || ex.sampleTime > toUs) {
                            d.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            d.queueInputBuffer(inIdx, 0, size, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                val outIdx = d.dequeueOutputBuffer(info, 10_000)
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = d.outputFormat
                    rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    isFloat = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    conv = null
                } else if (outIdx >= 0) {
                    val buf = d.getOutputBuffer(outIdx)
                    // sound from before the wanted start (the key frame the seek went to) is left out
                    if (buf != null && info.size > 0 && info.presentationTimeUs >= fromUs - 50_000) {
                        if (firstUs < 0) firstUs = info.presentationTimeUs
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        val b = buf.slice().order(ByteOrder.nativeOrder())
                        val samples = info.size / if (isFloat) 4 else 2
                        val pcm = FloatArray(samples) { i -> if (isFloat) b.getFloat(i * 4) else b.getShort(i * 2) / 32768f }
                        val c = conv ?: PcmConverter(rate, channels, SoundSkip.RATE).also { conv = it }
                        val out = c.convert(pcm, samples / channels)
                        val take = minOf(out.size, cap - count)
                        for (k in 0 until take) mono[count + k] = out[k] / 32768f
                        count += take
                    }
                    d.releaseOutputBuffer(outIdx, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
            if (count < SoundSkip.RATE * 10) return null
            // where the sound really starts (a seek lands on a key frame; a TV recording's clock may not start at 0)
            val offset = if (firstUs in 0..(toUs + 5_000_000)) maxOf(0.0, firstUs / 1_000_000.0) else from
            return SoundSkip.print(mono, count, offset)
        } finally {
            try { dec?.stop() } catch (_: Exception) {}
            try { dec?.release() } catch (_: Exception) {}
            ex.release()
        }
    }

    private fun load(context: Context): MutableMap<String, JSONObject> {
        found?.let { return it }
        synchronized(this) {
            found?.let { return it }
            val f = File(context.filesDir, "skip-found.json")
            val m = HashMap<String, JSONObject>()
            runCatching {
                val o = JSONObject(f.readText())
                for (k in o.keys()) o.optJSONObject(k)?.let { m[k] = it }
            }
            val sync = java.util.Collections.synchronizedMap(m)
            found = sync
            return sync
        }
    }

    private fun save(context: Context, all: Map<String, JSONObject>) {
        val o = JSONObject()
        synchronized(all) { for ((k, v) in all) o.put(k, v) }
        val f = File(context.filesDir, "skip-found.json")
        val tmp = File(f.path + ".tmp")
        tmp.writeText(o.toString())
        tmp.renameTo(f)
    }

    /** Forgets everything found (Settings: Find again). */
    fun forget(context: Context) {
        synchronized(this) {
            found = null
            File(context.filesDir, "skip-found.json").delete()
            File(context.filesDir, "skip-prints").deleteRecursively()
        }
        _version.value = _version.value + 1
    }

    private fun sha1(s: String): String =
        MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(20)
}
