package io.github.patschgoo.anibox.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.ui.AniColors
import java.util.Locale

/** What mpv says about the playing file, read about once a second while "Playback info" is on. */
data class PlaybackStats(
    /** mpv's codec name ("h264", "hevc" …), "" while unknown. */
    val codec: String = "",
    /** hwdec-current: "mediacodec", "mediacodec-copy", or "no"/"" = software. */
    val decoder: String = "",
    val width: Int = 0,
    val height: Int = 0,
    /** The file's frame rate (container-fps), 0 when unknown. */
    val fps: Double = 0.0,
    /** The frame rate actually shown (estimated-vf-fps), 0 when unknown. */
    val shownFps: Double = 0.0,
    /** Frames the picture output dropped (frame-drop-count) and the decoder dropped (decoder-frame-drop-count). */
    val dropped: Int = 0,
    val decoderDropped: Int = 0,
    /** How fast the cache fills (bytes per second), null when mpv doesn't say. */
    val cacheSpeed: Long? = null,
    /** Seconds of the file read ahead (demuxer-cache-duration), null when mpv doesn't say. */
    val cacheSeconds: Double? = null,
    /** mpv waits for the cache (paused-for-cache). */
    val waiting: Boolean = false,
    val paused: Boolean = false,
    /** 0.73.0: the sound and the file (the user asked for the formats). mpv's names; 0 / "" = unknown. */
    val audioCodec: String = "",
    val channels: Int = 0,
    val sampleRate: Int = 0,
    val container: String = "",
    val fileSize: Long = 0,
    val videoBitrate: Long = 0,
    val audioBitrate: Long = 0,
    val pixelFormat: String = "",
) {
    val hardware: Boolean get() = decoder.isNotEmpty() && decoder != "no"
    val totalDropped: Int get() = dropped + decoderDropped
}

/** The one-line hint under the numbers when something looks wrong. */
enum class PlaybackHint { NONE, SOFTWARE_HD, DROPPING, CACHE_DRY }

/**
 * Watches the numbers over time: dropped frames count only when they keep coming (more than [DROPS] in the last
 * [WINDOW] samples), the cache only while playing. Pure, so the rules have JVM tests.
 */
class PlaybackWatch {
    private val drops = ArrayDeque<Int>()

    fun add(s: PlaybackStats): PlaybackHint {
        drops.addLast(s.totalDropped)
        while (drops.size > WINDOW) drops.removeFirst()
        val recent = if (drops.size >= 2) drops.last() - drops.first() else 0
        return when {
            !s.paused && (s.waiting || (s.cacheSeconds != null && s.cacheSeconds < CACHE_LOW && (s.cacheSpeed ?: 0L) > 0L)) -> PlaybackHint.CACHE_DRY
            recent > DROPS -> PlaybackHint.DROPPING
            !s.hardware && s.height >= 720 && s.codec.isNotEmpty() -> PlaybackHint.SOFTWARE_HD
            else -> PlaybackHint.NONE
        }
    }

    fun reset() = drops.clear()

    companion object {
        const val WINDOW = 10
        const val DROPS = 15
        const val CACHE_LOW = 2.0
    }
}

object PlaybackInfo {
    /** The newest numbers while the player plays (about every 5 s), for a debug report made meanwhile; null otherwise. */
    @Volatile var latest: List<String>? = null

    /** "h264 (H.264 / AVC / MPEG-4 AVC …)" -> "H.264". */
    fun codecName(raw: String): String {
        val c = raw.substringBefore(' ').lowercase(Locale.ROOT)
        return when (c) {
            "" -> "?"
            "h264" -> "H.264"
            "hevc", "h265" -> "H.265 (HEVC)"
            "av1" -> "AV1"
            "vp9" -> "VP9"
            "vp8" -> "VP8"
            "mpeg2video" -> "MPEG-2"
            "mpeg4" -> "MPEG-4"
            else -> c.uppercase(Locale.ROOT)
        }
    }

    fun size(s: PlaybackStats): String = if (s.width > 0 && s.height > 0) "${s.width}×${s.height}" else "?"

    fun fps(value: Double): String = if (value <= 0) "?" else String.format(Locale.ROOT, "%.3f", value).trimEnd('0').trimEnd('.')

    fun speed(bytesPerSecond: Long?): String = when {
        bytesPerSecond == null -> "?"
        bytesPerSecond >= 1_000_000 -> String.format(Locale.ROOT, "%.1f MB/s", bytesPerSecond / 1_000_000.0)
        else -> "${bytesPerSecond / 1000} KB/s"
    }

    /** "AAC · 2.0 · 48 kHz · 253 kbit/s". */
    fun sound(s: PlaybackStats): String = listOf(
        MediaFormats.audioCodec(s.audioCodec), MediaFormats.channels(s.channels),
        if (s.sampleRate > 0) MediaFormats.khz(s.sampleRate) else "",
        MediaFormats.bitrate(s.audioBitrate),
    ).filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { "?" }

    /** "MPEG-TS · 217 MB". */
    fun file(s: PlaybackStats): String = listOf(MediaFormats.container(s.container), MediaFormats.size(s.fileSize))
        .filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { "?" }

    /** "H.264 · 10-bit" for 10-bit pictures, else the codec alone. */
    fun picture(s: PlaybackStats): String = codecName(s.codec) + if (MediaFormats.tenBit(s.pixelFormat)) " · 10-bit" else ""

    fun seconds(value: Double?): String = if (value == null) "?" else String.format(Locale.ROOT, "%.1f s", value)

    /** The same numbers for the debug report (English, like the rest of it). */
    fun reportLines(s: PlaybackStats, hint: PlaybackHint): List<String> = listOf(
        "Picture: ${picture(s)} ${size(s)}, ${fps(s.fps)} fps (shown ${fps(s.shownFps)} fps)${MediaFormats.bitrate(s.videoBitrate).let { if (it.isEmpty()) "" else ", $it" }}",
        "Decoding: " + if (s.hardware) "hardware (${s.decoder})" else "software",
        "Dropped frames: ${s.dropped} by the picture output, ${s.decoderDropped} by the decoder",
        "Cache: ${speed(s.cacheSpeed)}, ${seconds(s.cacheSeconds)} read ahead${if (s.waiting) ", waiting for it" else ""}",
        "Hint: " + when (hint) {
            PlaybackHint.NONE -> "none"
            PlaybackHint.SOFTWARE_HD -> "software decoding of HD"
            PlaybackHint.DROPPING -> "many dropped frames"
            PlaybackHint.CACHE_DRY -> "the cache is running dry"
        },
        "Sound: ${sound(s)}",
        "File: ${file(s)}",
    )
}

/** The "Playback info" box over the picture (top left), on while switched on in the player's top bar. */
@Composable
fun PlaybackInfoOverlay(s: PlaybackStats, hint: PlaybackHint, modifier: Modifier = Modifier) {
    Column(
        modifier.widthIn(max = 340.dp).clip(RoundedCornerShape(10.dp)).background(Color.Black.copy(alpha = 0.7f)).padding(10.dp),
    ) {
        InfoRow(stringResource(R.string.pinfo_picture), "${PlaybackInfo.picture(s)} · ${PlaybackInfo.size(s)} · ${PlaybackInfo.fps(s.fps)} fps")
        InfoRow(stringResource(R.string.pinfo_sound), PlaybackInfo.sound(s))
        InfoRow(stringResource(R.string.pinfo_file), PlaybackInfo.file(s))
        InfoRow(
            stringResource(R.string.pinfo_decoding),
            if (s.hardware) stringResource(R.string.pinfo_hardware, s.decoder) else stringResource(R.string.pinfo_software),
        )
        InfoRow(stringResource(R.string.pinfo_shown), "${PlaybackInfo.fps(s.shownFps)} fps")
        InfoRow(stringResource(R.string.pinfo_dropped), stringResource(R.string.pinfo_dropped_value, s.dropped, s.decoderDropped))
        InfoRow(stringResource(R.string.pinfo_network), PlaybackInfo.speed(s.cacheSpeed))
        InfoRow(stringResource(R.string.pinfo_buffer), PlaybackInfo.seconds(s.cacheSeconds))
        val text = when (hint) {
            PlaybackHint.NONE -> null
            PlaybackHint.SOFTWARE_HD -> stringResource(R.string.pinfo_hint_software)
            PlaybackHint.DROPPING -> stringResource(R.string.pinfo_hint_dropping)
            PlaybackHint.CACHE_DRY -> stringResource(R.string.pinfo_hint_cache)
        }
        if (text != null) {
            Text(text, style = MaterialTheme.typography.bodySmall, color = AniColors.orange, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row {
        Text(label, style = MaterialTheme.typography.labelSmall, color = AniColors.soft, modifier = Modifier.width(110.dp))
        Text(value, style = MaterialTheme.typography.labelSmall, color = Color.White)
    }
}

/** 0.73.0: format names as people know them (pure, JVM tests in MediaFormatsTest). */
object MediaFormats {
    fun audioCodec(raw: String): String = when (raw.substringBefore(' ').lowercase(Locale.ROOT)) {
        "" -> ""
        "aac", "aac_latm", "aac_fixed" -> "AAC"
        "ac3", "ac3_fixed" -> "AC-3 (Dolby Digital)"
        "eac3" -> "E-AC-3 (Dolby Digital Plus)"
        "truehd" -> "TrueHD"
        "dts", "dca" -> "DTS"
        "mp3", "mp3float" -> "MP3"
        "mp2", "mp2float" -> "MP2"
        "opus" -> "Opus"
        "vorbis" -> "Vorbis"
        "flac" -> "FLAC"
        else -> if (raw.startsWith("pcm", ignoreCase = true)) "PCM" else raw.uppercase(Locale.ROOT)
    }

    /** 1 → "Mono", 2 → "2.0", 6 → "5.1", 8 → "7.1"; "" when unknown. */
    fun channels(n: Int): String = when (n) {
        0 -> ""
        1 -> "Mono"
        2 -> "2.0"
        3 -> "2.1"
        6 -> "5.1"
        7 -> "6.1"
        8 -> "7.1"
        else -> "$n ch"
    }

    fun khz(rate: Int): String = (rate / 1000.0).let { if (it % 1.0 == 0.0) "${it.toInt()} kHz" else String.format(Locale.ROOT, "%.1f kHz", it) }

    /** mpv's file-format ("mpegts", "matroska,webm", "mov,mp4,m4a,3gp,3g2,mj2") → "MPEG-TS", "MKV", "MP4". */
    fun container(raw: String): String {
        val f = raw.lowercase(Locale.ROOT)
        return when {
            f.isEmpty() -> ""
            f.startsWith("mpegts") -> "MPEG-TS"
            f.startsWith("matroska") -> "MKV"
            f.startsWith("mov") || f.startsWith("mp4") -> "MP4"
            f == "avi" -> "AVI"
            f.startsWith("mpeg") -> "MPEG-PS"
            f == "flv" -> "FLV"
            f == "asf" -> "WMV"
            f == "ogg" -> "OGG"
            f == "webm" -> "WebM"
            else -> f.substringBefore(',').uppercase(Locale.ROOT)
        }
    }

    /** From the file name's ending, for the show page ("ts" → "MPEG-TS"). */
    fun containerOfName(name: String): String = when (val e = name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
        "" -> ""
        "ts", "m2ts", "mts" -> "MPEG-TS"
        "mkv" -> "MKV"
        "mp4", "m4v", "mov" -> "MP4"
        "avi" -> "AVI"
        "mpg", "mpeg", "vob" -> "MPEG-PS"
        "wmv", "asf" -> "WMV"
        "webm" -> "WebM"
        else -> e.uppercase(Locale.ROOT)
    }

    fun size(bytes: Long): String = when {
        bytes <= 0 -> ""
        bytes >= 1_000_000_000 -> String.format(Locale.ROOT, "%.2f GB", bytes / 1e9)
        else -> "${bytes / 1_000_000} MB"
    }

    /** Bits per second → "2.4 Mbit/s" / "253 kbit/s"; "" when unknown. */
    fun bitrate(bps: Long): String = when {
        bps <= 0 -> ""
        bps >= 1_000_000 -> String.format(Locale.ROOT, "%.1f Mbit/s", bps / 1e6)
        else -> "${bps / 1000} kbit/s"
    }

    fun tenBit(pixelFormat: String): Boolean = pixelFormat.lowercase(Locale.ROOT).let { "p10" in it || "p010" in it || "10le" in it || "10be" in it }
}
