package io.github.patschgoo.anibox.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.net.HostShareServer
import io.github.patschgoo.anibox.stream.MediaSource
import io.github.patschgoo.anibox.sync.HostFile
import io.github.patschgoo.anibox.sync.HostInfo
import io.github.patschgoo.anibox.sync.HostVideo
import io.github.patschgoo.anibox.sync.ShareRules
import io.github.patschgoo.anibox.sync.SharedWith
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/** What Settings shows for Share my files. */
data class ShareState(
    val on: Boolean = false,
    /** 0.68.0: this device's own libraries (Settings → Library on this device), each with its "Shared with" level. */
    val libraries: List<Pair<String, String>> = emptyList(),
    /** 0.65.0: the folder just picked under Advanced lies in (or holds) this library, so it wasn't added. */
    val refused: String = "",
    /** The shared folders' names, in the order picked (0.44.0: several). */
    val folders: List<String> = emptyList(),
    val videos: Int = 0,
    val running: Boolean = false,
    val error: String = "",
) {
    val folder: String get() = folders.joinToString(", ")
}

/**
 * Share my files on this phone or TV (0.36.0, "Every device a host", step 3; off until you turn it on): the
 * videos in the folders you pick (0.44.0: several) are given to your other devices while AniBox is open here, and this device writes
 * `hosts/<device>.json` into the Sync folder so they know what and where. Off = the server stops and the file says
 * so at the next sync. Nothing is ever changed in the folder.
 */
class ShareMyFiles(
    private val context: Context,
    private val settings: AppSettings,
    private val scope: CoroutineScope,
    private val home: HomeBase,
    journalName: String,
    /** 0.66.0 (risk check R5): only at home or over Tailscale. */
    val gate: HomeGate? = null,
) {
    val id: String = idFor(journalName)
    private val _state = MutableStateFlow(ShareState())
    val state: StateFlow<ShareState> = _state.asStateFlow()

    @Volatile private var videos: List<Pair<HostVideo, Uri>> = emptyList()

    /** This device's library.json as built (all profiles), for the episodes of the libraries it gives out; set by the app. */
    @Volatile var library: () -> io.github.patschgoo.anibox.sync.Library? = { null }
    @Volatile private var refused = ""
    @Volatile private var byKey: Pair<io.github.patschgoo.anibox.sync.Library, Map<String, Pair<String, io.github.patschgoo.anibox.sync.Episode>>>? = null
    @Volatile private var server: HostShareServer? = null

    /** One refresh at a time: two quick ones would both see no server running and both bind the port (review 2026-12-02). */
    private val refreshLock = Mutex()

    /** Starts or stops to match the switch; reads the folder again. */
    fun refresh() {
        scope.launch { refreshLock.withLock { refreshNow() } }
    }

    /** 0.68.0: this device's own libraries, each with its "Shared with" level. */
    private fun libraryLevels(): List<Pair<String, String>> {
        val levels = settings.sharedWith
        return settings.homePicks.map { it.name }.distinct().map { it to SharedWith.level(levels, it) }
    }

    /** The libraries given out: "My devices" and "My devices + friends". */
    private fun sharedLibraries(): List<String> = libraryLevels().filter { SharedWith.shared(it.second) }.map { it.first }

    /** 0.68.0: sharing runs whenever a library is shared or a folder is added under Advanced (no switch any more). */
    @Volatile private var active = false

    private fun refreshNow() {
        val trees = settings.shareFolders
        val libs = libraryLevels()
        val on = trees.isNotEmpty() || libs.any { SharedWith.shared(it.second) }
        active = on
        if (!on) {
            server?.stop()
            server = null
            videos = emptyList()
            _state.value = ShareState(on = false, libraries = libs, refused = refused, folders = folderNames(trees))
            return
        }
        if (!settings.shareFiles) settings.shareFiles = true // the Sync folder keeps saying whether it shares (hosts file)
        val inLibraries = settings.homePicks.map { it.path }
        val many = trees.size > 1
        val all = ArrayList<Pair<HostVideo, Uri>>()
        for (t in trees) {
            if (all.size >= MAX) break
            try {
                val uri = Uri.parse(t)
                // several folders: each one's videos go under its own name, so two "Season 1" folders stay apart
                val top = if (many) folderName(t).trimEnd('/').substringAfterLast('/').ifEmpty { "" } else ""
                scan(uri, MAX - all.size, inLibraries).forEach { (v, u) ->
                    all += (if (top.isEmpty()) v else v.copy(folder = if (v.folder.isEmpty()) top else "$top/${v.folder}")) to u
                }
            } catch (e: Exception) {
                DebugLog.w("share", "A shared folder couldn't be read", e)
            }
        }
        videos = all.distinctBy { it.first.id }
        var error = ""
        if (server?.running != true) {
            val s = HostShareServer(key(), ::find, log = { DebugLog.i("share", it) }, gate = { a -> gate?.allows(a) ?: true })
            try {
                s.start()
                server = s
                DebugLog.i("share", "Sharing ${libs.count { SharedWith.shared(it.second) }} of ${libs.size} libraries and ${videos.size} video(s) from ${trees.size} folder(s) on port ${s.port}")
            } catch (e: IOException) {
                error = "Port ${HostShareServer.PORT} is in use: ${e.message}"
                DebugLog.w("share", "Share my files couldn't start", e)
            }
        }
        _state.value = ShareState(true, libs, refused, folderNames(trees), videos.size, server?.running == true, error)
    }

    /**
     * 0.68.0: set one of this device's libraries to [level] ([SharedWith]). The other devices learn it at the next
     * sync, started at once: their lists hide a library set to "Only this device" ([onLevels] marks library.json).
     */
    fun setLevel(name: String, level: String) {
        val clean = SharedWith.clean(level) ?: return
        if (name !in settings.homePicks.map { it.name }) return
        settings.sharedWith = settings.sharedWith + (name to clean)
        DebugLog.i("share", "A library is now shared with: $clean")
        refresh()
        scope.launch { onLevels() }
    }

    /** Set by the app: marks this device's shows in library.json and syncs (HomeBase.markShared). */
    @Volatile var onLevels: suspend () -> Unit = {}

    /**
     * A folder picked with the system's folder picker is added (kept readable across restarts; 0.44.0: several).
     * 0.65.0: a folder inside one of this device's libraries (or holding one) is refused: tick the library instead,
     * so unticking a library always stops all of it. Returns the library's name when refused.
     */
    fun addFolder(uri: Uri): String? {
        val path = try { ShareRules.docPath(DocumentsContract.getTreeDocumentId(uri)) } catch (_: IllegalArgumentException) { null }
        val clash = path?.let { ShareRules.overlap(it, settings.homePicks.map { p -> p.path to p.name }) }
        if (clash != null) {
            refused = clash
            DebugLog.i("share", "A folder overlapping a library wasn't added (tick the library instead)")
            refresh()
            return clash
        }
        refused = ""
        try {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: SecurityException) {
            DebugLog.w("share", "The folder can't be kept readable", e)
        }
        settings.shareFolders = settings.shareFolders + uri.toString()
        refresh()
        return null
    }

    /**
     * 0.36.4 (user: "How to remove a folder again?"): forget one shared folder ([index] in the list). Android's read
     * permission for it is given back; with no folder left, sharing goes off. The other devices see its videos gone
     * after the next sync. Nothing in the folder is touched.
     */
    fun removeFolder(index: Int) {
        val list = settings.shareFolders
        val old = list.getOrNull(index) ?: return
        try {
            context.contentResolver.releasePersistableUriPermission(Uri.parse(old), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: SecurityException) {
            DebugLog.w("share", "The folder's permission was already gone", e)
        }
        val left = list.filterIndexed { i, _ -> i != index }
        settings.shareFolders = left
        DebugLog.i("share", "Shared folder removed (${left.size} left)")
        refresh()
    }

    /** This device's hosts/<device>.json, or null when it never shared (then nothing is written). */
    fun entry(): HostFile? {
        if (!active && !settings.shareEverOn) return null
        val on = active && server?.running == true
        val info = HostInfo(id, home.displayName().take(60), if (home.available()) "tv" else "phone",
            home.ownAddress(), home.ownTailscale(), HostShareServer.PORT, key(), on)
        val libs = if (on) sharedLibraries() else emptyList()
        // the library.json shares plugged into this device: their episodes are the ones it can give out
        val shares = if (libs.isEmpty()) emptyList() else library()?.shares.orEmpty()
            .filter { it.host.equals(home.deviceName(), ignoreCase = true) || io.github.patschgoo.anibox.net.LocalDrives.root(it.share) != null }
            .map { it.id }
        return HostFile(info, if (on) videos.map { it.first } else emptyList(), System.currentTimeMillis() / 1000.0,
            if (shares.isEmpty()) emptyList() else libs, shares)
    }

    /**
     * 0.66.0 (risk check R3): a new key after a device was removed from the link (a lost phone knew the old one from
     * library.json). The server starts again with it; the Sync folder gets it at the next sync.
     */
    fun renewKey() {
        if (settings.shareKey.isEmpty()) return
        settings.shareKey = ""
        scope.launch {
            refreshLock.withLock {
                server?.stop()
                server = null
                refreshNow()
            }
        }
        DebugLog.i("share", "New Share my files key after a device was removed from the link")
    }

    private fun key(): String = settings.shareKey.ifEmpty {
        val k = ByteArray(18).also { java.security.SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        settings.shareKey = k
        k
    }

    private fun folderNames(trees: List<String>): List<String> = trees.map(::folderName)

    private fun folderName(tree: String): String =
        Uri.decode(tree.substringAfterLast("/")).substringAfterLast(':').ifEmpty { "/" }

    /** 0.65.0: an episode of a ticked library, by its key, as the file on this device's own drive. */
    private fun libraryFile(ref: String): Pair<java.io.File, String>? {
        val lib = library() ?: return null
        val index = byKey?.takeIf { it.first === lib }?.second ?: lib.shows.flatMap { s -> s.episodes.map { e -> e.key to (s.library to e) } }.toMap()
            .also { byKey = lib to it }
        val (libraryName, e) = index[ref] ?: return null
        if (libraryName !in sharedLibraries() || e.path.isEmpty()) return null
        val share = lib.share(e.share) ?: return null
        val f = io.github.patschgoo.anibox.net.LocalDrives.file(share.share, e.path) ?: return null
        return f to e.fileName
    }

    private fun find(ref: String): Pair<MediaSource, String>? {
        libraryFile(ref)?.let { (f, name) ->
            return object : MediaSource {
                override val length: Long = f.length()
                override fun open(offset: Long): InputStream = FileInputStream(f).also { it.channel.position(offset) }
            } to name
        }
        val (v, uri) = videos.firstOrNull { it.first.id == ref } ?: return null
        val cr = context.contentResolver
        return object : MediaSource {
            override val length: Long = v.size
            override fun open(offset: Long): InputStream {
                val pfd = cr.openFileDescriptor(uri, "r") ?: throw IOException("The file is gone.")
                val input = FileInputStream(pfd.fileDescriptor)
                input.channel.position(offset)
                return object : java.io.FilterInputStream(input) {
                    override fun close() { try { super.close() } finally { pfd.close() } }
                }
            }
        } to v.file
    }

    /** The videos in a picked folder and its folders (4 levels, at most [limit] files). */
    private fun scan(tree: Uri, limit: Int = MAX, inLibraries: List<String> = emptyList()): List<Pair<HostVideo, Uri>> {
        val cr = context.contentResolver
        val out = ArrayList<Pair<HostVideo, Uri>>()
        fun walk(docId: String, folder: String, depth: Int) {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
            cr.query(children, arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE,
            ), null, null, null)?.use { c ->
                while (c.moveToNext() && out.size < limit) {
                    val id = c.getString(0) ?: continue
                    val name = c.getString(1) ?: continue
                    if (name.startsWith(".")) continue
                    // 0.65.0: a folder picked before 0.65.0 that lies in a library: that library's tick decides
                    if (inLibraries.isNotEmpty() && ShareRules.docPath(id)?.let { p -> inLibraries.any { ShareRules.inside(p, it) } } == true) continue
                    if (c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (depth < 4) walk(id, if (folder.isEmpty()) name else "$folder/$name", depth + 1)
                    } else if (name.substringAfterLast('.', "").lowercase() in VIDEO) {
                        val vid = MessageDigest.getInstance("SHA-1").digest(id.toByteArray()).take(8).joinToString("") { "%02x".format(it) }
                        out += HostVideo(vid, name.substringBeforeLast('.'), folder, name, c.getLong(3)) to
                            DocumentsContract.buildDocumentUriUsingTree(tree, id)
                    }
                }
            }
        }
        walk(DocumentsContract.getTreeDocumentId(tree), "", 0)
        return out
    }

    companion object {
        const val MAX = 3000

        /** This device's id in hosts files and in library.json's "only" marks ("dev-" + its journal's name). */
        fun idFor(journalName: String): String =
            "dev-" + journalName.removeSuffix(".jsonl").filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(70)

        val VIDEO = setOf("mkv", "mp4", "m4v", "webm", "avi", "ts", "mov")
    }
}
