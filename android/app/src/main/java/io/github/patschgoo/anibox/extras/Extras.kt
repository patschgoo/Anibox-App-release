package io.github.patschgoo.anibox.extras

import io.github.patschgoo.anibox.home.TitleEntry
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/*
 * The TV extras of step 4 that need no screen: new episodes out (the PC's airing.py), what's missing per show
 * (the anime lists' related entries) and statistics (the PC's insights.py). Pure Kotlin + org.json: JVM-tested.
 */

/** AniList's answer for one MyAnimeList entry, the way airing.py `summarize` keeps it. */
data class AiringInfo(
    val anilist: Int?,
    val status: String,
    val episodes: Int?,
    /** The newest episode out (null = unknown), and when (0 = unknown). */
    val aired: Int?,
    val airedAt: Long,
    val next: Int?,
    val nextAt: Long,
)

/** A notice for one show: [missing] = episodes out but not on your drives. */
data class AiringNotice(val aired: Int, val airedAt: Long, val have: Int, val missing: List<IntRange>, val missingCount: Int,
                        val latestMissing: Boolean, val next: Int?, val nextAt: Long)

object Airing {
    const val ANILIST = "https://graphql.anilist.co"
    const val BATCH = 50
    const val ALIAS_BATCH = 25
    const val MAX_AGE_S = 2 * 3600L
    private val AIRING = setOf("RELEASING", "HIATUS")

    private const val MEDIA_QUERY = "query (\$ids: [Int], \$page: Int) { Page(page: \$page, perPage: 50) { pageInfo { hasNextPage } " +
        "media(idMal_in: \$ids, type: ANIME) { id idMal status episodes endDate { year month day } nextAiringEpisode { episode airingAt } } } }"

    fun mediaBody(ids: List<Int>, page: Int): String =
        JSONObject().put("query", MEDIA_QUERY).put("variables", JSONObject().put("ids", JSONArray(ids)).put("page", page)).toString()

    /** (media by MyAnimeList id, more pages) of a media answer. */
    fun parseMedia(text: String): Pair<Map<String, JSONObject>, Boolean> {
        val page = JSONObject(text).optJSONObject("data")?.optJSONObject("Page") ?: throw IllegalArgumentException("no data")
        val out = LinkedHashMap<String, JSONObject>()
        val a = page.optJSONArray("media") ?: JSONArray()
        for (i in 0 until a.length()) {
            val m = a.optJSONObject(i) ?: continue
            if (m.isNull("idMal")) continue
            out.putIfAbsent(m.optInt("idMal").toString(), m)
        }
        return out to (page.optJSONObject("pageInfo")?.optBoolean("hasNextPage") == true)
    }

    fun latestBody(anilistIds: List<Int>): String = JSONObject().put(
        "query",
        "query { " + anilistIds.joinToString(" ") { a ->
            "a$a: Page(perPage: 1) { airingSchedules(mediaId: $a, notYetAired: false, sort: [TIME_DESC]) { episode airingAt } }"
        } + " }",
    ).toString()

    /** {AniList id: (episode, airingAt)} of the newest aired episode. */
    fun parseLatest(text: String, anilistIds: List<Int>): Map<Int, Pair<Int, Long>> {
        val data = JSONObject(text).optJSONObject("data") ?: return emptyMap()
        val out = HashMap<Int, Pair<Int, Long>>()
        for (a in anilistIds) {
            val n = data.optJSONObject("a$a")?.optJSONArray("airingSchedules")?.optJSONObject(0) ?: continue
            if (!n.has("episode") || n.isNull("episode")) continue
            out[a] = n.optInt("episode") to n.optLong("airingAt")
        }
        return out
    }

    fun endedAt(end: JSONObject?): Long {
        if (end == null || end.isNull("year") || end.isNull("month") || end.isNull("day")) return 0
        return try {
            LocalDate.of(end.optInt("year"), end.optInt("month"), end.optInt("day")).atTime(12, 0).atZone(ZoneId.systemDefault()).toEpochSecond()
        } catch (_: Exception) { 0 }
    }

    /** Whether this entry's newest aired episode is worth a second question. */
    fun wantsLatest(m: JSONObject, now: Long): Boolean {
        val status = m.optString("status")
        return status in AIRING || m.optJSONObject("nextAiringEpisode") != null ||
            (status == "FINISHED" && now - endedAt(m.optJSONObject("endDate")) < 45 * 86400)
    }

    fun summarize(m: JSONObject, latest: Pair<Int, Long>?): AiringInfo {
        val status = m.optString("status")
        val nx = m.optJSONObject("nextAiringEpisode")
        val next = nx?.takeIf { it.has("episode") && !it.isNull("episode") && it.optLong("airingAt") > 0 }
        val nextEp = next?.optInt("episode")
        var aired: Int? = latest?.first
        var airedAt = latest?.second ?: 0L
        if (nextEp != null && (aired == null || aired < nextEp - 1)) { aired = nextEp - 1; airedAt = 0 }
        val episodes = if (m.isNull("episodes") || !m.has("episodes")) null else m.optInt("episodes")
        if (status == "FINISHED" && episodes != null && (aired == null || episodes > aired)) {
            aired = episodes; airedAt = endedAt(m.optJSONObject("endDate"))
        }
        if (status == "NOT_YET_RELEASED") { aired = 0; airedAt = 0 }
        return AiringInfo(
            if (m.has("id") && !m.isNull("id")) m.optInt("id") else null, status, episodes,
            aired?.coerceAtLeast(0), airedAt, nextEp, next?.optLong("airingAt") ?: 0,
        )
    }

    fun toJson(a: AiringInfo): JSONObject = JSONObject().put("anilist", a.anilist ?: JSONObject.NULL).put("status", a.status)
        .put("episodes", a.episodes ?: JSONObject.NULL).put("aired", a.aired ?: JSONObject.NULL).put("airedAt", a.airedAt)
        .put("next", a.next ?: JSONObject.NULL).put("nextAt", a.nextAt)

    fun fromJson(o: JSONObject): AiringInfo = AiringInfo(
        if (o.isNull("anilist")) null else o.optInt("anilist"), o.optString("status"),
        if (o.isNull("episodes")) null else o.optInt("episodes"), if (o.isNull("aired")) null else o.optInt("aired"),
        o.optLong("airedAt"), if (o.isNull("next")) null else o.optInt("next"), o.optLong("nextAt"),
    )

    /** Episode numbers counted from 1 for the whole entry (episodes.absolute_numbers): (file, season, number). */
    fun absoluteNumbers(eps: List<Triple<String, Int?, Double?>>): List<Int?> {
        fun num(d: Double?) = d?.takeIf { it == Math.floor(it) && it >= 0 }?.toInt()
        val inSeason = eps.any { it.first.contains('/') || it.first.contains('\\') }
        if (!inSeason) return eps.map { e -> if ((e.second ?: 1) != 0) num(e.third) else null }
        val seasons = sortedMapOf<Int, MutableList<Int>>()
        for (e in eps) { val n = num(e.third); val s = e.second; if (n != null && s != null && s != 0) seasons.getOrPut(s) { ArrayList() } += n }
        val offsets = HashMap<Int, Int?>()
        var total: Int? = 0
        for ((s, nums) in seasons) {
            offsets[s] = total
            total = if (total == null || nums.min() != 1) null else total + nums.max()
        }
        return eps.map { e -> val off = offsets[e.second ?: 0]; val n = num(e.third); if (off != null && n != null) off + n else null }
    }

    fun ownedNumbers(eps: List<Triple<String, Int?, Double?>>): Set<Int> {
        val nums = absoluteNumbers(eps).filterNotNull().filter { it > 0 }.toSet()
        return if (nums.isEmpty() && eps.isNotEmpty()) (1..eps.size).toSet() else nums
    }

    fun ranges(numbers: Collection<Int>): List<IntRange> {
        val out = ArrayList<IntRange>()
        for (n in numbers.toSortedSet()) {
            if (out.isNotEmpty() && n == out.last().last + 1) out[out.size - 1] = out.last().first..n else out += n..n
        }
        return out
    }

    /** airing.py `notice`: what's out but not on your drives (episodes before your first one don't count). */
    fun notice(owned: Set<Int>, info: AiringInfo): AiringNotice? {
        val aired = info.aired ?: return null
        var have = owned
        val total = maxOf(aired, info.episodes ?: 0)
        if (have.isNotEmpty() && have.min() > 1 && have.max() > total) { val shift = have.min() - 1; have = have.map { it - shift }.toSet() }
        val first = if (have.isEmpty()) 1 else have.min()
        val missing = (first..aired).filter { it !in have }
        return AiringNotice(
            aired, info.airedAt, if (have.isEmpty()) 0 else have.max(), ranges(missing).take(8), missing.size,
            missing.isNotEmpty() && missing.last() == aired, info.next, info.nextAt,
        )
    }
}

/** One entry of the anime lists that isn't on your drives. */
data class MissingEntry(val malId: String, val title: String, val type: String, val year: Int?, val episodes: Int?)

object Missing {
    /** A short clip (an ad, a music video): never listed. A TV series never is one (the PC's rule). */
    fun isClip(e: TitleEntry): Boolean {
        if (e.type.equals("TV", true)) return false
        val short = (e.duration ?: Int.MAX_VALUE) < 300
        return short && (e.type.uppercase() in setOf("SPECIAL", "ONA", "MUSIC") || e.episodes == 1) || e.type.equals("MUSIC", true)
    }

    /**
     * Related entries (two steps along the anime lists' links, at most [limit]) that no show in your library has,
     * in release order. [owned]: every MyAnimeList id your library has.
     */
    fun forShow(malId: String, titles: Map<String, TitleEntry>, owned: Set<String>, limit: Int = 30): List<MissingEntry> {
        val start = titles[malId] ?: return emptyList()
        val seen = linkedSetOf(malId)
        var frontier = listOf(start)
        for (depth in 0 until 2) {
            val next = ArrayList<TitleEntry>()
            for (e in frontier) for (r in e.rel) {
                if (seen.size > 200) break
                val t = titles[r] ?: continue
                if (isClip(t) || !seen.add(r)) continue
                next += t
            }
            frontier = next
        }
        return seen.drop(1).filter { it !in owned }.mapNotNull { titles[it] }
            .sortedWith(compareBy({ it.year ?: 9999 }, { it.title.lowercase() }))
            .take(limit).map { MissingEntry(it.id, it.title, it.type, it.year, it.episodes) }
    }
}

/** Watch statistics: totals, the last 12 months and the streak (the PC's insights.watch_stats, short). */
data class WatchStats(
    val episodes: Int,
    val hours: Double,
    val shows: Int,
    val finished: Int,
    /** (year, month, episodes, hours), oldest first. */
    val months: List<Month>,
    val streak: Int,
    val longest: Int,
) {
    data class Month(val year: Int, val month: Int, val episodes: Int, val hours: Double)
}

object Stats {
    const val MIN_DURATION = 120.0

    /** One show: its episodes' (watched, duration seconds, when watched in unix seconds) and its typical length. */
    data class ShowRows(val rows: List<Triple<Boolean, Double, Double>>, val typical: Double)

    fun streaks(days: Set<LocalDate>, today: LocalDate): Pair<Int, Int> {
        var longest = 0; var run = 0; var prev: LocalDate? = null
        for (d in days.sorted()) {
            run = if (prev != null && prev.plusDays(1) == d) run + 1 else 1
            longest = maxOf(longest, run); prev = d
        }
        var day = if (today in days) today else today.minusDays(1)
        var current = 0
        while (day in days) { current++; day = day.minusDays(1) }
        return current to longest
    }

    fun compute(shows: List<ShowRows>, now: Long, zone: ZoneId = ZoneId.systemDefault()): WatchStats {
        val today = Instant.ofEpochSecond(now).atZone(zone).toLocalDate()
        val months = LinkedHashMap<Pair<Int, Int>, DoubleArray>()
        var ym = today.withDayOfMonth(1).minusMonths(11)
        repeat(12) { months[ym.year to ym.monthValue] = DoubleArray(2); ym = ym.plusMonths(1) }
        val days = HashSet<LocalDate>()
        var eps = 0; var secs = 0.0; var started = 0; var finished = 0
        for (s in shows) {
            val known = s.rows.map { it.second }.filter { it >= MIN_DURATION }
            val avg = if (known.isEmpty()) s.typical else known.average()
            var watched = 0
            for ((w, d, at) in s.rows) {
                if (!w) continue
                val dur = if (d >= MIN_DURATION) d else avg
                watched++; secs += dur
                if (at > 0) {
                    val day = Instant.ofEpochMilli((at * 1000).toLong()).atZone(zone).toLocalDate()
                    days += day
                    months[day.year to day.monthValue]?.let { it[0] += 1.0; it[1] += dur }
                }
            }
            if (watched == 0) continue
            started++; eps += watched
            if (watched >= s.rows.size) finished++
        }
        val (cur, longest) = streaks(days, today)
        return WatchStats(eps, secs / 3600, started, finished,
            months.map { (k, v) -> WatchStats.Month(k.first, k.second, v[0].toInt(), v[1] / 3600) }, cur, longest)
    }
}
