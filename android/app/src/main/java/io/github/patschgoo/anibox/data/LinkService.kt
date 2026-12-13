package io.github.patschgoo.anibox.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import io.github.patschgoo.anibox.AniBoxApp
import io.github.patschgoo.anibox.MainActivity
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.debug.DebugLog

/**
 * Keeps AniBox Link running on the Shield (or any device with "Keep the link on") while AniBox is closed, so your
 * other devices reach it from anywhere. A quiet notification shows it. Started again after a restart.
 */
class LinkService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // startForegroundService needs startForeground within a few seconds, also when the service isn't wanted any
        // more by now (API 28+ crashes the app otherwise, review 2026-12-02): first in the foreground, then the check.
        val inFront = try {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, notification(),
                if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
            )
            true
        } catch (e: Exception) {
            DebugLog.w("link", "Couldn't keep AniBox Link running in the background", e)
            false
        }
        val wanted = try {
            val repo = (application as AniBoxApp).graph.linkRepo
            repo.on && repo.keepOn && repo.key() != null
        } catch (e: Exception) {
            DebugLog.w("link", "AniBox Link's background service couldn't read its settings", e)
            false
        }
        if (!inFront || !wanted) {
            started = false
            if (inFront) ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.link_channel), NotificationManager.IMPORTANCE_MIN))
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle(getString(R.string.link_running))
            .setContentText(getString(R.string.link_running_text))
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL = "link"
        private const val NOTIFICATION_ID = 9
        @Volatile private var started = false

        /** Runs the service while [on] (called by [LinkRepo.sync]). */
        fun update(context: Context, on: Boolean) {
            if (on == started) return
            started = on
            try {
                if (on) androidx.core.content.ContextCompat.startForegroundService(context, Intent(context, LinkService::class.java))
                else context.stopService(Intent(context, LinkService::class.java))
            } catch (e: Exception) {
                started = false
                DebugLog.w("link", "AniBox Link's background service didn't start", e)
            }
        }
    }
}

/** After a restart or an update: AniBox Link comes back on the devices that keep it on. */
class LinkBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val boot = intent.action == Intent.ACTION_BOOT_COMPLETED
        if (!boot && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        // Making the app's parts starts the link (AppGraph → LinkRepo.sync). Android 15+ refuses some background
        // services straight after a boot; specialUse is not one of them, and a refusal is only logged.
        (context.applicationContext as AniBoxApp).graph.linkRepo.sync()
    }
}
