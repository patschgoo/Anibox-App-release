package io.github.patschgoo.anibox.player

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import android.widget.Toast
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.graph
import io.github.patschgoo.anibox.net.link.GuestLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * A friend's shared episode (0.59.0, map I57): mpv plays it through the share's link (a local port, see GuestRepo.urls),
 * from where you stopped. Tap or OK pauses, left/right (or a swipe) jumps 10 s, back closes. Progress and the watched
 * mark (95 %) stay on this device; the friend's device never sees them.
 */
class GuestPlayerActivity : Activity() {
    private var player: MpvPlayer? = null
    private val main = Handler(Looper.getMainLooper())
    private var key = ""
    private var duration = 0.0
    private var lastSaved = 0L
    private var downX = 0f

    private val tick = object : Runnable {
        override fun run() {
            save(false)
            main.postDelayed(this, 10_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        key = intent.getStringExtra(EXTRA_KEY).orEmpty()
        val url = intent.getStringExtra(EXTRA_URL).orEmpty()
        val subs = intent.getStringArrayListExtra(EXTRA_SUBS).orEmpty()
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        val start = intent.getDoubleExtra(EXTRA_START, 0.0)
        duration = intent.getDoubleExtra(EXTRA_DURATION, 0.0)
        // only the share's own link on this device: a local port, nothing else
        val local = { u: String -> u.startsWith("http://127.0.0.1:") && u.contains("/anibox/file?") }
        if (GuestLink.splitKey(key) == null || !local(url) || !subs.all(local)) { finish(); return }
        val view = SurfaceView(this)
        setContentView(view)
        val p = try {
            MpvPlayer(this, true, object : MpvPlayer.Events {
                override fun fileLoaded() {}
                override fun endFile(error: Boolean, code: Int) {
                    if (!error) return
                    main.post {
                        DebugLog.w("guest", "A shared episode didn't play (mpv $code)")
                        Toast.makeText(this@GuestPlayerActivity, R.string.guest_play_failed, Toast.LENGTH_LONG).show()
                        finish()
                    }
                }
            })
        } catch (_: Throwable) { // also UnsatisfiedLinkError: no libmpv build for this processor
            finish(); return
        }
        player = p
        val g = graph
        val prefs = g.settings.effectiveLanguages(g.sync.library.value?.prefs)
        val choice = TrackPrefs.choose(prefs.audio, prefs.subs, prefs.mode)
        view.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                p.attach(holder.surface)
                if (p.state().idle) p.load(url, if (start > 30) start else 0.0, subs, title, choice)
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = p.surfaceSize(width, height)

            override fun surfaceDestroyed(holder: SurfaceHolder) = p.detach()
        })
        main.postDelayed(tick, 10_000)
    }

    /** Saves where it is (and watched from 95 % or the end) in this device's own list of shared episodes. */
    private fun save(force: Boolean) {
        val p = player ?: return
        val s = p.state()
        if (s.idle && !s.eof) return
        val now = System.currentTimeMillis()
        if (!force && now - lastSaved < 9_000) return
        lastSaved = now
        val d = if (s.duration > 0) s.duration else duration
        val watched = s.eof || (d > 0 && s.position >= d * io.github.patschgoo.anibox.sync.ProgressStore.watchedAt)
        val k = key
        val pos = s.position
        val g = graph
        // 0.60.0 (review): the file is written off the main thread; the share's link counts as in use meanwhile
        g.scope.launch(Dispatchers.IO) {
            g.guest.progress.save(k, pos, d, watched)
            GuestLink.splitKey(k)?.let { g.guest.touch(it.first) }
        }
    }

    private fun togglePause() {
        val p = player ?: return
        p.setPaused(!p.state().paused)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val p = player ?: return super.onKeyDown(keyCode, event)
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_SPACE,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> togglePause()
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> p.seekBy(10.0)
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> p.seekBy(-10.0)
            else -> return super.onKeyDown(keyCode, event)
        }
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> downX = event.x
            MotionEvent.ACTION_UP -> {
                val dx = event.x - downX
                val p = player
                when {
                    p == null -> {}
                    dx > 120 -> p.seekBy(10.0)
                    dx < -120 -> p.seekBy(-10.0)
                    else -> togglePause()
                }
            }
        }
        return true
    }

    override fun onStop() {
        super.onStop()
        save(true)
        player?.setPaused(true)
        if (!isChangingConfigurations) finish()
    }

    override fun onDestroy() {
        main.removeCallbacks(tick)
        player?.destroy()
        player = null
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_KEY = "key"
        private const val EXTRA_URL = "url"
        private const val EXTRA_SUBS = "subs"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_START = "start"
        private const val EXTRA_DURATION = "duration"

        fun intent(context: Context, key: String, url: String, subs: List<String>, title: String, start: Double, duration: Double): Intent =
            Intent(context, GuestPlayerActivity::class.java).putExtra(EXTRA_KEY, key).putExtra(EXTRA_URL, url)
                .putStringArrayListExtra(EXTRA_SUBS, ArrayList(subs)).putExtra(EXTRA_TITLE, title)
                .putExtra(EXTRA_START, start).putExtra(EXTRA_DURATION, duration)
    }
}
