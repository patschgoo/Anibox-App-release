package io.github.patschgoo.anibox.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 0.42.0: a restored phone keeps its settings, but never this device's own ids and keys. */
class BackupRulesTest {
    private fun rules(name: String): String =
        listOf("src/main/res/xml/$name", "app/src/main/res/xml/$name", "android/app/src/main/res/xml/$name")
            .map { File(it) }.first { it.exists() }.readText()

    @Test fun ownKeysStayOutSettingsComeBack() {
        for ((name, sections) in listOf("backup_rules.xml" to 1, "data_extraction_rules.xml" to 2)) {
            val text = rules(name)
            for (own in listOf("identity.xml", "link.xml", "link-members.json", "signin.json", "device.json"))
                assertEquals("$own in $name", sections, Regex("path=\"${Regex.escape(own)}\"").findAll(text).count())
            assertFalse(name, text.contains("path=\"settings.xml\""))
        }
        assertTrue(AppSettings.IDENTITY_KEYS.containsAll(listOf("nearby_id", "share_key")))
    }
}
