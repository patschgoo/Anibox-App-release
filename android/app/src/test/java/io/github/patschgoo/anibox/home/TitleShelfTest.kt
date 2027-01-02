package io.github.patschgoo.anibox.home

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

class TitleShelfTest {
    @Test fun `many askers at once share one read and one index`() = runBlocking {
        val reads = AtomicInteger()
        val shelf = TitleShelf { reads.incrementAndGet(); Thread.sleep(50); emptyMap() }
        assertFalse(shelf.loaded)
        val indexes = (1..8).map { async(Dispatchers.IO) { if (it % 2 == 0) { shelf.entries(); null } else shelf.withIndex().second } }.awaitAll().filterNotNull()
        assertEquals(1, reads.get())
        assertTrue(shelf.loaded)
        for (m in indexes) assertSame(indexes[0], m)
    }

    @Test fun `a read that failed is tried again`() = runBlocking {
        var n = 0
        val shelf = TitleShelf { if (n++ == 0) throw IOException("no lists") else emptyMap() }
        assertTrue(runCatching { shelf.entries() }.isFailure)
        assertEquals(0, shelf.entries().size)
    }
}
