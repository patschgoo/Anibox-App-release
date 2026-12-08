package io.github.patschgoo.anibox.extras

import io.github.patschgoo.anibox.home.TitleEntry
import io.github.patschgoo.anibox.sync.Library
import io.github.patschgoo.anibox.sync.LocalProgress
import io.github.patschgoo.anibox.sync.Show
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/*
 * Things to watch (0.31.0, the PC's discover.py and insights.py): this season's anime, "because you watched …",
 * your year, a show's cast and trailer, and the franchise's watch order. AniList's public API (no account): only
 * MyAnimeList numbers and the season are sent, nothing about your library.
 */

/** One AniList entry as Discover shows it. */
data class DiscoverItem(
    val anilist: Int,
    val malId: String,
    val title: String,
    val english: String = "",
    val format: String = "",
    val episodes: Int? = null,
    val score: Int? = null,
    val cover: String = "",
    val year: Int? = null,
    val genres: List<String> = emptyList(),
    val text: String = "",
    val studio: String = "",
    val rating: Int = 0,
    /** "Because you watched …": your shows that led here. */
    val because: List<String> = emptyList(),
)

object DiscoverQ {
    val SEASONS = listOf("WINTER", "SPRING", "SUMMER", "FALL")
    const val KEEP_SEASON_S = 12 * 3600L
    const val KEEP_RECS_S = 14 * 86400L
    const val KEEP_PEOPLE_S = 14 * 86400L
    const val MAX_PAGES = 3

    private const val FIELDS = "id idMal title { romaji english } format episodes averageScore popularity genres isAdult " +
        "coverImage { large } startDate { year } studios(isMain: true) { nodes { name } } description(asHtml: false)"
    private const val SEASON_QUERY = "query (\$season: MediaSeason, \$year: Int, \$page: Int) { Page(page: \$page, perPage: 50) { " +
        "pageInfo { hasNextPage } media(season: \$season, seasonYear: \$year, type: ANIME, isAdult: false, sort: POPULARITY_DESC) { $FIELDS } } }"
    private const val RECS_QUERY = "query (\$idMal: Int) { Media(idMal: \$idMal, type: ANIME) { id " +
        "recommendations(sort: RATING_DESC, perPage: 12) { nodes { rating mediaRecommendation { $FIELDS } } } } }"
    private const val PEOPLE_QUERY = "query (\$idMal: Int) { Media(idMal: \$idMal, type: ANIME) { id trailer { id site } " +
        "characters(sort: [ROLE, RELEVANCE], perPage: 12) { edges { role node { name { full } image { medium } } " +
        "voiceActors(language: JAPANESE, sort: RELEVANCE) { name { full } image { medium } } } } " +
        "staff(sort: RELEVANCE, perPage: 8) { edges { role node { name { full } } } } } }"

    /** (year, season) AniList files a date under: December counts to the next year's winter. */
    fun seasonOf(d: LocalDate): Pair<Int, String> =
        if (d.monthValue == 12) (d.year + 1) to "WINTER" else d.year to SEASONS[(d.monthValue % 12) / 3]

    fun neighbour(year: Int, name: String, step: Int): Pair<Int, String> {
        val i = SEASONS.indexOf(name) + step
        return (year + Math.floorDiv(i, 4)) to SEASONS[Math.floorMod(i, 4)]
    }

    fun seasonBody(year: Int, season: String, page: Int): String = JSONObject().put("query", SEASON_QUERY)
        .put("variables", JSONObject().put("season", season).put("year", year).put("page", page)).toString()

    fun recsBody(malId: Int): String = JSONObject().put("query", RECS_QUERY).put("variables", JSONObject().put("idMal", malId)).toString()

    fun peopleBody(malId: Int): String = JSONObject().put("query", PEOPLE_QUERY).put("variables", JSONObject().put("idMal", malId)).toString()

    /** discover.py `slim`, without adult entries. */
    fun item(m: JSONObject, rating: Int = 0): DiscoverItem? {
        if (m.optBoolean("isAdult")) return null
        val t = m.optJSONObject("title") ?: JSONObject()
        val title = t.optString("romaji").takeIf { it.isNotEmpty() && !t.isNull("romaji") } ?: t.optString("english").takeIf { !t.isNull("english") }.orEmpty()
        if (title.isEmpty()) return null
        val text = (if (m.isNull("description")) "" else m.optString("description"))
            .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), " ").replace(Regex("<[^>]+>"), "").split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
        val studios = m.optJSONObject("studios")?.optJSONArray("nodes")
        return DiscoverItem(
            anilist = m.optInt("id"),
            malId = if (m.isNull("idMal") || !m.has("idMal")) "" else m.optInt("idMal").toString(),
            title = title,
            english = if (t.isNull("english")) "" else t.optString("english"),
            format = if (m.isNull("format")) "" else m.optString("format"),
            episodes = if (m.isNull("episodes") || !m.has("episodes")) null else m.optInt("episodes"),
            score = if (m.isNull("averageScore") || !m.has("averageScore")) null else m.optInt("averageScore"),
            cover = m.optJSONObject("coverImage")?.optString("large")?.takeIf { it.startsWith("https://") }.orEmpty(),
            year = m.optJSONObject("startDate")?.let { if (it.isNull("year") || !it.has("year")) null else it.optInt("year") },
            genres = m.optJSONArray("genres")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotEmpty() } }.orEmpty().take(4),
            text = if (text.length > 400) text.take(400) + "…" else text,
            studio = studios?.let { a -> (0 until minOf(2, a.length())).mapNotNull { a.optJSONObject(it)?.optString("name") }.joinToString(", ") }.orEmpty(),
            rating = rating,
        )
    }

    /** (entries, more pages) of a season answer. */
    fun parseSeason(text: String): Pair<List<DiscoverItem>, Boolean> {
        val page = JSONObject(text).optJSONObject("data")?.optJSONObject("Page") ?: throw IllegalArgumentException("no data")
        val a = page.optJSONArray("media") ?: JSONArray()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::item) } to (page.optJSONObject("pageInfo")?.optBoolean("hasNextPage") == true)
    }

    fun parseRecs(text: String): List<DiscoverItem> {
        val data = JSONObject(text).optJSONObject("data") ?: throw IllegalArgumentException("no data")
        val nodes = data.optJSONObject("Media")?.optJSONObject("recommendations")?.optJSONArray("nodes") ?: return emptyList()
        return (0 until nodes.length()).mapNotNull { i ->
            val n = nodes.optJSONObject(i) ?: return@mapNotNull null
            val r = n.optInt("rating")
            if (r <= 0) null else n.optJSONObject("mediaRecommendation")?.let { item(it, r) }
        }
    }

    /**
     * discover.py `recommendations`: added up over [seeds] (MyAnimeList id, title), a show recommended for several of
     * them first; entries in [skip] (MyAnimeList ids you have) and entries without a MyAnimeList id are left out.
     */
    fun rank(seeds: List<Pair<String, String>>, recs: Map<String, List<DiscoverItem>>, skip: Set<String>, limit: Int = 30): List<DiscoverItem> {
        val score = HashMap<String, Double>()
        val because = HashMap<String, MutableList<String>>()
        val item = HashMap<String, DiscoverItem>()
        for ((mal, title) in seeds) for (r in recs[mal].orEmpty()) {
            if (r.malId.isEmpty() || r.malId in skip) continue
            score[r.malId] = (score[r.malId] ?: 0.0) + Math.sqrt(minOf(r.rating, 200).toDouble())
            because.getOrPut(r.malId) { ArrayList() }.let { if (title !in it) it += title }
            item[r.malId] = r
        }
        return score.keys.sortedWith(compareBy({ -(because[it]?.size ?: 0) }, { -(score[it] ?: 0.0) }, { item[it]!!.title.lowercase() }))
            .take(limit).map { k -> item[k]!!.copy(because = because[k].orEmpty().take(3)) }
    }

    /** Your shows finished (or nearly) most lately with a MyAnimeList match: the seeds for "Because you watched". */
    fun seeds(lib: Library, progress: Map<String, LocalProgress>, n: Int = 6): List<Pair<String, String>> = lib.shows
        .filter { s -> s.malId?.all(Char::isDigit) == true && s.episodes.isNotEmpty() }
        .mapNotNull { s ->
            val w = s.episodes.count { progress[it.key]?.watched == true }
            if (w == 0 || w * 10 < s.episodes.size * 8) null else s to s.episodes.maxOf { progress[it.key]?.updated ?: 0.0 }
        }
        .sortedByDescending { it.second }.take(n).map { it.first.malId!! to it.first.title }
}

/** A show's cast, staff and trailer from AniList. */
data class ShowPeople(val characters: List<Character>, val staff: List<Pair<String, String>>, val trailer: String?) {
    data class Character(val name: String, val role: String, val image: String, val actor: String, val actorImage: String)

    companion object {
        fun parse(text: String): ShowPeople {
            val m = JSONObject(text).optJSONObject("data")?.optJSONObject("Media") ?: throw IllegalArgumentException("no data")
            val chars = m.optJSONObject("characters")?.optJSONArray("edges") ?: JSONArray()
            val cs = (0 until chars.length()).mapNotNull { i ->
                val e = chars.optJSONObject(i) ?: return@mapNotNull null
                val node = e.optJSONObject("node") ?: return@mapNotNull null
                val va = e.optJSONArray("voiceActors")?.optJSONObject(0)
                Character(
                    node.optJSONObject("name")?.optString("full").orEmpty(), e.optString("role"),
                    node.optJSONObject("image")?.optString("medium")?.takeIf { it.startsWith("https://") }.orEmpty(),
                    va?.optJSONObject("name")?.optString("full").orEmpty(),
                    va?.optJSONObject("image")?.optString("medium")?.takeIf { it.startsWith("https://") }.orEmpty(),
                )
            }.filter { it.name.isNotEmpty() }
            val st = m.optJSONObject("staff")?.optJSONArray("edges") ?: JSONArray()
            val staff = (0 until st.length()).mapNotNull { i ->
                val e = st.optJSONObject(i) ?: return@mapNotNull null
                val n = e.optJSONObject("node")?.optJSONObject("name")?.optString("full").orEmpty()
                if (n.isEmpty()) null else n to e.optString("role")
            }
            val t = m.optJSONObject("trailer")
            val id = t?.optString("id").orEmpty()
            // Only YouTube trailers, and only ids that look like one (never a whole address from outside)
            val trailer = if (t != null && t.optString("site").equals("youtube", true) && Regex("[A-Za-z0-9_-]{6,20}").matches(id)) id else null
            return ShowPeople(cs, staff, trailer)
        }
    }
}

/** One entry of a franchise in watch order (insights.watch_order). */
data class OrderEntry(
    val step: Int, val malId: String, val title: String, val type: String, val year: Int?, val episodes: Int?,
    val short: Boolean, val optional: Boolean,
    /** "watched", "partly", "unwatched", or "" when it isn't on your drives. */
    val watch: String,
    /** Your show with the most episodes of it ("" = none). */
    val show: String,
    /** 0.69.0: the title list's picture (https) for the "Belongs to it" row, or "". */
    val picture: String = "",
)

object WatchOrder {
    private val OPTIONAL = setOf("OVA", "SPECIAL", "MUSIC", "TV_SPECIAL", "CM", "PV")

    /** The franchise of [malId] (two steps along the anime lists' links, at most 60 entries), oldest first. */
    fun build(malId: String, titles: Map<String, TitleEntry>, lib: Library, progress: Map<String, LocalProgress>): List<OrderEntry> {
        titles[malId] ?: return emptyList()
        val seen = linkedSetOf(malId)
        var frontier = listOf(malId)
        for (depth in 0 until 3) {
            val next = ArrayList<String>()
            for (id in frontier) for (r in titles[id]?.rel.orEmpty()) {
                if (seen.size >= 60) break
                if (titles[r] != null && seen.add(r)) next += r
            }
            frontier = next
        }
        val byMal = lib.shows.filter { it.malId != null }.groupBy { it.malId!! }
        var step = 0
        return seen.mapNotNull { titles[it] }.sortedWith(compareBy({ it.year ?: 9999 }, { typeRank(it.type) }, { it.id.toIntOrNull() ?: Int.MAX_VALUE }))
            .map { e ->
                val owned = byMal[e.id].orEmpty()
                val files = owned.sumOf { it.episodes.size }
                val watched = owned.sumOf { s -> s.episodes.count { progress[it.key]?.watched == true } }
                val touched = owned.any { s -> s.episodes.any { (progress[it.key]?.updated ?: 0.0) > 0 } }
                val watch = when {
                    owned.isEmpty() -> ""
                    files > 0 && watched >= files -> "watched"
                    watched > 0 || touched -> "partly"
                    else -> "unwatched"
                }
                val short = Missing.isClip(e)
                if (!short) step++
                OrderEntry(if (short) 0 else step, e.id, e.title, e.type, e.year, e.episodes, short,
                    short || e.type.uppercase() in OPTIONAL, watch, owned.maxByOrNull { it.episodes.size }?.id.orEmpty(), e.picture)
            }
    }

    private fun typeRank(t: String) = when (t.uppercase()) { "TV" -> 0; "MOVIE" -> 1; "ONA" -> 2; "OVA" -> 3; else -> 4 }

    /** insights.next_in_order: the next unwatched entry after [malId], the main story before optional ones. */
    fun next(order: List<OrderEntry>, malId: String): Pair<OrderEntry, Boolean>? {
        val i = order.indexOfFirst { it.malId == malId }
        if (i < 0) return null
        val todo = { e: OrderEntry -> !e.short && e.watch != "watched" && e.malId != malId }
        for ((part, after) in listOf(order.drop(i + 1) to true, order.take(i) to false)) {
            val pick = part.firstOrNull { todo(it) && !it.optional } ?: part.firstOrNull(todo)
            if (pick != null) return pick to after
        }
        return null
    }
}

/** One year of your watching (discover.py `year_review`, from this device's progress only). */
data class YearReview(
    val year: Int, val episodes: Int, val hours: Double, val days: Int, val longest: Int,
    /** (show, episodes, hours, finished), most watched first, at most 5. */
    val top: List<Top>, val busiestMonth: Int?, val months: List<Double>,
) {
    data class Top(val show: Show, val episodes: Int, val hours: Double, val finished: Boolean)

    companion object {
        fun compute(lib: Library, progress: Map<String, LocalProgress>, year: Int, zone: ZoneId = ZoneId.systemDefault(), typical: Double = 24 * 60.0): YearReview {
            val months = DoubleArray(12)
            val days = HashSet<LocalDate>()
            var eps = 0
            var secs = 0.0
            val top = ArrayList<Pair<Top, Double>>()
            for (s in lib.shows) {
                var n = 0
                var ss = 0.0
                for (e in s.episodes) {
                    val p = progress[e.key] ?: continue
                    if (!p.watched || p.updated <= 0) continue
                    val d = Instant.ofEpochMilli((p.updated * 1000).toLong()).atZone(zone).toLocalDate()
                    if (d.year != year) continue
                    val dur = p.duration.takeIf { it >= 60 } ?: e.duration?.takeIf { it >= 60 } ?: s.episodeLength?.takeIf { it >= 60 } ?: typical
                    n++; ss += dur; months[d.monthValue - 1] += dur; days += d
                }
                if (n == 0) continue
                eps += n; secs += ss
                top += Top(s, n, Math.round(ss / 360.0) / 10.0, s.episodes.all { progress[it.key]?.watched == true }) to ss
            }
            var longest = 0
            var run = 0
            var prev: LocalDate? = null
            for (d in days.sorted()) {
                run = if (prev != null && prev.plusDays(1) == d) run + 1 else 1
                longest = maxOf(longest, run); prev = d
            }
            val busiest = if (secs > 0) (0 until 12).maxByOrNull { months[it] } else null
            return YearReview(year, eps, Math.round(secs / 360.0) / 10.0, days.size, longest,
                top.sortedWith(compareBy({ -it.second }, { it.first.show.title.lowercase() })).take(5).map { it.first },
                busiest, months.map { Math.round(it / 360.0) / 10.0 })
        }
    }
}

/**
 * More like this (0.32.0, the PC's 1.57 E10): AniList's recommendations for one show, yours first, and a switch
 * between all of them, only yours, only ones you don't have, and yours plus the ones on your streaming services.
 */
object MoreLike {
    val MODES = listOf("all", "server", "new", "services")
    const val LIMIT = 24
    const val GENRE_FILL = 12
    private const val QUERY = "query (\$idMal: Int) { Media(idMal: \$idMal, type: ANIME) { id genres " +
        "recommendations(sort: RATING_DESC, perPage: 25) { nodes { rating mediaRecommendation { id idMal title { romaji english } format episodes " +
        "averageScore popularity genres isAdult coverImage { large } startDate { year } studios(isMain: true) { nodes { name } } description(asHtml: false) } } } } }"

    fun body(malId: Int): String = JSONObject().put("query", QUERY).put("variables", JSONObject().put("idMal", malId)).toString()

    /** (the show's genres, its recommendations with a MyAnimeList id). */
    fun parse(text: String): Pair<List<String>, List<DiscoverItem>> {
        val m = JSONObject(text).optJSONObject("data")?.optJSONObject("Media") ?: throw IllegalArgumentException("no data")
        val g = m.optJSONArray("genres")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotEmpty() } }.orEmpty()
        val nodes = m.optJSONObject("recommendations")?.optJSONArray("nodes") ?: JSONArray()
        val items = (0 until nodes.length()).mapNotNull { i ->
            val n = nodes.optJSONObject(i) ?: return@mapNotNull null
            val r = n.optInt("rating")
            if (r <= 0) null else n.optJSONObject("mediaRecommendation")?.let { DiscoverQ.item(it, r) }?.takeIf { it.malId.isNotEmpty() }
        }
        return g to items
    }

    /** One card: [show] = yours (else it opens the entry), [services] = your services that include it, [alike] = same genres. */
    data class Pick(val item: DiscoverItem, val show: Show?, val services: List<String> = emptyList(), val alike: Boolean = false)

    /** discover.py `rank_more`: tiers yours / on your services / the rest, then AniList's votes; [fill] tops up "server". */
    fun rank(picks: List<Pick>, mode: String, fill: List<Pick> = emptyList(), limit: Int = LIMIT): List<Pick> {
        val keep = when (mode) {
            "server" -> picks.filter { it.show != null }
            "new" -> picks.filter { it.show == null }
            "services" -> picks.filter { it.show != null || it.services.isNotEmpty() }
            else -> picks
        }.sortedWith(compareBy({ if (it.show != null) 0 else if (it.services.isNotEmpty()) 1 else 2 }, { -it.item.rating }, { -(it.item.score ?: 0) }, { it.item.title }))
            .toMutableList()
        if (mode == "server") {
            val seen = keep.map { it.item.malId }.toMutableSet()
            for (f in fill) {
                if (keep.size >= GENRE_FILL) break
                if (seen.add(f.item.malId)) keep += f
            }
        }
        return keep.take(limit)
    }

    /** discover.py `genre_matches`: your shows with at least half of the shorter genre list in common, best first. */
    fun genreMatches(genres: List<String>, shows: List<Show>, skip: Set<String>): List<Show> {
        val want = genres.map { it.lowercase() }.toSet()
        if (want.isEmpty()) return emptyList()
        return shows.mapNotNull { s ->
            val have = s.genres.map { it.lowercase() }.toSet()
            val mal = s.malId ?: return@mapNotNull null
            if (mal in skip || have.isEmpty()) return@mapNotNull null
            val common = (want intersect have).size
            if (common == 0 || common * 2 < minOf(want.size, have.size)) null else s to common.toDouble() / (want union have).size
        }.sortedWith(compareBy({ -it.second }, { it.first.malId })).map { it.first }
    }
}
