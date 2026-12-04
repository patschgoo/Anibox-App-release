package io.github.patschgoo.anibox.debug

import android.content.Context
import android.content.Intent
import java.io.File
import java.security.KeyStore

/**
 * Reset to clean install (0.45.0, map I44). [request] leaves a mark and starts AniBox again; [applyPending] runs
 * first thing in `AniBoxApp.onCreate`, before anything opens a file, and wipes AniBox's own storage like Android's
 * "Clear storage": settings, library, progress, sign-ins, link key, caches, logs and its Keystore keys. Downloads
 * stay when asked. Nothing outside this app's own storage is touched (videos, the Sync folder, other devices).
 */
object CleanReset {
    private const val MARK = "reset-pending"
    const val KEEP = "keep-downloads"
    private const val DOWNLOADS = "downloads"

    fun request(context: Context, keepDownloads: Boolean) {
        File(context.noBackupFilesDir, MARK).writeText(if (keepDownloads) KEEP else "all")
        DebugLog.i("reset", "Reset to clean install asked for (keep downloads: $keepDownloads)")
        restart(context)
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
        clear(context.noBackupFilesDir) { it.name == MARK }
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
