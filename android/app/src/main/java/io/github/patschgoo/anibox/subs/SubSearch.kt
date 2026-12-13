package io.github.patschgoo.anibox.subs

import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.lists.Answer
import io.github.patschgoo.anibox.lists.Transport
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder

/*
 * Subtitles online, the same two sites as the PC (app/anibox/subsearch.py), with your own free keys:
 * - Jimaku (jimaku.cc): Japanese subtitles for anime; `Authorization: <key>`.
 * - OpenSubtitles (api.opensubtitles.com, REST v1): `Api-Key`; downloads need your free account too (POST /login).
 * Nothing is sent until you search; then only the show's AniList number or title and the episode number go out.
 */

/** One subtitle file a site offers. [id] = OpenSubtitles' file id (0 for Jimaku), [url] = Jimaku's download. */
data class SubResult(
    val provider: String,
    val name: String,
    val lang: String,
    val format: String,
    val title: String = "",
    val downloads: Int = 0,
    val id: Int = 0,
    val url: String = "",
    val note: String = "",
)

/** A problem in words. [reason]: no_key, login, limit, busy, nothing, server. */
/** [res]/[args]: the same text as a string resource (review UX-012): [shown] is what the screen says, [message] stays English for the log. */
class SubError(message: String, val reason: String = "server", private val res: Int = 0, private vararg val args: Any) : IOException(message) {
    val shown: String get() = io.github.patschgoo.anibox.ui.Txt.shown(res, message.orEmpty(), *args)
}

object SubSites {
    const val JIMAKU = "https://jimaku.cc"
    const val OPENSUBTITLES = "https://api.opensubtitles.com/api/v1"
    val SUB_EXTS = setOf("srt", "ass", "ssa", "vtt")
    const val AGENT = "AniBox for Android"

    fun ext(name: String): String = name.substringAfterLast('.', "").lowercase()

    internal fun enc(v: String) = URLEncoder.encode(v, "UTF-8")

    internal fun json(text: String): Any? = try {
        val t = text.trim()
        when {
            t.startsWith("[") -> JSONArray(t)
            t.startsWith("{") -> JSONObject(t)
            else -> null
        }
    } catch (_: Exception) { null }
}

class Jimaku(private val key: String, private val web: Transport, private val base: String = SubSites.JIMAKU) {
    init { if (key.isBlank()) throw SubError("Jimaku needs your free API key.", "no_key", R.string.err_jimaku_key) }

    private fun headers() = mapOf("Authorization" to key.trim(), "User-Agent" to SubSites.AGENT, "Accept" to "application/json")

    private fun get(path: String): Any? {
        val a = web.send("GET", base + path, headers(), null)
        return when (a.code) {
            200 -> SubSites.json(a.text)
            401 -> throw SubError("Jimaku didn't take the API key.", "no_key", R.string.err_jimaku_key_bad)
            429 -> throw SubError("Jimaku is busy. Try again in a moment.", "busy", R.string.err_jimaku_busy)
            404 -> null
            else -> throw SubError("Jimaku answered with an error (${a.code}).", "server", R.string.err_jimaku_code, a.code)
        }
    }

    fun search(anilistId: String?, query: String, episode: Int?): List<SubResult> {
        var entries = (anilistId?.toIntOrNull()?.let { get("/api/entries/search?anime=true&anilist_id=$it") } as? JSONArray)
        if ((entries == null || entries.length() == 0) && query.isNotBlank()) {
            entries = get("/api/entries/search?anime=true&query=" + SubSites.enc(query)) as? JSONArray
        }
        if (entries == null || entries.length() == 0) throw SubError("Jimaku has nothing for this show.", "nothing", R.string.err_jimaku_show)
        val out = ArrayList<SubResult>()
        for (i in 0 until minOf(3, entries.length())) {
            val e = entries.optJSONObject(i) ?: continue
            val id = e.optInt("id", 0).takeIf { it > 0 } ?: continue
            val files = get("/api/entries/$id/files" + (episode?.let { "?episode=$it" } ?: "")) as? JSONArray ?: continue
            val title = e.optString("english_name").ifEmpty { e.optString("name") }
            for (j in 0 until files.length()) {
                val f = files.optJSONObject(j) ?: continue
                val name = f.optString("name"); val url = f.optString("url")
                if (name.isEmpty() || url.isEmpty()) continue
                val ext = SubSites.ext(name)
                if (ext !in SubSites.SUB_EXTS || !own(url)) continue // archives and other hosts: not for this device
                out += SubResult("jimaku", name, "ja", ext, title, url = url)
            }
            if (out.isNotEmpty()) break
        }
        if (out.isEmpty()) throw SubError("Jimaku has no files for this episode.", "nothing", R.string.err_jimaku_episode)
        return out
    }

    fun own(url: String): Boolean = try {
        val u = java.net.URL(url); val b = java.net.URL(base) // URL, not URI: a file name may hold spaces
        (u.protocol == "https" || u.protocol == b.protocol) && u.authority == b.authority
    } catch (_: Exception) { false }

    fun fetch(r: SubResult): String {
        if (!own(r.url)) throw SubError("That download isn't on jimaku.cc.", "server", R.string.err_jimaku_elsewhere)
        val a = web.send("GET", r.url, headers(), null)
        if (a.code != 200) throw SubError("The download from Jimaku failed (${a.code}).", "server", R.string.err_jimaku_download, a.code)
        return a.text
    }
}

class OpenSubtitles(
    private val key: String,
    private val user: String,
    private val password: String,
    private val web: Transport,
    private val base: String = SubSites.OPENSUBTITLES,
) {
    init { if (key.isBlank()) throw SubError("OpenSubtitles needs your free API key.", "no_key", R.string.err_os_key) }

    private fun headers(token: String = "") = buildMap {
        put("Api-Key", key.trim()); put("User-Agent", SubSites.AGENT); put("Accept", "application/json")
        put("Content-Type", "application/json")
        if (token.isNotEmpty()) put("Authorization", "Bearer $token")
    }

    private fun call(method: String, url: String, body: JSONObject? = null, token: String = "", login: Boolean = false, download: Boolean = false): JSONObject {
        val a: Answer = web.send(method, url, headers(token), body?.toString())
        val o = SubSites.json(a.text) as? JSONObject
        if (a.code in 200..299 && o != null) return o
        if (download && (a.code == 406 || (o != null && o.has("remaining") && o.optInt("remaining") < 0)))
            throw SubError("You reached today's OpenSubtitles download limit. Try again tomorrow.", "limit", R.string.err_os_limit)
        throw when (a.code) {
            401 -> if (login) SubError("OpenSubtitles didn't take the user name or password.", "login", R.string.err_os_login_bad).also { tokens.remove(user) }
                   else SubError("OpenSubtitles wants you to sign in again.", "login", R.string.err_os_login_again).also { tokens.remove(user) }
            403 -> SubError("OpenSubtitles didn't take the API key.", "no_key", R.string.err_os_key_bad)
            429 -> SubError("OpenSubtitles is busy. Try again in a moment.", "busy", R.string.err_os_busy)
            404 -> SubError("OpenSubtitles found nothing.", "nothing", R.string.err_os_nothing)
            else -> SubError("OpenSubtitles answered with an error (${a.code}).", "server", R.string.err_os_code, a.code)
        }
    }

    /** Sorted and lower case, as the API asks (else it answers with a redirect). */
    fun searchUrl(params: Map<String, String?>): String = base + "/subtitles?" + params
        .filterValues { !it.isNullOrEmpty() }
        .map { (k, v) -> k.lowercase() to v!!.lowercase() }
        .sortedWith(compareBy({ it.first }, { it.second }))
        .joinToString("&") { (k, v) -> SubSites.enc(k) + "=" + SubSites.enc(v) }

    fun search(query: String, episode: Int?, season: Int?, languages: List<String>): List<SubResult> {
        val langs = languages.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSortedSet().joinToString(",")
        val o = try {
            call("GET", searchUrl(mapOf("query" to query, "episode_number" to episode?.toString(), "season_number" to season?.toString(),
                "languages" to langs, "type" to if (episode != null) "episode" else "")))
        } catch (e: SubError) {
            if (e.reason == "nothing") throw SubError("OpenSubtitles has nothing for this episode in your languages.", "nothing", R.string.err_os_episode) else throw e
        }
        val out = results(o).sortedByDescending { it.downloads }.take(60)
        if (out.isEmpty()) throw SubError("OpenSubtitles has nothing for this episode in your languages.", "nothing", R.string.err_os_episode)
        return out
    }

    fun results(o: JSONObject): List<SubResult> {
        val data = o.optJSONArray("data") ?: return emptyList()
        val seen = HashSet<Int>()
        val out = ArrayList<SubResult>()
        for (i in 0 until data.length()) {
            val a = data.optJSONObject(i)?.optJSONObject("attributes") ?: continue
            val f = a.optJSONArray("files")?.optJSONObject(0) ?: continue
            val fid = f.optInt("file_id", 0).takeIf { it > 0 } ?: continue
            if (!seen.add(fid)) continue
            val feat = a.optJSONObject("feature_details")
            val notes = listOfNotNull(
                if (a.optBoolean("machine_translated") || a.optBoolean("ai_translated")) "machine translated" else null,
                if (a.optBoolean("hearing_impaired")) "for the hearing impaired" else null,
                if (a.optBoolean("foreign_parts_only")) "foreign parts only" else null,
            )
            out += SubResult(
                "opensubtitles", f.optString("file_name").ifEmpty { a.optString("release") }, a.optString("language").lowercase(), "srt",
                feat?.optString("title")?.ifEmpty { feat.optString("movie_name") }.orEmpty(), a.optInt("download_count", 0), id = fid,
                note = notes.joinToString(", "),
            )
        }
        return out
    }

    fun login(): Pair<String, String> {
        if (user.isBlank() || password.isEmpty()) throw SubError("Downloading from OpenSubtitles needs your free OpenSubtitles account (user name and password).", "login", R.string.err_os_account)
        tokens[user]?.takeIf { System.currentTimeMillis() - it.third < 20 * 3600_000L }?.let { return it.first to it.second }
        val o = call("POST", "$base/login", JSONObject().put("username", user.trim()).put("password", password), login = true)
        val token = o.optString("token").ifEmpty { throw SubError("OpenSubtitles didn't sign you in.", "login", R.string.err_os_signin) }
        var b = base
        val host = o.optString("base_url").trim().trimEnd('/')
        if (host.isNotEmpty() && Regex("(https://)?[a-z0-9.-]+\\.opensubtitles\\.(com|org)(/api/v1)?").matches(host)) {
            b = if (host.startsWith("https://")) host else "https://$host"
            if (!b.endsWith("/api/v1")) b += "/api/v1"
        }
        tokens[user] = Triple(token, b, System.currentTimeMillis())
        return token to b
    }

    fun linkOk(link: String): Boolean = try {
        val u = java.net.URL(link); val host = u.host.orEmpty().lowercase()
        (u.authority == java.net.URL(base).authority && u.protocol in setOf("https", "http")) ||
            (u.protocol == "https" && (host in setOf("opensubtitles.com", "opensubtitles.org") || host.endsWith(".opensubtitles.com") || host.endsWith(".opensubtitles.org")))
    } catch (_: Exception) { false }

    fun fetch(r: SubResult): String {
        val (token, b) = login()
        val o = call("POST", "$b/download", JSONObject().put("file_id", r.id).put("sub_format", "srt"), token = token, download = true)
        val link = o.optString("link")
        if (!linkOk(link)) throw SubError(o.optString("message").ifEmpty { "OpenSubtitles gave no download." }, "server", R.string.err_os_no_download)
        val a = web.send("GET", link, mapOf("User-Agent" to SubSites.AGENT), null)
        if (a.code != 200) throw SubError("The download from OpenSubtitles failed (${a.code}).", "server", R.string.err_os_download, a.code)
        return a.text
    }

    companion object {
        /** user -> (token, server, when): in memory only. */
        private val tokens = java.util.concurrent.ConcurrentHashMap<String, Triple<String, String, Long>>()
    }
}
