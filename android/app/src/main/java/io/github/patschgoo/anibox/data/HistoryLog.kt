package io.github.patschgoo.anibox.data

import io.github.patschgoo.anibox.sync.Decision
import io.github.patschgoo.anibox.sync.DecisionFormat
import io.github.patschgoo.anibox.sync.LocalProgress
import io.github.patschgoo.anibox.sync.ProgressStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * One change made on this device (0.30.0, the PC's History page): what it was, and how to take it back:
 * [undo] = the decisions that put AniBox's lists back, [rows] = the episodes' progress before (a watched mark,
 * "Start again from here"). [ask]: a show that asks first is touched, so Undo asks once more.
 */
data class HistoryEntry(
    val id: String,
    val t: Double,
    val title: String,
    val detail: String = "",
    val profile: String = "",
    val undo: List<Decision> = emptyList(),
    val rows: Map<String, LocalProgress?> = emptyMap(),
    val ask: Boolean = false,
    /** When it was undone (0 = not). */
    val undone: Double = 0.0,
) {
    val canUndo: Boolean get() = undone == 0.0 && (undo.isNotEmpty() || rows.isNotEmpty())
}

/** The changes made on this device, newest first, kept in the app's own storage (the last [MAX]). */
class HistoryLog(private val file: File) {
    private val lock = Any()
    private val _entries = MutableStateFlow(load())
    val entries: StateFlow<List<HistoryEntry>> = _entries.asStateFlow()

    fun add(e: HistoryEntry) = synchronized(lock) {
        val list = (listOf(e) + _entries.value).take(MAX)
        _entries.value = list
        save(list)
    }

    fun markUndone(id: String, at: Double) = synchronized(lock) {
        val list = _entries.value.map { if (it.id == id) it.copy(undone = at) else it }
        _entries.value = list
        save(list)
    }

    private fun save(list: List<HistoryEntry>) {
        val text = list.joinToString("\n") { toJson(it).toString() }
        ProgressStore.writeAtomic(file, text.toByteArray(Charsets.UTF_8))
    }

    private fun load(): List<HistoryEntry> = try {
        if (!file.isFile) emptyList() else file.readText().lines().mapNotNull { l ->
            try { fromJson(JSONObject(l)) } catch (_: Exception) { null }
        }
    } catch (_: IOException) { emptyList() }

    companion object {
        const val MAX = 300

        fun newId(): String = (1..10).map { "0123456789abcdef"[java.security.SecureRandom().nextInt(16)] }.joinToString("")

        fun toJson(e: HistoryEntry): JSONObject = JSONObject().put("id", e.id).put("t", e.t).put("title", e.title).put("detail", e.detail)
            .put("profile", e.profile).put("ask", e.ask).put("undone", e.undone)
            .put("undo", JSONArray(e.undo.map { String(DecisionFormat.encode(it), Charsets.UTF_8).trim() }))
            .put("rows", JSONObject().also { o ->
                e.rows.forEach { (k, p) ->
                    o.put(k, if (p == null) JSONObject.NULL else JSONObject().put("position", p.position).put("duration", p.duration)
                        .put("watched", p.watched).put("updated", p.updated).put("unmarked", p.unmarkedByHand))
                }
            })

        fun fromJson(o: JSONObject): HistoryEntry {
            val undo = o.optJSONArray("undo")?.let { a -> (0 until a.length()).mapNotNull { DecisionFormat.decode(a.optString(it)) } }.orEmpty()
            val rows = LinkedHashMap<String, LocalProgress?>()
            o.optJSONObject("rows")?.let { r ->
                for (k in r.keys()) {
                    val p = r.optJSONObject(k)
                    rows[k] = p?.let {
                        LocalProgress(it.optDouble("position", 0.0), it.optDouble("duration", 0.0), it.optBoolean("watched"),
                            it.optDouble("updated", 0.0), it.optBoolean("unmarked"))
                    }
                }
            }
            return HistoryEntry(
                o.getString("id"), o.optDouble("t", 0.0), o.optString("title"), o.optString("detail"), o.optString("profile"),
                undo, rows, o.optBoolean("ask"), o.optDouble("undone", 0.0),
            )
        }
    }
}
