package io.github.patschgoo.anibox.cast

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.OsConstants
import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.graph
import io.github.patschgoo.anibox.net.Use
import io.github.patschgoo.anibox.stream.MediaSource
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

/**
 * Files handed to CastApp for "Play on TV" (A1). CastApp takes only http(s) or content:// addresses, and
 * the episodes are on SMB shares, so each one gets a content:// address here that reads the share as
 * CastApp asks (seeking included). Only CastApp gets the read grant; the addresses carry a random part.
 *
 * The list is saved in the app's own storage (never in backups), so the addresses still work when Android
 * closes AniBox while CastApp plays (review R3). Two queues are kept: the one CastApp accepted last and the
 * newest one, so opening "Play on TV" again and cancelling never breaks what's playing (R6).
 */
object CastFiles {
    /** One file: on this device ([local]) or on a share ([host], [share], [path]). */
    class Entry(
        val id: String,
        val queue: String,
        val name: String,
        val mime: String,
        val local: String?,
        val host: String,
        val share: String,
        val address: String,
        val path: String,
        @Volatile var size: Long = -1,
    ) {
        fun json(): JSONObject = JSONObject()
            .put("id", id).put("queue", queue).put("name", name).put("mime", mime).put("local", local ?: "")
            .put("host", host).put("share", share).put("address", address).put("path", path).put("size", size)

        companion object {
            fun from(o: JSONObject): Entry? {
                val id = o.optString("id")
                if (id.isEmpty()) return null
                return Entry(
                    id, o.optString("queue"), o.optString("name"), o.optString("mime"), o.optString("local").ifEmpty { null },
                    o.optString("host"), o.optString("share"), o.optString("address"), o.optString("path"), o.optLong("size", -1),
                )
            }
        }
    }

    private val entries = ConcurrentHashMap<String, Entry>()
    private val random = SecureRandom()
    private val lock = Any()
    @Volatile private var loaded = false
    @Volatile private var accepted = ""
    @Volatile var pending = ""
        private set

    fun authority(context: Context) = context.packageName + ".cast.files"

    private fun file(context: Context) = File(context.noBackupFilesDir, "cast-files.json")

    private fun token(n: Int) = ByteArray(n).also { random.nextBytes(it) }.joinToString("") { "%02x".format(it) }

    /** Starts a new queue: every queue but the accepted one is forgotten. Returns its id. */
    fun newQueue(context: Context): String = synchronized(lock) {
        load(context)
        val q = token(8)
        entries.values.removeAll { it.queue != accepted }
        pending = q
        q
    }

    /** A new address for one file of [queue] (saved with [save]). */
    fun add(context: Context, queue: String, name: String, mime: String, local: File?, host: String, share: String, address: String, path: String): Uri {
        val id = token(12)
        entries[id] = Entry(id, queue, name, mime, local?.path, host, share, address, path, local?.length() ?: -1)
        return Uri.Builder().scheme("content").authority(authority(context)).appendPath(id).appendPath(name).build()
    }

    /** CastApp took [queue]: the one before it is forgotten. */
    fun accept(context: Context, queue: String) = synchronized(lock) {
        if (queue.isEmpty()) return@synchronized
        load(context)
        accepted = queue
        entries.values.removeAll { it.queue != queue }
        save(context)
    }

    fun save(context: Context) = synchronized(lock) {
        val arr = JSONArray()
        entries.values.forEach { arr.put(it.json()) }
        val out = JSONObject().put("accepted", accepted).put("pending", pending).put("files", arr)
        val f = file(context)
        try {
            val tmp = File(f.path + ".tmp")
            tmp.writeText(out.toString())
            if (!tmp.renameTo(f)) {
                f.delete()
                tmp.renameTo(f)
            }
        } catch (e: IOException) {
            DebugLog.w("cast", "Couldn't save the Play on TV list", e)
        }
    }

    /** Reads the saved list once per process (after Android closed AniBox, CastApp's next read starts it again). */
    private fun load(context: Context) {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            loaded = true
            try {
                val f = file(context)
                if (!f.isFile) return
                val o = JSONObject(f.readText())
                accepted = o.optString("accepted")
                pending = o.optString("pending")
                val arr = o.optJSONArray("files") ?: JSONArray()
                for (i in 0 until arr.length()) Entry.from(arr.optJSONObject(i) ?: continue)?.let { entries.putIfAbsent(it.id, it) }
            } catch (e: Exception) {
                DebugLog.w("cast", "The saved Play on TV list couldn't be read", e)
            }
        }
    }

    internal fun get(context: Context, uri: Uri): Entry? {
        load(context)
        return uri.pathSegments.firstOrNull()?.let { entries[it] }
    }

    internal fun source(context: Context, e: Entry): MediaSource {
        val g = context.graph
        val c = g.shares.connection(e.host, e.share, g.sync.hints(e.host, e.address), Use.CAST)
        return c.mediaSource(e.path, e.size.takeIf { it >= 0 })
    }

    /** The type CastApp passes on to the TV. */
    fun mime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "mkv" -> "video/x-matroska"
        "mp4", "m4v" -> "video/mp4"
        "webm" -> "video/webm"
        "avi" -> "video/x-msvideo"
        "ts", "m2ts", "mts" -> "video/mp2t"
        // 0.72.0 (gap review G9): these went as application/octet-stream before
        "mpg", "mpeg", "vob" -> "video/mpeg"
        "ogv" -> "video/ogg"
        "3gp" -> "video/3gpp"
        "3g2" -> "video/3gpp2"
        "mov" -> "video/quicktime"
        "wmv" -> "video/x-ms-wmv"
        "flv" -> "video/x-flv"
        "srt" -> "application/x-subrip"
        "ass", "ssa" -> "text/x-ssa"
        "vtt" -> "text/vtt"
        else -> "application/octet-stream"
    }
}

/**
 * Reads a [MediaSource] at the offsets asked for, keeping one buffered stream while reads follow each other.
 * A short jump forward reads on instead of opening the file again on the share (R22).
 */
internal class SeekingReader(private val source: MediaSource, private val done: () -> Unit = {}) : ProxyFileDescriptorCallback() {
    private var stream: InputStream? = null
    private var at = -1L

    override fun onGetSize(): Long = source.length

    override fun onRead(offset: Long, size: Int, data: ByteArray): Int {
        try {
            val gap = offset - at
            if (stream != null && gap in 1..SKIP_MAX) {
                var left = gap
                while (left > 0) {
                    val n = stream!!.skip(left)
                    if (n <= 0) break
                    left -= n
                }
                at = offset - left
            }
            if (stream == null || offset != at) {
                stream?.close()
                stream = BufferedInputStream(source.open(offset), BUFFER)
                at = offset
            }
            val s = stream!!
            var done = 0
            while (done < size) {
                val n = s.read(data, done, size - done)
                if (n < 0) break
                done += n
            }
            at += done
            return done
        } catch (e: IOException) {
            DebugLog.w("cast", "Reading for CastApp failed at $offset", e)
            stream?.let { try { it.close() } catch (_: IOException) { } }
            stream = null
            throw ErrnoException("onRead", OsConstants.EIO)
        }
    }

    override fun onRelease() {
        try { stream?.close() } catch (_: IOException) { }
        stream = null
        done()
    }

    companion object {
        const val BUFFER = 512 * 1024
        const val SKIP_MAX = 4L * 1024 * 1024
    }
}

class CastFilesProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String? = context?.let { CastFiles.get(it, uri)?.mime }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("read only")
        val ctx = context ?: throw FileNotFoundException("no context")
        val e = CastFiles.get(ctx, uri) ?: throw FileNotFoundException("gone")
        e.local?.let { return ParcelFileDescriptor.open(File(it), ParcelFileDescriptor.MODE_READ_ONLY) }
        val source = try { CastFiles.source(ctx, e) } catch (x: IOException) { throw FileNotFoundException(x.message ?: "share not reachable") }
        if (source.length < 0) throw FileNotFoundException("size unknown")
        if (e.size != source.length) {
            e.size = source.length
            CastFiles.save(ctx)
        }
        // One thread per open file, so a slow read of one (a sleeping drive) doesn't hold up the subtitles or the next episode.
        val thread = HandlerThread("cast-file").also { it.start() }
        val sm = ctx.getSystemService(StorageManager::class.java)
        return try {
            sm.openProxyFileDescriptor(ParcelFileDescriptor.MODE_READ_ONLY, SeekingReader(source) { thread.quitSafely() }, Handler(thread.looper))
        } catch (x: IOException) {
            thread.quitSafely()
            throw x
        }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        val ctx = context ?: return null
        val e = CastFiles.get(ctx, uri) ?: return null
        val c = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE))
        val size: Long? = when {
            e.local != null -> File(e.local).length()
            e.size >= 0 -> e.size
            else -> try {
                CastFiles.source(ctx, e).length.takeIf { it >= 0 }?.also { e.size = it; CastFiles.save(ctx) }
            } catch (_: Exception) {
                null
            }
        }
        c.addRow(arrayOf<Any?>(e.name, size))
        return c
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
