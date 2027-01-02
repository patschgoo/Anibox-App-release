package io.github.patschgoo.anibox.data

import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.extras.Airing
import io.github.patschgoo.anibox.extras.Missing
import io.github.patschgoo.anibox.home.Online
import io.github.patschgoo.anibox.lists.Change
import io.github.patschgoo.anibox.lists.SignInServer
import io.github.patschgoo.anibox.lists.SignInServer.Companion.esc
import io.github.patschgoo.anibox.lists.Transport
import io.github.patschgoo.anibox.lists.Web
import io.github.patschgoo.anibox.net.SealedText
import io.github.patschgoo.anibox.sync.Library
import io.github.patschgoo.anibox.sync.ProgressStore
import io.github.patschgoo.anibox.sync.Show
import io.github.patschgoo.anibox.ui.Txt
import io.github.patschgoo.anibox.watch.AniListWatch
import io.github.patschgoo.anibox.watch.Arrival
import io.github.patschgoo.anibox.watch.EpisodeLink
import io.github.patschgoo.anibox.watch.Offers
import io.github.patschgoo.anibox.watch.Provider
import io.github.patschgoo.anibox.watch.SiteLink
import io.github.patschgoo.anibox.watch.TmdbDetails
import io.github.patschgoo.anibox.watch.TmdbHit
import io.github.patschgoo.anibox.watch.WatchRow
import io.github.patschgoo.anibox.watch.Where
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** Settings → Where to watch, as this device has it. [fromPc]: still the PC's picks (none made here yet). */
data class WhereState(
    val on: Boolean = false,
    val hasKey: Boolean = false,
    val country: String = "",
    val ownCountry: String = "",
    val mine: Set<Int> = emptySet(),
    val wantsOnlyMine: Boolean = true,
    val paid: Boolean = false,
    /** YouTube always shown (0.39.0): the PC's choice, else on. */
    val youtube: Boolean = true,
    val fromPc: Boolean = false,
    val pcHasPicks: Boolean = false,
    val pageUrl: String = "",
    val pageError: String = "",
    val pageDone: Boolean = false,
    val job: String = "",
    /** Changes after each background look-up (the screens read the cache again). */
    val version: Int = 0,
) {
    /** Nothing ticked yet: every service shows (else the box would always be empty). */
    val onlyMine: Boolean get() = wantsOnlyMine && mine.isNotEmpty()
    val ready: Boolean get() = on && hasKey
}

/** The box of one show or entry. [state]: found, nothing (TMDB has no offer here), unknown (no TMDB entry), none. */
data class WhereBox(
    val rows: List<WatchRow> = emptyList(),
    val hidden: Int = 0,
    val paidOnly: Boolean = false,
    val others: List<SiteLink> = emptyList(),
    val state: String = "none",
    val error: String = "",
    val missing: WhereMissing? = null,
)

/** Episodes of the MyAnimeList entry that aren't on your drives, and where to stream the first one. */
data class WhereMissing(val text: String, val count: Int, val first: Int, val total: Int, val episode: EpisodeLink?, val upto: Int)

/** An entry that may not be in your library (a search result, "Now on …"): "mal:123", "tv:456" or "movie:7". */
data class WhereEntry(
    val thing: String, val title: String, val type: String, val year: Int?, val episodes: Int?, val poster: String,
    val description: String, val genres: List<String>, val show: String, val mal: String, val url: String,
)

/**
 * Where to watch on this device (the PC's watchwhere.py + routes_watch.py, AniBox 1.44). Off until switched on in
 * Settings, and it needs your own free TMDB key, typed on your phone (a small page on this device, home network only)
 * and kept sealed with the Android Keystore in `filesDir/watch/settings.json` (out of backups, never in the sync
 * folder). What's sent: TMDB numbers and the words you search for (series and films; anime are searched in the
 * title list on this device), MyAnimeList numbers to AniList for its streaming links. Never your files or lists.
 */
class WatchRepo(
    private val dir: File,
    private val home: HomeBase,
    private val lists: ListsRepo,
    private val scope: CoroutineScope,
    private val ownAddress: () -> String,
    private val web: Transport = Web,
    private val api: String = Where.API,
) {
    private val settingsFile get() = File(dir, "settings.json")
    private val offersDir get() = File(dir, "offers")
    private val anilistDir get() = File(dir, "anilist")
    private val newsFile get() = File(dir, "news.json")
    private val mappingFile get() = File(dir, "tmdb-ids.tsv")
    private val mem = ConcurrentHashMap<String, Offers>()
    private val alMem = ConcurrentHashMap<String, AniListWatch>()
    private val writeLock = Mutex()
    private val fillLock = Mutex()
    @Volatile private var mapping: Map<String, Pair<String, Int>>? = null
    @Volatile private var pc: io.github.patschgoo.anibox.sync.WatchPrefs? = null
    @Volatile private var lastFill = 0L
    private var server: SignInServer? = null
    private val _state = MutableStateFlow(WhereState())
    val state: StateFlow<WhereState> = _state.asStateFlow()

    init { publish() }

    // -- settings ---------------------------------------------------------------------------------------------

    private fun saved(): JSONObject = try { JSONObject(settingsFile.readText()) } catch (_: Exception) { JSONObject() }

    private fun write(o: JSONObject) {
        dir.mkdirs()
        ProgressStore.writeAtomic(settingsFile, o.toString().toByteArray())
    }

    private fun key(): String = saved().optString("key").takeIf { it.isNotEmpty() }?.let { SealedText.open(it) }.orEmpty()

    /** The phone's own country: Android's region setting. */
    private fun deviceCountry(): String = Where.cleanCountry(Locale.getDefault().country).ifEmpty { Where.FALLBACK_COUNTRY }

    private fun publish() {
        val o = saved()
        val p = pc
        val own = o.optBoolean("own")
        val mine = if (own || p == null) o.optJSONArray("services")?.let { a -> (0 until a.length()).map { a.optInt(it) }.filter { it > 0 } }.orEmpty().toSet() else p.services.toSet()
        val cc = if (own || p == null) Where.cleanCountry(o.optString("country")) else p.country
        _state.update {
            it.copy(
                on = if (own || p == null) o.optBoolean("on") else p.on,
                hasKey = o.optString("key").isNotEmpty(),
                country = cc.ifEmpty { deviceCountry() }, ownCountry = cc, mine = mine,
                wantsOnlyMine = if (own || p == null) o.optBoolean("onlyMine", true) else p.onlyMine,
                paid = if (own || p == null) o.optBoolean("paid") else p.paid,
                youtube = p?.youtube ?: true,
                fromPc = !own && p != null, pcHasPicks = p != null,
            )
        }
    }

    /** The PC's picks from library.json (used until you change something here). */
    fun usePcPrefs(lib: Library?) {
        val p = lib?.watch
        if (p == pc) return
        pc = p
        publish()
    }

    private fun change(edit: (JSONObject) -> Unit) {
        val o = saved()
        if (!o.optBoolean("own")) {
            // the first change here: start from what's shown (the PC's picks), then it's this device's own
            val s = _state.value
            o.put("on", s.on).put("country", s.ownCountry).put("services", JSONArray(s.mine.sorted())).put("onlyMine", s.wantsOnlyMine).put("paid", s.paid)
        }
        edit(o)
        o.put("own", true)
        write(o)
        publish()
    }

    fun setOn(on: Boolean) { change { it.put("on", on) }; if (on) fillSoon(force = true) }
    fun setCountry(code: String) { change { it.put("country", Where.cleanCountry(code)) }; fillSoon(force = true) }
    fun setOnlyMine(on: Boolean) = change { it.put("onlyMine", on) }
    fun setPaid(on: Boolean) = change { it.put("paid", on) }
    fun setService(id: Int, mine: Boolean) = change { o ->
        val now = _state.value.mine.toMutableSet().apply { if (mine) add(id) else remove(id) }
        o.put("services", JSONArray(now.sorted().take(300)))
    }

    /** Back to the PC's picks (this device's own are forgotten; the key stays). */
    fun backToPc() {
        val o = JSONObject()
        saved().optString("key").takeIf { it.isNotEmpty() }?.let { o.put("key", it) }
        write(o)
        publish()
    }

    fun forgetKey() {
        val o = saved()
        o.remove("key")
        write(o)
        publish()
    }

    // -- the page on your phone for the key ---------------------------------------------------------------------

    fun startPage() {
        stopPage()
        val address = ownAddress()
        if (address.isEmpty()) {
            _state.update { it.copy(pageError = Txt.sOr(R.string.lists_err_network, "This device isn't on the home network."), pageUrl = "") }
            return
        }
        val s = SignInServer { form -> page(form) }
        val port = s.start()
        server = s
        _state.update { it.copy(pageUrl = "http://$address:$port/${s.key}", pageError = "", pageDone = false) }
    }

    fun stopPage() {
        server?.stop()
        server = null
        _state.update { it.copy(pageUrl = "", pageError = "", pageDone = false) }
    }

    private fun page(form: Map<String, String>): String {
        var note = ""
        if (form.containsKey("save")) {
            val k = Where.cleanKey(form["key"].orEmpty())
            note = when {
                k.isEmpty() -> Txt.sOr(R.string.ww_page_empty, "Paste the key first.")
                Where.keyKind(k).isEmpty() -> Txt.sOr(R.string.ww_page_bad, "That doesn't look like a TMDB key. Copy the API Key (32 letters and digits) or the API Read Access Token.")
                else -> try {
                    tmdb("/authentication", emptyMap(), k)
                    val sealed = SealedText.seal(k) ?: throw IOException(Txt.sOr(R.string.lists_err_keystore, "This device can't keep a sign-in safely."))
                    val o = saved()
                    o.put("key", sealed)
                    write(o)
                    publish()
                    _state.update { it.copy(pageDone = true) }
                    DebugLog.i("where", "TMDB key saved")
                    fillSoon(force = true)
                    return html("<p>" + esc(Txt.sOr(R.string.ww_page_done, "Saved. You can close this page; the TV is ready.")) + "</p>")
                } catch (e: IOException) {
                    e.message.orEmpty()
                }
            }
        }
        val b = StringBuilder()
        b.append("<p>").append(esc(Txt.sOr(R.string.ww_page_intro, "Where to watch uses TMDB (free). Your key stays on this device, sealed; it doesn't go to the PC or the sync folder."))).append("</p>")
        b.append("<ol class=m><li>").append(esc(Txt.sOr(R.string.ww_page_step1, "Sign up on themoviedb.org (free)."))).append("</li><li>")
            .append(esc(Txt.sOr(R.string.ww_page_step2, "Open themoviedb.org/settings/api and ask for an API key (personal use)."))).append("</li><li>")
            .append(esc(Txt.sOr(R.string.ww_page_step3, "Copy the API Key or the API Read Access Token and paste it here."))).append("</li></ol>")
        b.append("<form method=post><input type=hidden name=save value=1>")
        b.append("<label>TMDB").append(if (saved().optString("key").isNotEmpty()) " (" + esc(Txt.sOr(R.string.subs_page_kept, "saved; leave empty to keep it")) + ")" else "")
            .append("<input name=key autocomplete=off></label>")
        b.append("<button>").append(esc(Txt.sOr(R.string.subs_page_save, "Save"))).append("</button></form>")
        if (note.isNotEmpty()) b.append("<p class=e>").append(esc(note)).append("</p>")
        return html(b.toString())
    }

    private fun html(body: String) = """<!doctype html><html><head><meta charset=utf-8><meta name=viewport content="width=device-width,initial-scale=1">
<title>AniBox · Where to watch</title><style>body{background:#07090C;color:#E9EEF4;font:16px/1.5 system-ui,sans-serif;margin:0;padding:24px;max-width:560px}
h1{font-size:22px}.m{color:#93A0AF;font-size:14px}label{display:block;font-size:14px;color:#C9D3DE}
button{display:inline-block;background:#7FD3FF;color:#04121B;border:0;border-radius:12px;padding:12px 18px;font-weight:600;font-size:16px}
input{width:100%;box-sizing:border-box;padding:12px;border-radius:10px;border:1px solid #252C37;background:#0F1319;color:#E9EEF4;font-size:16px;margin:4px 0 10px}.e{color:#FF6B6B}</style></head>
<body><h1>AniBox · ${esc(Txt.sOr(R.string.ww_kicker, "Where to watch"))}</h1>$body</body></html>"""

    // -- talking to TMDB ------------------------------------------------------------------------------------------

    private fun tmdb(path: String, params: Map<String, String>, key: String = key()): String {
        if (key.isEmpty()) throw IOException(Txt.sOr(R.string.ww_err_key, "Set up your TMDB key first (Settings → Where to watch)."))
        val q = LinkedHashMap(params)
        val headers = HashMap<String, String>()
        headers["Accept"] = "application/json"
        if (Where.keyKind(key) == "v3") q["api_key"] = key else headers["Authorization"] = "Bearer $key"
        val url = api + path + if (q.isEmpty()) "" else "?" + q.entries.joinToString("&") { URLEncoder.encode(it.key, "UTF-8") + "=" + URLEncoder.encode(it.value, "UTF-8") }
        repeat(3) { attempt ->
            val a = try { web.send("GET", url, headers, null) } catch (e: IOException) {
                throw StopError(Txt.sOr(R.string.ww_err_net, "TMDB can't be reached. Is this device online?"))
            }
            when {
                a.code in 200..299 -> return a.text
                a.code == 404 -> throw NotFound()
                a.code == 401 -> throw StopError(Txt.sOr(R.string.ww_err_refused, "TMDB didn't take the key. Set it up again in Settings → Where to watch."))
                a.code == 429 && attempt < 2 -> Thread.sleep(((a.headers["retry-after"]?.toDoubleOrNull() ?: 2.0).coerceIn(0.0, 10.0) * 1000).toLong())
                else -> throw IOException(Txt.sOr(R.string.ww_err_code, "TMDB answered with an error (%1\$d). Try again later.", a.code))
            }
        }
        throw IOException(Txt.sOr(R.string.ww_err_code, "TMDB answered with an error (%1\$d). Try again later.", 429))
    }

    private class NotFound : IOException("Not found")

    /** A wrong key or no connection: the background look-up stops for now. */
    private class StopError(message: String) : IOException(message)

    // -- offers of one show -----------------------------------------------------------------------------------------

    private fun offersFile(kind: String, id: Int) = File(offersDir, "$kind-$id.json")

    fun cached(t: Pair<String, Int>): Offers? {
        val name = "${t.first}-${t.second}"
        mem[name]?.let { return it }
        val f = offersFile(t.first, t.second)
        if (!f.isFile) return null
        return try { Where.offersFrom(JSONObject(f.readText()))?.also { mem[name] = it } } catch (_: Exception) { null }
    }

    private fun fresh(t: Pair<String, Int>, now: Long = nowS()): Boolean = cached(t)?.let { now - it.fetched < Where.MAX_AGE_S } == true

    private suspend fun fetch(t: Pair<String, Int>, force: Boolean = false): Offers = withContext(Dispatchers.IO) {
        if (!force && fresh(t)) return@withContext cached(t)!!
        val text = try { tmdb("/${t.first}/${t.second}/watch/providers", emptyMap()) } catch (_: NotFound) { "" }
        val o = Where.parseProviders(t.first, t.second, text, nowS())
        writeLock.withLock {
            offersDir.mkdirs()
            ProgressStore.writeAtomic(offersFile(t.first, t.second), Where.toJson(o).toString().toByteArray())
        }
        mem["${t.first}-${t.second}"] = o
        o
    }

    // -- countries and their services -----------------------------------------------------------------------------

    private fun listFile(name: String) = File(dir, name)

    private suspend fun cachedList(name: String, make: () -> String): String? = withContext(Dispatchers.IO) {
        val f = listFile(name)
        if (f.isFile && System.currentTimeMillis() - f.lastModified() < Where.LIST_AGE_S * 1000) return@withContext f.readText()
        try {
            make().also { text -> writeLock.withLock { dir.mkdirs(); ProgressStore.writeAtomic(f, text.toByteArray()) } }
        } catch (e: IOException) {
            DebugLog.w("where", "List $name not read", e)
            if (f.isFile) f.readText() else null // an old copy is better than none
        }
    }

    suspend fun regions(): List<Pair<String, String>> {
        if (!_state.value.hasKey) return emptyList()
        val text = cachedList("regions.json") { tmdb("/watch/providers/regions", mapOf("language" to Where.LANGUAGE)) } ?: return emptyList()
        return try { Where.parseRegions(text) } catch (_: Exception) { emptyList() }
    }

    suspend fun services(country: String = _state.value.country): List<Provider> {
        val cc = Where.cleanCountry(country).ifEmpty { return emptyList() }
        if (!_state.value.hasKey) return emptyList()
        val text = cachedList("services-$cc.json") {
            JSONArray(Where.KINDS.map { k -> tmdb("/watch/providers/$k", mapOf("language" to Where.LANGUAGE, "watch_region" to cc)) }).toString()
        } ?: return emptyList()
        return try {
            val a = JSONArray(text)
            Where.parseServices((0 until a.length()).map { a.optString(it) }, cc)
        } catch (_: Exception) { emptyList() }
    }

    // -- MyAnimeList → TMDB -----------------------------------------------------------------------------------------

    /** Fribb's anime list reduced to MyAnimeList id → TMDB entry, downloaded about once a week (a few MB). */
    private suspend fun mapping(download: Boolean = true): Map<String, Pair<String, Int>> = withContext(Dispatchers.IO) {
        mapping?.let { m -> if (!download || mappingFile.lastModified() > System.currentTimeMillis() - 7L * 86_400_000) return@withContext m }
        if (mappingFile.isFile && (!download || System.currentTimeMillis() - mappingFile.lastModified() < 7L * 86_400_000)) {
            try { return@withContext Where.readMapping(mappingFile).also { mapping = it } } catch (_: IOException) { }
        }
        if (!download) return@withContext emptyMap()
        try {
            val c = URL(Where.MAPPING_URL).openConnection() as HttpURLConnection
            c.connectTimeout = 15_000
            c.readTimeout = 60_000
            c.setRequestProperty("User-Agent", Online.AGENT)
            val m = try {
                if (c.responseCode !in 200..299) throw IOException("GitHub answered ${c.responseCode}.")
                c.inputStream.use { Where.reduceMapping(it) }
            } finally { c.disconnect() }
            Where.writeMapping(m, mappingFile)
            DebugLog.i("where", "Anime ID list: ${m.size} entries with a TMDB number")
            m.also { mapping = it }
        } catch (e: Exception) {
            DebugLog.w("where", "Anime ID list not downloaded", e)
            var kept: Map<String, Pair<String, Int>> = emptyMap()
            if (mappingFile.isFile) {
                try { kept = Where.readMapping(mappingFile).also { mapping = it } } catch (_: IOException) { }
            }
            kept
        }
    }

    private suspend fun target(show: Show, download: Boolean = true): Pair<String, Int>? =
        Where.target(show.tmdb) ?: show.malId?.let { mapping(download)[it] }

    // -- AniList's streaming links ----------------------------------------------------------------------------------

    suspend fun aniList(mal: String, fetch: Boolean = true): AniListWatch? = withContext(Dispatchers.IO) {
        if (!mal.all(Char::isDigit) || mal.isEmpty()) return@withContext null
        alMem[mal]?.let { return@withContext it }
        val f = File(anilistDir, "$mal.json")
        if (f.isFile && (!fetch || System.currentTimeMillis() - f.lastModified() < Where.MAX_AGE_S * 1000)) {
            try { return@withContext Where.aniListFrom(JSONObject(f.readText())).also { alMem[mal] = it } } catch (_: Exception) { }
        }
        if (!fetch) return@withContext null
        try {
            val a = Where.parseAniList(Online.post(Online.ANILIST, Where.anilistBody(mal))) ?: AniListWatch(emptyList(), emptyList())
            writeLock.withLock { anilistDir.mkdirs(); ProgressStore.writeAtomic(f, Where.aniListJson(a).toString().toByteArray()) }
            a.also { alMem[mal] = it }
        } catch (e: Exception) {
            DebugLog.w("where", "AniList links not read", e)
            null
        }
    }

    // -- the box on a show page --------------------------------------------------------------------------------

    private fun box(data: Offers?, target: Pair<String, Int>?, links: List<SiteLink>): WhereBox {
        val s = _state.value
        val (rows, hidden) = Where.rowsFor(data, s.country, s.mine, s.onlyMine, s.paid, links, s.youtube)
        return WhereBox(
            rows = rows, hidden = hidden,
            paidOnly = rows.isEmpty() && !s.paid && Where.paidOnly(data, s.country),
            others = if (s.onlyMine) emptyList() else Where.otherSites(links, rows),
            state = when {
                rows.isNotEmpty() -> "found"
                data != null -> "nothing"
                target == null -> "unknown"
                else -> "none"
            },
        )
    }

    /**
     * More like this (0.32.0): the names of your ticked services that include a MyAnimeList entry (Included, Free,
     * Free with ads; no rent or buy). Asks TMDB only with [fetch], else reads what's kept. Empty when Where to watch
     * is off or nothing is ticked.
     */
    suspend fun mineFor(mal: String, fetch: Boolean): List<String> {
        val s = _state.value
        if (!s.ready || s.mine.isEmpty()) return emptyList()
        val t = mapping(download = fetch)[mal] ?: return emptyList()
        val data = if (fetch) try { fetch(t) } catch (_: IOException) { cached(t) } else cached(t)
        return Where.rowsFor(data, s.country, s.mine, true, false).first
            .filter { r -> r.kinds.any { it == "flatrate" || it == "free" || it == "ads" } }.map { it.name }
    }

    suspend fun forShow(show: Show): WhereBox {
        if (!_state.value.ready) return WhereBox()
        val t = target(show)
        val al = show.malId?.let { aniList(it) }
        var error = ""
        val data = t?.let {
            try { fetch(it) } catch (e: IOException) { error = e.message.orEmpty(); cached(it) }
        }
        val b = box(data, t, al?.links.orEmpty()).copy(error = error)
        return b.copy(missing = missing(show, b.rows, al?.episodes.orEmpty()))
    }

    private suspend fun missing(show: Show, rows: List<WatchRow>, eps: List<EpisodeLink>): WhereMissing? {
        val mal = show.malId ?: return null
        val total = home.titleList(false)?.first?.get(mal)?.episodes ?: return null
        val nums = Where.missingNumbers(Airing.ownedNumbers(show.episodes.map { Triple(it.file, it.season, it.number) }), total)
        if (nums.isEmpty()) return null
        return WhereMissing(Where.rangesText(nums), nums.size, nums.first(), total, Where.episodeLink(eps, nums.first(), rows), Where.firstRunEnd(nums))
    }

    /** A MyAnimeList, TMDB series or film entry (search results, "Now on …"). */
    suspend fun entry(thing: String, lib: Library?): Pair<WhereEntry, WhereBox>? {
        val s = _state.value
        if (thing.startsWith("mal:")) {
            val mal = thing.removePrefix("mal:").takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: return null
            val info = home.titleList(false)?.first?.get(mal)
            val al = aniList(mal)
            val owned = lib?.shows?.firstOrNull { it.malId == mal }
            val e = WhereEntry(thing, info?.title ?: owned?.title ?: mal, info?.type.orEmpty(), info?.year, info?.episodes,
                info?.picture?.takeIf { it.startsWith("https://") } ?: al?.cover.orEmpty(), al?.description.orEmpty(), al?.genres.orEmpty(),
                owned?.id.orEmpty(), mal, "https://myanimelist.net/anime/$mal")
            if (!s.ready) return e to WhereBox()
            val t = mapping()[mal]
            var error = ""
            val data = t?.let { try { fetch(it) } catch (x: IOException) { error = x.message.orEmpty(); cached(it) } }
            return e to box(data, t, al?.links.orEmpty()).copy(error = error)
        }
        val t = Where.target(thing) ?: return null
        if (!s.ready) return null
        val d: TmdbDetails? = withContext(Dispatchers.IO) {
            try { Where.parseDetails(tmdb("/${t.first}/${t.second}", mapOf("language" to Where.LANGUAGE)), t.first, t.second) } catch (_: Exception) { null }
        }
        if (d == null) return null
        val e = WhereEntry(thing, d.title, if (t.first == "tv") "series" else "movie", d.year, null, Where.posterUrl(d.poster), d.overview, d.genres,
            lib?.shows?.firstOrNull { it.tmdb == thing }?.id.orEmpty(), "", d.url)
        var error = ""
        val data = try { fetch(t) } catch (x: IOException) { error = x.message.orEmpty(); cached(t) }
        return e to box(data, t, emptyList()).copy(error = error)
    }

    // -- search -------------------------------------------------------------------------------------------------

    data class SearchResult(val anime: List<io.github.patschgoo.anibox.home.TitleEntry>, val other: List<TmdbHit>, val error: String, val needsTitles: Boolean)

    /** What isn't in your library: anime from the title list on this device (nothing is sent), series and films from TMDB. */
    suspend fun search(q: String, lib: Library?): SearchResult = withContext(Dispatchers.Default) {
        val query = q.trim().take(100)
        if (query.length < 2) return@withContext SearchResult(emptyList(), emptyList(), "", false)
        val owned = lib?.shows?.mapNotNull { it.malId }?.toSet().orEmpty()
        val titles = home.titleList(false)
        val anime = titles?.second?.search(query, 24)?.filter { it.id !in owned }?.take(12).orEmpty()
        var error = ""
        val other = ArrayList<TmdbHit>()
        if (_state.value.ready) {
            withContext(Dispatchers.IO) {
                try {
                    for (k in Where.KINDS) other += Where.parseSearch(tmdb("/search/$k", mapOf("query" to query, "language" to Where.LANGUAGE, "include_adult" to "false")), k).take(5)
                } catch (e: IOException) { error = e.message.orEmpty() }
            }
        }
        SearchResult(anime, other.sortedByDescending { it.popularity }.take(8), error, titles == null)
    }

    // -- the Library filter, the background look-up and "Now on …" ---------------------------------------------

    /** Show id → (on one of your services, on any service), from the copies on this device. */
    suspend fun libraryFlags(lib: Library): Map<String, Pair<Boolean, Boolean>> = withContext(Dispatchers.IO) {
        val s = _state.value
        if (!s.ready) return@withContext emptyMap()
        val m = mapping(false)
        lib.shows.mapNotNull { sh ->
            val t = Where.target(sh.tmdb) ?: sh.malId?.let { m[it] } ?: return@mapNotNull null
            val data = cached(t) ?: return@mapNotNull null
            val ids = Where.serviceIds(data, s.country, s.paid)
            sh.id to ((if (s.mine.isEmpty()) ids.isNotEmpty() else ids.any { it in s.mine }) to ids.isNotEmpty())
        }.toMap()
    }

    fun fillSoon(lib: Library? = lastLib, force: Boolean = false) {
        val l = lib ?: return
        lastLib = l
        if (!_state.value.ready) return
        if (!force && nowS() - lastFill < Where.FILL_EVERY_S) return
        lastFill = nowS()
        scope.launch(Dispatchers.IO) { fill(l) }
    }

    @Volatile private var lastLib: Library? = null

    private suspend fun fill(lib: Library) = fillLock.withLock {
        try {
            val m = mapping()
            val targets = LinkedHashSet<Pair<String, Int>>()
            lib.shows.forEach { sh -> (Where.target(sh.tmdb) ?: sh.malId?.let { m[it] })?.let { targets += it } }
            val cands = candidates(lib, m)
            cands.forEach { targets += it.third }
            val todo = targets.filter { !fresh(it) }
            var done = 0
            for (t in todo) {
                if (!_state.value.ready) break
                _state.update { it.copy(job = Txt.sOr(R.string.ww_job, "Looking up %1\$d of %2\$d …", done + 1, todo.size)) }
                try { fetch(t) } catch (e: StopError) {
                    DebugLog.w("where", "Look-up stopped", e)
                    break
                } catch (e: IOException) {
                    DebugLog.w("where", "One look-up failed", e)
                }
                done++
                delay(250)
            }
            val s = _state.value
            val items = cands.mapNotNull { c -> cached(c.third)?.let { Triple(c.first, c.second, it) } }
            val fresh = noteArrivals(items, s.country, s.mine)
            DebugLog.i("where", "Where to watch: $done looked up, ${fresh.size} now on your services")
        } catch (e: Exception) {
            DebugLog.w("where", "The background look-up stopped", e)
        } finally {
            _state.update { it.copy(job = "", version = it.version + 1) }
        }
    }

    /** ((thing, title), poster, target) of what isn't on your drives: your Plan to watch and What's missing. */
    private suspend fun candidates(lib: Library, m: Map<String, Pair<String, Int>>): List<Triple<Pair<String, String>, String, Pair<String, Int>>> {
        val titles = home.titleList(false)?.first ?: return emptyList()
        val owned = lib.shows.mapNotNull { it.malId }.toSet()
        val mals = LinkedHashSet<String>()
        try { mals += lists.planned() } catch (_: Exception) { }
        withContext(Dispatchers.Default) {
            for (sh in lib.shows) {
                val mal = sh.malId ?: continue
                if (mals.size > Where.CANDIDATES * 2) break
                try { Missing.forShow(mal, titles, owned).forEach { mals += it.malId } } catch (_: Exception) { }
            }
        }
        return mals.asSequence().filter { it !in owned && it in m }.take(Where.CANDIDATES).map { mal ->
            val info = titles[mal]
            Triple("mal:$mal" to (info?.title ?: mal), info?.picture.orEmpty(), m.getValue(mal))
        }.toList()
    }

    private fun news(): JSONObject = try { JSONObject(newsFile.readText()) } catch (_: Exception) { JSONObject() }

    private suspend fun noteArrivals(items: List<Triple<Pair<String, String>, String, Offers>>, country: String, mine: Set<Int>): List<Arrival> = writeLock.withLock {
        val o = news()
        val seenO = o.optJSONObject("seen") ?: JSONObject()
        val seen = HashMap<String, List<Int>>()
        seenO.keys().forEach { k -> seenO.optJSONArray(k)?.let { a -> seen[k] = (0 until a.length()).map { a.optInt(it) } } }
        val now = nowS()
        val fresh = Where.arrivals(seen, items, country, mine, now)
        val keep = (o.optJSONArray("items")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty())
            .filter { now - it.optLong("at") < Where.NEWS_DAYS * 86400L }
        val all = keep + fresh.map { arrivalJson(it) }
        val out = JSONObject().put("seen", JSONObject().also { j -> seen.forEach { (k, v) -> j.put(k, JSONArray(v)) } }).put("items", JSONArray(all))
        dir.mkdirs()
        ProgressStore.writeAtomic(newsFile, out.toString().toByteArray())
        fresh
    }

    private fun arrivalJson(a: Arrival) = JSONObject().put("thing", a.thing).put("title", a.title).put("poster", a.poster)
        .put("service", a.service).put("name", a.name).put("at", a.at).put("country", a.country)

    /** "Now on your services": the newest first, for your country and services. */
    fun arrivals(): List<Arrival> {
        val s = _state.value
        if (!s.ready) return emptyList()
        val a = news().optJSONArray("items") ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map {
            Arrival(it.optString("thing"), it.optString("title"), it.optString("poster"), it.optInt("service"), it.optString("name"), it.optLong("at"), it.optString("country"))
        }.filter { it.country == s.country && (s.mine.isEmpty() || it.service in s.mine) }.sortedByDescending { it.at }.take(12)
    }

    suspend fun hideArrival(thing: String, service: Int) = writeLock.withLock {
        withContext(Dispatchers.IO) {
            val o = news()
            val a = o.optJSONArray("items") ?: return@withContext
            val keep = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.filterNot { it.optString("thing") == thing && it.optInt("service") == service }
            o.put("items", JSONArray(keep))
            ProgressStore.writeAtomic(newsFile, o.toString().toByteArray())
            _state.update { it.copy(version = it.version + 1) }
        }
    }

    fun listsSignedIn(): Boolean = lists.state.value.accounts.isNotEmpty()

    // -- your lists -----------------------------------------------------------------------------------------------

    /**
     * "I watched these elsewhere": your MyAnimeList/AniList progress goes up to [upto] (never down). Only for a match
     * that's sure or yours, like the tracking box. Returns words for the screen.
     */
    suspend fun watchedElsewhere(show: Show, upto: Int, total: Int?): String {
        if (!(show.certain || show.manual || show.review == "approved")) return Txt.sOr(R.string.ww_err_unsure, "Check the match first (This match is right, or change it).")
        val cards = lists.track(show)
        if (cards.isEmpty()) return Txt.sOr(R.string.ww_err_lists, "Sign in to MyAnimeList or AniList first (Settings → Your lists).")
        val said = ArrayList<String>()
        for (c in cards) {
            if (c.error.isNotEmpty()) { said += "${c.name}: ${c.error}"; continue }
            val e = c.entry
            if (e != null && e.progress >= upto) { said += Txt.sOr(R.string.ww_already, "%1\$s: already that far.", c.name); continue }
            val status = when {
                e?.rewatching == true -> null // a rewatch stays a rewatch (finished by hand)
                total != null && total > 0 && upto >= total -> "completed"
                e == null || e.status in setOf("plan_to_watch", "on_hold", "dropped") -> "watching"
                else -> null
            }
            val err = lists.edit(c.src, show, e, Change(status = status, progress = upto))
            said += err?.let { "${c.name}: $it" } ?: Txt.sOr(R.string.ww_saved_up_to, "%1\$s: up to episode %2\$d.", c.name, upto)
        }
        return said.joinToString("\n")
    }

    /** "Add to Plan to watch" on every list you're signed in to (an entry that's already there stays). */
    suspend fun addToPlan(mal: String, title: String): String {
        val fake = Show(id = "mal:$mal", library = "", folder = title, title = title, malId = mal)
        val cards = lists.track(fake)
        if (cards.isEmpty()) return Txt.sOr(R.string.ww_err_lists, "Sign in to MyAnimeList or AniList first (Settings → Your lists).")
        val said = ArrayList<String>()
        for (c in cards) {
            said += when {
                c.error.isNotEmpty() -> "${c.name}: ${c.error}"
                c.entry != null -> Txt.sOr(R.string.ww_plan_already, "%1\$s: already on your list.", c.name)
                else -> lists.edit(c.src, fake, null, Change(status = "plan_to_watch"))?.let { "${c.name}: $it" }
                    ?: Txt.sOr(R.string.ww_plan_added, "%1\$s: added to Plan to watch.", c.name)
            }
        }
        return said.joinToString("\n")
    }

    private fun nowS() = System.currentTimeMillis() / 1000
}
