package io.github.patschgoo.anibox.library

/**
 * 0.69.0 (map I62): the Mediathek's last choice (idea C) and the shows taken out of Continue watching (idea D),
 * as plain strings for the app's settings. Pure, so the unit tests read and write them.
 */
data class LibraryChoice(
    val kind: Kind? = null,
    val atype: String = "",
    val library: String = "",
    val sort: Sort = Sort.TITLE,
    val state: WatchState = WatchState.ALL,
    val device: String = "",
) {
    fun encode(): String = listOf(kind?.name.orEmpty(), atype, library, sort.name, state.name, device)
        .joinToString("\u001f") { it.replace("\u001f", " ") }

    companion object {
        fun decode(text: String): LibraryChoice {
            if (text.isBlank()) return LibraryChoice()
            val p = text.split("\u001f")
            fun at(i: Int) = p.getOrNull(i).orEmpty()
            return LibraryChoice(
                kind = Kind.entries.firstOrNull { it.name == at(0) },
                atype = at(1),
                library = at(2),
                sort = Sort.entries.firstOrNull { it.name == at(3) } ?: Sort.TITLE,
                state = WatchState.entries.firstOrNull { it.name == at(4) } ?: WatchState.ALL,
                device = at(5),
            )
        }
    }
}

object ContinueHidden {
    /** "id=seconds,id=seconds" → map; broken parts are left out. */
    fun decode(text: String): Map<String, Double> = text.split(',').mapNotNull { part ->
        val i = part.lastIndexOf('=')
        if (i <= 0) null else part.substring(i + 1).toDoubleOrNull()?.let { part.substring(0, i) to it }
    }.toMap()

    /** Show ids never hold ',' in practice; any that do are left out rather than breaking the list. Keeps the newest 200. */
    fun encode(map: Map<String, Double>): String = map.entries.filter { ',' !in it.key && '=' !in it.key }
        .sortedByDescending { it.value }.take(200).joinToString(",") { "${it.key}=${it.value}" }

    /** Taken out at [now]; old entries whose show was played since are dropped. */
    fun hide(map: Map<String, Double>, id: String, now: Double): Map<String, Double> = map + (id to now)
}
