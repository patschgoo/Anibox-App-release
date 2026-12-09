package io.github.patschgoo.anibox.data

import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.sync.Episode
import io.github.patschgoo.anibox.sync.LocalProgress
import io.github.patschgoo.anibox.sync.ProgressStore
import io.github.patschgoo.anibox.sync.Show
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch

/**
 * Smart downloads (0.26.0, off until you switch it on): for each show you downloaded something of, a download
 * you've watched is deleted and the next unwatched episodes come, so this device always holds the next
 * [AppSettings.downloadsAhead] of it. Shows you never downloaded are left alone; only AniBox's own download
 * folders are ever deleted, and new downloads start only off mobile data.
 */
class SmartDownloads(
    private val settings: AppSettings,
    sync: SyncRepository,
    store: ProgressStore,
    private val downloads: Downloads,
    scope: CoroutineScope,
    /** False on mobile data: new downloads then wait for Wi-Fi (deleting watched ones still happens). */
    private val onWifi: () -> Boolean,
    private val request: (Episode) -> Downloads.Request?,
    /** Where the last look is kept, so an episode watched while the app was closed still counts as "just
     *  watched" at the next start (cross-check 2026-12-01). Null in tests: kept in memory only. */
    private val memory: java.io.File? = null,
) {
    data class Plan(val remove: List<String>, val add: List<Episode>)

    companion object {
        /** What to delete and what to fetch. [have] = episode keys downloaded or on their way. [unwatchedBefore]:
         *  downloads that were unwatched the last time (null = all): only one watched since then is deleted, so a
         *  download of an episode you watched already (to see it again) stays (final review #11). Pure, for tests. */
        fun plan(shows: List<Show>, progress: Map<String, LocalProgress>, have: Set<String>, ahead: Int,
                 unwatchedBefore: Set<String>? = null): Plan {
            val remove = mutableListOf<String>()
            val add = mutableListOf<Episode>()
            for (s in shows) {
                val mine = s.episodes.filter { it.key in have }
                if (mine.isEmpty()) continue
                val watched = mine.filter { progress[it.key]?.watched == true }
                remove += watched.map { it.key }.filter { unwatchedBefore == null || it in unwatchedBefore }
                // the next unwatched episodes after the last one you watched (or the first unwatched ones)
                val lastWatched = s.episodes.indexOfLast { progress[it.key]?.watched == true }
                val next = s.episodes.drop(lastWatched + 1).filter { progress[it.key]?.watched != true && !it.local }.take(ahead)
                add += next.filter { it.key !in have }
            }
            return Plan(remove, add)
        }
    }

    /** Downloads unwatched at the last look, for the profile [seenFor] (another profile's marks delete nothing). */
    private var unwatched: Set<String>? = null
    private var seenFor: String? = null

    private fun load() {
        val f = memory ?: return
        try {
            if (!f.isFile) return
            val o = org.json.JSONObject(f.readText())
            val keys = o.optJSONArray("unwatched") ?: return
            seenFor = o.optString("profile")
            unwatched = (0 until keys.length()).map { keys.optString(it) }.filter { it.isNotEmpty() }.toSet()
        } catch (e: Exception) {
            DebugLog.w("downloads", "Smart downloads: the last look couldn't be read", e)
        }
    }

    private fun save() {
        val f = memory ?: return
        try {
            val keys = unwatched
            if (keys == null) { f.delete(); return }
            val tmp = java.io.File(f.path + ".tmp")
            tmp.writeText(org.json.JSONObject().put("profile", seenFor ?: "").put("unwatched", org.json.JSONArray(keys.sorted())).toString())
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        } catch (e: Exception) {
            DebugLog.w("downloads", "Smart downloads: the last look couldn't be kept", e)
        }
    }

    init {
        scope.launch {
            load()
            @OptIn(FlowPreview::class)
            combine(sync.library, store.state, downloads.states) { lib, progress, states -> Triple(lib, progress, states) }
                .debounce(3000)
                .collect { (lib, progress, states) ->
                    if (lib == null) return@collect
                    if (!settings.smartDownloads) { if (unwatched != null) { unwatched = null; save() }; return@collect }
                    val who = settings.profile
                    val nowUnwatched = states.keys.filter { progress[it]?.watched != true }.toSet()
                    // first look, or someone else watches now: nothing counts as "just watched" yet
                    val before = if (seenFor == who) unwatched ?: nowUnwatched else nowUnwatched
                    seenFor = who
                    if (unwatched != nowUnwatched) { unwatched = nowUnwatched; save() }
                    val p = plan(lib.shows, progress, states.keys, settings.downloadsAhead, before)
                    for (key in p.remove) downloads.remove(key)
                    if (p.add.isNotEmpty() && !onWifi()) { DebugLog.i("downloads", "Smart downloads: waiting for Wi-Fi"); return@collect }
                    for (e in p.add) {
                        DebugLog.i("downloads", "Smart downloads: fetching the next episode")
                        downloads.start({ request(e) }, e.key)
                    }
                }
        }
    }
}
