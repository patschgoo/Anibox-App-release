package io.github.patschgoo.anibox.debug

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class PlaceholdersTest {
    @Test fun theLogGetsTheSamePlaceholdersAsTheHeader() {
        val p = DebugReport.Placeholders()
        assertEquals("host1", p.host("TESTBOX"))
        assertEquals("share1", p.share("External USB drive-1a2b3c4d"))
        p.folder("Kaze no Tabi")
        val line = p.scrub("Opened \\\\testbox\\External USB drive-1a2b3c4d\\Anime/Kaze no Tabi/Kaze no Tabi 01.mkv at 192.168.7.20 (/storage/1A2B-3C4D)")
        assertEquals("Opened \\\\host1\\share1\\Anime/show1/show1 01.mkv at 192.168.x.x (/storage/XXXX-XXXX)", line)
        assertFalse(line.contains("testbox", ignoreCase = true))
    }

    @Test fun theAppsIdStaysWhenAHostNameIsPartOfIt() {
        // 0.62.1: a host named like part of the app's id turned "io.github.patschgoo" into "io.github.host2o"
        val p = DebugReport.Placeholders()
        p.host("PATSCHG")
        assertEquals("App: io.github.patschgoo.anibox.debug on host1", p.scrub("App: io.github.patschgoo.anibox.debug on patschg"))
    }
}
