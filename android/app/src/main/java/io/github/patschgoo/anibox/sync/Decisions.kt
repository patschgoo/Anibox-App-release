package io.github.patschgoo.anibox.sync

import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

/**
 * What someone decided on this device about AniBox's own lists (never files): a match, "This match is right",
 * Review's Approve / Later, a lock, Ask first, a lock for a whole library, and (0.30.0, PC 1.56) a show's own
 * title, a collection made or changed, or a show hidden from a kids profile. Each device appends its own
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
    /** [COLLECTION]: the collection's id, and its name for "new" and "rename". */
    val col: String = "",
    val name: String = "",
    /** [HIDE]: the kids profile the show is hidden from (or shown to again). */
    val profile: String = "",
    /** The profile picked on this device when it was decided (PC 1.60 refuses a kids profile's). */
    val who: String = "",
    /** [PIN] (0.86.0): the new PIN as the PC keeps it, and [copy] as library.json carries it (both salted hashes). */
    val pin: String = "",
    val copy: String = "",
) {
    companion object {
        const val MATCH = "match" // value: MyAnimeList id, "" = not on MyAnimeList
        const val SURE = "sure" // This match is right
        const val APPROVE = "approve" // Review: Approve
        const val LATER = "later" // "1" / "0"
        const val LOCK = "lock" // open, semi, locked
        const val ASK = "ask" // "1" / "0"
        const val LIBRARY = "library" // every show of [library] gets the lock [value]
        const val TITLE = "title" // the show's own title: original, english, german; "" = its library's (PC 1.56)
        const val COLLECTION = "collection" // value: add, remove, new, rename, delete, pin, unpin (PC 1.56)
        const val HIDE = "hide" // "1" / "0": hide [show] from the kids profile [profile] or show it again (PC 1.56)
        // 0.86.0 (kids lock, PC 1.112): not about the library, about the kids profiles
        const val WATCH = "watch" // [profile] watched [value] seconds on this device on the day [name] (the day so far)
        const val PINLOG = "pinlog" // value "ok": a grown-up's PIN let [who] leave the kids profile; "wrong": wrong PINs ([name] = how many)
        const val PIN = "pin" // [profile]'s own new PIN ([pin], [copy]), changed on this device with the old one
        const val ASKSHOW = "askshow" // the kids profile [profile] asks a grown-up for [show] (round 2, pick 2 A)
        const val ALLOW = "allow" // a grown-up's answer: "1" = [show] allowed for [profile] for good, "0" = no
        val KINDS = setOf(MATCH, SURE, APPROVE, LATER, LOCK, ASK, LIBRARY, TITLE, COLLECTION, HIDE, WATCH, PINLOG, PIN, ASKSHOW, ALLOW)
        /** Kinds that don't change the library: never "unread" for the PC's library work, never in History's Undo. */
        val KIDS_KINDS = setOf(WATCH, PINLOG, PIN, ASKSHOW, ALLOW)
        val TITLE_PICKS = setOf("", "original", "english", "german")
        val COLLECTION_OPS = setOf("add", "remove", "new", "rename", "delete", "pin", "unpin")
        private val COLLECTION_ID = Regex("[A-Za-z0-9_-]{1,40}")
        fun collectionId(id: String): Boolean = COLLECTION_ID.matches(id)

        /** A new collection's id made on this device ("d" + 8 hex digits, kept by the PC). */
        fun newCollectionId(): String = "d" + (1..8).map { "0123456789abcdef"[java.security.SecureRandom().nextInt(16)] }.joinToString("")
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
        if (d.col.isNotEmpty()) o.put("col", d.col)
        if (d.name.isNotEmpty()) o.put("name", d.name)
        if (d.profile.isNotEmpty()) o.put("profile", d.profile)
        if (d.who.isNotEmpty()) o.put("who", d.who)
        if (d.pin.isNotEmpty()) o.put("pin", d.pin)
        if (d.copy.isNotEmpty()) o.put("copy", d.copy)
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
            col = o.optString("col").take(40),
            name = o.optString("name").split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ").take(120),
            profile = o.optString("profile").take(60),
            who = o.optString("who").take(60),
            pin = o.optString("pin").take(200),
            copy = o.optString("copy").take(200),
        )
        val ok = when (kind) {
            Decision.WATCH -> d.profile.isNotEmpty() && KidsRules.isDay(d.name) && (value.toDoubleOrNull()?.let { it >= 0 && it < 86_400 * 2 } == true)
            Decision.PINLOG -> value in setOf("ok", "wrong")
            Decision.ASKSHOW -> d.show.isNotEmpty() && d.profile.isNotEmpty()
            Decision.ALLOW -> d.show.isNotEmpty() && d.profile.isNotEmpty() && value in setOf("0", "1")
            Decision.PIN -> d.profile.isNotEmpty() && Pin.looksRight(d.pin) && (d.copy.isEmpty() || Pin.looksRight(d.copy))
            Decision.LIBRARY -> d.library.isNotEmpty() && value in Decision.LOCKS
            Decision.LOCK -> d.show.isNotEmpty() && value in Decision.LOCKS
            Decision.LATER, Decision.ASK -> d.show.isNotEmpty() && value in setOf("0", "1")
            Decision.TITLE -> d.show.isNotEmpty() && value in Decision.TITLE_PICKS
            Decision.HIDE -> d.show.isNotEmpty() && d.profile.isNotEmpty() && value in setOf("0", "1")
            Decision.COLLECTION -> value in Decision.COLLECTION_OPS && Decision.collectionId(d.col) &&
                (value !in setOf("add", "remove") || d.show.isNotEmpty()) && (value !in setOf("new", "rename") || d.name.isNotEmpty())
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
        val cols = LinkedHashMap<String, CollectionInfo>()
        lib.collections.forEach { cols[it.id] = it }
        val profiles = LinkedHashMap<String, ProfileInfo>()
        (lib.profiles + lib.pinProfiles).forEach { profiles.putIfAbsent(it.id, it) }
        for (d in decisions.sortedBy { it.t }) {
            if (d.who.isNotEmpty() && profiles[d.who]?.kids == true) continue // the PC refuses these (final review #5)
            if (d.kind == Decision.LIBRARY) {
                for ((id, s) in shows) if (s.library == d.library) shows[id] = lockTo(s, d.value, d.confirmAsk)
                continue
            }
            if (d.kind == Decision.COLLECTION) {
                collection(cols, d)
                continue
            }
            if (d.kind == Decision.PIN) {
                // a grown-up changed their own PIN on a device (0.86.0): the new one counts at once, also for leaving Kids
                val p = profiles[d.profile]
                if (p != null && !p.kids && d.who == p.id) profiles[p.id] = p.copy(pin = d.copy.ifEmpty { d.pin })
                continue
            }
            if (d.kind == Decision.ALLOW) {
                // a grown-up allowed a show for a kid (0.86.0): it shows at once, before the PC has read it
                val p = profiles[d.profile]
                if (p != null && p.kids && d.value == "1" && d.who.isNotEmpty() && profiles[d.who]?.kids != true)
                    profiles[p.id] = p.copy(shows = p.shows?.plus(d.show), hidden = p.hidden - d.show, locked = p.locked - d.show)
                continue
            }
            if (d.kind in Decision.KIDS_KINDS) continue
            if (d.kind == Decision.HIDE) {
                val p = profiles[d.profile]
                if (p != null && p.kids && d.show in shows) {
                    profiles[p.id] = if (d.value == "1") p.copy(hidden = p.hidden + d.show, shows = p.shows?.minus(d.show))
                    else p.copy(hidden = p.hidden - d.show, shows = if (d.show in p.hidden) p.shows?.plus(d.show) else p.shows)
                }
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
                Decision.TITLE -> if (s.lock == "locked" || (s.ask && !d.confirmAsk) || s.malId == null) s else Titles.pick(s, d.value)
                else -> s
            }
        }
        val fix = { p: ProfileInfo -> profiles[p.id] ?: p }
        return lib.copy(shows = shows.values.toList(), collections = cols.values.toList(),
            profiles = lib.profiles.map(fix), pinProfiles = lib.pinProfiles.map(fix))
    }

    /** A collection decision on top of the PC's list (only hand-picked ones change, like on the PC). */
    private fun collection(cols: LinkedHashMap<String, CollectionInfo>, d: Decision) {
        val c = cols[d.col]
        when (d.value) {
            "new" -> if (c == null) cols[d.col] = CollectionInfo(d.col, d.name, false, emptyList(), "hand")
            // smart collections change only on the PC (final review #18), as the PC applies it
            "rename" -> if (c != null && c.byHand) cols[d.col] = c.copy(name = d.name)
            "delete" -> if (c == null || c.byHand) cols.remove(d.col)
            "pin", "unpin" -> if (c != null && c.byHand) cols[d.col] = c.copy(pinned = d.value == "pin")
            "add" -> if (c != null && c.byHand && d.show !in c.shows) cols[d.col] = c.copy(shows = c.shows + d.show)
            "remove" -> if (c != null && c.byHand) cols[d.col] = c.copy(shows = c.shows - d.show)
        }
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
