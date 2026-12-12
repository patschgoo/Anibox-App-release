package io.github.patschgoo.anibox.lists

import io.github.patschgoo.anibox.R
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder

/**
 * Plex on the same Shield (or one at home): sign in with the 4-letter code at plex.tv/link (made for TVs, like the
 * PC's Library Check), then read the libraries, their episodes with file paths and watched counts, mark episodes
 * watched ("scrobble") and ask for a scan of one folder. Nothing else is ever written to Plex.
 */
class PlexLink(private val clientId: String, private val web: Transport = Web, private val tv: String = PLEX_TV) {
    data class Pin(val id: Long, val code: String)
    data class Server(val name: String, val token: String, val urls: List<String>, val owned: Boolean)

    private fun headers(token: String? = null) = buildMap {
        put("Accept", "application/json")
        put("X-Plex-Client-Identifier", clientId)
        put("X-Plex-Product", PRODUCT)
        put("X-Plex-Device-Name", PRODUCT)
        token?.let { put("X-Plex-Token", it) }
    }

    fun pin(): Pin {
        val a = web.send("POST", "$tv/api/v2/pins?strong=false", headers(), "")
        if (a.code !in 200..299) throw SiteError("plex.tv answered ${a.code}.", a.code, retry = true, res = R.string.err_site_code, args = *arrayOf<Any>("plex.tv", a.code))
        val o = obj(a)
        return Pin(o.optLong("id"), o.optString("code"))
    }

    /** The token once the code was typed at plex.tv/link, else null (ask again in a few seconds). */
    fun poll(pin: Pin): String? {
        val a = web.send("GET", "$tv/api/v2/pins/${pin.id}?code=${URLEncoder.encode(pin.code, "UTF-8")}", headers(), null)
        if (a.code == 404) throw SiteError("The code ran out. Get a new one.", 404, res = R.string.plex_err_timeout)
        if (a.code !in 200..299) return null
        return obj(a).optString("authToken").takeIf { it.isNotEmpty() && it != "null" }
    }

    fun servers(token: String): List<Server> {
        val a = web.send("GET", "$tv/api/v2/resources?includeHttps=1&includeRelay=1", headers(token), null)
        if (a.code == 401) throw SiteError("Plex didn't accept the sign-in. Sign in again.", 401, auth = true, res = R.string.err_plex_signin)
        if (a.code !in 200..299) throw SiteError("plex.tv answered ${a.code}.", a.code, retry = true, res = R.string.err_site_code, args = *arrayOf<Any>("plex.tv", a.code))
        val arr = try { JSONArray(a.text) } catch (_: JSONException) { throw SiteError("plex.tv sent something AniBox can't read.", res = R.string.err_plextv_unreadable) }
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            .filter { it.optString("provides").split(',').contains("server") }
            .map { r ->
                val cons = r.optJSONArray("connections") ?: JSONArray()
                val list = (0 until cons.length()).mapNotNull { cons.optJSONObject(it) }
                    .filter { !it.optBoolean("IPv6") }
                    // home addresses first, then remote, then the relay (all https: the app sends no plain HTTP
                    // beyond this device's own 127.0.0.1, which the caller tries first)
                    .sortedBy { c -> if (c.optBoolean("relay")) 2 else if (c.optBoolean("local")) 0 else 1 }
                    .mapNotNull { c -> c.optString("uri").ifEmpty { null } }
                    .distinct()
                Server(r.optString("name"), r.optString("accessToken").ifEmpty { token }, list, r.optBoolean("owned"))
            }
    }

    private fun obj(a: Answer): JSONObject = try { JSONObject(a.text) } catch (_: JSONException) { throw SiteError("plex.tv sent something AniBox can't read.", res = R.string.err_plextv_unreadable) }

    companion object {
        const val PLEX_TV = "https://plex.tv"
        const val PRODUCT = "AniBox on Android"
    }
}

/** One Plex Media Server, reached at [base] with [token]. */
class PlexServer(val base: String, private val token: String, private val clientId: String, private val web: Transport = Web) {
    data class Section(val key: String, val title: String, val type: String, val agent: String, val locations: List<String>) {
        /** The old plug-in agents (Fribb's MyAnimeList, HAMA …): their libraries are never asked to scan or change. */
        val legacy: Boolean get() = !agent.startsWith("tv.plex.agents.") && agent != "com.plexapp.agents.none"
    }
    data class PlexEpisode(val ratingKey: String, val section: String, val file: String, val viewed: Boolean)

    private fun get(path: String): JSONObject {
        val sep = if ('?' in path) '&' else '?'
        // 0.64.0: no token = Plex's "allowed without auth" networks (127.0.0.1 on the Shield)
        val auth = if (token.isEmpty()) "" else "${sep}X-Plex-Token=${URLEncoder.encode(token, "UTF-8")}"
        val a = web.send("GET", "$base$path$auth", mapOf("Accept" to "application/json", "X-Plex-Client-Identifier" to clientId), null)
        if (a.code == 401) throw SiteError("Plex didn't accept the sign-in. Sign in again.", 401, auth = true, res = R.string.err_plex_signin)
        if (a.code !in 200..299) throw SiteError("Plex answered ${a.code}.", a.code, retry = a.code >= 500, res = R.string.err_site_code, args = *arrayOf<Any>("Plex", a.code))
        return try { JSONObject(a.text).optJSONObject("MediaContainer") ?: JSONObject() } catch (_: JSONException) { throw SiteError("Plex sent something AniBox can't read.", res = R.string.err_plex_unreadable) }
    }

    @Throws(IOException::class)
    fun identity(): String = get("/identity").optString("machineIdentifier")

    /**
     * 0.72.0 (gap review G10, the plan's "Plex 720p away from home"): Plex's own converted stream of [ratingKey] as HLS
     * at most [height] lines and [kbps], the subtitles Plex picks burned in (mpv plays it like any address).
     */
    fun streamUrl(ratingKey: String, height: Int, kbps: Int, session: String): String {
        val q = linkedMapOf(
            "path" to "/library/metadata/$ratingKey", "mediaIndex" to "0", "partIndex" to "0", "protocol" to "hls",
            "fastSeek" to "1", "directPlay" to "0", "directStream" to "1", "directStreamAudio" to "1",
            "videoResolution" to "${height * 16 / 9}x$height", "maxVideoBitrate" to kbps.toString(), "videoQuality" to "100",
            "subtitles" to "burn", "subtitleSize" to "100", "audioBoost" to "100", "location" to "wan", "session" to session,
            "X-Plex-Session-Identifier" to session, "X-Plex-Client-Identifier" to clientId, "X-Plex-Product" to PlexLink.PRODUCT,
            "X-Plex-Platform" to "Android", "X-Plex-Device" to "Android", "X-Plex-Client-Profile-Name" to "generic",
        )
        if (token.isNotEmpty()) q["X-Plex-Token"] = token
        return "$base/video/:/transcode/universal/start.m3u8?" + q.entries.joinToString("&") { (k, v) -> "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}" }
    }

    fun sections(): List<Section> {
        val dirs = get("/library/sections").optJSONArray("Directory") ?: JSONArray()
        return (0 until dirs.length()).mapNotNull { dirs.optJSONObject(it) }.map { d ->
            val loc = d.optJSONArray("Location") ?: JSONArray()
            Section(d.optString("key"), d.optString("title"), d.optString("type"), d.optString("agent"),
                (0 until loc.length()).mapNotNull { loc.optJSONObject(it)?.optString("path") })
        }
    }

    /** Every episode of a TV library with its first file, 500 at a time (0.72.0: [type] 1 = a film library's films). */
    fun episodes(section: Section, type: Int = 4): List<PlexEpisode> {
        val out = ArrayList<PlexEpisode>()
        var start = 0
        while (true) {
            val c = get("/library/sections/${section.key}/all?type=$type&X-Plex-Container-Start=$start&X-Plex-Container-Size=500")
            val items = c.optJSONArray("Metadata") ?: JSONArray()
            for (i in 0 until items.length()) {
                val m = items.optJSONObject(i) ?: continue
                val file = m.optJSONArray("Media")?.optJSONObject(0)?.optJSONArray("Part")?.optJSONObject(0)?.optString("file").orEmpty()
                if (file.isNotEmpty()) out += PlexEpisode(m.optString("ratingKey"), section.key, file, m.optInt("viewCount", 0) > 0)
            }
            val total = c.optInt("totalSize", c.optInt("size", 0))
            start += items.length()
            if (items.length() == 0 || start >= total) break
        }
        return out
    }

    /** 0.64.0: a film or series Plex matched online (title, year, summary, genres, its poster's path on this server). */
    data class Info(val key: String, val title: String, val year: Int?, val summary: String, val genres: List<String>, val thumb: String)

    private fun info(m: JSONObject): Info? {
        val guid = m.optString("guid")
        // not matched by Plex (local:// = Plex Personal Media / nothing found): nothing worth taking
        if (guid.isEmpty() || guid.startsWith("local://") || guid.startsWith("com.plexapp.agents.none")) return null
        val g = m.optJSONArray("Genre") ?: JSONArray()
        return Info(m.optString("ratingKey"), m.optString("title"), m.optInt("year", 0).takeIf { it > 0 }, m.optString("summary"),
            (0 until g.length()).mapNotNull { g.optJSONObject(it)?.optString("tag")?.takeIf { t -> t.isNotBlank() } },
            m.optString("thumb").takeIf { it.startsWith("/library/") }.orEmpty())
    }

    private fun all(section: Section, type: Int, each: (JSONObject) -> Unit) {
        var start = 0
        while (true) {
            val c = get("/library/sections/${section.key}/all?type=$type&X-Plex-Container-Start=$start&X-Plex-Container-Size=500")
            val items = c.optJSONArray("Metadata") ?: JSONArray()
            for (i in 0 until items.length()) items.optJSONObject(i)?.let(each)
            val total = c.optInt("totalSize", c.optInt("size", 0))
            start += items.length()
            if (items.length() == 0 || start >= total) break
        }
    }

    /**
     * 0.64.0 (user: "why not pull their data from the plex metadata on the shield"): every video file of a movie
     * library (PlexMatch.tail) -> its film, and every episode file of a show library -> its series. Read only.
     */
    fun infoByFile(section: Section): Map<String, Info> {
        val out = HashMap<String, Info>()
        fun file(m: JSONObject) = m.optJSONArray("Media")?.optJSONObject(0)?.optJSONArray("Part")?.optJSONObject(0)?.optString("file").orEmpty()
        when (section.type) {
            "movie" -> all(section, 1) { m -> val f = file(m); if (f.isNotEmpty()) info(m)?.let { out[PlexMatch.tail(f)] = it } }
            "show" -> {
                val shows = HashMap<String, Info>()
                all(section, 2) { m -> info(m)?.let { shows[it.key] = it } }
                if (shows.isNotEmpty()) all(section, 4) { m ->
                    val f = file(m)
                    if (f.isNotEmpty()) shows[m.optString("grandparentRatingKey")]?.let { out[PlexMatch.tail(f)] = it }
                }
            }
        }
        return out
    }

    /** A poster from this server ([thumb] = "/library/metadata/…/thumb/…"), at most [limit] bytes, or null. */
    fun picture(thumb: String, limit: Int = 15_000_000): ByteArray? {
        if (!thumb.startsWith("/library/")) return null
        val sep = if ('?' in thumb) '&' else '?'
        val url = base + thumb + if (token.isEmpty()) "" else "${sep}X-Plex-Token=${URLEncoder.encode(token, "UTF-8")}"
        val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 20_000
        c.setRequestProperty("X-Plex-Client-Identifier", clientId)
        return try {
            if (c.responseCode != 200) null else c.inputStream.use { it.readBytes() }.takeIf { it.size in 1..limit }
        } catch (_: IOException) {
            null
        } finally {
            c.disconnect()
        }
    }

    fun scrobble(ratingKey: String) {
        get("/:/scrobble?key=${URLEncoder.encode(ratingKey, "UTF-8")}&identifier=com.plexapp.plugins.library")
    }

    /** "Scan Library Files" for one folder only. */
    fun scanFolder(section: Section, folder: String) {
        get("/library/sections/${section.key}/refresh?path=${URLEncoder.encode(folder, "UTF-8")}")
    }
}

/** 0.64.0: [PlexServer] as the library scan's fallback for films and series not found online. */
class PlexHomeInfo(private val px: PlexServer) : io.github.patschgoo.anibox.home.HomeEngine.PlexInfo {
    override fun byFile(folders: Set<String>): Map<String, PlexServer.Info> {
        val out = HashMap<String, PlexServer.Info>()
        for (sec in px.sections()) {
            if (sec.type != "movie" && sec.type != "show") continue
            val names = sec.locations.map { it.replace('\\', '/').trimEnd('/').substringAfterLast('/').lowercase() }
            if (names.none { it in folders }) continue
            out.putAll(px.infoByFile(sec))
        }
        return out
    }

    override fun picture(thumb: String): ByteArray? = px.picture(thumb)
}

/** Plex's file paths next to AniBox's episodes: matched by the last three parts (library folder, show folder, file). */
object PlexMatch {
    fun tail(path: String, parts: Int = 3): String =
        path.replace('\\', '/').split('/').filter { it.isNotEmpty() }.takeLast(parts).joinToString("/").lowercase()

    data class Plan(val toAniBox: List<String>, val toPlex: List<PlexServer.PlexEpisode>, val matched: Int)

    /**
     * [episodes]: AniBox episode key -> its path (anything ending in library/show/file). [watched]: keys watched
     * in AniBox; [unmarked]: un-marked by hand (never marked again from Plex). [skipToPlex]: keys whose show is
     * locked or asks first (nothing is written to Plex for them). [legacy]: sections never written to.
     * Marks only ever go on, never off.
     */
    fun plan(
        plex: List<PlexServer.PlexEpisode>,
        episodes: Map<String, String>,
        watched: Set<String>,
        unmarked: Set<String>,
        skipToPlex: Set<String>,
        legacy: Set<String>,
    ): Plan {
        val byTail = HashMap<String, MutableList<String>>()
        for ((key, path) in episodes) byTail.getOrPut(tail(path)) { ArrayList(1) } += key
        val toAniBox = LinkedHashSet<String>()
        val toPlex = ArrayList<PlexServer.PlexEpisode>()
        var matched = 0
        for (p in plex) {
            val keys = byTail[tail(p.file)]?.takeIf { it.size == 1 } ?: continue // twice the same tail: leave it
            val key = keys.first()
            matched++
            if (p.viewed && key !in watched && key !in unmarked) toAniBox += key
            if (!p.viewed && key in watched && key !in skipToPlex && p.section !in legacy) toPlex += p
        }
        return Plan(toAniBox.toList(), toPlex, matched)
    }
}
