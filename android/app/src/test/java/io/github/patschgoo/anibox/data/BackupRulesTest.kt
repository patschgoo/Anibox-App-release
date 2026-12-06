package io.github.patschgoo.anibox.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 0.53.0 (clean uninstall): AniBox takes part in no backup or device transfer. allowBackup is off and every domain is
 * left out whole (until 0.52.1 the settings came back and a restored phone skipped the setup, 0.42.0).
 */
class BackupRulesTest {
    private fun file(rel: String): String =
        listOf("src/main/$rel", "app/src/main/$rel", "android/app/src/main/$rel")
            .map { File(it) }.first { it.exists() }.readText()

    @Test fun nothingIsBackedUp() {
        for ((name, sections) in listOf("backup_rules.xml" to 1, "data_extraction_rules.xml" to 2)) {
            val text = file("res/xml/$name")
            for (domain in listOf("root", "file", "database", "sharedpref", "external"))
                assertEquals("$domain in $name", sections, Regex("<exclude domain=\"$domain\" path=\"\\.\" />").findAll(text).count())
            assertTrue(name, !text.contains("<include"))
        }
        assertTrue(file("AndroidManifest.xml").contains("android:allowBackup=\"false\""))
        assertTrue(AppSettings.IDENTITY_KEYS.containsAll(listOf("nearby_id", "share_key")))
    }
}
