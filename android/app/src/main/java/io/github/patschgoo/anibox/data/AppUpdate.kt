package io.github.patschgoo.anibox.data

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import io.github.patschgoo.anibox.BuildConfig
import io.github.patschgoo.anibox.debug.DebugLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Where the app's update stands (Settings → About). */
data class UpdateState(
    val checking: Boolean = false,
    /** A newer version on GitHub ("0.9.1"), or "". */
    val newer: String = "",
    val downloading: Boolean = false,
    val percent: Int = 0,
    /** The downloaded file, ready for Android's installer. */
    val ready: File? = null,
    val error: String? = null,
)

/**
 * Updates inside the app: the newest release of the public release repository (the same file Downloader fetches,
 * releases/latest/download/AniBox.apk). Only the version is looked up (GitHub's redirect names it), nothing is sent.
 * Android's own installer does the rest, and it only takes a file signed with the same key as this app.
 */
class AppUpdate(private val context: Context, private val settings: AppSettings, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow(UpdateState(newer = settings.updateSeen.takeIf { newer(it, BuildConfig.VERSION_NAME) }.orEmpty()))
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private val dir get() = File(context.cacheDir, "update")

    /** Looks once a day by itself (when the app opens). */
    fun checkIfDue() {
        if (System.currentTimeMillis() - settings.updateChecked < DAY_MS) return
        check()
    }

    fun check() {
        if (_state.value.checking || _state.value.downloading) return
        _state.value = _state.value.copy(checking = true, error = null)
        scope.launch {
            val found = withContext(Dispatchers.IO) { latest() }
            settings.updateChecked = System.currentTimeMillis()
            if (found == null) {
                _state.value = _state.value.copy(checking = false, error = ERR_CHECK)
                return@launch
            }
            settings.updateSeen = found
            _state.value = _state.value.copy(checking = false, newer = if (newer(found, BuildConfig.VERSION_NAME)) found else "")
            DebugLog.i("update", "Newest release: $found (this is ${BuildConfig.VERSION_NAME})")
        }
    }

    /** Downloads the newest APK, then opens Android's installer. */
    fun install() {
        val s = _state.value
        if (s.downloading) return
        s.ready?.takeIf { it.isFile }?.let { openInstaller(it); return }
        _state.value = s.copy(downloading = true, percent = 0, error = null)
        scope.launch {
            val file = withContext(Dispatchers.IO) {
                try {
                    download { p -> _state.value = _state.value.copy(percent = p) }
                } catch (e: IOException) {
                    DebugLog.w("update", "Download failed", e)
                    null
                }
            }
            _state.value = _state.value.copy(downloading = false, ready = file, error = if (file == null) ERR_DOWNLOAD else null)
            file?.let { openInstaller(it) }
        }
    }

    private fun latest(): String? = try {
        val c = URL(APK_URL).openConnection() as HttpURLConnection
        c.instanceFollowRedirects = false
        c.requestMethod = "HEAD"
        c.connectTimeout = 10_000
        c.readTimeout = 10_000
        c.setRequestProperty("User-Agent", "AniBox for Android ${BuildConfig.VERSION_NAME}")
        try {
            c.responseCode
            versionIn(c.getHeaderField("Location").orEmpty())
        } finally {
            c.disconnect()
        }
    } catch (e: IOException) {
        DebugLog.w("update", "Couldn't look for a new version", e)
        null
    }

    private fun download(progress: (Int) -> Unit): File? {
        dir.mkdirs()
        dir.listFiles()?.forEach { it.delete() }
        val part = File(dir, "AniBox.apk.part")
        val c = URL(APK_URL).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 60_000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "AniBox for Android ${BuildConfig.VERSION_NAME}")
        try {
            if (c.responseCode != 200) throw IOException("GitHub answered ${c.responseCode}.")
            val total = c.contentLengthLong
            if (total > MAX_BYTES) throw IOException("The download is bigger than expected.")
            c.inputStream.use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(256 * 1024)
                    var got = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        got += n
                        if (got > MAX_BYTES) throw IOException("The download is bigger than expected.")
                        if (total > 0) progress((got * 100 / total).toInt())
                    }
                }
            }
            if (total > 0 && part.length() != total) throw IOException("The download stopped early.")
        } finally {
            c.disconnect()
        }
        val apk = File(dir, "AniBox.apk")
        if (!part.renameTo(apk)) throw IOException("Couldn't keep the download.")
        // A quick look that it is an Android app (a zip file) before handing it on.
        val head = apk.inputStream().use { val b = ByteArray(2); it.read(b); b }
        if (head[0] != 'P'.code.toByte() || head[1] != 'K'.code.toByte()) { apk.delete(); throw IOException("The download isn't an app.") }
        return apk
    }

    private fun openInstaller(apk: File) {
        if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
            // Android asks once whether AniBox may install updates ("Install unknown apps").
            try {
                context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:" + context.packageName))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                _state.value = _state.value.copy(error = ERR_ALLOW)
                return
            } catch (_: ActivityNotFoundException) {
            }
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.debug.files", apk)
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(i)
        } catch (e: ActivityNotFoundException) {
            DebugLog.w("update", "No installer for the update", e)
            _state.value = _state.value.copy(error = ERR_DOWNLOAD)
        }
    }

    companion object {
        const val APK_URL = "https://github.com/patschgoo/Anibox-App-release/releases/latest/download/AniBox.apk"
        const val DAY_MS = 20L * 3600 * 1000
        const val MAX_BYTES = 300L * 1024 * 1024
        const val ERR_CHECK = "check"
        const val ERR_DOWNLOAD = "download"
        const val ERR_ALLOW = "allow"

        /** "0.9.1" from GitHub's redirect ".../releases/download/v0.9.1/AniBox.apk", or null. */
        fun versionIn(location: String): String? = Regex("/download/v([0-9][0-9A-Za-z.+-]*)/").find(location)?.groupValues?.get(1)

        /** True when [a] is a newer version than [b] (numbers compared part by part; "0.10.0" > "0.9.3"). */
        fun newer(a: String, b: String): Boolean {
            if (a.isEmpty()) return false
            val x = a.split('.', '-').map { it.toIntOrNull() ?: 0 }
            val y = b.split('.', '-').map { it.toIntOrNull() ?: 0 }
            for (i in 0 until maxOf(x.size, y.size)) {
                val d = (x.getOrNull(i) ?: 0) - (y.getOrNull(i) ?: 0)
                if (d != 0) return d > 0
            }
            return false
        }
    }
}
