package io.github.patschgoo.anibox.cast.own

import io.github.patschgoo.anibox.cast.own.OwnRules.Probe
import io.github.patschgoo.anibox.cast.own.OwnRules.Way
import io.github.patschgoo.anibox.castkit.discovery.CastDevice
import io.github.patschgoo.anibox.castkit.discovery.DeviceKind
import io.github.patschgoo.anibox.cast.own.OwnRules.Tv
import io.github.patschgoo.anibox.castkit.subtitles.Cue
import io.github.patschgoo.anibox.castkit.subtitles.SubtitleBackground
import io.github.patschgoo.anibox.castkit.subtitles.SubtitleColor
import io.github.patschgoo.anibox.castkit.subtitles.SubtitleSize
import io.github.patschgoo.anibox.player.SubLook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnRulesTest {
    private val mp4 = Probe("video/avc", "audio/mp4a-latm", 1920, 1080, durationMs = 1_440_000)

    @Test
    fun onlyAPlainMp4GoesAsItIs() {
        assertEquals(Way.DIRECT, OwnRules.way("Ep 01.mp4", mp4, burn = false, evenLoudness = false))
        // MKV, TV recordings and Dolby sound are converted on this device
        assertEquals(Way.CONVERT, OwnRules.way("Ep 01.mkv", mp4, false, false))
        assertEquals(Way.CONVERT, OwnRules.way("Digimon 01.ts", mp4, false, false))
        assertEquals(Way.CONVERT, OwnRules.way("Ep 01.mp4", mp4.copy(audio = "audio/ac3"), false, false))
        assertEquals(Way.CONVERT, OwnRules.way("Ep 01.mp4", mp4.copy(video = "video/hevc"), false, false))
        assertEquals(Way.CONVERT, OwnRules.way("Ep 01.mp4", mp4.copy(tenBit = true), false, false))
        assertEquals(Way.CONVERT, OwnRules.way("Ep 01.mp4", mp4.copy(height = 2160), false, false))
        // burned-in subtitles and even loudness change the stream: converted too
        assertEquals(Way.CONVERT, OwnRules.way("Ep 01.mp4", mp4, true, false))
        assertEquals(Way.CONVERT, OwnRules.way("Ep 01.mp4", mp4, false, true))
        assertEquals(Way.CONVERT, OwnRules.way("Ep 01.mp4", null, false, false))
    }

    @Test
    fun tvRecordingsGetFreshSound() {
        assertTrue(OwnRules.freshSound("Digimon 01.ts", "video/mp2t"))
        assertTrue(OwnRules.freshSound("Old.avi", "video/x-msvideo"))
        assertFalse(OwnRules.freshSound("Ep 01.mkv", "video/x-matroska"))
    }

    @Test
    fun convertedStreamsCountFromTheirStart() {
        assertEquals(600_000L + 5_000L, OwnRules.position(Way.CONVERT, 600_000, 5_000))
        assertEquals(5_000L, OwnRules.position(Way.DIRECT, 600_000, 5_000))
        assertTrue(OwnRules.reallyEnded(1_430_000, 1_440_000))
        assertFalse(OwnRules.reallyEnded(300_000, 1_440_000))
        assertTrue(OwnRules.reallyEnded(300_000, 0))
    }

    @Test
    fun subtitlesMoveWithTheStreamAndTheShowsTiming() {
        val cues = listOf(Cue(10.0, 12.0, "a"), Cue(70.0, 72.0, "b"))
        // a stream that starts at 60 s: the first line is gone, the second at 10 s
        assertEquals(listOf(Cue(10.0, 12.0, "b")), OwnRules.timed(cues, 60_000, 0))
        // the show's timing +0.5 s (later)
        assertEquals(10.5, OwnRules.timed(cues, 0, 500).first().start, 0.0001)
        assertEquals(500L, OwnRules.offsetMs(0.5))
        assertEquals(0L, OwnRules.offsetMs(null))
    }

    @Test
    fun burnsStyledAndInsideTheFile() {
        assertTrue(OwnRules.burns(true, "Ep 01.ass", false))
        assertTrue(OwnRules.burns(true, null, true))
        assertFalse(OwnRules.burns(true, "Ep 01.srt", false))
        assertFalse(OwnRules.burns(false, "Ep 01.ass", true))
    }

    @Test
    fun soundTrackInTheWantedLanguage() {
        assertEquals(1, OwnRules.pickAudio(listOf("ja", "de"), listOf("de", "ja")))
        assertEquals(0, OwnRules.pickAudio(listOf("ja", "de"), listOf("fr")))
    }

    @Test
    fun tvsByName() {
        val list = OwnRules.sorted(listOf(CastDevice("b", "Wohnzimmer", "10.0.0.2"), CastDevice("a", "kitchen", "10.0.0.3")))
        assertEquals(listOf("kitchen", "Wohnzimmer"), list.map { it.name })
    }

    @Test
    fun theSubtitleLookReachesTheChromecast() {
        val s = OwnCast.style(SubLook(size = "1.35", colour = "FFEB3B", back = "none"))
        assertEquals(SubtitleSize.LARGE, s.size)
        assertEquals(SubtitleColor.YELLOW, s.color)
        assertEquals(SubtitleBackground.NONE, s.background)
        assertEquals(io.github.patschgoo.anibox.castkit.subtitles.SubtitleStyle(), OwnCast.style(SubLook()))
    }

    @Test
    fun heldSeeksAddUpAndStayInside() {
        // 0.76.0: a jump adds to the one still waiting, not to the TV's older place
        assertEquals(40_000L, OwnRules.seekBase(-1, 40_000))
        assertEquals(70_000L, OwnRules.seekBase(70_000, 40_000))
        assertEquals(0L, OwnRules.clampSeek(-5_000, 1_440_000))
        assertEquals(1_438_000L, OwnRules.clampSeek(2_000_000, 1_440_000))
        assertEquals(2_000_000L, OwnRules.clampSeek(2_000_000, 0))
    }

    @Test
    fun anEndCountsOnceForItsOwnLoad() {
        // 0.76.0: FINISHED in a push and again in the next GET_STATUS: only the first one moves on
        assertTrue(OwnRules.endCounts(eventLoad = 4, currentLoad = 4, handled = false))
        assertFalse(OwnRules.endCounts(4, 4, handled = true))
        // an end that came for the load before (the next episode loads already)
        assertFalse(OwnRules.endCounts(4, 6, handled = false))
    }

    // ---- 0.77.0: other TVs without CastApp ----

    @Test
    fun eachKindOfTvGetsItsWay() {
        val mkv = mp4
        // smart TVs (DLNA) get common files as they are
        assertEquals(Way.DIRECT, OwnRules.way("Ep 01.mkv", mkv, false, false, Tv.DLNA))
        assertEquals(Way.DIRECT, OwnRules.way("Ep 01.mkv", null, false, false, Tv.DLNA))
        assertEquals(Way.CONVERT, OwnRules.way("Ep 01.mkv", mkv.copy(tenBit = true), false, false, Tv.DLNA))
        assertEquals(Way.CONVERT, OwnRules.way("Ep 01.ogv", mkv, false, false, Tv.DLNA))
        assertEquals(Way.CONVERT, OwnRules.way("Ep 01.mkv", mkv.copy(video = "video/av01"), false, false, Tv.DLNA))
        assertEquals(Way.CONVERT, OwnRules.way("Ep 01.mkv", mkv, false, true, Tv.DLNA))
        // CastApp TV plays nearly everything, levels the sound itself, only Hi10P is converted
        assertEquals(Way.DIRECT, OwnRules.way("Ep 01.mkv", mkv.copy(audio = "audio/ac3"), false, true, Tv.CASTAPP_TV))
        assertEquals(Way.CONVERT, OwnRules.way("Ep 01.mkv", mkv.copy(tenBit = true), false, false, Tv.CASTAPP_TV))
        // Roku can't jump: always converted
        assertEquals(Way.CONVERT, OwnRules.way("Ep 01.mp4", mp4, false, false, Tv.ROKU))
        assertFalse(OwnRules.canSeek(Tv.ROKU))
        // AirPlay: MP4/MOV with H.264/HEVC
        assertEquals(Way.DIRECT, OwnRules.way("Ep 01.mp4", mp4.copy(video = "video/hevc", audio = "audio/eac3"), false, false, Tv.AIRPLAY))
        assertEquals(Way.CONVERT, OwnRules.way("Ep 01.mkv", mp4, false, false, Tv.AIRPLAY))
        // Chromecast unchanged
        assertEquals(OwnRules.way("Ep 01.mkv", mkv, false, false), OwnRules.way("Ep 01.mkv", mkv, false, false, Tv.CHROMECAST))
    }

    @Test
    fun subtitlesPerKindOfTv() {
        // Roku and AirPlay show no subtitle files: every subtitle is burned in
        assertTrue(OwnRules.burns(false, "Ep 01.srt", false, Tv.ROKU))
        assertTrue(OwnRules.burns(false, null, true, Tv.AIRPLAY))
        assertFalse(OwnRules.burns(false, null, false, Tv.AIRPLAY))
        // DLNA: like a Chromecast (SRT as text, styled ones burned when the switch is on)
        assertFalse(OwnRules.burns(true, "Ep 01.srt", false, Tv.DLNA))
        assertTrue(OwnRules.burns(true, "Ep 01.ass", false, Tv.DLNA))
        // CastApp TV shows styled subtitles itself
        assertFalse(OwnRules.burns(true, "Ep 01.ass", true, Tv.CASTAPP_TV))
    }

    @Test
    fun aTvThatAnswersInSeveralWaysIsListedOnce() {
        val cast = CastDevice("c1", "Living room", "192.168.0.20", kind = DeviceKind.CAST)
        val dlna = CastDevice("dlna:x", "Living room", "192.168.0.20", kind = DeviceKind.DLNA, avTransportUrl = "http://192.168.0.20/avt")
        val castAppTv = CastDevice("dlna:y", "Shield", "192.168.0.20", model = "NVIDIA CastApp TV", kind = DeviceKind.DLNA, avTransportUrl = "http://192.168.0.20:49595/avt")
        val roku = CastDevice("roku:1", "Bedroom", "192.168.0.30", 8060, kind = DeviceKind.ROKU)
        val airplay = CastDevice("airplay:1", "Bedroom", "192.168.0.30", 7000, kind = DeviceKind.AIRPLAY)
        val ids = OwnRules.listed(listOf(airplay, dlna, roku, cast, castAppTv)).map { it.id }.toSet()
        assertEquals(setOf("c1", "dlna:y", "roku:1"), ids)
    }
}
