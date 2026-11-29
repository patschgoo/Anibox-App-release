package io.github.patschgoo.anibox.live

import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import io.github.patschgoo.anibox.stream.MediaSource
import java.io.InputStream
import java.nio.ByteBuffer

/**
 * Reads a video file's frames with Android's own MediaExtractor (MKV, MP4, WebM, TS): one video track and one
 * sound track. Sound the live stream can't pass on (DTS, TrueHD, FLAC, Opus …) is turned into AAC stereo on the
 * way ([SoundConverter]); the file itself is only read. A file on this device's own drive is opened directly; one
 * on a share through [MediaSource] (the same SMB reading the player uses).
 */
class ExtractorReader private constructor(private val ex: MediaExtractor, private val closeAlso: AutoCloseable?) : FrameReader {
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
    var soundNote = ""
        private set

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
        val formats = HashMap<Int, MediaFormat>()
        for (i in 0 until ex.trackCount) {
            val f = ex.getTrackFormat(i)
            val mime = f.getString(MediaFormat.KEY_MIME).orEmpty()
            val codec = Codec.ofMime(mime)
            if (codec?.video == true) {
                if (videoIndex < 0) { videoIndex = i; video = TrackFormat(codec, csd(f)) }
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
                audio = TrackFormat(
                    Codec.ofMime(t.mime)!!, csd(f),
                    if (f.containsKey(MediaFormat.KEY_SAMPLE_RATE)) f.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 48000,
                    if (f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) f.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2,
                    t.lang,
                )
            }
        }
        if (videoIndex < 0 && audioIndex < 0) throw IllegalStateException("No video or sound the live stream can pass on")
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
            val n = ex.readSampleData(buffer, 0)
            val pts = ex.sampleTime
            val key = (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0
            ex.advance()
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
private class SourceDataSource(private val src: MediaSource) : MediaDataSource() {
    private var stream: InputStream? = null
    private var at = -1L

    @Synchronized
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        val len = src.length
        if (len in 0..position) return -1
        if (stream == null || at != position) {
            if (stream != null && position > at && position - at < 2 * 1024 * 1024) {
                var skip = position - at
                while (skip > 0) { val k = stream!!.skip(skip); if (k <= 0) break; skip -= k; at += k }
            }
            if (at != position) {
                try { stream?.close() } catch (_: Exception) {}
                stream = src.open(position)
                at = position
            }
        }
        var got = 0
        while (got < size) {
            val n = stream!!.read(buffer, offset + got, size - got)
            if (n < 0) break
            got += n
            if (got > 0 && n == 0) break
        }
        at += got
        return if (got == 0) -1 else got
    }

    override fun getSize(): Long = src.length

    @Synchronized
    override fun close() {
        try { stream?.close() } catch (_: Exception) {}
        stream = null
    }
}
