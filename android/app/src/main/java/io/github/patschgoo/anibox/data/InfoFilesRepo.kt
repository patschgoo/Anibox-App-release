package io.github.patschgoo.anibox.data

import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.home.InfoFiles
import io.github.patschgoo.anibox.home.NfoEpisode
import io.github.patschgoo.anibox.home.NfoRule
import io.github.patschgoo.anibox.home.NfoShow
import io.github.patschgoo.anibox.home.NfoTarget
import io.github.patschgoo.anibox.home.TitleEntry
import io.github.patschgoo.anibox.net.LocalDrives
import io.github.patschgoo.anibox.sync.Library
import io.github.patschgoo.anibox.sync.Show
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/** A show that could get info files, and why not when it can't. */
data class InfoShow(val id: String, val title: String, val library: String, val episodes: Int, val why: String = "", val ask: Boolean = false)

/** What a write would do, before you say yes. [scope] is "test" or a library name; [askShows]: shows that ask first
 *  and got no yes for this write (their files are left out). */
data class InfoPreview(val scope: String, val title: String, val plan: InfoFiles.Plan, val askShows: List<String>)

data class InfoState(
    val busy: Boolean = false,
    /** The test show ("" = none written yet) and whether you said it looks right in Plex. */
    val testShow: String = "",
    val testTitle: String = "",
    val testGood: Boolean = false,
    val preview: InfoPreview? = null,
    /** Files the last write put down that can still be taken back. */
    val lastWrite: Int = 0,
    val message: String = "",
    val error: Boolean = false,
)

/**
 * Info files for Plex written by this device (step 3 of the home-base plan), only to its own drives and only after
 * one test show looked right in Plex. The rules are the PC's: a locked show gets nothing, a semi-locked one only once
 * you approved it, an open one needs a sure match; an episode locked by hand gets nothing; Ask first needs a yes each
 * time; your own files and files AniBox on the PC wrote are never replaced. Every write can be undone.
 */
class InfoFilesRepo(
    private val dir: File,
    private val sync: SyncRepository,
    private val home: HomeBase,
    private val scope: CoroutineScope,
) {
    companion object {
        /** Libraries among [shows]: (name, shows that may get files, all shows). */
        fun libraries(shows: List<InfoShow>): List<Triple<String, Int, Int>> = shows.groupBy { it.library }
            .map { (n, l) -> Triple(n, l.count { it.why.isEmpty() }, l.size) }.sortedBy { it.first.lowercase() }
    }

    private val stateFile get() = File(dir, "state.json")
    val undoFile get() = File(dir, "nfo-undo.jsonl")
    private val mutex = Mutex()
    private val _state = MutableStateFlow(load())
    val state: StateFlow<InfoState> = _state.asStateFlow()

    private fun load(): InfoState {
        val o = try { JSONObject(stateFile.readText()) } catch (_: Exception) { JSONObject() }
        return InfoState(
            testShow = o.optString("testShow"), testTitle = o.optString("testTitle"), testGood = o.optBoolean("testGood"),
            lastWrite = try { InfoFiles.lastWrite(undoFile) } catch (_: Exception) { 0 },
        )
    }

    private fun save(s: InfoState) {
        dir.mkdirs()
        val o = JSONObject().put("testShow", s.testShow).put("testTitle", s.testTitle).put("testGood", s.testGood)
        val tmp = File(dir, "state.json.tmp")
        tmp.writeText(o.toString())
        if (!tmp.renameTo(stateFile)) { stateFile.delete(); tmp.renameTo(stateFile) }
    }

    private fun library(): Library? = sync.decided ?: sync.library.value

    // -- which shows ------------------------------------------------------------------------------------------------

    /** The share name of a show's episodes when they're all on this device's drives, else null. */
    private fun onHere(lib: Library, s: Show): Boolean {
        if (s.episodes.isEmpty()) return false
        return s.episodes.all { e ->
            val share = lib.shares.firstOrNull { it.id == e.share }?.share ?: return@all false
            !e.local && e.path.isNotEmpty() && LocalDrives.root(share) != null
        }
    }

    /** The PC's lock rule (routes_nfo `_is_nfo_rule` + `_apply_locks`) for one show. */
    fun rule(lib: Library, s: Show, confirmed: Boolean = false): NfoRule {
        val sure = s.certain || s.manual || s.review == "approved"
        return when {
            s.lock == "locked" || s.review == "locked" -> NfoRule(false, false, reason = "locked")
            // without the PC's per-episode locks (before 1.41.1) an episode locked by hand can't be told apart
            !lib.episodeLocks && s.by != "home" -> NfoRule(false, false, reason = "update AniBox on the PC first")
            s.lock == "semi" && s.review != "approved" -> NfoRule(false, false, reason = "not approved yet")
            !sure -> NfoRule(false, false, reason = "match not certain")
            else -> NfoRule(true, mayUpdate = true, ask = s.ask, confirmed = confirmed)
        }
    }

    /** Why a show can't get info files here ("" = it can). */
    private fun why(lib: Library, s: Show): String = when {
        s.malId.isNullOrEmpty() -> "unmatched"
        !onHere(lib, s) -> "elsewhere"
        else -> rule(lib, s).let { r -> if (r.allowed) "" else r.reason }
    }

    /** Every show on this device's drives, with what stands in the way ("" = may get info files). */
    fun shows(): List<InfoShow> {
        val lib = library() ?: return emptyList()
        return lib.shows.filter { onHere(lib, it) }.map { s ->
            InfoShow(s.id, s.title, s.library, s.episodes.size, why(lib, s), s.ask)
        }.sortedWith(compareBy({ it.why.isNotEmpty() }, { it.title.lowercase() }))
    }

    /** Libraries on this device's drives: (name, shows that may get files, all shows). */
    fun libraries(): List<Triple<String, Int, Int>> = libraries(shows())

    // -- the plan ------------------------------------------------------------------------------------------------------

    /** A library of films (Plex movie library): its own kind, or every folder one video and most of them films. */
    private fun films(lib: Library, name: String): Boolean {
        val kind = lib.libraries.firstOrNull { it.name == name }?.kind
        if (kind == "movies") return true
        if (kind != "anime") return false
        val shows = lib.shows.filter { it.library == name }
        if (shows.isEmpty() || shows.any { it.episodes.size != 1 }) return false
        return shows.count { it.type.equals("MOVIE", true) } * 5 >= shows.size * 4
    }

    private fun target(lib: Library, s: Show, titles: Map<String, TitleEntry>?, confirmed: Boolean, films: Boolean): NfoTarget {
        val entry = s.malId?.let { titles?.get(it) }
        val show = NfoShow(
            id = s.id, title = s.title, originalTitle = s.originalTitle, sortTitle = s.sortTitle, plot = s.description,
            picture = entry?.picture.orEmpty(), malId = s.malId, anilistId = s.anilistId, genres = s.genres, year = s.year,
            studio = s.studio, type = s.type.ifEmpty { entry?.type.orEmpty() }, malEpisodes = entry?.episodes,
            movie = films && s.episodes.size == 1,
        )
        val episodes = s.episodes.map { e ->
            val share = lib.shares.first { it.id == e.share }.share
            NfoEpisode(File(LocalDrives.root(share)!!, e.path), e.file, e.season, e.number, e.title, e.plot, e.image, e.locked)
        }
        val posterFile = s.poster.takeIf { it.isNotEmpty() }?.let { name -> home.syncFolder()?.let { File(File(it, "posters"), name) } }
        return NfoTarget(show, episodes, rule(lib, s, confirmed), posterFile?.let { f -> { f.takeIf { it.isFile && it.length() <= 20L * 1024 * 1024 }?.readBytes() } })
    }

    /** Works out what writing info files for [ids] would do (reads only). [scope] "test" or the library's name. */
    fun preview(scopeName: String, ids: List<String>, confirmAsk: Set<String> = emptySet()) {
        scope.launch {
            mutex.withLock {
                _state.update { it.copy(busy = true, message = "", error = false) }
                try {
                    val p = withContext(Dispatchers.IO) {
                        val lib = library() ?: throw IllegalStateException("no library")
                        val titles = home.titleList(false)?.first
                        val shows = lib.shows.filter { it.id in ids && why(lib, it).isEmpty() }
                        val filmLibs = shows.map { it.library }.toSet().filter { films(lib, it) }.toSet()
                        val plan = InfoFiles.plan(shows.map { target(lib, it, titles, it.id in confirmAsk, it.library in filmLibs) })
                        val title = if (scopeName == "test") shows.firstOrNull()?.title.orEmpty() else scopeName
                        InfoPreview(scopeName, title, plan, shows.filter { it.ask && it.id !in confirmAsk }.map { it.id })
                    }
                    _state.update { it.copy(busy = false, preview = p) }
                } catch (e: Exception) {
                    DebugLog.w("InfoFiles", "preview failed: ${e.javaClass.simpleName}")
                    _state.update { it.copy(busy = false, message = e.message.orEmpty(), error = true) }
                }
            }
        }
    }

    fun closePreview() = _state.update { it.copy(preview = null) }

    /** Writes what the preview showed (each file checked once more right before). */
    fun write() {
        val p = _state.value.preview ?: return
        scope.launch {
            mutex.withLock {
                _state.update { it.copy(busy = true) }
                val r = withContext(Dispatchers.IO) {
                    try { InfoFiles.write(p.plan, undoFile) } catch (e: Exception) {
                        DebugLog.w("InfoFiles", "write failed: ${e.javaClass.simpleName}")
                        InfoFiles.Result(0, 0, 0, 0, 1, listOf(e.message.orEmpty()))
                    }
                }
                DebugLog.i("InfoFiles", "wrote ${r.created} new, ${r.updated} updated, ${r.aborted} left alone, ${r.failed} failed (${p.scope})")
                val next = _state.value.let { s ->
                    if (p.scope == "test" && r.written > 0) s.copy(testShow = p.plan.toWrite.first().show, testTitle = p.title, testGood = false) else s
                }.copy(
                    busy = false, preview = null, lastWrite = InfoFiles.lastWrite(undoFile),
                    message = io.github.patschgoo.anibox.ui.Txt.sOr(
                        io.github.patschgoo.anibox.R.string.nfo_written, "Done: %1${'$'}d new, %2${'$'}d updated, %3${'$'}d left alone.",
                        r.created, r.updated, r.aborted + r.failed,
                    ),
                    error = r.failed > 0,
                )
                save(next)
                _state.value = next
            }
        }
    }

    /** Takes back the last write (only files still exactly as written). */
    fun undo() {
        scope.launch {
            mutex.withLock {
                _state.update { it.copy(busy = true) }
                val wasTest = _state.value.let { it.testShow.isNotEmpty() && !it.testGood }
                val u = withContext(Dispatchers.IO) { InfoFiles.undo(undoFile) }
                DebugLog.i("InfoFiles", "undo: ${u.removed} removed, ${u.restored} put back, ${u.kept} kept, ${u.failed} failed")
                val next = _state.value.copy(
                    busy = false, lastWrite = InfoFiles.lastWrite(undoFile),
                    testShow = if (wasTest) "" else _state.value.testShow, testTitle = if (wasTest) "" else _state.value.testTitle,
                    message = io.github.patschgoo.anibox.ui.Txt.sOr(
                        io.github.patschgoo.anibox.R.string.nfo_undone, "Taken back: %1${'$'}d files. %2${'$'}d you changed since stay.",
                        u.removed + u.restored, u.kept,
                    ),
                    error = u.failed > 0,
                )
                save(next)
                _state.value = next
            }
        }
    }

    /** "It looks right in Plex": whole libraries can be written from now on. */
    fun testLooksRight() {
        val next = _state.value.copy(testGood = true, message = "")
        save(next)
        _state.value = next
    }

    /** Pick another test show (the files of the first one stay). */
    fun newTest() {
        val next = _state.value.copy(testShow = "", testTitle = "", testGood = false, message = "")
        save(next)
        _state.value = next
    }
}
