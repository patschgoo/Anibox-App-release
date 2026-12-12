package io.github.patschgoo.anibox.data

import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.lists.AniList
import io.github.patschgoo.anibox.lists.Change
import io.github.patschgoo.anibox.lists.Entry
import io.github.patschgoo.anibox.lists.ListSite
import io.github.patschgoo.anibox.lists.Mal
import io.github.patschgoo.anibox.lists.Pasted
import io.github.patschgoo.anibox.lists.PlexLink
import io.github.patschgoo.anibox.lists.PlexMatch
import io.github.patschgoo.anibox.lists.PlexServer
import io.github.patschgoo.anibox.lists.Rules
import io.github.patschgoo.anibox.lists.SignInServer
import io.github.patschgoo.anibox.lists.SignInServer.Companion.esc
import io.github.patschgoo.anibox.lists.SiteError
import io.github.patschgoo.anibox.lists.Token
import io.github.patschgoo.anibox.net.SealedText
import io.github.patschgoo.anibox.net.LocalDrives
import io.github.patschgoo.anibox.sync.Library
import io.github.patschgoo.anibox.sync.ProgressStore
import io.github.patschgoo.anibox.sync.Show
import io.github.patschgoo.anibox.ui.Txt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** A list you're signed in to on this device. [owner]: the profile it belongs to (only their watching counts). */
data class ListAccount(val src: String, val user: String, val owner: String, val sync: Boolean)

/** A sign-in in progress on the phone: the page's address for the QR code. */
data class SignInState(val src: String, val url: String, val done: Boolean = false, val error: String = "")

data class PlexState(
    val signedIn: Boolean = false,
    val server: String = "",
    /** The 4-letter code to type at plex.tv/link while signing in. */
    val code: String = "",
    val busy: Boolean = false,
    val result: String = "",
    val error: String = "",
    val scanNew: Boolean = true,
    val oldLibraries: Boolean = false,
)

data class ListsState(
    val accounts: Map<String, ListAccount> = emptyMap(),
    val signIn: SignInState? = null,
    val plex: PlexState = PlexState(),
    val pending: Int = 0,
    val lastError: String = "",
)

/** One list's box on the show page. */
data class TrackCard(val src: String, val name: String, val entry: Entry?, val total: Int?, val error: String = "")

/**
 * Step 3 of the Shield home-base plan: MyAnimeList and AniList (signed in on the phone through a QR code, with your
 * own apps' Client IDs from the PC), the tracking box, watched episodes counting up on your lists, and Plex (the
 * plex.tv/link code): watched marks both ways and "Show Plex the new episodes". Nothing is ever removed or
 * un-marked by this; locked shows and shows that ask first get nothing written to Plex.
 */
class ListsRepo(
    private val dir: File,
    private val settings: AppSettings,
    private val sync: SyncRepository,
    private val store: ProgressStore,
    private val scope: CoroutineScope,
    private val ownAddress: () -> String,
) {
    private val mal = Mal()
    private val anilist = AniList()
    private val sites: Map<String, ListSite> = mapOf("mal" to mal, "anilist" to anilist)
    private val file get() = File(dir, "lists.json")
    private val queueFile get() = File(dir, "lists-queue.json")
    private val seenFile get() = File(dir, "lists-seen.json")
    private val mutex = Mutex()
    private val _state = MutableStateFlow(ListsState())
    val state: StateFlow<ListsState> = _state.asStateFlow()
    private var server: SignInServer? = null
    private var plexJob: Job? = null

    init {
        dir.mkdirs()
        publish()
        scope.launch { store.state.collect { onProgress(it) } }
        // review LOGIC-003: a match confirmed later (a new library.json) sends what waited for it
        scope.launch { sync.library.collect { if (it != null) onProgress(store.state.value) } }
        scope.launch { delay(5_000); runQueue() }
    }

    // -- saved accounts (tokens sealed with the Android Keystore, never in the sync folder) ------------------------

    private fun load(): JSONObject = try {
        if (file.isFile) JSONObject(file.readText()) else JSONObject()
    } catch (_: Exception) { JSONObject() }

    private fun save(o: JSONObject) = ProgressStore.writeAtomic(file, o.toString().toByteArray())

    private fun token(src: String): Token? {
        val a = load().optJSONObject(src) ?: return null
        val plain = SealedText.open(a.optString("t")) ?: return null
        return try {
            val t = JSONObject(plain)
            Token(t.optString("a"), t.optString("r"), t.optLong("e"), a.optString("user"))
        } catch (_: JSONException) { null }
    }

    private fun putToken(src: String, t: Token, owner: String? = null) {
        val o = load()
        val a = o.optJSONObject(src) ?: JSONObject().put("sync", true)
        val sealed = SealedText.seal(JSONObject().put("a", t.access).put("r", t.refresh).put("e", t.expires).toString())
            ?: throw IOException(Txt.sOr(R.string.lists_err_keystore, "This device can't keep a sign-in safely."))
        a.put("t", sealed).put("user", t.user)
        owner?.let { a.put("owner", it) }
        o.put(src, a)
        save(o)
    }

    private fun accounts(): Map<String, ListAccount> {
        val o = load()
        return listOf("mal", "anilist").mapNotNull { src ->
            val a = o.optJSONObject(src) ?: return@mapNotNull null
            if (a.optString("t").isEmpty()) null else src to ListAccount(src, a.optString("user"), a.optString("owner", "main"), a.optBoolean("sync", true))
        }.toMap()
    }

    private fun publish(update: (ListsState) -> ListsState = { it }) {
        val o = load()
        val p = o.optJSONObject("plex")
        _state.value = update(_state.value).let { s ->
            s.copy(
                accounts = accounts(),
                pending = queue().length(),
                plex = s.plex.copy(
                    signedIn = p?.optString("t")?.isNotEmpty() == true,
                    server = p?.optString("name").orEmpty(),
                    scanNew = o.optBoolean("plexScanNew", true),
                    oldLibraries = o.optBoolean("plexOld", false),
                ),
            )
        }
    }

    fun signOut(src: String) {
        val o = load()
        o.remove(src)
        save(o)
        publish()
    }

    fun setSync(src: String, on: Boolean) {
        val o = load()
        o.optJSONObject(src)?.let { it.put("sync", on); save(o) }
        if (on) baseline() // only episodes watched from now on count
        publish()
    }

    // -- signing in on the phone --------------------------------------------------------------------------------

    private fun clientId(src: String, typed: String = ""): String {
        val fromPc = sync.library.value?.listClients?.get(if (src == "mal") "malClientId" else "anilistClientId").orEmpty()
        val o = load()
        val saved = o.optString("client_$src")
        val id = typed.trim().ifEmpty { fromPc.ifEmpty { saved } }
        if (typed.isNotBlank()) { o.put("client_$src", typed.trim()); save(o) }
        return id
    }

    fun startSignIn(src: String) {
        stopSignIn()
        val address = ownAddress()
        if (address.isEmpty()) {
            publish { it.copy(signIn = SignInState(src, "", error = Txt.sOr(R.string.lists_err_network, "This device isn't on the home network."))) }
            return
        }
        val verifier = Mal.verifier()
        val stateKey = Mal.verifier().take(24)
        val s = SignInServer { form -> page(src, form, verifier, stateKey) }
        val port = s.start()
        server = s
        publish { it.copy(signIn = SignInState(src, "http://$address:$port/${s.key}")) }
    }

    fun stopSignIn() {
        server?.stop()
        server = null
        publish { it.copy(signIn = null) }
    }

    private fun page(src: String, form: Map<String, String>, verifier: String, stateKey: String): String {
        val name = sites.getValue(src).name
        val client = clientId(src, form["client"].orEmpty())
        val body = StringBuilder()
        var note = ""
        val pasted = form["pasted"].orEmpty()
        if (pasted.isNotBlank() && client.isNotEmpty()) {
            try {
                val t = runBlockingIo {
                    when (src) {
                        "mal" -> {
                            val code = Pasted.malCode(pasted, stateKey) ?: throw SiteError(Txt.sOr(R.string.lists_page_bad_paste, "That isn't the address MyAnimeList opened. Copy the whole address and try again."))
                            mal.exchange(client, code, verifier)
                        }
                        else -> Pasted.anilistToken(pasted) ?: throw SiteError(Txt.sOr(R.string.lists_page_bad_paste_al, "That isn't the address AniList opened. Copy the whole address and try again."))
                    }.let { t -> t.copy(user = sites.getValue(src).me(t)) }
                }
                putToken(src, t, owner = store.profile)
                baseline()
                DebugLog.i("lists", "Signed in to $name as ${t.user.isNotEmpty()}")
                publish { it.copy(signIn = it.signIn?.copy(done = true)) }
                scope.launch { delay(2_000); stopSignIn() }
                return html(name, "<p>" + esc(Txt.sOr(R.string.lists_page_done, "Signed in as %1\$s. You can close this page; the TV is ready.", t.user)) + "</p>")
            } catch (e: SiteError) {
                note = if (e.auth && e.code == 0) e.shown else say(e, name)
                DebugLog.w("lists", "$name sign-in not finished", e)
            } catch (e: IOException) {
                note = say(e, name)
            }
        }
        if (client.isEmpty()) {
            body.append("<p>").append(esc(Txt.sOr(R.string.lists_page_client, "Paste your %1\$s app's Client ID (AniBox on the PC: Settings → Plex and your lists). It's the same one the PC uses.", name))).append("</p>")
            body.append("<form method=post><input name=client autocomplete=off><button>").append(esc(Txt.sOr(R.string.lists_page_next, "Next"))).append("</button></form>")
        } else {
            val url = if (src == "mal") mal.authorizeUrl(client, verifier, stateKey) else anilist.authorizeUrl(client)
            body.append("<p>1. <a class=b href=\"").append(esc(url)).append("\">").append(esc(Txt.sOr(R.string.lists_page_open, "Sign in to %1\$s", name))).append("</a></p>")
            body.append("<p>2. ").append(esc(Txt.sOr(R.string.lists_page_copy, "After you allow it, %1\$s opens an address that doesn't load (it's meant for the PC). Copy that whole address from the address bar.", name))).append("</p>")
            body.append("<p>3. ").append(esc(Txt.sOr(R.string.lists_page_paste, "Paste it here:"))).append("</p>")
            body.append("<form method=post><input name=pasted autocomplete=off><button>").append(esc(Txt.sOr(R.string.lists_page_done_button, "Done"))).append("</button></form>")
        }
        if (note.isNotEmpty()) body.append("<p class=e>").append(esc(note)).append("</p>")
        return html(name, body.toString())
    }

    private fun html(title: String, body: String) = """<!doctype html><html><head><meta charset=utf-8><meta name=viewport content="width=device-width,initial-scale=1">
<title>AniBox · ${esc(title)}</title><style>body{background:#07090C;color:#E9EEF4;font:16px/1.5 system-ui,sans-serif;margin:0;padding:24px;max-width:560px}
h1{font-size:22px}a.b,button{display:inline-block;background:#7FD3FF;color:#04121B;border:0;border-radius:12px;padding:12px 18px;font-weight:600;text-decoration:none;font-size:16px}
input{width:100%;box-sizing:border-box;padding:12px;border-radius:10px;border:1px solid #252C37;background:#0F1319;color:#E9EEF4;font-size:16px;margin:0 0 10px}.e{color:#FF6B6B}</style></head>
<body><h1>AniBox · ${esc(title)}</h1>$body</body></html>"""

    /** A failure in words for the screen (the site's own words only go to the debug log). */
    private fun say(e: IOException, site: String): String = when {
        e is SiteError && e.auth -> Txt.sOr(R.string.lists_err_signin, "Sign in again in Settings.")
        e is SiteError && e.retry -> Txt.sOr(R.string.lists_err_busy, "%1\$s is busy right now. Try again later.", site)
        e is SiteError && e.code == 404 -> Txt.sOr(R.string.lists_err_missing, "%1\$s doesn't have this show.", site)
        e is SiteError -> e.shown // review UX-012: in the phone's language
        else -> Txt.sOr(R.string.lists_err_offline, "Couldn't reach %1\$s. Is the internet on?", site)
    }

    private fun <T> runBlockingIo(block: () -> T): T = block() // the page's own thread does the network call

    // -- watched episodes count up ------------------------------------------------------------------------------

    private fun seen(): MutableSet<String> = try {
        val o = if (seenFile.isFile) JSONObject(seenFile.readText()) else JSONObject()
        val a = o.optJSONArray(store.profile) ?: JSONArray()
        (0 until a.length()).map { a.optString(it) }.toMutableSet()
    } catch (_: Exception) { mutableSetOf() }

    private fun saveSeen(keys: Set<String>) {
        val o = try { if (seenFile.isFile) JSONObject(seenFile.readText()) else JSONObject() } catch (_: Exception) { JSONObject() }
        o.put(store.profile, JSONArray(keys.toList()))
        ProgressStore.writeAtomic(seenFile, o.toString().toByteArray())
    }

    /** What's watched now isn't news: only later episodes are sent. */
    private fun baseline() = saveSeen(store.all().filterValues { it.watched }.keys)

    @Volatile private var hasBaseline = false

    /** A match by hand, a certain one, or one approved in Review (the same rule as info files, review LOGIC-003). */
    fun sure(show: Show): Boolean = show.certain || show.manual || show.review == "approved"

    @Synchronized
    private fun onProgress(all: Map<String, io.github.patschgoo.anibox.sync.LocalProgress>) {
        val on = accounts().values.filter { it.sync && ProgressStore.sameProfile(it.owner, store.profile) }
        if (on.isEmpty()) return
        if (!hasBaseline && !seenFile.isFile) { baseline(); hasBaseline = true; return }
        hasBaseline = true
        val before = seen()
        val now = all.filterValues { it.watched }.keys
        val fresh = now - before
        if (fresh.isEmpty()) return
        val lib = sync.library.value ?: return
        // review LOGIC-003: episodes of a show whose match isn't sure yet stay "new": sent once the match is confirmed
        val waiting = fresh.filter { key -> lib.episode(key)?.first?.let { it.malId != null && !sure(it) } == true }.toSet()
        if (waiting.size < fresh.size) saveSeen(before + (fresh - waiting))
        val best = HashMap<String, Pair<Show, Int>>()
        for (key in fresh - waiting) {
            val (show, i) = lib.episode(key) ?: continue
            val mal = show.malId ?: continue
            if (!sure(show)) continue // only a match that's sure
            val n = show.episodes[i].number?.takeIf { it == Math.floor(it) && it > 0 }?.toInt() ?: continue
            if ((best[mal]?.second ?: 0) < n) best[mal] = show to n
        }
        if (best.isEmpty()) return
        val q = queue()
        for (acct in on) for ((mal, sn) in best) q.put(JSONObject().put("src", acct.src).put("mal", mal).put("n", sn.second).put("title", sn.first.title))
        saveQueue(q)
        publish()
        scope.launch { runQueue() }
    }

    private fun queue(): JSONArray = try { if (queueFile.isFile) JSONArray(queueFile.readText()) else JSONArray() } catch (_: Exception) { JSONArray() }
    private fun saveQueue(a: JSONArray) = ProgressStore.writeAtomic(queueFile, a.toString().toByteArray())

    /** Sends what waits; a site that's busy or offline is tried again later; a lost sign-in waits for a new one. */
    suspend fun runQueue() = withContext(Dispatchers.IO) {
        mutex.withLock {
            val q = queue()
            if (q.length() == 0) return@withLock
            val left = JSONArray()
            var error = ""
            for (i in 0 until q.length()) {
                val j = q.optJSONObject(i) ?: continue
                val src = j.optString("src")
                val site = sites[src] ?: continue
                val t = fresh(src)
                if (t == null) { left.put(j); continue }
                try {
                    val (have, total) = site.entry(j.optString("mal"), t)
                    Rules.watched(have, j.optInt("n"), total ?: have?.episodes)?.let { site.save(j.optString("mal"), t, have, it) }
                    DebugLog.i("lists", "${site.name}: episode ${j.optInt("n")} of ${j.optString("mal")} sent")
                } catch (e: SiteError) {
                    if (e.retry || e.auth) left.put(j)
                    error = say(e, site.name)
                    DebugLog.w("lists", "${site.name}: not sent", e)
                } catch (e: IOException) {
                    left.put(j)
                    error = say(e, site.name)
                }
            }
            saveQueue(left)
            publish { it.copy(lastError = error) }
        }
    }

    /** The token, renewed when MyAnimeList's is about to run out. */
    private fun fresh(src: String): Token? {
        val t = token(src) ?: return null
        if (src != "mal" || t.expires == 0L || t.expires - System.currentTimeMillis() > 86_400_000L || t.refresh.isEmpty()) return t
        val client = clientId("mal").ifEmpty { return t }
        return try { mal.refresh(client, t).also { putToken(src, it) } } catch (_: IOException) { t }
    }

    // -- the tracking box on the show page -----------------------------------------------------------------------

    suspend fun track(show: Show): List<TrackCard> = withContext(Dispatchers.IO) {
        val mal = show.malId ?: return@withContext emptyList()
        accounts().keys.map { src ->
            val site = sites.getValue(src)
            val t = fresh(src) ?: return@map TrackCard(src, site.name, null, null, Txt.sOr(R.string.lists_err_signin, "Sign in again in Settings."))
            try {
                val (e, total) = site.entry(mal, t)
                TrackCard(src, site.name, e, total)
            } catch (e: IOException) {
                DebugLog.w("lists", "${site.name}: entry not read", e)
                TrackCard(src, site.name, null, null, say(e, site.name))
            }
        }
    }

    /** MyAnimeList ids on your Plan to watch lists (every list signed in here; one that fails is left out). */
    suspend fun planned(): Set<String> = withContext(Dispatchers.IO) {
        accounts().keys.flatMap { src ->
            val t = fresh(src) ?: return@flatMap emptyList()
            try { sites.getValue(src).planned(t) } catch (e: IOException) { DebugLog.w("lists", "Plan to watch not read", e); emptyList() }
        }.toSet()
    }

    /** A change made by hand in the tracking box (it may lower the count or set a score). */
    suspend fun edit(src: String, show: Show, have: Entry?, change: Change): String? = withContext(Dispatchers.IO) {
        val site = sites[src] ?: return@withContext null
        val mal = show.malId ?: return@withContext null
        val t = fresh(src) ?: return@withContext Txt.sOr(R.string.lists_err_signin, "Sign in again in Settings.")
        try {
            site.save(mal, t, have, change)
            DebugLog.i("lists", "${site.name}: changed by hand on the show page")
            null
        } catch (e: IOException) {
            DebugLog.w("lists", "${site.name}: change not saved", e)
            say(e, site.name)
        }
    }

    // -- Plex -----------------------------------------------------------------------------------------------------

    private fun plexClient(): String {
        val o = load()
        o.optString("plexClient").takeIf { it.isNotEmpty() }?.let { return it }
        val id = "anibox-android-" + io.github.patschgoo.anibox.sync.SyncEngine.hex(8)
        o.put("plexClient", id)
        save(o)
        return id
    }

    fun plexSignIn() {
        plexJob?.cancel()
        plexJob = scope.launch(Dispatchers.IO) {
            val link = PlexLink(plexClient())
            try {
                val pin = link.pin()
                publish { it.copy(plex = it.plex.copy(code = pin.code, error = "", busy = true)) }
                val until = System.currentTimeMillis() + 10 * 60_000L
                var token: String? = null
                while (token == null && System.currentTimeMillis() < until) {
                    delay(2_000)
                    token = link.poll(pin)
                }
                if (token == null) throw SiteError(Txt.sOr(R.string.plex_err_timeout, "The code ran out. Get a new one."))
                val servers = link.servers(token)
                val found = pickServer(servers) ?: throw SiteError(Txt.sOr(R.string.plex_err_no_server, "No Plex server answered on the home network."))
                val sealed = SealedText.seal(found.second) ?: throw IOException(Txt.sOr(R.string.lists_err_keystore, "This device can't keep a sign-in safely."))
                val o = load()
                o.put("plex", JSONObject().put("t", sealed).put("base", found.first).put("name", found.third))
                save(o)
                DebugLog.i("lists", "Plex: signed in, server found")
                publish { it.copy(plex = it.plex.copy(code = "", busy = false, error = "")) }
            } catch (e: SiteError) {
                DebugLog.w("lists", "Plex sign-in not finished", e)
                publish { it.copy(plex = it.plex.copy(code = "", busy = false, error = when (e.code) {
                    404 -> Txt.sOr(R.string.plex_err_timeout, "The code ran out. Get a new one.")
                    0 -> e.shown
                    else -> say(e, "Plex")
                })) }
            } catch (e: IOException) {
                publish { it.copy(plex = it.plex.copy(code = "", busy = false, error = say(e, "Plex"))) }
            }
        }
    }

    fun plexCancel() {
        plexJob?.cancel()
        publish { it.copy(plex = it.plex.copy(code = "", busy = false)) }
    }

    /** (address, token, name): this device's own Plex first (the Shield), then any owned server at home. */
    private fun pickServer(servers: List<PlexLink.Server>): Triple<String, String, String>? {
        val ordered = servers.sortedBy { if (it.owned) 0 else 1 }
        for (s in ordered) {
            for (url in listOf("http://127.0.0.1:32400") + s.urls) {
                try {
                    val id = PlexServer(url, s.token, plexClient()).identity()
                    if (id.isNotEmpty()) return Triple(url, s.token, s.name)
                } catch (_: IOException) {
                }
            }
        }
        return null
    }

    fun plexSignOut() {
        val o = load()
        o.remove("plex")
        save(o)
        publish { it.copy(plex = PlexState()) }
    }

    fun setPlexOption(scanNew: Boolean? = null, old: Boolean? = null) {
        val o = load()
        scanNew?.let { o.put("plexScanNew", it) }
        old?.let { o.put("plexOld", it) }
        save(o)
        publish()
    }

    /**
     * 0.64.0: Plex for the library scan's fallback (films and series not found online): the signed-in server, else
     * Plex on this device without a sign-in when its settings allow 127.0.0.1 without auth. Null when neither answers.
     */
    fun plexForScan(): PlexServer? {
        plexServer()?.let { return it }
        return try {
            PlexServer("http://127.0.0.1:32400", "", plexClient()).takeIf { it.sections().isNotEmpty() }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * 0.72.0 (gap review G10): the signed-in Plex server for playing away from home. The address saved at sign-in is
     * the home one; when it doesn't answer, plex.tv names the server's other addresses (its remote one, Plex's relay).
     * Blocking; null when not signed in or no address answers.
     */
    fun plexForPlaying(): PlexServer? {
        val p = load().optJSONObject("plex") ?: return null
        val token = SealedText.open(p.optString("t")) ?: return null
        val home = PlexServer(p.optString("base"), token, plexClient())
        awayBase?.let { (base, tk, at) -> if (System.currentTimeMillis() - at < 30 * 60_000L) return PlexServer(base, tk, plexClient()) }
        if (runCatching { home.identity() }.getOrDefault("").isNotEmpty()) return home
        val servers = try { PlexLink(plexClient()).servers(token) } catch (_: Exception) { return null }
        val name = p.optString("name")
        for (s in servers.sortedBy { if (it.name == name) 0 else if (it.owned) 1 else 2 }) {
            for (url in s.urls) {
                val px = PlexServer(url, s.token, plexClient())
                if (runCatching { px.identity() }.getOrDefault("").isNotEmpty()) {
                    awayBase = Triple(url, s.token, System.currentTimeMillis())
                    return px
                }
            }
        }
        return null
    }

    @Volatile private var awayBase: Triple<String, String, Long>? = null

    /** 0.72.0: signed in to Plex on this device (Settings → Accounts and Plex). */
    fun plexSignedIn(): Boolean = load().optJSONObject("plex")?.optString("t")?.isNotEmpty() == true

    private fun plexServer(): PlexServer? {
        val p = load().optJSONObject("plex") ?: return null
        val token = SealedText.open(p.optString("t")) ?: return null
        return PlexServer(p.optString("base"), token, plexClient())
    }

    /** Watched marks both ways: Plex's go into AniBox, AniBox's into Plex (only ever on, never off). */
    fun plexMarks() {
        scope.launch(Dispatchers.IO) {
            val px = plexServer() ?: return@launch
            val lib = sync.library.value ?: return@launch
            publish { it.copy(plex = it.plex.copy(busy = true, result = "", error = "")) }
            try {
                val sections = px.sections().filter { it.type == "show" || it.type == "movie" }
                val all = sections.flatMap { s -> if (s.type == "show") px.episodes(s) else emptyList() }
                val paths = HashMap<String, String>()
                for (s in lib.shows) for (e in s.episodes) if (e.path.isNotEmpty()) paths[e.key] = e.path
                val prog = store.all()
                val skip = lib.shows.filter { it.lock == "locked" || it.ask }.flatMap { s -> s.episodes.map { it.key } }.toSet()
                val legacy = if (load().optBoolean("plexOld", false)) emptySet() else sections.filter { it.legacy }.map { it.key }.toSet()
                val plan = PlexMatch.plan(all, paths, prog.filterValues { it.watched }.keys, prog.filterValues { it.unmarkedByHand }.keys, skip, legacy)
                if (plan.toAniBox.isNotEmpty()) store.setWatched(plan.toAniBox, true)
                var sent = 0
                for (p in plan.toPlex) {
                    try { px.scrobble(p.ratingKey); sent++ } catch (e: SiteError) { if (e.auth) throw e }
                }
                store.save()
                sync.flush()
                DebugLog.i("lists", "Plex marks: ${plan.matched} matched, ${plan.toAniBox.size} into AniBox, $sent into Plex")
                val text = Txt.sOr(R.string.plex_marks_done, "%1\$d episodes found in both. %2\$d newly watched here, %3\$d marked watched in Plex.", plan.matched, plan.toAniBox.size, sent)
                publish { it.copy(plex = it.plex.copy(busy = false, result = text)) }
            } catch (e: IOException) {
                DebugLog.w("lists", "Plex marks not done", e)
                publish { it.copy(plex = it.plex.copy(busy = false, error = say(e, "Plex"))) }
            }
        }
    }

    /**
     * After a library run that found new episodes: Plex scans only those show folders, and only in libraries with
     * Plex's own agents (the old plug-in libraries are never asked to scan).
     */
    fun plexScan(folders: List<String>) {
        if (folders.isEmpty() || !load().optBoolean("plexScanNew", true)) return
        scope.launch(Dispatchers.IO) {
            val px = plexServer() ?: return@launch
            try {
                val sections = px.sections().filter { !it.legacy }
                var asked = 0
                for (f in folders.distinct()) {
                    val sec = sections.firstOrNull { s -> s.locations.any { loc -> f.startsWith(loc.trimEnd('/') + "/") } } ?: continue
                    px.scanFolder(sec, f)
                    asked++
                }
                DebugLog.i("lists", "Plex asked to scan $asked new folder(s)")
            } catch (e: IOException) {
                DebugLog.w("lists", "Plex scan not asked", e)
            }
        }
    }

    companion object {
        /** A show folder as Plex on this Shield sees it: /storage/XXXX-XXXX/<path on the drive>. */
        fun plexFolder(lib: Library, show: Show): String? {
            val e = show.episodes.firstOrNull { it.share != null && it.path.isNotEmpty() } ?: return null
            val share = lib.share(e.share) ?: return null
            val root = LocalDrives.root(share.share) ?: return null
            return File(root, e.path).parentFile?.path
        }
    }
}
