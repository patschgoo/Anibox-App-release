package io.github.patschgoo.anibox.extras

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId

/*
 * Breaks, your own clips and the retro look of a channel: the PC's channelbreaks.py in Kotlin (PC 1.46 on).
 *
 * The options come from the PC (library.json "channels": groups "breaks", "watch", "look", "late", each only with
 * what differs from the defaults, so the schedule's fingerprint stays the PC's). Breaks are made when the schedule is
 * made: a break item `{s, e, brk: [{c, d}], why, nx}`; an episode with a break inside is two items, the first part
 * ([ChItem.to]: where the file stops) and the rest ([ChItem.o]: where it starts, [ChItem.pt] 2, no cursor step).
 * Breaks only use the time there is before the next slot, so a slot still starts on time.
 */

/** One clip or built-in card of a break: [c] a clip id or "card:<name>", [d] seconds. */
data class ChPart(val c: String, val d: Double) {
    val card: String? get() = if (c.startsWith("card:")) c.removePrefix("card:") else null
}

/** A clip from the PC's clips folder, copied into the sync folder's clips/ ([file] its name there). */
data class ChClip(val id: String, val kind: String, val seconds: Double, val file: String, val picture: Boolean)

data class ChBreaks(
    val mid: Boolean = false, val shows: Boolean = false, val eps: Boolean = false, val len: Int = 90,
    val fill: Boolean = false, val ads: Boolean = true, val bumpers: Boolean = true, val ids: Boolean = false,
    val clips: Set<String> = emptySet(), val adFrom: String = "", val adTo: String = "",
    val signOn: Boolean = false, val signOff: Boolean = false, val comingUp: Boolean = true,
) {
    val any: Boolean get() = mid || shows || eps || fill || signOn || signOff
}

/** [pause] allow | screen | off; [skipOp]/[skipEd] profile | never | always. */
data class ChWatch(val pause: String = "allow", val seek: Boolean = true, val skipOp: String = "profile", val skipEd: String = "profile")

/** [tv] off | scanlines | vhs | 43; [offAir] black | card | clock | clip. */
data class ChLook(
    val logo: Boolean = false, val logoClip: String = "", val upNext: Boolean = false, val title: Boolean = false,
    val tv: String = "off", val offAir: String = "black", val offAirClip: String = "",
)

data class ChLate(val on: Boolean = false, val from: String = "23:00", val to: String = "05:00", val tv: String = "off", val clips: Boolean = true)

data class ChOptions(
    val breaks: ChBreaks = ChBreaks(), val watch: ChWatch = ChWatch(), val look: ChLook = ChLook(), val late: ChLate = ChLate(),
    /** The groups as the PC stored them, for the fingerprint (only "breaks" and "late" change the schedule). */
    val hashPart: Map<String, Any> = emptyMap(),
)

object ChannelBreaks {
    const val MID_MIN_EPISODE = 10 * 60.0
    const val EDGE = 120.0
    const val FILL_MAX = 15 * 60.0
    const val SIGN_GAP = 20 * 60.0
    const val MIN_BREAK = 3.0
    val CARD = mapOf("back" to 4.0, "id" to 4.0, "fill" to 30.0, "signon" to 6.0, "signoff" to 6.0)
    private val hm = Regex("\\d{2}:\\d{2}")
    private val clipId = Regex("[0-9a-f]{12}")

    /** A JSON value as plain Kotlin (maps, lists, strings, booleans, whole numbers as Long) for [Channels.pyJson]. */
    fun plain(v: Any?): Any? = when (v) {
        null, JSONObject.NULL -> null
        is JSONObject -> v.keys().asSequence().associateWith { plain(v.opt(it)) }
        is JSONArray -> (0 until v.length()).map { plain(v.opt(it)) }
        is Int -> v.toLong()
        is Double -> if (v == Math.floor(v) && !v.isInfinite()) v.toLong() else v
        is Float -> plain(v.toDouble())
        else -> v
    }

    fun parse(o: JSONObject): ChOptions {
        val b = o.optJSONObject("breaks") ?: JSONObject()
        val w = o.optJSONObject("watch") ?: JSONObject()
        val l = o.optJSONObject("look") ?: JSONObject()
        val n = o.optJSONObject("late") ?: JSONObject()
        fun time(j: JSONObject, k: String, d: String) = j.optString(k, d).takeIf { hm.matches(it) } ?: d
        fun pick(j: JSONObject, k: String, d: String, ok: Set<String>) = j.optString(k, d).takeIf { it in ok } ?: d
        val clips = b.optJSONArray("clips")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { clipId.matches(it) }.toSet() }.orEmpty()
        val tvs = setOf("off", "scanlines", "vhs", "43")
        val hash = LinkedHashMap<String, Any>()
        o.optJSONObject("breaks")?.takeIf { it.length() > 0 }?.let { hash["breaks"] = plain(it)!! }
        o.optJSONObject("late")?.takeIf { it.length() > 0 }?.let { hash["late"] = plain(it)!! }
        return ChOptions(
            ChBreaks(
                b.optBoolean("mid"), b.optBoolean("shows"), b.optBoolean("eps"), b.optInt("len", 90).coerceIn(15, 600),
                b.optBoolean("fill"), b.optBoolean("ads", true), b.optBoolean("bumpers", true), b.optBoolean("ids"), clips,
                time(b, "adFrom", ""), time(b, "adTo", ""), b.optBoolean("signOn"), b.optBoolean("signOff"), b.optBoolean("comingUp", true),
            ),
            ChWatch(pick(w, "pause", "allow", setOf("allow", "screen", "off")), w.optBoolean("seek", true),
                pick(w, "skipOp", "profile", setOf("profile", "never", "always")), pick(w, "skipEd", "profile", setOf("profile", "never", "always"))),
            ChLook(l.optBoolean("logo"), l.optString("logoClip").takeIf { clipId.matches(it) } ?: "", l.optBoolean("upNext"), l.optBoolean("title"),
                pick(l, "tv", "off", tvs), pick(l, "offAir", "black", setOf("black", "card", "clock", "clip")), l.optString("offAirClip").takeIf { clipId.matches(it) } ?: ""),
            if (n.optBoolean("on")) ChLate(true, time(n, "from", "23:00"), time(n, "to", "05:00"), pick(n, "tv", "off", tvs), n.optBoolean("clips", true)) else ChLate(),
            hash,
        )
    }

    private fun minutes(t: String): Int = t.split(":").let { it[0].toInt() * 60 + it[1].toInt() }

    /** Whether [ts] (local time) is between [start] and [end] (HH:MM, may wrap past midnight); open when either is "". */
    fun inWindow(ts: Double, start: String, end: String, zone: ZoneId = ZoneId.systemDefault()): Boolean {
        if (start.isEmpty() || end.isEmpty()) return true
        val lt = Instant.ofEpochMilli((ts * 1000).toLong()).atZone(zone)
        val now = lt.hour * 60 + lt.minute
        val a = minutes(start); val b = minutes(end)
        if (a == b) return true
        return if (a < b) now in a until b else now >= a || now < b
    }

    fun lateOn(o: ChOptions, ts: Double, zone: ZoneId = ZoneId.systemDefault()) = o.late.on && inWindow(ts, o.late.from, o.late.to, zone)

    /** Where a break inside an episode goes: the chapter start nearest the middle (30–70 %), else halfway. */
    fun midPoint(length: Double, chapters: List<Double>?): Double? {
        if (length < MID_MIN_EPISODE) return null
        val lo = maxOf(EDGE, length * 0.3); val hi = minOf(length - EDGE, length * 0.7)
        var best: Double? = null
        for (c in chapters.orEmpty()) if (c in lo..hi && (best == null || Math.abs(c - length / 2) < Math.abs(best - length / 2))) best = c
        return Math.round((best ?: (length / 2)) * 10) / 10.0
    }

    private fun r1(x: Double) = Math.round(x * 10) / 10.0
    private fun r2(x: Double) = Math.round(x * 100) / 100.0

    /** Puts breaks into a channel's schedule while it's made ([Channels.extend]). */
    class Planner(private val ch: ChannelDef, clips: List<ChClip>, private val chapters: (String) -> List<Double>?,
                  private val zone: ZoneId = ZoneId.systemDefault()) {
        val o: ChBreaks = ch.options.breaks
        private val clips = clips.filter { o.clips.isEmpty() || it.id in o.clips }

        private fun pool(kind: String) = clips.filter { it.kind == kind }.sortedBy { it.id }
        private fun rng(t: Double, why: String) = java.util.Random("${ch.id}:${t.toLong()}:$why".hashCode().toLong())

        private fun pickOne(kind: String, card: String, r: java.util.Random): ChPart {
            val p = pool(kind)
            return if (p.isEmpty()) ChPart("card:$card", CARD.getValue(card)) else p[r.nextInt(p.size)].let { ChPart(it.id, it.seconds) }
        }

        /** A break of at most [length] seconds at [t] (fill: exactly [length]), or null. */
        fun make(t: Double, length: Double, why: String, nx: String = ""): ChItem? {
            val r = rng(t, why)
            val seq = ArrayList<ChPart>()
            if (why == "signon" || why == "signoff") {
                seq += pickOne(why, why, r)
                if (seq.sumOf { it.d } > length + 0.5) return null
            } else {
                if (why != "fill" && !inWindow(t, o.adFrom, o.adTo, zone)) return null
                val closing = ArrayList<ChPart>()
                if (o.ids && (why == "show" || why == "fill")) closing += pickOne("id", "id", r)
                if (o.bumpers) seq += pickOne("bumper", "back", r)
                var room = length - seq.sumOf { it.d } - closing.sumOf { it.d }
                if (o.ads && room > 0) {
                    var ads = pool("ad")
                    if (lateOn(ch.options, t, zone) && ch.options.late.clips) ads = pool("late").ifEmpty { ads }
                    val list = ads.toMutableList().also { java.util.Collections.shuffle(it, r) }
                    for (a in list) {
                        if (a.seconds <= room + 2) { seq += ChPart(a.id, a.seconds); room -= a.seconds }
                        if (room <= 2) break
                    }
                }
                if (why == "fill") {
                    val pad = length - seq.sumOf { it.d } - closing.sumOf { it.d }
                    if (pad > 0.5) seq += ChPart("card:fill", r1(pad))
                }
                seq += closing
                var total = seq.sumOf { it.d }
                while (total > length + 0.5 && seq.isNotEmpty()) total -= seq.removeAt(seq.size - 1).d
                if (why == "fill" && seq.isNotEmpty()) { // spare time fills it to the second: no moment off air before the slot
                    val gap = length - total
                    if (gap > 0.5) {
                        val closed = closing.isNotEmpty() && seq.size >= closing.size && seq.subList(seq.size - closing.size, seq.size) == closing
                        seq.add(if (closed) seq.size - closing.size else seq.size, ChPart("card:fill", r1(gap)))
                    } else if (gap > 0) {
                        seq[seq.size - 1] = seq.last().let { ChPart(it.c, it.d + gap) }
                    }
                }
            }
            val parts = seq.filter { it.d > 0 }.map { ChPart(it.c, r2(it.d)) }
            val total = r1(parts.sumOf { it.d })
            if (parts.isEmpty() || total < MIN_BREAK) return null
            return ChItem(r1(t), r1(t + total), brk = parts, why = why, nx = nx)
        }

        /**
         * Appends [item] (an episode starting at [t0]) with its breaks: one before it when the show changes (or always,
         * with eps) and one inside. [cap]: seconds of breaks there's room for (null: no limit). Returns (new t, used).
         */
        fun place(items: MutableList<ChItem>, t0: Double, item: ChItem, cap: Double?): Pair<Double, Double> {
            var t = t0
            var used = 0.0
            val length = item.e - item.s
            val nx = if (item.l.isNotEmpty()) "${item.t} · ${item.l}" else item.t
            val prev = items.lastOrNull()
            if (prev != null && !prev.off && prev.brk == null && prev.k.isNotEmpty() && Math.abs(prev.e - t) < 2) {
                val other = prev.sh != item.sh
                if ((other && o.shows) || (!other && o.eps)) {
                    val room = if (cap == null) o.len.toDouble() else minOf(o.len.toDouble(), cap - used)
                    if (room >= MIN_BREAK) make(t, room, if (other) "show" else "eps", nx)?.let { b ->
                        items += b; used += b.e - b.s; t = b.e
                    }
                }
            }
            val at = if (o.mid) midPoint(length, chapters(item.k)) else null
            val room = if (at == null) 0.0 else if (cap == null) o.len.toDouble() else minOf(o.len.toDouble(), cap - used)
            val b = if (at != null && room >= MIN_BREAK) make(t + at, room, "mid", nx) else null
            if (b == null || at == null) {
                items += item.copy(s = r1(t), e = r1(t + length))
                return t + length to used
            }
            items += item.copy(s = r1(t), e = r1(t + at), to = at)
            val d = b.e - b.s
            val brk = b.copy(s = r1(t + at), e = r1(t + at + d))
            items += brk
            val rest = item.copy(s = brk.e, e = r1(brk.e + length - at), c = emptyMap(), o = at, pt = 2)
            items += rest
            used += brk.e - brk.s
            return rest.e to used
        }
    }

    /** The schedule as the guide and Plex Live TV see it: a break belongs to what comes before it, and an episode's
     * two parts are one item. */
    fun merged(items: List<ChItem>): List<ChItem> {
        val out = ArrayList<ChItem>()
        var lead = false // out's last item is a break the list starts with (the episode before it is no longer kept)
        for (it in items) {
            if (it.pt == 2 && (out.isEmpty() || lead || out.last().k != it.k)) {
                // The episode's first part is gone from the list (only the last hours are kept): the episode starts
                // where it would have, so its place in the file stays right.
                if (lead) out.removeAt(out.size - 1)
                val start = (if (lead) items[0].s else it.s) - (it.o ?: 0.0)
                out += it.copy(s = r1(start), to = null, o = null, pt = 0)
                lead = false
                continue
            }
            if ((it.brk != null || it.pt == 2) && out.isNotEmpty()) { out[out.size - 1] = out.last().copy(e = it.e); continue }
            if (it.brk != null) { out += ChItem(it.s, it.e, off = true); lead = out.size == 1; continue }
            lead = false
            out += if (it.to != null || it.o != null) it.copy(to = null, o = null, pt = 0) else it
        }
        return out
    }
}
