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

    init {
        scope.launch {
            @OptIn(FlowPreview::class)
            combine(sync.library, store.state, downloads.states) { lib, progress, states -> Triple(lib, progress, states) }
                .debounce(3000)
                .collect { (lib, progress, states) ->
                    if (lib == null || !settings.smartDownloads) { unwatched = null; return@collect }
                    val who = settings.profile
                    val nowUnwatched = states.keys.filter { progress[it]?.watched != true }.toSet()
                    // first look, or someone else watches now: nothing counts as "just watched" yet
                    val before = if (seenFor == who) unwatched ?: nowUnwatched else nowUnwatched
                    seenFor = who
                    unwatched = nowUnwatched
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
