package io.github.patschgoo.anibox.lists

import io.github.patschgoo.anibox.R
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.SecureRandom

/** One HTTP answer. */
data class Answer(val code: Int, val text: String, val headers: Map<String, String> = emptyMap())

/** How the sites are asked (a fake in the tests). */
fun interface Transport {
    @Throws(IOException::class)
    fun send(method: String, url: String, headers: Map<String, String>, body: String?): Answer
}

/** Plain HttpURLConnection (Android's allows PATCH, which MyAnimeList needs). */
object Web : Transport {
    const val AGENT = "AniBox for Android"

    override fun send(method: String, url: String, headers: Map<String, String>, body: String?): Answer {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        c.instanceFollowRedirects = true
        c.requestMethod = method
        c.setRequestProperty("User-Agent", AGENT)
        headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
        try {
            if (body != null) {
                c.doOutput = true
                c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = c.responseCode
            val stream = if (code >= 400) c.errorStream else c.inputStream
            val text = stream?.use { s -> String(s.readBytes().let { if (it.size > 8_000_000) throw IOException("Answer too big") else it }, Charsets.UTF_8) } ?: ""
            val h = c.headerFields.filterKeys { it != null }.mapValues { it.value.firstOrNull().orEmpty() }.mapKeys { it.key.lowercase() }
            return Answer(code, text, h)
        } finally {
            c.disconnect()
        }
    }
}

/** A site said no or couldn't be reached. [auth]: the sign-in is gone (sign in again). */
/** [res]/[args]: the same text as a string resource (review UX-012): [shown] is what the screen says, [message] stays English for the log. */
class SiteError(message: String, val code: Int = 0, val auth: Boolean = false, val retry: Boolean = false,
                private val res: Int = 0, private vararg val args: Any) : IOException(message) {
    val shown: String get() = io.github.patschgoo.anibox.ui.Txt.shown(res, message.orEmpty(), *args)
}

/** A sign-in: the key to your list (never your password). [expires] in milliseconds, 0 = unknown. */
data class Token(val access: String, val refresh: String = "", val expires: Long = 0L, val user: String = "")

/**
 * Your list entry for one show, the same on both sites: [status] is watching, completed, on_hold, dropped or
 * plan_to_watch; [score] 0–10 on MyAnimeList, 0–100 on AniList; [episodes] the show's count (null = unknown).
 */
data class Entry(
    val status: String,
    val progress: Int,
    val episodes: Int? = null,
    val rewatching: Boolean = false,
    val repeat: Int = 0,
    val score: Int = 0,
    /** AniList's own id of the show (needed to save), "" on MyAnimeList. */
    val siteId: String = "",
)

/** What to send: only the fields that change. */
data class Change(val status: String? = null, val progress: Int? = null, val rewatching: Boolean? = null, val repeat: Int? = null, val score: Int? = null)

/** The rule the PC follows too (listsync.py): watched episodes only ever count up; nothing is removed. */
object Rules {
    const val WATCHING = "watching"
    const val COMPLETED = "completed"
    val STATUSES = listOf("watching", "completed", "on_hold", "dropped", "plan_to_watch")

    /**
     * Episode [number] was just watched. Null: nothing to send (already that far, or finished and not a rewatch).
     * A new entry starts as Watching; reaching the last episode finishes it (and ends a rewatch with one more repeat).
     */
    fun watched(have: Entry?, number: Int, total: Int?): Change? {
        if (number <= 0) return null
        val done = total != null && total > 0 && number >= total
        if (have == null) return Change(status = if (done) COMPLETED else WATCHING, progress = number)
        if (have.status == COMPLETED && !have.rewatching) return null
        if (have.rewatching) {
            if (number <= have.progress && !done) return null
            return if (done) Change(status = COMPLETED, progress = number, rewatching = false, repeat = have.repeat + 1)
            else Change(progress = number)
        }
        if (number <= have.progress) return null
        return Change(status = if (done) COMPLETED else if (have.status == "plan_to_watch" || have.status == "on_hold") WATCHING else null, progress = number)
    }
}

interface ListSite {
    val key: String
    val name: String
    @Throws(IOException::class)
    fun entry(mal: String, token: Token): Pair<Entry?, Int?>
    @Throws(IOException::class)
    fun save(mal: String, token: Token, have: Entry?, change: Change)
    @Throws(IOException::class)
    fun me(token: Token): String
    /** MyAnimeList ids of your Plan to watch entries (for "Now on your services"). */
    @Throws(IOException::class)
    fun planned(token: Token): List<String> = emptyList()
}

private fun form(map: Map<String, String>): String = map.entries.joinToString("&") { URLEncoder.encode(it.key, "UTF-8") + "=" + URLEncoder.encode(it.value, "UTF-8") }

private fun json(a: Answer, site: String): JSONObject = try {
    JSONObject(a.text)
} catch (_: JSONException) {
    throw SiteError("$site sent something AniBox can't read (${a.code}).", a.code, res = R.string.err_site_unreadable_code, args = *arrayOf<Any>(site, a.code))
}

private fun check(a: Answer, site: String) {
    when {
        a.code in 200..299 -> return
        a.code == 401 || a.code == 403 -> throw SiteError("$site didn't accept the sign-in. Sign in again.", a.code, auth = true)
        a.code == 429 || a.code >= 500 -> throw SiteError("$site is busy right now.", a.code, retry = true)
        else -> throw SiteError("$site answered ${a.code}.", a.code, res = R.string.err_site_code, args = *arrayOf<Any>(site, a.code))
    }
}

/** MyAnimeList's official API v2 with your own app's Client ID (PKCE "plain", like the PC). */
class Mal(private val web: Transport = Web, private val api: String = API, private val auth: String = AUTH) : ListSite {
    override val key = "mal"
    override val name = "MyAnimeList"

    fun authorizeUrl(clientId: String, verifier: String, state: String): String =
        "$auth/authorize?" + form(mapOf("response_type" to "code", "client_id" to clientId, "code_challenge" to verifier, "code_challenge_method" to "plain", "state" to state))

    fun exchange(clientId: String, code: String, verifier: String): Token =
        token(mapOf("client_id" to clientId, "grant_type" to "authorization_code", "code" to code, "code_verifier" to verifier))

    fun refresh(clientId: String, t: Token): Token = token(mapOf("client_id" to clientId, "grant_type" to "refresh_token", "refresh_token" to t.refresh)).copy(user = t.user)

    private fun token(f: Map<String, String>): Token {
        val a = web.send("POST", "$auth/token", mapOf("Content-Type" to "application/x-www-form-urlencoded"), form(f))
        if (a.code == 400 || a.code == 401) throw SiteError("MyAnimeList didn't accept the sign-in. Check your MyAnimeList app (App Type “other”), then try again.", a.code, auth = true, res = R.string.err_mal_signin)
        check(a, name)
        val o = json(a, name)
        val access = o.optString("access_token")
        if (access.isEmpty()) throw SiteError("MyAnimeList didn't send a sign-in.", auth = true, res = R.string.err_mal_no_signin)
        return Token(access, o.optString("refresh_token"), System.currentTimeMillis() + o.optLong("expires_in", 0) * 1000)
    }

    private fun bearer(t: Token) = mapOf("Authorization" to "Bearer ${t.access}")

    override fun me(token: Token): String {
        val a = web.send("GET", "$api/users/@me", bearer(token), null)
        check(a, name)
        return json(a, name).optString("name")
    }

    override fun planned(token: Token): List<String> {
        val a = web.send("GET", "$api/users/@me/animelist?status=plan_to_watch&limit=1000&fields=id", bearer(token), null)
        check(a, name)
        val d = json(a, name).optJSONArray("data") ?: return emptyList()
        return (0 until d.length()).mapNotNull { d.optJSONObject(it)?.optJSONObject("node")?.optLong("id")?.takeIf { n -> n > 0 }?.toString() }
    }

    override fun entry(mal: String, token: Token): Pair<Entry?, Int?> {
        val fields = "num_episodes,my_list_status{status,num_episodes_watched,is_rewatching,num_times_rewatched,score}"
        val a = web.send("GET", "$api/anime/${mal.toLong()}?fields=" + URLEncoder.encode(fields, "UTF-8"), bearer(token), null)
        if (a.code == 404) return null to null
        check(a, name)
        val o = json(a, name)
        val total = o.optInt("num_episodes", 0).takeIf { it > 0 }
        val s = o.optJSONObject("my_list_status") ?: return null to total
        if (s.optString("status").isEmpty()) return null to total
        return Entry(
            status = s.optString("status"), progress = s.optInt("num_episodes_watched"), episodes = total,
            rewatching = s.optBoolean("is_rewatching"), repeat = s.optInt("num_times_rewatched"), score = s.optInt("score"),
        ) to total
    }

    override fun save(mal: String, token: Token, have: Entry?, change: Change) {
        val f = LinkedHashMap<String, String>()
        change.status?.let { f["status"] = it }
        change.progress?.let { f["num_watched_episodes"] = it.toString() }
        change.rewatching?.let { f["is_rewatching"] = it.toString() }
        change.repeat?.let { f["num_times_rewatched"] = it.toString() }
        change.score?.let { f["score"] = it.coerceIn(0, 10).toString() }
        if (f.isEmpty()) return
        val a = web.send("PATCH", "$api/anime/${mal.toLong()}/my_list_status", bearer(token) + ("Content-Type" to "application/x-www-form-urlencoded"), form(f))
        check(a, name)
    }

    companion object {
        const val API = "https://api.myanimelist.net/v2"
        const val AUTH = "https://myanimelist.net/v1/oauth2"
        private val random = SecureRandom()
        private const val CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

        /** 128 characters from the allowed set (MyAnimeList takes only "plain", so it's the challenge too). */
        fun verifier(): String = (1..128).map { CHARS[random.nextInt(CHARS.length)] }.joinToString("")
    }
}

/** AniList's GraphQL API; the sign-in token comes back in the address (implicit grant). */
class AniList(private val web: Transport = Web, private val api: String = API, private val auth: String = AUTH) : ListSite {
    override val key = "anilist"
    override val name = "AniList"

    fun authorizeUrl(clientId: String): String = "$auth/authorize?" + form(mapOf("client_id" to clientId, "response_type" to "token"))

    private fun post(query: String, vars: JSONObject, token: Token?): JSONObject {
        val h = mutableMapOf("Content-Type" to "application/json", "Accept" to "application/json")
        token?.let { h["Authorization"] = "Bearer ${it.access}" }
        val a = web.send("POST", api, h, JSONObject().put("query", query).put("variables", vars).toString())
        val o = try { JSONObject(a.text) } catch (_: JSONException) { null }
        val err = o?.optJSONArray("errors")?.optJSONObject(0)
        if (err != null && o.optJSONObject("data")?.let { d -> d.keys().asSequence().any { !d.isNull(it) } } != true) {
            val status = err.optInt("status", a.code)
            if (status == 404) throw SiteError("Not found.", 404)
            if (status == 401 || a.code == 401) throw SiteError("AniList didn't accept the sign-in. Sign in again.", 401, auth = true)
            throw SiteError(err.optString("message").ifEmpty { "AniList answered with an error." }, status, retry = status == 429 || status >= 500)
        }
        check(a, name)
        return o?.optJSONObject("data") ?: JSONObject()
    }

    override fun me(token: Token): String = post("query { Viewer { id name } }", JSONObject(), token).optJSONObject("Viewer")?.optString("name").orEmpty()

    override fun planned(token: Token): List<String> {
        val id = post("query { Viewer { id } }", JSONObject(), token).optJSONObject("Viewer")?.optLong("id")?.takeIf { it > 0 } ?: return emptyList()
        val q = "query (\$u: Int) { MediaListCollection(userId: \$u, type: ANIME, status: PLANNING) { lists { entries { media { idMal } } } } }"
        val lists = post(q, JSONObject().put("u", id), token).optJSONObject("MediaListCollection")?.optJSONArray("lists") ?: return emptyList()
        val out = ArrayList<String>()
        for (i in 0 until lists.length()) {
            val e = lists.optJSONObject(i)?.optJSONArray("entries") ?: continue
            for (j in 0 until e.length()) e.optJSONObject(j)?.optJSONObject("media")?.optLong("idMal")?.takeIf { it > 0 }?.let { out += it.toString() }
        }
        return out
    }

    override fun entry(mal: String, token: Token): Pair<Entry?, Int?> {
        val q = "query (\$mal: Int) { Media(idMal: \$mal, type: ANIME) { id episodes mediaListEntry { status progress repeat score(format: POINT_100) } } }"
        val m = try {
            post(q, JSONObject().put("mal", mal.toLong()), token).optJSONObject("Media")
        } catch (e: SiteError) {
            if (e.code == 404) return null to null
            throw e
        } ?: return null to null
        val total = m.optInt("episodes", 0).takeIf { it > 0 }
        val id = m.optLong("id").toString()
        val r = m.optJSONObject("mediaListEntry") ?: return null to total
        val status = r.optString("status")
        return Entry(
            status = FROM[status] ?: Rules.WATCHING, progress = r.optInt("progress"), episodes = total,
            rewatching = status == "REPEATING", repeat = r.optInt("repeat"), score = r.optInt("score"), siteId = id,
        ) to total
    }

    /** AniList's own id for a MyAnimeList id (to add a show that isn't on your list yet). */
    fun mediaId(mal: String, token: Token): String? = try {
        post("query (\$mal: Int) { Media(idMal: \$mal, type: ANIME) { id } }", JSONObject().put("mal", mal.toLong()), token)
            .optJSONObject("Media")?.optLong("id")?.takeIf { it > 0 }?.toString()
    } catch (e: SiteError) {
        if (e.code == 404) null else throw e
    }

    override fun save(mal: String, token: Token, have: Entry?, change: Change) {
        val id = have?.siteId?.ifEmpty { null } ?: mediaId(mal, token) ?: throw SiteError("AniList doesn't have this show.", 404, res = R.string.err_anilist_missing)
        val v = JSONObject().put("media", id.toLong())
        val status = when {
            change.rewatching == true -> "REPEATING"
            change.status != null -> TO.getValue(change.status)
            have?.rewatching == true && change.rewatching != false -> "REPEATING"
            else -> null
        }
        status?.let { v.put("status", it) }
        change.progress?.let { v.put("progress", it) }
        change.repeat?.let { v.put("repeat", it) }
        change.score?.let { v.put("scoreRaw", it.coerceIn(0, 100)) }
        post(
            "mutation (\$media: Int, \$status: MediaListStatus, \$progress: Int, \$repeat: Int, \$scoreRaw: Int) { SaveMediaListEntry(mediaId: \$media, status: \$status, progress: \$progress, repeat: \$repeat, scoreRaw: \$scoreRaw) { id } }",
            v, token,
        )
    }

    companion object {
        const val API = "https://graphql.anilist.co"
        const val AUTH = "https://anilist.co/api/v2/oauth"
        val FROM = mapOf("CURRENT" to "watching", "REPEATING" to "watching", "COMPLETED" to "completed", "PAUSED" to "on_hold", "DROPPED" to "dropped", "PLANNING" to "plan_to_watch")
        val TO = mapOf("watching" to "CURRENT", "completed" to "COMPLETED", "on_hold" to "PAUSED", "dropped" to "DROPPED", "plan_to_watch" to "PLANNING")
    }
}

/** What came back after signing in on the phone: the address the browser ended up on (or just the code/token). */
object Pasted {
    fun malCode(text: String, state: String): String? {
        val t = text.trim()
        val q = t.substringAfter('?', t).substringBefore('#')
        val params = q.split('&').mapNotNull { p -> p.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to java.net.URLDecoder.decode(it[1], "UTF-8") } }.toMap()
        if (params.isEmpty()) return t.takeIf { it.matches(Regex("^[A-Za-z0-9._~-]{20,}$")) }
        if (params["state"] != null && params["state"] != state) return null
        return params["code"]
    }

    fun anilistToken(text: String): Token? {
        val t = text.trim()
        val frag = t.substringAfter('#', t)
        val params = frag.split('&').mapNotNull { p -> p.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to java.net.URLDecoder.decode(it[1], "UTF-8") } }.toMap()
        val access = params["access_token"] ?: t.takeIf { it.length > 100 && !it.contains(' ') && !it.contains('/') } ?: return null
        val expires = params["expires_in"]?.toLongOrNull()?.let { System.currentTimeMillis() + it * 1000 } ?: 0L
        return Token(access, expires = expires)
    }
}
