package io.github.patschgoo.anibox.debug

import io.github.patschgoo.anibox.sync.FakeFolder
import io.github.patschgoo.anibox.sync.FileSyncFolder
import io.github.patschgoo.anibox.sync.SyncDeletes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.TimeZone

class DeviceReportsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val utc = TimeZone.getTimeZone("UTC")

    @Test fun nameFromTheJournalAndTheTime() {
        assertEquals("android-pixel-8-1a2b", DeviceReports.deviceName("android-pixel-8-1a2b.jsonl"))
        assertEquals("android-pixel-8-1a2b-20261201-093005.txt", DeviceReports.fileName("android-pixel-8-1a2b", 1_796_117_405_000L, utc))
    }

    @Test fun onlyThisDevicesOldestBeyondFiveAreRemoved() {
        val mine = (1..7).map { "android-a-1111-2026120$it-120000.txt" }
        val other = listOf("android-b-2222-20261101-120000.txt", "notes.txt")
        val gone = DeviceReports.toRemove(mine + other, "android-a-1111")
        assertEquals(listOf("android-a-1111-20261201-120000.txt", "android-a-1111-20261202-120000.txt"), gone)
        assertEquals(emptyList<String>(), DeviceReports.toRemove(other, "android-a-1111"))
    }

    @Test fun saveWritesIntoReportsAndKeepsFive() {
        val f = FakeFolder()
        f.put("reports/android-b-2222-20260101-000000.txt", "other device")
        for (day in 1..7) DeviceReports.save(f, "android-a-1111", "report $day".toByteArray(), 1_796_117_405_000L + day * 86_400_000L)
        val mine = f.listFiles("reports").filter { it.startsWith("android-a-1111-") }
        assertEquals(5, mine.size)
        assertTrue(f.files.containsKey("reports/android-b-2222-20260101-000000.txt"))
        assertTrue(f.writes.any { it.startsWith("replace reports/android-a-1111-") && it.contains("via reports/.android-a-1111-") })
    }

    @Test fun deleteOnlyRemovesPlainFilesInReports() {
        assertTrue(SyncDeletes.allowed("reports/android-a-1111-20261201-120000.txt"))
        for (bad in listOf("library.json", "progress/pc.jsonl", "reports/", "reports/../library.json", "reports/sub/x.txt",
                "reports/.hidden", "reports/..", "reports\\x.txt", "/reports/x.txt", "../reports/x.txt", "reports/a b.txt")) {
            assertFalse(bad, SyncDeletes.allowed(bad))
        }
        val base = tmp.newFolder("sync")
        File(base, "library.json").writeText("{}")
        File(base, "reports").mkdirs()
        File(base, "reports/android-a-1111-20261201-120000.txt").writeText("old")
        val f = FileSyncFolder(base)
        try {
            f.delete("library.json")
            throw AssertionError("a file outside reports/ was removed")
        } catch (_: IOException) {
        }
        assertTrue(File(base, "library.json").isFile)
        f.delete("reports/android-a-1111-20261201-120000.txt")
        assertFalse(File(base, "reports/android-a-1111-20261201-120000.txt").exists())
    }
}
