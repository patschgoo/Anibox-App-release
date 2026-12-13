package io.github.patschgoo.anibox.speech

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.castkit.capture.SourceDataSource
import io.github.patschgoo.anibox.castkit.subtitles.Cue
import io.github.patschgoo.anibox.castkit.subtitles.CueBuilder
import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.graph
import io.github.patschgoo.anibox.net.LocalDrives
import io.github.patschgoo.anibox.net.Use
import io.github.patschgoo.anibox.player.Languages
import io.github.patschgoo.anibox.stream.MediaSource
import io.github.patschgoo.anibox.sync.Episode
import io.github.patschgoo.anibox.sync.Library
import io.github.patschgoo.anibox.sync.Show
import io.github.patschgoo.anibox.ui.Txt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext

/**
 * 0.77.0: subtitles made from speech on this device (the PC's speechsubs.py, map G12): whisper.cpp listens to an
 * episode's sound and writes an SRT, kept with the downloaded subtitles in this app's own storage (never next to
 * your videos, so locks and Ask first are never touched); the player adds it at once. Nothing goes online but the
 * one-time model download (pinned, SHA-256 checked); the sound never leaves the device. One episode at a time; a
 * notification keeps AniBox running meanwhile ([SpeechService]).
 */
object SpeechSubs {
    enum class Phase { IDLE, DOWNLOADING, LISTENING, DONE, FAILED }

    data class State(
        val key: String = "",
        val title: String = "",
        val phase: Phase = Phase.IDLE,
        val fraction: Float = 0f,
        val error: String? = null,
        /** The finished subtitle file (phase DONE). */
        val file: String? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var job: Job? = null

    val busy: Boolean get() = _state.value.phase == Phase.DOWNLOADING || _state.value.phase == Phase.LISTENING

    /** Model setting (tiny/base/small) and "English" (translate) live in the speech preferences. */
    fun modelId(context: Context): String =
        context.getSharedPreferences("speech", Context.MODE_PRIVATE).getString("model", WhisperModels.DEFAULT) ?: WhisperModels.DEFAULT

    fun setModel(context: Context, id: String) {
        context.getSharedPreferences("speech", Context.MODE_PRIVATE).edit().putString("model", id).apply()
    }

    fun english(context: Context): Boolean = context.getSharedPreferences("speech", Context.MODE_PRIVATE).getBoolean("english", false)

    fun setEnglish(context: Context, on: Boolean) {
        context.getSharedPreferences("speech", Context.MODE_PRIVATE).edit().putBoolean("english", on).apply()
    }

    fun start(context: Context, lib: Library, show: Show, e: Episode) {
        if (busy) return
        val app = context.applicationContext
        val model = WhisperModels.byId(modelId(app)) ?: WhisperModels.byId(WhisperModels.DEFAULT)!!
        val english = english(app)
        val title = listOf(show.title, e.label).filter { it.isNotEmpty() }.joinToString(" · ")
        _state.value = State(e.key, title, Phase.LISTENING)
        SpeechService.start(app, title)
        job = scope.launch {
            try {
                if (!WhisperModels.isInstalled(app, model)) {
                    _state.value = _state.value.copy(phase = Phase.DOWNLOADING, fraction = 0f)
                    DebugLog.i("speech", "Downloading the ${model.id} speech model (${model.sizeMb} MB)")
                    WhisperModels.download(app, model) { f -> _state.value = _state.value.copy(fraction = f) }
                }
                _state.value = _state.value.copy(phase = Phase.LISTENING, fraction = 0f)
                val source = sourceOf(app, lib, e) ?: throw IOException(Txt.sOr(R.string.speech_err_no_file, "The episode's file couldn't be reached."))
                val g = app.graph
                val want = (listOf(g.settings.showLanguage(show.id).audio) + g.settings.effectiveLanguages(lib.prefs).audio)
                    .map { Languages.two(it) }.filter { it.isNotEmpty() }.distinct()
                val started = System.currentTimeMillis()
                val heard = listen(app, source, model, want, english) { f -> _state.value = _state.value.copy(fraction = f) }
                if (heard.cues.isEmpty()) throw IOException(Txt.sOr(R.string.speech_err_nothing, "No speech was heard in this episode."))
                val lang = if (english) "en" else heard.language.ifEmpty { "xx" }
                val f = g.subtitles.saveMade(e, lang, model.id, CueBuilder.toSrt(heard.cues))
                DebugLog.i("speech", "Subtitles from speech: ${heard.cues.size} lines ($lang, ${model.id}) in ${(System.currentTimeMillis() - started) / 1000} s")
                _state.value = _state.value.copy(phase = Phase.DONE, fraction = 1f, file = f.absolutePath)
            } catch (x: CancellationException) {
                _state.value = State()
                throw x
            } catch (x: Throwable) {
                DebugLog.w("speech", "Subtitles from speech failed", x)
                val why = (x as? IOException)?.message ?: Txt.sOr(R.string.speech_err_failed, "The speech engine stopped on this sound.")
                _state.value = _state.value.copy(phase = Phase.FAILED, error = why)
            } finally {
                SpeechService.stop(app)
            }
        }
    }

    fun cancel() {
        job?.cancel()
        job = null
        _state.value = State()
    }

    /** The DONE/FAILED card was seen: back to idle. */
    fun clear() {
        if (!busy) _state.value = State()
    }

    private class Heard(val cues: List<Cue>, val language: String)

    /** Decodes the sound track in a wanted language (else the first) to 16 kHz mono and runs whisper over it. */
    private suspend fun listen(
        context: Context,
        source: MediaSource,
        model: WhisperModels.Model,
        want: List<String>,
        english: Boolean,
        onProgress: (Float) -> Unit,
    ): Heard = withContext(Dispatchers.Default) {
        val extractor = MediaExtractor()
        extractor.setDataSource(SourceDataSource(source))
        var decoder: MediaCodec? = null
        var engine: WhisperEngine? = null
        val watcher = launch {
            try { awaitCancellation() } finally { engine?.cancel() }
        }
        try {
            val audio = (0 until extractor.trackCount).filter {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            }
            if (audio.isEmpty()) throw IOException(Txt.sOr(R.string.speech_err_no_sound, "This episode has no sound track."))
            val langs = audio.map { Languages.two(extractor.getTrackFormat(it).getString(MediaFormat.KEY_LANGUAGE).orEmpty()) }
            val pick = want.firstNotNullOfOrNull { w -> langs.indexOf(w).takeIf { it >= 0 } } ?: 0
            val track = audio[pick]
            // the track's own language helps whisper (no guessing); "auto" when the file doesn't say
            val spoken = langs[pick].takeIf { it.length == 2 } ?: ""
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            val dec = try {
                MediaCodec.createDecoderByType(mime).also { it.configure(format, null, null, 0); it.start() }
            } catch (x: Exception) {
                throw IOException(Txt.sOr(R.string.speech_err_codec, "This device can't decode the episode's sound (%1\$s).", mime.substringAfter('/')), x)
            }
            decoder = dec
            val eng = WhisperEngine(WhisperModels.file(context, model), spoken, english)
            engine = eng
            var converter: PcmConverter? = null
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var isFloat = false
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var lastReport = 0L
            while (true) {
                coroutineContext.ensureActive()
                if (!inputDone) {
                    val inIdx = dec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val size = extractor.readSampleData(dec.getInputBuffer(inIdx)!!, 0)
                        if (size < 0) {
                            dec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            dec.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIdx = dec.dequeueOutputBuffer(info, 10_000)
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = dec.outputFormat
                    rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    isFloat = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    converter = null
                } else if (outIdx >= 0) {
                    val buf = dec.getOutputBuffer(outIdx)
                    if (buf != null && info.size > 0) {
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        val b = buf.slice().order(ByteOrder.nativeOrder())
                        val samples = info.size / if (isFloat) 4 else 2
                        val pcm = FloatArray(samples) { i -> if (isFloat) b.getFloat(i * 4) else b.getShort(i * 2) / 32768f }
                        val conv = converter ?: PcmConverter(rate, channels).also { converter = it }
                        val mono = conv.convert(pcm, samples / channels)
                        eng.accept(mono, mono.size)
                    }
                    dec.releaseOutputBuffer(outIdx, false)
                    val now = System.currentTimeMillis()
                    if (now - lastReport > 2000 && durationUs > 0) {
                        lastReport = now
                        onProgress((eng.processedSeconds * 1_000_000 / durationUs).toFloat().coerceIn(0f, 0.99f))
                    }
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
            eng.finish()
            Heard(eng.cues(), spoken)
        } finally {
            watcher.cancel()
            try { decoder?.stop() } catch (_: Exception) {}
            try { decoder?.release() } catch (_: Exception) {}
            extractor.release()
            try { engine?.close() } catch (_: Exception) {}
        }
    }

    /** The episode's file: on this device's own drive, else on its share. */
    private fun sourceOf(context: Context, lib: Library, e: Episode): MediaSource? {
        val g = context.graph
        val share = lib.share(e.share) ?: return null
        LocalDrives.file(share.share, e.path)?.let { f -> return fileSource(f) }
        val conn = g.shares.connection(share.host, share.share, g.sync.hints(share.host, share.address, share.tailscale), Use.DOWNLOAD)
        return conn.mediaSource(e.path)
    }

    private fun fileSource(f: File): MediaSource = object : MediaSource {
        override val length: Long get() = f.length()
        override fun open(offset: Long): InputStream = FileInputStream(f).also { if (offset > 0) it.channel.position(offset) }
    }
}
