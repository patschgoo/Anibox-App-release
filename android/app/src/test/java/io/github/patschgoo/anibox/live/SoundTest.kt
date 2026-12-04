package io.github.patschgoo.anibox.live

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundTest {
    private val same = { a: String, b: String -> a.isNotEmpty() && a == b }
    private val all = { _: String -> true }

    @Test fun theWantedLanguageIsConvertedWhenItCantGoAsItIs() {
        val tracks = listOf(Sound.Track(1, "audio/mp4a-latm", "ja"), Sound.Track(2, "audio/vnd.dts", "de"))
        assertEquals(Sound.Track(2, "audio/vnd.dts", "de") to true, Sound.pick(tracks, listOf("de", "ja"), all, same))
        assertEquals(Sound.Track(1, "audio/mp4a-latm", "ja") to false, Sound.pick(tracks, listOf("ja"), all, same))
        // German AAC goes as it is and wins over converting the German DTS one
        val both = tracks + Sound.Track(3, "audio/mp4a-latm", "de")
        assertEquals(3 to false, Sound.pick(both, listOf("de"), all, same)!!.let { it.first.index to it.second })
        // AC-3 is converted too: the stream's sound is AAC for as long as Plex watches
        val ac3 = listOf(Sound.Track(1, "audio/ac3", "de"), Sound.Track(2, "audio/eac3", "ja"))
        assertEquals(1 to true, Sound.pick(ac3, listOf("de"), all, same)!!.let { it.first.index to it.second })
        assertEquals(2 to true, Sound.pick(ac3, listOf("ja"), all, same)!!.let { it.first.index to it.second })
        // This device can't convert DTS: the Japanese sound goes instead of silence
        assertEquals(1 to false, Sound.pick(tracks, listOf("de"), { false }, same)!!.let { it.first.index to it.second })
    }

    @Test fun onlySoundToConvert() {
        val tracks = listOf(Sound.Track(0, "audio/true-hd", "en"))
        assertEquals(0 to true, Sound.pick(tracks, emptyList(), all, same)!!.let { it.first.index to it.second })
        assertNull(Sound.pick(tracks, emptyList(), { false }, same))
        assertNull(Sound.pick(listOf(Sound.Track(0, "audio/x-unknown", "en")), emptyList(), all, same))
    }

    @Test fun aacSetUpAndRates() {
        assertArrayEquals(byteArrayOf(0x11, 0x90.toByte()), Sound.asc(48000, 2)) // AAC LC, 48 kHz, stereo
        assertArrayEquals(byteArrayOf(0x12, 0x10), Sound.asc(44100, 2))
        assertEquals(48000, Sound.outRate(96000))
        assertEquals(44100, Sound.outRate(88200))
        assertEquals(48000, Sound.outRate(48000))
        assertEquals(48000, Sound.outRate(12345))
        // 192 and 176.4 kHz are halved twice
        assertEquals(48000, Sound.outRate(192000))
        assertEquals(44100, Sound.outRate(176400))
        assertEquals(4, Sound.rateStep(192000))
        assertEquals(2, Sound.rateStep(96000))
        assertEquals(1, Sound.rateStep(48000))
    }

    private fun pcm(vararg v: Int): ByteArray = Sound.bytes(ShortArray(v.size) { v[it].toShort() })

    @Test fun toStereo() {
        assertArrayEquals(shortArrayOf(100, -200, 300, 400), Sound.toStereo(pcm(100, -200, 300, 400), 2))
        assertArrayEquals(shortArrayOf(7, 7, -8, -8), Sound.toStereo(pcm(7, -8), 1))
        // 5.1: L R C LFE Ls Rs; LFE is left out, centre and surround at -3 dB, then halved
        val five = Sound.toStereo(pcm(10000, 0, 10000, 30000, 0, 0), 6)
        assertEquals(((10000 + 7070) * 0.5).toInt(), five[0].toInt())
        assertEquals((7070 * 0.5).toInt(), five[1].toInt())
        // Loud sound is clipped, never wrapped round
        assertEquals(32767, Sound.toStereo(pcm(32767, 32767, 32767, 0, 32767, 32767), 6)[0].toInt().let { if (it > 0) 32767 else it })
        // 96 kHz: every second frame
        assertArrayEquals(shortArrayOf(1, 2, 5, 6), Sound.toStereo(pcm(1, 2, 3, 4, 5, 6, 7, 8), 2, step = 2))
        // 192 kHz: every fourth
        assertArrayEquals(shortArrayOf(1, 2, 9, 10), Sound.toStereo(pcm(1, 2, 3, 4, 5, 6, 7, 8, 9, 10), 2, step = 4))
    }

    @Test fun everyLayoutKeepsItsSurrounds() {
        // 5.0 (L R C Ls Rs): the surrounds are heard, each on its own side
        val five = Sound.toStereo(pcm(0, 0, 0, 10000, 0), 5)
        assertTrue(five[0] > 3000); assertEquals(0, five[1].toInt())
        // 7.1 (L R C LFE BL BR SL SR): back and side pairs both count, the bass channel doesn't
        val back = Sound.toStereo(pcm(0, 0, 0, 0, 10000, 0, 0, 0), 8)
        val side = Sound.toStereo(pcm(0, 0, 0, 0, 0, 0, 0, 10000), 8)
        assertTrue(back[0] > 3000); assertEquals(0, back[1].toInt())
        assertTrue(side[1] > 3000); assertEquals(0, side[0].toInt())
        assertArrayEquals(shortArrayOf(0, 0), Sound.toStereo(pcm(0, 0, 0, 30000, 0, 0, 0, 0), 8))
        // 6.1 (L R C LFE BC SL SR): the back centre goes to both
        val six = Sound.toStereo(pcm(0, 0, 0, 0, 10000, 0, 0), 7)
        assertTrue(six[0] > 2000); assertEquals(six[0], six[1])
        // 4 channels are a front and a back pair
        val quad = Sound.toStereo(pcm(0, 0, 10000, 0), 4)
        assertTrue(quad[0] > 3000); assertEquals(0, quad[1].toInt())
    }
}
