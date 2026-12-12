package io.github.patschgoo.anibox.data

import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.extras.ChEpisode
import io.github.patschgoo.anibox.extras.ChannelBreaks
import io.github.patschgoo.anibox.extras.ChItem
import io.github.patschgoo.anibox.extras.ChShow
import io.github.patschgoo.anibox.extras.ChSource
import io.github.patschgoo.anibox.extras.ChState
import io.github.patschgoo.anibox.extras.ChannelLibrary
import io.github.patschgoo.anibox.extras.Channels
import io.github.patschgoo.anibox.extras.OnAir
import io.github.patschgoo.anibox.net.NaturalOrder
import io.github.patschgoo.anibox.sync.ChannelInfo
import io.github.patschgoo.anibox.sync.Library
import io.github.patschgoo.anibox.sync.LocalProgress
import io.github.patschgoo.anibox.ui.Txt
import org.json.JSONObject
import java.io.File

/** A channel and what's on it right now. [missed]: what ended in the last 3 hours, for "Missed it?". */
data class ChannelNow(val channel: ChannelInfo, val onAir: OnAir, val missed: ChItem? = null)

/**
 * Your own TV channels on this device. The channels are made on the PC (library.json "channels"); this device keeps
 * its own copy of each schedule in `filesDir/channels/<id>.json` and goes on from the PC's, so a channel keeps airing
 * while the PC is off. Nothing is written anywhere else.
 */
class ChannelsRepo(private val dir: File) {
    companion object {
        /** "Missed it?" offers what ended this long ago, from the start (like the PC). */
        const val MISSED_SECONDS = 3 * 3600.0
    }

    private val states = HashMap<String, ChState>()

    private fun file(id: String) = File(dir, id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(60) + ".json")

    private fun own(id: String): ChState? = states[id] ?: try {
        Channels.stateFromJson(JSONObject(file(id).readText()))?.also { states[id] = it }
    } catch (_: Exception) { null }

    private fun save(id: String, st: ChState) {
        states[id] = st
        try {
            dir.mkdirs()
            val tmp = File(dir, file(id).name + ".tmp")
            tmp.writeText(Channels.stateToJson(st).toString())
            if (!tmp.renameTo(file(id))) { file(id).delete(); tmp.renameTo(file(id)) }
        } catch (e: Exception) { DebugLog.w("channels", "Couldn't save a channel's schedule", e) }
    }

    /** The library as the schedule engine sees it. */
    class Source(private val lib: Library, private val progress: Map<String, LocalProgress>) : ChannelLibrary {
        private fun chShow(s: io.github.patschgoo.anibox.sync.Show) = ChShow(
            s.id, s.title, s.episodes.filter { lib.playable(it) }.map { ChEpisode(it.key, it.label, it.file) },
        )

        override fun shows(src: ChSource): List<ChShow> = when (src.kind) {
            "show" -> listOfNotNull(lib.show(src.id)?.let(::chShow))
            "collection" -> lib.collections.firstOrNull { it.id == src.id }?.shows.orEmpty().mapNotNull { lib.show(it)?.let(::chShow) }
            else -> lib.shows.filter { it.library == src.id }.sortedWith { a, b -> NaturalOrder.compare(a.title.ifEmpty { a.folder }, b.title.ifEmpty { b.folder }) }.map(::chShow)
        }.filter { it.episodes.isNotEmpty() }

        override fun length(show: ChShow, ep: ChEpisode): Double {
            progress[ep.key]?.duration?.takeIf { it >= 60 }?.let { return it }
            val s = lib.show(show.id)
            s?.episodes?.firstOrNull { it.key == ep.key }?.duration?.takeIf { it >= 60 }?.let { return it }
            s?.episodeLength?.takeIf { it >= 60 }?.let { return it }
            val film = s != null && (s.kind == "movie" || s.type.equals("MOVIE", true))
            return if (film) 6000.0 else 1440.0
        }

        override fun watched(key: String): Boolean = progress[key]?.watched == true

        override fun repeatLabel(catchup: Boolean): String =
            if (catchup) Txt.sOr(R.string.ch_catchup, "Catch-up") else Txt.sOr(R.string.ch_mark_repeat, "Repeat")

        override fun clips(): List<io.github.patschgoo.anibox.extras.ChClip> = lib.clips

        override fun chapters(key: String): List<Double>? = lib.chapters[key]

        override fun label(src: ChSource): String = when (src.kind) {
            "show" -> lib.show(src.id)?.title ?: ""
            "collection" -> lib.collections.firstOrNull { it.id == src.id }?.name ?: ""
            else -> src.id
        }
    }

    /** What's on every channel at [now] (unix seconds). Builds ahead and saves when needed. */
    @Synchronized
    fun now(lib: Library, progress: Map<String, LocalProgress>, now: Double = System.currentTimeMillis() / 1000.0, raw: Boolean = false, least: Double = 0.0): List<ChannelNow> {
        if (lib.channels.isEmpty()) return emptyList()
        val src = Source(lib, progress)
        return lib.channels.mapNotNull { c ->
            try {
                val (st, changed) = Channels.ensure(c.def, own(c.def.id), c.playout, now, src, least = least)
                if (changed) save(c.def.id, st)
                val missed = if (c.def.missed) ChannelBreaks.merged(st.items).lastOrNull { !it.off && it.e <= now && it.e >= now - MISSED_SECONDS } else null
                ChannelNow(c, Channels.now(c.def, st, now, src, raw = raw), missed)
            } catch (e: Exception) {
                DebugLog.w("channels", "Channel ${c.def.number} couldn't be worked out", e); null
            }
        }
    }

    /** What's on [id] at [now], or null when the channel isn't there. [raw]: breaks and an episode's two parts as
     * they are (what this device's player plays); otherwise as the guide shows them. */
    fun on(lib: Library, progress: Map<String, LocalProgress>, id: String, now: Double = System.currentTimeMillis() / 1000.0, raw: Boolean = false, least: Double = 0.0): ChannelNow? =
        now(lib.copy(channels = lib.channels.filter { it.def.id == id }), progress, now, raw, least).firstOrNull()

    /** The channel [step] places up (1) or down (-1) from [id], by number, wrapping round. */
    fun neighbour(lib: Library, id: String, step: Int): String? {
        val list = lib.channels
        if (list.isEmpty()) return null
        val i = list.indexOfFirst { it.def.id == id }.coerceAtLeast(0)
        return list[Math.floorMod(i + step, list.size)].def.id
    }

    /** The next [hours] hours on [id], from [now] (what's on now included), as the guide shows them: a break counts
     * as part of what comes before it (Plex Live TV and the guide never see breaks). */
    fun guide(lib: Library, progress: Map<String, LocalProgress>, id: String, now: Double = System.currentTimeMillis() / 1000.0, hours: Int = 24): List<ChItem> {
        on(lib, progress, id, now, least = hours * 3600.0) ?: return emptyList()
        val st = synchronized(this) { states[id] } ?: return emptyList()
        return synchronized(this) { ChannelBreaks.merged(st.items).filter { it.e > now && it.s < now + hours * 3600.0 } }
    }
}
