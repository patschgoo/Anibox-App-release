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
) {
    val id: String = "dev-" + journalName.removeSuffix(".jsonl").filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(70)
    private val _state = MutableStateFlow(ShareState())
    val state: StateFlow<ShareState> = _state.asStateFlow()

    @Volatile private var videos: List<Pair<HostVideo, Uri>> = emptyList()
    @Volatile private var server: HostShareServer? = null

    /** One refresh at a time: two quick ones would both see no server running and both bind the port (review 2026-12-02). */
    private val refreshLock = Mutex()

    /** Starts or stops to match the switch; reads the folder again. */
    fun refresh() {
        scope.launch { refreshLock.withLock { refreshNow() } }
    }

    private fun refreshNow() {
        val trees = settings.shareFolders
        val on = settings.shareFiles && trees.isNotEmpty()
        if (!on) {
            server?.stop()
            server = null
            _state.value = ShareState(on = settings.shareFiles, folders = folderNames(trees))
            return
        }
        val many = trees.size > 1
        val all = ArrayList<Pair<HostVideo, Uri>>()
        for (t in trees) {
            if (all.size >= MAX) break
            try {
                val uri = Uri.parse(t)
                // several folders: each one's videos go under its own name, so two "Season 1" folders stay apart
                val top = if (many) folderName(t).trimEnd('/').substringAfterLast('/').ifEmpty { "" } else ""
                scan(uri, MAX - all.size).forEach { (v, u) ->
                    all += (if (top.isEmpty()) v else v.copy(folder = if (v.folder.isEmpty()) top else "$top/${v.folder}")) to u
                }
            } catch (e: Exception) {
                DebugLog.w("share", "A shared folder couldn't be read", e)
            }
        }
        videos = all.distinctBy { it.first.id }
        var error = ""
        if (server?.running != true) {
            val s = HostShareServer(key(), ::find, log = { DebugLog.i("share", it) })
            try {
                s.start()
                server = s
                DebugLog.i("share", "Sharing ${videos.size} video(s) from ${trees.size} folder(s) on port ${s.port}")
            } catch (e: IOException) {
                error = "Port ${HostShareServer.PORT} is in use: ${e.message}"
                DebugLog.w("share", "Share my files couldn't start", e)
            }
        }
        _state.value = ShareState(true, folderNames(trees), videos.size, server?.running == true, error)
    }

    fun setOn(on: Boolean) {
        settings.shareFiles = on
        refresh()
    }

    /** A folder picked with the system's folder picker is added (kept readable across restarts; 0.44.0: several). */
    fun addFolder(uri: Uri) {
        try {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: SecurityException) {
            DebugLog.w("share", "The folder can't be kept readable", e)
        }
        settings.shareFolders = settings.shareFolders + uri.toString()
        refresh()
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
        if (left.isEmpty()) settings.shareFiles = false
        DebugLog.i("share", "Shared folder removed (${left.size} left)")
        refresh()
    }

    /** This device's hosts/<device>.json, or null when it never shared (then nothing is written). */
    fun entry(): HostFile? {
        if (!settings.shareFiles && !settings.shareEverOn) return null
        val on = settings.shareFiles && server?.running == true
        val info = HostInfo(id, home.displayName().take(60), if (home.available()) "tv" else "phone",
            home.ownAddress(), home.ownTailscale(), HostShareServer.PORT, key(), on)
        return HostFile(info, if (on) videos.map { it.first } else emptyList(), System.currentTimeMillis() / 1000.0)
    }

    private fun key(): String = settings.shareKey.ifEmpty {
        val k = ByteArray(18).also { java.security.SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        settings.shareKey = k
        k
    }

    private fun folderNames(trees: List<String>): List<String> = trees.map(::folderName)

    private fun folderName(tree: String): String =
        Uri.decode(tree.substringAfterLast("/")).substringAfterLast(':').ifEmpty { "/" }

    private fun find(ref: String): Pair<MediaSource, String>? {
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
    private fun scan(tree: Uri, limit: Int = MAX): List<Pair<HostVideo, Uri>> {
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
        val VIDEO = setOf("mkv", "mp4", "m4v", "webm", "avi", "ts", "mov")
    }
}
