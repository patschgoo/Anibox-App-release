package io.github.patschgoo.anibox.live

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import androidx.media3.decoder.ffmpeg.AniBoxFfmpegAudio
import java.nio.ByteBuffer

/**
 * Turns one sound track the tuner can't send as it is (DTS, TrueHD, FLAC, Opus ...) into AAC stereo while the
 * channel plays: Android's own decoder when it has one, else FFmpeg's (arm64 devices such as the Shield); then
 * Android's AAC encoder. The file itself is only read.
 */
class SoundConverter private constructor(private val decoder: Decoder, inRate: Int) : AutoCloseable {
    val rate = Sound.outRate(inRate)
    private val step = Sound.rateStep(inRate)
    val format = TrackFormat(Codec.AAC, listOf(Sound.asc(rate, 2)), rate, 2)
    private val encoder: MediaCodec = try {
        newEncoder(rate)
    } catch (e: Exception) {
        // No encoder after all: the decoder that was just opened for it is given back too.
        try { decoder.close() } catch (_: Exception) {}
        throw e
    }
    private val info = MediaCodec.BufferInfo()

    companion object {
        /** Can this device convert sound of this kind? */
        fun canConvert(mime: String): Boolean = androidDecoder(mime) != null || AniBoxFfmpegAudio.supports(mime)

        private fun androidDecoder(mime: String, f: MediaFormat? = null): String? = try {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).findDecoderForFormat(f ?: MediaFormat.createAudioFormat(mime, 48000, 2))
        } catch (_: Exception) { null }

        private fun newEncoder(rate: Int): MediaCodec {
            val codec = MediaCodec.createEncoderByType("audio/mp4a-latm")
            try {
                val f = MediaFormat.createAudioFormat("audio/mp4a-latm", rate, 2)
                f.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                f.setInteger(MediaFormat.KEY_BIT_RATE, 192_000)
                f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
                codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                codec.start()
                return codec
            } catch (e: Exception) {
                try { codec.release() } catch (_: Exception) {}
                throw e
            }
        }

        fun open(f: MediaFormat, csd: List<ByteArray>): SoundConverter {
            val mime = f.getString(MediaFormat.KEY_MIME).orEmpty().lowercase()
            val rate = if (f.containsKey(MediaFormat.KEY_SAMPLE_RATE)) f.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 48000
            val ch = if (f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) f.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2
            val name = androidDecoder(mime, f)
            val dec: Decoder = if (name != null) AndroidDecoder(name, f, ch) else FfmpegDecoder(AniBoxFfmpegAudio(mime, ch, rate, csd), ch)
            return SoundConverter(dec, rate)
        }
    }

    /** One decoded block: interleaved 16-bit little endian with [channels] channels, starting at [ptsUs]. */
    class Pcm(val ptsUs: Long, val data: ByteArray, val channels: Int)

    interface Decoder : AutoCloseable {
        fun feed(frame: ByteArray, ptsUs: Long): List<Pcm>
    }

    private class AndroidDecoder(name: String, f: MediaFormat, private var channels: Int) : Decoder {
        private val codec = MediaCodec.createByCodecName(name).also { c ->
            try { c.configure(f, null, null, 0); c.start() } catch (e: Exception) { try { c.release() } catch (_: Exception) {}; throw e }
        }
        private val info = MediaCodec.BufferInfo()

        override fun feed(frame: ByteArray, ptsUs: Long): List<Pcm> {
            val out = ArrayList<Pcm>()
            var i = codec.dequeueInputBuffer(10_000)
            var tries = 0
            while (i < 0 && tries++ < 50) { drain(out); i = codec.dequeueInputBuffer(10_000) }
            if (i >= 0) {
                val b = codec.getInputBuffer(i)!!
                b.clear(); b.put(frame)
                codec.queueInputBuffer(i, 0, frame.size, ptsUs, 0)
            }
            drain(out)
            return out
        }

        private fun drain(out: MutableList<Pcm>) {
            while (true) {
                val o = codec.dequeueOutputBuffer(info, 0)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = codec.outputFormat
                    if (f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    continue
                }
                if (o < 0) return
                if (info.size > 0) {
                    val b = codec.getOutputBuffer(o)!!
                    b.position(info.offset); b.limit(info.offset + info.size)
                    out.add(Pcm(info.presentationTimeUs, ByteArray(info.size).also { b.get(it) }, channels))
                }
                codec.releaseOutputBuffer(o, false)
            }
        }

        override fun close() { try { codec.stop() } catch (_: Exception) {}; try { codec.release() } catch (_: Exception) {} }
    }

    private class FfmpegDecoder(private val d: AniBoxFfmpegAudio, private val fallbackChannels: Int) : Decoder {
        override fun feed(frame: ByteArray, ptsUs: Long): List<Pcm> {
            val times = ArrayList<Long>()
            val blocks = d.decode(frame, ptsUs, times)
            val ch = d.channelCount().takeIf { it > 0 } ?: fallbackChannels
            return blocks.mapIndexed { i, b -> Pcm(times.getOrElse(i) { ptsUs }, b, ch) }
        }

        override fun close() = d.close()
    }

    /** Feeds one frame of the original sound; returns the AAC frames ready now (as samples of track 1). */
    fun feed(frame: ByteArray, ptsUs: Long): List<Sample> {
        val out = ArrayList<Sample>()
        for (pcm in decoder.feed(frame, ptsUs)) encode(Sound.bytes(Sound.toStereo(pcm.data, pcm.channels, step)), pcm.ptsUs, out)
        drain(out)
        return out
    }

    private fun encode(data: ByteArray, ptsUs: Long, out: MutableList<Sample>) {
        var at = 0
        var pts = ptsUs
        while (at < data.size) {
            var i = encoder.dequeueInputBuffer(10_000)
            var tries = 0
            while (i < 0 && tries++ < 50) { drain(out); i = encoder.dequeueInputBuffer(10_000) }
            if (i < 0) return
            val b: ByteBuffer = encoder.getInputBuffer(i)!!
            b.clear()
            val n = minOf(b.remaining() - b.remaining() % 4, data.size - at)
            b.put(data, at, n)
            encoder.queueInputBuffer(i, 0, n, pts, 0)
            at += n
            pts += n / 4 * 1_000_000L / rate
            drain(out)
        }
    }

    private fun drain(out: MutableList<Sample>) {
        while (true) {
            val o = encoder.dequeueOutputBuffer(info, 0)
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) continue
            if (o < 0) return
            if (info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                val b = encoder.getOutputBuffer(o)!!
                b.position(info.offset); b.limit(info.offset + info.size)
                out.add(Sample(1, info.presentationTimeUs, ByteArray(info.size).also { b.get(it) }, true))
            }
            encoder.releaseOutputBuffer(o, false)
        }
    }

    override fun close() {
        try { decoder.close() } catch (_: Exception) {}
        try { encoder.stop() } catch (_: Exception) {}
        try { encoder.release() } catch (_: Exception) {}
    }
}
