package io.github.patschgoo.anibox.data

import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.extras.Airing
import io.github.patschgoo.anibox.extras.AiringInfo
import io.github.patschgoo.anibox.extras.AiringNotice
import io.github.patschgoo.anibox.extras.Missing
import io.github.patschgoo.anibox.extras.MissingEntry
import io.github.patschgoo.anibox.extras.Stats
import io.github.patschgoo.anibox.extras.WatchStats
import io.github.patschgoo.anibox.home.Online
import io.github.patschgoo.anibox.sync.Library
import io.github.patschgoo.anibox.sync.LocalProgress
import io.github.patschgoo.anibox.sync.Show
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A show with episodes out that aren't on your drives yet. */
data class NewEpisodes(val show: Show, val notice: AiringNotice)

/**
 * Step 4's extras that need data: new episodes out (asked from AniList's public API, only MyAnimeList numbers are
 * sent, at most every 2 hours), what's missing per show (from the anime lists on this device) and statistics.
 */
class ExtrasRepo(private val dir: File, private val home: HomeBase, private val scope: CoroutineScope) {
    private val cacheFile get() = File(dir, "airing.json")
    private val mutex = Mutex()
    private val _airing = MutableStateFlow(load())
    /** AniList's answers by MyAnimeList id. */
    val airing: StateFlow<Map<String, AiringInfo>> = _airing.asStateFlow()
    @Volatile private var fetched = 0L
    @Volatile private var asked: Set<String> = emptySet()
    @Volatile private var failedAt = 0L

    private fun load(): Map<String, AiringInfo> {
        val o = try { JSONObject(cacheFile.readText()) } catch (_: Exception) { return emptyMap() }
        fetched = o.optLong("fetched")
        asked = o.optJSONArray("asked")?.let { a -> (0 until a.length()).map { a.optString(it) }.toSet() }.orEmpty()
        val m = o.optJSONObject("media") ?: return emptyMap()
        return m.keys().asSequence().mapNotNull { k -> m.optJSONObject(k)?.let { k to Airing.fromJson(it) } }.toMap()
    }

    private fun save(media: Map<String, AiringInfo>) {
        dir.mkdirs()
        val o = JSONObject().put("fetched", fetched).put("asked", JSONArray(asked.toList()))
            .put("media", JSONObject().also { j -> media.forEach { (k, v) -> j.put(k, Airing.toJson(v)) } })
        val tmp = File(dir, "airing.json.tmp")
        tmp.writeText(o.toString())
        if (!tmp.renameTo(cacheFile)) { cacheFile.delete(); tmp.renameTo(cacheFile) }
    }

    /** Shows you've started (something watched), the 300 watched most lately, with a MyAnimeList match. */
    fun watching(lib: Library, progress: Map<String, LocalProgress>): List<Show> = lib.shows
        .filter { s -> s.malId?.all(Char::isDigit) == true && s.episodes.any { progress[it.key]?.watched == true } }
        .sortedByDescending { s -> s.episodes.maxOf { progress[it.key]?.updated ?: 0.0 } }
        .take(300)

    /** Asks AniList when the answers are older than 2 hours or a watched show is new to them. */
    fun refresh(lib: Library, progress: Map<String, LocalProgress>, force: Boolean = false) {
        val ids = watching(lib, progress).mapNotNull { it.malId }.toSet()
        if (ids.isEmpty()) return
        val now = System.currentTimeMillis() / 1000
        if (!force && now - failedAt < 15 * 60) return
        val fresh = now - fetched <= Airing.MAX_AGE_S
        if (!force && fresh && (ids - asked).isEmpty()) return
        scope.launch(Dispatchers.IO) {
            mutex.withLock {
                val ask = (if (fresh && !force) ids - asked else ids).map { it.toInt() }.sorted()
                if (ask.isEmpty()) return@withLock
                try {
                    val media = LinkedHashMap<String, JSONObject>()
                    for (chunk in ask.chunked(Airing.BATCH)) {
                        var page = 1
                        while (page <= 3) {
                            val (m, more) = Airing.parseMedia(post(Airing.mediaBody(chunk, page)))
                            m.forEach { (k, v) -> media.putIfAbsent(k, v) }
                            if (!more) break
                            page++
                        }
                    }
                    val want = media.values.filter { Airing.wantsLatest(it, now) }.mapNotNull { m -> m.optInt("id").takeIf { it > 0 } }
                    val latest = HashMap<Int, Pair<Int, Long>>()
                    for (chunk in want.chunked(Airing.ALIAS_BATCH)) latest += Airing.parseLatest(post(Airing.latestBody(chunk)), chunk)
                    val found = media.mapValues { (_, m) -> Airing.summarize(m, latest[m.optInt("id")]) }
                    val merged = if (fresh && !force) _airing.value + found else found
                    if (!(fresh && !force)) fetched = now
                    asked = if (fresh && !force) asked + ask.map { it.toString() } else ask.map { it.toString() }.toSet()
                    save(merged)
                    _airing.value = merged
                    failedAt = 0
                    DebugLog.i("extras", "Airing times from AniList: ${found.size} of ${ask.size} entries")
                } catch (e: Exception) {
                    failedAt = now
                    DebugLog.w("extras", "New-episode check failed", e)
                }
            }
        }
    }

    private suspend fun post(body: String): String {
        delay(2100) // stays under AniList's 30 a minute while it's busy
        return try { Online.post(Airing.ANILIST, body) } catch (b: Online.Busy) {
            delay(b.seconds.coerceIn(1, 90) * 1000)
            Online.post(Airing.ANILIST, body)
        }
    }

    /** Shows you watch with episodes out that aren't on your drives, newest first. */
    fun newEpisodes(lib: Library, progress: Map<String, LocalProgress>): List<NewEpisodes> {
        val info = _airing.value
        val now = System.currentTimeMillis() / 1000
        return watching(lib, progress).mapNotNull { s ->
            val a = info[s.malId] ?: return@mapNotNull null
            val n = Airing.notice(Airing.ownedNumbers(s.episodes.map { Triple(it.file, it.season, it.number) }), a) ?: return@mapNotNull null
            // a show you finished only counts while it's still airing or just ended (else old gaps would show up)
            val finished = s.episodes.all { progress[it.key]?.watched == true }
            val recent = a.status in setOf("RELEASING", "HIATUS") || (a.airedAt > 0 && now - a.airedAt < 45 * 86400)
            if (n.missingCount == 0 || (finished && !recent)) null else NewEpisodes(s, n)
        }.sortedByDescending { it.notice.airedAt }
    }

    /** What's missing for one show (other seasons, OVAs, films), or null when the anime lists aren't on this device. */
    suspend fun missing(lib: Library, show: Show): List<MissingEntry>? = withContext(Dispatchers.Default) {
        val mal = show.malId ?: return@withContext emptyList()
        val titles = home.titleList(false)?.first ?: return@withContext null
        val owned = lib.shows.mapNotNull { it.malId }.toSet()
        Missing.forShow(mal, titles, owned)
    }

    /** The franchise of [show] in watch order (0.31.0), or null when the anime lists aren't on this device. */
    suspend fun order(lib: Library, show: Show, progress: Map<String, LocalProgress>): List<io.github.patschgoo.anibox.extras.OrderEntry>? =
        orderFor(lib, show.malId, progress)

    /** 0.69.0: the same for any MyAnimeList entry (a page from Discover or search, not on your drives). */
    suspend fun orderFor(lib: Library, malId: String?, progress: Map<String, LocalProgress>): List<io.github.patschgoo.anibox.extras.OrderEntry>? =
        withContext(Dispatchers.Default) {
            val mal = malId ?: return@withContext emptyList()
            val titles = home.titleList(false)?.first ?: return@withContext null
            io.github.patschgoo.anibox.extras.WatchOrder.build(mal, titles, lib, progress)
        }

    fun stats(lib: Library, progress: Map<String, LocalProgress>): WatchStats = Stats.compute(
        lib.shows.map { s ->
            Stats.ShowRows(
                s.episodes.map { e -> progress[e.key].let { p -> Triple(p?.watched == true, p?.duration ?: 0.0, p?.updated ?: 0.0) } },
                s.episodeLength ?: if (s.kind == "movie" || s.type.equals("MOVIE", true)) 6000.0 else 1440.0,
            )
        },
        System.currentTimeMillis() / 1000,
    )
}
