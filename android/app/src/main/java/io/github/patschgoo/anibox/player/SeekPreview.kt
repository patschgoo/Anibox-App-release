package io.github.patschgoo.anibox.player

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.SystemClock
import android.util.LruCache
import io.github.patschgoo.anibox.debug.DebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 0.74.0: seek previews (CastApp's previewFrame): a small picture of the episode at the place the bar is
 * dragged to, from the file the player plays (a file on this device, or the local server's address for a
 * share or a linked device). Key frames only, so it's quick; files the device can't decode (Hi10P) get none.
 *
 * 0.76.0: [use] and [release] never wait for [lock]: a picture read from a share can hold it for seconds, and
 * [release] runs on the main thread (onDestroy), which froze the Shield. The retriever is let go by the reading
 * side when it's done, or on a background thread.
 */
class SeekPreview {
    private val lock = Any()
    @Volatile private var source: String? = null
    /** Held only with [lock]. */
    private var retriever: Pair<String, MediaMetadataRetriever>? = null
    private val cache = LruCache<String, Bitmap>(24)
    /** The address that gave no picture, and when (SystemClock.elapsedRealtime): tried again after [RETRY_MS]. */
    @Volatile private var failed: Pair<String, Long>? = null
    @Volatile private var closed = false

    /** The file or address that plays now (null: no previews, e.g. a channel or Plex's stream). */
    fun use(url: String?) {
        if (url == source) return
        source = url
        failed = null
        cache.evictAll()
        letGoInBackground()
    }

    suspend fun frame(seconds: Double): Bitmap? {
        if (closed) return null
        val src = source ?: return null
        failed?.let { (f, at) -> if (f == src && SystemClock.elapsedRealtime() - at < RETRY_MS) return null }
        val bucket = (seconds / BUCKET_S).toLong()
        val key = "$src|$bucket"
        cache.get(key)?.let { return it }
        return withContext(Dispatchers.IO) {
            synchronized(lock) {
                if (closed || source != src) return@synchronized null
                try {
                    val r = retriever?.takeIf { it.first == src }?.second ?: MediaMetadataRetriever().also { mmr ->
                        retriever?.second?.let { old -> try { old.release() } catch (_: Exception) {} }
                        retriever = null
                        if (src.startsWith("http")) mmr.setDataSource(src, HashMap()) else mmr.setDataSource(src)
                        retriever = src to mmr
                    }
                    val us = (bucket * BUCKET_S * 1_000_000).toLong()
                    val frame = if (Build.VERSION.SDK_INT >= 27) {
                        r.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, WIDTH, WIDTH)
                    } else {
                        r.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { full ->
                            val h = (full.height * WIDTH / full.width.coerceAtLeast(1)).coerceAtLeast(1)
                            Bitmap.createScaledBitmap(full, WIDTH, h, true).also { if (it !== full) full.recycle() }
                        }
                    }
                    if (source == src) frame?.also { cache.put(key, it) } else frame
                } catch (e: Exception) {
                    DebugLog.i("player", "No seek preview: ${e.message}")
                    // this file gave none: not tried for every move of the bar, but again after a while (a one-off error)
                    failed = src to SystemClock.elapsedRealtime()
                    null
                } finally {
                    // the player closed or moved on while this was read: let go of the retriever here
                    if (closed || source != src) letGoLocked()
                }
            }
        }
    }

    /** The player closes: returns at once, the retriever is let go off this thread. */
    fun release() {
        closed = true
        source = null
        cache.evictAll()
        letGoInBackground()
    }

    private fun letGoInBackground() {
        Thread({ synchronized(lock) { if (closed || retriever?.first != source) letGoLocked() } }, "seek-preview-release").start()
    }

    private fun letGoLocked() {
        retriever?.second?.let { try { it.release() } catch (_: Exception) {} }
        retriever = null
    }

    companion object {
        /** One picture per 2 seconds of the bar. */
        const val BUCKET_S = 2.0
        const val WIDTH = 320
        /** 0.76.0: a file that gave no picture is tried again after this long. */
        const val RETRY_MS = 30_000L
    }
}
