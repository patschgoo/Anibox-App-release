package io.github.patschgoo.anibox.speech

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import io.github.patschgoo.anibox.MainActivity
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.debug.DebugLog
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** 0.77.0: keeps AniBox running while subtitles are made from speech, with the percent and a Stop button. */
class SpeechService : Service() {
    private val scope = MainScope()
    private var title = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            SpeechSubs.cancel()
            stopSelf()
            return START_NOT_STICKY
        }
        title = intent?.getStringExtra(EXTRA_TITLE).orEmpty()
        try {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, notification(0),
                if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
            )
        } catch (e: Exception) { // not allowed from the background on newer Android: the work goes on while AniBox is open
            DebugLog.w("speech", "Couldn't keep AniBox running for subtitles from speech", e)
            stopSelf()
            return START_NOT_STICKY
        }
        scope.launch {
            SpeechSubs.state.map { (it.fraction * 100).toInt() / 5 }.distinctUntilChanged().collect { step ->
                try { getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, notification(step * 5)) } catch (_: Exception) {}
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun notification(percent: Int): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.speech_channel), NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, SpeechService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val downloading = SpeechSubs.state.value.phase == SpeechSubs.Phase.DOWNLOADING
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(getString(if (downloading) R.string.speech_note_downloading else R.string.speech_note_listening))
            .setContentText(title)
            .setProgress(100, percent, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(0, getString(R.string.speech_stop), stop)
            .build()
    }

    companion object {
        private const val CHANNEL = "speech"
        private const val NOTIFICATION_ID = 4711
        private const val ACTION_STOP = "io.github.patschgoo.anibox.speech.STOP"
        private const val EXTRA_TITLE = "title"

        fun start(context: Context, title: String) {
            try {
                androidx.core.content.ContextCompat.startForegroundService(context, Intent(context, SpeechService::class.java).putExtra(EXTRA_TITLE, title))
            } catch (e: Exception) {
                DebugLog.w("speech", "Couldn't start the notification", e)
            }
        }

        fun stop(context: Context) {
            try { context.stopService(Intent(context, SpeechService::class.java)) } catch (_: Exception) {}
        }
    }
}
