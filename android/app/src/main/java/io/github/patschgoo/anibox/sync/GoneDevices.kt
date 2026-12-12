package io.github.patschgoo.anibox.sync

/**
 * 0.66.0 (user, 2026-12-06: "Make it greyed out with the option to hide them"): shows from a device that left the
 * link (or all other devices, once this one left) stay in the library greyed out; Hide takes a device's shows out of
 * the lists on this device, Show again brings them back. Nothing is deleted, library.json stays as it is.
 *
 * A device counts as gone when it was ever linked here ([known], lower-case names), isn't linked now ([members]) and
 * isn't this device ([own]: its names). Shares of a NAS or another computer that was never an AniBox device stay as they are.
 */
object GoneDevices {
    data class Result(val library: Library, val gone: List<Triple<String, Int, Boolean>>)

    fun apply(lib: Library, known: Set<String>, members: Set<String>, own: Set<String>, hidden: Set<String>): Result {
        val me = own.map { it.trim().lowercase() }.toSet()
        val gone = (known - members - me).filter { it.isNotEmpty() }.toSet()
        if (gone.isEmpty()) return Result(lib, emptyList())
        val marked = lib.copy(gone = gone)
        // a show belongs to a gone device when every episode with a source comes from it
        fun from(s: Show): String? {
            val src = s.episodes.map { marked.sourceOf(it) }.filter { it.isNotEmpty() }.toSet()
            return src.singleOrNull()?.takeIf { it in gone }
        }
        val counts = HashMap<String, Int>()
        val names = HashMap<String, String>()
        for (s in lib.shows) from(s)?.let { n -> counts[n] = (counts[n] ?: 0) + 1 }
        for (sh in lib.shares) names.putIfAbsent(sh.host.trim().lowercase(), sh.host.trim())
        for (h in lib.hosts) names[h.name.trim().lowercase()] = h.name.trim()
        val hide = hidden.intersect(gone)
        val shows = if (hide.isEmpty()) lib.shows else lib.shows.filter { from(it) !in hide }
        val list = counts.keys.sorted().map { n -> Triple(names[n] ?: n, counts[n] ?: 0, n in hide) }
        return Result(marked.copy(shows = shows), list)
    }
}
