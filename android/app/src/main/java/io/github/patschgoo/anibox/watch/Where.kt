package io.github.patschgoo.anibox.watch

import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader

/** A streaming service as TMDB lists it (the data is JustWatch's). [logo]: TMDB's file name, "" = none. */
data class Provider(val id: Int, val name: String, val logo: String = "", val priority: Int = 999)

/** One country of a show's answer: TMDB's page that leads to the services, and the services by kind of offer. */
data class CountryOffers(val link: String, val kinds: Map<String, List<Provider>>)

/** Every country of one show (TMDB answers them all at once). [fetched] in seconds. */
data class Offers(val kind: String, val id: Int, val fetched: Long, val results: Map<String, CountryOffers>)

/** A streaming link from AniList (the site, the link, the version's language). */
data class SiteLink(val site: String, val url: String, val lang: String = "")

/** An episode link from AniList (mostly Crunchyroll), its number read from "Episode 13 - …". */
data class EpisodeLink(val n: Int, val site: String, val url: String)

/** One button of the box: a service and what it offers there (Included, Free with ads, Rent …). */
data class WatchRow(
    val id: Int, val name: String, val logo: String, val kinds: List<String>, val mine: Boolean, val priority: Int,
    /** AniList's direct link when it's the same service, else TMDB's page. */
    val url: String, val direct: Boolean, val lang: String,
    /** "official": AniList's link to an official YouTube channel (it may not play in every country). */
    val note: String = "",
)

/** A search result from TMDB (series and films; anime are searched in the title list on this device). */
data class TmdbHit(val kind: String, val id: Int, val title: String, val year: Int?, val poster: String, val popularity: Double)

data class TmdbDetails(val title: String, val year: Int?, val overview: String, val genres: List<String>, val poster: String, val url: String)

/** AniList's extras for an entry that may not be in your library. */
data class AniListWatch(val links: List<SiteLink>, val episodes: List<EpisodeLink>, val description: String = "", val genres: List<String> = emptyList(), val cover: String = "")

/** "Now on Netflix": a service of yours that has something it didn't have when AniBox last looked. */
data class Arrival(val thing: String, val title: String, val poster: String, val service: Int, val name: String, val at: Long, val country: String)

/**
 * Where to watch (the PC's watchwhere.py, AniBox 1.44): which streaming services in your country have a show.
 * Nothing plays inside AniBox; a button opens the service's app (or its website). Rules from TMDB: the data is
 * credited to JustWatch, and TMDB gives no links into the services, only its own page that leads to them.
 */
object Where {
    const val MAX_AGE_S = 3L * 86400 // one show's offers are asked again after this
    const val LIST_AGE_S = 30L * 86400 // the countries and the services of a country
    const val NEWS_DAYS = 14
    const val FILL_EVERY_S = 20L * 3600
    const val CANDIDATES = 300
    const val API = "https://api.themoviedb.org/3"
    const val IMAGES = "https://image.tmdb.org/t/p"
    const val WEB = "https://www.themoviedb.org"
    const val LANGUAGE = "en-US"
    const val FALLBACK_COUNTRY = "US"
    val KINDS = listOf("tv", "movie")
    /** The kinds of offer, in the order AniBox shows them. */
    val OFFER_KINDS = listOf("flatrate", "free", "ads", "rent", "buy")
    val PAID = setOf("rent", "buy")
    val FREE_KINDS = setOf("flatrate", "free", "ads")
    private val logoName = Regex("^/?([A-Za-z0-9_-]{1,100}\\.(?:jpg|jpeg|png|webp|svg))$")
    private val cc = Regex("^[A-Z]{2}$")
    private val v3Key = Regex("^[0-9a-fA-F]{32}$")
    private val token = Regex("^[A-Za-z0-9._~+/=-]{40,2000}$")
    private val epNumber = Regex("\\bEpisode\\s+(\\d{1,4})\\b", RegexOption.IGNORE_CASE)

    // -- names ------------------------------------------------------------------------------------------------------

    /** "Disney Plus" and "Disney+" → "disneyplus"; "Amazon Prime Video" → "primevideo". */
    fun siteKey(name: String): String {
        var t = name.lowercase().replace("+", "plus").filter { it in 'a'..'z' || it in '0'..'9' }
        if (t.startsWith("amazon") && t.length > 6) t = t.substring(6)
        return t
    }

    /** TMDB's "Netflix basic with Ads" is still Netflix; AniList's "Crunchyroll" is TMDB's "Crunchyroll". */
    fun sameSite(provider: String, site: String): Boolean {
        val a = siteKey(provider)
        val b = siteKey(site)
        return a.isNotEmpty() && b.isNotEmpty() && (a == b || a.startsWith(b) || b.startsWith(a))
    }

    fun cleanCountry(code: String?): String = code.orEmpty().trim().uppercase().takeIf { cc.matches(it) } ?: ""

    /** The key as pasted: spaces, quotes and a "Bearer " in front are dropped. */
    fun cleanKey(text: String): String {
        var t = text.trim().trim('"', '\'').trim()
        if (t.lowercase().startsWith("bearer ")) t = t.substring(7).trim()
        return t
    }

    /** "v3" (the short API Key), "v4" (the long Read Access Token) or "". */
    fun keyKind(key: String): String = when {
        v3Key.matches(key) -> "v3"
        token.matches(key) -> "v4"
        else -> ""
    }

    // -- TMDB's answers ---------------------------------------------------------------------------------------------

    private fun provider(o: JSONObject): Provider? {
        if (!o.has("provider_id")) return null
        val id = o.optInt("provider_id", -1).takeIf { it > 0 } ?: return null
        val logo = logoName.find(o.optString("logo_path"))?.groupValues?.get(1).orEmpty()
        val pr = if (o.opt("display_priority") is Number) o.optInt("display_priority") else 999
        return Provider(id, o.optString("provider_name").take(80), logo, pr)
    }

    /** `/<kind>/<id>/watch/providers` → every country. A 404 (TMDB doesn't know it) is an empty answer. */
    fun parseProviders(kind: String, id: Int, text: String, now: Long): Offers {
        val res = if (text.isBlank()) JSONObject() else (JSONObject(text).optJSONObject("results") ?: JSONObject())
        val out = LinkedHashMap<String, CountryOffers>()
        for (c in res.keys()) {
            if (!cc.matches(c)) continue
            val r = res.optJSONObject(c) ?: continue
            val link = r.optString("link").takeIf { it.startsWith("https://") }.orEmpty()
            val kinds = LinkedHashMap<String, List<Provider>>()
            for (k in OFFER_KINDS) {
                val a = r.optJSONArray(k) ?: continue
                val ps = (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::provider) }
                if (ps.isNotEmpty()) kinds[k] = ps
            }
            out[c] = CountryOffers(link, kinds)
        }
        return Offers(kind, id, now, out)
    }

    fun toJson(o: Offers): JSONObject {
        val res = JSONObject()
        for ((c, r) in o.results) {
            val j = JSONObject().put("link", r.link)
            for ((k, ps) in r.kinds) j.put(k, JSONArray(ps.map { providerJson(it) }))
            res.put(c, j)
        }
        return JSONObject().put("kind", o.kind).put("id", o.id).put("fetched", o.fetched).put("results", res)
    }

    fun providerJson(p: Provider): JSONObject = JSONObject().put("id", p.id).put("name", p.name).put("logo", p.logo).put("priority", p.priority)

    fun providerFrom(o: JSONObject): Provider? = o.optInt("id", -1).takeIf { it > 0 }?.let {
        Provider(it, o.optString("name"), o.optString("logo"), o.optInt("priority", 999))
    }

    fun offersFrom(o: JSONObject): Offers? {
        val kind = o.optString("kind").takeIf { it in KINDS } ?: return null
        val id = o.optInt("id", -1).takeIf { it > 0 } ?: return null
        val res = o.optJSONObject("results") ?: JSONObject()
        val out = LinkedHashMap<String, CountryOffers>()
        for (c in res.keys()) {
            val r = res.optJSONObject(c) ?: continue
            val kinds = LinkedHashMap<String, List<Provider>>()
            for (k in OFFER_KINDS) r.optJSONArray(k)?.let { a -> kinds[k] = (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::providerFrom) } }
            out[c] = CountryOffers(r.optString("link"), kinds.filterValues { it.isNotEmpty() })
        }
        return Offers(kind, id, o.optLong("fetched"), out)
    }

    /** `/watch/providers/regions` → (code, English name), sorted by name. */
    fun parseRegions(text: String): List<Pair<String, String>> {
        val a = JSONObject(text).optJSONArray("results") ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
            .mapNotNull { r -> r.optString("iso_3166_1").takeIf { cc.matches(it) }?.let { it to r.optString("english_name").ifEmpty { it } } }
            .sortedBy { it.second.lowercase() }
    }

    /** `/watch/providers/tv` and `/movie` of one country, merged: each service once, by its priority there. */
    fun parseServices(answers: List<String>, country: String): List<Provider> {
        val seen = LinkedHashMap<Int, Provider>()
        for (text in answers) {
            val a = JSONObject(text).optJSONArray("results") ?: continue
            for (i in 0 until a.length()) {
                val x = a.optJSONObject(i) ?: continue
                var p = provider(x) ?: continue
                val pr = x.optJSONObject("display_priorities")?.opt(country)
                if (pr is Number) p = p.copy(priority = pr.toInt())
                val before = seen[p.id]
                if (before == null || p.priority < before.priority) seen[p.id] = p
            }
        }
        return seen.values.sortedWith(compareBy({ it.priority }, { it.name.lowercase() }))
    }

    private fun year(s: String): Int? = s.take(4).toIntOrNull()?.takeIf { it in 1870..3000 }

    fun parseSearch(text: String, kind: String): List<TmdbHit> {
        val a = JSONObject(text).optJSONArray("results") ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.mapNotNull { r ->
            val id = r.optInt("id", -1).takeIf { it > 0 } ?: return@mapNotNull null
            val title = (if (kind == "tv") r.optString("name") else r.optString("title"))
                .ifEmpty { if (kind == "tv") r.optString("original_name") else r.optString("original_title") }
            TmdbHit(kind, id, title, year(if (kind == "tv") r.optString("first_air_date") else r.optString("release_date")),
                r.optString("poster_path").takeIf { it.startsWith("/") }.orEmpty(), r.optDouble("popularity", 0.0).takeIf { it.isFinite() } ?: 0.0)
        }
    }

    fun parseDetails(text: String, kind: String, id: Int): TmdbDetails {
        val d = JSONObject(text)
        val g = d.optJSONArray("genres")
        return TmdbDetails(
            title = if (kind == "tv") d.optString("name") else d.optString("title"),
            year = year(if (kind == "tv") d.optString("first_air_date") else d.optString("release_date")),
            overview = d.optString("overview").trim(),
            genres = if (g == null) emptyList() else (0 until g.length()).mapNotNull { g.optJSONObject(it)?.optString("name")?.takeIf { n -> n.isNotEmpty() } },
            poster = d.optString("poster_path").takeIf { it.startsWith("/") }.orEmpty(),
            url = "$WEB/$kind/$id",
        )
    }

    fun posterUrl(path: String): String = if (path.startsWith("/")) "$IMAGES/w342$path" else ""
    fun logoUrl(file: String): String = if (logoName.matches(file)) "$IMAGES/w92/" + file.removePrefix("/") else ""

    // -- AniList ------------------------------------------------------------------------------------------------

    const val ANILIST_QUERY = "query (\$mal: Int) { Media(idMal: \$mal, type: ANIME) { id description(asHtml: false) genres " +
        "coverImage { large } externalLinks { site url type language } streamingEpisodes { title url site } } }"

    fun anilistBody(mal: String): String = JSONObject().put("query", ANILIST_QUERY).put("variables", JSONObject().put("mal", mal.toLong())).toString()

    /** AniList's answer: its streaming links (type STREAMING only) and episode links. Null: AniList doesn't have it. */
    fun parseAniList(text: String): AniListWatch? {
        val m = JSONObject(text).optJSONObject("data")?.optJSONObject("Media") ?: return null
        val links = ArrayList<SiteLink>()
        val seen = HashSet<String>()
        m.optJSONArray("externalLinks")?.let { a ->
            for (i in 0 until a.length()) {
                val x = a.optJSONObject(i) ?: continue
                if (x.optString("type") != "STREAMING") continue
                val url = x.optString("url").trim().take(400)
                val site = x.optString("site").trim().take(40)
                if (url.startsWith("https://") && site.isNotEmpty() && seen.add(url)) links += SiteLink(site, url, x.optString("language").takeIf { it != "null" }.orEmpty().trim().take(40))
            }
        }
        val eps = ArrayList<EpisodeLink>()
        val seenEp = HashSet<Pair<String, Int>>()
        m.optJSONArray("streamingEpisodes")?.let { a ->
            for (i in 0 until a.length()) {
                val x = a.optJSONObject(i) ?: continue
                val url = x.optString("url").trim().take(400)
                val site = x.optString("site").trim().take(40)
                val n = epNumber.find(x.optString("title").take(200))?.groupValues?.get(1)?.toIntOrNull() ?: continue
                if (url.startsWith("https://") && site.isNotEmpty() && seenEp.add(site to n)) eps += EpisodeLink(n, site, url)
            }
        }
        eps.sortWith(compareBy({ it.n }, { it.site }))
        val g = m.optJSONArray("genres")
        val desc = m.optString("description").takeIf { it != "null" }.orEmpty().replace(Regex("<[^>]+>"), "").replace("&quot;", "\"").replace("&amp;", "&").trim()
        return AniListWatch(links.take(20), eps.take(400), desc,
            if (g == null) emptyList() else (0 until g.length()).map { g.optString(it) }.filter { it.isNotEmpty() },
            m.optJSONObject("coverImage")?.optString("large")?.takeIf { it.startsWith("https://") }.orEmpty())
    }

    fun aniListJson(a: AniListWatch): JSONObject = JSONObject()
        .put("links", JSONArray(a.links.map { JSONObject().put("site", it.site).put("url", it.url).put("lang", it.lang) }))
        .put("episodes", JSONArray(a.episodes.map { JSONObject().put("n", it.n).put("site", it.site).put("url", it.url) }))
        .put("description", a.description).put("genres", JSONArray(a.genres)).put("cover", a.cover)

    fun aniListFrom(o: JSONObject): AniListWatch {
        fun arr(name: String) = o.optJSONArray(name)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()
        return AniListWatch(
            arr("links").map { SiteLink(it.optString("site"), it.optString("url"), it.optString("lang")) }.filter { it.url.startsWith("https://") },
            arr("episodes").map { EpisodeLink(it.optInt("n"), it.optString("site"), it.optString("url")) }.filter { it.n > 0 && it.url.startsWith("https://") },
            o.optString("description"), o.optJSONArray("genres")?.let { g -> (0 until g.length()).map { g.optString(it) } }.orEmpty(), o.optString("cover"),
        )
    }

    // -- the buttons of one show --------------------------------------------------------------------------------

    /**
     * One row per service with the kinds it offers there, your services first, then what's included or free.
     * Returns (rows, how many services were left out because you don't have them).
     */
    fun isYoutube(name: String): Boolean = siteKey(name).startsWith("youtube")

    /** [youtube] (0.39.0, like the PC's watch_youtube): YouTube counts as a service everyone has: never hidden by
     *  "only my services", Rent and Buy shown, and AniList's official-channel link becomes a Free row. */
    fun rowsFor(data: Offers?, country: String, mine: Set<Int>, onlyMine: Boolean, paid: Boolean, links: List<SiteLink> = emptyList(),
                youtube: Boolean = false): Pair<List<WatchRow>, Int> {
        val res = data?.results?.get(country)
        val ytLink = if (youtube) links.firstOrNull { it.url.isNotEmpty() && isYoutube(it.site) } else null
        if (res == null && ytLink == null) return emptyList<WatchRow>() to 0
        val byId = LinkedHashMap<Int, WatchRow>()
        for (k in OFFER_KINDS) {
            for (p in res?.kinds?.get(k).orEmpty()) {
                if (k in PAID && !paid && !(youtube && isYoutube(p.name))) continue
                val r = byId[p.id] ?: WatchRow(p.id, p.name, p.logo, emptyList(), p.id in mine, p.priority, "", false, "")
                byId[p.id] = r.copy(kinds = r.kinds + k)
            }
        }
        var rows = byId.values.map { r ->
            val direct = links.firstOrNull { it.url.isNotEmpty() && sameSite(r.name, it.site) }
            r.copy(url = direct?.url ?: res?.link.orEmpty(), direct = direct != null, lang = direct?.lang.orEmpty(),
                mine = r.mine || (youtube && isYoutube(r.name)))
        }
        if (ytLink != null && rows.none { isYoutube(it.name) }) {
            rows = rows + WatchRow(-1, "YouTube", "", listOf("free"), true, 999, ytLink.url, true, ytLink.lang, "official")
        }
        var hidden = 0
        if (onlyMine) {
            hidden = rows.count { !it.mine }
            rows = rows.filter { it.mine }
        }
        rows = rows.sortedWith(compareBy({ !it.mine }, { r -> r.kinds.none { it in FREE_KINDS } }, { it.priority }, { it.name.lowercase() }))
        return rows to hidden
    }

    /** Only rent or buy offers there (they're hidden unless you show them). */
    fun paidOnly(data: Offers?, country: String): Boolean = data?.results?.get(country)?.kinds?.keys?.let { k -> k.isNotEmpty() && k.all { it in PAID } } == true

    /** AniList's streaming links that TMDB doesn't list for this country (they may not work there). */
    fun otherSites(links: List<SiteLink>, rows: List<WatchRow>): List<SiteLink> {
        val used = rows.filter { it.direct }.map { it.url }.toSet()
        val seen = HashSet<String>()
        return links.filter { it.url.isNotEmpty() && it.url !in used && seen.add(siteKey(it.site)) }
    }

    /** Services of the country that this show has (included, free or with ads; rent/buy only with [paid]). */
    fun serviceIds(data: Offers?, country: String, paid: Boolean): Set<Int> =
        data?.results?.get(country)?.kinds.orEmpty().filterKeys { paid || it !in PAID }.values.flatten().map { it.id }.toSet()

    // -- episodes not on your drives ----------------------------------------------------------------------------

    /** Episode numbers of the entry that aren't on your drives (only when the count is known and yours fit in it). */
    fun missingNumbers(owned: Collection<Int>, total: Int?): List<Int> {
        val have = owned.filter { it > 0 }.toSet()
        if (total == null || total <= 0 || have.isEmpty() || have.max() > total) return emptyList()
        return (1..total).filter { it !in have }
    }

    fun rangesText(numbers: List<Int>): String {
        val out = ArrayList<String>()
        var start = -1
        var prev = -1
        for (n in numbers) {
            if (start < 0) { start = n; prev = n } else if (n == prev + 1) prev = n else {
                out += if (start == prev) "$start" else "$start–$prev"
                start = n; prev = n
            }
        }
        if (start >= 0) out += if (start == prev) "$start" else "$start–$prev"
        return out.joinToString(", ")
    }

    /** The last episode of the first gap (missing 5, 13–24 → 5): "watched up to" never claims a later gap. */
    fun firstRunEnd(nums: List<Int>): Int {
        var end = nums.first()
        for (n in nums.drop(1)) { if (n != end + 1) break; end = n }
        return end
    }

    /** The episode link for [n]: on one of the services in [rows] first, else any. */
    fun episodeLink(eps: List<EpisodeLink>, n: Int, rows: List<WatchRow>): EpisodeLink? =
        eps.firstOrNull { e -> e.n == n && (rows.isEmpty() || rows.any { sameSite(it.name, e.site) }) } ?: eps.firstOrNull { it.n == n }

    // -- what arrived on your services ------------------------------------------------------------------------

    /**
     * [items] = (thing, title, poster, answer). The first look at a thing only remembers what's there; later looks
     * report a service of yours that wasn't there before. [seen] is changed in place. Returns the new arrivals.
     */
    fun arrivals(seen: MutableMap<String, List<Int>>, items: List<Triple<Pair<String, String>, String, Offers>>, country: String, mine: Set<Int>, now: Long): List<Arrival> {
        val out = ArrayList<Arrival>()
        for ((thingTitle, poster, answer) in items) {
            val (thing, title) = thingTitle
            val res = answer.results[country]
            val have = res?.kinds.orEmpty().filterKeys { it in FREE_KINDS }.values.flatten()
            val ids = have.map { it.id }.toSet()
            val key = "$country:$thing"
            val before = seen[key]
            if (before != null) {
                for (pid in (ids - before.toSet()).intersect(mine).sorted()) {
                    out += Arrival(thing, title, poster, pid, have.first { it.id == pid }.name, now, country)
                }
            }
            seen[key] = ids.sorted()
        }
        return out
    }

    // -- MyAnimeList → TMDB (Fribb's anime list) --------------------------------------------------------------

    const val MAPPING_URL = "https://raw.githubusercontent.com/Fribb/anime-lists/master/anime-list-full.json"
    private const val MAPPING_HEADER = "anibox-tmdb\t1"

    /**
     * Reads Fribb's anime-list-full.json as a stream into MyAnimeList id → ("tv" | "movie", TMDB id), like the PC
     * (`_ww_mal_map`): a film's own movie id when it has one, else the series.
     */
    fun reduceMapping(input: InputStream): Map<String, Pair<String, Int>> {
        val out = HashMap<String, Pair<String, Int>>(30_000)
        JsonReader(InputStreamReader(input, Charsets.UTF_8)).use { r ->
            if (r.peek() != JsonToken.BEGIN_ARRAY) throw IOException("The anime ID list doesn't look right.")
            r.beginArray()
            while (r.hasNext()) {
                if (r.peek() != JsonToken.BEGIN_OBJECT) { r.skipValue(); continue }
                var mal = ""
                var type = ""
                var single: Int? = null
                var tv: Int? = null
                var movie: Int? = null
                r.beginObject()
                while (r.hasNext()) {
                    when (r.nextName()) {
                        "mal_id" -> mal = scalar(r)
                        "type" -> type = scalar(r)
                        "themoviedb_id" -> when (r.peek()) {
                            JsonToken.BEGIN_OBJECT -> {
                                r.beginObject()
                                while (r.hasNext()) when (r.nextName()) {
                                    "tv" -> tv = scalar(r).toIntOrNull()
                                    "movie" -> movie = scalar(r).toIntOrNull()
                                    else -> r.skipValue()
                                }
                                r.endObject()
                            }
                            else -> single = scalar(r).toIntOrNull()
                        }
                        else -> r.skipValue()
                    }
                }
                r.endObject()
                if (mal.isEmpty() || !mal.all(Char::isDigit) || out.containsKey(mal)) continue
                val isMovie = type.equals("MOVIE", true)
                val pick = when {
                    single != null && single!! > 0 -> (if (isMovie) "movie" else "tv") to single!!
                    isMovie && (movie ?: 0) > 0 -> "movie" to movie!!
                    (tv ?: 0) > 0 -> "tv" to tv!!
                    (movie ?: 0) > 0 -> "movie" to movie!!
                    else -> null
                }
                if (pick != null) out[mal] = pick
            }
            r.endArray()
        }
        if (out.isEmpty()) throw IOException("The anime ID list had no TMDB numbers.")
        return out
    }

    private fun scalar(r: JsonReader): String = when (r.peek()) {
        JsonToken.STRING, JsonToken.NUMBER -> r.nextString().substringBefore('.')
        else -> { r.skipValue(); "" }
    }

    fun writeMapping(m: Map<String, Pair<String, Int>>, file: File) {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".part")
        tmp.bufferedWriter().use { w ->
            w.write(MAPPING_HEADER); w.write("\n")
            for ((k, v) in m) { w.write(k); w.write("\t"); w.write(v.first); w.write("\t"); w.write(v.second.toString()); w.write("\n") }
        }
        if (!tmp.renameTo(file)) { file.delete(); if (!tmp.renameTo(file)) throw IOException("Couldn't save the anime ID list.") }
    }

    fun readMapping(file: File): Map<String, Pair<String, Int>> {
        val out = HashMap<String, Pair<String, Int>>(30_000)
        file.bufferedReader().use { r ->
            if (r.readLine() != MAPPING_HEADER) throw IOException("The saved anime ID list is from another version.")
            while (true) {
                val p = (r.readLine() ?: break).split('\t')
                if (p.size == 3 && p[1] in KINDS) p[2].toIntOrNull()?.let { out[p[0]] = p[1] to it }
            }
        }
        return out
    }

    /** "tv:1234" (the PC's own match for a series or film) → ("tv", 1234). */
    fun target(text: String): Pair<String, Int>? {
        val k = text.substringBefore(':')
        val id = text.substringAfter(':', "").toIntOrNull() ?: return null
        return if (k in KINDS && id > 0) k to id else null
    }
}
