package io.github.patschgoo.anibox.tv

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.tv.TvContract
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.library.Watching
import io.github.patschgoo.anibox.sync.LocalProgress
import java.io.File
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch

/**
 * "Continue watching" on the Shield's home screen (Android TV's Watch Next row, Android 8+). The shows you're
 * in the middle of, the same list as AniBox's own Continue watching, each opening AniBox right at that
 * episode. Only this app's own rows are written or removed; nothing else on the home screen changes.
 */
object WatchNext {
    /** One card on the home screen. [link] opens AniBox at this episode (anibox://play/…). */
    data class Row(
        val showId: String,
        val episodeKey: String,
        val title: String,
        val episodeTitle: String,
        val positionMs: Long,
        val durationMs: Long,
        val lastPlayedMs: Long,
        val poster: String,
        val link: String,
        /** Started but not finished = "continue"; else "next" (the next episode after one you finished). */
        val continuing: Boolean,
    )

    const val MAX_ROWS = 10
    const val SCHEME = "anibox"

    fun link(showId: String, episodeKey: String): String =
        Uri.Builder().scheme(SCHEME).authority("play").appendQueryParameter("show", showId).appendQueryParameter("ep", episodeKey).build().toString()

    /** (show id, episode key) from a link made by [link], or null. */
    fun parse(uri: Uri?): Pair<String, String>? {
        if (uri == null || uri.scheme != SCHEME || uri.authority != "play") return null
        val show = uri.getQueryParameter("show") ?: return null
        val ep = uri.getQueryParameter("ep") ?: return null
        return show to ep
    }

    /** The rows to show: AniBox's Continue watching, newest first, at most [MAX_ROWS]. Pure, for tests. */
    fun rows(shows: List<io.github.patschgoo.anibox.sync.Show>, progress: Map<String, LocalProgress>, linkOf: (String, String) -> String = ::link,
             spoilerFree: Boolean = false,
             /** 0.60.0 (review D5): fillers/recaps passed over with the skip settings on. */
             skip: (io.github.patschgoo.anibox.sync.Episode) -> Boolean = { false }): List<Row> =
        Watching.continueWatching(shows, progress, MAX_ROWS, { !it.local }, skip).mapNotNull { card ->
            val next = card.next ?: return@mapNotNull null
            val p = progress[next.episode.key]
            val dur = (p?.duration?.takeIf { it > 0 } ?: next.episode.duration ?: 0.0)
            // spoiler-free mode (0.35.0): the next episode is never watched yet, so only "Episode 5"
            val label = if (spoilerFree) next.episode.label else next.episode.title.ifBlank { next.episode.label }
            Row(
                showId = card.show.id, episodeKey = next.episode.key, title = card.show.title,
                episodeTitle = label, positionMs = (next.start * 1000).toLong(), durationMs = (dur * 1000).toLong(),
                lastPlayedMs = (card.lastPlayed * 1000).toLong(), poster = card.show.poster,
                link = linkOf(card.show.id, next.episode.key), continuing = next.start > 0,
            )
        }

    // -- writing to the home screen ----------------------------------------------------------------------

    private const val AUTHORITY_SUFFIX = ".watchnext"
    private val LAUNCHERS = listOf("com.google.android.tvlauncher", "com.google.android.apps.tv.launcherx", "com.android.tv.settings")

    /** Replaces this app's Watch Next rows with [rows]. [poster] gives a poster file for a show (or null). */
    fun publish(context: Context, rows: List<Row>, poster: (Row) -> File?) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val cr = context.contentResolver
        try {
            val old = mutableMapOf<String, Long>()
            // only this app's rows: the provider gives an app without ACCESS_ALL_EPG_DATA only its own and refuses any
            // selection ("Selection not allowed", the Shield on 0.67.0), so the question has none
            cr.query(TvContract.WatchNextPrograms.CONTENT_URI, arrayOf(TvContract.WatchNextPrograms._ID, TvContract.WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID),
                null, null, null)?.use { c ->
                while (c.moveToNext()) c.getString(1)?.let { old[it] = c.getLong(0) }
            }
            val keep = rows.map { it.showId }.toSet()
            for ((id, rowId) in old) {
                if (id !in keep) cr.delete(TvContract.buildWatchNextProgramUri(rowId), null, null)
            }
            for (r in rows) {
                val v = values(context, r, poster(r))
                val rowId = old[r.showId]
                if (rowId != null) cr.update(TvContract.buildWatchNextProgramUri(rowId), v, null, null)
                else cr.insert(TvContract.WatchNextPrograms.CONTENT_URI, v)
            }
        } catch (e: Exception) {
            // Not an Android TV home screen (a phone), or the launcher refused: nothing else depends on it.
            DebugLog.w("watchnext", "Couldn't update the home screen's Continue watching", e)
        }
    }

    private fun values(context: Context, r: Row, posterFile: File?): ContentValues = ContentValues().apply {
        put(TvContract.WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID, r.showId)
        put(TvContract.WatchNextPrograms.COLUMN_TYPE, TvContract.WatchNextPrograms.TYPE_TV_EPISODE)
        put(
            TvContract.WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE,
            if (r.continuing) TvContract.WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE else TvContract.WatchNextPrograms.WATCH_NEXT_TYPE_NEXT,
        )
        put(TvContract.WatchNextPrograms.COLUMN_TITLE, r.title)
        if (r.episodeTitle.isNotBlank()) put(TvContract.WatchNextPrograms.COLUMN_EPISODE_TITLE, r.episodeTitle)
        if (r.durationMs > 0) put(TvContract.WatchNextPrograms.COLUMN_DURATION_MILLIS, r.durationMs.toInt())
        if (r.continuing) put(TvContract.WatchNextPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS, r.positionMs.toInt())
        put(TvContract.WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS, r.lastPlayedMs)
        put(TvContract.WatchNextPrograms.COLUMN_INTENT_URI, Intent(Intent.ACTION_VIEW, Uri.parse(r.link)).setPackage(context.packageName).toUri(Intent.URI_INTENT_SCHEME))
        put(TvContract.WatchNextPrograms.COLUMN_POSTER_ART_ASPECT_RATIO, TvContract.WatchNextPrograms.ASPECT_RATIO_2_3)
        posterUri(context, posterFile)?.let { put(TvContract.WatchNextPrograms.COLUMN_POSTER_ART_URI, it.toString()) }
    }

    /** The poster as a content:// link the home screen may read (copied into files/watchnext/). */
    private fun posterUri(context: Context, file: File?): Uri? {
        if (file == null || !file.isFile) return null
        return try {
            val dir = File(context.filesDir, "watchnext").apply { mkdirs() }
            val copy = File(dir, file.name)
            if (!copy.isFile || copy.length() != file.length()) file.copyTo(copy, overwrite = true)
            val uri = FileProvider.getUriForFile(context, context.packageName + AUTHORITY_SUFFIX, copy)
            for (p in LAUNCHERS) {
                try { context.grantUriPermission(p, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            }
            uri
        } catch (e: Exception) {
            DebugLog.w("watchnext", "No poster for the home screen", e)
            null
        }
    }

    /** Removes every row this app put there (e.g. when the profile changes to one with nothing started). */
    fun clear(context: Context) = publish(context, emptyList()) { null }
}

/** Its own class, so the home screen's poster links don't share a FileProvider with the debug report. */
class WatchNextFiles : FileProvider()

/** Keeps the TV home screen's row in step with the library and your progress (on Android TV only). */
class WatchNextPublisher(
    private val context: Context,
    private val sync: io.github.patschgoo.anibox.data.SyncRepository,
    private val store: io.github.patschgoo.anibox.sync.ProgressStore,
    scope: kotlinx.coroutines.CoroutineScope,
    /** Spoiler-free mode for this library (AppSettings.spoilerFree): episode titles stay off the home screen. */
    private val spoilerFree: (io.github.patschgoo.anibox.sync.Library) -> Boolean = { false },
    /** 0.60.0 (review D5): which episodes the row passes over for this library (the skip-filler/recap settings). */
    private val skipOf: (io.github.patschgoo.anibox.sync.Library) -> (io.github.patschgoo.anibox.sync.Episode) -> Boolean = { { false } },
) {
    init {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && io.github.patschgoo.anibox.ui.isTv(context)) {
            scope.launch {
                @OptIn(kotlinx.coroutines.FlowPreview::class)
                kotlinx.coroutines.flow.combine(sync.library, store.state) { lib, progress -> lib to progress }
                    .debounce(4000)
                    .collect { (lib, progress) ->
                        if (lib == null) return@collect
                        // a PIN profile's shows don't stay on the launcher for everyone (final review #26)
                        if (sync.activeHasPin()) { WatchNext.clear(context); return@collect }
                        val rows = WatchNext.rows(lib.shows, progress, spoilerFree = spoilerFree(lib), skip = skipOf(lib))
                        val posters = rows.associate { r -> r.showId to (if (r.poster.isBlank()) null else runCatching { sync.poster(r.poster) }.getOrNull()) }
                        WatchNext.publish(context, rows) { posters[it.showId] }
                    }
            }
        }
    }
}
