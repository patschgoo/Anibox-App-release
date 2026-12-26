package io.github.patschgoo.anibox.sync

/** 0.65.0 Share my files by library: which picked folder clashes with which library (pure, tested on the JVM). */
object ShareRules {
    /** A storage document id ("primary:Movies/x", "1A2B-3C4D:Anime") as a path under /storage, or null. */
    fun docPath(docId: String): String? {
        val vol = docId.substringBefore(':', "")
        if (vol.isEmpty()) return null
        val rest = docId.substringAfter(':').trim('/')
        val root = when {
            vol.equals("primary", ignoreCase = true) -> "/storage/emulated/0"
            Regex("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}").matches(vol) -> "/storage/" + vol.uppercase()
            else -> return null
        }
        return if (rest.isEmpty()) root else "$root/$rest"
    }

    /** [a] is [b] or inside it (paths, case ignored as on the drives). */
    fun inside(a: String, b: String): Boolean {
        val x = a.trimEnd('/').lowercase()
        val y = b.trimEnd('/').lowercase()
        return x == y || x.startsWith("$y/")
    }

    /** The name of the library ([libraries]: path to name) that [path] lies in or holds, or null. */
    fun overlap(path: String, libraries: List<Pair<String, String>>): String? =
        libraries.firstOrNull { (p, _) -> inside(path, p) || inside(p, path) }?.second
}
