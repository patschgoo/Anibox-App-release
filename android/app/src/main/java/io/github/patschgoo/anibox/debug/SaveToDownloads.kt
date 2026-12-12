package io.github.patschgoo.anibox.debug

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 0.73.0 (user: "export or download into download folder for quick find"): a debug info or test report written
 * straight into the phone's or Shield's public Download folder, in Download/AniBox/, so a file app finds it and it can be
 * sent from anywhere. Android 10+ through MediaStore (no permission needed); Android 8/9 write the folder directly.
 */
object SaveToDownloads {
    const val FOLDER = "AniBox"

    /** "AniBox debug info 2026-12-07 21-05-30.txt": only letters, digits, spaces, dots, dashes and underscores. */
    fun fileName(title: String, now: Date): String {
        val clean = title.replace(Regex("[^A-Za-z0-9 ._-]"), " ").replace(Regex(" +"), " ").trim().ifEmpty { "AniBox report" }
        val stamp = SimpleDateFormat("yyyy-MM-dd HH-mm-ss", Locale.ROOT).format(now)
        return "${clean.take(60).trim()} $stamp.txt"
    }

    /** Writes [bytes] as [name] and returns where a file app shows it ("Download/AniBox/<name>"). */
    fun save(context: Context, name: String, bytes: ByteArray): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$FOLDER")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("Android gave no place in Downloads")
            try {
                (resolver.openOutputStream(uri) ?: throw IOException("Downloads couldn't be opened")).use { it.write(bytes) }
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (e: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), FOLDER)
            if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Download/$FOLDER couldn't be made")
            File(dir, name).writeBytes(bytes)
        }
        DebugLog.i("debug", "Saved to Download/$FOLDER (${bytes.size / 1024} KB)")
        return "Download/$FOLDER/$name"
    }
}
