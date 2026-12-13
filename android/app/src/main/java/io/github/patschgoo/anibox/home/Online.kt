package io.github.patschgoo.anibox.home

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * The public sites AniBox on the PC also asks, all without an account: AniList (descriptions, genres, studio,
 * English and Japanese titles, banner; 50 shows per question by MyAnimeList number), Wikidata (German titles, one
 * question for all shows) and Kitsu (episode titles). Only MyAnimeList numbers are sent, never folder or file names.
 */
object Online {
    const val ANILIST = "https://graphql.anilist.co"
    const val WIKIDATA = "https://query.wikidata.org/sparql"
    const val KITSU = "https://kitsu.io/api/edge"
    const val AGENT = "AniBox for Android (personal media player; https://github.com/patschgoo/Anibox-App-release)"
    const val BATCH = 50

    val ANILIST_QUERY = """
        query (${'$'}ids: [Int], ${'$'}page: Int) {
          Page(page: ${'$'}page, perPage: 50) {
            pageInfo { hasNextPage }
            media(idMal_in: ${'$'}ids, type: ANIME) {
              id idMal title { english native } description(asHtml: false) genres bannerImage
              studios(isMain: true) { nodes { name } }
            }
          }
        }
    """.trimIndent()

    val WIKIDATA_QUERY = """
        SELECT ?mal ?de WHERE {
          ?item wdt:P4086 ?mal .
          ?item rdfs:label ?de FILTER(LANG(?de) = "de")
        }
    """.trimIndent()

    fun anilistBody(ids: List<String>, page: Int): String =
        JSONObject().put("query", ANILIST_QUERY).put("variables", JSONObject().put("ids", JSONArray(ids.mapNotNull { it.toIntOrNull() })).put("page", page)).toString()

    /** (MyAnimeList id → info, more pages?) from one AniList answer. */
    fun parseAniList(text: String): Pair<Map<String, OnlineInfo>, Boolean> {
        val page = JSONObject(text).optJSONObject("data")?.optJSONObject("Page") ?: throw IOException("AniList answered without data.")
        val out = HashMap<String, OnlineInfo>()
        val media = page.optJSONArray("media") ?: JSONArray()
        for (i in 0 until media.length()) {
            val m = media.optJSONObject(i) ?: continue
            val mal = m.opt("idMal")?.toString()?.takeIf { it.isNotEmpty() && it != "null" } ?: continue
            val title = m.optJSONObject("title")
            val studios = m.optJSONObject("studios")?.optJSONArray("nodes")
            out[mal] = OnlineInfo(
                anilistId = m.opt("id")?.toString().orEmpty(),
                description = description(m.optString("description").takeIf { !m.isNull("description") }.orEmpty()),
                genres = m.optJSONArray("genres")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).ifEmpty { null } } }.orEmpty(),
                studio = studios?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("name")?.ifEmpty { null } } }.orEmpty().joinToString(", "),
                english = title?.takeIf { !it.isNull("english") }?.optString("english").orEmpty(),
                native = title?.takeIf { !it.isNull("native") }?.optString("native").orEmpty(),
                banner = m.takeIf { !it.isNull("bannerImage") }?.optString("bannerImage")?.takeIf { it.startsWith("https://") }.orEmpty(),
            )
        }
        return out to (page.optJSONObject("pageInfo")?.optBoolean("hasNextPage") == true)
    }

    private val tag = Regex("<[^>]+>")

    /** AniList's description as plain text, like the PC (anilistinfo.description). */
    fun description(v: String): String {
        var text = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE).replace(v, "\n")
        text = tag.replace(text, "").replace("&amp;", "&").replace("&quot;", "\"").replace("&#039;", "'").replace("&lt;", "<").replace("&gt;", ">")
        text = Regex("\n{3,}").replace(text.lines().joinToString("\n") { it.trim() }, "\n\n")
        return text.trim().take(6000)
    }

    fun wikidataUrl(): String = "$WIKIDATA?format=json&query=" + URLEncoder.encode(WIKIDATA_QUERY, "UTF-8")

    /** MyAnimeList id → German name, from the one Wikidata answer. */
    fun parseWikidata(text: String): Map<String, String> {
        val rows = JSONObject(text).optJSONObject("results")?.optJSONArray("bindings") ?: return emptyMap()
        val out = HashMap<String, String>()
        for (i in 0 until rows.length()) {
            val r = rows.optJSONObject(i) ?: continue
            val mal = r.optJSONObject("mal")?.optString("value").orEmpty().trim()
            val de = r.optJSONObject("de")?.optString("value").orEmpty().trim()
            if (mal.isNotEmpty() && mal.all { it.isDigit() } && de.isNotEmpty()) out.putIfAbsent(mal, de)
        }
        return out
    }

    fun kitsuMappingUrl(mal: String): String =
        "$KITSU/mappings?filter%5BexternalSite%5D=myanimelist%2Fanime&filter%5BexternalId%5D=$mal&include=item&fields%5Banime%5D=id"

    /** Kitsu's own number for the anime, from the mapping answer. */
    fun parseKitsuMapping(text: String): String? {
        val o = JSONObject(text)
        val inc = o.optJSONArray("included") ?: return null
        for (i in 0 until inc.length()) {
            val e = inc.optJSONObject(i) ?: continue
            if (e.optString("type") == "anime") return e.optString("id").takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
        }
        return null
    }

    const val KITSU_PAGE = 20

    fun kitsuEpisodesUrl(kitsu: String, offset: Int): String =
        "$KITSU/anime/$kitsu/episodes?page%5Blimit%5D=$KITSU_PAGE&page%5Boffset%5D=$offset&sort=number&fields%5Bepisodes%5D=number,canonicalTitle,titles"

    private val placeholder = Regex("(episode|ep\\.?)\\s*\\d+", RegexOption.IGNORE_CASE)

    /** (number → title, more pages?) from one Kitsu episodes page. */
    fun parseKitsuEpisodes(text: String): Pair<Map<Int, String>, Boolean> {
        val o = JSONObject(text)
        val out = HashMap<Int, String>()
        val data = o.optJSONArray("data") ?: JSONArray()
        for (i in 0 until data.length()) {
            val a = data.optJSONObject(i)?.optJSONObject("attributes") ?: continue
            val n = a.opt("number") as? Int ?: (a.opt("number") as? Number)?.toInt() ?: continue
            val titles = a.optJSONObject("titles")
            val title = listOf(
                a.takeIf { !it.isNull("canonicalTitle") }?.optString("canonicalTitle"),
                titles?.optString("en"), titles?.optString("en_us"), titles?.optString("en_jp"),
            ).firstOrNull { !it.isNullOrBlank() && it != "null" }?.trim().orEmpty()
            if (title.isNotEmpty() && !placeholder.matches(title)) out[n] = title
        }
        val next = o.optJSONObject("links")?.let { !it.isNull("next") && it.optString("next").isNotEmpty() } == true
        return out to next
    }

    // -- the plain HTTP the sites need --------------------------------------------------------------------------

    fun get(url: String, accept: String = "application/json", limit: Int = 40_000_000): String = request(url, accept, null, limit)

    fun post(url: String, body: String): String = request(url, "application/json", body, 5_000_000)

    private fun request(url: String, accept: String, body: String?, limit: Int): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 60_000
        c.setRequestProperty("User-Agent", AGENT)
        c.setRequestProperty("Accept", accept)
        try {
            if (body != null) {
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = c.responseCode
            if (code == 429) throw Busy(c.getHeaderField("Retry-After")?.toLongOrNull() ?: 60)
            if (code !in 200..299) throw IOException("${URL(url).host} answered $code.")
            val bytes = c.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > limit) throw IOException("${URL(url).host} sent more than expected.")
                }
                out.toByteArray()
            }
            return String(bytes, Charsets.UTF_8)
        } finally {
            c.disconnect()
        }
    }

    /** The site asks to wait [seconds] (HTTP 429). */
    class Busy(val seconds: Long) : IOException("The site is busy; wait $seconds s.")
}
