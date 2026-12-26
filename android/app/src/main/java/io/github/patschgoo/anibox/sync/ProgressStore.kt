package io.github.patschgoo.anibox.sync

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** This phone's own record of an episode (profile "main"). */
data class LocalProgress(
    val position: Double = 0.0,
    val duration: Double = 0.0,
    val watched: Boolean = false,
    /** Unix seconds, kept to the millisecond the journal line carries. */
    val updated: Double = 0.0,
    /** You took the watched mark away on this phone: an older mark from elsewhere doesn't bring it back. */
    val unmarkedByHand: Boolean = false,
    /**
     * When it was last un-marked by hand (here, on the PC or another device; review DATA-002). Never cleared by a
     * play: a watched line from before it doesn't mark the episode again, even after a part was watched again.
     */
    val unmarkedAt: Double = 0.0,
) {
    /** [unmarked]: this line is the un-mark itself (only that line says so, not later plays). */
    fun line(key: String, unmarked: Boolean = false, profile: String = ProgressLine.MAIN) =
        ProgressLine(key, position, duration, watched, updated, profile.ifEmpty { ProgressLine.MAIN }, unmarked = unmarked && !watched,
            unmarkedAt = if (watched) 0.0 else unmarkedAt)
}

/**
 * Watch progress on this phone: one entry per episode key, saved in the app's own storage, plus the
 * queue of journal lines that still have to go to `progress/<device>.jsonl` in the sync folder.
 *
 * Rules (the same spirit as the PC's `Store.apply_newer_progress`):
 * - progress from the PC or another phone is taken only when it's newer (by `updated`);
 * - syncing never takes a watched mark away; only your own "Mark as not watched" here does;
 * - an older watched mark from elsewhere still marks an episode you haven't un-marked by hand.
 */
class ProgressStore(private val dir: File, private val clock: () -> Double = { System.currentTimeMillis() / 1000.0 }) {
    private val lock = Any()
    private val entries = HashMap<String, LocalProgress>()
    private val _state = MutableStateFlow<Map<String, LocalProgress>>(emptyMap())
    private var dirty = false

    /** Every episode's progress; a new map after each change (for the screens). */
    val state: StateFlow<Map<String, LocalProgress>> = _state.asStateFlow()

    /** Whose progress this is (the PC's profile id; "main" unless chosen in Settings). */
    @Volatile var profile: String = ProgressLine.MAIN
        private set

    private val file get() = File(dir, fileFor(profile))
    private val queueFile get() = File(dir, QUEUE)

    init {
        dir.mkdirs()
        load()
    }

    fun get(key: String): LocalProgress? = synchronized(lock) { entries[key] }

    fun all(): Map<String, LocalProgress> = synchronized(lock) { HashMap(entries) }

    fun now(): Double = PyJson.rounded(clock(), 3)

    // -- changes made on this phone (each one goes into the journal) ------------------------------------

    /**
     * Where you are in an episode (the player calls this). Watched from 95 % on; below that the mark
     * stays as it was (watching a watched episode again keeps it watched, like on the PC). [journal]:
     * also queue a journal line (the player does that at most every 30 s, and on pause/stop).
     */
    fun savePosition(key: String, position: Double, duration: Double, journal: Boolean, watchedAt: Double = Companion.watchedAt): LocalProgress {
        synchronized(lock) {
            val old = entries[key]
            val reached = duration > 0 && position >= duration * watchedAt
            val dur = if (duration > 0) duration else old?.duration ?: 0.0
            val e = LocalProgress(
                position = maxOf(0.0, position),
                duration = dur,
                watched = reached || (old?.watched ?: false),
                updated = now(),
                unmarkedByHand = if (reached) false else old?.unmarkedByHand ?: false,
                unmarkedAt = old?.unmarkedAt ?: 0.0,
            )
            put(key, e, journal)
            return e
        }
    }

    /** Played to the end: watched, and the next time it starts from the beginning (the PC saves position 0 too). */
    fun finished(key: String, duration: Double): LocalProgress = synchronized(lock) {
        val old = entries[key]
        val e = LocalProgress(0.0, if (duration > 0) duration else old?.duration ?: 0.0, true, now(), false, old?.unmarkedAt ?: 0.0)
        put(key, e, true)
        e
    }

    /** "Mark as watched" / "Mark as not watched" by your own hand (the place goes back to the start, like on the PC). */
    fun setWatched(keys: Collection<String>, watched: Boolean) = synchronized(lock) {
        val t = now()
        for (key in keys) {
            val old = entries[key]
            put(key, LocalProgress(0.0, old?.duration ?: 0.0, watched, t, unmarkedByHand = !watched,
                unmarkedAt = if (watched) old?.unmarkedAt ?: 0.0 else t), true, unmarkLine = !watched)
        }
    }

    /**
     * Puts episodes back the way they were before a change on this device (History → Undo, 0.30.0): [rows] holds
     * what they had then (null = nothing). Episodes played since [since] keep their new progress. Returns
     * (put back, kept). A watched mark taken away this way counts as un-marked by hand, like on the PC.
     */
    fun restore(rows: Map<String, LocalProgress?>, since: Double): Pair<Int, Int> = synchronized(lock) {
        var back = 0
        var kept = 0
        val t = now()
        for ((key, old) in rows) {
            val cur = entries[key]
            if (cur != null && cur.updated > since + 0.5) { kept++; continue }
            val unmark = old?.watched != true && cur?.watched == true
            put(
                key,
                LocalProgress(old?.position ?: 0.0, old?.duration?.takeIf { it > 0 } ?: cur?.duration ?: 0.0, old?.watched == true, t,
                    unmarkedByHand = unmark || (old?.unmarkedByHand ?: false),
                    unmarkedAt = maxOf(cur?.unmarkedAt ?: 0.0, old?.unmarkedAt ?: 0.0, if (unmark) t else 0.0)),
                true, unmarkLine = unmark,
            )
            back++
        }
        back to kept
    }

    private fun put(key: String, e: LocalProgress, journal: Boolean, unmarkLine: Boolean = false) {
        entries[key] = e
        dirty = true
        if (journal) queueLine(e.line(key, unmarkLine, profile))
        publish()
    }

    // -- progress from the PC and other phones ------------------------------------------------------------

    /** Takes what's newer; returns how many episodes changed. Nothing here goes into this phone's journal. */
    fun merge(lines: List<ProgressLine>): Int = synchronized(lock) {
        var changed = 0
        for (r in lines) {
            if (!sameProfile(r.profile, profile)) continue
            val l = entries[r.key]
            val next = mergeOne(l, r) ?: continue
            if (next != l) {
                entries[r.key] = next
                changed++
            }
        }
        if (changed > 0) {
            dirty = true
            publish()
        }
        changed
    }

    private fun publish() {
        if (!quiet) _state.value = HashMap(entries)
    }

    /** Another person watches now: this one's progress is kept, the other one's is loaded. */
    fun switchProfile(id: String) = synchronized(lock) {
        val next = id.ifEmpty { ProgressLine.MAIN }
        if (sameProfile(next, profile)) return@synchronized
        save()
        entries.clear()
        profile = next
        dirty = false
        load()
        publish()
    }

    /** While [inProfile] saves for someone else, the screens keep showing who watches now. */
    private var quiet = false

    /**
     * Runs [body] on [id]'s progress, whoever watches now (0.88.0): what a grown-up plays on the TV, or had open in the
     * player, stays theirs when this device goes back to the kids profile meanwhile.
     */
    fun <T> inProfile(id: String, body: (ProgressStore) -> T): T = synchronized(lock) {
        val other = id.ifEmpty { ProgressLine.MAIN }
        if (sameProfile(other, profile)) return body(this)
        save()
        val mine = profile
        val kept = HashMap(entries)
        val keptDirty = dirty
        quiet = true
        try {
            entries.clear()
            profile = other
            dirty = false
            load()
            body(this).also { save() }
        } finally {
            entries.clear()
            entries.putAll(kept)
            profile = mine
            dirty = keptDirty
            quiet = false
        }
    }

    // -- the queue of journal lines --------------------------------------------------------------------------

    private fun queueLine(line: ProgressLine) {
        try {
            // a line cut off earlier (storage full) must not swallow this one: it starts on a new line (R21)
            val torn = queueFile.length() > 0 && java.io.RandomAccessFile(queueFile, "r").use { r ->
                r.seek(r.length() - 1)
                r.read() != '\n'.code
            }
            FileOutputStream(queueFile, true).use {
                if (torn) it.write('\n'.code)
                it.write(JournalFormat.encodeLine(line))
            }
        } catch (_: IOException) {
            // The app's own storage is full: the place is still kept in progress.json.
        }
    }

    /** The journal lines that haven't reached the sync folder yet (complete lines only). */
    fun pending(): ByteArray = synchronized(lock) {
        val data = try { queueFile.takeIf { it.isFile }?.readBytes() } catch (_: IOException) { null } ?: return ByteArray(0)
        val end = data.lastIndexOf('\n'.code.toByte()) + 1
        if (end == data.size) data else data.copyOf(end)
    }

    fun pendingCount(): Int = pending().count { it == '\n'.code.toByte() }

    /** The first [bytes] of [pending] are in the sync folder now. Lines queued meanwhile stay. */
    fun sent(bytes: Int) {
        synchronized(lock) {
            if (bytes <= 0) return
            val data = try { queueFile.readBytes() } catch (_: IOException) { return }
            val rest = if (bytes >= data.size) ByteArray(0) else data.copyOfRange(bytes, data.size)
            writeAtomic(queueFile, rest)
        }
    }

    // -- storage ---------------------------------------------------------------------------------------------

    private val saveQueued = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * [save] on a background thread (one writer for every store, saves in order), for callers on the main thread
     * such as the player's ticks (review 2026-12-02: no disk writes on Main). Several calls before it runs write once.
     */
    fun saveSoon() {
        if (!saveQueued.compareAndSet(false, true)) return
        try {
            writer.execute {
                saveQueued.set(false)
                save()
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            saveQueued.set(false)
            save()
        }
    }

    /** Writes progress.json if something changed since the last time. */
    fun save(): Unit = synchronized(lock) {
        if (!dirty) return
        val o = JSONObject()
        for ((k, e) in entries) {
            o.put(k, JSONObject().apply {
                put("p", e.position)
                put("d", e.duration)
                put("w", e.watched)
                put("u", e.updated)
                if (e.unmarkedByHand) put("h", true)
                if (e.unmarkedAt > 0) put("a", e.unmarkedAt)
            })
        }
        val root = JSONObject().put("v", 1).put("entries", o)
        if (writeAtomic(file, root.toString().toByteArray(Charsets.UTF_8))) dirty = false
    }

    private fun load() {
        val text = try { file.takeIf { it.isFile }?.readText(Charsets.UTF_8) } catch (_: IOException) { null } ?: return
        try {
            val o = JSONObject(text).obj("entries") ?: return
            for (k in o.keys()) {
                val e = o.optJSONObject(k) ?: continue
                entries[k] = LocalProgress(e.num("p") ?: 0.0, e.num("d") ?: 0.0, e.bool("w"), e.num("u") ?: 0.0, e.bool("h"), e.num("a") ?: 0.0)
            }
        } catch (_: JSONException) {
            file.renameTo(File(dir, "$FILE.damaged"))
        }
        publish()
    }

    companion object {
        const val FILE = "progress.json"

        /** The one background thread [saveSoon] writes on. */
        private val writer: java.util.concurrent.ExecutorService by lazy {
            java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "anibox-progress-save").apply { isDaemon = true } }
        }

        /** main keeps the old file; other profiles get their own, named by a safe form of their id. */
        fun fileFor(profile: String): String =
            if (sameProfile(profile, ProgressLine.MAIN)) FILE
            else "progress-" + profile.lowercase().replace(Regex("[^a-z0-9_-]+"), "_").take(40) + ".json"

        fun sameProfile(a: String, b: String): Boolean =
            a.ifEmpty { ProgressLine.MAIN }.equals(b.ifEmpty { ProgressLine.MAIN }, ignoreCase = true)
        const val QUEUE = "journal-queue.jsonl"
        const val WATCHED_AT = 0.95

        /**
         * Review LOGIC-010: the share of an episode that counts as watched here: the PC's "Counts as watched at"
         * (library.json's prefs, set by AniBoxApp when a library comes), else [WATCHED_AT].
         */
        @Volatile var watchedAt: Double = WATCHED_AT

        fun watchedAtFrom(prefs: LanguagePrefs?): Double = prefs?.watchedAt?.takeIf { it in 0.5..1.0 } ?: WATCHED_AT

        /**
         * One remote line against the local entry: the new local entry, or null to keep it.
         * Newer wins; a watched mark is never removed by syncing; an older watched mark still marks an
         * episode this phone has but hasn't un-marked by hand.
         */
        fun mergeOne(local: LocalProgress?, remote: ProgressLine): LocalProgress? {
            // The last un-mark by hand known here or by the sender (review DATA-002, PC: Store.apply_newer_progress)
            val umAt = maxOf(local?.unmarkedAt ?: 0.0, remote.unmarkedAt, if (remote.unmarked) remote.updated else 0.0)
            // Marks only as a finish after the last un-mark: a line of a part watched again whose "watched" only came
            // along from before (a place before half the episode) doesn't count then (PC: is_part_played)
            val finish = remote.watched && remote.updated > umAt && !(umAt > 0 && isPartPlayed(remote.position, remote.duration))
            if (local == null) {
                return LocalProgress(remote.position, remote.duration, remote.watched, remote.updated,
                    unmarkedByHand = remote.unmarked, unmarkedAt = umAt)
            }
            if (remote.updated > local.updated) {
                // A newer "un-marked by hand" (on the PC or another phone) takes the mark away; nothing else does.
                // A newer watched line marks only when it's from after the last un-mark.
                // What's here stays watched, unless the sender knows of an un-mark by hand newer than anything here.
                val watched = if (remote.unmarked) false else finish || (local.watched && local.updated > umAt)
                return LocalProgress(
                    position = remote.position,
                    duration = if (remote.duration > 0) remote.duration else local.duration,
                    watched = watched,
                    updated = remote.updated,
                    unmarkedByHand = when {
                        remote.unmarked -> true
                        watched -> false
                        else -> local.unmarkedByHand
                    },
                    unmarkedAt = umAt,
                )
            }
            // An older watched line marks only an episode not un-marked by hand here, and only when it's newer
            // than the last un-mark (one from before it, e.g. a journal read again from the start, never does).
            if (finish && !local.watched && !local.unmarkedByHand) {
                return local.copy(watched = true, unmarkedAt = umAt)
            }
            if (umAt > local.unmarkedAt) return local.copy(unmarkedAt = umAt)
            return null
        }

        /** A line of a part played, not a finish (watched counts from 50 % on at the lowest setting; a finish is saved at 0 or at the end). */
        fun isPartPlayed(position: Double, duration: Double): Boolean = duration > 0 && position > 0 && position < duration * 0.5

        internal fun writeAtomic(target: File, data: ByteArray): Boolean {
            val tmp = File(target.parentFile, ".${target.name}.tmp")
            return try {
                FileOutputStream(tmp).use {
                    it.write(data)
                    it.fd.sync()
                }
                if (!tmp.renameTo(target)) {
                    target.delete()
                    tmp.renameTo(target)
                } else {
                    true
                }
            } catch (_: IOException) {
                tmp.delete()
                false
            }
        }
    }
}
