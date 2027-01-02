package io.github.patschgoo.anibox.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.provider.Settings
import io.github.patschgoo.anibox.BuildConfig
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.home.Builder
import io.github.patschgoo.anibox.home.HomeEngine
import io.github.patschgoo.anibox.home.LibraryPick
import io.github.patschgoo.anibox.net.LocalDrives
import io.github.patschgoo.anibox.net.Reach
import io.github.patschgoo.anibox.sync.SyncTarget
import io.github.patschgoo.anibox.ui.Txt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.Inet4Address

/** What "This Shield keeps the library" is doing (for Settings). */
data class HomeState(
    val running: Boolean = false,
    val phase: String = "",
    val done: Int = 0,
    val total: Int = 0,
    val error: String? = null,
    /** 0.57.0: the whole run's percent (null while unknown), seconds left, step n of m, files found so far. */
    val percent: Int? = null,
    val left: Int? = null,
    val about: Boolean = false,
    val step: Int = 0,
    val steps: Int = 0,
    val files: Int = 0,
    /** 0.60.1: the error is missing "All files access" (Settings shows a button that opens Android's page). */
    val needsAccess: Boolean = false,
)

/** A folder on this device's drives that can be a library. */
data class HomeCandidate(val path: String, val name: String, val drive: String)

/**
 * The Shield as home base (step 1): on a device with its own drives, AniBox reads them itself, recognises the shows
 * and writes library.json into the AniBox Sync folder (see [HomeEngine]). Runs when asked, and by itself once a day
 * while the app is open. The PC, when it runs, still writes its own library.json; the next run here builds on it.
 */
class HomeBase(
    private val context: Context,
    private val settings: AppSettings,
    private val sync: SyncRepository,
    private val scope: CoroutineScope,
) {
    /** 0.60.0 (D8): home videos' dates set by hand on this device (AniBoxApp wires it to HomeDates). */
    @Volatile var handDates: () -> Map<String, String> = { emptyMap() }
    /** 0.64.0: Plex for films and series not found online (AniBoxApp wires it to ListsRepo; called on IO). */
    @Volatile var plex: () -> io.github.patschgoo.anibox.home.HomeEngine.PlexInfo? = { null }
    private val engine = HomeEngine(File(context.filesDir, "home"))
    private val mutex = Mutex()
    private val _state = MutableStateFlow(HomeState())
    val state: StateFlow<HomeState> = _state.asStateFlow()

    private val shelf = io.github.patschgoo.anibox.home.TitleShelf { engine.titles(false) { } } // 0.90.1: read and indexed once

    /** Called after a run that found new episodes, with the shows that got them (for "Show Plex the new episodes"). */
    @Volatile var onNewEpisodes: ((List<io.github.patschgoo.anibox.sync.Show>, io.github.patschgoo.anibox.sync.Library) -> Unit)? = null

    init {
        // 0.36.0: when the chosen Sync folder is elsewhere, this device keeps a backup copy on its own first drive
        sync.localBackup = { backupPlace() }
        sync.homeRunning = { _state.value.running }
    }

    /** A TV box (the Shield): its drives are shares on the home network. */
    private val servesShares: Boolean = context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK)

    /**
     * Where this device's backup copy of the Sync folder goes ("AniBox Sync" in the folder holding the libraries
     * on the first readable drive, or a Sync folder already there), with how other devices reach it. Null when
     * this isn't a TV box, there are no drives here or the chosen Sync folder is on them.
     */
    fun backupPlace(): Pair<File, io.github.patschgoo.anibox.sync.SyncCopy>? {
        // Only a TV box (the Shield) offers its drives as shares; a phone's SD card is no place other devices can
        // open, so a phone makes no backup copy and names no "share" copy (review 2026-12-02)
        if (!servesShares) return null
        val t = settings.target ?: return null
        if (t.isHere || LocalDrives.root(t.share) != null) return null // 0.52.0: its own folder is here already
        val volume = LocalDrives.volumes().firstOrNull { it.canRead() && it.canWrite() } ?: return null
        val existing = LocalDrives.syncFolders().firstOrNull { it.first.canonicalPath == volume.canonicalPath }
        val dir = existing?.let { File(it.first, it.second) } ?: File(engine.base(volume), SyncTarget.SYNC_DIR)
        val rel = dir.relativeTo(volume).invariantSeparatorsPath
        val address = ownAddress()
        val place = io.github.patschgoo.anibox.sync.SyncCopy(
            id = "", kind = "share", host = deviceName(), share = shareName(volume), path = rel,
            address = if (io.github.patschgoo.anibox.sync.QrCode.isIpv4(address)) address else "",
        )
        return dir to place
    }

    /** The anime lists are on this device (a library run fetched them). */
    fun hasTitles(): Boolean = shelf.loaded || engine.titlesFile.isFile

    /** The anime lists and their matcher, for Review and Match by hand; [download] fetches them (about 60 MB) when missing. */
    suspend fun titleList(download: Boolean): Pair<Map<String, io.github.patschgoo.anibox.home.TitleEntry>, io.github.patschgoo.anibox.home.Matcher>? =
        withContext(Dispatchers.IO) {
            if (!hasTitles() && !download) null else shelf.withIndex()
        }

    /** The anime lists alone, for looking up entries (no search index is built for it); null when they aren't here. */
    suspend fun titleEntries(): Map<String, io.github.patschgoo.anibox.home.TitleEntry>? =
        withContext(Dispatchers.IO) { if (hasTitles()) shelf.entries() else null }

    /**
     * 0.60.1: AniBox may read every file on the drives. On Android 11+ that is "All files access"; without it Android
     * still lists the folders but hides the videos in them (the user's Shield scan found 0 shows that way).
     */
    fun filesAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) android.os.Environment.isExternalStorageManager()
        else context.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED

    /** True on a device with drives plugged in (the Shield): only then is there anything to keep. Touches the drives. */
    fun available(): Boolean = LocalDrives.volumes().isNotEmpty()

    @Volatile private var drivesSeen: Boolean? = null
    @Volatile private var folderSeen: Boolean? = null
    @Volatile private var seenAt = 0L

    /**
     * 0.61.1 (user: "it freezes and crashes while scanning"): the Settings screen asked [available] and [syncFolder]
     * on the main thread every time the scan's progress changed. Both touch the USB drives, which answer slowly while
     * the scan reads them, so the screen stopped answering and Android closed the app. The screen now reads these
     * remembered answers; they are looked up again off the main thread at most every 10 s.
     */
    fun availableNow(): Boolean { refreshSeen(); return drivesSeen ?: false }

    fun folderHereNow(): Boolean { refreshSeen(); return folderSeen ?: false }

    private fun refreshSeen(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && drivesSeen != null && now - seenAt < 10_000) return
        seenAt = now
        scope.launch(Dispatchers.IO) {
            val d = runCatching { available() }.getOrDefault(false)
            val f = runCatching { syncFolder() != null }.getOrDefault(false)
            val changed = d != drivesSeen || f != folderSeen
            drivesSeen = d
            folderSeen = f
            if (changed) onSeen?.invoke()
        }
    }

    /** Called (off the main thread) when [availableNow] / [folderHereNow] have a new answer. */
    @Volatile var onSeen: (() -> Unit)? = null

    /**
     * 0.68.0 ("Shared with"): marks this device's own shows of the libraries set to "Only this device" in
     * library.json (and takes the mark off the others), then syncs so the linked devices learn it at once.
     */
    suspend fun markShared() {
        val changed = mutex.withLock { withContext(Dispatchers.IO) { markNow() } }
        if (changed) sync.sync()
    }

    private fun markNow(): Boolean = try {
        val dir = syncFolder()
        val f = dir?.let { File(it, "library.json") }
        if (dir == null || f == null || !f.isFile) false else {
            val lib = JSONObject(f.readText())
            val here = drives(lib).map { it.share.optString("id") }.filter { it.isNotEmpty() }.toSet()
            val levels = settings.sharedWith
            val own = settings.homePicks.map { it.name }.toSet()
            val private = own.filter { io.github.patschgoo.anibox.sync.SharedWith.level(levels, it) == io.github.patschgoo.anibox.sync.SharedWith.HERE }.toSet()
            val friends = own.filter { io.github.patschgoo.anibox.sync.SharedWith.level(levels, it) == io.github.patschgoo.anibox.sync.SharedWith.FRIENDS }.toSet()
            val changed = io.github.patschgoo.anibox.sync.SharedWith.mark(lib, io.github.patschgoo.anibox.sync.LibraryParser.selfId, private, here, friends, own)
            if (changed) {
                engine.writeLibrary(dir, lib)
                DebugLog.i("home", "Shared with: ${private.size} librar${if (private.size == 1) "y" else "ies"} kept on this device only")
            }
            changed
        }
    } catch (e: Exception) {
        DebugLog.w("home", "Shared with: library.json not marked", e)
        false
    }

    /** The sync folder, when it's on one of this device's drives. */
    fun syncFolder(t: SyncTarget? = settings.target): File? {
        val target = t ?: return null
        target.hereDir?.let { return it } // 0.52.0: the Sync folder in this device's own storage
        val root = LocalDrives.root(target.share) ?: return null
        return File(root, target.path)
    }

    /** The name the network knows this device by (Settings → Device name), as the share's host. */
    /** 0.46.0: what the other devices call this one (Settings → Rename), else [deviceName]. Only for showing. */
    fun displayName(): String = settingsName().ifEmpty { deviceName() }

    @Volatile var settingsName: () -> String = { "" }

    fun deviceName(): String =
        (try { Settings.Global.getString(context.contentResolver, "device_name") } catch (_: Exception) { null })
            ?.trim()?.ifEmpty { null } ?: Build.MODEL ?: "SHIELD"

    /**
     * This device's own home-network IPv4 address, or "". With Tailscale on, the active network is
     * Tailscale's, so the networks are looked through for the one that isn't a VPN.
     */
    @Suppress("DEPRECATION") // allNetworks: the plain list is all that's needed here
    fun ownAddress(): String = try {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val nets = listOfNotNull(cm?.activeNetwork) + (cm?.allNetworks?.toList().orEmpty())
        nets.asSequence()
            .filter { cm?.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) != true }
            .flatMap { cm?.getLinkProperties(it)?.linkAddresses.orEmpty().asSequence() }
            .mapNotNull { it.address as? Inet4Address }
            .firstOrNull { !it.isLoopbackAddress && !Reach.isTailscale(it.hostAddress.orEmpty()) }?.hostAddress.orEmpty()
    } catch (_: Exception) {
        ""
    }

    /** This device's Tailscale address (100.64/10) while the Tailscale app is on here, or "". */
    fun ownTailscale(): String = try {
        java.net.NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().asSequence()
            .filter { runCatching { it.isUp }.getOrDefault(false) }
            .flatMap { it.inetAddresses.toList().asSequence() }
            .mapNotNull { (it as? Inet4Address)?.hostAddress }
            .firstOrNull { Reach.isTailscale(it) }.orEmpty()
    } catch (_: Exception) {
        ""
    }

    /** The share name this device gives a drive on the network ("External USB drive-1a2b3c4d"). */
    fun shareName(volume: File): String = "External USB drive-" + (LocalDrives.idOf(volume) ?: volume.name)

    /** library.json's share entry for each readable drive: the PC's own entry when it has one, else one made here. */
    private fun drives(previous: JSONObject?): List<HomeEngine.Drive> {
        val known = previous?.optJSONArray("shares")
        val host = deviceName()
        val address = ownAddress()
        val tailscale = ownTailscale()
        return LocalDrives.volumes().filter { it.canRead() }.map { v ->
            var share: JSONObject? = null
            if (known != null) for (i in 0 until known.length()) {
                val s = known.optJSONObject(i) ?: continue
                if (LocalDrives.root(s.optString("share"))?.canonicalPath == v.canonicalPath) { share = JSONObject(s.toString()); break }
            }
            val s = share ?: shareName(v).let { name ->
                JSONObject().put("id", Builder.shareId(host, name)).put("host", host).put("share", name)
            }
            if (address.isNotEmpty() && io.github.patschgoo.anibox.sync.QrCode.isIpv4(address)) s.put("address", address)
            if (tailscale.isNotEmpty()) s.put("tailscale", tailscale)
            HomeEngine.Drive(v, s)
        }
    }

    /** Folders that can be libraries, on every drive plugged in here. */
    suspend fun candidates(): List<HomeCandidate> = withContext(Dispatchers.IO) {
        val volumes = LocalDrives.volumes().filter { it.canRead() }
        engine.candidates(volumes).mapNotNull { f ->
            val v = volumes.firstOrNull { inside(f, it) } ?: return@mapNotNull null
            HomeCandidate(f.path, f.name, v.name)
        }
    }

    /**
     * Turns it on or off. 0.52.0 (user's points 3 and 5): nothing is ticked by itself and nothing is read right away;
     * you tick the libraries yourself and press Scan now.
     */
    fun enable(on: Boolean) {
        settings.homeBase = on
    }

    /**
     * 0.52.0: the libraries you ticked are saved, nothing more (no scan right after adding: Scan now reads them).
     * Ticking any turns Library on this device on.
     */
    fun savePicks(picks: List<LibraryPick>) {
        settings.homePicks = picks
        if (picks.isNotEmpty()) settings.homeBase = true
    }

    /** Once a day by itself while the app is open (and the drives answer), once libraries are ticked. */
    fun runIfDue() {
        if (!settings.homeBase || _state.value.running || settings.homePicks.isEmpty()) return
        if (System.currentTimeMillis() - settings.homeLastRun < DAY_MS) return
        if (settings.homeRunOpen > 0) {
            // 0.61.2: the last run didn't end (AniBox froze or was closed during it): wait for Scan now
            DebugLog.w("home", "The last library run didn't finish (begun ${java.util.Date(settings.homeRunOpen)}): not started by itself")
            _state.value = HomeState(error = Txt.sOr(R.string.home_err_unfinished, "The last scan stopped because AniBox closed. Press Scan now to try again."))
            return
        }
        scope.launch { run(force = false) }
    }

    fun runNow(forceLists: Boolean = false) {
        if (_state.value.running) return
        scope.launch { run(forceLists) }
    }

    /**
     * "Start without a PC": makes `<drive>/<folder holding the libraries>/AniBox Sync` on the first drive, uses it as
     * this device's sync folder and turns this on. Returns an error message, or null.
     */
    suspend fun startWithoutPc(at: File? = null): String? = withContext(Dispatchers.IO) {
        try {
            makeHere(at)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            // 0.36.2: the user's Shield and phone closed here; now the reason shows and goes to the debug log
            DebugLog.e("home", "Start without a PC failed: ${e.stackTraceToString().take(4000)}")
            Txt.sOr(R.string.setup_failed, "That didn't work (%1\$s). Send debug info below so it can be fixed.", e.message ?: e.javaClass.simpleName)
        }
    }

    private suspend fun makeHere(at: File?): String? {
        // [at]: the folder picked in "Pick the folder" (the AniBox Sync folder goes inside it).
        val volume = (if (at != null) LocalDrives.volumes().firstOrNull { inside(at, it) } else LocalDrives.volumes().firstOrNull { it.canRead() })
            ?: return Txt.sOr(R.string.home_err_no_drive, "No drive on this device can be read. Allow AniBox to read the drives first.")
        val base = at ?: engine.base(volume)
        val dir = if (base.name.equals(SyncTarget.SYNC_DIR, ignoreCase = true)) base else File(base, SyncTarget.SYNC_DIR)
        if (!dir.isDirectory && !dir.mkdirs()) {
            return Txt.sOr(R.string.home_err_cant_write, "AniBox couldn't make a folder on this drive. Allow AniBox all files access in Android's settings, then try again.")
        }
        val rel = dir.relativeTo(volume).invariantSeparatorsPath
        val target = SyncTarget(deviceName(), shareName(volume), rel, deviceName(), ownAddress(), ownTailscale())
        sync.connectLocal(target)
        settings.homeBase = true
        // 0.52.0: no libraries ticked by itself and no scan right away (Settings → Libraries, then Scan now)
        DebugLog.i("home", "Started without a PC: sync folder made on this device's drive")
        return null
    }

    /** [f] is on drive [volume] (by path first: canonical paths can differ on Android's storage mounts). */
    private fun inside(f: File, volume: File): Boolean =
        f.absolutePath.startsWith(volume.absolutePath + "/") || f.absolutePath == volume.absolutePath ||
            runCatching { f.canonicalPath.startsWith(volume.canonicalPath + "/") }.getOrDefault(false)

    @Volatile private var lastPhase = ""
    @Volatile private var lastShown = 0L

    private suspend fun run(force: Boolean) = mutex.withLock {
        val dir = syncFolder()
        if (dir == null) {
            DebugLog.w("home", "Library run not started: the Sync folder isn't on this device's drives")
            _state.value = HomeState(error = Txt.sOr(R.string.home_err_no_sync, "The sync folder isn't on this device's drives, so this device can't keep the library."))
            return@withLock
        }
        val picks = settings.homePicks
        DebugLog.i("home", "Library run asked: ${picks.size} libraries ticked, lists ${if (engine.listsFresh()) "fresh" else "to download"}")
        if (picks.isEmpty()) {
            DebugLog.w("home", "Library run not started: no libraries ticked")
            _state.value = HomeState(error = Txt.sOr(R.string.home_err_no_picks, "Pick at least one library first."))
            return@withLock
        }
        _state.value = HomeState(running = true, phase = Txt.sOr(R.string.home_phase_start, "Starting"))
        // 0.60.1: without the access no video is visible; some Shield versions show them anyway, so look first
        if (!filesAccess() && !withContext(Dispatchers.IO) { HomeEngine.anyVideo(picks.map { File(it.path) }) }) {
            DebugLog.w("home", "No video visible in the ticked libraries and no All files access: not scanned")
            _state.value = HomeState(error = Txt.sOr(R.string.home_err_access,
                "AniBox can see your folders but not the videos in them. Allow AniBox \u201cAll files access\u201d, then press Scan now again."), needsAccess = true)
            return@withLock
        }
        val began = System.currentTimeMillis()
        val keysBefore = sync.library.value?.shows?.flatMap { s -> s.episodes.map { it.key } }?.toHashSet()
        settings.homeRunOpen = began
        try {
            val outcome = withContext(Dispatchers.IO) {
                val previous = File(dir, "library.json").takeIf { it.isFile }?.let { try { JSONObject(it.readText()) } catch (_: Exception) { null } }
                engine.run(
                    picks, drives(previous), dir,
                    Builder.Device(deviceName(), "AniBox for Android", BuildConfig.VERSION_NAME),
                    forceLists = force,
                    hand = sync.decided?.shows.orEmpty().filter { it.by == Builder.BY && it.manual }.associate { it.id to (it.malId ?: "") },
                    dates = handDates(),
                    plex = try { plex() } catch (_: Exception) { null },
                    decisions = sync.allDecisions(),
                ) { p ->
                    // 0.61.1: at most 4 screen updates a second (each one redraws Settings), a new step at once
                    val now = System.currentTimeMillis()
                    if (p.phase != lastPhase || now - lastShown >= 250) {
                        lastPhase = p.phase
                        lastShown = now
                        _state.value = HomeState(
                            running = true, phase = phaseText(p), done = p.done, total = p.total,
                            percent = p.percent, left = p.left, about = p.about, step = p.step, steps = p.steps,
                        )
                    }
                }
            }
            withContext(Dispatchers.IO) { markNow() } // 0.68.0: "Only this device" libraries stay off the other devices' lists
            DebugLog.i("home", "Library run done in ${System.currentTimeMillis() - began} ms: ${outcome.shows} shows, ${outcome.newShows} new, " +
                "${outcome.newEpisodes} new episodes, unread ${outcome.unread.size}, written ${outcome.written}; ${outcome.notes.joinToString(" ")}")
            settings.homeLastRun = System.currentTimeMillis()
            settings.homeLastResult = summary(outcome)
            _state.value = HomeState()
            sync.sync()
            val after = sync.library.value
            if (outcome.newEpisodes > 0 && keysBefore != null && after != null) {
                val fresh = after.shows.filter { s -> s.episodes.any { it.key !in keysBefore } }
                if (fresh.isNotEmpty()) onNewEpisodes?.invoke(fresh, after)
            }
        } catch (e: IOException) {
            DebugLog.w("home", "Library run failed", e)
            _state.value = HomeState(error = e.message ?: Txt.sOr(R.string.home_err_failed, "Reading the drives didn't work."))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            // 0.36.2: anything else (not only RuntimeException) is shown, not a closed app
            DebugLog.e("home", "Library run failed: ${e.stackTraceToString().take(4000)}")
            _state.value = HomeState(error = plainError(e))
        } finally {
            settings.homeRunOpen = 0 // 0.61.2: ended (also with an error); only a closed app leaves it set
        }
    }

    private fun phaseText(p: HomeEngine.Progress): String = when (p.phase) {
        HomeEngine.PHASE_DOWNLOAD -> Txt.sOr(R.string.home_phase_download, "Downloading the anime lists (about 60 MB, once a week)")
        HomeEngine.PHASE_LISTS -> Txt.sOr(R.string.home_phase_lists, "Reading the anime lists")
        HomeEngine.PHASE_READ -> Txt.sOr(R.string.home_phase_read, "Reading %1\$s", p.name)
        HomeEngine.PHASE_WRITE -> Txt.sOr(R.string.home_phase_write, "Writing the library")
        HomeEngine.PHASE_ANILIST -> Txt.sOr(R.string.home_phase_anilist, "Show info from AniList")
        HomeEngine.PHASE_KITSU -> Txt.sOr(R.string.home_phase_kitsu, "Episode titles from Kitsu")
        HomeEngine.PHASE_POSTERS -> Txt.sOr(R.string.home_phase_posters, "Posters")
        HomeEngine.PHASE_OTHER -> Txt.sOr(R.string.home_phase_other, "Series and films (TVmaze, Wikidata)")
        else -> p.phase
    }

    /**
     * 0.44.1 (user's photo: the red line read only "io.github.patschgoo.anibox.home.Extras"): an error inside AniBox
     * (a class that couldn't load, a bad pattern …) says so in words, with the innermost cause in brackets, instead
     * of the bare class name a NoClassDefFoundError carries.
     */
    private fun plainError(e: Throwable): String {
        var root = e
        while (root.cause != null && root.cause !== root) root = root.cause!!
        val inside = e is LinkageError || e is ExceptionInInitializerError || root is java.util.regex.PatternSyntaxException ||
            e is RuntimeException || e is Error
        if (!inside) return e.message ?: e.javaClass.simpleName
        val part = (if (e is NoClassDefFoundError) e.message?.substringAfterLast('.') else null)
            ?: root.javaClass.simpleName
        return Txt.sOr(R.string.home_err_internal,
            "Reading the drives stopped because of a fault inside AniBox (%1\$s), not because of your files. Update AniBox; if it stays, send the debug info from Settings.",
            part)
    }

    private fun summary(o: HomeEngine.Outcome): String {
        val parts = ArrayList<String>()
        parts += Txt.sOr(R.string.home_sum_shows, "%1\$d shows", o.shows)
        // 0.60.1: say why there are none instead of a bare "0 shows"
        if (o.files == 0 && o.unread.isEmpty()) parts += Txt.sOr(R.string.home_sum_no_videos, "no video files found in the ticked folders")
        if (o.newShows > 0) parts += Txt.sOr(R.string.home_sum_new_shows, "%1\$d new shows", o.newShows)
        if (o.newEpisodes > 0) parts += Txt.sOr(R.string.home_sum_new_eps, "%1\$d new episodes", o.newEpisodes)
        if (o.unread.isNotEmpty()) parts += Txt.sOr(R.string.home_sum_unread, "couldn't read: %1\$s", o.unread.joinToString(", "))
        return parts.joinToString(" · ") // the sites' notes go to the debug log
    }

    /** What a phone's QR code holds to reach this device's sync folder (no password). */
    fun phoneCode(): String? {
        val t = settings.target ?: return null
        if (t.isHere || syncFolder(t) == null) return null // 0.52.0: its own folder travels over AniBox Link, no share
        val share = sync.library.value?.shares?.firstOrNull { it.share.equals(t.share, ignoreCase = true) }
        val o = JSONObject().put("v", 1).put("type", SyncTarget.QR_TYPE)
            .put("host", share?.host?.ifEmpty { null } ?: t.host).put("share", t.share).put("path", t.path).put("pc", deviceName())
        val address = ownAddress()
        if (address.isNotEmpty()) o.put("address", address)
        // Away from home the phone reaches this device through Tailscale: both go in the code.
        val tailscale = ownTailscale()
        if (tailscale.isNotEmpty()) o.put("tailscale", tailscale)
        return o.toString()
    }

    companion object {
        const val DAY_MS = 20L * 3600 * 1000
    }
}
