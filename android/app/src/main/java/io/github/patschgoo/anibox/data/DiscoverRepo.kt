package io.github.patschgoo.anibox.data

import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.extras.Airing
import io.github.patschgoo.anibox.extras.DiscoverItem
import io.github.patschgoo.anibox.extras.DiscoverQ
import io.github.patschgoo.anibox.extras.MoreLike
import io.github.patschgoo.anibox.extras.ShowPeople
import io.github.patschgoo.anibox.home.Online
import io.github.patschgoo.anibox.sync.Library
import io.github.patschgoo.anibox.sync.LocalProgress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Discover's data (0.31.0): AniList answers kept in files (a season 12 hours, recommendations and cast 14 days),
 * an older answer when AniList can't be reached. Only the season and MyAnimeList numbers are sent.
 */
class DiscoverRepo(private val dir: File) {
    private val mutex = Mutex()
    private var lastCall = 0L

    private fun now() = System.currentTimeMillis() / 1000

    /** The kept answer when it's younger than [keep] seconds (or any age with [stale]). */
    private fun cached(name: String, keep: Long, stale: Boolean = false): JSONArray? {
        val o = try { JSONObject(File(dir, name).readText()) } catch (_: Exception) { return null }
        if (!stale && now() - o.optLong("at") > keep) return null
        return o.optJSONArray("value")
    }

    private fun keep(name: String, value: JSONArray) {
        try {
            dir.mkdirs()
            val tmp = File(dir, "$name.tmp")
            tmp.writeText(JSONObject().put("at", now()).put("value", value).toString())
            val f = File(dir, name)
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        } catch (e: Exception) {
            DebugLog.w("discover", "Couldn't keep $name", e)
        }
    }

    private suspend fun post(body: String): String {
        // One at a time and spaced out: AniList allows about 30 a minute while it's busy
        val wait = 2100 - (System.currentTimeMillis() - lastCall)
        if (wait > 0) delay(wait)
        lastCall = System.currentTimeMillis()
        return try { Online.post(Airing.ANILIST, body) } catch (b: Online.Busy) {
            delay(b.seconds.coerceIn(1, 90) * 1000)
            Online.post(Airing.ANILIST, body)
        }
    }

    private suspend fun <T> kept(name: String, keep: Long, toJson: (T) -> JSONObject, fromJson: (JSONObject) -> T, fetch: suspend () -> List<T>): List<T>? =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                cached(name, keep)?.let { a -> return@withLock (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(fromJson) } }
                try {
                    val v = fetch()
                    keep(name, JSONArray(v.map(toJson)))
                    v
                } catch (e: Exception) {
                    DebugLog.w("discover", "AniList: $name", e)
                    cached(name, keep, stale = true)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(fromJson) } }
                }
            }
        }

    /** A season's anime by popularity; null when AniList can't be reached and nothing is kept. */
    suspend fun season(year: Int, season: String): List<DiscoverItem>? = kept("season-$year-${season.lowercase()}.json", DiscoverQ.KEEP_SEASON_S, ::itemJson, ::itemFrom) {
        val out = ArrayList<DiscoverItem>()
        for (page in 1..DiscoverQ.MAX_PAGES) {
            val (items, more) = DiscoverQ.parseSeason(post(DiscoverQ.seasonBody(year, season, page)))
            out += items
            if (!more) break
        }
        out
    }

    /** "Because you watched": AniList's recommendations for the shows you finished lately, without what you have. */
    suspend fun forYou(lib: Library, progress: Map<String, LocalProgress>): List<DiscoverItem> {
        val seeds = DiscoverQ.seeds(lib, progress)
        if (seeds.isEmpty()) return emptyList()
        val recs = HashMap<String, List<DiscoverItem>>()
        for ((mal, _) in seeds) {
            kept("recs-$mal.json", DiscoverQ.KEEP_RECS_S, ::itemJson, ::itemFrom) { DiscoverQ.parseRecs(post(DiscoverQ.recsBody(mal.toInt()))) }?.let { recs[mal] = it }
        }
        return DiscoverQ.rank(seeds, recs, lib.shows.mapNotNull { it.malId }.toSet())
    }

    /** More like this (0.32.0): the show's genres and AniList's recommendations for it, kept 14 days. */
    suspend fun moreLike(malId: String): Pair<List<String>, List<DiscoverItem>>? {
        val id = malId.toIntOrNull() ?: return null
        return withContext(Dispatchers.IO) {
            mutex.withLock {
                val f = File(dir, "more-$id.json")
                fun read(stale: Boolean): Pair<List<String>, List<DiscoverItem>>? = try {
                    val o = JSONObject(f.readText())
                    if (!stale && now() - o.optLong("at") > DiscoverQ.KEEP_RECS_S) null else MoreLike.parse(o.optString("raw"))
                } catch (_: Exception) { null }
                read(false) ?: try {
                    val raw = post(MoreLike.body(id))
                    val p = MoreLike.parse(raw)
                    dir.mkdirs()
                    f.writeText(JSONObject().put("at", now()).put("raw", raw).toString())
                    p
                } catch (e: Exception) {
                    DebugLog.w("discover", "AniList more like $id", e)
                    read(true)
                }
            }
        }
    }

    /** A show's characters, voice actors, staff and trailer. */
    suspend fun people(malId: String): ShowPeople? {
        val id = malId.toIntOrNull() ?: return null
        return withContext(Dispatchers.IO) {
            mutex.withLock {
                val name = "people-$id.json"
                val f = File(dir, name)
                fun read(stale: Boolean): ShowPeople? = try {
                    val o = JSONObject(f.readText())
                    if (!stale && now() - o.optLong("at") > DiscoverQ.KEEP_PEOPLE_S) null else ShowPeople.parse(o.optString("raw"))
                } catch (_: Exception) { null }
                read(false) ?: try {
                    val raw = post(DiscoverQ.peopleBody(id))
                    val p = ShowPeople.parse(raw)
                    dir.mkdirs()
                    f.writeText(JSONObject().put("at", now()).put("raw", raw).toString())
                    p
                } catch (e: Exception) {
                    DebugLog.w("discover", "AniList people for $id", e)
                    read(true)
                }
            }
        }
    }

    companion object {
        fun itemJson(i: DiscoverItem): JSONObject = JSONObject().put("anilist", i.anilist).put("mal", i.malId).put("title", i.title)
            .put("english", i.english).put("format", i.format).put("episodes", i.episodes ?: JSONObject.NULL).put("score", i.score ?: JSONObject.NULL)
            .put("cover", i.cover).put("year", i.year ?: JSONObject.NULL).put("genres", JSONArray(i.genres)).put("text", i.text)
            .put("studio", i.studio).put("rating", i.rating)

        fun itemFrom(o: JSONObject): DiscoverItem = DiscoverItem(
            o.optInt("anilist"), o.optString("mal"), o.optString("title"), o.optString("english"), o.optString("format"),
            if (o.isNull("episodes")) null else o.optInt("episodes"), if (o.isNull("score")) null else o.optInt("score"),
            o.optString("cover").takeIf { it.startsWith("https://") }.orEmpty(), if (o.isNull("year")) null else o.optInt("year"),
            o.optJSONArray("genres")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty(), o.optString("text"),
            o.optString("studio"), o.optInt("rating"),
        )
    }
}
