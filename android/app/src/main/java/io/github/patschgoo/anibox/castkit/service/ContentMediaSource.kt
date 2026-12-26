package io.github.patschgoo.anibox.castkit.service

import android.content.ContentResolver
import android.net.Uri
import android.os.ParcelFileDescriptor
import io.github.patschgoo.anibox.castkit.stream.MediaSource
import java.io.IOException
import java.io.InputStream

/** Reads a content:// file from any offset (seeking with the file channel when possible). */
class ContentMediaSource(private val resolver: ContentResolver, private val uri: Uri) : MediaSource {
    override val length: Long by lazy {
        val fromProvider = try {
            resolver.query(uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else -1L
            } ?: -1L
        } catch (_: Exception) {
            -1L
        }
        if (fromProvider > 0) fromProvider else {
            try {
                resolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1L
            } catch (_: Exception) {
                -1L
            }
        }
    }

    override fun open(offset: Long): InputStream {
        val pfd = resolver.openFileDescriptor(uri, "r") ?: throw IOException("Can't open $uri")
        val stream = ParcelFileDescriptor.AutoCloseInputStream(pfd)
        if (offset > 0) {
            try {
                stream.channel.position(offset)
            } catch (_: Exception) {
                var left = offset
                while (left > 0) {
                    val skipped = stream.skip(left)
                    if (skipped <= 0) {
                        if (stream.read() < 0) break
                        left--
                    } else {
                        left -= skipped
                    }
                }
            }
        }
        return stream
    }
}
