package io.github.patschgoo.anibox.debug

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Check my setup": when a line is a note or a problem, and the report. Made-up names and addresses only. */
class SetupRulesTest {
    @Test fun anOldLibraryFileIsANote() {
        val now = 1_800_000_000.0
        assertEquals(CheckState.OK, SetupRules.libraryAge(now, now - 3 * 86400))
        assertEquals(CheckState.NOTE, SetupRules.libraryAge(now, now - 15 * 86400))
        assertEquals(CheckState.NOTE, SetupRules.libraryAge(now, 0.0)) // an old PC version didn't say when
    }

    @Test fun littleSpaceIsANoteAlmostNoneAProblem() {
        assertEquals(CheckState.OK, SetupRules.space(20L shl 30))
        assertEquals(CheckState.NOTE, SetupRules.space(600L shl 20))
        assertEquals(CheckState.PROBLEM, SetupRules.space(50L shl 20))
    }

    @Test fun theKindOfAddress() {
        assertEquals("home", SetupRules.via("192.168.0.20"))
        assertEquals("home", SetupRules.via("10.1.2.3"))
        assertEquals("tailscale", SetupRules.via("100.101.102.103"))
        assertEquals("other", SetupRules.via("203.0.113.5"))
        assertEquals("other", SetupRules.via("MEDIABOX"))
    }

    @Test fun theReportPutsProblemsFirstAndReplacesNames() {
        val lines = listOf(
            Triple(CheckState.OK, "Free space", "12 GB free."),
            Triple(CheckState.NOTE, "AniBox version", "0.22.0. Version 0.23.0 is out: see About, below."),
            Triple(CheckState.PROBLEM, "Share Films on MEDIABOX", "192.168.0.20 doesn't answer on this Wi-Fi."),
        )
        val scrub = { s: String -> s.replace("MEDIABOX", "host1").replace("Films", "share1").replace("192.168.0.20", "192.168.x.x") }
        val text = SetupRules.text(listOf("AniBox for Android: setup check", "Sync host: MEDIABOX"), lines, scrub)
        val rows = text.lines()
        assertEquals("Sync host: host1", rows[1])
        assertEquals("Result: 1 problem(s), 1 note(s) in 3 checks", rows[2])
        assertEquals("[PROBLEM] Share share1 on host1: 192.168.x.x doesn't answer on this Wi-Fi.", rows[4])
        assertTrue(rows[5].startsWith("[note] AniBox version"))
        assertEquals("[ok] Free space: 12 GB free.", rows[6])
        assertFalse(text.contains("MEDIABOX"))
        assertFalse(text.contains("192.168.0.20"))
        assertEquals(CheckState.PROBLEM, SetupRules.worst(lines.map { it.first }))
        assertEquals(CheckState.OK, SetupRules.worst(emptyList()))
        assertTrue(SetupRules.text(emptyList(), lines.take(1), { it }).startsWith("Result: everything fine in 1 checks"))
    }
}
