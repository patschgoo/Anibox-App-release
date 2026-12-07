package io.github.patschgoo.anibox.player

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.LruCache
import io.github.patschgoo.anibox.debug.DebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 0.74.0: seek previews (CastApp's previewFrame): a small picture of the episode at the place the bar is
 * dragged to, from the file the player plays (a file on this device, or the local server's address for a
 * share or a linked device). Key frames only, so it's quick; files the device can't decode (Hi10P) get none.
 */
class SeekPreview {
    private val lock = Any()
    @Volatile private var source: String? = null
    private var retriever: Pair<String, MediaMetadataRetriever>? = null
    private val cache = LruCache<String, Bitmap>(24)
    @Volatile private var failed: String? = null

    /** The file or address that plays now (null: no previews, e.g. a channel). */
    fun use(url: String?) {
        if (url == source) return
        source = url
        release()
    }

    suspend fun frame(seconds: Double): Bitmap? {
        val src = source ?: return null
        if (failed == src) return null
        val bucket = (seconds / BUCKET_S).toLong()
        val key = "$src|$bucket"
        cache.get(key)?.let { return it }
        return withContext(Dispatchers.IO) {
            synchronized(lock) {
                try {
                    val r = retriever?.takeIf { it.first == src }?.second ?: MediaMetadataRetriever().also { mmr ->
                        retriever?.second?.let { old -> try { old.release() } catch (_: Exception) {} }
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
                    frame?.also { cache.put(key, it) }
                } catch (e: Exception) {
                    DebugLog.i("player", "No seek preview: ${e.message}")
                    failed = src // this file gives none: don't try for every move of the bar
                    null
                }
            }
        }
    }

    fun release() = synchronized(lock) {
        retriever?.second?.let { try { it.release() } catch (_: Exception) {} }
        retriever = null
        cache.evictAll()
        failed = null
    }

    companion object {
        /** One picture per 2 seconds of the bar. */
        const val BUCKET_S = 2.0
        const val WIDTH = 320
    }
}
