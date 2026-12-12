package io.github.patschgoo.anibox.data

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import io.github.patschgoo.anibox.BuildConfig
import io.github.patschgoo.anibox.debug.DebugLog
import java.io.File

/**
 * 0.80.0 (user: "How to clean up old downloads, like updates from any box on Shield", then "Yes" to AniBox doing it):
 * old update files.
 *
 * - AniBox's own updater keeps the download in its cache (`cache/update/AniBox.apk`, with `version.txt` since 0.80.0).
 *   At every start it is removed unless it is a newer version that isn't installed yet, so after an update nothing stays.
 * - Settings → Tools and fixes → Old update files also lists AniBox and CastApp APKs in the Download folder (where
 *   Downloader and browsers put them, also Download/AniBox), only when this exact app or a newer one is installed
 *   already. Other apps' files are never listed: the file's own package name is read, not only its name. Removed only
 *   with the button; needs All files access (Android 11+) to see Download at all.
 */
object UpdateFiles {
    /** Packages whose downloaded APKs may be listed. */
    val OURS = setOf(
        BuildConfig.APPLICATION_ID, "io.github.patschgoo.anibox", "io.github.patschgoo.castapp", "io.github.patschgoo.castapp.debug",
    )

    /** "AniBox.apk", "AniBox-0.79.0.apk", "AniBox-0.79.0 (1).apk", "CastApp-wear-4.11.0.apk", "castapp.apk". */
    private val NAME = Regex("^(anibox|castapp)[a-z0-9 ._()+-]*\\.apk$", RegexOption.IGNORE_CASE)

    fun nameLooksOurs(name: String): Boolean = NAME.matches(name)

    /** The cached download stays only when it is a version newer than the one running ([saved] = its version.txt). */
    fun keepCached(saved: String?, current: String): Boolean = !saved.isNullOrBlank() && AppUpdate.newer(saved.trim(), current)

    /** A downloaded APK of [pkg] is no longer needed when that app is installed at its version or newer. */
    fun removable(pkg: String?, fileCode: Long, installedCode: Long?): Boolean =
        pkg != null && pkg in OURS && installedCode != null && installedCode >= fileCode

    data class Item(val file: File, val name: String, val size: Long, val inDownload: Boolean)

    fun cacheDir(context: Context) = File(context.cacheDir, "update")

    /** At start (nothing downloads yet): removes the cached update unless it's newer than this version. Returns bytes freed. */
    fun cleanAtStart(context: Context, current: String = BuildConfig.VERSION_NAME): Long {
        val dir = cacheDir(context)
        val files = dir.listFiles().orEmpty()
        if (files.isEmpty()) return 0
        val saved = runCatching { File(dir, VERSION_FILE).readText() }.getOrNull()
        if (keepCached(saved, current) && File(dir, UpdateCheck.APK).isFile) return 0
        val freed = files.sumOf { it.length() }
        files.forEach { it.delete() }
        DebugLog.i("update", "Removed the old update download (${freed / 1024} KB; it was ${saved?.trim() ?: "an older version"})")
        return freed
    }

    /** Everything the button would remove. Call off the main thread. */
    fun find(context: Context): List<Item> {
        val out = ArrayList<Item>()
        val dir = cacheDir(context)
        val saved = runCatching { File(dir, VERSION_FILE).readText() }.getOrNull()
        val busy = updateBusy?.invoke() ?: false // a running download writes AniBox.apk.part: left alone
        val waiting = keepCached(saved, BuildConfig.VERSION_NAME) && File(dir, UpdateCheck.APK).isFile // newer, not installed yet
        if (!busy && !waiting) dir.listFiles().orEmpty().filter { it.isFile }.forEach { out += Item(it, it.name, it.length(), false) }
        if (canReadDownload()) {
            @Suppress("DEPRECATION")
            val down = runCatching { Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS) }.getOrNull() ?: return out
            for (folder in listOf(down, File(down, "AniBox"))) {
                for (f in folder.listFiles().orEmpty()) {
                    if (!f.isFile || !nameLooksOurs(f.name)) continue
                    if (downloadedApkDone(context, f)) out += Item(f, f.name, f.length(), true)
                }
            }
        }
        return out
    }

    /** Removes [items]; returns the bytes freed. */
    fun remove(items: List<Item>): Long {
        var freed = 0L
        for (i in items) {
            val n = i.file.length()
            if (i.file.delete()) freed += n else DebugLog.w("update", "Couldn't remove ${i.name}")
        }
        DebugLog.i("update", "Old update files: ${items.size} removed, ${freed / 1024} KB freed")
        return freed
    }

    /** Whether this app may read the Download folder (Android 11+: All files access). False when Android can't say. */
    fun canReadDownload(): Boolean =
        runCatching { if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager() else true }.getOrDefault(false)

    @Suppress("DEPRECATION")
    private fun downloadedApkDone(context: Context, f: File): Boolean = try {
        val pm = context.packageManager
        val info = pm.getPackageArchiveInfo(f.path, 0)
        val pkg = info?.packageName
        val fileCode = info?.let { if (Build.VERSION.SDK_INT >= 28) it.longVersionCode else it.versionCode.toLong() } ?: Long.MAX_VALUE
        val installed = pkg?.let {
            try {
                val i = pm.getPackageInfo(it, 0)
                if (Build.VERSION.SDK_INT >= 28) i.longVersionCode else i.versionCode.toLong()
            } catch (_: PackageManager.NameNotFoundException) {
                null
            }
        }
        removable(pkg, fileCode, installed)
    } catch (e: Exception) {
        false
    }

    /** Set by [AppUpdate]: true while it downloads. */
    @Volatile var updateBusy: (() -> Boolean)? = null

    const val VERSION_FILE = "version.txt"
}
