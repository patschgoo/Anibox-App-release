package io.github.patschgoo.anibox.home

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 0.90.1: the anime lists (about 30,000 entries) and their search index, each made once and shared. A show page asks
 * for them from four places at the same moment; each of those read the lists and built its own index, so a TV box had
 * up to six being built on all its cores, its memory full and the screen standing still for more than 5 seconds.
 * Most callers only look up one entry: the index is only built for [withIndex] (search and matching).
 */
class TitleShelf(private val read: () -> Map<String, TitleEntry>) {
    private val lock = Mutex()
    @Volatile private var map: Map<String, TitleEntry>? = null
    @Volatile private var both: Pair<Map<String, TitleEntry>, Matcher>? = null

    val loaded: Boolean get() = map != null

    suspend fun entries(): Map<String, TitleEntry> = map ?: lock.withLock { readOnce() }

    suspend fun withIndex(): Pair<Map<String, TitleEntry>, Matcher> = both ?: lock.withLock {
        both ?: readOnce().let { it to Matcher(it) }.also { both = it }
    }

    private fun readOnce() = map ?: read().also { map = it }
}
