package io.github.patschgoo.anibox.data

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import io.github.patschgoo.anibox.BuildConfig
import io.github.patschgoo.anibox.debug.DebugLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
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
    /** 0.83.0: Settings → Updates → Install updates by themselves. */
    val auto: Boolean = true,
    /** 0.83.0: the version that went in by itself (shown once it runs), or "". */
    val autoDone: String = "",
    /** 0.83.0: Android's own words when it didn't install the update. */
    val detail: String = "",
    /** Decision 1 A: the Device test (10 steps) runs here, so nothing new goes in by itself (Update stays a click away). */
    val paused: Boolean = false,
    /** 0.88.0: Android lets AniBox install apps ("Install unknown apps"); without it no update goes in by itself. */
    val mayInstall: Boolean = true,
)

/**
 * Updates inside the app: the newest release of the public release repository (the same file Downloader fetches,
 * releases/latest/download/AniBox.apk; each release also has it as AniBox-<version>.apk, which is downloaded first). Only the version is looked up (GitHub's redirect names it), nothing is sent.
 * Before Android's installer gets the file, two things are checked ([UpdateCheck]): its SHA-256 is the one the
 * release published next to it (AniBox.apk.sha256), and it is signed with the key of the AniBox installed here.
 */
class AppUpdate(private val context: Context, private val settings: AppSettings, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow(UpdateState(
        newer = settings.updateSeen.takeIf { newer(it, BuildConfig.VERSION_NAME) }.orEmpty(),
        auto = settings.autoUpdate,
        autoDone = settings.updateAutoDone.takeIf { it == BuildConfig.VERSION_NAME }.orEmpty(),
        paused = settings.deviceTestPaused,
    ))
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private val dir get() = File(context.cacheDir, "update")

    init {
        // 0.80.0: the update that was just installed (or an older one) doesn't stay in the cache; a newer one that
        // wasn't installed yet does. Nothing downloads at this moment, so a half download goes too.
        UpdateFiles.updateBusy = { _state.value.downloading }
        scope.launch(Dispatchers.IO) { runCatching { UpdateFiles.cleanAtStart(context) } }
    }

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

    /** 0.83.0: the switch "Install updates by themselves" (plans or stops the background checks). */
    fun setAuto(on: Boolean) {
        settings.autoUpdate = on
        _state.value = _state.value.copy(auto = on)
        UpdateJob.schedule(context, on)
    }

    /**
     * Decision 1 A (audit PROD-002): the Device test (10 steps) was opened. Automatic updates wait until dt10 is
     * answered or [resumeAfterTest]; only the first opening starts a pause ([again]: Start over starts a new one).
     */
    fun pauseForTest(again: Boolean = false) {
        if (!again && settings.deviceTestSince > 0L) return
        settings.deviceTestEnded = 0L
        settings.deviceTestSince = System.currentTimeMillis() / 1000
        _state.value = _state.value.copy(paused = true)
        DebugLog.i("update", "Device test started on ${BuildConfig.VERSION_NAME}: automatic updates wait until dt10 is answered")
    }

    /** dt10 answered, or the user pressed Resume updates: automatic updates go on. */
    fun resumeAfterTest(why: String) {
        if (!settings.deviceTestPaused) return
        settings.deviceTestEnded = System.currentTimeMillis() / 1000
        _state.value = _state.value.copy(paused = false)
        DebugLog.i("update", "Automatic updates go on again ($why)")
    }

    /** 0.83.0: Android said no ([SelfInstallReceiver]): said under the button; the next tap opens Android's installer screen instead. */
    fun installFailed(status: Int, message: String) {
        viewNext = true
        settings.updateAutoPending = ""
        _state.value = _state.value.copy(error = ERR_INSTALL, detail = message.take(200))
    }

    @Volatile private var viewNext = false

    /**
     * 0.83.0: one round of the automatic update ([UpdateJob], every few hours on Wi-Fi or cable): look, download a
     * newer version (checked like the button's), and hand it to Android while AniBox isn't in use. Android 12+ installs
     * it without a question; older Android (the Shield) shows its Install button the next time AniBox opens.
     */
    fun autoRound(done: () -> Unit): Job =
        scope.launch(Dispatchers.IO) {
            var stopped = false
            try {
                if (!settings.autoUpdate || settings.deviceTestPaused || _state.value.downloading) return@launch
                val found = latest() ?: return@launch
                settings.updateChecked = System.currentTimeMillis()
                settings.updateSeen = found
                if (!newer(found, BuildConfig.VERSION_NAME)) return@launch
                _state.value = _state.value.copy(newer = found)
                val apk = readyFor(found) ?: run {
                    _state.value = _state.value.copy(downloading = true, percent = 0, error = null)
                    try {
                        // audit CODE-006: the automatic round only downloads on Wi-Fi or cable; it stops when the
                        // job is stopped (Android: the network changed) or the network turns metered mid-way
                        download(stop = { !isActive || metered() }) { p -> _state.value = _state.value.copy(percent = p) }
                    } catch (e: Stopped) {
                        DebugLog.i("update", "Automatic update: download stopped (no Wi-Fi or cable any more); it goes on next time")
                        null
                    } catch (e: IOException) {
                        DebugLog.w("update", "Automatic update: download failed (${e.message})")
                        null
                    } finally {
                        _state.value = _state.value.copy(downloading = false)
                    }
                } ?: return@launch
                _state.value = _state.value.copy(ready = apk)
                val busy = InUse.busyReason(context)
                if (busy.isNotEmpty()) {
                    DebugLog.i("update", "Automatic update: $found is ready, waiting ($busy)")
                    return@launch
                }
                if (!allowed()) {
                    DebugLog.i("update", "Automatic update: $found is ready, but AniBox may not install apps yet (Install unknown apps)")
                    return@launch
                }
                if (!SelfInstall.silentPossible()) {
                    // Android 11 and older always ask: the question waits until AniBox is opened (onAppOpened)
                    DebugLog.i("update", "Automatic update: $found is ready; Android ${Build.VERSION.RELEASE} asks once when AniBox opens")
                    return@launch
                }
                if (!isActive) return@launch
                DebugLog.i("update", "Automatic update: installing $found")
                settings.updateAutoPending = found
                SelfInstall.install(context, apk)
            } catch (e: CancellationException) {
                stopped = true  // onStopJob: Android plans the job again itself, jobFinished isn't called
                throw e
            } catch (e: Exception) {
                DebugLog.w("update", "Automatic update failed", e)
            } finally {
                if (!stopped) done()
            }
        }

    /** The network in use costs by the byte (mobile data, a hotspot): an automatic download doesn't go on there. */
    private fun metered(): Boolean = runCatching {
        context.getSystemService(android.net.ConnectivityManager::class.java)?.isActiveNetworkMetered ?: false
    }.getOrDefault(false)

    /** An automatic download that was told to stop ([download]'s ``stop``). */
    private class Stopped : IOException("stopped")

    /**
     * 0.83.0: AniBox came on screen. A confirm screen that waited is shown; on Android 11 and older a downloaded
     * update is offered with Android's Install button (once a day per version), since it can't go in silently there.
     */
    fun onAppOpened(activity: android.app.Activity) {
        SelfInstall.showPending(activity)
        if (!settings.autoUpdate || settings.deviceTestPaused || SelfInstall.silentPossible()) return
        val version = _state.value.newer.ifEmpty { return }
        if (System.currentTimeMillis() - settings.updateAskedAt < DAY_MS && settings.updateAskedFor == version) return
        scope.launch(Dispatchers.IO) {
            val apk = readyFor(version) ?: return@launch
            if (!allowed()) return@launch
            settings.updateAskedFor = version
            settings.updateAskedAt = System.currentTimeMillis()
            settings.updateAutoPending = version
            try {
                SelfInstall.install(context, apk)
            } catch (e: Exception) {
                DebugLog.w("update", "Couldn't offer the update", e)
            }
        }
    }

    /** The downloaded APK of [version], still complete and signed like this app, or null. */
    private fun readyFor(version: String): File? {
        val apk = File(dir, "AniBox.apk")
        val v = runCatching { File(dir, UpdateFiles.VERSION_FILE).readText().trim() }.getOrNull()
        if (!apk.isFile || v != version || apk.length() < 1024) return null
        return if (key(apk) == UpdateCheck.Key.OTHER) null else apk
    }

    /** Looks again whether Android lets AniBox install updates (Settings shows it, also after coming back from Android's page). */
    fun lookAllowed() { _state.value = _state.value.copy(mayInstall = allowed()) }

    /** "Allow" under the switch: Android's page for it. Afterwards the next automatic round installs what's waiting. */
    fun allow() { if (!openAllowPage()) DebugLog.w("update", "This device has no page to allow installing apps") }

    private fun allowed(): Boolean = Build.VERSION.SDK_INT < 26 || context.packageManager.canRequestPackageInstalls()

    /** Downloads the newest APK, then hands it to Android's installer. */
    fun install() {
        val s = _state.value
        if (s.downloading) return
        s.ready?.takeIf { it.isFile }?.let { openInstaller(it); return }
        _state.value = s.copy(downloading = true, percent = 0, error = null)
        scope.launch {
            var refused: String? = null
            val file = withContext(Dispatchers.IO) {
                try {
                    download { p -> _state.value = _state.value.copy(percent = p) }
                } catch (e: Refused) {
                    DebugLog.w("update", "The update wasn't taken: ${e.message}")
                    refused = e.code
                    null
                } catch (e: IOException) {
                    DebugLog.w("update", "Download failed", e)
                    null
                }
            }
            _state.value = _state.value.copy(downloading = false, ready = file, error = if (file == null) refused ?: ERR_DOWNLOAD else null)
            file?.let { openInstaller(it) }
        }
    }

    /** The newest release's version, asked now (a few seconds; off the screen's thread), or null when GitHub didn't say. */
    fun latestNow(): String? = latest()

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

    /** The download was fine as a download, but it isn't installed ([code]: one of the ERR_ values). */
    private class Refused(val code: String, message: String) : IOException(message)

    /** A small text file (the checksum), or null when it isn't there. */
    private fun text(url: String): String? = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 20_000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "AniBox for Android ${BuildConfig.VERSION_NAME}")
        try {
            if (c.responseCode != 200) null else c.inputStream.use { input -> val b = ByteArray(4096); val n = input.read(b); if (n <= 0) "" else String(b, 0, n, Charsets.UTF_8) }
        } finally {
            c.disconnect()
        }
    } catch (e: IOException) {
        DebugLog.w("update", "Couldn't fetch the update's checksum", e)
        null
    }

    /** SHA-256 of every certificate [info] is signed with (with a rotated key, the earlier ones too). */
    @Suppress("DEPRECATION")
    private fun certs(info: android.content.pm.PackageInfo?): Set<String> {
        if (info == null) return emptySet()
        val signatures = (if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.let { s ->
            if (s.hasMultipleSigners()) s.apkContentsSigners else s.signingCertificateHistory
        } else null) ?: info.signatures
        return signatures.orEmpty().filterNotNull().mapTo(HashSet()) { UpdateCheck.sha256(it.toByteArray()) }
    }

    /** The key of the downloaded file against the key of the AniBox installed here. */
    @Suppress("DEPRECATION")
    private fun key(apk: File): UpdateCheck.Key = try {
        val pm = context.packageManager
        val mine = certs(pm.getPackageInfo(context.packageName, if (Build.VERSION.SDK_INT >= 28) android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES else android.content.pm.PackageManager.GET_SIGNATURES))
        // Some Android versions only tell a file's signers the old way: asked both ways.
        var theirs = if (Build.VERSION.SDK_INT >= 28) certs(pm.getPackageArchiveInfo(apk.path, android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES)) else emptySet()
        if (theirs.isEmpty()) theirs = certs(pm.getPackageArchiveInfo(apk.path, android.content.pm.PackageManager.GET_SIGNATURES))
        UpdateCheck.key(mine, theirs).also {
            DebugLog.i("update", "Signed with ${theirs.joinToString { c -> c.take(8) }.ifEmpty { "?" }}, this app with ${mine.joinToString { c -> c.take(8) }.ifEmpty { "?" }}: $it")
        }
    } catch (e: Exception) {
        DebugLog.w("update", "Couldn't compare the update's key", e)
        UpdateCheck.Key.UNKNOWN
    }

    private fun download(stop: () -> Boolean = { false }, progress: (Int) -> Unit): File? {
        dir.mkdirs()
        dir.listFiles()?.forEach { it.delete() }
        val part = File(dir, "AniBox.apk.part")
        // The file and its checksum come from the same release: the one "latest" points at right now.
        // Since 0.32.1 the APK carries the version in its name (AniBox-0.32.1.apk); the fixed AniBox.apk stays as well.
        val version = latest()
        var apkUrl: String? = null
        var published: String? = null
        for ((v, name) in UpdateCheck.candidates(version)) {
            val sum = text(UpdateCheck.fileUrl(v, "$name.sha256"))?.let { UpdateCheck.checksumIn(it, name) } ?: continue
            apkUrl = UpdateCheck.fileUrl(v, name)
            published = sum
            break
        }
        if (published == null || apkUrl == null) throw Refused(ERR_UNCHECKED, "no checksum for ${version ?: "the newest release"}")
        var digest = java.security.MessageDigest.getInstance("SHA-256")
        // 0.62.1 (the phone's log: "Software caused connection abort" three times in a row): a dropped connection
        // goes on where it stopped (HTTP Range), up to 4 more tries; a server that starts again from 0 is followed
        var got = 0L
        var total = -1L
        var tries = 0
        while (true) {
            if (stop()) throw Stopped()
            val c = URL(apkUrl).openConnection() as HttpURLConnection
            c.connectTimeout = 15_000
            c.readTimeout = 60_000
            c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", "AniBox for Android ${BuildConfig.VERSION_NAME}")
            if (got > 0) c.setRequestProperty("Range", "bytes=$got-")
            try {
                val code = c.responseCode
                val append = got > 0 && code == 206
                if (!append && code != 200) throw Refused(ERR_DOWNLOAD, "GitHub answered $code.")
                if (!append) {
                    got = 0L
                    digest = java.security.MessageDigest.getInstance("SHA-256")
                    total = c.contentLengthLong
                }
                if (total > MAX_BYTES) throw Refused(ERR_DOWNLOAD, "The download is bigger than expected.")
                c.inputStream.use { input ->
                    java.io.FileOutputStream(part, append).use { out ->
                        val buf = ByteArray(256 * 1024)
                        var chunks = 0
                        while (true) {
                            if (++chunks % 16 == 0 && stop()) throw Stopped()  // every 16 reads (a binder call each time)
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            digest.update(buf, 0, n)
                            got += n
                            if (got > MAX_BYTES) throw Refused(ERR_DOWNLOAD, "The download is bigger than expected.")
                            if (total > 0) progress((got * 100 / total).toInt())
                        }
                    }
                }
                if (total > 0 && got != total) throw IOException("The download stopped early.")
                break
            } catch (e: Refused) {
                throw e
            } catch (e: Stopped) {
                throw e
            } catch (e: IOException) {
                if (++tries > 4) throw e
                DebugLog.w("update", "Download interrupted at ${got / 1024} KB, going on (${e.javaClass.simpleName}: ${e.message})")
                Thread.sleep(2000L * tries)
            } finally {
                c.disconnect()
            }
        }
        if (total > 0 && part.length() != total) throw IOException("The download stopped early.")
        val actual = UpdateCheck.hex(digest.digest())
        if (!UpdateCheck.matches(published, actual)) {
            part.delete()
            throw Refused(ERR_CHECKSUM, "its SHA-256 is $actual, the release says $published")
        }
        val apk = File(dir, "AniBox.apk")
        if (!part.renameTo(apk)) throw IOException("Couldn't keep the download.")
        // 0.80.0: which version it is, so the next start keeps it only while it isn't installed yet
        version?.let { runCatching { File(dir, UpdateFiles.VERSION_FILE).writeText(it) } }
        // A quick look that it is an Android app (a zip file) before handing it on.
        val head = apk.inputStream().use { val b = ByteArray(2); it.read(b); b }
        if (head[0] != 'P'.code.toByte() || head[1] != 'K'.code.toByte()) { apk.delete(); throw IOException("The download isn't an app.") }
        // Another key than this app's: Android couldn't install it over this one. Said here, in plain words.
        if (key(apk) == UpdateCheck.Key.OTHER) { apk.delete(); throw Refused(ERR_KEY, "signed with another key than this app") }
        return apk
    }

    /**
     * Android asks once whether AniBox may install updates ("Install unknown apps"). 0.60.0 (review B5, as CastApp
     * 4.9.4): some TV boxes have no per-app page; their security settings hold "Unknown sources".
     */
    private fun openAllowPage(): Boolean {
        val pages = listOf(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:" + context.packageName)),
            Intent(Settings.ACTION_SECURITY_SETTINGS),
        )
        for (page in pages) {
            try {
                context.startActivity(page.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return true
            } catch (_: ActivityNotFoundException) {
            } catch (_: SecurityException) {
            }
        }
        return false
    }

    private fun openInstaller(apk: File) {
        if (!allowed() && openAllowPage()) {
            _state.value = _state.value.copy(error = ERR_ALLOW)
            return
        }
        // 0.83.0: straight to Android's PackageInstaller (no question on Android 12+ once AniBox installed itself); after
        // a failure Android's installer screen as before
        if (!viewNext) {
            try {
                SelfInstall.install(context, apk)
                return
            } catch (e: Exception) {
                DebugLog.w("update", "Android's PackageInstaller didn't take it; opening the installer screen", e)
            }
        }
        viewNext = false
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
        /** The download isn't the file the release published. */
        const val ERR_CHECKSUM = "checksum"
        /** The release's checksum file couldn't be fetched, so nothing was installed. */
        const val ERR_UNCHECKED = "unchecked"
        /** Signed with another key than the AniBox installed here. */
        const val ERR_KEY = "key"
        /** 0.83.0: Android didn't install it ([UpdateState.detail] has its words). */
        const val ERR_INSTALL = "install"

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
