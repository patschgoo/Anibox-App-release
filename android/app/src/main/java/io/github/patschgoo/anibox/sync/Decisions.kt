package io.github.patschgoo.anibox.sync

import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

/**
 * What someone decided on this device about AniBox's own lists (never files): a match, "This match is right",
 * Review's Approve / Later, a lock, Ask first, or a lock for a whole library. Each device appends its own
 * `decisions/<device>.jsonl` in the AniBox Sync folder; the PC (1.40.0 on) applies them with its own rules and
 * says in library.json how far it read each file (`decisionsRead`). Until then the devices show the decisions
 * on top of library.json ([Decisions.overlay]).
 */
data class Decision(
    /** Unix seconds. */
    val t: Double,
    val device: String,
    val kind: String,
    val show: String = "",
    val library: String = "",
    val value: String = "",
    /** The device asked separately: a show that asks first may be loosened. */
    val confirmAsk: Boolean = false,
) {
    companion object {
        const val MATCH = "match" // value: MyAnimeList id, "" = not on MyAnimeList
        const val SURE = "sure" // This match is right
        const val APPROVE = "approve" // Review: Approve
        const val LATER = "later" // "1" / "0"
        const val LOCK = "lock" // open, semi, locked
        const val ASK = "ask" // "1" / "0"
        const val LIBRARY = "library" // every show of [library] gets the lock [value]
        val KINDS = setOf(MATCH, SURE, APPROVE, LATER, LOCK, ASK, LIBRARY)
        val LOCKS = listOf("open", "semi", "locked")
        fun rank(lock: String): Int = LOCKS.indexOf(lock).coerceAtLeast(0)
    }
}

object DecisionFormat {
    fun encode(d: Decision): ByteArray {
        val o = JSONObject().put("t", d.t).put("device", d.device).put("kind", d.kind)
        if (d.show.isNotEmpty()) o.put("show", d.show)
        if (d.library.isNotEmpty()) o.put("library", d.library)
        o.put("value", d.value)
        if (d.confirmAsk) o.put("confirmAsk", true)
        return (o.toString() + "\n").toByteArray(Charsets.UTF_8)
    }

    fun decode(line: String): Decision? {
        if (line.length > 4096) return null
        val o = try { JSONObject(line) } catch (_: JSONException) { return null }
        val kind = o.optString("kind")
        if (kind !in Decision.KINDS) return null
        val value = if (o.isNull("value")) "" else o.optString("value").take(40)
        val d = Decision(
            t = o.optDouble("t", 0.0).takeIf { !it.isNaN() } ?: 0.0,
            device = o.optString("device").take(80),
            kind = kind,
            show = o.optString("show").take(600),
            library = o.optString("library").take(200),
            value = value,
            confirmAsk = o.optBoolean("confirmAsk"),
        )
        val ok = when (kind) {
            Decision.LIBRARY -> d.library.isNotEmpty() && value in Decision.LOCKS
            Decision.LOCK -> d.show.isNotEmpty() && value in Decision.LOCKS
            Decision.LATER, Decision.ASK -> d.show.isNotEmpty() && value in setOf("0", "1")
            Decision.MATCH -> d.show.isNotEmpty() && (value.isEmpty() || value.all { it.isDigit() })
            else -> d.show.isNotEmpty()
        }
        return if (ok) d else null
    }

    /** The complete lines of a journal after byte [from] (what the PC hasn't read yet). */
    fun after(data: ByteArray, from: Long): List<Decision> {
        val start = if (from in 0..data.size.toLong()) from.toInt() else 0
        val end = data.lastIndexOf('\n'.code.toByte()) + 1
        if (end <= start) return emptyList()
        return String(data, start, end - start, Charsets.UTF_8).split('\n').mapNotNull { l -> l.trim().takeIf { it.isNotEmpty() }?.let(::decode) }
    }
}

object Decisions {
    const val DIR = "decisions"

    /** library.json with the decisions the PC hasn't applied yet on top, in the order they were made. */
    fun overlay(lib: Library, decisions: List<Decision>): Library {
        if (decisions.isEmpty()) return lib
        val shows = LinkedHashMap<String, Show>()
        lib.shows.forEach { shows[it.id] = it }
        for (d in decisions.sortedBy { it.t }) {
            if (d.kind == Decision.LIBRARY) {
                for ((id, s) in shows) if (s.library == d.library) shows[id] = lockTo(s, d.value, d.confirmAsk)
                continue
            }
            val s = shows[d.show] ?: continue
            shows[d.show] = when (d.kind) {
                Decision.MATCH -> s.copy(malId = d.value.ifEmpty { null }, certain = true, manual = true,
                    review = if (d.value.isEmpty()) "nomatch" else if (s.review == "later") "later" else "needs")
                Decision.SURE -> if (s.malId == null) s else s.copy(certain = true, manual = true)
                Decision.APPROVE -> if (s.lock == "locked" || s.malId == null || (s.ask && !d.confirmAsk)) s
                else s.copy(certain = true, manual = true, review = "approved")
                Decision.LATER -> when {
                    d.value == "1" && s.review in setOf("needs", "new", "nomatch", "") -> s.copy(review = "later")
                    d.value == "0" && s.review == "later" -> s.copy(review = if (s.malId == null) "nomatch" else "needs")
                    else -> s
                }
                Decision.LOCK -> lockTo(s, d.value, d.confirmAsk)
                Decision.ASK -> if (d.value == "0" && s.ask && !d.confirmAsk) s else s.copy(ask = d.value == "1")
                else -> s
            }
        }
        return lib.copy(shows = shows.values.toList())
    }

    /** The PC's rule: loosening a show that asks first needs its own yes. */
    private fun lockTo(s: Show, state: String, confirmAsk: Boolean): Show =
        if (Decision.rank(state) < Decision.rank(s.lock) && s.ask && !confirmAsk) s
        else s.copy(lock = state, review = if (state == "locked") "locked" else if (s.review == "locked") "needs" else s.review)

    /**
     * Every device's decisions the PC hasn't read yet ([read] = library.json's `decisionsRead`), from the
     * journals in [folder]. A file the PC read further than it is long was written anew: read from the start.
     */
    @Throws(IOException::class)
    fun unread(folder: SyncFolder, read: Map<String, Long>, skip: String = ""): List<Decision> {
        val out = ArrayList<Decision>()
        for (name in folder.listFiles(DIR)) {
            if (!SyncEngine.isDeviceFile(name) || name.equals(skip, ignoreCase = true)) continue
            val data = folder.read("$DIR/$name") ?: continue
            val from = read[name] ?: 0L
            out += DecisionFormat.after(data, if (from > data.size) 0L else from)
        }
        return out
    }
}
