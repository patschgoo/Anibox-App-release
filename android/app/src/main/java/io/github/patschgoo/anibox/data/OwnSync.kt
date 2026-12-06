package io.github.patschgoo.anibox.data

import android.content.Context
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.net.LocalDrives
import io.github.patschgoo.anibox.sync.FileSyncFolder
import io.github.patschgoo.anibox.sync.LinkSync
import io.github.patschgoo.anibox.sync.Mirror
import io.github.patschgoo.anibox.sync.SyncTarget
import io.github.patschgoo.anibox.ui.Txt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * 0.52.0 / PC 1.82.0 (map I52, user's point 6: "Each sync folder should own its own device by default"): this device's
 * own Sync folder, made by itself in its own storage ([ensure]); Settings → Sync folder → Change… moves it ([moveTo]);
 * the `sync` link target with its read-only server on 127.0.0.1 ([LinkSync.Server]); and the puller that fetches every
 * linked device's files and applies them here ([LinkSync.fetch] / [LinkSync.apply]). Devices on an older AniBox (no
 * `sync` offer) keep using a shared Sync folder over SMB as before.
 */
class OwnSync(
    private val app: Context,
    private val settings: AppSettings,
    private val sync: SyncRepository,
    private val home: HomeBase,
    private val link: LinkRepo,
    private val scope: CoroutineScope,
) {
    @Volatile private var server: LinkSync.Server? = null
    private val lastPull = java.util.concurrent.ConcurrentHashMap<String, Long>()
    @Volatile private var seen: Set<String> = emptySet()

    companion object {
        /** Where a new Sync folder goes: app-specific external storage, else the app's own files (no permission needed). */
        fun defaultDir(app: Context): File =
            File(runCatching { app.getExternalFilesDir(null) }.getOrNull() ?: app.filesDir, SyncTarget.SYNC_DIR)

        /**
         * New installs and Reset to clean install (no Sync folder yet): made at once in this device's own storage. Existing
         * installs keep the folder they have (no silent move). True when one was made now.
         */
        fun ensure(app: Context, settings: AppSettings): Boolean {
            if (settings.target != null) return false
            var dir = defaultDir(app)
            if (!dir.isDirectory && !dir.mkdirs()) dir = File(app.filesDir, SyncTarget.SYNC_DIR).also { it.mkdirs() }
            settings.target = SyncTarget.here(dir)
            settings.setupDone = false // the setup still opens once (linking, libraries), just without "Choose folder"
            DebugLog.i("sync", "A Sync folder was made in this device's own storage")
            return true
        }

        private val SKIP = Regex("^\\..*\\.tmp$")

        /** 0.53.0: AniBox's own files and folders in a Sync folder (what Reset to clean install may remove there). */
        private val OWN_FILES = listOf(io.github.patschgoo.anibox.sync.Mirror.SYNC_ID, io.github.patschgoo.anibox.sync.SyncEngine.LIBRARY)
        private val OWN_DIRS = listOf("progress", "decisions", io.github.patschgoo.anibox.sync.SyncEngine.POSTERS, "clips",
            io.github.patschgoo.anibox.sync.Hosted.DIR, "reports")

        /** 0.53.0: whether [f] is inside this app's own storage (gone with the app, or with Reset's wipe). */
        fun insideAppStorage(app: Context, f: File): Boolean {
            fun canon(x: File) = runCatching { x.canonicalPath }.getOrDefault(x.absolutePath)
            val p = canon(f)
            val roots = listOf(app.dataDir, app.filesDir) + runCatching { app.getExternalFilesDirs(null).filterNotNull() }.getOrDefault(emptyList())
            return roots.any { r -> val rp = canon(r); p == rp || p.startsWith("$rp/") }
        }

        /**
         * 0.53.0: this device's own Sync folder [dir] when Change… moved it outside this app's own storage (a drive), else
         * null. Only a folder this device moved there itself ([AppSettings.syncMovedTo]), never a shared one it uses.
         */
        fun movedOutside(app: Context, settings: AppSettings, dir: File?): File? {
            val d = dir?.takeIf { it.isDirectory } ?: return null
            val moved = settings.syncMovedTo.takeIf { it.isNotEmpty() } ?: return null
            val same = runCatching { File(moved).canonicalPath == d.canonicalPath }.getOrDefault(false)
            return if (same && !insideAppStorage(app, d)) d else null
        }

        /**
         * 0.53.0 (Reset to clean install, its own tick, unticked): removes AniBox's own files from [dir] (sync-id.json,
         * library.json, journals, posters, clips, hosts, reports and AniBox's own temporary files), then the folders
         * left empty, and [dir] itself when nothing else is in it. Anything else stays. Only a folder called
         * "AniBox Sync". Returns how many entries stayed in [dir] (-1: not an AniBox Sync folder, nothing done).
         */
        fun removeOwnFiles(dir: File): Int {
            if (!dir.isDirectory || !dir.name.equals(SyncTarget.SYNC_DIR, ignoreCase = true)) return -1
            val base = runCatching { dir.canonicalPath }.getOrNull() ?: return -1
            fun inside(f: File) = runCatching { f.canonicalPath.startsWith("$base/") }.getOrDefault(false)
            for (n in OWN_FILES) File(dir, n).takeIf { it.isFile && inside(it) }?.delete()
            dir.listFiles()?.filter { it.isFile && it.name.contains(".anibox-") && (it.name.endsWith(".tmp") || it.name.endsWith(".anibox-old")) }
                ?.forEach { it.delete() }
            for (n in OWN_DIRS) {
                val d = File(dir, n)
                if (!d.isDirectory || !inside(d)) continue
                // files, then the folders under it (a folder is only deleted when empty)
                d.walkBottomUp().forEach { f -> if (f != d && inside(f)) f.delete() }
                d.delete()
            }
            if (dir.list()?.isEmpty() == true) dir.delete()
            return if (dir.exists()) dir.list()?.size ?: 0 else 0
        }
    }

    // -- the server and the puller ------------------------------------------------------------------------------------

    /** Starts the `sync` server and the puller (once, at app start). */
    fun start() {
        if (server != null) return
        val s = try {
            LinkSync.Server(link.syncToken) { if (link.on) sync.ownDir() else null }
        } catch (e: IOException) {
            DebugLog.w("sync", "The Sync folder can't be offered over AniBox Link", e)
            return
        }
        server = s
        link.syncServer = { if (link.on && sync.ownDir() != null) s.address else null }
        scope.launch {
            while (isActive) {
                delay(10_000)
                try { pullDue() } catch (e: Exception) { DebugLog.w("sync", "Linked devices' Sync folders not read this time", e) }
            }
        }
    }

    /**
     * When a linked device offering `sync` connects, and every 5 minutes while it stays connected: its new and changed
     * files come here. Never writes on the other device.
     */
    /** 0.66.0 (risk check R4): the held-back library.json and the last library.json copies (never in the Sync folder). */
    private val heldDir: File get() = File(app.filesDir, "link-held")

    /** 0.66.0 (risk check R4): Take it / Keep mine; then a sync, so the other devices learn it. */
    suspend fun answerHeld(take: Boolean): Boolean {
        val own = sync.ownDir() ?: return false
        val ok = sync.exclusive { runCatching { LinkSync.answerHeld(heldDir, own, take) }.getOrDefault(false) }
        link.held.value = LinkSync.held(heldDir)
        if (ok) scope.launch { runCatching { sync.sync() } }
        return ok
    }

    private suspend fun pullDue() {
        val own = sync.ownDir() ?: return
        val peers = link.syncPeers()
        val before = seen
        seen = peers.map { it.first }.toSet()
        var changed = false
        for ((hex, name) in peers) {
            val now = System.currentTimeMillis()
            if (hex in before && now - (lastPull[hex] ?: 0L) < LinkSync.EVERY_MS) continue
            lastPull[hex] = now
            val port = link.syncPort(hex) ?: continue
            val stage = File(File(app.filesDir, "link-sync"), hex)
            try {
                val (listing, n) = LinkSync.fetch(LinkSync.Client(port), stage, own)
                val me = home.deviceName()
                val r = sync.exclusive {
                    LinkSync.apply(stage, own, listing.library, n, LinkSync.hasLibrary(listing), keep = heldDir, peer = name) { s ->
                        s.optString("host").equals(me, ignoreCase = true) || LocalDrives.root(s.optString("share")) != null
                    }
                }
                link.held.value = LinkSync.held(heldDir) // 0.66.0 (risk check R4)
                if (r.changed) DebugLog.i("sync", "From $name over AniBox Link: ${r.fetched} file(s) fetched, ${r.counts}" + if (r.tookLibraryId) ", library id taken" else "")
                changed = changed || r.changed
            } catch (e: IOException) {
                DebugLog.w("sync", "$name's Sync folder couldn't be read over AniBox Link", e)
                lastPull[hex] = now - LinkSync.EVERY_MS + 30_000 // 0.64.4: tried again in half a minute, not in 5
            }
        }
        if (changed) sync.sync()
    }

    // -- Change…: moving the folder -------------------------------------------------------------------------------------

    /** The places Change… offers in this device's own storage: (folder the AniBox Sync folder goes in, is a memory card). */
    fun ownPlaces(): List<Pair<File, Boolean>> {
        val dirs = runCatching { app.getExternalFilesDirs(null).filterNotNull() }.getOrDefault(emptyList())
        val out = ArrayList<Pair<File, Boolean>>()
        dirs.forEachIndexed { i, d -> out += d to (i > 0) }
        if (out.isEmpty()) out += app.filesDir to false
        return out
    }

    /**
     * Moves the Sync folder into `<parent>/AniBox Sync` (or [parent] itself when it is called that): copies every file,
     * checks the sizes, switches over, then deletes the old copies of exactly the files copied (only inside the old
     * AniBox Sync folder of this device; a shared folder elsewhere is copied from, never deleted from). Anything fails:
     * the old one stays. Returns what to show.
     */
    suspend fun moveTo(parent: File, keepOld: Boolean = false): String {
        val t = settings.target
        val newDir = if (parent.name.equals(SyncTarget.SYNC_DIR, ignoreCase = true)) parent else File(parent, SyncTarget.SYNC_DIR)
        val oldDir = sync.ownDir()
        val oldPlace = t?.display.orEmpty()
        fun failed(why: String) = Txt.sOr(R.string.sync_move_failed, "Nothing was moved (%1\$s). Your Sync folder stays at %2\$s.", why, oldPlace)
        if (oldDir != null) {
            val o = oldDir.canonicalPath
            val n = newDir.canonicalPath
            if (o == n) return Txt.sOr(R.string.sync_move_same, "Your Sync folder is there already.")
            if (n.startsWith("$o/")) return Txt.sOr(R.string.sync_move_inside, "Pick a place outside your Sync folder.")
        }
        val outcome = try {
            sync.exclusive { copyInto(t, oldDir, newDir) }
        } catch (e: Exception) {
            DebugLog.w("sync", "Moving the Sync folder failed", e)
            return failed(e.message ?: e.javaClass.simpleName)
        }
        // switch over: a folder on one of this device's drives keeps its share (older devices can still open it)
        val volume = LocalDrives.volumes().firstOrNull { v -> newDir.absolutePath.startsWith(v.absolutePath + "/") }
        val target = if (volume != null) {
            LocalDrives.targetAt(volume, newDir, home.deviceName(), home.shareName(volume), home.ownAddress(), home.ownTailscale())
        } else SyncTarget.here(newDir)
        sync.connectLocal(target)
        settings.syncMovedTo = newDir.absolutePath // 0.53.0: Reset to clean install offers to remove it there
        DebugLog.i("sync", "The Sync folder was moved (${outcome.size} file(s))")
        // the old copies of exactly the files copied, only inside the old AniBox Sync folder on this device
        val left = if (oldDir != null && !keepOld) deleteOld(oldDir, outcome) else 0
        link.aboutChanged()
        scope.launch { sync.sync() }
        val moved = Txt.sOr(R.string.sync_moved, "Moved: your Sync folder is now %1\$s.", target.display)
        return if (left > 0) moved + " " + Txt.sOr(R.string.sync_move_left, "Moved, but %1\$d old file(s) couldn't be deleted from %2\$s. You can delete them yourself.", left, oldPlace) else moved
    }

    /**
     * 0.54.0 (uninstall follow-ups, point 1): Settings → Sync folder → Move into this device's storage, for a Sync folder
     * outside it (a drive, or a shared folder an install from before 0.52 uses). The same move as Change…; the old
     * copies are deleted only when this device moved the folder there itself ([AppSettings.syncMovedTo]): other devices
     * that still use the old folder keep their copy.
     */
    suspend fun moveIntoOwn(): String =
        moveTo(defaultDir(app), keepOld = movedOutside(app, settings, sync.ownDir()) == null)

    /** 0.54.0: the Sync folder in use is outside this device's own storage. */
    fun outside(): Boolean = sync.isOutside { insideAppStorage(app, it) }

    /** Every file of the old folder into [newDir]; returns the relative paths that are there now. Throws on any failure. */
    private fun copyInto(t: SyncTarget?, oldDir: File?, newDir: File): List<String> {
        if (!newDir.isDirectory && !newDir.mkdirs()) throw IOException(Txt.sOr(R.string.home_err_cant_write, "AniBox couldn't make a folder on this drive. Allow AniBox all files access in Android's settings, then try again."))
        if (oldDir == null) {
            // a shared folder on another device: copied with the mirror rules (one way), nothing deleted there
            if (t != null) Mirror.mirror(sync.folderFor(t), FileSyncFolder(newDir), oneWay = true)
            return emptyList()
        }
        val files = oldDir.walkTopDown().filter { it.isFile && !SKIP.matches(it.name) }.map { it.relativeTo(oldDir).invariantSeparatorsPath }.toList()
        val made = ArrayList<File>()
        try {
            for (rel in files) {
                val src = File(oldDir, rel)
                val dst = File(newDir, rel)
                dst.parentFile?.mkdirs()
                if (dst.exists()) {
                    if (!dst.isFile) throw IOException("$rel is a folder there")
                    joinExisting(rel, src, dst)
                    continue
                }
                val tmp = File(dst.parentFile, ".${dst.name}.anibox-move.tmp")
                src.inputStream().use { i -> FileOutputStream(tmp).use { o -> i.copyTo(o); o.fd.sync() } }
                if (tmp.length() != src.length() || !tmp.renameTo(dst)) { tmp.delete(); throw IOException("$rel couldn't be copied") }
                made += dst
                dst.setLastModified(src.lastModified())
                if (dst.length() != src.length()) throw IOException("$rel has the wrong size")
            }
        } catch (e: IOException) {
            made.forEach { it.delete() } // only what this move made; the old folder is untouched
            throw e
        }
        return files
    }

    /**
     * A file both places have (the new place is a Sync folder already): journals are joined, library.json and the
     * others: the newer one wins, sync-id.json: the new place keeps its own.
     */
    private fun joinExisting(rel: String, src: File, dst: File) {
        val a = src.readBytes()
        val b = dst.readBytes()
        if (a.contentEquals(b) || rel == Mirror.SYNC_ID) return
        val journal = (rel.startsWith("progress/") || rel.startsWith("decisions/")) && rel.endsWith(".jsonl") && rel != "progress/pc.jsonl"
        val data = when {
            journal -> Mirror.mergeJournal(a, b, src.lastModified() >= dst.lastModified())
            src.lastModified() > dst.lastModified() -> a
            else -> return
        }
        val tmp = File(dst.parentFile, ".${dst.name}.anibox-move.tmp")
        FileOutputStream(tmp).use { it.write(data); it.fd.sync() }
        if (!tmp.renameTo(dst)) {
            tmp.delete()
            throw IOException("$rel couldn't be written")
        }
    }

    /** Deletes the old copies of [rels] inside [oldDir] (an "AniBox Sync" folder) only; returns how many stayed. */
    private fun deleteOld(oldDir: File, rels: List<String>): Int {
        if (!oldDir.name.equals(SyncTarget.SYNC_DIR, ignoreCase = true)) return rels.size
        val base = oldDir.canonicalPath + "/"
        var left = 0
        for (rel in rels) {
            val f = File(oldDir, rel)
            val inside = runCatching { f.canonicalPath.startsWith(base) }.getOrDefault(false)
            if (!inside || (f.exists() && !f.delete())) left++
        }
        // only the folders that held copied files and are empty now, then the old AniBox Sync folder when nothing is left
        val dirs = rels.mapNotNull { File(oldDir, it).parentFile }.distinct().filter { it != oldDir }.sortedByDescending { it.path.length }
        for (d in dirs) if (runCatching { d.canonicalPath.startsWith(base) }.getOrDefault(false) && d.list()?.isEmpty() == true) d.delete()
        if (oldDir.list()?.isEmpty() == true) oldDir.delete()
        return left
    }
}
