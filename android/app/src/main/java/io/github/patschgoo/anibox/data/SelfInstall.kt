package io.github.patschgoo.anibox.data

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.Bundle
import io.github.patschgoo.anibox.BuildConfig
import io.github.patschgoo.anibox.MainActivity
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.graph
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * 0.83.0 (user, 9 Dec: "silent updates and automatic silent updates"): the update goes to Android's PackageInstaller
 * from inside the app, asking for "no user action" (Android 12+). Android then installs it without a question as long
 * as AniBox may update itself ([UPDATE_PACKAGES_WITHOUT_USER_ACTION]) and installed itself the last time; the first
 * update after the switch (AniBox came from Downloader or the browser) and every update on Android 11 and older (the
 * Shield) still show Android's Install button once ([SelfInstallReceiver] shows it, or a notification when AniBox
 * isn't on screen). The same way as the user's Image Sorter (patschgoo/ImageSorter AppUpdate.kt). Android checks the
 * signing key itself: an APK with another key is never installed over this one.
 */
object SelfInstall {
    const val ACTION_STATUS = "io.github.patschgoo.anibox.UPDATE_STATUS"
    const val CHANNEL = "updates"
    private const val NOTE_CONFIRM = 4401
    private const val NOTE_DONE = 4402

    /** Android's confirm screen that came while AniBox wasn't on screen: shown when it opens next. */
    @Volatile var pendingConfirm: Intent? = null

    /** Android 12+: updates of itself can go in without a question. */
    fun silentPossible(sdk: Int = Build.VERSION.SDK_INT): Boolean = sdk >= 31

    /** Hands [apk] to Android's installer. Returns at once; [SelfInstallReceiver] hears how it went. Throws when it can't start. */
    fun install(context: Context, apk: File) {
        val app = context.applicationContext
        val installer = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(app.packageName)
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        if (Build.VERSION.SDK_INT >= 26) params.setInstallReason(android.content.pm.PackageManager.INSTALL_REASON_USER)
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("update.apk", 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out, 256 * 1024) }
                    session.fsync(out)
                }
                // Mutable: Android adds the result (and on the first update the confirm screen) to it
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val status = PendingIntent.getBroadcast(
                    app, id, Intent(app, SelfInstallReceiver::class.java).setAction(ACTION_STATUS), flags,
                )
                session.commit(status.intentSender)
            }
            DebugLog.i("update", "Handed ${apk.length() / 1024} KB to Android's installer (session $id, ${if (silentPossible()) "no question asked for" else "Android asks once"})")
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }

    /** MainActivity came on screen: a confirm screen that waited is shown now (once). */
    fun showPending(activity: Activity) {
        val confirm = pendingConfirm ?: return
        pendingConfirm = null
        runCatching { notes(activity)?.cancel(NOTE_CONFIRM) }
        try {
            activity.startActivity(confirm)
        } catch (e: Exception) {
            DebugLog.w("update", "Couldn't show Android's install screen", e)
        }
    }

    private fun notes(context: Context): NotificationManager? {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return null
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.update_channel), NotificationManager.IMPORTANCE_DEFAULT))
        }
        return nm
    }

    @Suppress("DEPRECATION")
    private fun note(context: Context, id: Int, title: String, text: String, open: PendingIntent) {
        val nm = notes(context) ?: return
        val b = if (Build.VERSION.SDK_INT >= 26) android.app.Notification.Builder(context, CHANNEL) else android.app.Notification.Builder(context)
        val n = b.setSmallIcon(android.R.drawable.stat_sys_download_done).setContentTitle(title).setContentText(text)
            .setStyle(android.app.Notification.BigTextStyle().bigText(text)).setContentIntent(open).setAutoCancel(true).build()
        try {
            nm.notify(id, n)
        } catch (e: SecurityException) { // notifications are off for AniBox
            DebugLog.i("update", "No notification allowed: $title")
        }
    }

    fun noteConfirm(context: Context, confirm: Intent) {
        val pi = PendingIntent.getActivity(context, NOTE_CONFIRM, confirm, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        note(context, NOTE_CONFIRM, context.getString(R.string.update_note_confirm_title), context.getString(R.string.update_note_confirm_text), pi)
    }

    fun noteDone(context: Context, version: String) {
        val open = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pi = PendingIntent.getActivity(context, NOTE_DONE, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        note(context, NOTE_DONE, context.getString(R.string.update_note_done_title, version), context.getString(R.string.update_note_done_text), pi)
    }
}

/** Android's answer to [SelfInstall.install]. */
class SelfInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != SelfInstall.ACTION_STATUS) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = (if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else intent.getParcelableExtra(Intent.EXTRA_INTENT)) ?: return
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                DebugLog.i("update", "Android wants one tap to install this update (first update this way, or Android ${Build.VERSION.RELEASE})")
                if (InUse.onScreen) {
                    try {
                        context.startActivity(confirm)
                        return
                    } catch (e: Exception) {
                        DebugLog.w("update", "Couldn't show Android's install screen", e)
                    }
                }
                // In the background Android doesn't let an app open a screen: kept for the next start, and a notification
                SelfInstall.pendingConfirm = confirm
                SelfInstall.noteConfirm(context, confirm)
            }
            PackageInstaller.STATUS_SUCCESS -> DebugLog.i("update", "Installed")
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
                DebugLog.w("update", "Android didn't install the update: status $status $msg")
                runCatching { context.graph.update.installFailed(status, msg) }
            }
        }
    }
}

/** The new version runs (Android restarted AniBox after the update): says so once when it went in by itself. */
class UpdatedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val s = runCatching { context.graph.settings }.getOrNull() ?: return
        val auto = s.updateAutoPending
        DebugLog.i("update", "Updated to ${BuildConfig.VERSION_NAME}${if (auto == BuildConfig.VERSION_NAME) " by itself" else ""}")
        if (auto.isNotEmpty() && auto == BuildConfig.VERSION_NAME) {
            s.updateAutoDone = auto
            SelfInstall.noteDone(context, auto)
        }
        s.updateAutoPending = ""
        UpdateJob.schedule(context, s.autoUpdate)
    }
}

/** Is AniBox in use right now (a screen of it is showing, or it plays, casts or works in the foreground)? */
object InUse {
    @Volatile private var started = 0
    val onScreen: Boolean get() = started > 0

    fun register(app: Application) {
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) { started++ }
            override fun onActivityStopped(activity: Activity) { started = (started - 1).coerceAtLeast(0) }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }

    /** The foreground services that may run all day (the Shield's link, the Plex tuner): they come back after the update. */
    val ALWAYS_ON = setOf("io.github.patschgoo.anibox.data.LinkService", "io.github.patschgoo.anibox.live.LiveTvService")

    private const val LIVE_TV = "io.github.patschgoo.anibox.live.LiveTvService"

    /** What keeps an automatic update waiting, or "" (pure, for the tests). [liveStreams]: channels Plex is watching
     *  through the tuner right now (audit CODE-006: the tuner may run all day, but not be cut off mid-stream). */
    fun busyReason(onScreen: Boolean, foregroundServices: List<String>, liveStreams: Int = 0): String = when {
        onScreen -> "AniBox is on screen"
        foregroundServices.any { it !in ALWAYS_ON } -> "AniBox is busy (${foregroundServices.filter { it !in ALWAYS_ON }.joinToString { it.substringAfterLast('.') }})"
        liveStreams > 0 -> "Plex is watching a channel through AniBox's tuner"
        else -> ""
    }

    @Suppress("DEPRECATION")
    fun busyReason(context: Context): String {
        val am = context.getSystemService(ActivityManager::class.java)
        // Since Android 8 this only lists the app's own services, which is all that is asked here
        val services = runCatching { am?.getRunningServices(50).orEmpty() }.getOrDefault(emptyList())
            .filter { it.service.packageName == context.packageName && it.foreground }.map { it.service.className }
        // the tuner's repo exists while its service runs; not made just to ask
        val live = if (LIVE_TV in services) runCatching { context.graph.liveTv.watchingNow }.getOrDefault(0) else 0
        return busyReason(onScreen, services, live)
    }
}

/**
 * Looks for an update every few hours on an unmetered network (Wi-Fi or cable), downloads it and installs it while
 * AniBox isn't in use ([AppUpdate.autoRound]). Switch: Settings → AniBox → Updates → Install updates by themselves.
 */
class UpdateJob : JobService() {
    @Volatile private var round: kotlinx.coroutines.Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val g = runCatching { graph }.getOrNull() ?: return false
        round = g.update.autoRound { jobFinished(params, false) }
        return true
    }

    /** Audit CODE-006: Android stops the job when Wi-Fi or cable is gone: the round (its download) stops too, and
     *  true lets Android plan it again. */
    override fun onStopJob(params: JobParameters): Boolean {
        round?.cancel()
        round = null
        return true
    }

    companion object {
        const val ID = 4400
        val EVERY_MS = TimeUnit.HOURS.toMillis(6)

        fun schedule(context: Context, on: Boolean) {
            val js = context.getSystemService(JobScheduler::class.java) ?: return
            if (!on) {
                js.cancel(ID)
                return
            }
            if (js.getPendingJob(ID) != null) return
            val job = JobInfo.Builder(ID, ComponentName(context, UpdateJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                .setPeriodic(EVERY_MS)
                .setPersisted(true)
                .apply { if (Build.VERSION.SDK_INT >= 26) setRequiresBatteryNotLow(true) }
                .build()
            runCatching { js.schedule(job) }.onFailure { DebugLog.w("update", "Couldn't plan the update checks", it) }
        }
    }
}
