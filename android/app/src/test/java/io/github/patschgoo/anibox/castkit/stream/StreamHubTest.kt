package io.github.patschgoo.anibox.castkit.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.80.1: a converted file's sound that is late must not leave the stream silent (Digimon .ts on a Chromecast). */
class StreamHubTest {
    private val sps = byteArrayOf(0x67, 0x64, 0x00, 0x1F, 0xAC.toByte(), 0xD9.toByte(), 0x40)
    private val pps = byteArrayOf(0x68, 0xEB.toByte(), 0xE3.toByte(), 0xCB.toByte())

    @Test
    fun lateSoundStillMakesItIntoTheStream() {
        // A copied picture is ready at once; the converted sound comes 600 ms later (a slow share).
        val hub = StreamHub()
        hub.expectAudio(true)
        hub.setVideoConfig(VideoConfig(1280, 720, sps, pps))
        val sound = Thread {
            Thread.sleep(600)
            hub.setAudioConfig(AudioConfig(48_000, 2, byteArrayOf(0x11, 0x90.toByte()), 160_000))
        }.apply { start() }
        val init = hub.awaitInitSegment(timeoutMs = 5000, audioGraceMs = 3000)
        sound.join()
        assertNotNull(init)
        assertTrue(hub.initWithSound)
        assertEquals(48_000, hub.publishedAudioRate)
    }

    @Test
    fun endedSoundStartsTheStreamWithoutWaitingOutTheGrace() {
        val hub = StreamHub()
        hub.expectAudio(true)
        hub.setVideoConfig(VideoConfig(1280, 720, sps, pps))
        Thread { Thread.sleep(100); hub.audioEnded() }.start()
        val t0 = System.nanoTime()
        val init = hub.awaitInitSegment(timeoutMs = 20_000, audioGraceMs = 15_000)
        assertNotNull(init)
        assertTrue((System.nanoTime() - t0) / 1_000_000 < 5_000)
        assertTrue(!hub.initWithSound)
    }
}
