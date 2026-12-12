package io.github.patschgoo.anibox.library

import io.github.patschgoo.anibox.sync.Episode
import io.github.patschgoo.anibox.sync.LocalProgress
import io.github.patschgoo.anibox.sync.Show
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SurpriseTest {
    private fun s(title: String, lib: String = "Anime", eps: Int = 2) =
        Show(id = "$lib\\$title", library = lib, folder = title, title = title,
            episodes = (1..eps).map { Episode("$lib\\$title\\$it.mkv", "$it.mkv") })

    private val shows = listOf(s("A"), s("B"), s("C", "Movies", 1), s("Empty", eps = 0))

    @Test fun allLibrariesWhenNoneOrUnknown() {
        val known = listOf("Anime", "Movies")
        assertEquals(known, Surprise.cleanLibs(emptyList(), known))
        assertEquals(known, Surprise.cleanLibs(listOf("Nope"), known))
        assertEquals(listOf("Movies"), Surprise.cleanLibs(listOf("Movies"), known))
        assertEquals(listOf("Anime" to 3, "Movies" to 1), Surprise.libraries(shows))
    }

    @Test fun watchedShowsOnlyWhenAsked() {
        val done = mapOf("Anime\\A\\1.mkv" to LocalProgress(watched = true), "Anime\\A\\2.mkv" to LocalProgress(watched = true),
            "Anime\\B\\1.mkv" to LocalProgress(watched = true))
        assertEquals(listOf("B"), Surprise.candidates(shows, listOf("Anime"), false, done).map { it.title })
        assertEquals(listOf("A", "B"), Surprise.candidates(shows, listOf("Anime"), true, done).map { it.title })
        assertEquals(listOf("A", "B"), Surprise.candidates(shows, listOf("Anime"), false, emptyMap(), { !it.key.contains("C") }).map { it.title })
        assertEquals(listOf("B"), Surprise.candidates(shows, listOf("Anime"), true, emptyMap(), { it.key.startsWith("Anime\\B") }).map { it.title })
    }

    @Test fun rerollGoesRoundFirst() {
        val pool = (1..5).map { s("S$it") }
        val r = Random(3)
        val seen = mutableListOf<String>()
        repeat(5) { seen += Surprise.pick(pool, seen, r)!!.id }
        assertEquals(pool.map { it.id }.sorted(), seen.sorted())
        assertTrue(Surprise.pick(pool, seen, r)!!.id in seen)
        assertNull(Surprise.pick(emptyList(), emptyList()))
        assertEquals(listOf("Anime", "Movies"), Surprise.decode(Surprise.encode(listOf("Anime", "Movies"))))
        assertEquals(emptyList<String>(), Surprise.decode(""))
    }
}
