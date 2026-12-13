package io.github.patschgoo.anibox.sync

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.SecureRandom

/**
 * One place where a copy of the "AniBox Sync" folder lives (0.36.0, "Every device a host", step 1), as written in
 * every copy's `sync-id.json`. [kind] "share" = a drive share other devices can open (host/share/path), "pc" = a
 * folder on a PC's own disk (only that PC reaches it).
 */
data class SyncCopy(
    val id: String,
    val kind: String,
    val host: String = "",
    val share: String = "",
    val path: String = "",
    val address: String = "",
    val pc: String = "",
    val folder: String = "",
    val seen: Long = 0,
) {
    /** As a sync target, when other devices can open it. */
    val target: SyncTarget? get() =
        if (kind == "share" && host.isNotEmpty() && share.isNotEmpty()) SyncTarget(host, share, SyncTarget.cleanPath(path), "", address) else null

    /** How people know the place: \\HOST\Share\folder, or "PC-NAME: D:\…". */
    val display: String get() = target?.display ?: "${pc.ifEmpty { "PC" }}: $folder"

    fun toJson(): JSONObject = JSONObject().put("id", id).put("kind", kind).apply {
        if (host.isNotEmpty()) put("host", host)
        if (share.isNotEmpty()) put("share", share)
        if (kind == "share") put("path", path)
        if (address.isNotEmpty()) put("address", address)
        if (pc.isNotEmpty()) put("pc", pc)
        if (folder.isNotEmpty()) put("folder", folder)
        put("seen", seen)
    }

    companion object {
        fun fromJson(o: JSONObject?): SyncCopy? {
            val id = o?.optString("id", "").orEmpty()
            if (o == null || id.isEmpty()) return null
            return SyncCopy(
                id, o.optString("kind", ""), o.optString("host", ""), o.optString("share", ""), o.optString("path", ""),
                o.optString("address", "").takeIf { QrCode.isIpv4(it) } ?: "", o.optString("pc", ""), o.optString("folder", ""),
                o.optLong("seen", 0),
            )
        }
    }
}

/** `sync-id.json`: the library's ID (the same in every copy), this folder's copy ID, and every copy known. */
data class SyncId(val library: String, val copyId: String, val copies: List<SyncCopy>, val extra: JSONObject = JSONObject()) {
    fun encode(): ByteArray {
        val o = JSONObject(extra.toString()).put("format", 1).put("library", library).put("copy", copyId)
            .put("copies", JSONArray().apply { copies.forEach { put(it.toJson()) } })
        return o.toString(1).toByteArray(Charsets.UTF_8)
    }

    companion object {
        fun parse(data: ByteArray?): SyncId? {
            if (data == null) return null
            return try {
                val o = JSONObject(String(data, Charsets.UTF_8).removePrefix("\uFEFF"))
                val lib = o.optString("library", "").trim()
                if (lib.isEmpty()) return null
                val a = o.optJSONArray("copies") ?: JSONArray()
                val copies = (0 until a.length()).mapNotNull { SyncCopy.fromJson(a.optJSONObject(it)) }
                SyncId(lib, o.optString("copy", ""), copies, o)
            } catch (_: JSONException) {
                null
            }
        }
    }
}

/**
 * Makes two copies of the Sync folder the same, with the PC's rules (app/anibox/syncmirror.py; the journal cases in
 * app/tests/shared/mirror.json run on both). Journals (progress/, decisions/): see [mergeJournal], a missing end is
 * appended (never a rewrite of a journal that only grew); library.json and
 * pc.jsonl: the newer file wins (with [mirror]'s holdLibrary, an empty or much smaller library.json is held back, the
 * PC's `hold_library`, review RED-003); posters/ and clips/ go from the folder just read to the other; sync-id.json: the
 * copies lists are joined and each folder keeps its own copy ID. Nothing is ever deleted.
 */
object Mirror {
    const val SYNC_ID = "sync-id.json"
    private val JOURNAL_DIRS = listOf("progress", "decisions")
    private val WHOLE = listOf("library.json", "progress/pc.jsonl")
    private val COPY_DIRS = listOf("posters", "clips")
    const val MAX_COPIES = 12
    private val random = SecureRandom()

    fun newId(): String = ByteArray(6).also { random.nextBytes(it) }.joinToString("") { "%02x".format(it) }

    private fun lines(data: ByteArray): List<String> {
        val text = String(data, Charsets.UTF_8)
        val parts = text.split('\n')
        // the last part has no newline after it: a line cut off by an interrupted write (or nothing)
        return parts.dropLast(1).filter { it.isNotBlank() }.map { it + "\n" }
    }

    /**
     * One journal from two copies of it (the PC's `merge_journal`): the longer when one starts the other; when both
     * grew from the same start (they share at least the first whole line: the owner wrote to two copies in turn),
     * the newer copy's lines and then the lines only the older one has; otherwise the owner rewrote (compacted) it
     * and the newer copy wins as it is (joining them would blow the compacted journal up again every time;
     * [SyncEngine.compact] always changes the first line). [aNewer]: [a] was written last.
     */
    fun mergeJournal(a: ByteArray, b: ByteArray, aNewer: Boolean = true): ByteArray {
        if (a.contentEquals(b) || startsWith(a, b)) return a
        if (startsWith(b, a)) return b
        val (new, old) = if (aNewer) a to b else b to a
        if (commonLines(a, b) == 0) return new
        val first = lines(new)
        val have = first.toHashSet()
        val out = ByteArrayOutputStream()
        (first + lines(old).filter { it !in have }).forEach { out.write(it.toByteArray(Charsets.UTF_8)) }
        return out.toByteArray()
    }

    /** How many bytes of whole lines (up to and including a newline) both start with. */
    private fun commonLines(a: ByteArray, b: ByteArray): Int {
        var n = 0
        val max = minOf(a.size, b.size)
        while (n < max && a[n] == b[n]) n++
        var i = n - 1
        while (i >= 0 && a[i] != '\n'.code.toByte()) i--
        return i + 1
    }

    /**
     * Writes [merged] where [have] was read: only the missing end appended when [have] starts it, else the whole
     * file replaced. Nothing when the file changed since it was read (its owner wrote meanwhile; the next mirror
     * takes it). True when written.
     */
    @Throws(IOException::class)
    private fun putJournal(f: SyncFolder, path: String, have: ByteArray, merged: ByteArray): Boolean {
        val now = f.read(path) ?: ByteArray(0)
        if (!now.contentEquals(have)) return false
        if (have.isNotEmpty() && startsWith(merged, have)) {
            f.append(path, merged.copyOfRange(have.size, merged.size))
            return true
        }
        write(f, path, merged)
        return true
    }

    private fun startsWith(whole: ByteArray, start: ByteArray): Boolean =
        whole.size >= start.size && start.indices.all { whole[it] == start[it] }

    fun joinCopies(a: List<SyncCopy>, b: List<SyncCopy>): List<SyncCopy> {
        val byId = LinkedHashMap<String, SyncCopy>()
        for (c in a + b) {
            val have = byId[c.id]
            if (have == null || c.seen > have.seen) byId[c.id] = c
        }
        return byId.values.sortedByDescending { it.seen }.take(MAX_COPIES)
    }

    private fun safe(name: String) = name.isNotEmpty() && !name.startsWith(".") && '/' !in name && '\\' !in name && ".." !in name

    /** When a file was written (ms), from its stamp ("size:time" / "size-time"), or -1. */
    fun modified(f: SyncFolder, path: String): Long =
        f.stamp(path)?.substringAfterLast(':')?.substringAfterLast('-')?.toLongOrNull() ?: -1L

    private fun write(f: SyncFolder, path: String, data: ByteArray) {
        val dir = path.substringBeforeLast('/', "")
        if (dir.isNotEmpty()) f.ensureDir(dir)
        f.replace(path, "${if (dir.isEmpty()) "" else "$dir/"}.${path.substringAfterLast('/')}.anibox-${newId().take(6)}.tmp", data)
    }

    /**
     * Makes `sync-id.json` in [f] when it's missing (with [library], else a new ID) and puts [place] on its list as
     * this folder's own entry. Returns what's in it.
     */
    @Throws(IOException::class)
    fun ensureId(f: SyncFolder, place: SyncCopy?, library: String = "", now: Long = System.currentTimeMillis() / 1000): SyncId {
        val had = SyncId.parse(f.read(SYNC_ID))
        var id = had ?: SyncId(library.ifEmpty { newId() }, newId(), emptyList())
        if (id.copyId.isEmpty()) id = id.copy(copyId = newId())
        var changed = had == null || had.copyId != id.copyId
        if (place != null) {
            val entry = place.copy(id = id.copyId, seen = now)
            val old = id.copies.firstOrNull { it.id == id.copyId }
            if (old == null || old.copy(seen = 0) != entry.copy(seen = 0) || now - old.seen > 86_400) {
                id = id.copy(copies = id.copies.filter { it.id != id.copyId } + entry)
                changed = true
            }
        }
        if (changed) write(f, SYNC_ID, id.encode())
        return id
    }

    /** [heldLibrary]: (shows in the newer library.json, shows in the one kept) when it was held back. */
    data class Counts(val journals: Int = 0, val whole: Int = 0, val files: Int = 0, val heldLibrary: Pair<Int, Int>? = null) {
        val any: Boolean get() = journals + whole + files > 0
    }

    /**
     * Review RED-003 / DATA-005 (PC: `syncmirror.hold_library`, shared cases `libraryCases` in
     * app/tests/shared/mirror.json): a library.json [newer] that must not replace [older]: it lists nothing while
     * [older] lists shows, or fewer than half of [older]'s (at least 20) shows.
     */
    fun holdLibrary(newer: ByteArray?, older: ByteArray?): Boolean {
        if (LinkSync.listsNothing(newer) && LinkSync.showCount(older) > 0) return true
        return LinkSync.muchSmaller(older, newer)
    }

    /**
     * Makes [a] (the folder just read) and [b] the same, both ways. [oneWay] (0.52.0, the files another device sent
     * over AniBox Link): only [b] is written; [a] stays exactly as it came. [holdLibrary] (copies of one's own Sync
     * folder): an empty or much smaller library.json isn't copied over the other copy's ([Counts.heldLibrary]).
     */
    @Throws(IOException::class)
    fun mirror(a: SyncFolder, b: SyncFolder, oneWay: Boolean = false, holdLibrary: Boolean = false): Counts {
        var held: Pair<Int, Int>? = null
        var journals = 0
        var whole = 0
        var files = 0
        for (dir in JOURNAL_DIRS) {
            val na = a.listFiles(dir).filter(::safe).toSet()
            val nb = b.listFiles(dir).filter(::safe).toSet()
            for (name in (na + nb).sorted()) {
                if (!name.endsWith(".jsonl") || (dir == "progress" && name == "pc.jsonl")) continue
                val path = "$dir/$name"
                val da = if (name in na) a.read(path) ?: ByteArray(0) else ByteArray(0)
                val db = if (name in nb) b.read(path) ?: ByteArray(0) else ByteArray(0)
                val ta = if (name in na) modified(a, path) else -1L
                val tb = if (name in nb) modified(b, path) else -1L
                val merged = mergeJournal(da, db, ta >= tb)
                if (!oneWay && !merged.contentEquals(da) && putJournal(a, path, da, merged)) journals++
                if (!merged.contentEquals(db) && putJournal(b, path, db, merged)) journals++
            }
        }
        for (path in WHOLE) {
            val ta = modified(a, path)
            val tb = modified(b, path)
            if (ta < 0 && tb < 0) continue
            val (src, dst) = if (ta >= tb) a to b else b to a
            if (oneWay && dst === a) continue
            val data = src.read(path) ?: continue
            val have = dst.read(path)
            if (holdLibrary && path == "library.json" && have != null && !have.contentEquals(data) && holdLibrary(data, have)) {
                held = LinkSync.showCount(data) to LinkSync.showCount(have)
                continue // the other copy keeps its library
            }
            if (have == null || !have.contentEquals(data)) {
                write(dst, path, data)
                // keep the source's time, like the PC's os.utime, so the copy doesn't look newer than it is
                val t = maxOf(ta, tb)
                if (t > 0 && dst is FileSyncFolder) dst.setModified(path, t)
                whole++
            }
        }
        for (dir in COPY_DIRS) {
            val nb = b.listFiles(dir).toSet()
            for (name in a.listFiles(dir).filter(::safe)) {
                if (name in nb) continue
                a.read("$dir/$name")?.let { write(b, "$dir/$name", it); files++ }
            }
        }
        val ia = SyncId.parse(a.read(SYNC_ID))
        val ib = SyncId.parse(b.read(SYNC_ID))
        if (ia != null || ib != null) {
            val lib = (ia ?: ib)!!.library
            val copies = joinCopies(ia?.copies.orEmpty(), ib?.copies.orEmpty())
            for ((side, have) in if (oneWay) listOf(b to ib) else listOf(a to ia, b to ib)) {
                val mine = SyncId(have?.library?.ifEmpty { lib } ?: lib, have?.copyId?.ifEmpty { newId() } ?: newId(), copies, have?.extra ?: JSONObject())
                if (have == null || have.library != mine.library || have.copies != mine.copies) write(side, SYNC_ID, mine.encode())
            }
        }
        return Counts(journals, whole, files, held)
    }
}
