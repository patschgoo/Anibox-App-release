package io.github.patschgoo.anibox.ui

import android.content.Context
import android.content.Intent
import android.speech.RecognizerIntent
import io.github.patschgoo.anibox.R

/** Speaking a show's name into the Library search (the remote's or phone's microphone, Android's own recognizer). */
object VoiceSearch {
    fun intent(context: Context): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_PROMPT, context.getString(R.string.voice_search_hint))
        .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)

    /** Whether this device has a speech recognizer to start. */
    fun available(context: Context): Boolean = try {
        intent(context).resolveActivity(context.packageManager) != null
    } catch (_: Exception) {
        false
    }

    /** The recognized words, or null. */
    fun text(data: Intent?): String? =
        data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
}
