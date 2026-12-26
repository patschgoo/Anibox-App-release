package io.github.patschgoo.anibox.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.73.0: format names for Playback info, the track buttons and the show page. */
class MediaFormatsTest {
    @Test fun names() {
        assertEquals("AAC", MediaFormats.audioCodec("aac"))
        assertEquals("AC-3 (Dolby Digital)", MediaFormats.audioCodec("ac3"))
        assertEquals("2.0", MediaFormats.channels(2))
        assertEquals("5.1", MediaFormats.channels(6))
        assertEquals("", MediaFormats.channels(0))
        assertEquals("48 kHz", MediaFormats.khz(48000))
        assertEquals("44.1 kHz", MediaFormats.khz(44100))
        assertEquals("MPEG-TS", MediaFormats.container("mpegts"))
        assertEquals("MKV", MediaFormats.container("matroska,webm"))
        assertEquals("MP4", MediaFormats.container("mov,mp4,m4a,3gp,3g2,mj2"))
        assertEquals("MPEG-TS", MediaFormats.containerOfName("Digimon Adventure 23.ts"))
        assertEquals("217 MB", MediaFormats.size(217_000_000))
        assertEquals("253 kbit/s", MediaFormats.bitrate(253_000))
        assertTrue(MediaFormats.tenBit("yuv420p10"))
        assertFalse(MediaFormats.tenBit("yuv420p"))
    }

    @Test fun soundAndFileLines() {
        val s = PlaybackStats(codec = "h264", audioCodec = "aac", channels = 2, sampleRate = 48000, audioBitrate = 253_000, container = "mpegts", fileSize = 228_129_728)
        assertEquals("AAC · 2.0 · 48 kHz · 253 kbit/s", PlaybackInfo.sound(s))
        assertEquals("MPEG-TS · 228 MB", PlaybackInfo.file(s))
        assertEquals("?", PlaybackInfo.sound(PlaybackStats()))
    }

    @Test fun aTrackWithoutNameSaysItsFormat() {
        val t = Track(1, "audio", "", "", "aac", true, false, false, channels = 2)
        assertTrue(t.short, t.short.endsWith("AAC 2.0"))
        val named = Track(2, "audio", "ger", "", "ac3", false, false, false, channels = 6)
        assertEquals("German", named.short)
        assertTrue(named.label, named.label.contains("AC-3 5.1"))
    }
}
