package io.github.patschgoo.anibox.home

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Library types beyond anime, series and movies (PC 1.88 homevideo.py, same cases in app/tests/shared/homevideo.json):
 * "homevideo" (your own videos: never looked up online, sorted by date) and "documentary" (looked up like series and
 * movies; one video = a film). Neither is ever guessed: you pick them per library.
 */
object HomeVideo {
    val KINDS = listOf("anime", "series", "movies", "homevideo", "documentary")
    const val HOME = "homevideo"
    const val DOCS = "documentary"

    // 2019-07-14, 2019_07_14, 2019.07.14, 20190714 (also inside IMG_20190714_123456)
    private val ymd = uRegex("(?<!\\d)((?:19[5-9]|20\\d)\\d)[-_. ]?(0[1-9]|1[0-2])[-_. ]?(0[1-9]|[12]\\d|3[01])(?!\\d)")
    // 0.60.0 (review B10, PC 1.90): day first, as most of Europe writes it: 12.05.2018, 14-07-2019, 14_07_2019, 1.2.2019
    // (the same separator twice; the calendar decides whether the day exists)
    private val dmy = uRegex("(?<!\\d)(\\d{1,2})([._-])(\\d{1,2})\\2((?:19|20)\\d\\d)(?!\\d)")
    // A lone year: not glued to a letter, a digit or "_" before it (GOPR1999, DSC1234, DSC_2020 and IMG_2048 are camera
    // counters), no digit after it, and not half of a picture size (1920x1080)
    private val year = uRegex("(?<![0-9A-Za-z_])(?<!\\d[xX×])(\\d{4})(?!\\d)(?![xX×]\\d)")
    /** A lone year counts from here up to this year. */
    const val FIRST_YEAR = 1900

    /** A library type from settings, or "" (automatic). */
    fun clean(kind: String?): String = kind.orEmpty().trim().lowercase().takeIf { it in KINDS }.orEmpty()

    /**
     * The date a name carries: "YYYY-MM-DD", only "YYYY" for a lone year, or null. Year first is tried before day
     * first; a lone year only counts from [FIRST_YEAR] to this year ([thisYear]: for tests).
     */
    fun dateIn(text: String, thisYear: Int = LocalDate.now().year): String? {
        for (m in ymd.findAll(text)) {
            val d = try {
                LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
            } catch (_: Exception) { null }
            if (d != null) return d.toString()
        }
        for (m in dmy.findAll(text)) {
            val d = try {
                LocalDate.of(m.groupValues[4].toInt(), m.groupValues[3].toInt(), m.groupValues[1].toInt())
            } catch (_: Exception) { null }
            if (d != null) return d.toString()
        }
        for (m in year.findAll(text)) {
            val y = m.groupValues[1].toIntOrNull() ?: continue
            if (y in FIRST_YEAR..thisYear) return m.groupValues[1]
        }
        return null
    }

    private fun base(name: String): String = name.replace('\\', '/').substringAfterLast('/')

    /** An event's date: the folder name's, else the earliest full date in its file names, else the newest file's
     *  date ([added], unix seconds), else "". A full date in a file wins over a lone year in the folder of that year. */
    fun showDate(folder: String, files: List<String>, added: Double = 0.0): String {
        val folderDate = dateIn(base(folder))
        val dates = files.mapNotNull { dateIn(base(it)) }.filter { it.length == 10 }.sorted()
        if (folderDate != null && folderDate.length == 10) return folderDate
        if (folderDate != null) return dates.firstOrNull { it.startsWith(folderDate) } ?: folderDate
        dates.firstOrNull()?.let { return it }
        if (added > 0) return try {
            Instant.ofEpochSecond(added.toLong()).atZone(ZoneId.systemDefault()).toLocalDate().toString()
        } catch (_: Exception) { "" }
        return ""
    }

    fun yearOf(date: String): Int? = date.take(4).takeIf { it.length == 4 && it.all(Char::isDigit) }?.toInt()

    /** A readable title for one home video: no extension, _ and . as spaces. */
    fun videoTitle(file: String): String {
        val stem = base(file).let { n -> n.lastIndexOf('.').let { if (it > 0) n.substring(0, it) else n } }
        return stem.replace(Regex("[_.]+"), " ").trim().replace(Regex("\\s{2,}"), " ").ifEmpty { stem }
    }
}
