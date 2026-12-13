package io.github.patschgoo.anibox.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.80.0: which old update files may go. */
class UpdateFilesTest {
    @Test
    fun cachedDownloadStaysOnlyWhileNewer() {
        assertTrue(UpdateFiles.keepCached("0.81.0", "0.80.0"))
        assertTrue(UpdateFiles.keepCached("0.80.0\n", "0.79.9"))
        assertFalse(UpdateFiles.keepCached("0.80.0", "0.80.0")) // just installed
        assertFalse(UpdateFiles.keepCached("0.79.0", "0.80.0"))
        assertFalse(UpdateFiles.keepCached(null, "0.80.0")) // from 0.79 and older: no version.txt
        assertFalse(UpdateFiles.keepCached("", "0.80.0"))
    }

    @Test
    fun onlyAniBoxAndCastAppNames() {
        for (n in listOf("AniBox.apk", "AniBox-0.79.0.apk", "AniBox-0.79.0 (1).apk", "CastApp.apk", "CastApp-wear-4.11.0.apk", "castapp-4.10.1.apk")) {
            assertTrue(n, UpdateFiles.nameLooksOurs(n))
        }
        for (n in listOf("Downloader.apk", "MyAniBox.apk", "AniBox-1.107.0-windows.zip", "AniBox.apk.part", "AniBox debug info.txt", "anibox.apk.exe")) {
            assertFalse(n, UpdateFiles.nameLooksOurs(n))
        }
    }

    @Test
    fun downloadedApkGoesOnlyWhenInstalledAtLeastAsNew() {
        assertTrue(UpdateFiles.removable("io.github.patschgoo.anibox", 110, 111))
        assertTrue(UpdateFiles.removable("io.github.patschgoo.castapp", 4110, 4110))
        assertFalse(UpdateFiles.removable("io.github.patschgoo.anibox", 112, 111)) // newer, not installed yet
        assertFalse(UpdateFiles.removable("io.github.patschgoo.castapp", 4110, null)) // not installed here
        assertFalse(UpdateFiles.removable("com.other.app", 1, 5)) // named AniBox.apk but another app
        assertFalse(UpdateFiles.removable(null, 1, 5)) // not an app at all
    }
}
