package io.github.patschgoo.anibox.live

import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import io.github.patschgoo.anibox.stream.MediaSource
import java.io.InputStream
import java.nio.ByteBuffer

/**
 * Reads a video file's frames with Android's own MediaExtractor (MKV, MP4, WebM, TS): one video track and one
 * sound track. The live stream's sound is always AAC: AAC goes as it is, every other kind (AC-3, E-AC-3, DTS,
 * TrueHD, FLAC, Opus …) is turned into AAC stereo on the way ([SoundConverter]); the file itself is only read.
 * Video that isn't H.264 or HEVC can't go to Plex this way: such a file isn't opened ([NotForLive]). A file on this device's own drive is opened directly; one
 * on a share through [MediaSource] (the same SMB reading the player uses).
 */
class ExtractorReader private constructor(private val ex: MediaExtractor, private val closeAlso: SourceDataSource?) : FrameReader {
    override var video: TrackFormat? = null
        private set
    override var audio: TrackFormat? = null
        private set
    private var videoIndex = -1
    private var audioIndex = -1
    private var buffer = ByteBuffer.allocate(4 * 1024 * 1024)
    /** Set when the sound is converted; its AAC frames wait here until [next] hands them out. */
    private var converter: SoundConverter? = null
    private val pending = ArrayDeque<Sample>()
    /** What the reader did with the sound, for the debug log ("DTS → AAC stereo"). */
    override var soundNote = ""
        private set
    override var duration = 0.0
        private set
    private var readProblem = ""
    /** A share that dropped while reading looks like the file's end to Android's reader: this says what it was. */
    override val problem: String get() = readProblem.ifEmpty { closeAlso?.problem.orEmpty() }

    companion object {
        fun file(path: String, offset: Double, audioLangs: List<String>): ExtractorReader =
            MediaExtractor().let { ex ->
                try { ex.setDataSource(path); ExtractorReader(ex, null).apply { setUp(offset, audioLangs) } } catch (e: Exception) { ex.release(); throw e }
            }

        fun source(src: MediaSource, offset: Double, audioLangs: List<String>): ExtractorReader {
            val ds = SourceDataSource(src)
            val ex = MediaExtractor()
            try {
                ex.setDataSource(ds)
                return ExtractorReader(ex, ds).apply { setUp(offset, audioLangs) }
            } catch (e: Exception) {
                ex.release(); ds.close(); throw e
            }
        }

        private fun csd(f: MediaFormat): List<ByteArray> = listOf("csd-0", "csd-1", "csd-2").mapNotNull { k ->
            if (!f.containsKey(k)) null else f.getByteBuffer(k)?.let { b -> ByteArray(b.remaining()).also { b.duplicate().get(it) } }
        }

        private fun int(f: MediaFormat, key: String): Int = try { if (f.containsKey(key)) f.getInteger(key) else 0 } catch (_: Exception) { 0 }

        /** "video/mp4v-es" as people know it. */
        fun videoName(mime: String): String = when (mime.lowercase()) {
            "video/mp4v-es" -> "MPEG-4 (Xvid/DivX)"
            "video/mpeg2" -> "MPEG-2"
            "video/x-vnd.on2.vp9" -> "VP9"
            "video/x-vnd.on2.vp8" -> "VP8"
            "video/av01" -> "AV1"
            "video/wvc1", "video/x-ms-wmv" -> "VC-1/WMV"
            else -> mime.removePrefix("video/")
        }

        private fun lang(f: MediaFormat): String = if (f.containsKey(MediaFormat.KEY_LANGUAGE)) f.getString(MediaFormat.KEY_LANGUAGE).orEmpty() else ""

        /** "ja" matches "jpn", "de" matches "ger"/"deu" (what MKV files carry). */
        fun sameLanguage(a: String, b: String): Boolean {
            if (a.isEmpty() || b.isEmpty()) return false
            fun norm(x: String) = try { java.util.Locale(x).isO3Language } catch (_: Exception) { x }.lowercase()
            val alias = mapOf("ger" to "deu", "fre" to "fra", "chi" to "zho", "dut" to "nld")
            val x = norm(a).let { alias[it] ?: it }
            val y = norm(b).let { alias[it] ?: it }
            return x == y
        }
    }

    private fun setUp(offset: Double, audioLangs: List<String>) {
        val sounds = ArrayList<Sound.Track>()
        var otherVideo: String? = null
        val formats = HashMap<Int, MediaFormat>()
        for (i in 0 until ex.trackCount) {
            val f = ex.getTrackFormat(i)
            val mime = f.getString(MediaFormat.KEY_MIME).orEmpty()
            val codec = Codec.ofMime(mime)
            try {
                if (f.containsKey(MediaFormat.KEY_DURATION)) duration = maxOf(duration, f.getLong(MediaFormat.KEY_DURATION) / 1e6)
            } catch (_: Exception) {}
            if (codec?.video == true) {
                if (videoIndex < 0) {
                    videoIndex = i
                    video = TrackFormat(codec, csd(f), width = int(f, MediaFormat.KEY_WIDTH), height = int(f, MediaFormat.KEY_HEIGHT))
                }
            } else if (mime.startsWith("video/")) {
                otherVideo = otherVideo ?: mime
            } else if (mime.startsWith("audio/")) {
                sounds.add(Sound.Track(i, mime, lang(f))); formats[i] = f
            }
        }
        Sound.pick(sounds, audioLangs, { SoundConverter.canConvert(it) }, ::sameLanguage)?.let { (t, convert) ->
            val f = formats.getValue(t.index)
            if (convert) {
                try {
                    val c = SoundConverter.open(f, csd(f))
                    converter = c
                    audioIndex = t.index
                    audio = c.format.copy(language = t.lang)
                    soundNote = "${t.mime.removePrefix("audio/")} → AAC stereo"
                } catch (e: Exception) {
                    soundNote = "${t.mime.removePrefix("audio/")} couldn't be converted: ${e.message}"
                }
            } else {
                audioIndex = t.index
                soundNote = "AAC as it is"
                audio = TrackFormat(
                    Codec.ofMime(t.mime)!!, csd(f),
                    if (f.containsKey(MediaFormat.KEY_SAMPLE_RATE)) f.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 48000,
                    if (f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) f.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2,
                    t.lang,
                )
            }
        }
        // A picture the stream can't carry: sound alone would look like a broken channel, so the file isn't shown at all.
        if (videoIndex < 0 && otherVideo != null) {
            throw NotForLive("its video is ${videoName(otherVideo!!)}, which can't go to Plex this way (only H.264 and HEVC can)")
        }
        if (videoIndex < 0 && audioIndex < 0) throw NotForLive("no video or sound the live stream can pass on")
        if (videoIndex >= 0) ex.selectTrack(videoIndex)
        if (audioIndex >= 0) ex.selectTrack(audioIndex)
        if (offset > 1) ex.seekTo((offset * 1_000_000).toLong(), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
    }

    override fun next(): Sample? {
        while (true) {
            pending.removeFirstOrNull()?.let { return it }
            val track = ex.sampleTrackIndex
            if (track < 0) return null
            // Android 8 has no sampleSize: the 4 MB buffer holds any 1080p frame there.
            val size = if (android.os.Build.VERSION.SDK_INT >= 28) ex.sampleSize.toInt() else 0
            if (size > buffer.capacity()) buffer = ByteBuffer.allocate(size + 1024 * 1024)
            buffer.clear()
            val n: Int
            val pts: Long
            val key: Boolean
            try {
                n = ex.readSampleData(buffer, 0)
                pts = ex.sampleTime
                key = (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                ex.advance()
            } catch (e: Exception) {
                // Android's reader gave up (the drive or the share went): the stream tries this file again shortly.
                readProblem = closeAlso?.problem?.takeIf { it.isNotEmpty() } ?: "reading failed (${e.javaClass.simpleName})"
                return null
            }
            if (n <= 0) continue
            val data = ByteArray(n).also { buffer.position(0); buffer.get(it, 0, n) }
            return when (track) {
                videoIndex -> Sample(0, pts, data, key)
                audioIndex -> {
                    val c = converter ?: return Sample(1, pts, data, true)
                    try {
                        pending.addAll(c.feed(data, pts))
                    } catch (e: Exception) { // the rest of this file goes without sound
                        soundNote = "converting stopped: ${e.message}"
                        converter = null
                        c.close()
                        audioIndex = -2
                    }
                    continue
                }
                else -> continue
            }
        }
    }

    override fun close() {
        try { converter?.close() } catch (_: Exception) {}
        try { ex.release() } catch (_: Exception) {}
        try { closeAlso?.close() } catch (_: Exception) {}
    }
}

/** Android's reader asks for bytes at any place; this keeps one open stream and reopens only on a jump. */
internal class SourceDataSource(private val src: MediaSource) : MediaDataSource() {
    private var stream: InputStream? = null
    private var at = -1L
    /** "read failed at 812 MB (IOException)" once reading the share failed, else empty. */
    @Volatile var problem = ""
        private set

    private fun failed(position: Long, e: Exception) {
        problem = "read failed at ${position / (1024 * 1024)} MB (${e.javaClass.simpleName})"
        try { stream?.close() } catch (_: Exception) {}
        stream = null
        at = -1
    }

    @Synchronized
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        val len = src.length
        if (len in 0..position) return -1
        if (stream == null || at != position) {
            if (stream != null && position > at && position - at < 2 * 1024 * 1024) {
                var skip = position - at
                try {
                    while (skip > 0) { val k = stream!!.skip(skip); if (k <= 0) break; skip -= k; at += k }
                } catch (_: Exception) { at = -1 } // opened again just below
            }
            if (at != position) {
                try { stream?.close() } catch (_: Exception) {}
                stream = null
                try {
                    stream = src.open(position)
                } catch (e: Exception) {
                    failed(position, e); throw java.io.IOException(problem, e)
                }
                at = position
            }
        }
        var got = 0
        try {
            while (got < size) {
                val n = stream!!.read(buffer, offset + got, size - got)
                if (n < 0) break
                got += n
                if (got > 0 && n == 0) break
            }
        } catch (e: Exception) {
            failed(position + got, e); throw java.io.IOException(problem, e)
        }
        at += got
        if (got > 0) problem = "" // reading works (again)
        // The file's end before its known length is a dropped connection, not the end.
        if (got == 0 && len > 0 && position < len) { failed(position, java.io.EOFException()); throw java.io.IOException(problem) }
        return if (got == 0) -1 else got
    }

    override fun getSize(): Long = src.length

    @Synchronized
    override fun close() {
        try { stream?.close() } catch (_: Exception) {}
        stream = null
    }
}
