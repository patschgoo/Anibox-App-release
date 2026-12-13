package io.github.patschgoo.anibox.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BurnInTest {
    private fun result(speed: Double, subtitle: String = "ASS · ger", error: String = "", done: Double = 600.0) =
        BurnInResult("Show · 1", done, done / speed, speed, 1000, 1920, 1080, 23.976, "mediacodec", "c2.enc", subtitle, 0, 40, 60, "", error)

    @Test fun theVerdictFollowsTheSpeed() {
        assertEquals(BurnInVerdict.FAST, result(1.6).verdict)
        assertEquals(BurnInVerdict.FAST, result(1.1).verdict)
        assertEquals(BurnInVerdict.BORDERLINE, result(1.0).verdict)
        assertEquals(BurnInVerdict.SLOW, result(0.7).verdict)
        // Fast but without subtitles says nothing about burning them in
        assertEquals(BurnInVerdict.NO_SUBS, result(2.0, subtitle = "").verdict)
        // An error at the start is a failed test; one late in a long run still counts the speed
        assertEquals(BurnInVerdict.FAILED, result(1.5, error = "encoder: IllegalStateException", done = 3.0).verdict)
        assertEquals(BurnInVerdict.FAST, result(1.5, error = "encoder: IllegalStateException", done = 300.0).verdict)
    }

    @Test fun aRunAtNormalSpeedIsJudgedByKeepingUp() {
        fun paced(speed: Double, dropped: Long = 0, soundLate: Double = 0.0) =
            result(speed).copy(paced = true, frames = 14_400, dropped = dropped, sound = "ac3 → AAC stereo", soundLate = soundLate)
        // At normal speed 1.0 is the best there is: that's keeping up, not "just about"
        assertEquals(BurnInVerdict.FAST, paced(1.0).verdict)
        assertEquals(BurnInVerdict.FAST, paced(0.985, dropped = 40).verdict)
        // Too many frames left out, or the sound falling behind, is not keeping up
        assertEquals(BurnInVerdict.BORDERLINE, paced(1.0, dropped = 200).verdict)
        assertEquals(BurnInVerdict.BORDERLINE, paced(1.0, soundLate = 4.0).verdict)
        assertEquals(BurnInVerdict.BORDERLINE, paced(0.96).verdict)
        assertEquals(BurnInVerdict.SLOW, paced(0.8).verdict)
        assertEquals(BurnInVerdict.SLOW, paced(1.0, soundLate = 30.0).verdict)
        assertTrue(paced(1.0).logLine().contains("cpu is AniBox only"))
        // More pictures a second need more bits
        assertEquals(16_000_000, BurnIn.bitrate(1920, 1080, 60.0))
        assertEquals(8_000_000, BurnIn.bitrate(1920, 1080, 23.976))
    }

    @Test fun thePictureFitsInto1080pWithEvenSides() {
        assertEquals(1920 to 1080, BurnIn.fitSize(1920, 1080))
        assertEquals(1280 to 720, BurnIn.fitSize(1280, 720))
        assertEquals(1920 to 1080, BurnIn.fitSize(3840, 2160))
        assertEquals(1920 to 818, BurnIn.fitSize(1920, 817))
        assertEquals(1440 to 1080, BurnIn.fitSize(1440, 1080))
        assertEquals(1920 to 1080, BurnIn.fitSize(0, 0))
        assertEquals(720 to 480, BurnIn.fitSize(720, 480))
    }

    @Test fun theBitrateFollowsThePictureSize() {
        assertEquals(8_000_000, BurnIn.bitrate(1920, 1080))
        assertEquals(3_555_555, BurnIn.bitrate(1280, 720))
        assertEquals(1_500_000, BurnIn.bitrate(320, 240))
    }

    @Test fun processorTimeIsReadFromProcStat() {
        // pid (name with spaces) state … utime=1500 stime=500 at fields 14 and 15
        val line = "1234 (io.github.patschgoo.anibox (x)) S 1 1 0 0 -1 4194560 100 0 0 0 1500 500 0 0 20 0 30 0"
        assertEquals(2000L, BurnIn.ticksFromStat(line))
        assertNull(BurnIn.ticksFromStat("garbage"))
        // 400 ticks in 1 s at 100 Hz on 4 cores = all cores
        assertEquals(100, BurnIn.cpuShare(0, 400, 1.0, hz = 100, cores = 4))
        assertEquals(25, BurnIn.cpuShare(0, 100, 1.0, hz = 100, cores = 4))
        assertEquals(0, BurnIn.cpuShare(null, 100, 1.0, hz = 100, cores = 4))
    }

    @Test fun thermalZonesInDegreesOrMillidegrees() {
        assertEquals(54, BurnIn.celsius("54000\n"))
        assertEquals(41, BurnIn.celsius("41"))
        assertNull(BurnIn.celsius("-273000"))
        assertNull(BurnIn.celsius("n/a"))
    }

    @Test fun theLogLineHasNoFileNames() {
        val line = result(1.4).logLine()
        assertTrue(line.startsWith("burn-in: 1.40x"))
        assertTrue(!line.contains("Show · 1"))
    }
}
