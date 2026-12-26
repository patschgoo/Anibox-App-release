package io.github.patschgoo.anibox.home

import io.github.patschgoo.anibox.library.Browse
import io.github.patschgoo.anibox.library.Kind
import io.github.patschgoo.anibox.library.Sort
import io.github.patschgoo.anibox.sync.Episode
import io.github.patschgoo.anibox.sync.Show
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** Home video and Documentary libraries (0.58 / PC 1.88): the same date rules as the PC (app/tests/shared/homevideo.json). */
class HomeVideoTest {
    private fun shared(name: String): JSONObject {
        val f = listOf("../../app/tests/shared/$name", "../app/tests/shared/$name", "app/tests/shared/$name").map(::File).first { it.exists() }
        return JSONObject(f.readText())
    }

    private fun strings(a: JSONArray) = (0 until a.length()).map { a.getString(it) }

    @Test fun datesFollowTheSharedCases() {
        val data = shared("homevideo.json")
        val dates = data.getJSONArray("dates")
        for (i in 0 until dates.length()) {
            val c = dates.getJSONObject(i)
            assertEquals(c.getString("name"), if (c.isNull("expect")) null else c.getString("expect"), HomeVideo.dateIn(c.getString("name")))
        }
        val shows = data.getJSONArray("shows")
        for (i in 0 until shows.length()) {
            val c = shows.getJSONObject(i)
            assertEquals(c.toString(), c.getString("expect"), HomeVideo.showDate(c.getString("folder"), strings(c.getJSONArray("files"))))
        }
        val titles = data.getJSONArray("titles")
        for (i in 0 until titles.length()) {
            val c = titles.getJSONObject(i)
            assertEquals(c.getString("expect"), HomeVideo.videoTitle(c.getString("file")))
        }
    }

    @Test fun kindsAreNeverGuessedAndCleaned() {
        assertEquals("homevideo", HomeVideo.clean("HomeVideo"))
        assertEquals("", HomeVideo.clean("podcast"))
        assertEquals("", HomeVideo.clean(null))
    }

    private fun s(title: String, kind: String, date: String = "", year: Int? = null) =
        Show(id = "L\\$title", library = "L", folder = title, title = title, kind = kind, date = date, year = year,
            episodes = listOf(Episode("L\\$title\\1.mp4", "1.mp4")))

    @Test fun libraryTabsAndDateOrder() {
        val shows = listOf(
            s("Beach", "homevideo", "2019-07-14"), s("Birthday", "homevideo", "2021-03-02"), s("Trip", "homevideo", "2020"),
            s("Planet Story", "documentary"), s("Some Anime", "anime"),
        )
        assertEquals(listOf(Kind.ANIME, Kind.DOCUMENTARIES, Kind.HOME_VIDEOS), Browse.kinds(shows))
        val home = Browse.filter(shows, Kind.HOME_VIDEOS, "", "")
        // Title (the default) means newest date first for home videos
        assertEquals(listOf("Birthday", "Trip", "Beach"), Browse.sort(home, Sort.TITLE, emptyMap(), Kind.HOME_VIDEOS).map { it.title })
        assertEquals(listOf("Beach", "Birthday", "Trip"), Browse.sort(home, Sort.TITLE, emptyMap()).map { it.title })
        assertEquals(listOf("Planet Story"), Browse.filter(shows, Kind.DOCUMENTARIES, "", "").map { it.title })
    }

    /** 0.60.0 (review B10): a lone year only up to this year; day-first dates. */
    @Test fun loneYearsAndDayFirst() {
        assertEquals("2019-05-12", HomeVideo.dateIn("Wedding 12.05.2019", thisYear = 2026))
        assertEquals(null, HomeVideo.dateIn("Party 2030", thisYear = 2026))
        assertEquals("2030", HomeVideo.dateIn("Party 2030", thisYear = 2030))
        assertEquals(null, HomeVideo.dateIn("GOPR1999.MP4", thisYear = 2026))
    }

    /** 0.60.0 (D8 "Wrong date?"): a date set by hand wins for home videos only, and only a real date is taken. */
    @Test fun datesSetByHand() {
        assertEquals("2019-07-14", HomeDates.clean("2019-07-14"))
        assertEquals("2019-07-14", HomeDates.clean(" 14.07.2019 "))
        assertEquals("2019-02-01", HomeDates.clean("1.2.2019"))
        assertEquals("2019", HomeDates.clean("2019"))
        for (bad in listOf("", "31.02.2019", "2019-13-01", "1850", "yesterday", "12.05.19")) assertEquals(bad, null, HomeDates.clean(bad))
        val lib = io.github.patschgoo.anibox.sync.Library(1, "1.90.0", 1.0, "PC", emptyList(), emptyList(), null,
            listOf(s("Beach", "homevideo", "2019-07-14", 2019), s("Planet Story", "documentary", "", 2001)))
        val out = HomeDates.apply(lib, mapOf("L\\Beach" to "2018-06-01", "L\\Planet Story" to "1999"))
        assertEquals("2018-06-01", out.shows[0].date)
        assertEquals(2018, out.shows[0].year)
        assertEquals("", out.shows[1].date) // not a home video: untouched
        assertEquals(2001, out.shows[1].year)
        val f = java.io.File.createTempFile("home-dates", ".json")
        try {
            val d = HomeDates(f)
            assertEquals(false, d.set("x", "not a date"))
            assertEquals(true, d.set("x", "14.07.2019"))
            assertEquals("2019-07-14", HomeDates(f).get("x"))
            assertEquals(true, d.set("x", null))
            assertEquals(null, HomeDates(f).get("x"))
        } finally {
            f.delete()
        }
    }
}
