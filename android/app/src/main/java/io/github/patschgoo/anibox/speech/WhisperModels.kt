package io.github.patschgoo.anibox.speech

import android.content.Context
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.ui.Txt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/**
 * 0.77.0: speech models for subtitles made from speech: whisper.cpp's multilingual models quantised to 5 bits (nearly
 * all of the accuracy at a third of the size), the same files and SHA-256 sums as CastApp 4.10.1, downloaded once from
 * the official whisper.cpp repository on Hugging Face into this app's storage (out of backups).
 */
object WhisperModels {
    data class Model(val id: String, val file: String, val bytes: Long, val sha256: String) {
        val sizeMb: Int get() = (bytes / 1_000_000).toInt()
        val url: String get() = "$BASE/$file"
    }

    /** Pinned to a revision of https://huggingface.co/ggerganov/whisper.cpp, so the checksums stay right. */
    private const val BASE = "https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1"

    val ALL = listOf(
        Model("tiny", "ggml-tiny-q5_1.bin", 32_152_673, "818710568da3ca15689e31a743197b520007872ff9576237bda97bd1b469c3d7"),
        Model("base", "ggml-base-q5_1.bin", 59_707_625, "422f1ae452ade6f30a004d7e5c6a43195e4433bc370bf23fac9cc591f01a8898"),
        Model("small", "ggml-small-q5_1.bin", 190_085_487, "ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb"),
    )

    const val DEFAULT = "base"

    fun byId(id: String): Model? = ALL.firstOrNull { it.id == id }

    private fun root(context: Context) = File(context.filesDir, "whisper")

    fun file(context: Context, model: Model): File = File(root(context), model.file)

    fun isInstalled(context: Context, model: Model): Boolean = file(context, model).length() == model.bytes

    /** Downloads [model] (0..1 to [progress]); checks its SHA-256 before it is kept. */
    suspend fun download(context: Context, model: Model, progress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        if (isInstalled(context, model)) return@withContext
        val part = File(context.cacheDir, model.file + ".part")
        try {
            val conn = URL(model.url).openConnection() as HttpURLConnection
            conn.connectTimeout = 20_000
            conn.readTimeout = 60_000
            conn.instanceFollowRedirects = true
            if (conn.responseCode != 200) throw IOException(Txt.sOr(R.string.speech_err_download, "The speech model couldn't be downloaded (%1\$s).", "HTTP ${conn.responseCode}"))
            val digest = MessageDigest.getInstance("SHA-256")
            conn.inputStream.use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    var shown = 0L
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        digest.update(buf, 0, n)
                        done += n
                        if (done - shown > 512 * 1024) {
                            shown = done
                            progress((done.toFloat() / model.bytes).coerceAtMost(0.99f))
                        }
                    }
                }
            }
            val hex = digest.digest().joinToString("") { "%02x".format(java.util.Locale.ROOT, it) }
            if (hex != model.sha256) throw IOException(Txt.sOr(R.string.speech_err_damaged, "The downloaded speech model was damaged. Try again."))
            val target = file(context, model)
            target.parentFile?.mkdirs()
            if (!part.renameTo(target)) part.copyTo(target, overwrite = true)
        } finally {
            part.delete()
        }
    }

    /** Removes downloaded models (Settings, Reset). */
    fun deleteAll(context: Context) {
        root(context).deleteRecursively()
    }
}
