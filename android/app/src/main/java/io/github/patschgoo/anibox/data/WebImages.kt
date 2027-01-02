package io.github.patschgoo.anibox.data

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Pictures the PC names by their web address (AniList banners, episode pictures from Kitsu or TMDB),
 * loaded straight from those sites like the PC window does, and kept in the app's cache folder.
 * Only https; nothing is sent but the picture's own address. [allowed] is the setting "Pictures from
 * the internet": when it's off, only pictures already in the cache show.
 */
class WebImages(private val dir: File, private val allowed: () -> Boolean) {
    private val memory = LruCache<String, ImageBitmap>(60)
    private val failed = ConcurrentHashMap<String, Long>()
    private val gate = Semaphore(3)

    fun cached(url: String): ImageBitmap? = memory.get(url)

    suspend fun load(url: String, maxWidth: Int = 720): ImageBitmap? {
        memory.get(url)?.let { return it }
        if (!url.startsWith("https://")) return null
        return withContext(Dispatchers.IO) {
            val file = File(dir, name(url))
            if (!file.isFile || file.length() == 0L) {
                if (!allowed()) return@withContext null
                val lastFail = failed[url]
                if (lastFail != null && System.currentTimeMillis() - lastFail < RETRY_MS) return@withContext null
                val ok = gate.withPermit { download(url, file) }
                if (!ok) {
                    failed[url] = System.currentTimeMillis()
                    return@withContext null
                }
                trim()
            }
            decode(file, maxWidth)?.also { memory.put(url, it) }
        }
    }

    private fun download(url: String, file: File): Boolean {
        dir.mkdirs()
        val part = File(dir, file.name + ".part")
        return try {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 8000
            c.readTimeout = 12000
            c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", "AniBox")
            try {
                if (c.responseCode != 200) return false
                if (c.url.protocol != "https") return false
                val type = c.contentType.orEmpty()
                if (type.isNotEmpty() && !type.startsWith("image/")) return false
                if (c.contentLengthLong > MAX_BYTES) return false
                var total = 0L
                c.inputStream.use { input ->
                    part.outputStream().use { out ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > MAX_BYTES) return false
                            out.write(buf, 0, n)
                        }
                    }
                }
                total > 0 && part.renameTo(file)
            } finally {
                c.disconnect()
            }
        } catch (_: Exception) {
            false
        } finally {
            part.delete()
        }
    }

    private fun decode(file: File, maxWidth: Int): ImageBitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxWidth) sample *= 2
        BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
    } catch (_: Exception) {
        null
    }

    /** Keeps the folder under [MAX_FOLDER]: the oldest pictures go first. */
    private fun trim() {
        val files = dir.listFiles()?.filter { it.isFile && !it.name.endsWith(".part") } ?: return
        var size = files.sumOf { it.length() }
        if (size <= MAX_FOLDER) return
        for (f in files.sortedBy { it.lastModified() }) {
            if (size <= MAX_FOLDER * 8 / 10) break
            size -= f.length()
            f.delete()
        }
    }

    companion object {
        private const val MAX_BYTES = 4L * 1024 * 1024
        private const val MAX_FOLDER = 80L * 1024 * 1024
        private const val RETRY_MS = 10 * 60 * 1000L

        fun name(url: String): String =
            MessageDigest.getInstance("SHA-1").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }.take(24)
    }
}
