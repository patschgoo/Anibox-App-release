package io.github.patschgoo.anibox

import io.github.patschgoo.anibox.ui.Txt
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.patschgoo.anibox.data.SyncStatus
import io.github.patschgoo.anibox.net.Found
import io.github.patschgoo.anibox.net.Reach
import io.github.patschgoo.anibox.net.Problem
import io.github.patschgoo.anibox.net.SignIn
import io.github.patschgoo.anibox.net.SmbProblem
import io.github.patschgoo.anibox.net.SmbConnection
import io.github.patschgoo.anibox.net.SmbTarget
import io.github.patschgoo.anibox.sync.LibraryResult
import io.github.patschgoo.anibox.sync.QrCode
import io.github.patschgoo.anibox.sync.QrResult
import io.github.patschgoo.anibox.sync.SyncTarget
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.net.LocalDrives
import io.github.patschgoo.anibox.data.Downloads
import io.github.patschgoo.anibox.net.Use
import io.github.patschgoo.anibox.player.Sidecars
import io.github.patschgoo.anibox.sync.Episode
import java.io.IOException

/** The setup's steps: how to get the folder, then the sign-in. */
enum class SetupStep { CHOOSE, SCAN, PASTE, TYPE, SIGN_IN, PICK_LOCAL, BROWSE }

data class SetupState(
    val step: SetupStep = SetupStep.CHOOSE,
    val target: SyncTarget? = null,
    val user: String = "",
    val busy: Boolean = false,
    val error: String? = null,
    val problem: Problem? = null,
    /** The host wasn't found: the sign-in step also asks for its address. */
    val askAddress: Boolean = false,
    /** Coming from Settings → "Sign in again" / "Change the folder" (Back returns to the app). */
    val fromSettings: Boolean = false,
    /** A drive is plugged into this device (the Shield): offer "Use this device's own drives". */
    val localDrives: Boolean = false,
    /** "Use this device's own drives" found no sync folder: offer "Start without a PC". */
    val noSyncFolder: Boolean = false,
    /** The share took the sign-in but the folder isn't there: offer "Pick the folder" (BROWSE). */
    val canBrowse: Boolean = false,
    /** Final review #3: the folder came from a device found on the Wi-Fi (its name and address), so the
     *  sign-in step says where the password goes. Anything on the Wi-Fi can say it's AniBox. */
    val foundOn: String = "",
)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    val graph = app.graph
    val library = graph.sync.library

    /** Opened from outside: the TV home screen's Continue watching (play) or the remote's search (text). */
    sealed class Outside { data class Play(val show: String, val episode: String) : Outside(); data class Open(val show: String) : Outside(); data class Search(val text: String) : Outside(); data class Cast(val show: String, val episode: String, val atMs: Long) : Outside() }
    val outside = MutableStateFlow<Outside?>(null)
    fun fromOutside(intent: android.content.Intent?) {
        if (intent == null) return
        io.github.patschgoo.anibox.tv.WatchNext.parse(intent.data)?.let { (s, e) -> outside.value = Outside.Play(s, e); return }
        // 0.73.0: the player's cast button (PlayerActivity); it only opens CastApp's sheet, where the user picks the TV
        if (intent.action == io.github.patschgoo.anibox.cast.TvRemote.ACTION_CAST_FROM_PLAYER) {
            val s = intent.getStringExtra("show").orEmpty()
            val e = intent.getStringExtra("episode").orEmpty()
            if (s.isNotEmpty() && e.isNotEmpty()) outside.value = Outside.Cast(s, e, intent.getLongExtra("at_ms", 0))
            return
        }
        intent.data?.takeIf { it.scheme == "anibox" && it.authority == "show" }?.getQueryParameter("show")?.let { outside.value = Outside.Open(it); return }
        if (intent.action == android.content.Intent.ACTION_SEARCH || intent.action == "com.google.android.gms.actions.SEARCH_ACTION") {
            val q = intent.getStringExtra(android.app.SearchManager.QUERY)?.trim().orEmpty()
            if (q.isNotEmpty()) outside.value = Outside.Search(q)
        }
    }
    val progress = graph.store.state
    val status = graph.sync.status
    val settingsVersion = graph.settings.version

    private val _setup = MutableStateFlow(SetupState(localDrives = LocalDrives.volumes().isNotEmpty()))
    val setup: StateFlow<SetupState> = _setup.asStateFlow()

    // 0.52.0: a new install has its Sync folder at once; the setup still opens once (settings.setupDone)
    private val _setupOpen = MutableStateFlow(graph.settings.target == null || !graph.settings.setupDone)

    private fun setupFinished() {
        graph.settings.setupDone = true
        _setupOpen.value = false
    }

    /** True while the setup is shown (no folder yet, or opened again from Settings). */
    val setupOpen: StateFlow<Boolean> = _setupOpen.asStateFlow()

    private var syncJob: Job? = null

    init {
        // Lines that couldn't be sent wait in the queue: try again now and then.
        viewModelScope.launch {
            while (isActive) {
                delay(120_000)
                if (graph.store.pending().isNotEmpty()) graph.sync.flush()
            }
        }
    }

    fun setProfile(id: String) {
        if (graph.kids.pinKind(id).isNotEmpty()) {
            _pinFor.value = graph.sync.profiles.firstOrNull { it.id == id }
            return
        }
        graph.kids.go(id)
        syncNow()
    }

    // -- who's watching -------------------------------------------------------------------------------------

    private val _whoOpen = MutableStateFlow(false)
    /** "Who's watching?" is shown (at start, with more than one profile). */
    val whoOpen: StateFlow<Boolean> = _whoOpen.asStateFlow()
    private val _pinFor = MutableStateFlow<io.github.patschgoo.anibox.sync.ProfileInfo?>(null)
    /** The profile whose PIN is being asked for. */
    val pinFor: StateFlow<io.github.patschgoo.anibox.sync.ProfileInfo?> = _pinFor.asStateFlow()
    private var whoAsked = false

    /** Once per start, as soon as the library is there. */
    fun maybeAskWho() {
        if (whoAsked || graph.sync.library.value == null) return
        whoAsked = true
        graph.kids.backToKids("AniBox started") // 0.86.0 (kids lock 5 A)
        graph.kids.startAs()?.let { kid ->
            // round 2, pick 1 A: a kids-only device starts as its kid, no Who's watching
            if (!io.github.patschgoo.anibox.sync.ProgressStore.sameProfile(kid.id, graph.settings.profile)) graph.kids.go(kid.id)
            return
        }
        val profiles = graph.sync.profiles
        val current = graph.sync.library.value?.let { graph.store.profile }
        if (profiles.size > 1 && (graph.settings.askWho || profiles.none { it.id == current && !it.hasPin })) _whoOpen.value = true
    }

    fun pickWho(id: String) {
        if (graph.kids.pinKind(id).isNotEmpty()) {
            _pinFor.value = graph.sync.profiles.firstOrNull { it.id == id }
            return
        }
        graph.kids.go(id)
        _whoOpen.value = false
        syncNow()
        checkAlerts()
    }

    fun closeWho() { _whoOpen.value = false }

    /** Audit item 6 A: Who's watching from the profile page (a kids profile has no Settings to switch in). */
    fun openWho() { if (graph.sync.profiles.size > 1) _whoOpen.value = true }

    /** 0.86.0: what the PIN window asks for: "own" (the profile's PIN) or "grownup" (any grown-up's, to leave Kids). */
    fun pinKindFor(id: String): String = graph.kids.pinKind(id)

    /** The PIN for [_pinFor]: right = that profile watches (0.86.0: a grown-up's to leave Kids, a wait after 5 wrong). */
    suspend fun enterPin(pin: String): io.github.patschgoo.anibox.data.KidsLock.Check {
        val p = _pinFor.value ?: return io.github.patschgoo.anibox.data.KidsLock.Check.Wrong
        val r = withContext(Dispatchers.Default) { graph.kids.unlock(p.id, pin) }
        if (r == io.github.patschgoo.anibox.data.KidsLock.Check.Ok) {
            _pinFor.value = null
            _whoOpen.value = false
            syncNow()
            checkAlerts()
        }
        return r
    }

    // -- kids lock (0.86.0) ---------------------------------------------------------------------------------------

    /** Wrong PINs on any device since a grown-up last saw them: shown once to the next grown-up (10 A). */
    val pinAlerts = MutableStateFlow<List<Triple<String, Double, Int>>>(emptyList())

    fun checkAlerts() {
        if (graph.kids.activeKids()) return
        val a = graph.kids.alerts()
        if (a.isNotEmpty()) pinAlerts.value = a
        kidAsks.value = graph.kids.openAsks()
    }

    /** Round 2, pick 2 A: a kid's asks no grown-up answered yet, shown one by one to the next grown-up here. */
    val kidAsks = MutableStateFlow<List<Triple<io.github.patschgoo.anibox.sync.ProfileInfo, String, Double>>>(emptyList())

    fun answerAsk(kid: io.github.patschgoo.anibox.sync.ProfileInfo, showId: String, allow: Boolean) {
        graph.kids.answer(kid, showId, allow)
        kidAsks.value = kidAsks.value.filterNot { it.first.id == kid.id && it.second == showId }
        syncNow()
    }

    fun asksLater() { kidAsks.value = emptyList() }

    fun alertsSeen() {
        pinAlerts.value = emptyList()
        graph.kids.alertsSeen()
    }

    /** A note that AniBox went back to the kids profile by itself ("Back to Mia: …"). */
    val backNote = MutableStateFlow<String?>(null)

    /** 30 minutes nobody used AniBox: back to the kids profile (checked on coming back and every minute). */
    fun idleCheck() {
        graph.kids.idleCheck()?.let { name ->
            backNote.value = Txt.sOr(R.string.klock_back_idle, "Back to %1\$s: nobody used AniBox for 30 minutes.", name)
            _pinFor.value = null
            syncNow()
        }
    }

    fun cancelPin() { _pinFor.value = null }

    // -- decisions (matches, review, locks, Ask first, titles, collections, hiding) and History with Undo ------

    private fun nowS() = System.currentTimeMillis() / 1000.0

    private fun dec(kind: String, show: String = "", value: String = "", library: String = "", confirmAsk: Boolean = false,
                    col: String = "", name: String = "", profile: String = "") =
        io.github.patschgoo.anibox.sync.Decision(nowS(), graph.home.deviceName(), kind, show, library, value, confirmAsk, col, name, profile)

    private fun showName(id: String): String = graph.sync.library.value?.show(id)?.title ?: id.substringAfterLast('\\')

    /** A decision from the Match and lock box, Review or Locks per library; it goes into History with its Undo. */
    fun decide(kind: String, show: String = "", value: String = "", library: String = "", confirmAsk: Boolean = false) {
        val D = io.github.patschgoo.anibox.sync.Decision
        val lib = graph.sync.library.value
        val s = lib?.show(show)
        val undo: List<io.github.patschgoo.anibox.sync.Decision> = when (kind) {
            D.LOCK -> s?.let { listOf(dec(D.LOCK, show, it.lock, confirmAsk = true)) }
            D.ASK -> s?.let { listOf(dec(D.ASK, show, if (it.ask) "1" else "0", confirmAsk = true)) }
            D.LATER -> s?.let { listOf(dec(D.LATER, show, if (it.review == "later") "1" else "0")) }
            D.MATCH -> s?.malId?.let { listOf(dec(D.MATCH, show, it)) }
            D.TITLE -> s?.let { listOf(dec(D.TITLE, show, it.titlePick, confirmAsk = true)) }
            D.LIBRARY -> lib?.shows?.filter { it.library == library }?.map { dec(D.LOCK, it.id, it.lock, confirmAsk = true) }
            else -> null
        }.orEmpty()
        val name = showName(show)
        val title = when (kind) {
            D.LOCK -> Txt.sOr(R.string.hist_lock, "%1\$s: %2\$s", name, lockWord(value))
            D.ASK -> Txt.sOr(if (value == "1") R.string.hist_ask_on else R.string.hist_ask_off, if (value == "1") "%1\$s asks first" else "%1\$s no longer asks first", name)
            D.LATER -> Txt.sOr(if (value == "1") R.string.hist_later_on else R.string.hist_later_off, if (value == "1") "%1\$s: later" else "%1\$s: back from later", name)
            D.MATCH -> Txt.sOr(R.string.hist_match, "%1\$s: match changed", name)
            D.SURE -> Txt.sOr(R.string.hist_sure, "%1\$s: match confirmed", name)
            D.APPROVE -> Txt.sOr(R.string.hist_approve, "%1\$s: approved", name)
            D.TITLE -> Txt.sOr(R.string.hist_title, "%1\$s: title %2\$s", name, titleWord(value))
            D.LIBRARY -> Txt.sOr(R.string.hist_library, "Every show in %1\$s: %2\$s", library, lockWord(value))
            else -> "$kind $name"
        }
        change(title, "", listOf(dec(kind, show, value, library, confirmAsk)), undo, ask = s?.ask == true)
        DebugLog.i("decide", "$kind ${show.ifEmpty { library }} = $value${if (confirmAsk) " (asked)" else ""}")
    }

    /** Several decisions as one change, with one Undo in History. */
    fun change(title: String, detail: String, decisions: List<io.github.patschgoo.anibox.sync.Decision>,
               undo: List<io.github.patschgoo.anibox.sync.Decision>, ask: Boolean = false) {
        if (decisions.isEmpty()) return
        decisions.forEach { graph.sync.decide(it) }
        graph.history.add(io.github.patschgoo.anibox.data.HistoryEntry(
            io.github.patschgoo.anibox.data.HistoryLog.newId(), nowS(), title, detail, graph.store.profile, undo, emptyMap(), ask,
        ))
        syncNow()
    }

    private fun lockWord(v: String) = when (v) {
        "open" -> Txt.sOr(R.string.dec_lock_open, "Open")
        "semi" -> Txt.sOr(R.string.dec_lock_semi, "Semi-locked")
        else -> Txt.sOr(R.string.dec_lock_locked, "Locked")
    }

    fun titleWord(v: String) = when (v) {
        "original" -> Txt.sOr(R.string.title_original, "Romaji")
        "english" -> Txt.sOr(R.string.title_english, "English")
        "german" -> Txt.sOr(R.string.title_german, "German")
        else -> Txt.sOr(R.string.title_library, "Library default")
    }

    /** The title language of [ids] (the selection bar or a show's page). Locked shows are left out; shows that ask
     * first only with [confirmAsk]. Returns how many changed. */
    fun setTitles(ids: Collection<String>, pick: String, confirmAsk: Boolean): Int {
        val D = io.github.patschgoo.anibox.sync.Decision
        val lib = graph.sync.library.value ?: return 0
        val shows = ids.mapNotNull { lib.show(it) }.filter { it.lock != "locked" && it.malId != null && (!it.ask || confirmAsk) && it.titlePick != pick }
        if (shows.isEmpty()) return 0
        val title = if (shows.size == 1) Txt.sOr(R.string.hist_title, "%1\$s: title %2\$s", shows[0].title, titleWord(pick))
        else Txt.sOr(R.string.hist_title_many, "%1\$d shows: title %2\$s", shows.size, titleWord(pick))
        change(title, "", shows.map { dec(D.TITLE, it.id, pick, confirmAsk = confirmAsk) }, shows.map { dec(D.TITLE, it.id, it.titlePick, confirmAsk = true) },
            ask = shows.any { it.ask })
        return shows.size
    }

    /** A lock for several shows: tightening always, loosening a show that asks first only with [confirmAsk]. */
    fun setLocks(ids: Collection<String>, state: String, confirmAsk: Boolean): Int {
        val D = io.github.patschgoo.anibox.sync.Decision
        val lib = graph.sync.library.value ?: return 0
        val shows = ids.mapNotNull { lib.show(it) }.filter { it.lock != state && (D.rank(state) >= D.rank(it.lock) || !it.ask || confirmAsk) }
        if (shows.isEmpty()) return 0
        change(Txt.sOr(R.string.hist_lock_many, "%1\$d shows: %2\$s", shows.size, lockWord(state)), "",
            shows.map { dec(D.LOCK, it.id, state, confirmAsk = confirmAsk) }, shows.map { dec(D.LOCK, it.id, it.lock, confirmAsk = true) }, ask = shows.any { it.ask })
        return shows.size
    }

    /** Adds shows to a hand-picked collection, or to a new one called [newName] (then [colId] is ignored). */
    fun addToCollection(ids: Collection<String>, colId: String, newName: String = ""): Int {
        val D = io.github.patschgoo.anibox.sync.Decision
        val lib = graph.sync.library.value ?: return 0
        val name = newName.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ").take(120)
        val out = ArrayList<io.github.patschgoo.anibox.sync.Decision>()
        val undo = ArrayList<io.github.patschgoo.anibox.sync.Decision>()
        val col: String
        val colName: String
        if (name.isNotEmpty()) {
            col = D.newCollectionId(); colName = name
            out += dec(D.COLLECTION, value = "new", col = col, name = name)
            undo += dec(D.COLLECTION, value = "delete", col = col)
        } else {
            val c = lib.collections.firstOrNull { it.id == colId && it.byHand } ?: return 0
            col = c.id; colName = c.name
        }
        val have = lib.collections.firstOrNull { it.id == col }?.shows.orEmpty().toSet()
        val adds = ids.filter { it !in have && lib.show(it) != null }
        adds.forEach { out += dec(D.COLLECTION, it, "add", col = col); if (name.isEmpty()) undo += dec(D.COLLECTION, it, "remove", col = col) }
        if (out.isEmpty()) return 0
        change(if (name.isNotEmpty()) Txt.sOr(R.string.hist_col_new, "Collection “%1\$s” made", colName)
        else Txt.sOr(R.string.hist_col_add, "“%2\$s”: %1\$d added", adds.size, colName), "", out, undo)
        return adds.size
    }

    fun removeFromCollection(ids: Collection<String>, colId: String): Int {
        val D = io.github.patschgoo.anibox.sync.Decision
        val c = graph.sync.library.value?.collections?.firstOrNull { it.id == colId && it.byHand } ?: return 0
        val gone = ids.filter { it in c.shows }
        if (gone.isEmpty()) return 0
        change(Txt.sOr(R.string.hist_col_remove, "“%2\$s”: %1\$d taken out", gone.size, c.name), "",
            gone.map { dec(D.COLLECTION, it, "remove", col = c.id) }, gone.map { dec(D.COLLECTION, it, "add", col = c.id) })
        return gone.size
    }

    fun renameCollection(colId: String, newName: String) {
        val D = io.github.patschgoo.anibox.sync.Decision
        val c = graph.sync.library.value?.collections?.firstOrNull { it.id == colId && it.byHand } ?: return // smart ones: PC only
        val name = newName.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ").take(120)
        if (name.isEmpty() || name == c.name) return
        change(Txt.sOr(R.string.hist_col_rename, "Collection renamed to “%1\$s”", name), c.name,
            listOf(dec(D.COLLECTION, value = "rename", col = c.id, name = name)), listOf(dec(D.COLLECTION, value = "rename", col = c.id, name = c.name)))
    }

    fun pinCollection(colId: String, pin: Boolean) {
        val D = io.github.patschgoo.anibox.sync.Decision
        val c = graph.sync.library.value?.collections?.firstOrNull { it.id == colId && it.byHand } ?: return // smart ones: PC only
        change(Txt.sOr(if (pin) R.string.hist_col_pin else R.string.hist_col_unpin, if (pin) "“%1\$s” on Home" else "“%1\$s” off Home", c.name), "",
            listOf(dec(D.COLLECTION, value = if (pin) "pin" else "unpin", col = c.id)),
            listOf(dec(D.COLLECTION, value = if (pin) "unpin" else "pin", col = c.id)))
    }

    /** Deletes a collection (only the list; the shows stay). Undo makes it again with the same shows. */
    fun deleteCollection(colId: String) {
        val D = io.github.patschgoo.anibox.sync.Decision
        val c = graph.sync.library.value?.collections?.firstOrNull { it.id == colId && it.byHand } ?: return // smart ones: PC only
        val again = D.newCollectionId()
        val undo = listOf(dec(D.COLLECTION, value = "new", col = again, name = c.name)) +
            c.shows.map { dec(D.COLLECTION, it, "add", col = again) } + (if (c.pinned) listOf(dec(D.COLLECTION, value = "pin", col = again)) else emptyList())
        change(Txt.sOr(R.string.hist_col_delete, "Collection “%1\$s” deleted", c.name), "", listOf(dec(D.COLLECTION, value = "delete", col = c.id)), undo)
    }

    /** Hides shows from a kids profile, or shows them to it again. */
    fun hideFor(ids: Collection<String>, profileId: String, hide: Boolean): Int {
        val D = io.github.patschgoo.anibox.sync.Decision
        val p = graph.sync.profiles.firstOrNull { it.id == profileId && it.kids } ?: return 0
        val todo = ids.filter { (it in p.hidden) != hide }
        if (todo.isEmpty()) return 0
        val v = if (hide) "1" else "0"
        val back = if (hide) "0" else "1"
        change(Txt.sOr(if (hide) R.string.hist_hide else R.string.hist_unhide, if (hide) "Hidden from %2\$s: %1\$d" else "Shown again to %2\$s: %1\$d", todo.size, p.name), "",
            todo.map { dec(D.HIDE, it, v, profile = p.id) }, todo.map { dec(D.HIDE, it, back, profile = p.id) })
        return todo.size
    }

    /** History → Undo: the lists go back (with fresh times, so they win), the episodes get their progress back. */
    fun undo(entry: io.github.patschgoo.anibox.data.HistoryEntry): String? {
        if (!entry.canUndo) return null
        if (entry.rows.isNotEmpty() && !io.github.patschgoo.anibox.sync.ProgressStore.sameProfile(entry.profile.ifEmpty { "main" }, graph.store.profile)) {
            return Txt.sOr(R.string.hist_other_profile, "That was done in another profile. Switch to it first.")
        }
        val t = nowS()
        entry.undo.forEachIndexed { i, d -> graph.sync.decide(d.copy(t = t + i * 0.001, device = graph.home.deviceName())) }
        var kept = 0
        if (entry.rows.isNotEmpty()) {
            kept = graph.store.restore(entry.rows, entry.t).second
            viewModelScope.launch(Dispatchers.IO) { graph.store.save(); graph.sync.flush() }
        }
        graph.history.markUndone(entry.id, t)
        syncNow()
        return if (kept > 0) Txt.sOr(R.string.hist_kept, "Undone. %1\$d episodes you played since keep their new progress.", kept) else null
    }

    suspend fun titles(download: Boolean) = graph.home.titleList(download)
    suspend fun titleEntry(id: String) = graph.home.titleEntries()?.get(id)

    fun syncNow() {
        if (syncJob?.isActive == true || graph.settings.target == null) return
        syncJob = viewModelScope.launch {
            graph.sync.sync()
            graph.devices.refresh(graph.sync.library.value, force = true)
        }
    }

    /** The app came to the front: sync again if the last good sync is more than a minute old. */
    fun syncIfStale() {
        if (System.currentTimeMillis() - graph.sync.lastSuccess > 60_000) syncNow()
        else graph.devices.refresh(graph.sync.library.value)
        graph.home.runIfDue()
        graph.update.checkIfDue()
    }

    fun setWatched(keys: Collection<String>, watched: Boolean) {
        val before = keys.associateWith { graph.store.get(it) }
        graph.store.setWatched(keys, watched)
        val title = Txt.sOr(if (watched) R.string.hist_watched else R.string.hist_unwatched,
            if (watched) "Marked watched: %1\$d episodes" else "Marked not watched: %1\$d episodes", keys.size)
        val shows = keys.mapNotNull { graph.sync.library.value?.episode(it)?.first?.title }.distinct()
        remember(title, shows.take(3).joinToString(", ") + if (shows.size > 3) " …" else "", before)
        viewModelScope.launch(Dispatchers.IO) {
            graph.store.save()
            graph.sync.flush()
        }
    }

    private fun remember(title: String, detail: String, rows: Map<String, io.github.patschgoo.anibox.sync.LocalProgress?>) {
        graph.history.add(io.github.patschgoo.anibox.data.HistoryEntry(
            io.github.patschgoo.anibox.data.HistoryLog.newId(), graph.store.now(), title, detail, graph.store.profile, emptyList(), rows,
        ))
    }

    /**
     * "Start again from here" (the PC's 1.11): this episode and every later one count as not watched again,
     * earlier ones stay watched, Continue starts here. Kept in History with Undo; your lists aren't lowered.
     */
    fun startAgain(show: io.github.patschgoo.anibox.sync.Show, key: String) {
        val i = show.episodes.indexOfFirst { it.key == key }
        if (i < 0) return
        val keys = show.episodes.drop(i).map { it.key }
        val before = keys.associateWith { graph.store.get(it) }
        graph.store.setWatched(keys, false)
        remember(Txt.sOr(R.string.hist_restart, "%1\$s again from %2\$s", show.title, show.episodes[i].label), "", before)
        viewModelScope.launch(Dispatchers.IO) {
            graph.store.save()
            graph.sync.flush()
        }
    }

    // -- downloads ----------------------------------------------------------------------------------------

    val downloads = graph.downloads.states

    /** Keeps [e] on this phone (the video and its subtitle files), one download after the other. */
    fun download(e: Episode) {
        graph.downloads.start({ graph.downloadRequest(e) }, e.key)
    }

    fun removeDownload(key: String) = graph.downloads.remove(key)

    // -- setup ------------------------------------------------------------------------------------------

    fun openSetup(signInOnly: Boolean) {
        val t = graph.settings.target
        _setup.value = if (signInOnly && t != null) {
            SetupState(step = SetupStep.SIGN_IN, target = t, user = graph.credentials.forHost(t.host)?.user ?: "", fromSettings = true)
        } else {
            SetupState(fromSettings = t != null)
        }.copy(localDrives = LocalDrives.volumes().isNotEmpty())
        _setupOpen.value = true
    }

    fun closeSetup() {
        if (graph.settings.target != null) setupFinished()
    }

    /** 0.52.0: Settings → Sync folder → Change…: moves it (copy, check, switch, delete the old copies). What to show. */
    suspend fun moveSyncFolder(parent: java.io.File): String = graph.ownSync.moveTo(parent)

    /** 0.52.0: the setup's "Use this device's own drives" saves the ticked libraries only (Scan now reads them). */
    fun savePicks(picks: List<io.github.patschgoo.anibox.home.LibraryPick>) {
        graph.home.savePicks(picks)
        graph.linkRepo.aboutChanged()
    }

    fun setupStep(step: SetupStep) {
        _setup.value = _setup.value.copy(step = step, error = null, problem = null)
    }

    /** Back inside the setup: true when it was handled. */
    fun setupBack(): Boolean {
        val s = _setup.value
        if (s.busy) return true
        return when (s.step) {
            SetupStep.CHOOSE -> if (s.fromSettings) { closeSetup(); true } else false
            SetupStep.BROWSE -> { setupStep(SetupStep.SIGN_IN); true }
            SetupStep.SIGN_IN -> if (s.fromSettings && s.target == graph.settings.target) { closeSetup(); true } else { setupStep(SetupStep.CHOOSE); true }
            else -> { setupStep(SetupStep.CHOOSE); true }
        }
    }

    /** The text of the QR code (scanned or pasted). Returns an error message, or null when it was taken. */
    fun useQrText(text: String): String? = when (val r = QrCode.parse(text)) {
        is QrResult.Bad -> r.message.also { _setup.value = _setup.value.copy(error = it) }
        is QrResult.Ok -> {
            graph.linkRepo.fromQr(text) // 0.40.0: the code may carry AniBox Link's key
            useTarget(r.target)
            null
        }
    }

    fun useTyped(host: String, share: String, folder: String): String? {
        val h = host.trim().trim('\\', '/')
        val s = share.trim().trim('\\', '/')
        if (h.isEmpty()) return Txt.sOr(R.string.err_type_host, "Type the Shield's name or address.")
        if (s.isEmpty()) return Txt.sOr(R.string.err_type_share, "Type the share's name (the drive's name as Windows shows it).")
        val ip = QrCode.isIpv4(h)
        val ts = ip && Reach.isTailscale(h)
        useTarget(SyncTarget(h, s, SyncTarget.syncFolder(folder), address = if (ip && !ts) h else "", tailscale = if (ts) h else ""))
        return null
    }

    /** Settings → "Use this device's own drives" (A2/A3): finds the sync folder on a plugged-in drive, no password. */
    fun useLocal() {
        if (_setup.value.busy) return
        _setup.value = _setup.value.copy(busy = true, error = null, problem = null)
        viewModelScope.launch {
            try {
                val found = withContext(Dispatchers.IO) { LocalDrives.targets() }
                val t = found.firstOrNull()
                if (t != null) {
                    finishLocal(t)
                    return@launch
                }
                // 0.36.2: an "AniBox Sync" folder that was made here but has no library yet is used as it is
                val empty = withContext(Dispatchers.IO) { LocalDrives.syncFolders(empty = true).firstOrNull() }
                if (empty != null) {
                    startHere(java.io.File(empty.first, empty.second))
                    return@launch
                }
                _setup.value = _setup.value.copy(
                    busy = false,
                    noSyncFolder = true,
                    error = Txt.sOr(
                        R.string.setup_local_none,
                        "There's no AniBox Sync folder on this device's drives yet. Tap “Start without a PC” and this device makes one and keeps the library itself, or use “Pick the folder” to choose where it goes.",
                    ),
                )
            } catch (e: Throwable) {
                setupFailed("Use this device's own drives", e)
            }
        }
    }

    /** "Start without a PC": this device makes its own sync folder and keeps the library itself. */
    fun startWithoutPc() {
        if (_setup.value.busy) return
        _setup.value = _setup.value.copy(busy = true, error = null, problem = null)
        viewModelScope.launch {
            try {
                // An AniBox Sync folder made here before (an earlier try) is used again instead of a second one.
                val empty = withContext(Dispatchers.IO) { LocalDrives.syncFolders(empty = true).firstOrNull() }
                startHere(empty?.let { java.io.File(it.first, it.second) })
            } catch (e: Throwable) {
                setupFailed("Start without a PC", e)
            }
        }
    }

    /** Makes (or takes) the AniBox Sync folder at [at] (null = the first drive) and closes the setup. */
    private suspend fun startHere(at: java.io.File?) {
        val err = graph.home.startWithoutPc(at = at)
        if (err != null) {
            _setup.value = _setup.value.copy(busy = false, error = err)
            return
        }
        _setup.value = SetupState()
        setupFinished()
        try { graph.nearby.refresh() } catch (e: Exception) { DebugLog.w("setup", "Nearby refresh failed", e) }
    }

    /** 0.36.2: a setup step went wrong: the reason on the screen and in the debug log, never a closed app. */
    private fun setupFailed(what: String, e: Throwable) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        DebugLog.e("setup", "$what failed: ${e.stackTraceToString().take(4000)}")
        _setup.value = _setup.value.copy(
            busy = false,
            error = Txt.sOr(R.string.setup_failed, "That didn't work (%1\$s). Send debug info below so it can be fixed.", e.message ?: e.javaClass.simpleName),
        )
    }

    private suspend fun finishLocal(t: SyncTarget) {
        DebugLog.i("setup", "Using this device's own drive for the sync folder")
        graph.sync.connectLocal(t)
        _setup.value = SetupState()
        setupFinished()
        try { graph.nearby.refresh() } catch (e: Exception) { DebugLog.w("setup", "Nearby refresh failed", e) }
        graph.sync.sync()
    }

    private fun useTarget(t: SyncTarget, foundOn: String = "") {
        // The folder is on a drive plugged in here: nothing to sign in to.
        if (LocalDrives.has(t)) {
            viewModelScope.launch { try { finishLocal(t) } catch (e: Throwable) { setupFailed("Use the folder", e) } }
            return
        }
        val user = graph.credentials.forHost(t.host)?.user ?: _setup.value.user
        _setup.value = _setup.value.copy(step = SetupStep.SIGN_IN, target = t, user = user, error = null, problem = null, askAddress = false, foundOn = foundOn)
    }

    /** Tests the folder with this sign-in; on success saves both and syncs. */
    fun connect(user: String, password: String, address: String, allowEmpty: Boolean = false) {
        val s = _setup.value
        val t = s.target ?: return
        if (s.busy) return
        val typed = address.trim()
        if (typed.isNotEmpty()) {
            if (!QrCode.isIpv4(typed)) {
                _setup.value = s.copy(error = Txt.sOr(R.string.err_type_address, "Type the address as four numbers with dots, for example 192.168.0.20."))
                return
            }
            graph.settings.remember(t.host, typed, Found.SAVED)
            graph.shares.reset(t.host)
        }
        _setup.value = s.copy(busy = true, error = null, problem = null, user = user)
        viewModelScope.launch {
            val signIn = SignIn(user.trim(), password)
            val (problem, message) = try {
                when (val r = graph.sync.test(t, signIn, allowEmpty)) {
                    null, is LibraryResult.Ok -> null to null
                    is LibraryResult.TooNew -> Problem.OTHER to Txt.sOr(R.string.status_too_new, "This library is newer than the app: update the app.")
                    is LibraryResult.Broken -> Problem.OTHER to r.reason
                }
            } catch (e: SmbProblem) {
                e.problem to (e.message ?: Txt.sOr(R.string.err_didnt_work, "That didn't work."))
            } catch (e: IOException) {
                Problem.OTHER to (e.message ?: Txt.sOr(R.string.err_didnt_work, "That didn't work."))
            } catch (e: RuntimeException) {
                Problem.OTHER to (e.message ?: e.javaClass.simpleName)
            }
            if (message != null) {
                if (problem == Problem.HOST_NOT_FOUND || problem == Problem.NO_ANSWER) graph.shares.reset(t.host)
                // The share let us in, only the folder is wrong: the folders can be picked (kept in memory only).
                browseSignIn = if (problem == Problem.NOT_FOUND) signIn else null
                _setup.value = _setup.value.copy(
                    busy = false,
                    error = message,
                    problem = problem,
                    canBrowse = problem == Problem.NOT_FOUND,
                    // A name: type its address. An address: type the device's other one (home or Tailscale),
                    // both are kept and the app takes whichever answers.
                    askAddress = _setup.value.askAddress || problem == Problem.HOST_NOT_FOUND || problem == Problem.NO_ANSWER,
                )
                return@launch
            }
            if (!graph.sync.connect(t, signIn)) {
                _setup.value = _setup.value.copy(busy = false, error = Txt.sOr(R.string.err_keystore, "This phone couldn't keep the password safely (its key store doesn't work). Nothing was saved."))
                return@launch
            }
            browseSignIn = null
            _setup.value = SetupState()
            setupFinished()
            graph.nearby.refresh()
            graph.sync.sync()
        }
    }

    // -- easier pairing (0.33.0): devices on the Wi-Fi, the pairing code, picking folders ----------------

    /** The other AniBox devices on the home Wi-Fi (setup and "Link a phone or PC"). */
    val nearby get() = graph.nearby.found

    /** The QR code another device scans to reach this device's sync folder (never a password), or null. */
    fun linkQr(): String? = graph.linkRepo.withQr(plainQr())

    /** The nearby ids of the devices linked with this one (0.44.0: shown as "Linked"). */
    fun linkedIds(found: List<io.github.patschgoo.anibox.net.NearbyDevice>): Set<String> =
        found.filter { graph.linkRepo.isMember(it.id) }.map { it.id }.toSet()

    private fun plainQr(): String? {
        graph.home.phoneCode()?.let { return it }
        val t = graph.settings.target?.takeIf { !it.isHere } ?: return null // 0.52.0: no share to name
        val o = org.json.JSONObject().put("v", 1).put("type", SyncTarget.QR_TYPE)
            .put("host", t.host).put("share", t.share).put("path", t.path).put("pc", t.pc)
        if (t.address.isNotEmpty()) o.put("address", t.address)
        if (t.tailscale.isNotEmpty()) o.put("tailscale", t.tailscale)
        return o.toString()
    }

    fun setShowNearby(on: Boolean) {
        graph.settings.showNearby = on
        if (on) graph.nearby.refresh() else graph.nearby.hide()
        viewModelScope.launch(Dispatchers.IO) { graph.linkAsk.port() } // 0.46.0: hidden = nobody can ask either
    }

    /** Kept only while the setup is open: the sign-in that opened the share, for "Pick the folder". */
    private var browseSignIn: SignIn? = null

    /** "Found on your Wi-Fi": use that device's sync folder (the same as scanning its QR code). */
    private fun useNearby(d: io.github.patschgoo.anibox.net.NearbyDevice) {
        val t = d.target ?: return
        DebugLog.i("setup", "Using the sync folder of a ${d.kind} found on the Wi-Fi")
        // Only what its proof covers (security review #1): never the address its answer happened to come from.
        useTarget(t, foundOn = listOf(d.name, t.address).filter { it.isNotEmpty() }.distinct().joinToString(" · "))
    }

    /**
     * The 6-digit code from another screen (0.35.2 / PC 1.63.3). The code is never announced in any form: the device
     * checks it live and vouches for its own folder, so nothing else on the Wi-Fi can pose as it.
     * [onlyId]: the device tapped in the list; null = any device. When multicast finds nothing (or nothing fits),
     * every address of the home network is asked directly. [done] gets an error text, or null when it's in use.
     */
    fun useCode(typed: String, onlyId: String?, withLibrary: Boolean, result: (io.github.patschgoo.anibox.ui.CodeResult) -> Unit) {
        val done: (String?) -> Unit = { e -> result(io.github.patschgoo.anibox.ui.CodeResult(error = e)) }
        val digits = typed.filter { it.isDigit() }
        if (digits.length != 6) { done(Txt.sOr(R.string.pair_code_six, "Type the 6 digits shown on the other screen.")); return }
        // 0.49.0: this device's link is full (Max linked devices): nothing is asked (a device linked already may link again)
        if (graph.linkRepo.on && graph.linkRepo.fullForJoin(onlyId.orEmpty())) {
            done(Txt.sOr(R.string.link_full_here, "Nothing was linked: your link is full (%1\$d of %1\$d devices). Remove a device first, or raise Max linked devices on the device that decides.", graph.linkRepo.state.value.maxDevices))
            return
        }
        viewModelScope.launch {
            val (result, seen) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                // Security review #3: every answer per id is a candidate (a later made-up twin doesn't hide the real
                // one); each is asked live, at most NearbyInfo.MAX_VERIFY of them.
                val info = io.github.patschgoo.anibox.net.NearbyInfo
                var seen = graph.nearby.candidates().filter { onlyId == null || it.id == onlyId }
                var hit = info.matching(seen, onlyId, digits)
                if (hit.first == null && hit.second != info.CONFLICT && (onlyId == null || hit.second == info.UNREACHABLE)) {
                    val swept = runCatching { graph.nearby.sweep() }.getOrDefault(emptyList())
                        .filter { onlyId == null || it.id == onlyId } // 0.90.0: the tapped device at another address
                    val again = info.matching(swept, onlyId, digits)
                    if (again.first != null || again.second == info.CONFLICT || hit.second != info.WRONG) hit = again
                    seen = (seen + swept).distinct()
                }
                hit to seen
            }
            val (d, why) = result
            val name = seen.firstOrNull { it.canPair }?.name ?: seen.firstOrNull()?.name.orEmpty()
            when {
                why == io.github.patschgoo.anibox.net.NearbyInfo.CONFLICT ->
                    done(Txt.sOr(R.string.pair_code_conflict, "Two devices on the Wi-Fi answer as %1\$s. Nothing was linked. Scan its QR code instead.", name))
                d == null && why == io.github.patschgoo.anibox.net.NearbyInfo.WRONG ->
                    done(Txt.sOr(R.string.pair_code_wrong, "That code doesn't fit %1\$s. Check the 6 digits on its screen.", name))
                d == null && seen.any { it.canPair } ->
                    done(Txt.sOr(R.string.pair_code_unreachable, "This device couldn't reach %1\$s to check the code. Keep “Link a phone or PC” open there and try again.", name))
                d == null && seen.isNotEmpty() && seen.none { it.canPair } && seen.any { it.pairable } ->
                    done(Txt.sOr(R.string.pair_code_closed, "Open “Link a phone or PC” on %1\$s to see its code, then try again.", seen.first { it.pairable }.name))
                d == null && seen.isNotEmpty() && seen.none { it.canPair } ->
                    done(Txt.sOr(R.string.pair_code_old_app, "That device runs an older AniBox that can't prove it's yours. Update it, or scan its QR code."))
                d == null && seen.isEmpty() ->
                    done(Txt.sOr(R.string.pair_code_none_seen, "This device sees no other AniBox on the Wi-Fi, so the code can't be found. Your router may keep devices apart. Scan the QR code instead, or type the folder by hand."))
                d == null ->
                    done(Txt.sOr(R.string.pair_code_not_found, "No device with that code is on this Wi-Fi right now. Open AniBox on it, wait a moment, then try again."))
                else -> {
                    // 0.44.0 (user: "i cant link without libraries"): a code that fits always links, library or not
                    val g = io.github.patschgoo.anibox.net.NearbyInfo.linkKeys.remove(d.id)
                    val linkErr = io.github.patschgoo.anibox.net.NearbyInfo.linkErrors.remove(d.id)
                    val linked = g != null && graph.linkRepo.on
                    if (linked) {
                        graph.linkRepo.adopt(g!!, d.id, d.name, d.kind, d.address) // 0.40.0: AniBox Link
                        // 0.60.0 (review A6): linked by hand with a code: it may link by itself again
                        graph.plexLink.unblock(io.github.patschgoo.anibox.net.link.LinkCrypto.hex(io.github.patschgoo.anibox.net.link.LinkCrypto.deviceId(d.id)), d.plexFp)
                    }
                    val useLib = withLibrary && d.target != null
                    val linkedText = if (linked) Txt.sOr(R.string.pair_linked_with, "Linked with %1\$s.", d.name) else null
                    when {
                        useLib -> { result(io.github.patschgoo.anibox.ui.CodeResult(info = linkedText)); useNearby(d) }
                        linked -> result(io.github.patschgoo.anibox.ui.CodeResult(info = listOfNotNull(linkedText,
                            if (withLibrary) Txt.sOr(R.string.pair_linked_no_library, "%1\$s has no library yet, so only the link was made. Set up a library below, or later on either device.", d.name) else null,
                        ).joinToString(" ")))
                        // 0.52.0 (point 4): a code never puts two links together; one tap on the same Wi-Fi can
                        linkErr == "both" -> done(Txt.sOr(R.string.pair_both_code, "Nothing was linked: %1\$s and this device are each linked with other devices already. On the same Wi-Fi, tap %1\$s in the list of devices instead: one tap can put the two links together.", d.name))
                        linkErr == "full" -> done(Txt.sOr(R.string.link_full_there, "Nothing was linked: the link %1\$s is in is full. Remove a device there first, or raise Max linked devices on the device that decides.", d.name))
                        !graph.linkRepo.on -> done(Txt.sOr(R.string.pair_link_off_here, "AniBox Link is switched off on this device. Switch it on in Settings → AniBox Link, then try again."))
                        else -> done(Txt.sOr(R.string.pair_link_off_there, "The code fitted, but %1\$s has AniBox Link switched off, so nothing was linked. Switch it on there, then try again.", d.name))
                    }
                }
            }
        }
    }

    /** "Pick the folder" on this device's drives: "" lists the drives, "<drive>/a/b" a folder's folders. */
    suspend fun listLocal(path: String): io.github.patschgoo.anibox.ui.FolderListing = withContext(Dispatchers.IO) {
        if (path.isEmpty()) {
            return@withContext io.github.patschgoo.anibox.ui.FolderListing(
                LocalDrives.drives().map { d ->
                    io.github.patschgoo.anibox.ui.FolderItem(d.dir.name, d.label + if (d.total > 0) " · " + android.text.format.Formatter.formatShortFileSize(getApplication<android.app.Application>(), d.total) else "", false)
                },
                here = false, root = true,
            )
        }
        val dir = localDir(path) ?: return@withContext io.github.patschgoo.anibox.ui.FolderListing(emptyList(), false)
        io.github.patschgoo.anibox.ui.FolderListing(
            LocalDrives.folders(dir).take(300).map { io.github.patschgoo.anibox.ui.FolderItem(it.name, "", LocalDrives.isSyncFolder(it) || LocalDrives.isSyncName(it)) },
            here = LocalDrives.syncFolderAt(dir) != null || LocalDrives.syncNamedAt(dir) != null,
        )
    }

    /** 0.52.0: the folder a drive path from [listLocal] names (null = not on one of this device's drives). */
    fun localFolder(path: String): java.io.File? = localDir(path)

    private fun localDir(path: String): java.io.File? {
        val parts = path.split('/').filter { it.isNotEmpty() }
        if (parts.isEmpty() || parts.any { it == ".." }) return null
        val volume = LocalDrives.volumes().firstOrNull { it.name == parts[0] } ?: return null
        return java.io.File(volume, parts.drop(1).joinToString("/"))
    }

    /** "Use this folder": its sync folder, or a new one made inside it (no PC needed). */
    fun pickLocal(path: String) {
        if (_setup.value.busy) return
        val dir = localDir(path) ?: return
        val volume = LocalDrives.volumes().firstOrNull { it.name == path.substringBefore('/') } ?: return
        _setup.value = _setup.value.copy(busy = true, error = null, problem = null)
        viewModelScope.launch {
            try {
                val sync = withContext(Dispatchers.IO) { LocalDrives.syncFolderAt(dir) }
                if (sync != null) {
                    val h = graph.home
                    val t = withContext(Dispatchers.IO) { LocalDrives.targetAt(volume, sync, h.deviceName(), h.shareName(volume), h.ownAddress(), h.ownTailscale()) }
                    finishLocal(t)
                    return@launch
                }
                // 0.36.2: an empty "AniBox Sync" folder here (made by an earlier try) is used, not a second one inside it
                val named = withContext(Dispatchers.IO) { LocalDrives.syncNamedAt(dir) }
                startHere(named ?: dir)
            } catch (e: Throwable) {
                setupFailed("Pick the folder", e)
            }
        }
    }

    /** "Pick the folder" on the share the phone just signed in to. */
    suspend fun listShare(path: String): io.github.patschgoo.anibox.ui.FolderListing = withContext(Dispatchers.IO) {
        val t = _setup.value.target ?: return@withContext io.github.patschgoo.anibox.ui.FolderListing(emptyList(), false)
        val signIn = browseSignIn ?: return@withContext io.github.patschgoo.anibox.ui.FolderListing(emptyList(), false)
        val address = graph.shares.address(t.host, t.hints).address
        SmbConnection(SmbTarget(t.host, address, t.share, signIn)).use { smb ->
            val p = SyncTarget.cleanPath(path)
            fun under(name: String) = if (p.isEmpty()) name else "$p/$name"
            val folders = smb.list(p).filter { it.folder && !it.name.startsWith(".") && !it.name.startsWith("$") }
                .sortedWith(compareBy(io.github.patschgoo.anibox.net.NaturalOrder) { it.name }).take(300)
            val items = folders.map { e ->
                // 0.44.1: an "AniBox Sync" folder counts by its name, also while it's still empty (no library.json yet)
                io.github.patschgoo.anibox.ui.FolderItem(e.name, "", e.name.equals(SyncTarget.SYNC_DIR, ignoreCase = true))
            }
            val here = p.substringAfterLast('/').equals(SyncTarget.SYNC_DIR, ignoreCase = true) ||
                (p.isNotEmpty() && runCatching { smb.exists("$p/library.json") }.getOrDefault(false)) || items.any { it.sync }
            io.github.patschgoo.anibox.ui.FolderListing(items, here)
        }
    }

    /** The folder picked on the share: its sync folder (or the "AniBox Sync" inside it), then connect again. */
    fun pickShare(path: String, hasSyncChild: Boolean) {
        val s = _setup.value
        val t = s.target ?: return
        val signIn = browseSignIn ?: return
        val p = SyncTarget.cleanPath(path)
        val inside = p.substringAfterLast('/').equals(SyncTarget.SYNC_DIR, ignoreCase = true)
        val folder = if (hasSyncChild && !inside) (if (p.isEmpty()) SyncTarget.SYNC_DIR else "$p/${SyncTarget.SYNC_DIR}") else p
        _setup.value = s.copy(step = SetupStep.SIGN_IN, target = t.copy(path = folder), canBrowse = false, error = null)
        // 0.44.1: a folder picked by hand is kept even while it has no library yet; the library shows up after
        // the device that keeps it has scanned once (Status says so meanwhile)
        connect(signIn.user, signIn.password, "", allowEmpty = true)
    }

    /** Settings → "Sign in again": forgets every saved password and asks for the sync share's. */
    fun signInAgain() {
        graph.credentials.clear()
        graph.shares.reset()
        openSetup(signInOnly = true)
    }

    /** The player says a share refused the sign-in: its own user name and password. */
    fun lastStatusProblem(): Problem? = (status.value as? SyncStatus.Failed)?.problem
}
