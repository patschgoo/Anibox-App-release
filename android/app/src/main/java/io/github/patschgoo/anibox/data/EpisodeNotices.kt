package io.github.patschgoo.anibox.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import io.github.patschgoo.anibox.MainActivity
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.sync.Episode
import io.github.patschgoo.anibox.sync.LocalProgress
import io.github.patschgoo.anibox.sync.ProgressStore
import io.github.patschgoo.anibox.sync.Show
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * A notice when the library brings new episodes of a show you're watching (0.26.0): after each sync this device
 * compares the episodes of the shows you've started with the ones it saw last time. The first time it only
 * remembers. Nothing is asked online; the notice opens the show.
 */
class EpisodeNotices(private val context: Context, private val baseFile: File, private val settings: AppSettings) {
    companion object {
        const val CHANNEL = "new_episodes"

        /** Shows you've started (not finished) with episodes that weren't there before. Pure, for tests. */
        fun find(seen: Map<String, Set<String>>?, shows: List<Show>, progress: Map<String, LocalProgress>): List<Pair<Show, List<Episode>>> {
            if (seen == null) return emptyList()
            return shows.mapNotNull { s ->
                val started = s.episodes.any { (progress[it.key]?.updated ?: 0.0) > 0 }
                val before = seen[s.id] ?: return@mapNotNull null // a show that is new itself isn't "new episodes"
                if (!started) return@mapNotNull null
                val fresh = s.episodes.filter { it.key !in before && progress[it.key]?.watched != true }
                if (fresh.isEmpty()) null else s to fresh
            }
        }

        fun snapshot(shows: List<Show>): Map<String, Set<String>> = shows.associate { s -> s.id to s.episodes.map { it.key }.toSet() }

        /**
         * Review INT-011: what each profile saw is kept on its own (the library is that profile's filtered one), so a
         * switch neither forgets nor re-remembers another profile's shows. The main profile keeps the old file.
         */
        fun fileFor(base: File, profile: String): File {
            if (profile.isEmpty() || ProgressStore.sameProfile(profile, io.github.patschgoo.anibox.sync.ProgressLine.MAIN)) return base
            val safe = profile.lowercase().filter { it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' }.take(40)
                .ifEmpty { profile.lowercase().hashCode().toUInt().toString(16) }
            return File(base.parentFile, base.nameWithoutExtension + "-" + safe + ".json")
        }
    }

    @Volatile private var lastProfile: String? = null
    private val file: File get() = fileFor(baseFile, settings.profile)

    private fun load(): Map<String, Set<String>>? = try {
        if (!file.isFile) null else JSONObject(file.readText()).let { o ->
            o.keys().asSequence().associateWith { k -> o.getJSONArray(k).let { a -> (0 until a.length()).map { a.getString(it) }.toSet() } }
        }
    } catch (_: Exception) {
        null
    }

    private fun save(map: Map<String, Set<String>>) {
        try {
            file.parentFile?.mkdirs()
            val o = JSONObject()
            for ((k, v) in map) o.put(k, JSONArray(v.toList()))
            val tmp = File(file.path + ".tmp")
            tmp.writeText(o.toString())
            tmp.renameTo(file)
        } catch (e: Exception) {
            DebugLog.w("notices", "Couldn't keep the episode list", e)
        }
    }

    /** Called with each new library: notices for what's new, then remember what's there now. */
    fun check(shows: List<Show>, progress: Map<String, LocalProgress>) {
        val profile = settings.profile
        if (lastProfile != null && lastProfile != profile) cancelAll() // review INT-011: another profile's titles go
        lastProfile = profile
        val found = find(load(), shows, progress)
        save(snapshot(shows))
        if (!settings.newEpisodeNotices) return
        for ((show, eps) in found.take(5)) notify(show, eps)
    }

    /** Takes this device's new-episode notices away (a profile switch: a PIN profile's show titles mustn't stay). */
    fun cancelAll() {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        try {
            nm.activeNotifications.filter { it.tag?.startsWith("new:") == true }.forEach { nm.cancel(it.tag, it.id) }
        } catch (e: Exception) {
            DebugLog.w("notices", "Couldn't take the notices away", e)
        }
    }

    private fun notify(show: Show, eps: List<Episode>) {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.ideas_notices), NotificationManager.IMPORTANCE_DEFAULT))
        }
        val open = Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW)
            .setData(Uri.Builder().scheme("anibox").authority("show").appendQueryParameter("show", show.id).build())
        val pi = PendingIntent.getActivity(context, show.id.hashCode(), open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val text = context.resources.getQuantityString(R.plurals.ideas_new_eps, eps.size, eps.size)
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(show.title)
            .setContentText(text)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        try { nm.notify("new:" + show.id, 1, n) } catch (e: Exception) { DebugLog.w("notices", "Couldn't show the notice", e) }
    }
}

/** Runs [EpisodeNotices.check] for every library the sync brings. */
fun watchEpisodeNotices(n: EpisodeNotices, sync: SyncRepository, store: ProgressStore, scope: CoroutineScope) {
    scope.launch {
        var last: Any? = null
        sync.library.collect { lib ->
            if (lib == null || lib === last) return@collect
            last = lib
            n.check(lib.shows, store.state.value)
        }
    }
}
