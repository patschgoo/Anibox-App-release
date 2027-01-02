package io.github.patschgoo.anibox.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckTest {
    private val sum = "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08" // sha256("test")

    @Test fun theChecksumFileIsTheSameReleasesNeighbour() {
        assertEquals("https://github.com/patschgoo/Anibox-App-release/releases/download/v0.23.0/AniBox.apk", UpdateCheck.apkUrl("0.23.0"))
        assertEquals("https://github.com/patschgoo/Anibox-App-release/releases/download/v0.23.0/AniBox.apk.sha256", UpdateCheck.sumUrl("0.23.0"))
        assertEquals("https://github.com/patschgoo/Anibox-App-release/releases/latest/download/AniBox.apk.sha256", UpdateCheck.sumUrl(null))
        assertEquals("https://github.com/patschgoo/Anibox-App-release/releases/latest/download/AniBox.apk", UpdateCheck.apkUrl(""))
    }

    @Test fun theVersionedApkComesFirst() {
        assertEquals("AniBox-0.32.1.apk", UpdateCheck.versionedApk("0.32.1"))
        assertEquals(listOf("0.32.1" to "AniBox-0.32.1.apk", "0.32.1" to "AniBox.apk", null to "AniBox.apk"), UpdateCheck.candidates("0.32.1"))
        assertEquals(listOf(null to "AniBox.apk"), UpdateCheck.candidates(null))
        assertEquals("https://github.com/patschgoo/Anibox-App-release/releases/download/v0.32.1/AniBox-0.32.1.apk.sha256", UpdateCheck.fileUrl("0.32.1", "AniBox-0.32.1.apk.sha256"))
        assertEquals(sum, UpdateCheck.checksumIn("$sum  AniBox-0.32.1.apk\n", "AniBox-0.32.1.apk"))
        assertNull(UpdateCheck.checksumIn("$sum  AniBox-0.32.1.apk\n", "AniBox.apk"))
    }

    @Test fun readsWhatSha256sumWrites() {
        assertEquals(sum, UpdateCheck.checksumIn("$sum  AniBox.apk\n"))
        assertEquals(sum, UpdateCheck.checksumIn("${sum.uppercase()} *AniBox.apk\r\n"))
        assertEquals(sum, UpdateCheck.checksumIn("$sum  ./dist/AniBox.apk"))
        assertEquals(sum, UpdateCheck.checksumIn("$sum\n"))
        val other = "0".repeat(64)
        assertEquals(sum, UpdateCheck.checksumIn("$other  AniBox-source.zip\n$sum  AniBox.apk\n"))
        // not this file's line, an error page, a cut-off value: no checksum
        assertNull(UpdateCheck.checksumIn("$other  AniBox-source.zip\n"))
        assertNull(UpdateCheck.checksumIn("<html>Not Found</html>"))
        assertNull(UpdateCheck.checksumIn(sum.dropLast(1) + "  AniBox.apk"))
        assertNull(UpdateCheck.checksumIn("$sum\n$other\n"))
        assertNull(UpdateCheck.checksumIn(""))
    }

    @Test fun aDownloadThatIsntThePublishedFileIsRefused() {
        val actual = UpdateCheck.sha256("test".toByteArray())
        assertEquals(sum, actual)
        assertTrue(UpdateCheck.matches(UpdateCheck.checksumIn("${sum.uppercase()}  AniBox.apk"), actual))
        assertFalse(UpdateCheck.matches(UpdateCheck.checksumIn("$sum  AniBox.apk"), UpdateCheck.sha256("tesT".toByteArray())))
        assertFalse(UpdateCheck.matches(null, actual)) // no checksum to be had: not installed
    }

    @Test fun theSameKeyUpdatesAnotherKeyDoesnt() {
        val test = "b2".repeat(32)
        val own = "50".repeat(32)
        assertEquals(UpdateCheck.Key.SAME, UpdateCheck.key(setOf(test), setOf(test))) // test key over test key: the usual case
        assertEquals(UpdateCheck.Key.OTHER, UpdateCheck.key(setOf(test), setOf(own)))
        assertEquals(UpdateCheck.Key.SAME, UpdateCheck.key(setOf(own), setOf(own, test))) // a rotated key names its earlier one
        assertEquals(UpdateCheck.Key.UNKNOWN, UpdateCheck.key(emptySet(), setOf(own)))
        assertEquals(UpdateCheck.Key.UNKNOWN, UpdateCheck.key(setOf(test), emptySet()))
    }
}
