package io.github.patschgoo.anibox.debug

import android.content.Context
import android.content.Intent
import java.io.File
import java.security.KeyStore

/**
 * Reset to clean install (0.45.0, map I44). [request] leaves a mark and starts AniBox again; [applyPending] runs
 * first thing in `AniBoxApp.onCreate`, before anything opens a file, and wipes AniBox's own storage like Android's
 * "Clear storage": settings, library, progress, sign-ins, link key, caches, logs and its Keystore keys. Downloads
 * stay when asked. Nothing outside this app's own storage is touched by the wipe (videos, a shared Sync folder, other
 * devices); 0.53.0: the screen first tells the linked devices (Leave the link) and removes a Sync folder moved to a
 * drive, each only when ticked (ui/CleanResetUi.kt), and [request] gives back the folders picked with Android's folder
 * picker and clears the TV home screen's Continue watching row.
 *
 * 0.53.0 (clean uninstall, user 2026-12-04): [guardRestored] runs right after [applyPending]. AniBox is out of every
 * backup now (allowBackup="false", backup rules exclude everything), but should a backup or a device transfer still
 * bring data back, a new install would carry the old Sync folder, link and settings. The install marker in
 * `noBackupFilesDir` (never backed up) tells a real install from restored data.
 */
object CleanReset {
    private const val MARK = "reset-pending"
    /** 0.53.0: written on the first start of an install; never in a backup, so restored data comes without it. */
    const val INSTALLED = "installed"
    const val KEEP = "keep-downloads"
    private const val DOWNLOADS = "downloads"

    /** What [guardRestored] found: the marker was there, a fresh install, an existing install (update), restored data. */
    enum class Start { MARKED, FRESH, EXISTING, RESTORED }

    fun request(context: Context, keepDownloads: Boolean) {
        File(context.noBackupFilesDir, MARK).writeText(if (keepDownloads) KEEP else "all")
        DebugLog.i("reset", "Reset to clean install asked for (keep downloads: $keepDownloads)")
        releaseOutside(context)
        restart(context)
    }

    /**
     * 0.53.0: what Android keeps for AniBox outside its own storage, given back: the folders picked with Android's
     * folder picker (Share my files) and the TV home screen's Continue watching row. Never throws.
     */
    fun releaseOutside(context: Context) {
        try {
            val cr = context.contentResolver
            for (p in cr.persistedUriPermissions) {
                val flags = (if (p.isReadPermission) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
                    (if (p.isWritePermission) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
                if (flags != 0) runCatching { cr.releasePersistableUriPermission(p.uri, flags) }
            }
        } catch (e: Exception) {
            DebugLog.w("reset", "Folder permissions not given back", e)
        }
        runCatching { io.github.patschgoo.anibox.tv.WatchNext.clear(context) }
    }

    /** Wipes when a reset was asked for. Returns true when it did. Never throws. */
    fun applyPending(context: Context): Boolean {
        val mark = File(context.noBackupFilesDir, MARK)
        if (!mark.isFile) return false
        val keep = runCatching { mark.readText().trim() == KEEP }.getOrDefault(false)
        wipe(context, keep)
        mark.delete()
        return true
    }

    /**
     * 0.53.0: the first start of an install. Restored data (prefs or files, but no marker and none of the files a backup
     * never held) is wiped with nothing kept; then the marker is written and AniBox starts fresh (OwnSync.ensure, setup).
     * Migration: an install from before 0.53.0 has no marker, but it has `identity.xml` with this device's nearby id
     * (never backed up): only the marker is written then, nothing is wiped. Runs before anything opens a file (only
     * reads files, never SharedPreferences, which would cache what is wiped). Never throws.
     */
    fun guardRestored(context: Context): Start {
        val marker = File(context.noBackupFilesDir, INSTALLED)
        return try {
            val externals = runCatching { context.getExternalFilesDirs(null).filterNotNull() }.getOrDefault(emptyList())
            val start = startKind(context.dataDir, context.filesDir, externals, marker)
            if (start == Start.RESTORED) wipe(context, keepDownloads = false)
            if (start != Start.MARKED) {
                marker.parentFile?.mkdirs()
                marker.writeText("${System.currentTimeMillis() / 1000}\n")
            }
            start
        } catch (_: Exception) {
            Start.MARKED // a guard that can't read never wipes
        }
    }

    /** [guardRestored]'s decision, on plain folders (the tests). */
    internal fun startKind(dataDir: File, filesDir: File, externals: List<File>, marker: File): Start {
        if (marker.isFile) return Start.MARKED
        val prefs = File(dataDir, "shared_prefs")
        fun has(name: String) = File(prefs, name).isFile
        fun holds(name: String, vararg keys: String): Boolean {
            val f = File(prefs, name)
            val text = if (f.isFile) runCatching { f.readText() }.getOrDefault("") else ""
            return keys.any { text.contains("name=\"$it\"") }
        }
        // Never in a backup (identity.xml since 0.42.0, settings.xml before it, link.xml, device.json, signin.json):
        // only an install that ran here has them
        // 0.60.0 (review B18): an install that never linked may have none of them, but its watched progress and its
        // library copy are there: wiping those would lose real data (and AniBox has been out of every backup since 0.53.0)
        val existing = holds("identity.xml", "nearby_id", "share_key") || holds("settings.xml", "nearby_id") ||
            has("link.xml") || File(filesDir, "device.json").isFile || File(filesDir, "signin.json").isFile ||
            File(filesDir, "progress").listFiles()?.isNotEmpty() == true ||
            filesDir.listFiles()?.any { it.name.startsWith("library") } == true
        if (existing) return Start.EXISTING
        val data = (prefs.listFiles()?.isNotEmpty() == true) ||
            (File(dataDir, "databases").listFiles()?.isNotEmpty() == true) ||
            (filesDir.listFiles()?.any { !isSystemFile(it.name) } == true) ||
            externals.any { it.listFiles()?.isNotEmpty() == true }
        return if (data) Start.RESTORED else Start.FRESH
    }

    /** Files Android's own libraries write there (the profile installer), not AniBox's. */
    private fun isSystemFile(name: String): Boolean = name.startsWith("profileinstaller") || name.startsWith("profileInstalled")

    /** What [applyPending] removes; [keepDownloads] spares the `downloads` folder (each download holds its own index). */
    internal fun wipe(context: Context, keepDownloads: Boolean) {
        val data = context.dataDir
        val spare: (File) -> Boolean = { keepDownloads && it.name == DOWNLOADS }
        clear(context.filesDir, spare)
        clear(context.cacheDir)
        clear(context.codeCacheDir)
        clear(File(data, "shared_prefs"))
        clear(File(data, "databases"))
        clear(File(data, "app_webview"))
        context.getExternalFilesDirs(null).filterNotNull().forEach { clear(it, spare) }
        context.externalCacheDirs.filterNotNull().forEach { clear(it) }
        // 0.53.0: the install marker stays (a reset that kept downloads is no restored install)
        clear(context.noBackupFilesDir) { it.name == MARK || it.name == INSTALLED }
        try { // passwords and tokens were sealed with these: without them nothing old can be read anyway
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            ks.aliases().toList().forEach { runCatching { ks.deleteEntry(it) } }
        } catch (_: Exception) {
        }
    }

    internal fun clear(dir: File?, spare: (File) -> Boolean = { false }) {
        dir?.listFiles()?.forEach { if (!spare(it)) it.deleteRecursively() }
    }

    /** A fresh AniBox: the launcher's start screen in a new task, then this process ends. The new process runs [applyPending]. */
    private fun restart(context: Context) {
        val pm = context.packageManager
        val launch = pm.getLaunchIntentForPackage(context.packageName) ?: pm.getLeanbackLaunchIntentForPackage(context.packageName)
        DebugLog.files() // waits until the line is on disk
        launch?.component?.let { context.startActivity(Intent.makeRestartActivityTask(it)) }
        Runtime.getRuntime().exit(0)
    }
}
