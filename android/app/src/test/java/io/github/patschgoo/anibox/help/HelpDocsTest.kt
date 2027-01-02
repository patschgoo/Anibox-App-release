package io.github.patschgoo.anibox.help

import io.github.patschgoo.anibox.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The help files: both languages complete and alike, every screen and tab covered, news for this version. */
class HelpDocsTest {
    private fun read(lang: String): Help {
        val f = listOf("src/main/assets/help/$lang.md", "app/src/main/assets/help/$lang.md").map(::File).first { it.exists() }
        return Help.parse(f.readText())
    }

    private val en = read("en")
    private val de = read("de")

    @Test fun parsesTheFormat() {
        val h = Help.parse(
            """
            # a comment
            # group start | Start here
            ## one | First
            group: start
            screens: home, settings
            only: tv
            words: begin
            > Short.
            1. Open **Settings**. -> settings
            2. [phone] Only here.
            2. [tv] Only there.
            - [tv] A note.
            see: two
            ## news:1.0 | New
            - Help -> one
            """.trimIndent()
        )
        val t = h.topic("one")!!
        assertEquals("First", t.title)
        assertEquals(listOf("home", "settings"), t.screens)
        assertEquals("settings", t.steps[0].goto)
        assertEquals("Open **Settings**.", t.steps[0].text)
        assertEquals("phone", t.steps[1].device)
        assertNull(h.forDevice(false).topic("one"))
        val tv = h.forDevice(true).topic("one")!!
        assertEquals(listOf("Open **Settings**.", "Only there."), tv.steps.map { it.text })
        assertEquals(1, tv.notes.size)
        assertEquals("one", h.newsFor("1.0")!!.items[0].goto)
        assertEquals(listOf("one"), h.search("begin").map { it.id })
    }

    @Test fun bothLanguagesHaveTheSameTopics() {
        assertEquals(en.groups.map { it.id }, de.groups.map { it.id })
        assertEquals(en.topics.map { it.id }, de.topics.map { it.id })
        for (t in en.topics) {
            val d = de.topic(t.id)!!
            assertEquals(t.id, t.group, d.group)
            assertEquals(t.id, t.screens, d.screens)
            assertEquals(t.id, t.only, d.only)
            assertEquals(t.id, t.see, d.see)
            assertEquals(t.id, t.steps.map { it.device to it.goto }, d.steps.map { it.device to it.goto })
            assertEquals(t.id, t.notes.map { it.device to it.goto }, d.notes.map { it.device to it.goto })
            assertEquals(t.id, t.parts.map { p -> p.steps.size to p.notes.size }, d.parts.map { p -> p.steps.size to p.notes.size })
            assertEquals(t.id, t.lines.map { it.device to it.goto }, d.lines.map { it.device to it.goto })
        }
        assertEquals(en.news.map { it.version }, de.news.map { it.version })
    }

    @Test fun everythingPointsSomewhereReal() {
        for (h in listOf(en, de)) {
            val ids = h.topics.map { it.id }.toSet()
            assertEquals("topic ids repeat", ids.size, h.topics.size)
            for (t in h.topics) {
                assertTrue("${t.id}: group ${t.group}", h.groups.any { it.id == t.group })
                assertTrue("${t.id}: no summary", t.summary.isNotEmpty())
                assertTrue("${t.id}: nothing to read", t.steps.isNotEmpty() || t.notes.isNotEmpty())
                assertTrue("${t.id}: only ${t.only}", t.only == null || t.only in listOf("tv", "phone"))
                t.screens.forEach { assertTrue("${t.id}: screen $it", it in Help.SCREENS) }
                t.see.forEach { assertTrue("${t.id}: see $it", it in ids) }
                t.lines.forEach { l -> l.goto?.let { assertTrue("${t.id}: -> $it", it in Help.TABS) } }
                assertTrue("${t.id}: unclosed **", t.lines.all { it.text.split("**").size % 2 == 1 })
            }
            h.news.flatMap { it.items }.forEach { l -> l.goto?.let { assertTrue("news -> $it", it in ids) } }
        }
    }

    @Test fun everyScreenHasHelpOnBothDevices() {
        for (tv in listOf(true, false)) for (h in listOf(en, de)) {
            val d = h.forDevice(tv)
            for (s in Help.SCREENS) assertNotNull("tv=$tv: no topic for $s", d.forScreen(s))
            for (g in d.groups) assertTrue("tv=$tv: group ${g.id} empty", d.topics.any { it.group == g.id } || g.id == "shield")
            for (t in d.topics) assertTrue("tv=$tv: ${t.id} has no step for this device", t.steps.isNotEmpty() || t.notes.isNotEmpty())
        }
    }

    @Test fun partsHaveTheirOwnSteps() { // 0.88.0: "Watch away from home": AniBox Link first, Tailscale after it
        for (h in listOf(en, de)) {
            val t = h.topic("away")!!
            assertTrue((t.steps + t.notes).none { "Tailscale" in it.text })
            assertEquals(1, t.parts.size)
            assertTrue("Tailscale" in t.parts[0].title)
            assertEquals(4, t.parts[0].steps.size)
            assertTrue("away" in h.search("subnet").map { it.id })
        }
    }

    /** Every line of the files is one the app reads (a plain sentence would silently be missing on the page). */
    @Test fun noLineIsLost() {
        for (lang in listOf("en", "de")) {
            val f = listOf("src/main/assets/help/$lang.md", "app/src/main/assets/help/$lang.md").map(::File).first { it.exists() }
            val known = Regex("^(#.*|- .*|> .*|\\d+\\.\\s.*|(group|screens|only|words|see):.*|)$")
            assertEquals(emptyList<String>(), f.readLines().filter { !known.matches(it.trimEnd()) })
        }
    }

    @Test fun thisVersionHasNews() {
        assertNotNull("add ## news:${BuildConfig.VERSION_NAME} to both help files", en.newsFor(BuildConfig.VERSION_NAME))
        assertNotNull(de.newsFor(BuildConfig.VERSION_NAME))
    }
}
