package io.github.patschgoo.anibox.player

import io.github.patschgoo.anibox.lists.PlexMatch
import io.github.patschgoo.anibox.lists.PlexServer

/**
 * 0.72.0 (gap review G10; the Android plan's step 2, Q7 "Plex 720p by default on mobile data, changeable"): an
 * episode played through the signed-in Plex server as Plex's own smaller stream, for when the file itself can't be
 * reached (away from home, the share or the sharing device doesn't answer) or would cost the whole file on mobile
 * data. The episode is found in Plex by the last three parts of its path (library folder, show folder, file), like
 * the watched marks ([PlexMatch]). No Android here: the tests drive it with a fake server list.
 */
object PlexAway {
    /** Settings → Watching → Away from home: "720", "480" or "off". */
    const val DEFAULT = "720"
    val CHOICES = listOf("720", "480", "off")

    /** Lines and kbit/s for a choice (null: off). */
    fun quality(choice: String): Pair<Int, Int>? = when (choice) {
        "720" -> 720 to 3000
        "480" -> 480 to 1500
        else -> null
    }

    /** How long the list of Plex's files is kept before it's asked again. */
    const val INDEX_MS = 6 * 3600_000L

    /** A miss isn't asked again for this long (each ask reads every Plex section), nor right after a fresh read. */
    const val MISS_MS = 10 * 60_000L

    private class Index(val base: String, val at: Long, val byTail: Map<String, String>)
    @Volatile private var index: Index? = null
    /** Server + path tail -> when it last wasn't found. */
    private val misses = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Tail of the path -> Plex's ratingKey; a tail found twice is left out (it isn't sure which one it is). */
    fun byTail(files: List<PlexServer.PlexEpisode>): Map<String, String> {
        val out = HashMap<String, String>()
        val twice = HashSet<String>()
        for (f in files) {
            val t = PlexMatch.tail(f.file)
            if (t.isEmpty()) continue
            if (out.put(t, f.ratingKey) != null) twice += t
        }
        twice.forEach { out.remove(it) }
        return out
    }

    /** Plex's ratingKey for an episode at [path], asking [px] for its files when the kept list is old. Blocking. */
    fun ratingKey(px: PlexServer, path: String, now: Long = System.currentTimeMillis()): String? {
        val tail = PlexMatch.tail(path)
        if (tail.isEmpty()) return null
        val have = index?.takeIf { it.base == px.base && now - it.at < INDEX_MS }
        have?.byTail?.get(tail)?.let { return it }
        val missKey = px.base + "\n" + tail
        misses[missKey]?.let { if (now - it in 0 until MISS_MS) return null }
        // read less than 10 minutes ago: reading every section again wouldn't find it either
        if (have != null && now - have.at < MISS_MS) {
            misses[missKey] = now
            return null
        }
        // not in the kept list (or none yet): asked once more, new episodes may have come since
        val files = px.sections().filter { it.type == "show" || it.type == "movie" }
            .flatMap { s -> px.episodes(s, if (s.type == "movie") 1 else 4) }
        val fresh = Index(px.base, now, byTail(files))
        index = fresh
        val found = fresh.byTail[tail]
        if (found == null) {
            if (misses.size > 500) misses.clear()
            misses[missKey] = now
        } else {
            misses.remove(missKey)
        }
        return found
    }
}
