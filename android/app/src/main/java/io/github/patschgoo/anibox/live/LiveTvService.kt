package io.github.patschgoo.anibox.live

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
 * Keeps the tuner for Plex Live TV running while "Show my channels in Plex" is on, also with AniBox closed
 * (a quiet notification shows it). Started again after the device restarts.
 */
class LiveTvService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val repo = (application as AniBoxApp).graph.liveTv
        if (!repo.enabled) { stopSelf(); return START_NOT_STICKY }
        try {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, notification(),
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0,
            )
        } catch (e: Exception) {
            DebugLog.w("livetv", "Couldn't keep the tuner running in the background", e)
        }
        Thread({ repo.startServer() }, "anibox-tuner-start").start()
        return START_STICKY
    }

    override fun onDestroy() {
        (application as AniBoxApp).graph.liveTv.stopServer()
        super.onDestroy()
    }

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.live_channel), NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(getString(R.string.live_running))
            .setContentText(getString(R.string.live_running_text))
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL = "livetv"
        private const val NOTIFICATION_ID = 8

        fun start(context: Context) {
            try {
                androidx.core.content.ContextCompat.startForegroundService(context, Intent(context, LiveTvService::class.java))
            } catch (e: Exception) {
                DebugLog.w("livetv", "Couldn't start the tuner", e)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, LiveTvService::class.java))
        }
    }
}

/**
 * After the device restarts, and after AniBox was updated (Android stops the app for an update, and with it the
 * tuner): the tuner comes back when it was on.
 */
class LiveTvBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val boot = intent.action == Intent.ACTION_BOOT_COMPLETED
        if (!boot && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val repo = (context.applicationContext as AniBoxApp).graph.liveTv
        if (!repo.enabled) return
        // Android 15 and later don't let an app start this kind of background work straight after a restart
        // (it would stop the app with an error): there the tuner starts when AniBox is opened the next time.
        if (boot && Build.VERSION.SDK_INT >= 35) {
            DebugLog.i("livetv", "Restarted: on this Android version the tuner starts when AniBox is opened")
            return
        }
        LiveTvService.start(context)
    }
}
