package io.github.patschgoo.anibox.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.83.0: updates by themselves only while AniBox isn't in use; no question only on Android 12+. */
class SelfInstallTest {
    @Test
    fun silentOnlyFromAndroid12() {
        assertFalse(SelfInstall.silentPossible(30)) // the Shield (Android 11)
        assertTrue(SelfInstall.silentPossible(31))
        assertTrue(SelfInstall.silentPossible(36))
    }

    @Test
    fun waitsWhileInUse() {
        assertEquals("", InUse.busyReason(false, emptyList()))
        assertEquals("AniBox is on screen", InUse.busyReason(true, emptyList()))
        // the Shield's link and the Plex tuner run all day: they don't hold the update back (they come back after it)
        assertEquals("", InUse.busyReason(false, InUse.ALWAYS_ON.toList()))
        assertTrue(InUse.busyReason(false, listOf("io.github.patschgoo.anibox.cast.TvCastService")).contains("TvCastService"))
        assertTrue(InUse.busyReason(false, listOf("io.github.patschgoo.anibox.speech.SpeechService")).isNotEmpty())
    }

    @Test
    fun alwaysOnNamesTheRealServices() {
        // a renamed service would quietly block every automatic update
        for (name in InUse.ALWAYS_ON) Class.forName(name, false, javaClass.classLoader)
    }
}
