package io.github.patschgoo.anibox.data

import android.content.Context
import io.github.patschgoo.anibox.AppGraph
import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.live.BurnIn
import io.github.patschgoo.anibox.live.BurnInProgress
import io.github.patschgoo.anibox.live.BurnInResult
import io.github.patschgoo.anibox.net.LocalDrives
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File

/** A show the test can use: its first episode is on this device's own drives. */
data class BurnInShow(val id: String, val title: String, val library: String, val subs: String, val styled: Boolean)

data class BurnInState(
    val running: Boolean = false,
    val title: String = "",
    val progress: BurnInProgress = BurnInProgress(),
    val result: BurnInResult? = null,
)

/**
 * "Subtitles in the picture (test)": runs [BurnIn] on one episode from this device's drives and keeps the last
 * result (also in the debug log). Nothing on the drives or in Plex changes.
 */
class BurnInRepo(private val app: Context, private val graph: AppGraph) {
    private val prefs = app.getSharedPreferences("burnin", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(BurnInState(result = loadResult()))
    val state: StateFlow<BurnInState> = _state.asStateFlow()
    @Volatile private var test: BurnIn? = null

    /** Shows whose first episode is on this device, styled (ASS) subtitles first, then any subtitles. */
    fun shows(): List<BurnInShow> {
        val lib = graph.sync.library.value ?: return emptyList()
        return lib.shows.mapNotNull { sh ->
            val e = sh.episodes.firstOrNull { lib.playable(it) } ?: return@mapNotNull null
            val share = lib.share(e.share) ?: return@mapNotNull null
            LocalDrives.file(share.share, e.path) ?: return@mapNotNull null
            BurnInShow(sh.id, sh.title, sh.library, sh.subs.joinToString(", "), sh.subWarn)
        }.sortedWith(compareBy<BurnInShow>({ !it.styled }, { it.subs.isEmpty() }, { it.title.lowercase() }))
    }

    fun start(showId: String) {
        if (_state.value.running) return
        val lib = graph.sync.library.value ?: return
        val show = lib.show(showId) ?: return
        val e = show.episodes.firstOrNull { lib.playable(it) } ?: return
        val share = lib.share(e.share) ?: return
        val file: File = LocalDrives.file(share.share, e.path) ?: return
        val name = listOf(show.title, e.label).filter { it.isNotEmpty() }.joinToString(" · ")
        val subLangs = io.github.patschgoo.anibox.player.Languages.expand(graph.settings.effectiveLanguages(lib.prefs).subs).joinToString(",")
        _state.value = _state.value.copy(running = true, title = name, progress = BurnInProgress(goal = BurnIn.GOAL_SECONDS))
        Thread({
            val wake = (app.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager)
                ?.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "AniBox:burnin")
            val result = try {
                wake?.acquire(30 * 60 * 1000L)
                val t = BurnIn(app, file, name, subLangs, graph.settings.effectiveLanguages(lib.prefs).audio) { p -> _state.value = _state.value.copy(progress = p) }
                test = t
                t.run()
            } catch (ex: Throwable) {
                DebugLog.w("burnin", "The test stopped", ex)
                BurnInResult(name, 0.0, 0.0, 0.0, 0, 0, 0, 0.0, "", "", "", 0, 0, null, "", ex.javaClass.simpleName)
            } finally {
                test = null
                try { if (wake?.isHeld == true) wake.release() } catch (_: Exception) {}
            }
            saveResult(result)
            _state.value = BurnInState(result = result)
        }, "burnin").start()
    }

    fun stop() {
        test?.stop()
    }

    /** The last result as one line for the debug info, or null when the test never ran. */
    fun debugLine(): String? = _state.value.result?.logLine()

    private fun saveResult(r: BurnInResult) {
        val o = JSONObject()
            .put("episode", r.episode).put("done", r.done).put("took", r.took).put("speed", r.speed).put("frames", r.frames)
            .put("width", r.width).put("height", r.height).put("fps", r.fps).put("decoder", r.decoder).put("encoder", r.encoder)
            .put("subtitle", r.subtitle).put("dropped", r.dropped).put("cpu", r.cpu).put("hottest", r.hottest ?: -1)
            .put("sample", r.sample).put("error", r.error)
            .put("paced", r.paced).put("sound", r.sound).put("soundLate", r.soundLate).put("muxMb", r.muxMb)
        prefs.edit().putString("last", o.toString()).apply()
    }

    private fun loadResult(): BurnInResult? = try {
        prefs.getString("last", null)?.let { JSONObject(it) }?.let { o ->
            BurnInResult(
                o.optString("episode"), o.optDouble("done"), o.optDouble("took"), o.optDouble("speed"), o.optLong("frames"),
                o.optInt("width"), o.optInt("height"), o.optDouble("fps"), o.optString("decoder"), o.optString("encoder"),
                o.optString("subtitle"), o.optLong("dropped"), o.optInt("cpu"), o.optInt("hottest", -1).takeIf { it >= 0 },
                o.optString("sample").takeIf { it.isNotEmpty() && File(it).isFile }.orEmpty(), o.optString("error"),
                o.optBoolean("paced"), o.optString("sound"), o.optDouble("soundLate", 0.0), o.optInt("muxMb"),
            )
        }
    } catch (_: Exception) {
        null
    }
}
