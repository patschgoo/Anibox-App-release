package io.github.patschgoo.anibox.home

import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.sync.Library
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.time.LocalDate

/**
 * "Wrong date?" for home videos (0.60.0, review D8; the PC has its own): the date you set by hand for one home video
 * (a show of a "homevideo" library), kept as AniBox's own info on this device in `files/home-dates.json` (show id →
 * "YYYY-MM-DD" or "YYYY"). Never written over a file. The library's sorting uses it ([apply]), and so does library.json
 * when this device keeps the library (Builder).
 */
class HomeDates(private val file: File) {
    private var dates: Map<String, String> = read()

    private fun read(): Map<String, String> = try {
        if (!file.isFile) emptyMap() else JSONObject(file.readText()).let { o ->
            o.keys().asSequence().mapNotNull { k -> clean(o.optString(k))?.let { k to it } }.toMap()
        }
    } catch (e: Exception) {
        DebugLog.w("home", "Hand-set dates of home videos couldn't be read", e)
        emptyMap()
    }

    @Synchronized
    fun all(): Map<String, String> = dates

    @Synchronized
    fun get(showId: String): String? = dates[showId]

    /** Sets [date] ("" or null: back to the date from the names) for [showId]. False when [date] isn't a date. */
    @Synchronized
    fun set(showId: String, date: String?): Boolean {
        val d = if (date.isNullOrBlank()) null else clean(date) ?: return false
        val next = if (d == null) dates - showId else dates + (showId to d)
        try {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.writeText(JSONObject(next).toString())
            if (!tmp.renameTo(file)) { file.delete(); if (!tmp.renameTo(file)) throw IOException("not renamed") }
        } catch (e: IOException) {
            DebugLog.w("home", "A hand-set date couldn't be saved", e)
            return false
        }
        dates = next
        return true
    }

    /** [lib] with the hand-set dates over the home videos' own (and their year). */
    fun apply(lib: Library): Library = apply(lib, all())

    companion object {
        /**
         * A date as typed: "2019-07-14", "14.07.2019" (day first, as names may carry it) or a lone year "2019"; null when
         * it isn't one (no day that the calendar lacks, years 1900 up to next year).
         */
        fun clean(text: String?): String? {
            val t = text.orEmpty().trim()
            if (t.isEmpty()) return null
            val last = LocalDate.now().year + 1
            Regex("(\\d{4})").matchEntire(t)?.let { m -> return m.groupValues[1].takeIf { it.toInt() in 1900..last } }
            val iso = Regex("(\\d{4})-(\\d{1,2})-(\\d{1,2})").matchEntire(t)
            val dmy = Regex("(\\d{1,2})[./-](\\d{1,2})[./-](\\d{4})").matchEntire(t)
            val (y, mo, d) = when {
                iso != null -> Triple(iso.groupValues[1].toInt(), iso.groupValues[2].toInt(), iso.groupValues[3].toInt())
                dmy != null -> Triple(dmy.groupValues[3].toInt(), dmy.groupValues[2].toInt(), dmy.groupValues[1].toInt())
                else -> return null
            }
            if (y !in 1900..last) return null
            return try { LocalDate.of(y, mo, d).toString() } catch (_: Exception) { null }
        }

        /** [lib] with [dates] (show id → date) over the home videos' own dates and years. */
        fun apply(lib: Library, dates: Map<String, String>): Library {
            if (dates.isEmpty() || lib.shows.none { it.kind == HomeVideo.HOME && it.id in dates }) return lib
            return lib.copy(shows = lib.shows.map { s ->
                val d = dates[s.id]
                if (d == null || s.kind != HomeVideo.HOME) s else s.copy(date = d, year = HomeVideo.yearOf(d) ?: s.year)
            })
        }
    }
}
