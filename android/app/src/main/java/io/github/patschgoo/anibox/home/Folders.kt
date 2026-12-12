package io.github.patschgoo.anibox.home

/*
 * How AniBox reads folder and file names, the same rules as on the PC (library-check/anibox_check/folders.py,
 * app/anibox/library.py and libsetup.py), so a show found on the Shield gets the same id, the same episode keys
 * and the same numbers as on the PC. Pure Kotlin: no Android, tested on the JVM.
 */
object Folders {
    val VIDEO_EXTENSIONS = setOf(
        "mkv", "mp4", "avi", "ts", "m4v", "divx", "mov", "wmv", "webm", "mpg", "mpeg", "ogm", "ogv", "m2ts",
        // 0.63.2: phone camera and older phone videos
        "3gp", "3g2", "mts", "flv",
    )

    /** Folders a drive or Android makes by itself: never offered as libraries. */
    val SYSTEM_DIRS = setOf(
        "\$recycle.bin", "system volume information", "lost.dir", "found.000", "recycler", "recycled",
        ".trash", ".trashes", ".thumbnails", ".anibox-part", "@eadir", "#recycle", "anibox sync",
    )
    /** Also skipped when looking for the folder that holds the libraries (a lone NVIDIA_SHIELD is gone into). */
    val SKIP_WHEN_DESCENDING = SYSTEM_DIRS + setOf(
        "android", "dcim", "download", "movies", "music", "pictures", "podcasts", "notifications", "alarms", "ringtones",
    )

    private val seasonDir = Regex("^(season|staffel|series|s)\\s*\\d{1,3}$|^specials?$", RegexOption.IGNORE_CASE)
    private val namedSeason = Regex("^(.+?)[\\s._\\-]*\\b(?:season|staffel|series|s)[\\s._\\-]*(\\d{1,3})$", RegexOption.IGNORE_CASE)

    fun isSystem(name: String): Boolean {
        val n = name.lowercase()
        return n in SYSTEM_DIRS || n.startsWith("$") || (n.startsWith(".") && n != "." && n != "..")
    }

    fun isVideo(name: String): Boolean = name.lastIndexOf('.') > 0 && name.substringAfterLast('.').lowercase() in VIDEO_EXTENSIONS

    private fun plain(text: String): String = text.lowercase().replace(Regex("[^0-9a-z]+"), "")

    /** Is the folder [name] (inside [parent]) a season of the show [parent]? ("Season 01", "Specials", "<Show> - Season 2"). */
    fun isSeasonDir(name: String, parent: String = ""): Boolean {
        val n = name.trim()
        if (seasonDir.matches(n)) return true
        val m = namedSeason.matchEntire(n) ?: return false
        val show = plain(m.groupValues[1])
        return parent.isNotEmpty() && show.isNotEmpty() && show == plain(parent)
    }

    /** The season of a season folder: its number at the end; "Specials" = 0. */
    fun seasonNumber(name: String): Int = Regex("(\\d{1,3})\\s*$").find(name.trim())?.groupValues?.get(1)?.toInt() ?: 0

    // -- episode numbers ---------------------------------------------------------------------------------------

    private val tags = Regex("\\[[^\\]]*\\]|\\{[^}]*\\}|\\((?:19|20)\\d\\d\\)")
    private val sxxeyy = uRegex("\\bS(\\d{1,3})\\s?E(\\d{1,4})\\b", RegexOption.IGNORE_CASE)
    private val dashNum = uRegex("(?:^|\\s)-\\s*(\\d{1,4})(?:v\\d)?\\b") // "^": after the folder name was cut off
    // "Show - 06.5.mkv": a recap/half episode, not a regular number (review LOGIC-001; folders._HALF_RE)
    private val halfNum = uRegex("(?:^|\\s)-\\s*(\\d{1,4})\\.([1-9])(?:v\\d)?(?=$|\\s)|(?:^|\\s)(\\d{1,4})\\.([1-9])(?:v\\d)?$")
    private val leading = Regex("^(\\d{1,4})(?:v\\d)?(?:\\s|$|\\.|_|-)")
    private val eNum = uRegex("(?:^|[\\s_.\\-])(?:E|EP|Ep|Episode|Folge)\\s?\\.?(\\d{1,4})\\b", RegexOption.IGNORE_CASE)
    private val trailing = uRegex("(?:^|[\\s_.\\-])(\\d{1,4})(?:v\\d)?$")
    private val anyNum = Regex("(?<![\\dx])(\\d{2,4})(?![\\dp])")
    private val langSuffix = Regex("(\\.[A-Za-z]{2,12})+$")
    private val noise = uRegex("\\b\\d{3,4}p\\b|\\b[xh]\\.?26[45]\\b|\\bHEVC\\b|\\b10.?bit\\b|\\bv\\d\\b", RegexOption.IGNORE_CASE)
    private val audioNoise = uRegex("\\b(?:AAC|E?AC-?3|DDP?|DD\\+|DTS(?:-HD)?|FLAC|Opus|TrueHD|Atmos)\\s?\\d\\.\\d\\b", RegexOption.IGNORE_CASE) // "AAC 5.1" isn't half episode 5.1

    /** (season, episode) from a file name, or null. Like folders.episode_number on the PC. */
    private fun cleanStem(fileName: String, title: String): String {
        var stem = if (fileName.lastIndexOf('.') > 0) fileName.substringBeforeLast('.') else fileName
        if (title.isNotEmpty() && stem.lowercase().startsWith(title.lowercase()) && stem.length > title.length) stem = stem.substring(title.length)
        stem = langSuffix.replace(stem, "")
        stem = tags.replace(stem, " ")
        stem = noise.replace(stem, " ")
        stem = audioNoise.replace(stem, " ")
        return stem.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
    }

    /** (6, 5) for "Show - 06.5.mkv": a half episode, no regular number, shown as "Episode 6.5" after episode 6. */
    fun halfEpisode(fileName: String, title: String = ""): Pair<Int, Int>? {
        val m = halfNum.find(cleanStem(fileName, title)) ?: return null
        val g = m.groupValues
        return if (g[1].isNotEmpty()) g[1].toInt() to g[2].toInt() else g[3].toInt() to g[4].toInt()
    }

    fun episodeNumber(fileName: String, title: String = ""): Pair<Int, Int>? {
        val stem = cleanStem(fileName, title)
        if (halfNum.containsMatchIn(stem)) return null
        sxxeyy.find(stem)?.let { return it.groupValues[1].toInt() to it.groupValues[2].toInt() }
        for (rx in listOf(dashNum, leading, eNum, trailing)) {
            rx.find(stem)?.let { return 1 to it.groupValues[1].toInt() }
        }
        anyNum.find(stem)?.let { m ->
            val n = m.groupValues[1].toInt()
            if (n !in 1900..2099) return 1 to n
        }
        return null
    }

    /** Distinct episodes in a show folder ([files]: names inside the show, "Season 02\\name.mkv" in season folders). */
    fun folderEpisodes(files: List<String>, title: String = ""): Set<Pair<Int, Int>> {
        var numbers: List<Pair<Int, Int>?> = files.map { f ->
            val folder = f.substringBeforeLast('\\', "")
            val name = f.substringAfterLast('\\')
            var ep = episodeNumber(name, title)
            if (ep != null && folder.isNotEmpty() && ep.first == 1) ep = seasonNumber(folder) to ep.second
            ep
        }
        val found = numbers.filterNotNull().toSet()
        if (found.size == 1 && files.size >= 3) numbers = List(files.size) { null }
        val episodes = HashSet<Pair<Int, Int>>()
        var unnumbered = 0
        for (ep in numbers) if (ep == null) unnumbered++ else episodes += ep
        if (episodes.isEmpty() && unnumbered > 0) return (1..unnumbered).map { 1 to it }.toSet()
        val top = episodes.maxOfOrNull { it.second } ?: 0
        for (i in 0 until unnumbered) episodes += 1 to (top + 1 + i)
        return episodes
    }

    fun episodeLabel(file: String, number: Pair<Int, Int>?, inSeasonFolder: Boolean, half: Pair<Int, Int>? = null): String {
        if (number == null && half != null) return "Episode ${half.first}.${half.second}"
        if (number == null) return file.substringAfterLast('\\').let { n -> if (n.lastIndexOf('.') > 0) n.substringBeforeLast('.') else n }
        val (season, ep) = number
        return when {
            season == 0 -> "Special $ep"
            inSeasonFolder -> "Season $season · Episode $ep"
            else -> "Episode $ep"
        }
    }

    /** Python's natural_key: digit runs by value, the rest without case. */
    val naturalOrder: Comparator<String> = Comparator { a, b ->
        val pa = naturalParts(a)
        val pb = naturalParts(b)
        for (i in 0 until minOf(pa.size, pb.size)) {
            val x = pa[i]
            val y = pb[i]
            val c = when {
                x is Long && y is Long -> x.compareTo(y)
                x is String && y is String -> x.compareTo(y)
                // Python would refuse to compare a number with text; that can't happen for the same position
                else -> x.toString().compareTo(y.toString())
            }
            if (c != 0) return@Comparator c
        }
        pa.size.compareTo(pb.size)
    }

    private fun naturalParts(text: String): List<Any> {
        val out = ArrayList<Any>()
        var last = 0
        for (m in Regex("\\d+").findAll(text)) {
            out += text.substring(last, m.range.first).lowercase()
            out += m.value.toBigInteger().min(Long.MAX_VALUE.toBigInteger()).toLong()
            last = m.range.last + 1
        }
        out += text.substring(last).lowercase()
        return out
    }

    // -- grouping files into shows ---------------------------------------------------------------------------

    /** A video below a library folder: [rel] its path parts below the library ("Show", "Season 01", "file.mkv"). */
    data class Found(val rel: List<String>, val modified: Long = 0)

    /** (show folder, file inside the show with backslashes) for an episode below a picked library; null for extras. Like libsetup.show_of. */
    fun showOf(rel: List<String>, library: String, mode: String = "folders"): Pair<String, String>? =
        placeOf(rel, library, mode)?.takeIf { it.third.isEmpty() }?.let { it.first to it.second }

    /** (show folder, file inside the show, kind): kind "" for an episode, "op"/"ed"/"trailer"/"bonus" for an extra
     *  ([Extras]); null for samples and an extras folder right inside the library. Like libsetup.show_of(keep_extras). */
    fun placeOf(rel: List<String>, library: String, mode: String = "folders"): Triple<String, String, String>? {
        if (rel.isEmpty()) return null
        val name = rel.last()
        var folders = rel.dropLast(1)
        if (folders.isEmpty()) {
            val stem = (if (name.lastIndexOf('.') > 0) name.substringBeforeLast('.') else name).trim().ifEmpty { name }
            return Triple(stem, name, "")
        }
        val show: String
        val file: String
        val kind: String?
        if (mode == "all") {
            // an extras folder among the last two folders is cut off: the show is the folder above it
            val cut = (folders.size - 1 downTo maxOf(folders.size - 2, 0)).firstOrNull { Extras.isExtrasFolder(folders[it]) }
            var extraInside = emptyList<String>()
            if (cut != null) {
                extraInside = folders.drop(cut)
                folders = folders.take(cut)
                if (folders.isEmpty()) return null
            }
            var season = ""
            while (folders.size >= 2 && isSeasonDir(folders.last(), folders[folders.size - 2])) {
                if (season.isEmpty()) season = folders.last().trim()
                folders = folders.dropLast(1)
            }
            if (folders.size == 1 && isSeasonDir(folders[0], library)) {
                show = library
                file = rel.joinToString("\\")
            } else {
                show = folders.last()
                file = ((if (season.isNotEmpty()) listOf(season) else emptyList()) + extraInside + name).joinToString("\\")
            }
            kind = Extras.classify(extraInside, name, show)
        } else {
            if (Extras.isExtrasFolder(folders[0])) return null // an extras folder right inside the library belongs to no show
            show = folders[0]
            file = rel.drop(1).joinToString("\\")
            kind = Extras.classify(folders.drop(1), name, show)
        }
        if (kind == "sample") return null
        return Triple(show, file, kind ?: "")
    }

    /** Is the first folder of [file] (inside the show) a season folder? */
    fun seasonFolder(file: String, show: String): Boolean {
        val sub = if ('\\' in file) file.substringBefore('\\') else ""
        return sub.isNotEmpty() && isSeasonDir(sub, show)
    }

    data class FoundEpisode(val key: String, val file: String, val season: Int?, val number: Int?, val label: String, val modified: Long)
    data class FoundExtra(val key: String, val file: String, val kind: String, val label: String)
    data class FoundShow(val library: String, val folder: String, val episodes: List<FoundEpisode>, val counted: Int,
                         val extras: List<FoundExtra> = emptyList()) {
        val id: String get() = "$library\\$folder"
    }

    /** The shows of one library: like library.py's scan (episode keys `<library>\<show>\<file>`). */
    fun shows(library: String, files: List<Found>, mode: String = "folders"): List<FoundShow> {
        val grouped = LinkedHashMap<String, MutableList<Pair<String, Long>>>()
        val extras = HashMap<String, MutableList<FoundExtra>>()
        for (f in files) {
            if (!isVideo(f.rel.lastOrNull() ?: "")) continue
            val (show, file, kind) = placeOf(f.rel, library, mode) ?: continue
            if (kind.isNotEmpty()) {
                extras.getOrPut(show) { ArrayList() } += FoundExtra("$library\\$show\\$file", file, kind, Extras.label(kind, file.substringAfterLast('\\'), show))
                continue
            }
            grouped.getOrPut(show) { ArrayList() } += file to f.modified
        }
        return grouped.map { (folder, items) ->
            val counted = folderEpisodes(items.map { it.first }, folder).size
            val halves = HashMap<String, Pair<Int, Double>>()
            val episodes = items.map { (file, modified) ->
                val sub = file.substringBeforeLast('\\', "")
                val fname = file.substringAfterLast('\\')
                var number = episodeNumber(fname, folder)
                if (number != null && sub.isNotEmpty() && seasonFolder(file, folder) && number.first == 1) {
                    number = seasonNumber(sub) to number.second
                }
                val half = if (number == null) halfEpisode(fname, folder) else null
                if (half != null) halves["$library\\$folder\\$file"] = (if (sub.isNotEmpty()) seasonNumber(sub) else 1) to (half.first + half.second / 10.0)
                FoundEpisode("$library\\$folder\\$file", file, number?.first, number?.second, episodeLabel(file, number, sub.isNotEmpty(), half), modified)
            }.sortedWith(
                compareBy<FoundEpisode> { it.number == null && it.key !in halves }
                    .thenBy { halves[it.key]?.first ?: it.season ?: 0 }
                    .thenBy { halves[it.key]?.second ?: it.number?.toDouble() ?: 0.0 }
                    .thenComparator { a, b -> naturalOrder.compare(a.file, b.file) },
            )
            val own = extras[folder].orEmpty().sortedWith(compareBy<FoundExtra> { Extras.KINDS.indexOf(it.kind) }.thenBy { it.label.lowercase() })
            FoundShow(library, folder, episodes, counted, own)
        }.sortedBy { it.id.lowercase() }
    }

    private val sxxeyyLoose = uRegex("\\bS\\d{1,2}\\s?E\\d{1,4}\\b", RegexOption.IGNORE_CASE)
    private val animeName = uRegex("\\banime|\\bova'?s?\\b", RegexOption.IGNORE_CASE)

    /** anime, series or movies, guessed like the PC (library.auto_kind): [matched] = folders with a MyAnimeList match. */
    fun autoKind(library: String, shows: List<FoundShow>, matched: Int): String {
        val folders = shows.size
        if (folders > 0 && (matched.toDouble() / folders >= 0.25 || animeName.containsMatchIn(library))) return "anime"
        val singles = shows.count { s -> s.episodes.size <= 1 && s.episodes.none { sxxeyyLoose.containsMatchIn(it.file) } }
        if (folders > 0 && singles.toDouble() / folders >= 0.6) return "movies"
        return "series"
    }
}
