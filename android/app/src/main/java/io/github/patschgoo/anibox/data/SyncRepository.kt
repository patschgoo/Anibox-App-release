package io.github.patschgoo.anibox.data

import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.ui.Txt
import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.net.Credentials
import io.github.patschgoo.anibox.net.Problem
import io.github.patschgoo.anibox.net.ShareAccess
import io.github.patschgoo.anibox.net.Use
import io.github.patschgoo.anibox.net.SignIn
import io.github.patschgoo.anibox.net.SmbConnection
import io.github.patschgoo.anibox.net.SmbProblem
import io.github.patschgoo.anibox.net.LocalDrives
import io.github.patschgoo.anibox.net.SmbSyncFolder
import io.github.patschgoo.anibox.net.SmbTarget
import io.github.patschgoo.anibox.sync.Decision
import io.github.patschgoo.anibox.sync.DecisionFormat
import io.github.patschgoo.anibox.sync.Decisions
import io.github.patschgoo.anibox.sync.Library
import io.github.patschgoo.anibox.sync.KidsRules
import io.github.patschgoo.anibox.sync.Pin
import io.github.patschgoo.anibox.sync.ProfileInfo
import io.github.patschgoo.anibox.sync.LibraryParser
import io.github.patschgoo.anibox.sync.LibraryResult
import io.github.patschgoo.anibox.sync.LinkSync
import io.github.patschgoo.anibox.sync.ProgressLine
import io.github.patschgoo.anibox.sync.ProgressStore
import io.github.patschgoo.anibox.sync.Seen
import io.github.patschgoo.anibox.sync.FileSyncFolder
import io.github.patschgoo.anibox.sync.Mirror
import io.github.patschgoo.anibox.sync.SyncCopy
import io.github.patschgoo.anibox.sync.SyncEngine
import io.github.patschgoo.anibox.sync.SyncFolder
import io.github.patschgoo.anibox.sync.SyncTarget
import io.github.patschgoo.anibox.sync.SyncId
import io.github.patschgoo.anibox.sync.HostFile
import io.github.patschgoo.anibox.sync.Hosted
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** How the last sync went. */
sealed class SyncStatus {
    data object Never : SyncStatus()
    data object Running : SyncStatus()
    /** [via]: the copy of the Sync folder used because [down] (the chosen one) couldn't be reached (0.36.0). */
    data class Done(val time: Long, val shows: Int, val taken: Int, val sent: Int, val via: String = "", val down: String = "") : SyncStatus()

    /** library.json is newer than this app. */
    data class TooNew(val format: Int) : SyncStatus()
    data class Failed(val problem: Problem, val message: String, val time: Long) : SyncStatus()
}

/**
 * The library and the progress journals: reads library.json and the journals from the sync folder,
 * keeps a copy of library.json in the app's storage (so the library opens at once and without the
 * Shield), sends this phone's journal lines, and fetches posters into a disk cache.
 */
class SyncRepository(
    private val dir: File,
    private val settings: AppSettings,
    private val credentials: Credentials,
    val store: ProgressStore,
    val shares: ShareAccess,
    val journalName: String,
) {
    private val engine = SyncEngine(store, journalName)
    private val mutex = Mutex()
    private val posterDownloads = Semaphore(3)
    /** Posters that couldn't be fetched (the Shield is off): not asked for again until the next good sync. */
    private val posterMisses: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    /** When the first of [posterMisses] failed: after a while they're asked for again (no full sync needed). */
    @Volatile private var missesSince = 0L
    @Volatile private var lastGood = 0L

    /** How many posters couldn't be fetched since the last good sync (for the debug info). */
    val posterMissCount: Int get() = posterMisses.size

    /** When the last sync worked (milliseconds), or 0. */
    val lastSuccess: Long get() = lastGood
    /** Counts profile switches, so a sync that ran across one reads again (R26). */
    @Volatile private var gen = 0
    @Volatile private var startedGen = 0
    private val _library = MutableStateFlow<Library?>(null)
    /** library.json as read, for every profile (the screens get [library]: what the chosen one may see). */
    @Volatile private var full: Library? = null

    /** 0.65.0: library.json as read, before profiles and other devices' shared files (Share my files by library). */
    val fullLibrary: Library? get() = full
    private val _status = MutableStateFlow<SyncStatus>(SyncStatus.Never)

    val library: StateFlow<Library?> = _library.asStateFlow()
    val status: StateFlow<SyncStatus> = _status.asStateFlow()

    /** 0.57.0: how much of a big library.json is read so far (percent), null when nothing is being read. */
    private val _loading = MutableStateFlow<Int?>(null)
    val loading: StateFlow<Int?> = _loading.asStateFlow()

    private val libraryCopy get() = File(dir, "library.json")

    /** When a much smaller library.json was first seen on the share (review DATA-005), as Unix milliseconds. */
    private val shrunkSince get() = File(dir, "library-shrunk-since.txt")

    /**
     * Review DATA-005 (the share path, like [LinkSync]'s for linked devices): a library.json with no shows never
     * replaces the one with shows kept here; one with fewer than half of its (at least 20) shows is held back for
     * [SHRUNK_GRACE_MS] from when it was first seen (a damaged list is fixed by the PC's next scan; a library made
     * smaller on purpose still arrives). Runs on the sync's IO thread.
     */
    private fun holdShrunk(bytes: ByteArray): Boolean {
        val old = try { libraryCopy.takeIf { it.isFile }?.readBytes() } catch (_: IOException) { null } ?: return false
        if (LinkSync.listsNothing(bytes) && LinkSync.showCount(old) > 0) {
            DebugLog.w("sync", "library.json lists no shows: the last good one (${LinkSync.showCount(old)} shows) stays")
            return true
        }
        if (!LinkSync.muchSmaller(old, bytes)) {
            shrunkSince.delete()
            return false
        }
        val now = System.currentTimeMillis()
        val since = try { shrunkSince.takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() } catch (_: IOException) { null }
        if (since == null) {
            try { shrunkSince.writeText(now.toString()) } catch (_: IOException) { }
        }
        if (since != null && now - since >= SHRUNK_GRACE_MS) {
            DebugLog.w("sync", "library.json much smaller (${LinkSync.showCount(bytes)} shows, was ${LinkSync.showCount(old)}) for a day: taken")
            return false
        }
        DebugLog.w("sync", "library.json much smaller (${LinkSync.showCount(bytes)} shows, was ${LinkSync.showCount(old)}): the last good one stays for now")
        return true
    }
    private val stateFile get() = File(dir, "sync-state.json")
    val posterDir: File get() = File(dir, "posters").also { it.mkdirs() }
    /** Your channel clips, copied from the sync folder's clips/ the first time a break needs them. */
    val clipDir: File get() = File(dir, "clips").also { it.mkdirs() }
    private val clipDownloads = Semaphore(1)

    private val loaded = java.util.concurrent.CountDownLatch(1)

    init {
        // A big library.json takes a moment to read: not on the main thread at start (review R25).
        Thread({
            try { loadCopy() } finally { loaded.countDown() }
        }, "anibox-library").start()
    }

    /** Waits (up to [ms]) until the saved library copy is read: for a start caused by CastApp's report. */
    fun awaitLoaded(ms: Long = 10_000) {
        loaded.await(ms, java.util.concurrent.TimeUnit.MILLISECONDS)
    }

    private fun loadCopy() {
        pending.addAll(readDecisions(pendingFile))
        unread = readDecisions(unreadFile)
        loadHosts()
        val bytes = try { libraryCopy.takeIf { it.isFile }?.readBytes() } catch (_: IOException) { null } ?: return
        (LibraryParser.parse(String(bytes, Charsets.UTF_8)) as? LibraryResult.Ok)?.let { show(it.library) }
    }

    // -- decisions (matches, review, locks, Ask first) ----------------------------------------------------------

    private val pendingFile get() = File(dir, "decisions-pending.jsonl")
    private val unreadFile get() = File(dir, "decisions-unread.jsonl")
    /** 0.72.0 (gap review G1): every device's decisions as last read from the Sync folder (all of each journal). */
    private val allFile get() = File(dir, "decisions-all.jsonl")
    /** Made here, not yet in the sync folder. */
    private val pending = java.util.concurrent.CopyOnWriteArrayList<Decision>()
    /** [pending] and its file change together: a decision made while a sync rewrites the file isn't lost (review 2026-12-02). */
    private val pendingLock = Any()
    /** In the sync folder (any device's), not yet read by the PC. */
    @Volatile private var unread: List<Decision> = emptyList()
    /** PIN profiles whose PIN was typed since the app started. */
    private val unlocked: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** library.json with every decision the PC hasn't applied yet, for every profile. */
    val decided: Library? get() = full?.let { Decisions.overlay(withHosts(it), unread + pending) }

    /** The profile watching now has a PIN: the TV home screen shows nothing of it (final review #26). */
    fun activeHasPin(): Boolean = profiles.firstOrNull { ProgressStore.sameProfile(it.id, settings.profile) }?.hasPin == true

    /** The profile watching now is a kids profile (final review #5: it decides nothing about the library). */
    fun activeKids(): Boolean = profiles.firstOrNull { ProgressStore.sameProfile(it.id, settings.profile) }?.kids == true

    /**
     * 0.72.0 (gap review G1): every decision a library run on this device applies to the shows it builds: all devices'
     * journals as last read, and the ones made here and not sent yet. A kids profile's never count (the PC refuses them).
     */
    fun allDecisions(): List<Decision> {
        val kids = profiles.filter { it.kids }.map { it.id }.toSet()
        return (readDecisions(allFile) + pending).filter { it.who.isEmpty() || it.who !in kids }.distinct()
    }

    /** Saves a decision (shown at once) and sends it with the next sync. A kids profile's is dropped; every
     *  decision names the profile that made it (`who`), so the PC refuses a kids profile's too. */
    fun decide(d0: Decision) {
        if (activeKids()) {
            DebugLog.i("sync", "A kids profile can't change locks, titles or collections: left out")
            return
        }
        val d = if (d0.who.isEmpty()) d0.copy(who = settings.profile) else d0
        synchronized(pendingLock) {
            pending += d
            try {
                pendingFile.appendBytes(DecisionFormat.encode(d))
            } catch (e: IOException) {
                DebugLog.w("sync", "A decision couldn't be saved on this device", e)
            }
        }
        full?.let { show(it) }
    }

    private fun readDecisions(f: File): List<Decision> = try {
        if (!f.isFile) emptyList() else f.readText().lines().mapNotNull { l -> l.trim().takeIf { it.isNotEmpty() }?.let(DecisionFormat::decode) }
    } catch (_: IOException) { emptyList() }

    /** Sends the pending decisions, then reads what no PC has applied yet (own and other devices'). */
    private fun syncDecisions(f: SyncFolder, lib: Library) {
        val out = pending.toList()
        if (out.isNotEmpty()) {
            f.ensureDir(Decisions.DIR)
            val path = "${Decisions.DIR}/$journalName"
            val size = f.size(path) ?: 0L
            val broken = size > 0 && f.readRange(path, size - 1, 1).firstOrNull() != '\n'.code.toByte()
            val bytes = java.io.ByteArrayOutputStream().apply {
                if (broken) write('\n'.code)
                out.forEach { write(DecisionFormat.encode(it)) }
            }.toByteArray()
            f.append(path, bytes)
            synchronized(pendingLock) {
                pending.removeAll(out.toSet())
                ProgressStore.writeAtomic(pendingFile, pending.joinToString("") { String(DecisionFormat.encode(it), Charsets.UTF_8) }.toByteArray())
            }
            DebugLog.i("sync", "Sent ${out.size} decision(s)")
        }
        unread = Decisions.unread(f, lib.decisionsRead)
        ProgressStore.writeAtomic(unreadFile, unread.joinToString("") { String(DecisionFormat.encode(it), Charsets.UTF_8) }.toByteArray())
        // 0.72.0 (gap review G1): all of them too, for this device's own library runs (a PC "reading" a decision about a
        // show only this device has doesn't make it go away)
        val all = Decisions.unread(f, emptyMap())
        ProgressStore.writeAtomic(allFile, all.joinToString("") { String(DecisionFormat.encode(it), Charsets.UTF_8) }.toByteArray())
    }

    /** Every profile this device may offer (with and without a PIN). */
    val profiles: List<ProfileInfo> get() = full?.allProfiles.orEmpty()

    /** True when [pin] is [id]'s PIN; then that profile is picked. Slow (PBKDF2): call off the main thread.
     *  0.86.0: the app uses [io.github.patschgoo.anibox.data.KidsLock.unlock] (a grown-up's PIN to leave Kids). */
    fun unlock(id: String, pin: String): Boolean {
        val p = profiles.firstOrNull { it.id == id } ?: return false
        if (p.hasPin && !Pin.check(p.pin, pin)) return false
        switchProfile(id)
        return true
    }

    fun needsPin(id: String): Boolean = profiles.firstOrNull { it.id == id }?.hasPin == true && id !in unlocked

    // -- kids lock (0.86.0) ----------------------------------------------------------------------------------------

    /** A kids-lock line (watch time, PIN notes, a grown-up's new PIN): sent with the next sync whoever watches, also a
     *  kids profile (the PC takes these from anyone; they change nothing in the library). */
    fun record(d: Decision) {
        if (d.kind !in Decision.KIDS_KINDS) return decide(d)
        synchronized(pendingLock) {
            pending += d
            try {
                pendingFile.appendBytes(DecisionFormat.encode(d))
            } catch (e: IOException) {
                DebugLog.w("sync", "A kids-lock line couldn't be saved on this device", e)
            }
        }
        if (d.kind == Decision.PIN || d.kind == Decision.ALLOW) full?.let { show(it) }
    }

    /** Every device's decisions as last read, and this device's own not sent yet (kids profiles' included). */
    fun everyDecision(): List<Decision> = (readDecisions(allFile) + pending).distinct()

    /** Every grown-up PIN hash this device knows (library.json's list and the PIN profiles', a newer one changed on a
     *  device included). Empty: no grown-up has a PIN, so leaving a kids profile asks for nothing (like the PC). */
    fun grownupPins(): List<String> = grownupPinOwners().map { it.first }

    /** The same hashes with the grown-up profile each belongs to ("" when the PC didn't say). */
    fun grownupPinOwners(): List<Pair<String, String>> {
        val lib = decided ?: return emptyList()
        val own = lib.allProfiles.filter { !it.kids && it.hasPin && Pin.looksRight(it.pin) }.map { it.pin to it.id }
        val listed = lib.grownupPins.mapIndexed { i, h -> h to lib.grownupPinIds.getOrElse(i) { "" } }
        return (own + listed).distinctBy { it.first }
    }

    // -- ask a grown-up for a show (0.86.0, round 2 pick 2 A) ----------------------------------------------------------

    /** Shows a grown-up's PIN allowed once on this device: until someone else watches here. */
    private val allowedOnce: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private val _locked = MutableStateFlow<List<io.github.patschgoo.anibox.sync.Show>>(emptyList())
    /** The kids profile's shows it may ask a grown-up for (PC 1.112's "locked"; never adult anime). */
    val locked: StateFlow<List<io.github.patschgoo.anibox.sync.Show>> = _locked.asStateFlow()

    fun allowOnce(showId: String) {
        allowedOnce += showId
        full?.let { show(it) }
    }

    // -- Share my files (0.36.0): what the other devices share, from hosts/*.json --------------------------------

    /** This device's own hosts/<device>.json (null: it never shared) and its id; set by the app. */
    @Volatile var ownHost: (() -> HostFile?)? = null
    @Volatile var ownHostId: String = ""
    private val hostsCopy get() = File(dir, "hosts.json")
    @Volatile private var hostFiles: List<HostFile> = emptyList()

    private fun withHosts(lib: Library): Library = Hosted.merge(lib, hostFiles, ownHostId)

    private fun loadHosts() {
        hostFiles = try {
            val a = org.json.JSONArray(hostsCopy.takeIf { it.isFile }?.readText() ?: return)
            (0 until a.length()).mapNotNull { Hosted.parse(a.optString(it).toByteArray()) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** Writes this device's hosts file when it changed, and reads the others'. Quiet on failure. */
    private fun syncHosts(f: SyncFolder) {
        try {
            val own = ownHost?.invoke()
            val name = Hosted.fileName(journalName)
            if (own != null) {
                val bytes = own.encode()
                val have = f.read("${Hosted.DIR}/$name")
                val old = Hosted.parse(have)
                if (old == null || old.copy(updated = 0.0) != own.copy(updated = 0.0)) {
                    f.ensureDir(Hosted.DIR)
                    f.replace("${Hosted.DIR}/$name", "${Hosted.DIR}/$name.tmp", bytes)
                }
            }
            val others = f.listFiles(Hosted.DIR).filter { it.endsWith(".json") && it != name }.take(50)
                .mapNotNull { Hosted.parse(f.read("${Hosted.DIR}/$it")) }
            if (others != hostFiles) {
                hostFiles = others
                ProgressStore.writeAtomic(hostsCopy, org.json.JSONArray().apply { others.forEach { put(String(it.encode(), Charsets.UTF_8)) } }.toString().toByteArray())
                DebugLog.i("sync", "Other devices share: " + others.joinToString { "${it.info.name} (${it.videos.size}${if (it.info.on) "" else ", off"})" }.ifEmpty { "nothing" })
            }
        } catch (e: IOException) {
            DebugLog.w("sync", "Shared files of other devices not read this time", e)
        } catch (e: RuntimeException) {
            DebugLog.w("sync", "Shared files of other devices not read this time", e)
        }
    }

    private fun show(base: Library) {
        full = base
        val lib = goneOverlay(withHosts(base))
        val visible = Decisions.overlay(lib, unread + pending)
        val picked = visible.pickProfile(settings.profile, unlocked)
        val id = picked?.id ?: ProgressLine.MAIN
        if (picked != null && !ProgressStore.sameProfile(id, settings.profile)) {
            // the saved one is gone from the PC (or got a PIN): carry on as the most limited offered profile
            gen++
            settings.profile = id
            store.switchProfile(id)
            clearSeen()
        }
        val shown = picked?.let { p -> if (p.kids && p.shows != null && allowedOnce.isNotEmpty()) p.copy(shows = p.shows + allowedOnce) else p }
        _library.value = dateOverlay(visible.forProfile(shown))
        _locked.value = picked?.takeIf { it.kids }?.let { p -> visible.shows.filter { it.id in p.locked && it.id !in allowedOnce && it.id !in p.hidden } } ?: emptyList()
    }

    /** 0.66.0: shows of devices that left the link greyed out or hidden (AniBoxApp wires it, sync/GoneDevices.kt). */
    @Volatile var goneOverlay: (Library) -> Library = { it }

    /** 0.60.0 (D8 "Wrong date?"): home videos' dates set by hand on this device, over library.json's (AniBoxApp wires it). */
    @Volatile var dateOverlay: (Library) -> Library = { it }

    /** [key] is in the library, whoever watches now ([library] only holds what this profile may see). */
    fun hasEpisode(key: String): Boolean = full?.let { goneOverlay(withHosts(it)) }?.episode(key) != null

    /** Shows the library again (a hand-set date changed). */
    fun reshow() { full?.let { show(it) } }

    /**
     * Someone else watches on this phone now: their progress is loaded, every journal is read again for
     * their lines, and the library shows what that profile may see.
     */
    fun switchProfile(id: String) {
        // 0.86.0 (kids lock 2 A): a PIN counts for this switch only; going back to a PIN profile asks again
        unlocked.clear()
        unlocked += id
        allowedOnce.clear()
        gen++
        settings.profile = id
        store.switchProfile(id)
        clearSeen()
        full?.let { show(it) }
    }

    /**
     * The addresses known for [host]: [first] (an entry's own), then the code's (home + Tailscale), then
     * library.json's shares on that host. [HostResolver] tries them all at once.
     */
    fun hints(host: String, vararg first: String): List<String> {
        val out = LinkedHashSet<String>()
        first.filterTo(out) { it.isNotEmpty() }
        settings.target?.takeIf { it.host.equals(host, ignoreCase = true) }?.let { out += it.hints }
        _library.value?.shares?.filter { it.host.equals(host, ignoreCase = true) }?.forEach { s ->
            if (s.address.isNotEmpty()) out += s.address
            if (s.tailscale.isNotEmpty()) out += s.tailscale
        }
        return out.toList()
    }

    /** The sync folder: straight from the drive when it's plugged into this device (the Shield), else over SMB. */
    /** 0.36.2: "no library yet" for where the folder is: kept by this device (first scan running), or by another one. */
    private fun noLibrary(t: SyncTarget): String =
        if (t.isHere && !settings.homeBase)
            Txt.sOr(R.string.err_no_library_own, "No library yet. Link this device with the one that keeps your library (its library comes over AniBox Link), or tick libraries on this device's drives.")
        else if ((t.isHere || LocalDrives.root(t.share) != null) && settings.homeBase) when {
            // 0.61.1: it said "reading your drives" also when nothing was ticked or no scan was running
            settings.homePicks.isEmpty() -> Txt.sOr(R.string.err_no_library_picks, "No library yet: no libraries are ticked. Settings → Library → Libraries …, tick them, then Scan now.")
            homeRunning() -> Txt.sOr(R.string.err_no_library_here, "The library isn't written yet: this device is reading your drives for the first time. It shows up here when that's done.")
            else -> Txt.sOr(R.string.err_no_library_scan, "No library yet: press Scan now in Settings → Library.")
        }
        else Txt.sOr(R.string.err_no_library, "The AniBox Sync folder has no library yet. Open AniBox on the device that keeps your library and let it scan once.")

    private fun folderMissing(t: SyncTarget): String =
        if (t.isHere) Txt.sOr(R.string.err_folder_missing_own, "Your Sync folder %1\$s isn't there any more. Choose another place in Settings → Devices and link → Sync folder.", t.display)
        else if (LocalDrives.root(t.share) != null)
            Txt.sOr(R.string.err_folder_missing_here, "The AniBox Sync folder %1\$s isn't on this drive any more. Pick it again in Settings → Change the folder.", t.path)
        else Txt.sOr(R.string.err_folder_missing, "The folder %1\$s isn't on “%2\$s”. Check where the AniBox Sync folder is on the device that keeps your library.", t.path, t.share)

    private fun folder(t: SyncTarget): SyncFolder {
        // 0.52.0: the Sync folder in this device's own storage
        if (t.isHere) return FileSyncFolder(t.hereDir ?: throw SmbProblem(Problem.NOT_FOUND, folderMissing(t)))
        LocalDrives.root(t.share)?.let { root ->
            val dir = File(root, t.path)
            if (File(dir, SyncEngine.LIBRARY).isFile) return FileSyncFolder(dir)
            // 0.36.2: a Sync folder made on this device's own drive (no library.json yet) is read here, never
            // over the network from this device itself (that needs a sign-in nobody gave)
            if (dir.isDirectory) return FileSyncFolder(dir)
        }
        return SmbSyncFolder(shares.connection(t.host, t.share, hints(t.host)), t.path)
    }

    /**
     * The backup copy on this device's own drives (0.36.0, the Shield): its folder and how other devices reach it,
     * or null (no drives here, or the chosen Sync folder is on them already). Set by [HomeBase].
     */
    @Volatile var localBackup: (() -> Pair<File, SyncCopy>?)? = null

    /** 0.61.1: this device's library run is going (set by HomeBase). */
    @Volatile var homeRunning: () -> Boolean = { false }

    /** The copy of the Sync folder the last good sync used (the chosen one, or another when it was down). */
    @Volatile private var active: SyncTarget? = null

    /** Where posters, clips and progress go now: the copy that last answered, else the chosen folder. */
    private val current: SyncTarget? get() = settings.target?.let { t -> active?.takeIf { lastGood > 0 } ?: t }

    /** After a good sync of [t]: remember every copy its sync-id.json names, and keep this device's backup the same. */
    private fun afterGood(f: SyncFolder, t: SyncTarget) {
        try {
            val backup = if (settings.syncBackup && f !is FileSyncFolder) localBackup?.invoke() else null
            var id = SyncId.parse(f.read(Mirror.SYNC_ID))
            if (backup != null) {
                val (dir, place) = backup
                val b = FileSyncFolder(dir.also { it.mkdirs() })
                val had = SyncId.parse(b.read(Mirror.SYNC_ID))
                val mainId = id ?: Mirror.ensureId(f, null, had?.library ?: "")
                id = mainId
                if (had == null || had.library == mainId.library) {
                    Mirror.ensureId(b, place, mainId.library)
                    val c = Mirror.mirror(f, b, holdLibrary = true)
                    if (c.any) DebugLog.i("sync", "Backup copy on this device's drive updated: $c")
                    // review RED-003: an empty or much smaller library.json isn't copied over the other copy's
                    c.heldLibrary?.let { (n, was) -> DebugLog.w("sync", "Backup copy: library.json with $n shows held back (the other has $was)") }
                    id = SyncId.parse(f.read(Mirror.SYNC_ID)) ?: mainId
                } else {
                    DebugLog.w("sync", "The folder for the backup copy belongs to another library: left as it is")
                }
            }
            val main = settings.target?.display
            if (id != null) settings.syncCopies = id.copies.filter { it.target?.display != main }
        } catch (e: IOException) {
            DebugLog.w("sync", "Copies of the Sync folder not checked this time", e)
        } catch (e: RuntimeException) {
            DebugLog.w("sync", "Copies of the Sync folder not checked this time", e)
        }
    }

    /** The other copies to try when [t] can't be reached: shares named in sync-id.json, then this device's backup. */
    private fun others(t: SyncTarget): List<SyncTarget> {
        val out = ArrayList<SyncTarget>()
        settings.syncCopies.mapNotNullTo(out) { it.target }
        localBackup?.invoke()?.second?.target?.let { out += it }
        return out.filter { it.display != t.display }.distinctBy { it.display.lowercase() }
    }

    /**
     * 0.52.0: this device's own Sync folder when it's a folder on this device (its own storage, or one of its drives),
     * else null (a shared folder on another device).
     */
    fun ownDir(t: SyncTarget? = settings.target): File? {
        val target = t ?: return null
        target.hereDir?.let { return it }
        val root = LocalDrives.root(target.share) ?: return null
        return File(root, target.path).takeIf { it.isDirectory }
    }

    /**
     * 0.54.0 (uninstall follow-ups, point 1): the Sync folder in use when it is outside this device's own storage ([inside]
     * tells), as (its place in words, how Reset's cleanup reaches it); null when it is inside or there is none. A share
     * is opened with the saved sign-in (may throw).
     */
    fun outsidePlace(inside: (File) -> Boolean): Pair<String, OldSync.Place>? {
        val t = settings.target ?: return null
        ownDir(t)?.let { d -> return if (inside(d)) null else t.display to OldSync.FilePlace(d) }
        if (t.isHere || t.path.isEmpty()) return null
        return t.display to OldSync.SmbPlace(shares.connection(t.host, t.share, hints(t.host)), t.path)
    }

    /** 0.54.0: the Sync folder in use is outside this device's own storage (Settings → Sync folder → Move into this device's storage). */
    fun isOutside(inside: (File) -> Boolean): Boolean {
        val t = settings.target ?: return false
        val d = ownDir(t)
        return if (d != null) !inside(d) else !t.isHere
    }

    /** 0.52.0: [block] runs while no sync reads or writes the Sync folder (moving it, applying a linked device's files). */
    suspend fun <T> exclusive(block: () -> T): T = withContext(Dispatchers.IO) { mutex.withLock { block() } }

    /** 0.52.0: the Sync folder at [t] as this device reaches it (its own storage, a drive here, or a share). */
    fun folderFor(t: SyncTarget): SyncFolder = folder(t)

    /** The setup on a device with the drive plugged in (A2/A3): no password, nothing typed. */
    fun connectLocal(t: SyncTarget) {
        val old = settings.target
        if (old != null && old.display != t.display) clearSeen()
        settings.target = t
        active = null
    }

    /** Read everything once: library.json, the journals; send this phone's lines. */
    suspend fun sync(): SyncStatus = withContext(Dispatchers.IO) {
        mutex.withLock {
            val t = settings.target ?: return@withLock SyncStatus.Never
            _status.value = SyncStatus.Running
            val began = System.currentTimeMillis()
            DebugLog.i("sync", "Sync started (${t.display})")
            var result = attempt(t, began)
            val failed = result as? SyncStatus.Failed
            if (failed != null && failed.problem != Problem.WRONG_SIGN_IN) {
                // 0.36.0: the chosen Sync folder can't be reached: another copy of it, if one answers
                for (alt in others(t)) {
                    DebugLog.i("sync", "Trying another copy of the Sync folder (${alt.display})")
                    val r = attempt(alt, System.currentTimeMillis())
                    if (r is SyncStatus.Done) { result = r.copy(via = alt.display, down = t.display); break }
                }
            }
            store.save()
            if (result is SyncStatus.Done) DebugLog.i("sync", "Sync done in ${System.currentTimeMillis() - began} ms: $result")
            _status.value = result
            result
        }
    }

    private fun attempt(t: SyncTarget, began: Long): SyncStatus =
            try {
                var r = runSync(t)
                // Someone switched profiles while this ran: their lines weren't read yet, so once more (R26).
                if (gen != startedGen) r = runSync(t)
                r
            } catch (e: SmbProblem) {
                DebugLog.w("sync", "Sync failed after ${System.currentTimeMillis() - began} ms (${e.problem})", e)
                if (e.problem != Problem.WRONG_SIGN_IN) shares.reset(t.host, Use.SYNC)
                SyncStatus.Failed(e.problem, e.message ?: Txt.sOr(R.string.err_sync_unreadable, "The sync folder couldn't be read."), System.currentTimeMillis())
            } catch (e: IOException) {
                DebugLog.w("sync", "Sync failed after ${System.currentTimeMillis() - began} ms", e)
                shares.reset(t.host, Use.SYNC)
                SyncStatus.Failed(Problem.OTHER, e.message ?: Txt.sOr(R.string.err_sync_unreadable, "The sync folder couldn't be read."), System.currentTimeMillis())
            } catch (e: RuntimeException) {
                DebugLog.e("sync", "Sync failed after ${System.currentTimeMillis() - began} ms", e)
                shares.reset(t.host, Use.SYNC)
                SyncStatus.Failed(Problem.OTHER, e.message ?: e.javaClass.simpleName, System.currentTimeMillis())
            } catch (e: LinkageError) {
                // 0.36.2: a missing class (a library the device lacks) is a failed sync, not a closed app
                DebugLog.e("sync", "Sync failed: ${e.stackTraceToString().take(3000)}")
                SyncStatus.Failed(Problem.OTHER, e.message ?: e.javaClass.simpleName, System.currentTimeMillis())
            }

    private fun runSync(t: SyncTarget): SyncStatus {
        startedGen = gen
        var step = System.currentTimeMillis()
        fun lap(): Long = System.currentTimeMillis().let { now -> (now - step).also { step = now } }
        val f = folder(t)
        if (!f.exists()) throw SmbProblem(Problem.NOT_FOUND, folderMissing(t))
        DebugLog.i("sync", "Share connected, folder there (${lap()} ms)")
        val (dirKey, seen, libStamp) = loadSeen()
        val sameDir = dirKey == t.display
        // library.json is only fetched again when the PC wrote a new one (it can be several MB).
        val stamp = f.stamp(SyncEngine.LIBRARY)
        val have = full
        val lib = if (sameDir && stamp != null && stamp == libStamp && have != null && libraryCopy.isFile) {
            DebugLog.i("sync", "library.json unchanged (${lap()} ms)")
            have
        } else {
            val bytes = try {
                engine.readLibrary(f) { got, size -> _loading.value = (got * 100 / size).toInt().coerceIn(0, 99) }
            } finally {
                _loading.value = null
            } ?: throw SmbProblem(Problem.NOT_FOUND, noLibrary(t))
            DebugLog.i("sync", "library.json read: ${bytes.size / 1024} KB in ${lap()} ms")
            if (have != null && holdShrunk(bytes)) {
                // review DATA-005 (LinkSync's rule on the share path too): the last good library stays, its posters too;
                // the stamp isn't kept, so the file is read again next time
                have
            } else {
                val parsed = when (val r = LibraryParser.parse(String(bytes, Charsets.UTF_8))) {
                    is LibraryResult.TooNew -> return SyncStatus.TooNew(r.format)
                    is LibraryResult.Broken -> throw SmbProblem(Problem.OTHER, r.reason)
                    is LibraryResult.Ok -> r.library
                }
                ProgressStore.writeAtomic(libraryCopy, bytes)
                shrunkSince.delete()
                show(parsed)
                prunePosters(parsed)
                pruneClips(parsed)
                DebugLog.i(
                    "sync",
                    "Library: ${parsed.shows.size} shows, ${parsed.shows.count { it.poster.isEmpty() }} without a poster from the PC (${lap()} ms)",
                )
                parsed
            }
        }
        val seenNow = if (sameDir) seen else HashMap()
        val report = engine.importProgress(f, seenNow)
        DebugLog.i("sync", "Progress read: ${report.files} file(s), ${report.lines} line(s), ${report.taken} taken (${lap()} ms)")
        if (gen == startedGen) saveSeen(t.display, seenNow, if (lib === have && sameDir) libStamp else stamp)
        val sent = engine.flush(f)
        DebugLog.i("sync", "Sent $sent line(s) (${lap()} ms)")
        syncHosts(f)
        try {
            syncDecisions(f, lib)
            show(lib)
        } catch (e: IOException) {
            DebugLog.w("sync", "Decisions not shared this time", e) // kept here, sent next time
        }
        afterGood(f, t)
        active = t
        posterMisses.clear()
        lastGood = System.currentTimeMillis()
        return SyncStatus.Done(lastGood, lib.shows.size, report.taken, sent)
    }

    /** Only this phone's journal lines (while playing, about once a minute, and when the player stops). Quiet on failure. */
    suspend fun flush(): Boolean = withContext(Dispatchers.IO) {
        if (store.pending().isEmpty()) return@withContext true
        val t = current ?: return@withContext false
        mutex.withLock {
            try {
                val began = System.currentTimeMillis()
                val n = engine.flush(folder(t))
                DebugLog.i("sync", "Sent $n progress line(s) in ${System.currentTimeMillis() - began} ms")
                true
            } catch (e: IOException) {
                DebugLog.w("sync", "Sending the progress failed (tried again later)", e)
                shares.reset(t.host, Use.SYNC)
                false
            } catch (e: RuntimeException) {
                DebugLog.e("sync", "Sending the progress failed", e)
                false
            }
        }
    }

    /**
     * 0.77.0 (risk check R10): "Share reports with my devices" switched off takes this device's reports out of the
     * Sync folder (linked devices that copied them already keep theirs until they age out). Returns how many went.
     */
    suspend fun removeOwnReports(): Int = withContext(Dispatchers.IO) {
        val t = settings.target ?: return@withContext 0
        val me = io.github.patschgoo.anibox.debug.DeviceReports.deviceName(journalName)
        mutex.withLock {
            try {
                val f = folder(t)
                val mine = f.listFiles(io.github.patschgoo.anibox.debug.DeviceReports.DIR)
                    .filter { io.github.patschgoo.anibox.debug.DeviceReports.isFrom(it, me) }
                for (n in mine) f.delete("${io.github.patschgoo.anibox.debug.DeviceReports.DIR}/$n")
                mine.size
            } catch (e: Exception) {
                DebugLog.w("debug", "This device's reports couldn't be taken out of the sync folder", e)
                0
            }
        }
    }

    /**
     * "Send debug info" also leaves [data] in the sync folder (`reports/<device>-<time>.txt`, this device's newest
     * 5 kept) for the PC's "Test report from all devices". False when no sync folder is set or it can't be reached.
     */
    suspend fun saveReport(data: ByteArray): Boolean = withContext(Dispatchers.IO) {
        // 0.77.0 (risk check R10): only with "Share reports with my devices" on
        if (!settings.shareReports) {
            DebugLog.i("debug", "Debug info kept on this device (Share reports with my devices is off)")
            return@withContext false
        }
        val t = settings.target
        // 0.36.2: during the setup (no folder chosen yet) an AniBox Sync folder on this device's drives is used
        val local = if (t == null) LocalDrives.syncFolders(empty = true).firstOrNull()?.let { File(it.first, it.second) } else null
        if (t == null && local == null) return@withContext false
        mutex.withLock {
            try {
                val name = io.github.patschgoo.anibox.debug.DeviceReports.save(
                    if (t != null) folder(t) else FileSyncFolder(local!!), io.github.patschgoo.anibox.debug.DeviceReports.deviceName(journalName), data,
                )
                DebugLog.i("debug", "Debug info also saved in the sync folder (reports/$name)")
                true
            } catch (e: IOException) {
                DebugLog.w("debug", "The debug info couldn't be saved in the sync folder", e)
                false
            } catch (e: RuntimeException) {
                DebugLog.w("debug", "The debug info couldn't be saved in the sync folder", e)
                false
            }
        }
    }

    /** A first look at a sync folder with a sign-in, before anything is saved (the setup). */
    suspend fun test(t: SyncTarget, signIn: SignIn, allowEmpty: Boolean = false): LibraryResult? = withContext(Dispatchers.IO) {
        val address = shares.address(t.host, t.hints).address
        SmbConnection(SmbTarget(t.host, address, t.share, signIn)).use { smb ->
            val f = SmbSyncFolder(smb, t.path)
            if (!f.exists()) {
                throw SmbProblem(Problem.NOT_FOUND, folderMissing(t))
            }
            val bytes = f.read(SyncEngine.LIBRARY)
                ?: if (allowEmpty) return@use null else throw SmbProblem(Problem.NOT_FOUND, noLibrary(t))
            LibraryParser.parse(String(bytes, Charsets.UTF_8))
        }
    }

    /** Saves the setup after a good [test]: the folder and the host's sign-in. */
    fun connect(t: SyncTarget, signIn: SignIn): Boolean {
        val old = settings.target
        if (old != null && old.display != t.display) clearSeen()
        settings.target = t
        active = null
        val ok = credentials.setHost(t.host, signIn)
        shares.reset()
        return ok
    }

    // -- posters -------------------------------------------------------------------------------------------

    /** The poster's file in the cache, fetched from `posters/<name>` when it isn't there yet. */
    suspend fun poster(name: String): File? {
        if (name.isEmpty() || name.contains('/') || name.contains('\\') || name.startsWith(".")) return null
        val file = File(posterDir, name)
        if (file.isFile && file.length() > 0) return file
        if (posterMisses.isNotEmpty() && System.currentTimeMillis() - missesSince > POSTER_RETRY_MS) posterMisses.clear()
        if (name in posterMisses) return null
        val t = current ?: return null
        return posterDownloads.withPermit {
            withContext(Dispatchers.IO) {
                if (file.isFile && file.length() > 0) return@withContext file
                if (name in posterMisses) return@withContext null
                val got = try {
                    val data = folder(t).read("${SyncEngine.POSTERS}/$name")
                    if (data == null) DebugLog.w("posters", "posters/$name isn't in the sync folder")
                    data?.let { if (ProgressStore.writeAtomic(file, it)) file else null }
                } catch (e: IOException) {
                    DebugLog.w("posters", "posters/$name couldn't be fetched", e)
                    null
                } catch (e: RuntimeException) {
                    DebugLog.w("posters", "posters/$name couldn't be fetched", e)
                    null
                }
                if (got == null) {
                    if (posterMisses.isEmpty()) missesSince = System.currentTimeMillis()
                    posterMisses += name
                }
                got
            }
        }
    }

    /** A channel clip's file on this device, fetched from the sync folder's `clips/<name>` when it isn't here yet
     * (null: not there, or the sync folder can't be reached; the break then shows AniBox's own card). */
    suspend fun clip(name: String): File? {
        if (!Regex("[0-9a-f]{12}-[0-9a-f]{8}\\.[a-z0-9]{1,5}").matches(name)) return null
        val file = File(clipDir, name)
        if (file.isFile && file.length() > 0) return file
        val t = current ?: return null
        return clipDownloads.withPermit {
            withContext(Dispatchers.IO) {
                if (file.isFile && file.length() > 0) return@withContext file
                try {
                    folder(t).read("clips/$name")?.let { if (ProgressStore.writeAtomic(file, it)) file else null }
                        ?: null.also { DebugLog.w("channels", "clips/$name isn't in the sync folder") }
                } catch (e: IOException) {
                    DebugLog.w("channels", "clips/$name couldn't be fetched", e); null
                } catch (e: RuntimeException) {
                    DebugLog.w("channels", "clips/$name couldn't be fetched", e); null
                }
            }
        }
    }

    private fun pruneClips(lib: Library) {
        val keep = lib.clips.map { it.file }.toSet()
        clipDir.listFiles()?.forEach { if (it.name !in keep) it.delete() }
    }

    private fun prunePosters(lib: Library) {
        val keep = (lib.shows.map { it.poster } + lib.shows.flatMap { sh -> sh.episodes.map { it.image }.filter { !it.startsWith("https://") } })
            .filter { it.isNotEmpty() }.toSet()
        posterDir.listFiles()?.forEach { if (it.name !in keep) it.delete() }
    }

    // -- how far the other devices' journals were read ---------------------------------------------------------

    /** (folder, how far each journal was read, library.json's stamp when the copy was taken). */
    private fun loadSeen(): Triple<String, HashMap<String, Seen>, String?> {
        val out = HashMap<String, Seen>()
        val text = try { stateFile.takeIf { it.isFile }?.readText() } catch (_: IOException) { null } ?: return Triple("", out, null)
        return try {
            val o = JSONObject(text)
            val files = o.optJSONObject("seen") ?: JSONObject()
            for (k in files.keys()) {
                val e = files.optJSONObject(k) ?: continue
                out[k] = Seen(e.optLong("offset", 0), e.optString("head", ""))
            }
            Triple(o.optString("dir", ""), out, o.optString("library", "").ifEmpty { null })
        } catch (_: JSONException) {
            Triple("", out, null)
        }
    }

    private fun saveSeen(dirKey: String, seen: Map<String, Seen>, libraryStamp: String?) {
        val files = JSONObject()
        seen.forEach { (k, v) -> files.put(k, JSONObject().put("offset", v.offset).put("head", v.head)) }
        val o = JSONObject().put("dir", dirKey).put("seen", files)
        if (libraryStamp != null) o.put("library", libraryStamp)
        ProgressStore.writeAtomic(stateFile, o.toString().toByteArray())
    }

    private fun clearSeen() {
        stateFile.delete()
    }

    companion object {
        /** Posters that couldn't be fetched are asked for again after this long. */
        const val POSTER_RETRY_MS = 120_000L

        /** A much smaller library.json on the share is taken once it was there this long (review DATA-005). */
        const val SHRUNK_GRACE_MS = 24L * 60 * 60 * 1000
    }
}
