package io.github.patschgoo.anibox.cast

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import io.github.patschgoo.anibox.MainActivity
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.debug.DebugLog

/**
 * Keeps AniBox running while CastApp plays a queue from it (review R3): CastApp reads every episode through
 * AniBox, and Android may close an app in the background. Shows an ongoing "Playing on TV" notification with
 * Stop. Ends when the last episode finished or failed, when CastApp said stopped or failed and nothing else came
 * for [ENDING_MS] (0.72.0, gap review G8: CastApp also says "stopped" when Next skips an episode and "failed" for one
 * it can't play while the queue goes on; before, either ended it mid-queue), or when nothing was heard for [QUIET_MS].
 */
class TvCastService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val quiet = Runnable {
        DebugLog.i("cast", "No word from CastApp for a while: Playing on TV ends")
        stopSelf()
    }
    private val ending = Runnable {
        DebugLog.i("cast", "CastApp stopped and nothing else came: Playing on TV ends")
        stopSelf()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, notification(intent?.getStringExtra(EXTRA_TITLE).orEmpty()),
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0,
            )
        } catch (e: Exception) { // not allowed from the background on newer Android: the saved list still works
            DebugLog.w("cast", "Couldn't keep AniBox running for Play on TV", e)
            stopSelf()
            return START_NOT_STICKY
        }
        last = intent?.getIntExtra(EXTRA_COUNT, 0)?.minus(1) ?: last
        running = this
        handler.removeCallbacks(quiet)
        handler.postDelayed(quiet, QUIET_MS)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(quiet)
        handler.removeCallbacks(ending)
        if (running === this) running = null
        super.onDestroy()
    }

    private fun heard() {
        handler.removeCallbacks(ending)
        handler.removeCallbacks(quiet)
        handler.postDelayed(quiet, QUIET_MS)
    }

    /** 0.72.0: stopped or failed: ends unless CastApp goes on with another episode within [ENDING_MS]. */
    private fun endingSoon() {
        handler.removeCallbacks(ending)
        handler.postDelayed(ending, ENDING_MS)
    }

    private fun notification(title: String): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.cast_channel), NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, TvCastService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(getString(R.string.cast_playing))
            .setContentText(title)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(0, getString(R.string.cast_stop), stop)
            .build()
    }

    companion object {
        private const val CHANNEL = "tv"
        private const val NOTIFICATION_ID = 7
        private const val ACTION_STOP = "io.github.patschgoo.anibox.cast.STOP"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_COUNT = "count"
        const val QUIET_MS = 20 * 60_000L
        const val ENDING_MS = 90_000L
        private const val FAILED_ID = 8

        @Volatile private var running: TvCastService? = null
        @Volatile private var last = -1

        /** Called when CastApp took a queue (AniBox is in front then, so it may start). */
        fun start(context: Context, title: String, count: Int) {
            try {
                androidx.core.content.ContextCompat.startForegroundService(
                    context, Intent(context, TvCastService::class.java).putExtra(EXTRA_TITLE, title).putExtra(EXTRA_COUNT, count),
                )
            } catch (e: Exception) {
                DebugLog.w("cast", "Couldn't start Playing on TV", e)
            }
        }

        /** A PLAYBACK report: keeps it running, or ends it when the queue is over. */
        fun report(context: Context, state: String, index: Int) {
            val s = running ?: return
            when (CastQueue.after(state, index, last)) {
                CastQueue.END -> context.stopService(Intent(context, TvCastService::class.java))
                CastQueue.SOON -> s.handler.post { s.endingSoon() }
                else -> s.handler.post { s.heard() }
            }
        }

        /** 0.72.0 (gap review G8): CastApp couldn't play [what]: said in a notification (it was only in the log). */
        fun failed(context: Context, what: String, message: String) {
            try {
                val nm = context.getSystemService(NotificationManager::class.java) ?: return
                if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
                    nm.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.cast_channel), NotificationManager.IMPORTANCE_LOW))
                }
                val open = PendingIntent.getActivity(context, 2, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
                val text = context.getString(R.string.gap_cast_failed, what) + if (message.isNotEmpty()) " ($message)" else ""
                nm.notify(FAILED_ID, NotificationCompat.Builder(context, CHANNEL)
                    .setSmallIcon(android.R.drawable.stat_notify_error)
                    .setContentTitle(context.getString(R.string.gap_cast_failed_title))
                    .setContentText(text)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .build())
            } catch (e: Exception) { // no notification permission: the log has it
                DebugLog.w("cast", "The failed episode couldn't be shown", e)
            }
        }
    }
}
