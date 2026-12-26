package io.github.patschgoo.anibox.player

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import java.io.File

/** Plays the burn-in test's sample clip full screen (Back closes it). Only files in the app's own storage. */
class SampleActivity : Activity() {
    private var player: MpvPlayer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val path = intent.getStringExtra(EXTRA_PATH).orEmpty()
        val file = File(path)
        if (!file.isFile || !file.canonicalPath.startsWith(filesDir.canonicalPath)) { finish(); return }
        val view = SurfaceView(this)
        setContentView(view)
        val p = try {
            MpvPlayer(this, true, object : MpvPlayer.Events {
                override fun fileLoaded() {}
                override fun endFile(error: Boolean, code: Int) {}
            })
        } catch (_: Throwable) { // also UnsatisfiedLinkError: no libmpv build for this processor
            finish(); return
        }
        player = p
        view.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                p.attach(holder.surface)
                p.load(file.path, 0.0, emptyList(), "Sample", TrackChoice("", "", "no", "no"))
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = p.surfaceSize(width, height)

            override fun surfaceDestroyed(holder: SurfaceHolder) = p.detach()
        })
    }

    override fun onStop() {
        super.onStop()
        // Home or the screen off: the clip doesn't play on unseen; the test screen is the way back.
        val p = player ?: return
        p.setPaused(true)
        if (!isChangingConfigurations) {
            p.destroy()
            player = null
            finish()
        }
    }

    override fun onDestroy() {
        player?.destroy()
        player = null
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_PATH = "path"

        fun intent(context: Context, path: String): Intent = Intent(context, SampleActivity::class.java).putExtra(EXTRA_PATH, path)
    }
}
