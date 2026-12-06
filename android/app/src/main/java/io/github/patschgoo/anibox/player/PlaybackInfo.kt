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

    fun seconds(value: Double?): String = if (value == null) "?" else String.format(Locale.ROOT, "%.1f s", value)

    /** The same numbers for the debug report (English, like the rest of it). */
    fun reportLines(s: PlaybackStats, hint: PlaybackHint): List<String> = listOf(
        "Picture: ${codecName(s.codec)} ${size(s)}, ${fps(s.fps)} fps (shown ${fps(s.shownFps)} fps)",
        "Decoding: " + if (s.hardware) "hardware (${s.decoder})" else "software",
        "Dropped frames: ${s.dropped} by the picture output, ${s.decoderDropped} by the decoder",
        "Cache: ${speed(s.cacheSpeed)}, ${seconds(s.cacheSeconds)} read ahead${if (s.waiting) ", waiting for it" else ""}",
        "Hint: " + when (hint) {
            PlaybackHint.NONE -> "none"
            PlaybackHint.SOFTWARE_HD -> "software decoding of HD"
            PlaybackHint.DROPPING -> "many dropped frames"
            PlaybackHint.CACHE_DRY -> "the cache is running dry"
        },
    )
}

/** The "Playback info" box over the picture (top left), on while switched on in the player's top bar. */
@Composable
fun PlaybackInfoOverlay(s: PlaybackStats, hint: PlaybackHint, modifier: Modifier = Modifier) {
    Column(
        modifier.widthIn(max = 340.dp).clip(RoundedCornerShape(10.dp)).background(Color.Black.copy(alpha = 0.7f)).padding(10.dp),
    ) {
        InfoRow(stringResource(R.string.pinfo_picture), "${PlaybackInfo.codecName(s.codec)} · ${PlaybackInfo.size(s)} · ${PlaybackInfo.fps(s.fps)} fps")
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
