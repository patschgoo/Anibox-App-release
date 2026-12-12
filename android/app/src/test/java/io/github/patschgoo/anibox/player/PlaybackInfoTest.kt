package io.github.patschgoo.anibox.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackInfoTest {
    private val hd = PlaybackStats(codec = "h264", decoder = "mediacodec", width = 1920, height = 1080, fps = 23.976, cacheSeconds = 30.0, cacheSpeed = 2_000_000)

    @Test fun allFineHasNoHint() {
        assertEquals(PlaybackHint.NONE, PlaybackWatch().add(hd))
    }

    @Test fun softwareDecodingOfHd() {
        assertEquals(PlaybackHint.SOFTWARE_HD, PlaybackWatch().add(hd.copy(decoder = "no")))
        assertEquals(PlaybackHint.NONE, PlaybackWatch().add(hd.copy(decoder = "", height = 480, width = 640)))
    }

    @Test fun droppedFramesCountOnlyWhenTheyKeepComing() {
        val w = PlaybackWatch()
        assertEquals(PlaybackHint.NONE, w.add(hd.copy(dropped = 500))) // dropped long ago: one sample says nothing
        assertEquals(PlaybackHint.NONE, w.add(hd.copy(dropped = 505)))
        assertEquals(PlaybackHint.DROPPING, w.add(hd.copy(dropped = 530)))
    }

    @Test fun cacheRunningDryOnlyWhilePlaying() {
        assertEquals(PlaybackHint.CACHE_DRY, PlaybackWatch().add(hd.copy(cacheSeconds = 0.5)))
        assertEquals(PlaybackHint.CACHE_DRY, PlaybackWatch().add(hd.copy(waiting = true)))
        assertEquals(PlaybackHint.NONE, PlaybackWatch().add(hd.copy(cacheSeconds = 0.5, paused = true)))
    }

    @Test fun numbersInWords() {
        assertEquals("H.264", PlaybackInfo.codecName("h264 (H.264 / AVC / MPEG-4 AVC / MPEG-4 part 10)"))
        assertEquals("H.265 (HEVC)", PlaybackInfo.codecName("hevc"))
        assertEquals("23.976", PlaybackInfo.fps(23.976))
        assertEquals("24", PlaybackInfo.fps(24.0))
        assertEquals("2.0 MB/s", PlaybackInfo.speed(2_000_000))
        assertEquals("512 KB/s", PlaybackInfo.speed(512_000))
        val lines = PlaybackInfo.reportLines(hd, PlaybackHint.NONE)
        assertTrue(lines[0].startsWith("Picture: H.264 1920×1080, 23.976 fps"))
        assertEquals("Decoding: hardware (mediacodec)", lines[1])
    }
}
