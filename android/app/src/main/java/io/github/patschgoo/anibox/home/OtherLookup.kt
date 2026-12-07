package io.github.patschgoo.anibox.home

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.net.URLEncoder

/**
 * 0.63.0 (user, 2026-12-05: "dont we have other free keyless options"): series and films on the Shield and the phone
 * without a TMDB key, the same sources and rules as the PC's otherinfo.py:
 *
 * - series: TVmaze (free, no key): title, year, description, genres, poster;
 * - films (and one-video documentaries): Wikidata (free, no key) for the title and year, and the picture at the top
 *   of the film's English (else German) Wikipedia article as the poster.
 *
 * A name only counts when it's the folder's title (punctuation and case ignored) and, when the folder names a year,
 * the year is at most one off; two that fit without a year = none. A wrong match is worse than none. Only the
 * folder's title is sent. Answers are kept in other.json in the app's own storage (found ones for 30 days, "not
 * found" tried again after 30 days).
 */
class OtherLookup(
    private val file: File,
    private val http: HomeEngine.Http,
    private val clock: () -> Long = System::currentTimeMillis,
    private val pause: (Long) -> Unit = { Thread.sleep(it) },
    private val tvmaze: String = TVMAZE,
    private val wikidata: String = WIKIDATA,
    private val wikipedia: String = WIKIPEDIA,
) {
    data class Hit(
        val source: String, val id: String, val title: String, val year: Int?, val description: String,
        val genres: List<String>, val poster: String,
    ) {
        fun toJson(): JSONObject = JSONObject().put("source", source).put("id", id).put("title", title)
            .put("year", year ?: JSONObject.NULL).put("description", description).put("genres", JSONArray(genres)).put("poster", poster)

        companion object {
            fun of(o: JSONObject?): Hit? {
                if (o == null || o.optString("id").isEmpty()) return null
                return Hit(o.optString("source"), o.optString("id"), o.optString("title"),
                    o.optInt("year", 0).takeIf { it > 0 }, o.optString("description"),
                    o.optJSONArray("genres")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() } }.orEmpty(),
                    o.optString("poster").takeIf { it.startsWith("https://") || it.startsWith("http://127.0.0.1") }.orEmpty())
            }
        }
    }

    private var lastAsk = 0L
    private val cache: JSONObject = try { if (file.isFile) JSONObject(file.readText()) else JSONObject() } catch (_: Exception) { JSONObject() }

    /** The kept answer for [showId] ("series" or "movie"), without asking anyone. */
    fun cached(showId: String): Hit? = Hit.of(cache.optJSONObject(showId)?.optJSONObject("hit"))

    fun isDue(showId: String, kind: String): Boolean {
        val e = cache.optJSONObject(showId) ?: return true
        // 0.63.3: film answers from before pilicense=any have no poster (Wikipedia leaves non-free posters out by default)
        if (kind != "series" && e.optInt("v") < 3) return true
        // 0.64.0: "not found" answers from before the reasons were kept are asked again once, for the reason
        if (e.isNull("hit") && !e.has("why")) return true
        // 0.64.1: "not found" answers are asked again with the wider film search and the start-of-name rule
        if (e.isNull("hit") && e.optInt("v") < CACHE_VERSION) return true
        return e.optString("kind") != kind || clock() - e.optLong("at") > MAX_AGE_MS
    }

    /** 0.64.0: why the last lookUp found nothing, in words (kept with a "not found" answer). */
    private var why = ""

    /** 0.64.0 (user: "a list and reasons why they couldn't be identified"): the kept reason for [showId], or "". */
    fun why(showId: String): String = cache.optJSONObject(showId)?.takeIf { it.isNull("hit") || it.optJSONObject("hit") == null }?.optString("why").orEmpty()

    /** Looks [folder] up (one or two questions) and keeps the answer. */
    fun lookUp(showId: String, folder: String, kind: String): Hit? {
        val (title, year) = parseFolder(folder)
        why = if (title.isBlank()) "nothing left of the folder name to look up" else ""
        val hit = if (title.isBlank()) null else try {
            if (kind == "series") tvmazeSearch(title, year) else film(title, year)
        } catch (_: Exception) {
            return cached(showId) // no answer: try again next time, keep what was there
        }
        cache.put(showId, JSONObject().put("kind", kind).put("v", CACHE_VERSION).put("at", clock()).put("hit", hit?.toJson() ?: JSONObject.NULL)
            .apply { if (hit == null) put("why", why) })
        return hit
    }

    fun save() {
        try {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.writeText(cache.toString())
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        } catch (_: Exception) {
        }
    }

    // -- TVmaze ------------------------------------------------------------------------------------------------

    private fun tvmazeSearch(title: String, year: Int?): Hit? {
        // TVmaze allows 20 questions in 10 seconds
        val wait = TVMAZE_PAUSE_MS - (System.nanoTime() - lastAsk) / 1_000_000
        if (lastAsk != 0L && wait > 0) pause(wait)
        lastAsk = System.nanoTime()
        val a = JSONArray(http.get("$tvmaze/search/shows?q=" + enc(title)))
        val found = (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optJSONObject("show") }.map { s ->
            val img = s.optJSONObject("image")
            Hit("tvmaze", s.optString("id"), s.optString("name"), yearOf(s.optString("premiered")),
                plain(s.optString("summary")).take(1200),
                s.optJSONArray("genres")?.let { g -> (0 until g.length()).map { g.optString(it) } }.orEmpty(),
                (img?.optString("original")?.ifEmpty { null } ?: img?.optString("medium")).orEmpty().takeIf { okPoster(it, tvmaze) }.orEmpty())
        }.filter { it.id.isNotEmpty() }
        val named = found.map { it to listOf(it.title) }
        return pick(named, title, year, TV_YEAR_SPREAD) ?: run { why = whyNot("TVmaze", "series", named, title, year, TV_YEAR_SPREAD); null }
    }

    // -- Wikidata + Wikipedia ----------------------------------------------------------------------------------

    private fun film(title: String, year: Int?): Hit? {
        val s = JSONObject(http.get("$wikidata?action=wbsearchentities&format=json&language=en&uselang=en&type=item&limit=12&search=" + enc(title)))
        val first = s.optJSONArray("search")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("id") } }.orEmpty()
        // 0.64.1 (the Shield's Show names list): the name search above only finds names that start the same way, with
        // the same punctuation ("Bionicle Mask of Light" missed "Bionicle: Mask of Light"), and a common name ("Lincoln")
        // fills its 12 answers with other things. A word search among films only finds both.
        val words = title.replace(SEARCH_JUNK, " ").trim()
        val more = if (words.isEmpty()) emptyList() else try {
            val f = JSONObject(http.get("$wikidata?action=query&list=search&format=json&srlimit=20&srnamespace=0&srsearch=" +
                enc(words + " haswbstatement:" + FILM_CLASSES.joinToString("|") { "P31=$it" })))
            f.optJSONObject("query")?.optJSONArray("search")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("title") } }.orEmpty()
        } catch (_: Exception) { emptyList() }
        val ids = (more + first).filter { QID.matches(it) }.distinct().take(50)
        filmsAsked++
        if (ids.isEmpty()) { why = "Wikidata knows nothing by this name"; return null }
        val ents = JSONObject(http.get("$wikidata?action=wbgetentities&format=json&props=labels%7Cdescriptions%7Cclaims%7Caliases%7Csitelinks" +
            "&languages=en%7Cmul%7Cde&sitefilter=enwiki%7Cdewiki&ids=" + ids.joinToString("%7C"))).optJSONObject("entities") ?: return null
        // 0.64.1: a film class or a hit of the film search ("sure"), else "… film" in the English description
        // (direct-to-video, TV specials and other film kinds Wikidata files under classes not on the list).
        // 0.64.2: the description rule alone let "Inception" (2010 film) and its soundtrack album both fit, so it
        // only counts when no sure film fits, and never for albums, scores, books, games, people …
        val all = ids.mapNotNull { q -> ents.optJSONObject(q)?.let { q to it } }
        val sure = all.filter { (q, e) -> claims(e, "P31").any { it in FILM_CLASSES } || q in more }.map { it.first }.toSet()
        val films = all.filter { (q, e) ->
            q in sure || (claims(e, "P577").isNotEmpty() && e.optJSONObject("descriptions")?.optJSONObject("en")?.optString("value").orEmpty()
                .let { d -> FILM_WORDS.containsMatchIn(d) && !NOT_FILM_WORDS.containsMatchIn(d) })
        }
        if (films.isEmpty()) { why = "Wikidata knows this name, but not as a film"; return null }
        val hits = films.map { (q, e) ->
            val label = firstLang(e.optJSONObject("labels")).ifEmpty { q }
            val labels = listOf("en", "mul", "de").mapNotNull { l -> e.optJSONObject("labels")?.optJSONObject(l)?.optString("value")?.takeIf { it.isNotEmpty() } }
            val names = (listOf(label) + labels).distinct() + listOf("en", "mul", "de").flatMap { lang ->
                e.optJSONObject("aliases")?.optJSONArray(lang)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("value") } }.orEmpty()
            }
            val years = (claims(e, "P577") + claims(e, "P580")).mapNotNull { yearOf(it.removePrefix("+")) }
            val links = e.optJSONObject("sitelinks")
            val wiki = listOf("en", "de").mapNotNull { l -> links?.optJSONObject("${l}wiki")?.optString("title")?.takeIf { it.isNotEmpty() }?.let { l to it } }
            Hit("wikidata", q, label, years.minOrNull(), firstLang(e.optJSONObject("descriptions")), emptyList(), "") to Pair(names, wiki)
        }
        val named = hits.map { (h, nw) -> h to nw.first }
        val chosen = pick(named.filter { it.first.id in sure }, title, year, 1) ?: pick(named, title, year, 1)
            ?: run { why = whyNot("Wikidata", "film", named, title, year, 1); return null }
        val wiki = hits.first { it.first.id == chosen.id }.second.second
        filmsFound++
        val pic = wikiPicture(wiki)
        if (pic.isNotEmpty()) filmsWithPicture++
        return chosen.copy(poster = pic)
    }

    /** 0.63.5: what the film lookups of this run found, for the log ("Films: …"), since the Shield showed none. */
    var filmsAsked = 0; private set
    var filmsFound = 0; private set
    var filmsWithPicture = 0; private set
    /** Why a found film got no picture -> how often (the first answer's words, no titles). */
    val noPictureWhy = LinkedHashMap<String, Int>()

    fun filmLine(): String = "Films: $filmsAsked asked, $filmsFound found, $filmsWithPicture with a picture" +
        if (noPictureWhy.isEmpty()) "" else "; no picture: " + noPictureWhy.entries.joinToString(", ") { "${it.key} ${it.value}x" }

    /**
     * The picture at the top of the article (for a film nearly always its poster): upload.wikimedia.org, JPEG or PNG.
     * 0.63.5: first the page image (original, else a large thumbnail), then the infobox's own file through imageinfo,
     * because the Shield still got no film posters with pageimages alone.
     */
    private fun wikiPicture(wiki: List<Pair<String, String>>): String {
        var miss = if (wiki.isEmpty()) "no Wikipedia article" else ""
        for ((lang, title) in wiki) {
            val api = wikipedia.replace("{lang}", lang)
            try {
                val d = JSONObject(http.get("$api?action=query&prop=pageimages&piprop=original%7Cthumbnail&pithumbsize=800&pilicense=any&redirects=1&format=json&titles=" + enc(title)))
                val pages = d.optJSONObject("query")?.optJSONObject("pages")
                for (k in pages?.keys()?.asSequence().orEmpty()) {
                    val p = pages?.optJSONObject(k) ?: continue
                    for (src in listOf(p.optJSONObject("original")?.optString("source").orEmpty(), p.optJSONObject("thumbnail")?.optString("source").orEmpty())) {
                        if (picOk(src, api)) return src
                    }
                }
                val file = infoboxFile(api, title)
                if (file == null) { if (miss.isEmpty()) miss = "$lang: no picture in the article"; continue }
                val src = fileUrl(api, file)
                if (picOk(src, api)) return src
                if (miss.isEmpty()) miss = if (src.isEmpty()) "$lang: picture file not found" else "$lang: picture not JPEG/PNG"
            } catch (e: Exception) {
                if (miss.isEmpty()) miss = "$lang: " + (e.message ?: e.javaClass.simpleName).substringBefore('?').take(60)
            }
        }
        if (miss.isNotEmpty()) noPictureWhy[miss] = (noPictureWhy[miss] ?: 0) + 1
        return ""
    }

    private fun picOk(src: String, api: String) = src.isNotEmpty() && okPoster(src, api) &&
        src.substringBefore('?').substringAfterLast('.').lowercase() in setOf("jpg", "jpeg", "png")

    /** The file named in the article's infobox ("| image = Some Film poster.jpg"), or null. */
    private fun infoboxFile(api: String, title: String): String? {
        val d = JSONObject(http.get("$api?action=parse&prop=wikitext&section=0&redirects=1&format=json&formatversion=2&page=" + enc(title)))
        val text = d.optJSONObject("parse")?.optString("wikitext").orEmpty()
        val m = INFOBOX_IMAGE.find(text) ?: return null
        val name = m.groupValues[1].trim().replace(FILE_PREFIX, "").substringBefore('|').trim()
        return name.takeIf { it.contains('.') && it.length < 250 }
    }

    /** The upload.wikimedia.org address of [file] (local to that Wikipedia or on Commons). */
    private fun fileUrl(api: String, file: String): String {
        val d = JSONObject(http.get("$api?action=query&prop=imageinfo&iiprop=url&format=json&titles=" + enc("File:$file")))
        val pages = d.optJSONObject("query")?.optJSONObject("pages") ?: return ""
        for (k in pages.keys()) {
            val url = pages.optJSONObject(k)?.optJSONArray("imageinfo")?.optJSONObject(0)?.optString("url").orEmpty()
            if (url.isNotEmpty()) return url
        }
        return ""
    }

    private fun okPoster(url: String, own: String): Boolean {
        val host = try { URI(url).host.orEmpty() } catch (_: Exception) { "" }
        val ownHost = try { URI(own.replace("{lang}", "en")).host.orEmpty() } catch (_: Exception) { "" }
        return (url.startsWith("https://") && (host == "upload.wikimedia.org" || host == "static.tvmaze.com" || host.endsWith(".tvmaze.com"))) ||
            (url.startsWith("http://127.0.0.1") && host == ownHost) // tests
    }

    companion object {
        const val TVMAZE = "https://api.tvmaze.com"
        const val WIKIDATA = "https://www.wikidata.org/w/api.php"
        const val WIKIPEDIA = "https://{lang}.wikipedia.org/w/api.php"
        const val MAX_AGE_MS = 30L * 24 * 3600 * 1000
        /** 0.63.3: 2 = film posters asked with pilicense=any; 0.63.5: 3 = also the infobox's file. */
        const val CACHE_VERSION = 5
        const val TVMAZE_PAUSE_MS = 600L
        const val TV_YEAR_SPREAD = 1
        /** Lookups per scan; the rest follow with later scans. */
        const val PER_RUN = 150
        private val QID = Regex("Q\\d{1,12}")
        /** 0.64.1: signs the word search would read as commands ("-" = not, quotes …). */
        private val SEARCH_JUNK = Regex("[^\\p{L}\\p{N}' ]+")
        private val NOT_FILM_WORDS = Regex("\\b(soundtrack|album|score|song|single|novel|book|comic|manga|video game|game|series|franchise|character|director|actor|actress|producer|screenwriter|studio|company|festival|award|episode)\\b", RegexOption.IGNORE_CASE)
        private val FILM_WORDS = Regex("\\b(film|movie|television special|tv special)\\b", RegexOption.IGNORE_CASE)
        /** "| image = …" (en) or "| Bild = …" (de) in the article's first part. */
        private val INFOBOX_IMAGE = Regex("\\|\\s*(?:image|poster|bild)\\s*=\\s*([^|\\n\\}]+)", RegexOption.IGNORE_CASE)
        private val FILE_PREFIX = Regex("^\\[*\\s*(?:file|image|datei|bild)\\s*:", RegexOption.IGNORE_CASE)

        /** Wikidata classes ("instance of") that count as a film (the PC's FILM_CLASSES). */
        val FILM_CLASSES = setOf("Q11424", "Q24869", "Q202866", "Q506240", "Q93204", "Q226730", "Q20650540", "Q17123180",
            "Q29168811", "Q24862", "Q1257444", "Q130232", "Q2484376", "Q904307", "Q59755569", "Q18011172")

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

        /** "Some Film (2019) [1080p]" -> ("Some Film", 2019); dots and underscores read as spaces. */
        fun parseFolder(folder: String): Pair<String, Int?> {
            val year = Regex("[(\\[]((?:19|20)\\d\\d)[)\\]]").find(folder)?.groupValues?.get(1)?.toInt()
                ?: Regex("[._ ]((?:19|20)\\d\\d)(?:[._ ]|$)").find(folder)?.groupValues?.get(1)?.toInt()
            var t = folder
            if (!t.contains(' ')) t = t.replace('.', ' ').replace('_', ' ')
            t = t.replace(Regex("\\[[^\\]]*\\]"), " ").replace(Regex("\\([^)]*\\)"), " ")
            if (year != null) t = t.replace(Regex("\\s((?:19|20)\\d\\d)(\\s.*)?$"), " ")
            return t.replace(Regex("\\s+"), " ").trim() to year
        }

        /** Letters and digits only, lower case ("Ghost in the Shell: SAC" -> "ghostintheshellsac"). */
        fun norm(s: String): String = buildString { for (c in s.lowercase()) if (Character.isLetterOrDigit(c)) append(c) }

        private fun plural(w: String) = if (w.endsWith("s")) w else w + "s"

        /** 0.64.0: why [pick] chose none, in words. */
        internal fun whyNot(site: String, what: String, found: List<Pair<Hit, List<String>>>, title: String, year: Int?, spread: Int): String {
            val want = norm(title)
            val same = found.filter { (_, names) -> names.any { norm(it) == want } }
            if (same.isEmpty()) {
                val close = found.firstOrNull()?.first?.let { h -> " (closest on $site: \"${h.title}\"${h.year?.let { " $it" }.orEmpty()})" }.orEmpty()
                return "no $what on $site is called exactly that$close"
            }
            if (year == null) return "${same.size} ${plural(what)} on $site have this name; add the year to the folder name, like \"$title (2010)\""
            val fit = same.filter { (h, _) -> h.year != null && kotlin.math.abs(h.year - year) <= spread }
            if (fit.isEmpty()) return "the name fits, but not the year $year ($site: ${same.mapNotNull { it.first.year }.distinct().sorted().joinToString(", ").ifEmpty { "no year" }})"
            return "${fit.size} ${plural(what)} on $site fit this name and year"
        }

        /** The one entry whose name is [title] and whose year fits; null when none or more than one fit. */
        internal fun <T> pick(found: List<Pair<T, List<String>>>, title: String, year: Int?, spread: Int): T? where T : Any {
            val want = norm(title)
            if (want.isEmpty()) return null
            val same = found.filter { (_, names) -> names.any { norm(it) == want } }
            val fit = if (year == null) same else same.filter { (h, _) ->
                val y = (h as? Hit)?.year
                y != null && kotlin.math.abs(y - year) <= spread
            }
            fit.map { it.first }.distinct().singleOrNull()?.let { return it }
            if (fit.isNotEmpty() || year == null) return null
            // 0.64.1: the folder has the start of a longer name ("The Drawn Together Movie" for "… Movie: The Movie!"):
            // only with the folder's year exactly, and only when one fits
            return found.filter { (h, names) -> (h as? Hit)?.year == year && names.any { norm(it).startsWith(want) } }
                .map { it.first }.distinct().singleOrNull()
        }

        private fun yearOf(date: String): Int? = Regex("^(\\d{4})").find(date)?.groupValues?.get(1)?.toIntOrNull()

        private fun plain(html: String): String = html.replace(Regex("<[^>]+>"), "").replace("&amp;", "&").replace("&quot;", "\"")
            .replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ").trim()

        private fun firstLang(o: JSONObject?): String {
            if (o == null) return ""
            for (l in listOf("en", "mul", "de")) o.optJSONObject(l)?.optString("value")?.takeIf { it.isNotEmpty() }?.let { return it }
            return ""
        }

        private fun claims(e: JSONObject, prop: String): List<String> {
            val a = e.optJSONObject("claims")?.optJSONArray(prop) ?: return emptyList()
            return (0 until a.length()).mapNotNull { i ->
                val v = a.optJSONObject(i)?.optJSONObject("mainsnak")?.optJSONObject("datavalue")?.opt("value")
                when (v) {
                    is JSONObject -> v.optString("id").ifEmpty { v.optString("time") }.ifEmpty { null }
                    is String -> v
                    else -> null
                }
            }
        }
    }
}
