package io.github.patschgoo.anibox.extras

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/*
 * Your own TV channels on this device: the PC's channels.py schedule engine in Kotlin. The channels themselves are
 * made on the PC (library.json "channels", with the PC's current schedule); this device goes on from that schedule
 * by itself, so a channel keeps "airing" while the PC is off. The schedule format is the PC's (version 1).
 */

data class ChSource(val kind: String, val id: String, val mode: String) {
    val key: String get() = "$kind:$id:$mode"
}

data class ChSlot(val days: List<Int>, val time: String, val count: Int, val source: ChSource)

data class ChannelDef(
    val id: String,
    val name: String,
    val number: Int,
    val slots: List<ChSlot>,
    val fill: List<ChSource>,
    /** Count what's watched on this channel as watched. */
    val record: Boolean,
)

data class ChEpisode(val key: String, val label: String, val file: String)
data class ChShow(val id: String, val title: String, val episodes: List<ChEpisode>)

/** What the engine needs from the library. */
interface ChannelLibrary {
    fun shows(src: ChSource): List<ChShow>
    /** Seconds this episode runs (best known). */
    fun length(show: ChShow, ep: ChEpisode): Double
    fun label(src: ChSource): String
}

/** One thing on the schedule; [off] = off air. [c] = where its source got to with it. */
data class ChItem(
    val s: Double,
    var e: Double,
    val k: String = "",
    val sh: String = "",
    val t: String = "",
    val l: String = "",
    val src: String = "",
    val c: Map<String, JSONObject> = emptyMap(),
    val off: Boolean = false,
)

class ChState(
    var hash: String,
    val items: MutableList<ChItem>,
    var cursors: MutableMap<String, JSONObject>,
    var base: MutableMap<String, JSONObject>,
    var until: Double,
    var lastSlot: Double,
    var turn: Int,
)

/** What's on: [item] null = nothing scheduled; [offset] seconds into it; [next] what follows. */
data class OnAir(val item: ChItem?, val offset: Double, val next: ChItem?, val nextLabel: String = "")

object Channels {
    const val VERSION = 1
    const val AHEAD = 36 * 3600.0
    const val KEEP_BEHIND = 6 * 3600.0
    const val CATCH_UP = 7 * 86400.0
    const val OFF_AIR_CHUNK = 3600.0
    const val MAX_ITEMS_PER_BUILD = 20000
    val MODES = setOf("order", "shuffle", "turns")
    val KINDS = setOf("show", "collection", "library")
    private val extra = Regex(
        "-(?:behindthescenes|deleted|featurette|interview|scene|short|trailer|other)\\s*$" +
            "|\\b(?:outtakes?|bloopers?|deleted[ ._-]scenes?|behind[ ._-]the[ ._-]scenes|making[ ._-]of)\\b",
        RegexOption.IGNORE_CASE,
    )

    /** A bonus file (trailer, outtakes …), never on air (health.is_extra). */
    fun isExtra(file: String): Boolean = extra.containsMatchIn(file.substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.'))

    // -- the PC's definitions --------------------------------------------------------------------------------------

    private fun source(o: JSONObject?): ChSource? {
        o ?: return null
        val kind = o.optString("kind"); val id = o.optString("id").trim()
        if (kind !in KINDS || id.isEmpty()) return null
        return ChSource(kind, id, o.optString("mode").takeIf { it in MODES } ?: "order")
    }

    fun parse(o: JSONObject): ChannelDef? {
        val id = o.optString("id").takeIf { it.isNotEmpty() } ?: return null
        val slots = ArrayList<ChSlot>()
        o.optJSONArray("slots")?.let { a ->
            for (i in 0 until a.length()) {
                val s = a.optJSONObject(i) ?: continue
                val days = s.optJSONArray("days")?.let { d -> (0 until d.length()).map { d.optInt(it, -1) }.filter { it in 0..6 }.distinct().sorted() }.orEmpty()
                val time = s.optString("time").takeIf { Regex("\\d{2}:\\d{2}").matches(it) } ?: continue
                val src = source(s) ?: continue
                if (days.isNotEmpty()) slots += ChSlot(days, time, s.optInt("count", 1).coerceIn(1, 20), src)
            }
        }
        val fill = o.optJSONArray("fill")?.let { a -> (0 until a.length()).mapNotNull { source(a.optJSONObject(it)) } }.orEmpty()
        if (slots.isEmpty() && fill.isEmpty()) return null
        return ChannelDef(id, o.optString("name").ifEmpty { id }, o.optInt("number", 0), slots, fill, o.optBoolean("record"))
    }

    // -- the programme's fingerprint, the same as the PC's (json.dumps(sort_keys=True) + sha1) --------------------

    private fun slotJson(s: ChSlot): Map<String, Any> = mapOf(
        "count" to s.count, "days" to s.days, "id" to s.source.id, "kind" to s.source.kind, "mode" to s.source.mode, "time" to s.time,
    )

    private fun srcJson(s: ChSource): Map<String, Any> = mapOf("id" to s.id, "kind" to s.kind, "mode" to s.mode)

    /** Python's json.dumps(..., sort_keys=True) for maps, lists, strings and numbers (ensure_ascii, ", " and ": "). */
    fun pyJson(v: Any?): String = when (v) {
        null -> "null"
        is Boolean -> if (v) "true" else "false"
        is Int, is Long -> v.toString()
        is String -> buildString {
            append('"')
            for (ch in v) when {
                ch == '"' -> append("\\\"")
                ch == '\\' -> append("\\\\")
                ch == '\n' -> append("\\n")
                ch == '\r' -> append("\\r")
                ch == '\t' -> append("\\t")
                ch == '\b' -> append("\\b")
                ch == '\u000c' -> append("\\f")
                ch.code < 0x20 || ch.code > 0x7e -> append("\\u%04x".format(ch.code))
                else -> append(ch)
            }
            append('"')
        }
        is Map<*, *> -> v.entries.sortedBy { it.key as String }.joinToString(", ", "{", "}") { pyJson(it.key as String) + ": " + pyJson(it.value) }
        is List<*> -> v.joinToString(", ", "[", "]") { pyJson(it) }
        else -> throw IllegalArgumentException("can't write ${v.javaClass}")
    }

    fun programmeHash(ch: ChannelDef): String {
        val data = pyJson(mapOf("fill" to ch.fill.map { srcJson(it) }, "slots" to ch.slots.map { slotJson(it) }))
        return MessageDigest.getInstance("SHA-1").digest(data.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }.take(16)
    }

    // -- times --------------------------------------------------------------------------------------------------------

    /** (start, slot index) of the slots' next starts after [after], local time, soonest first. */
    fun slotTimes(slots: List<ChSlot>, after: Double, daysAhead: Int = 8, zone: ZoneId = ZoneId.systemDefault()): List<Pair<Double, Int>> {
        val out = ArrayList<Pair<Double, Int>>()
        val base: LocalDate = Instant.ofEpochMilli((after * 1000).toLong()).atZone(zone).toLocalDate()
        for (d in 0..daysAhead) {
            val day = base.plusDays(d.toLong())
            val wd = day.dayOfWeek.value - 1 // Monday = 0, like Python
            slots.forEachIndexed { i, s ->
                if (wd !in s.days) return@forEachIndexed
                val (hh, mm) = s.time.split(":").map { it.toInt() }
                val ts = LocalDateTime.of(day.year, day.month, day.dayOfMonth, hh, mm).atZone(zone).toEpochSecond().toDouble()
                if (ts > after) out += ts to i
            }
        }
        out.sortWith(compareBy({ it.first }, { it.second }))
        return out
    }

    // -- the state as JSON (the PC's file format) ----------------------------------------------------------------------

    private fun curs(o: JSONObject?): MutableMap<String, JSONObject> {
        val m = LinkedHashMap<String, JSONObject>()
        o ?: return m
        for (k in o.keys()) o.optJSONObject(k)?.let { m[k] = it }
        return m
    }

    private fun cursJson(m: Map<String, JSONObject>) = JSONObject().also { j -> m.forEach { (k, v) -> j.put(k, v) } }

    fun stateFromJson(o: JSONObject): ChState? {
        if (o.optInt("version") != VERSION) return null
        val a = o.optJSONArray("items") ?: return null
        val items = ArrayList<ChItem>()
        for (i in 0 until a.length()) {
            val it = a.optJSONObject(i) ?: continue
            items += if (it.optBoolean("off")) ChItem(it.optDouble("s"), it.optDouble("e"), off = true)
            else ChItem(it.optDouble("s"), it.optDouble("e"), it.optString("k"), it.optString("sh"), it.optString("t"), it.optString("l"), it.optString("src"), curs(it.optJSONObject("c")))
        }
        return ChState(o.optString("hash"), items, curs(o.optJSONObject("cursors")), curs(o.optJSONObject("base")),
            o.optDouble("until", 0.0), o.optDouble("lastSlot", 0.0), o.optInt("turn"))
    }

    fun stateToJson(st: ChState): JSONObject = JSONObject().put("version", VERSION).put("hash", st.hash)
        .put("items", JSONArray().also { a ->
            for (it in st.items) a.put(
                if (it.off) JSONObject().put("s", it.s).put("e", it.e).put("off", true)
                else JSONObject().put("s", it.s).put("e", it.e).put("k", it.k).put("sh", it.sh).put("t", it.t).put("l", it.l).put("src", it.src).put("c", cursJson(it.c)),
            )
        })
        .put("cursors", cursJson(st.cursors)).put("base", cursJson(st.base)).put("until", st.until).put("lastSlot", st.lastSlot).put("turn", st.turn)

    fun fresh(ch: ChannelDef, now: Double, cursors: Map<String, JSONObject> = emptyMap()): ChState {
        val t = Math.floor(now)
        return ChState(programmeHash(ch), ArrayList(), LinkedHashMap(cursors), LinkedHashMap(cursors), t, t, 0)
    }

    /** Where the sources had got to at [at] (what started by then counts as shown). */
    fun cursorsAt(st: ChState?, at: Double): Map<String, JSONObject> {
        st ?: return emptyMap()
        val cur = LinkedHashMap(st.base)
        for (it in st.items) if (it.s <= at && it.c.isNotEmpty()) cur.putAll(it.c)
        return cur
    }

    // -- picking the next episode ----------------------------------------------------------------------------------------

    private fun eps(s: ChShow) = s.episodes.filter { !isExtra(it.file) }

    /** (show, episode, the new cursor) of the next thing [src] shows, without changing [cursors]. */
    fun pick(src: ChSource, cursors: Map<String, JSONObject>, lib: ChannelLibrary): Triple<ChShow, ChEpisode, Map<String, JSONObject>>? {
        val key = src.key
        val cur = cursors[key] ?: JSONObject()
        val shows = lib.shows(src)
        if (shows.isEmpty()) return null
        if (src.mode == "turns") {
            val with = shows.filter { eps(it).isNotEmpty() }
            if (with.isEmpty()) return null
            val ids = with.map { it.id }
            val last = cur.optString("show")
            val i = if (last in ids) (ids.indexOf(last) + 1) % ids.size else 0
            val show = with[i]
            val list = eps(show)
            val per = cur.optJSONObject("eps")?.let { JSONObject(it.toString()) } ?: JSONObject()
            val keys = list.map { it.key }
            val lastEp = per.optString(show.id)
            val j = if (lastEp in keys) (keys.indexOf(lastEp) + 1) % keys.size else 0
            per.put(show.id, keys[j])
            return Triple(show, list[j], mapOf(key to JSONObject().put("show", show.id).put("eps", per)))
        }
        val flat = shows.flatMap { s -> eps(s).map { s to it } }
        if (flat.isEmpty()) return null
        if (src.mode == "order") {
            val keys = flat.map { it.second.key }
            val last = cur.optString("last")
            val i = if (last in keys) (keys.indexOf(last) + 1) % keys.size else 0
            val (show, ep) = flat[i]
            return Triple(show, ep, mapOf(key to JSONObject().put("last", ep.key)))
        }
        // shuffled: every episode once before any repeats. A shuffle the PC started can't be followed here (its
        // order comes from Python's random), so it's shuffled anew ("k" marks this device's own order).
        val n = flat.size
        var seed = if (cur.has("seed") && cur.optInt("k") == 1) cur.optLong("seed") else null
        var pos = cur.optInt("pos")
        if (seed == null || cur.optInt("n") != n || pos >= n) {
            seed = java.util.Random("$key:${cur.opt("seed")}:$n".hashCode().toLong() xor System.nanoTime()).nextInt(1 shl 30).toLong()
            pos = 0
        }
        val (show, ep) = flat[perm(seed, n)[pos]]
        return Triple(show, ep, mapOf(key to JSONObject().put("seed", seed).put("n", n).put("pos", pos + 1).put("k", 1)))
    }

    private val perms = HashMap<Pair<Long, Int>, IntArray>()

    fun perm(seed: Long, n: Int): IntArray = synchronized(perms) {
        perms.getOrPut(seed to n) {
            if (perms.size > 64) perms.clear()
            val p = IntArray(n) { it }
            val r = java.util.Random(seed)
            for (i in n - 1 downTo 1) { val j = r.nextInt(i + 1); val t = p[i]; p[i] = p[j]; p[j] = t }
            p
        }
    }

    // -- building the schedule -----------------------------------------------------------------------------------------

    private fun r1(x: Double) = Math.round(x * 10) / 10.0

    private fun item(start: Double, show: ChShow, ep: ChEpisode, length: Double, where: String, step: Map<String, JSONObject>) =
        ChItem(r1(start), r1(start + length), ep.key, show.id, show.title, ep.label, where, step)

    /** Adds to the schedule until it reaches [target] (channels.py `_extend`). */
    fun extend(ch: ChannelDef, st: ChState, target: Double, lib: ChannelLibrary, zone: ZoneId = ZoneId.systemDefault()) {
        var t = st.until
        var made = 0
        val slots = ch.slots
        val fill = ch.fill
        while (t < target && made < MAX_ITEMS_PER_BUILD) {
            made++
            val occ = if (slots.isNotEmpty()) slotTimes(slots, st.lastSlot, 8, zone).firstOrNull() else null
            if (occ != null && occ.first <= t + 1) {
                val slot = slots[occ.second]
                repeat(slot.count) {
                    val got = pick(slot.source, st.cursors, lib) ?: return@repeat
                    val (show, ep, cur) = got
                    st.cursors.putAll(cur)
                    val length = lib.length(show, ep)
                    st.items += item(t, show, ep, length, "slot", cur)
                    t += length
                }
                st.lastSlot = occ.first
                continue
            }
            val limit = occ?.first
            var placed = false
            for (k in fill.indices) {
                val i = (st.turn + k) % fill.size
                val got = pick(fill[i], st.cursors, lib) ?: continue
                val (show, ep, cur) = got
                val length = lib.length(show, ep)
                if (limit != null && t + length > limit + 1) continue
                st.cursors.putAll(cur)
                st.items += item(t, show, ep, length, "fill", cur)
                t += length
                st.turn = (i + 1) % fill.size
                placed = true
                break
            }
            if (!placed) {
                val end = limit ?: (t + OFF_AIR_CHUNK)
                val last = st.items.lastOrNull()
                if (last != null && last.off) last.e = r1(end) else st.items += ChItem(r1(t), r1(end), off = true)
                t = end
            }
        }
        st.until = t
    }

    /**
     * The schedule to use at [now]: [own] (this device's) or [pc] (the PC's, from library.json), whichever reaches
     * further for this programme; a new programme starts from now with the shows where they were. Returns the state
     * and whether it changed (to be saved).
     */
    fun ensure(ch: ChannelDef, own: ChState?, pc: ChState?, now: Double, lib: ChannelLibrary, ahead: Double = AHEAD,
               zone: ZoneId = ZoneId.systemDefault()): Pair<ChState, Boolean> {
        val hash = programmeHash(ch)
        val candidates = listOfNotNull(own, pc)
        var st = candidates.filter { it.hash == hash }.maxByOrNull { it.until }
        var changed = false
        if (st == null) {
            st = fresh(ch, now, cursorsAt(candidates.maxByOrNull { it.until }, now)); changed = true
        } else if (st.until < now - CATCH_UP) {
            st = fresh(ch, now, st.cursors); changed = true
        } else if (st !== own) {
            st = stateFromJson(stateToJson(st))!!; changed = true // a copy of the PC's: this device goes on from it
        }
        val old = st.items.filter { it.e < now - KEEP_BEHIND }
        if (old.isNotEmpty()) {
            for (it in old) st.base.putAll(it.c)
            st.items.removeAll { it.e < now - KEEP_BEHIND }
            changed = true
        }
        if (st.until < now + ahead * 0.6) { extend(ch, st, now + ahead, lib, zone); changed = true }
        return st to changed
    }

    /** What's on at [at]. */
    fun now(ch: ChannelDef, st: ChState, at: Double, lib: ChannelLibrary, zone: ZoneId = ZoneId.systemDefault()): OnAir {
        val items = st.items
        val i = items.indexOfFirst { it.s <= at && at < it.e }
        val item = if (i >= 0) items[i] else null
        val after = item?.e ?: at
        var next = items.drop(if (i >= 0) i + 1 else 0).firstOrNull { it.s >= after - 1 && !it.off }
        var label = ""
        if (next == null && ch.slots.isNotEmpty()) {
            slotTimes(ch.slots, st.lastSlot, 8, zone).firstOrNull()?.let { (ts, si) ->
                next = ChItem(ts, ts, t = lib.label(ch.slots[si].source)); label = ch.slots[si].time
            }
        }
        return OnAir(item, if (item != null) Math.round((at - item.s) * 10) / 10.0 else 0.0, next, label)
    }
}
