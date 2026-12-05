package io.github.patschgoo.anibox.home

/*
 * A show's extras (PC 1.66, app/anibox/extras.py): openings and endings without credits, trailers and PVs, bonus
 * videos. The same rules as on the PC, with the shared cases in app/tests/shared/extras.json, so the Shield's own
 * reading files the same videos as extras. A video is an extra when it sits in an extras folder inside the show
 * folder, or its own name says so (NCOP1, NCED, "Creditless Opening", PV2, CM, Trailer, Menu, Plex's "-trailer" …)
 * and nothing else in the name is an episode number. Samples are left out. Pure Kotlin, tested on the JVM.
 */
object Extras {
    val KINDS = listOf("op", "ed", "trailer", "bonus")

    /** Extras folders (lower case) -> kind; "" = the file name decides, else bonus. */
    val FOLDER_KINDS: Map<String, String> = mapOf(
        "ncop" to "op", "ncops" to "op", "creditless openings" to "op", "openings" to "op",
        "nced" to "ed", "nceds" to "ed", "creditless endings" to "ed", "endings" to "ed",
        "nc" to "", "creditless" to "", "nc op ed" to "", "ncop & nced" to "", "ncop+nced" to "",
        "trailers" to "trailer", "trailer" to "trailer", "pv" to "trailer", "pvs" to "trailer", "cm" to "trailer",
        "cms" to "trailer", "promos" to "trailer", "teasers" to "trailer",
        "featurettes" to "bonus", "behind the scenes" to "bonus", "deleted scenes" to "bonus", "interviews" to "bonus",
        "scenes" to "bonus", "shorts" to "bonus", "other" to "bonus", "others" to "bonus", "bonus" to "bonus",
        "extras" to "bonus", "extra" to "bonus", "menu" to "bonus", "menus" to "bonus",
    )
    val SAMPLE_FOLDERS = setOf("sample", "samples")
    private val PLEX_SUFFIXES = listOf("behindthescenes", "deleted", "featurette", "interview", "scene", "short", "trailer", "other")

    // 0.44.1: every closing "]" and "}" escaped: Android's regex engine (ICU) refuses a bare one, so this line stopped
    // the class from loading on the Shield and every library scan there failed (Settings showed only the class name)
    private val tags = Regex("\\[[^\\]]*\\]|\\{[^}]*\\}|\\([^)]*\\)")
    private const val NUM = "(?:\\s*[-_#]?\\s*(\\d{1,2})(?:v\\d)?)?"
    private val CREDITLESS = "(?:creditless|clean|non[\\s_.-]?credit(?:ed)?|textless)"
    private val op = Regex("(?<![a-z0-9])(?:nc[\\s_.-]?op|$CREDITLESS[\\s_.-]*op(?:ening)?)$NUM(?![a-z0-9])", RegexOption.IGNORE_CASE)
    private val ed = Regex("(?<![a-z0-9])(?:nc[\\s_.-]?ed|$CREDITLESS[\\s_.-]*(?:ed|ending))$NUM(?![a-z0-9])", RegexOption.IGNORE_CASE)
    private val trailer = Regex("(?<![a-z0-9])(?:pv|cm|trailer|teaser|promo)$NUM(?![a-z0-9])", RegexOption.IGNORE_CASE)
    private val menu = Regex("(?<![a-z0-9])menu$NUM(?![a-z0-9])", RegexOption.IGNORE_CASE)
    /** Inside an "NC" folder (or for the label of a video in an "NCOP" folder) a plain "OP2", "Opening", "ED" is enough. */
    private val plain = Regex("(op|opening|ed|ending)?\\s*[-_#]?\\s*(\\d{1,2})?(?:v\\d)?", RegexOption.IGNORE_CASE)
    /** "Season 2 Trailer": the rest isn't an episode number. */
    private val seasonOnly = Regex("(?:season|staffel|s)\\s*\\d{1,2}", RegexOption.IGNORE_CASE)
    private val plexSuffix = Regex("-(${PLEX_SUFFIXES.joinToString("|")})$", RegexOption.IGNORE_CASE)

    private fun splitExt(name: String): String = if (name.lastIndexOf('.') > 0) name.substringBeforeLast('.') else name

    private fun stem(name: String, show: String): String {
        var s = splitExt(name)
        if (show.isNotEmpty() && s.lowercase().startsWith(show.lowercase()) && s.length > show.length) s = s.substring(show.length)
        return tags.replace(s, " ").trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
    }

    data class Hit(val kind: String, val number: Int?, val rest: String)

    /** What the file name says, or null when it doesn't name an extra. */
    fun byName(name: String, show: String = ""): Hit? {
        val raw = splitExt(name)
        plexSuffix.find(raw)?.let { m ->
            val kind = if (m.groupValues[1].lowercase() == "trailer") "trailer" else "bonus"
            return Hit(kind, null, stem(raw.substring(0, m.range.first) + ".x", show))
        }
        val s = stem(name, show)
        for ((kind, rx) in listOf("op" to op, "ed" to ed, "trailer" to trailer, "bonus" to menu)) {
            val m = rx.find(s) ?: continue
            val rest = (s.substring(0, m.range.first) + " " + s.substring(m.range.last + 1)).trim(' ', '-', '_', '.')
            if (rest.isNotEmpty() && !seasonOnly.matches(rest) && Folders.episodeNumber("$rest.mkv") != null) return null // "Show - 05 - The Teaser"
            return Hit(kind, m.groupValues[1].takeIf { it.isNotEmpty() }?.toInt(), rest)
        }
        return null
    }

    /** "op", "ed", "trailer", "bonus", "sample" (left out) or null (an episode). [inside]: folders between the show and the file. */
    fun classify(inside: List<String>, name: String, show: String = ""): String? {
        val folded = inside.map { it.trim().lowercase() }
        if (folded.any { it in SAMPLE_FOLDERS }) return "sample"
        val hit = byName(name, show)
        for (f in folded) {
            val k = FOLDER_KINDS[f] ?: continue
            if (hit == null && k.isEmpty()) { // "NC": a plain "Opening 2" / "ED" says which
                val w = plain.matchEntire(stem(name, show))?.groupValues?.get(1).orEmpty().lowercase()
                if (w.isNotEmpty()) return if (w == "op" || w == "opening") "op" else "ed"
            }
            return hit?.kind ?: k.ifEmpty { "bonus" }
        }
        return hit?.kind
    }

    fun isExtrasFolder(name: String): Boolean = name.trim().lowercase().let { it in FOLDER_KINDS || it in SAMPLE_FOLDERS }

    /** A short name: "Opening 2", "Ending", or the cleaned file name ("Season 2 PV"). English, like the PC's. */
    fun label(kind: String, name: String, show: String = ""): String {
        val hit = byName(name, show)
        if (hit != null && (hit.kind == "op" || hit.kind == "ed")) {
            val word = if (hit.kind == "op") "Opening" else "Ending"
            return if (hit.number != null) "$word ${hit.number}" else word
        }
        var s = stem(name, show)
        if ((kind == "op" || kind == "ed") && s.isNotEmpty()) {
            plain.matchEntire(s)?.let { m -> // "01.mkv" in an NCOP folder, "Opening.mkv" in an NC folder
                val word = if (kind == "op") "Opening" else "Ending"
                return m.groupValues[2].takeIf { it.isNotEmpty() }?.let { "$word ${it.toInt()}" } ?: word
            }
        }
        plexSuffix.find(s)?.let { s = s.substring(0, it.range.first) }
        s = s.trim(' ', '-', '_', '.')
        return s.ifEmpty { mapOf("trailer" to "Trailer", "bonus" to "Extra", "op" to "Opening", "ed" to "Ending")[kind] ?: "Extra" }
    }
}
