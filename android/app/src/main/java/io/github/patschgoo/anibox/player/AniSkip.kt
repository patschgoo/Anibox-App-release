package io.github.patschgoo.anibox.player

import io.github.patschgoo.anibox.lists.Transport
import io.github.patschgoo.anibox.lists.Web
import io.github.patschgoo.anibox.sync.SkipMark
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs

/**
 * Opening and ending times shared by other viewers on aniskip.com (0.26.0, the same rules as the PC's aniskip.py).
 * Only for episodes without skip marks, only when Settings → Player → AniSkip is on, and only the MyAnimeList
 * number and episode number are sent. Answers are kept in `files/aniskip/<mal id>.json` (14 days; "nothing" 3 days).
 */
class AniSkip(private val folder: File, private val web: Transport = Web, private val now: () -> Long = System::currentTimeMillis) {

    fun marks(malId: String, episode: Int, length: Double): List<SkipMark> {
        if (!malId.all { it.isDigit() } || malId.isEmpty() || episode < 1 || length <= 0) return emptyList()
        return fit(results(malId, episode), length)
    }

    private fun results(malId: String, episode: Int): JSONArray {
        val file = File(folder, "$malId.json")
        val all = runCatching { JSONObject(file.readText()) }.getOrElse { JSONObject() }
        all.optJSONObject(episode.toString())?.let { e ->
            val found = e.optJSONArray("results") ?: JSONArray()
            val keep = if (found.length() > 0) KEEP_FOUND else KEEP_NONE
            if (now() - e.optLong("at") < keep) return found
        }
        val q = TYPES.keys.joinToString("&") { "types=$it" } + "&episodeLength=0"
        val got = runCatching {
            val a = web.send("GET", "$API/$malId/$episode?$q", mapOf("Accept" to "application/json"), null)
            when {
                a.code == 404 -> JSONArray()
                a.code in 200..299 -> JSONObject(a.text).let { if (it.optBoolean("found")) it.optJSONArray("results") ?: JSONArray() else JSONArray() }
                else -> null
            }
        }.getOrNull() ?: return JSONArray() // asked again next time
        all.put(episode.toString(), JSONObject().put("at", now()).put("results", got))
        runCatching { folder.mkdirs(); file.writeText(all.toString()) }
        return got
    }

    companion object {
        const val API = "https://api.aniskip.com/v2/skip-times"
        const val KEEP_FOUND = 14L * 86_400_000
        const val KEEP_NONE = 3L * 86_400_000
        const val FIT_SECONDS = 4.0
        const val SHIFT_SECONDS = 30.0
        val TYPES = mapOf("op" to "opening", "mixed-op" to "opening", "ed" to "ending", "mixed-ed" to "ending", "recap" to "recap")

        /** The usable parts of AniSkip's answer for a file [length] seconds long (see aniskip.py's fit). */
        fun fit(results: JSONArray, length: Double): List<SkipMark> {
            if (length <= 0) return emptyList()
            val best = HashMap<String, Pair<Double, SkipMark>>()
            for (i in 0 until results.length()) {
                val r = results.optJSONObject(i) ?: continue
                val kind = TYPES[r.optString("skipType")] ?: continue
                val iv = r.optJSONObject("interval") ?: continue
                val a = iv.optDouble("startTime"); val b = iv.optDouble("endTime"); val el = r.optDouble("episodeLength", 0.0)
                if (a.isNaN() || b.isNaN() || el.isNaN() || b <= a || b - a < 10 || el == 0.0) continue
                val diff = length - el
                val seg = when {
                    abs(diff) <= FIT_SECONDS -> SkipMark(kind, maxOf(0.0, a), minOf(length, b))
                    kind == "ending" && abs(diff) <= SHIFT_SECONDS -> SkipMark(kind, maxOf(0.0, a + diff), minOf(length, b + diff))
                    else -> continue
                }
                if (seg.end - seg.start < 10) continue
                val old = best[kind]
                if (old == null || abs(diff) < old.first) best[kind] = abs(diff) to seg
            }
            return best.values.map { it.second }.sortedBy { it.start }
        }
    }
}

/** Anime4K 4.0.1 (bloc97, MIT, assets/anime4k) in mpv: the same sets as the PC's upscale.py. */
object Upscale {
    val MODES: Map<String, List<String>> = mapOf(
        "sharp" to listOf("Clamp_Highlights", "Restore_CNN_M", "Upscale_CNN_x2_M", "AutoDownscalePre_x2", "AutoDownscalePre_x4", "Upscale_CNN_x2_S"),
        "soft" to listOf("Clamp_Highlights", "Restore_CNN_Soft_M", "Upscale_CNN_x2_M", "AutoDownscalePre_x2", "AutoDownscalePre_x4", "Upscale_CNN_x2_S"),
        "light" to listOf("Clamp_Highlights", "Restore_CNN_S", "Upscale_CNN_x2_S", "AutoDownscalePre_x2", "AutoDownscalePre_x4"),
    )

    /** mpv's `glsl-shaders` value (":"-separated paths) for [mode], copying the shaders out of the APK once; "" = off. */
    fun value(context: android.content.Context, mode: String): String {
        val names = MODES[mode] ?: return ""
        val dir = File(context.filesDir, "anime4k").apply { mkdirs() }
        return names.joinToString(":") { n ->
            val f = File(dir, "Anime4K_$n.glsl")
            if (!f.exists()) context.assets.open("anime4k/Anime4K_$n.glsl").use { i -> f.outputStream().use { i.copyTo(it) } }
            f.absolutePath
        }
    }
}
