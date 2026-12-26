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

/** [off]: a source between the slots that's turned off for now. */
data class ChSource(val kind: String, val id: String, val mode: String, val off: Boolean = false) {
    val key: String get() = "$kind:$id:$mode"
}

/** A slot that shows again what slot [slot] showed [ago] days before (0 = earlier the same day). */
data class ChRepeat(val slot: Int, val ago: Int)

/** A slot that catches up on what slot [slot] (null = all of them) showed in the last [days] days. */
data class ChCatchup(val slot: Int?, val days: Int, val skipWatched: Boolean = true)

/**
 * A time slot. [source] null = a [repeat] or [catchup] slot. [off] turned off; [weeks] "" (every week), odd, even,
 * first … fourth, last; [from]/[to] its first and last day (YYYY-MM-DD, "" = open); [until] a marathon's end time;
 * [own] keeps its own place in its source.
 */
data class ChSlot(
    val days: List<Int>,
    val time: String,
    val count: Int,
    val source: ChSource?,
    val off: Boolean = false,
    val weeks: String = "",
    val from: String = "",
    val to: String = "",
    val until: String = "",
    val own: Boolean = false,
    val repeat: ChRepeat? = null,
    val catchup: ChCatchup? = null,
) {
    val isRepeat: Boolean get() = repeat != null || catchup != null
    /** The place of a slot with its own (by its days and time, like the PC). */
    val ownKey: String get() = if (own) days.joinToString("") + "@" + time else ""
}

data class ChannelDef(
    val id: String,
    val name: String,
    val number: Int,
    val slots: List<ChSlot>,
    val fill: List<ChSource>,
    /** Count what's watched on this channel as watched. */
    val record: Boolean,
    /** Show New / Repeat marks. */
    val labels: Boolean = true,
    /** Offer "Missed it?" for what just ended. */
    val missed: Boolean = true,
    /** Breaks, pausing, the look (PC 1.46 on; channelbreaks.py). */
    val options: ChOptions = ChOptions(),
)

data class ChEpisode(val key: String, val label: String, val file: String)
data class ChShow(val id: String, val title: String, val episodes: List<ChEpisode>)

/** What the engine needs from the library. */
interface ChannelLibrary {
    fun shows(src: ChSource): List<ChShow>
    /** Seconds this episode runs (best known). */
    fun length(show: ChShow, ep: ChEpisode): Double
    fun label(src: ChSource): String
    /** Whether [key] is watched (a catch-up block leaves those out). */
    fun watched(key: String): Boolean = false
    /** What a repeat or catch-up slot is called in "next". */
    fun repeatLabel(catchup: Boolean): String = if (catchup) "Catch-up" else "Repeat"
    /** The clips breaks may use (from the PC's clips folder). */
    fun clips(): List<ChClip> = emptyList()
    /** An episode's chapter starts in seconds, or null when not known. */
    fun chapters(key: String): List<Double>? = null
}

/** What a slot showed, kept 8 days for repeats ([i] slot, [o] the slot's start, [d] length). */
data class ChAired(val i: Int, val o: Double, val k: String, val sh: String, val t: String, val l: String, val d: Double)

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
    /** A repeat (moves nothing on). */
    val rep: Boolean = false,
    /** A break: its clips and cards in order ([why] mid | show | eps | fill | signon | signoff, [nx] what follows). */
    val brk: List<ChPart>? = null,
    val why: String = "",
    val nx: String = "",
    /** An episode's first part: the file stops here (a break follows). */
    val to: Double? = null,
    /** An episode's second part: the file starts here. */
    val o: Double? = null,
    val pt: Int = 0,
) {
    /** A first showing in a time slot. */
    val isNew: Boolean get() = src == "slot" && pt != 2
    val isBreak: Boolean get() = brk != null
    /** Where in its file this item starts. */
    val fileStart: Double get() = o ?: 0.0
}

class ChState(
    var hash: String,
    val items: MutableList<ChItem>,
    var cursors: MutableMap<String, JSONObject>,
    var base: MutableMap<String, JSONObject>,
    var until: Double,
    var lastSlot: Double,
    var turn: Int,
    val aired: MutableList<ChAired> = ArrayList(),
)

/** What's on: [item] null = nothing scheduled; [offset] seconds into it; [next] what follows. */
data class OnAir(val item: ChItem?, val offset: Double, val next: ChItem?, val nextLabel: String = "", val after: ChItem? = null)

object Channels {
    const val VERSION = 1
    const val AHEAD = 36 * 3600.0
    /** A guide asked for N hours is built this much further, so the next few requests don't build again. */
    const val GUIDE_SPARE = 12 * 3600.0
    const val KEEP_BEHIND = 6 * 3600.0
    const val CATCH_UP = 7 * 86400.0
    const val OFF_AIR_CHUNK = 3600.0
    /** Seconds: a shorter gap right after a break goes to the break (channels.py MIN_OFF_AIR). */
    const val MIN_OFF_AIR = 3.0
    const val MAX_ITEMS_PER_BUILD = 20000
    const val LOOK_AHEAD_DAYS = 62
    const val AIRED_KEEP = 8 * 86400.0
    val WEEKS = listOf("odd", "even", "first", "second", "third", "fourth", "last")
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
        return ChSource(kind, id, o.optString("mode").takeIf { it in MODES } ?: "order", o.optBoolean("off"))
    }

    private val dateRe = Regex("\\d{4}-\\d{2}-\\d{2}")
    private val timeRe = Regex("\\d{2}:\\d{2}")

    fun parse(o: JSONObject): ChannelDef? {
        val id = o.optString("id").takeIf { it.isNotEmpty() } ?: return null
        val slots = ArrayList<ChSlot>()
        o.optJSONArray("slots")?.let { a ->
            for (i in 0 until a.length()) {
                val s = a.optJSONObject(i) ?: continue
                val days = s.optJSONArray("days")?.let { d -> (0 until d.length()).map { d.optInt(it, -1) }.filter { it in 0..6 }.distinct().sorted() }.orEmpty()
                val time = s.optString("time").takeIf { timeRe.matches(it) } ?: continue
                if (days.isEmpty()) continue
                val r = s.optJSONObject("repeat"); val cu = s.optJSONObject("catchup")
                val src = if (r != null || cu != null) null else source(s) ?: continue
                slots += ChSlot(
                    days, time, s.optInt("count", 1).coerceIn(1, 50), src,
                    off = s.optBoolean("off"),
                    weeks = s.optString("weeks").takeIf { it in WEEKS } ?: "",
                    from = s.optString("from").takeIf { dateRe.matches(it) } ?: "",
                    to = s.optString("to").takeIf { dateRe.matches(it) } ?: "",
                    until = s.optString("until").takeIf { timeRe.matches(it) } ?: "",
                    own = s.optBoolean("own"),
                    repeat = r?.let { ChRepeat(it.optInt("slot", -1), it.optInt("ago", 1).coerceIn(0, 7)) },
                    catchup = cu?.let { ChCatchup(if (it.optString("slot") == "all") null else it.optInt("slot", -1), it.optInt("days", 7).coerceIn(1, 7), it.optBoolean("skipWatched", true)) },
                )
            }
        }
        val fill = o.optJSONArray("fill")?.let { a -> (0 until a.length()).mapNotNull { source(a.optJSONObject(it)) } }.orEmpty()
        if (slots.isEmpty() && fill.isEmpty()) return null
        return ChannelDef(id, o.optString("name").ifEmpty { id }, o.optInt("number", 0), slots, fill, o.optBoolean("record"),
            o.optBoolean("labels", true), o.optBoolean("missed", true), ChannelBreaks.parse(o))
    }

    // -- the programme's fingerprint, the same as the PC's (json.dumps(sort_keys=True) + sha1) --------------------

    /** The slot as the PC stores it: settings left as they were aren't there. */
    private fun slotJson(s: ChSlot): Map<String, Any> {
        val m = linkedMapOf<String, Any>("count" to s.count, "days" to s.days, "time" to s.time)
        if (s.off) m["off"] = true
        if (s.weeks.isNotEmpty()) m["weeks"] = s.weeks
        if (s.from.isNotEmpty()) m["from"] = s.from
        if (s.to.isNotEmpty()) m["to"] = s.to
        if (s.until.isNotEmpty()) m["until"] = s.until
        s.repeat?.let { m["repeat"] = mapOf("slot" to it.slot, "ago" to it.ago) }
        s.catchup?.let { c ->
            m["catchup"] = linkedMapOf<String, Any>("slot" to (c.slot ?: "all"), "days" to c.days).also { if (!c.skipWatched) it["skipWatched"] = false }
        }
        s.source?.let { m["id"] = it.id; m["kind"] = it.kind; m["mode"] = it.mode }
        if (s.own) m["own"] = true
        return m
    }

    private fun srcJson(s: ChSource): Map<String, Any> =
        linkedMapOf<String, Any>("id" to s.id, "kind" to s.kind, "mode" to s.mode).also { if (s.off) it["off"] = true }

    /** Python's json.dumps(..., sort_keys=True) for maps, lists, strings and numbers (ensure_ascii, ", " and ": "). */
    fun pyJson(v: Any?): String = when (v) {
        null -> "null"
        is Boolean -> if (v) "true" else "false"
        is Int, is Long -> v.toString()
        is Double -> v.toString()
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
        val data = pyJson(mapOf("fill" to ch.fill.map { srcJson(it) }, "slots" to ch.slots.map { slotJson(it) }) + ch.options.hashPart)
        return MessageDigest.getInstance("SHA-1").digest(data.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }.take(16)
    }

    // -- times --------------------------------------------------------------------------------------------------------

    /** Whether slot [s] is on on [day] (its weekdays, which weeks, its first and last day): channels.py `slot_runs`. */
    fun slotRuns(s: ChSlot, day: LocalDate): Boolean {
        val wd = day.dayOfWeek.value - 1 // Monday = 0, like Python
        if (s.off || wd !in s.days) return false
        val iso = day.toString()
        if ((s.from.isNotEmpty() && iso < s.from) || (s.to.isNotEmpty() && iso > s.to)) return false
        when (s.weeks) {
            "" -> return true
            "odd", "even" -> return (day.get(java.time.temporal.IsoFields.WEEK_OF_WEEK_BASED_YEAR) % 2 == 1) == (s.weeks == "odd")
        }
        val first = day.minusDays((wd - s.days.min()).toLong()) // a block of days counts by its first day that week
        if (s.weeks == "last") return first.plusDays(7).month != first.month
        return (first.dayOfMonth - 1) / 7 == listOf("first", "second", "third", "fourth").indexOf(s.weeks)
    }

    /** When a marathon ([ChSlot.until]) starting at [start] ends: that time the same day, or the next day. */
    fun slotEnd(s: ChSlot, start: Double, zone: ZoneId = ZoneId.systemDefault()): Double? {
        if (s.until.isEmpty()) return null
        val d = Instant.ofEpochMilli((start * 1000).toLong()).atZone(zone)
        val (hh, mm) = s.until.split(":").map { it.toInt() }
        var end = d.toLocalDate().atTime(hh, mm).atZone(zone)
        if (end.toEpochSecond() <= start) end = d.toLocalDate().plusDays(1).atTime(hh, mm).atZone(zone)
        return end.toEpochSecond().toDouble()
    }

    /** (start, slot index) of the slots' next starts after [after], local time, soonest first. */
    fun slotTimes(slots: List<ChSlot>, after: Double, daysAhead: Int = 8, zone: ZoneId = ZoneId.systemDefault()): List<Pair<Double, Int>> {
        val out = ArrayList<Pair<Double, Int>>()
        val base: LocalDate = Instant.ofEpochMilli((after * 1000).toLong()).atZone(zone).toLocalDate()
        for (d in 0..daysAhead) {
            val day = base.plusDays(d.toLong())
            slots.forEachIndexed { i, s ->
                if (!slotRuns(s, day)) return@forEachIndexed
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
            else if (it.has("brk")) {
                val b = it.optJSONArray("brk") ?: JSONArray()
                ChItem(it.optDouble("s"), it.optDouble("e"), why = it.optString("why"), nx = it.optString("nx"),
                    brk = (0 until b.length()).mapNotNull { n -> b.optJSONObject(n)?.let { p -> ChPart(p.optString("c"), p.optDouble("d")) } })
            }
            else ChItem(it.optDouble("s"), it.optDouble("e"), it.optString("k"), it.optString("sh"), it.optString("t"), it.optString("l"), it.optString("src"),
                curs(it.optJSONObject("c")), rep = it.optBoolean("rep"),
                to = if (it.has("to")) it.optDouble("to") else null, o = if (it.has("o")) it.optDouble("o") else null, pt = it.optInt("pt"))
        }
        val aired = ArrayList<ChAired>()
        o.optJSONArray("aired")?.let { a ->
            for (i in 0 until a.length()) {
                val x = a.optJSONObject(i) ?: continue
                aired += ChAired(x.optInt("i"), x.optDouble("o"), x.optString("k"), x.optString("sh"), x.optString("t"), x.optString("l"), x.optDouble("d"))
            }
        }
        return ChState(o.optString("hash"), items, curs(o.optJSONObject("cursors")), curs(o.optJSONObject("base")),
            o.optDouble("until", 0.0), o.optDouble("lastSlot", 0.0), o.optInt("turn"), aired)
    }

    fun stateToJson(st: ChState): JSONObject = JSONObject().put("version", VERSION).put("hash", st.hash)
        .put("items", JSONArray().also { a ->
            for (it in st.items) a.put(
                if (it.off) JSONObject().put("s", it.s).put("e", it.e).put("off", true)
                else if (it.brk != null) JSONObject().put("s", it.s).put("e", it.e).put("why", it.why).put("nx", it.nx)
                    .put("brk", JSONArray().also { b -> it.brk.forEach { p -> b.put(JSONObject().put("c", p.c).put("d", p.d)) } })
                else JSONObject().put("s", it.s).put("e", it.e).put("k", it.k).put("sh", it.sh).put("t", it.t).put("l", it.l).put("src", it.src).put("c", cursJson(it.c))
                    .also { o ->
                        if (it.rep) o.put("rep", true)
                        it.to?.let { v -> o.put("to", v) }
                        it.o?.let { v -> o.put("o", v) }
                        if (it.pt != 0) o.put("pt", it.pt)
                    },
            )
        })
        .put("cursors", cursJson(st.cursors)).put("base", cursJson(st.base)).put("until", st.until).put("lastSlot", st.lastSlot).put("turn", st.turn)
        .put("aired", JSONArray().also { a ->
            for (x in st.aired) a.put(JSONObject().put("i", x.i).put("o", x.o).put("k", x.k).put("sh", x.sh).put("t", x.t).put("l", x.l).put("d", x.d))
        })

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
    fun pick(src: ChSource, cursors: Map<String, JSONObject>, lib: ChannelLibrary, own: String = ""): Triple<ChShow, ChEpisode, Map<String, JSONObject>>? {
        val key = src.key + (if (own.isNotEmpty()) "#$own" else "")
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

    /** What the slot shows, in words ("next" beyond the schedule, a sign-on's "Coming up"). */
    fun slotLabel(slot: ChSlot, lib: ChannelLibrary): String = slot.source?.let { lib.label(it) } ?: lib.repeatLabel(slot.catchup != null)

    /** Adds to the schedule until it reaches [target] (channels.py `_extend`, breaks included). */
    fun extend(ch: ChannelDef, st: ChState, target: Double, lib: ChannelLibrary, zone: ZoneId = ZoneId.systemDefault()) {
        var t = st.until
        var made = 0
        val slots = ch.slots
        val fill = ch.fill.filter { !it.off }
        val found = HashMap<Any, Pair<Double, Int>?>()
        val plan = if (ch.options.breaks.any) ChannelBreaks.Planner(ch, lib.clips(), { lib.chapters(it) }, zone) else null
        val items = st.items
        fun nextSlot(): Pair<Double, Int>? {
            val last = st.lastSlot
            val hit = found.getOrPut(last) { slotTimes(slots, last, LOOK_AHEAD_DAYS, zone).firstOrNull() }
            if (hit != null || t <= last) return hit
            val day = last to Math.floor(t / 86400).toLong() // nothing for a long while: look on from where the channel is
            return found.getOrPut(day) { slotTimes(slots, t, LOOK_AHEAD_DAYS, zone).firstOrNull() }
        }
        fun put(it: ChItem, cap: Double?): Pair<Double, Double> {
            if (plan == null) { items += it; return it.e to 0.0 }
            return plan.place(items, it.s, it, cap)
        }
        while (t < target && made < MAX_ITEMS_PER_BUILD) {
            made++
            val occ = if (slots.isNotEmpty()) nextSlot() else null
            if (occ != null && occ.first <= t + 1) {
                val slot = slots[occ.second]
                val src = slot.source
                if (src == null) {
                    for (a in repeats(slot, st, occ.first, lib, zone)) {
                        items += ChItem(r1(t), r1(t + a.d), a.k, a.sh, a.t, a.l, "repeat", emptyMap(), rep = true)
                        t += a.d
                    }
                    st.lastSlot = occ.first
                    continue
                }
                val end = slotEnd(slot, occ.first, zone)
                val picks = ArrayList<Triple<ChShow, ChEpisode, Pair<Double, Map<String, JSONObject>>>>()
                var sim = t
                for (n in 0 until slot.count) {
                    val (show, ep, cur) = pick(src, st.cursors, lib, slot.ownKey) ?: break
                    val length = lib.length(show, ep)
                    if (end != null && n > 0 && sim + length > end + 60) break // a marathon ends at its time
                    st.cursors.putAll(cur)
                    picks += Triple(show, ep, length to cur)
                    sim += length
                }
                var cap: Double? = null
                if (plan != null && picks.isNotEmpty()) { // breaks only take the time there is before the next slot
                    val hard = slotTimes(slots, occ.first, LOOK_AHEAD_DAYS, zone).firstOrNull()?.first
                    val limits = listOfNotNull(hard, end?.let { it + 60 })
                    cap = if (limits.isEmpty()) null else maxOf(0.0, limits.min() - sim)
                }
                for ((show, ep, lc) in picks) {
                    val (length, cur) = lc
                    st.aired += ChAired(occ.second, occ.first, ep.key, show.id, show.title, ep.label, r1(length))
                    val (nt, used) = put(item(t, show, ep, length, "slot", cur), cap)
                    t = nt
                    if (cap != null) cap = maxOf(0.0, cap - used)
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
                val cap = if (limit == null) null else maxOf(0.0, limit + 1 - t - length)
                t = put(item(t, show, ep, length, "fill", cur), cap).first
                st.turn = (i + 1) % fill.size
                placed = true
                break
            }
            if (!placed) {
                val end = limit ?: (t + OFF_AIR_CHUNK)
                val last = items.lastOrNull()
                val onAir = last != null && !last.off && (last.k.isNotEmpty() || last.isBreak) && Math.abs(last.e - t) < 2
                val nextName = occ?.let { slotLabel(slots[it.second], lib) } ?: ""
                if (plan != null && limit != null && onAir && plan.o.fill && end - t <= ChannelBreaks.FILL_MAX) {
                    val b = plan.make(t, end - t, "fill", nextName) // the spare minutes become a break
                    if (b != null) { items += b; t = b.e; continue }
                }
                val longGap = end - t >= ChannelBreaks.SIGN_GAP
                if (plan != null && longGap && onAir && plan.o.signOff) plan.make(t, end - t, "signoff")?.let { items += it; t = it.e }
                val signOn = if (plan != null && longGap && limit != null && plan.o.signOn) plan.make(end, end - t, "signon", nextName) else null
                val offEnd = if (signOn != null) end - (signOn.e - signOn.s) else end
                val lastBrk = last?.brk
                if (offEnd > t && onAir && last != null && !lastBrk.isNullOrEmpty() && offEnd - t < MIN_OFF_AIR) {
                    // a moment left after a break: the break's last clip runs that much longer (no off air, where
                    // the player would stop for a second or two)
                    val clips = lastBrk.toMutableList()
                    clips[clips.size - 1] = clips.last().let { ChPart(it.c, Math.round((it.d + (offEnd - last.e)) * 100) / 100.0) }
                    items[items.size - 1] = last.copy(e = r1(offEnd), brk = clips)
                } else if (offEnd > t) {
                    val l = items.lastOrNull()
                    if (l != null && l.off) l.e = r1(offEnd) else items += ChItem(r1(t), r1(offEnd), off = true)
                }
                if (signOn != null) {
                    val d = signOn.e - signOn.s
                    items += signOn.copy(s = r1(offEnd), e = r1(offEnd + d))
                }
                t = end
            }
        }
        st.until = t
    }

    /** What a repeat or catch-up slot starting at [at] shows (channels.py `_repeats`). */
    fun repeats(slot: ChSlot, st: ChState, at: Double, lib: ChannelLibrary, zone: ZoneId = ZoneId.systemDefault()): List<ChAired> {
        fun date(ts: Double) = Instant.ofEpochMilli((ts * 1000).toLong()).atZone(zone).toLocalDate()
        slot.repeat?.let { r ->
            val day = date(at).minusDays(r.ago.toLong())
            var got = st.aired.filter { it.i == r.slot && it.o < at && date(it.o) == day }
            if (got.isNotEmpty()) { val last = got.maxOf { it.o }; got = got.filter { it.o == last } } // that day's last showing
            return got.take(slot.count)
        }
        val c = slot.catchup ?: return emptyList()
        val seen = HashSet<String>()
        val got = ArrayList<ChAired>()
        for (a in st.aired) {
            if ((c.slot == null || a.i == c.slot) && at - c.days * 86400 <= a.o && a.o < at && a.k !in seen) {
                if (c.skipWatched && lib.watched(a.k)) continue
                seen += a.k; got += a
            }
        }
        return got.take(slot.count)
    }

    /**
     * The schedule to use at [now]: [own] (this device's) or [pc] (the PC's, from library.json), whichever reaches
     * further for this programme; a new programme starts from now with the shows where they were. Returns the state
     * and whether it changed (to be saved).
     */
    fun ensure(ch: ChannelDef, own: ChState?, pc: ChState?, now: Double, lib: ChannelLibrary, ahead: Double = AHEAD,
               zone: ZoneId = ZoneId.systemDefault(), least: Double = 0.0): Pair<ChState, Boolean> {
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
        if (st.aired.removeAll { it.o < now - AIRED_KEEP }) changed = true
        // [least]: a guide that must reach this far (Plex reads its guide about once a day) builds further at once.
        if (st.until < now + maxOf(ahead * 0.6, least)) { extend(ch, st, now + maxOf(ahead, least + GUIDE_SPARE), lib, zone); changed = true }
        return st to changed
    }

    /** What's on at [at]. [raw]: breaks and an episode's parts as they are (this device's player plays them);
     * otherwise as the guide shows them. [OnAir.after]: the item right after (raw only). */
    fun now(ch: ChannelDef, st: ChState, at: Double, lib: ChannelLibrary, zone: ZoneId = ZoneId.systemDefault(), raw: Boolean = false): OnAir {
        val items = if (raw) st.items else ChannelBreaks.merged(st.items)
        val i = items.indexOfFirst { it.s <= at && at < it.e }
        val item = if (i >= 0) items[i] else null
        val after = item?.e ?: at
        var next = items.drop(if (i >= 0) i + 1 else 0).firstOrNull { it.s >= after - 1 && !it.off && !it.isBreak && it.pt != 2 }
        var label = ""
        if (next == null && ch.slots.isNotEmpty()) {
            slotTimes(ch.slots, maxOf(st.lastSlot, at), LOOK_AHEAD_DAYS, zone).firstOrNull()?.let { (ts, si) ->
                next = ChItem(ts, ts, t = slotLabel(ch.slots[si], lib)); label = ch.slots[si].time
            }
        }
        val following = if (raw && i >= 0 && i + 1 < items.size) items[i + 1] else null
        return OnAir(item, if (item != null) Math.round((at - item.s) * 10) / 10.0 else 0.0, next, label, following)
    }
}
