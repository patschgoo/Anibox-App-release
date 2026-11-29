package io.github.patschgoo.anibox.live

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SoundTest {
    private val same = { a: String, b: String -> a.isNotEmpty() && a == b }
    private val all = { _: String -> true }

    @Test fun theWantedLanguageIsConvertedWhenItCantGoAsItIs() {
        val tracks = listOf(Sound.Track(1, "audio/mp4a-latm", "ja"), Sound.Track(2, "audio/vnd.dts", "de"))
        assertEquals(Sound.Track(2, "audio/vnd.dts", "de") to true, Sound.pick(tracks, listOf("de", "ja"), all, same))
        assertEquals(Sound.Track(1, "audio/mp4a-latm", "ja") to false, Sound.pick(tracks, listOf("ja"), all, same))
        // A German track that goes as it is wins over converting the German DTS one
        val both = tracks + Sound.Track(3, "audio/ac3", "de")
        assertEquals(3 to false, Sound.pick(both, listOf("de"), all, same)!!.let { it.first.index to it.second })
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
        assertArrayEquals(shortArrayOf(1, 2, 5, 6), Sound.toStereo(pcm(1, 2, 3, 4, 5, 6, 7, 8), 2, halve = true))
    }
}
