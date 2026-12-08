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
import io.github.patschgoo.anibox.graph
import kotlinx.coroutines.launch

/**
 * Keeps AniBox running while CastApp plays a queue from it (review R3): CastApp reads every episode through
 * AniBox, and Android may close an app in the background. Shows an ongoing "Playing on TV" notification with
 * Stop. Ends when the last episode finished or failed, when CastApp said stopped or failed and nothing else came
 * for [ENDING_MS] (0.72.0, gap review G8: CastApp also says "stopped" when Next skips an episode and "failed" for one
 * it can't play while the queue goes on; before, either ended it mid-queue), or when nothing was heard for [QUIET_MS].
 */
class TvCastService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val scope = kotlinx.coroutines.MainScope()
    private var watcher: kotlinx.coroutines.Job? = null
    private var shown = ""
    private var title = ""
    private val quiet = Runnable { quietEnd() }
    private val ending = Runnable {
        DebugLog.i("cast", "CastApp stopped and nothing else came: Playing on TV ends")
        stopSelf()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                // 0.73.0: Stop stops the TV too (it only ended this notification before)
                TvRemote.stop(this)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_PLAY_PAUSE, ACTION_NEXT, ACTION_BACK -> {
                when (intent?.action) {
                    ACTION_PLAY_PAUSE -> TvRemote.playPause(this)
                    ACTION_NEXT -> TvRemote.next(this)
                    else -> TvRemote.seekBy(this, -graph.settings.skipSeconds * 1000L)
                }
                // Low fixes 8 Dec: the buttons start this service with getService (a plain start, so no
                // startForeground is owed). When no Playing on TV runs (a button of a notification left behind),
                // this start would otherwise keep a service without a notification alive: it ends again at once.
                if (running !== this) stopSelf(startId)
                return START_NOT_STICKY
            }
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
        title = intent?.getStringExtra(EXTRA_TITLE).orEmpty()
        running = this
        if (watcher == null) {
            // 0.73.0: the notification follows the TV (episode, paused) and its buttons control it
            watcher = scope.launch {
                TvRemote.now.collect { s ->
                    if (!s.active) return@collect
                    val key = listOf(s.episode, s.device, s.paused.toString(), s.waiting.toString()).joinToString("|")
                    if (key == shown) return@collect
                    shown = key
                    try {
                        getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, notification(title))
                    } catch (_: Exception) {
                    }
                }
            }
        }
        // 0.76.0: a new list (CastApp's or the own one): a "stopped" of the list before doesn't end it
        handler.removeCallbacks(ending)
        handler.removeCallbacks(quiet)
        handler.postDelayed(quiet, QUIET_MS)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        watcher?.cancel()
        watcher = null
        TvRemote.ended()
        handler.removeCallbacks(quiet)
        handler.removeCallbacks(ending)
        if (running === this) running = null
        super.onDestroy()
    }

    /**
     * 0.76.0: AniBox's own casting says nothing while paused: while its session lives, the bar and notification
     * stay (it ends them itself when it ends).
     */
    private fun quietEnd() {
        if (io.github.patschgoo.anibox.cast.own.OwnCast.active) {
            handler.postDelayed(quiet, QUIET_MS)
            return
        }
        DebugLog.i("cast", "No word from CastApp for a while: Playing on TV ends")
        stopSelf()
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
        fun action(a: String, code: Int) = PendingIntent.getService(this, code, Intent(this, TvCastService::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE)
        val s = TvRemote.now.value
        val text = listOf(title.ifEmpty { s.show }, s.episode).filter { it.isNotEmpty() }.joinToString(" · ")
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(if (s.device.isNotEmpty()) getString(R.string.tvr_playing_on, s.device) else getString(R.string.cast_playing))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        if (TvRemote.canControl(this)) {
            b.addAction(0, getString(R.string.tvr_back_n, graph.settings.skipSeconds), action(ACTION_BACK, 3))
            b.addAction(0, getString(if (s.paused) R.string.tvr_play else R.string.tvr_pause), action(ACTION_PLAY_PAUSE, 4))
            b.addAction(0, getString(R.string.tvr_next), action(ACTION_NEXT, 5))
        }
        return b.addAction(0, getString(R.string.cast_stop), action(ACTION_STOP, 1)).build()
    }

    companion object {
        private const val CHANNEL = "tv"
        private const val NOTIFICATION_ID = 7
        private const val ACTION_STOP = "io.github.patschgoo.anibox.cast.STOP"
        private const val ACTION_PLAY_PAUSE = "io.github.patschgoo.anibox.cast.PLAY_PAUSE"
        private const val ACTION_NEXT = "io.github.patschgoo.anibox.cast.NEXT"
        private const val ACTION_BACK = "io.github.patschgoo.anibox.cast.BACK"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_COUNT = "count"
        const val QUIET_MS = 20 * 60_000L
        const val ENDING_MS = 90_000L
        private const val FAILED_ID = 8

        @Volatile private var running: TvCastService? = null
        @Volatile private var last = -1

        /** Called when CastApp took a queue (AniBox is in front then, so it may start). */
        fun start(context: Context, title: String, count: Int, request: String = "", own: Boolean = false) {
            TvRemote.started(request, title, own)
            try {
                androidx.core.content.ContextCompat.startForegroundService(
                    context, Intent(context, TvCastService::class.java).putExtra(EXTRA_TITLE, title).putExtra(EXTRA_COUNT, count),
                )
            } catch (e: Exception) {
                DebugLog.w("cast", "Couldn't start Playing on TV", e)
            }
        }

        /** 0.76.0: AniBox's own cast ended (also before the TV started, or when it couldn't start): the bar and notification end. */
        fun end(context: Context) {
            TvRemote.ended()
            if (running == null) return
            try {
                context.stopService(Intent(context, TvCastService::class.java))
            } catch (e: Exception) {
                DebugLog.w("cast", "Couldn't end Playing on TV", e)
            }
        }

        /** A PLAYBACK report: keeps it running, or ends it when the queue is over. */
        fun report(context: Context, state: String, index: Int, reason: String? = null) {
            val s = running ?: return
            when (CastQueue.after(state, index, last, reason)) {
                CastQueue.END -> { TvRemote.ended(); context.stopService(Intent(context, TvCastService::class.java)) }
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
