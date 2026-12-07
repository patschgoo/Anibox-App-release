package io.github.patschgoo.anibox.data

import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.net.SmbConnection
import io.github.patschgoo.anibox.sync.Hosted
import io.github.patschgoo.anibox.sync.Mirror
import io.github.patschgoo.anibox.sync.SyncCopy
import io.github.patschgoo.anibox.sync.SyncEngine
import io.github.patschgoo.anibox.sync.SyncId
import io.github.patschgoo.anibox.sync.SyncTarget
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * 0.54.0 / PC 1.84.0 (uninstall follow-ups, point 1): a Sync folder outside this device's own storage (a drive here,
 * or a share on another device; installs from before 0.52 still use one, often shared by several devices). Reset to
 * clean install offers, unticked, to remove this device's own entries there ([plan] `own`: its progress journal, its
 * hosts entry, its copies entry in sync-id.json, library.json only when this device wrote it) and, only when
 * sync-id.json names no other device's copy seen in the last 30 days, the whole AniBox Sync folder (only AniBox's own
 * files, then the folders left empty; the rest stays). Every file is listed before the final yes. Nothing here runs
 * without that tick; never anything outside a folder called "AniBox Sync".
 */
object OldSync {
    const val RECENT_S = 30L * 86_400
    private val OWN_FILES = listOf(Mirror.SYNC_ID, SyncEngine.LIBRARY)
    private val OWN_DIRS = listOf("progress", "decisions", SyncEngine.POSTERS, "clips", Hosted.DIR, "reports")

    /** A Sync folder as this cleanup reaches it. Paths relative to it, forward slashes. */
    interface Place {
        /** (name, is a folder) of [dir] ("" = the folder itself); empty when it isn't there. */
        @Throws(IOException::class) fun list(dir: String): List<Pair<String, Boolean>>
        @Throws(IOException::class) fun read(path: String): ByteArray?
        /** Writes [data] to [path] through a temporary file next to it. */
        @Throws(IOException::class) fun write(path: String, data: ByteArray)
        /** Removes the file; true when it is gone. */
        @Throws(IOException::class) fun deleteFile(path: String): Boolean
        /** Removes the folder when empty ("" = the Sync folder itself); true when it is gone. */
        @Throws(IOException::class) fun deleteDir(path: String): Boolean
        /** The folder's name (must be "AniBox Sync"). */
        val name: String
    }

    /** A Sync folder on a drive of this device (or anywhere on its file system). */
    class FilePlace(private val dir: File) : Place {
        private fun f(p: String): File {
            val clean = SyncTarget.filePath(p)
            require(clean.split('/').none { it == ".." }) { "bad path" }
            return if (clean.isEmpty()) dir else File(dir, clean)
        }
        override val name: String get() = dir.name
        override fun list(dir: String) = f(dir).listFiles()?.map { it.name to it.isDirectory }.orEmpty()
        override fun read(path: String) = f(path).takeIf { it.isFile }?.readBytes()
        override fun write(path: String, data: ByteArray) {
            val t = f(path)
            val tmp = File(t.parentFile, ".${t.name}.anibox-${Mirror.newId().take(6)}.tmp")
            FileOutputStream(tmp).use { it.write(data); it.fd.sync() }
            if (!tmp.renameTo(t)) { tmp.delete(); throw IOException("${t.name} couldn't be written") }
        }
        override fun deleteFile(path: String): Boolean { val x = f(path); return !x.exists() || (x.isFile && x.delete()) }
        override fun deleteDir(path: String): Boolean { val x = f(path); return !x.exists() || (x.isDirectory && x.list()?.isEmpty() == true && x.delete()) }
    }

    /** A Sync folder [base] (relative to the share's top, never "") on a share. */
    class SmbPlace(private val smb: SmbConnection, private val base: String) : Place {
        private fun p(path: String): String {
            val clean = SyncTarget.filePath(path)
            require(clean.split('/').none { it == ".." }) { "bad path" }
            return if (clean.isEmpty()) base else "$base/$clean"
        }
        override val name: String get() = base.substringAfterLast('/')
        override fun list(dir: String) = try {
            smb.list(p(dir)).map { it.name to it.folder }
        } catch (e: io.github.patschgoo.anibox.net.SmbProblem) {
            if (e.problem == io.github.patschgoo.anibox.net.Problem.NOT_FOUND) emptyList() else throw e
        }
        override fun read(path: String) = smb.readAll(p(path))
        override fun write(path: String, data: ByteArray) {
            val name = p(path)
            val parent = name.substringBeforeLast('/', "")
            val temp = (if (parent.isEmpty()) "" else "$parent/") + "." + name.substringAfterLast('/') + ".anibox-" + Mirror.newId().take(6) + ".tmp"
            smb.replace(name, temp, data)
        }
        override fun deleteFile(path: String): Boolean { smb.delete(p(path)); return true }
        override fun deleteDir(path: String): Boolean = smb.removeEmptyDir(p(path))
    }

    /** One file this cleanup would touch: [path] in the folder, [kind] "progress", "host", "library", "sync-id" (only this device's entry taken out) or "file". */
    data class Item(val path: String, val kind: String)

    /**
     * What a reset may do in the Sync folder: [own] this device's entries ([copies]: its copies entries' ids in
     * sync-id.json), [whole] every AniBox file in it (with [own] these are the exact files), [blockers] the places of
     * other devices' copies seen in the last 30 days (the whole folder stays while there are any).
     */
    data class Plan(val own: List<Item>, val copies: List<String>, val whole: List<String>, val blockers: List<String>) {
        val wholeAllowed: Boolean get() = blockers.isEmpty() && whole.isNotEmpty()
    }

    /** Whether a copies entry in sync-id.json is this device's own (a share on it, named by its device name). */
    fun isOwnCopy(c: SyncCopy, deviceName: String): Boolean =
        deviceName.isNotBlank() && ((c.kind == "share" && c.host.equals(deviceName, ignoreCase = true)) || (c.kind == "pc" && c.pc == deviceName))

    /**
     * Reads the folder (nothing is changed). [journal]: this device's journal name ("pixel-7-ab12.jsonl"),
     * [deviceName]: the name it writes library.json and its copies entry with.
     */
    @Throws(IOException::class)
    fun plan(place: Place, journal: String, deviceName: String, nowS: Long): Plan {
        if (!place.name.equals(SyncTarget.SYNC_DIR, ignoreCase = true)) return Plan(emptyList(), emptyList(), emptyList(), emptyList())
        val top = place.list("")
        fun hasFile(dir: String, n: String) = place.list(dir).any { it.first == n && !it.second }
        val own = ArrayList<Item>()
        if (journal.isNotEmpty() && hasFile("progress", journal)) own += Item("progress/$journal", "progress")
        val host = Hosted.fileName(journal)
        if (journal.isNotEmpty() && hasFile(Hosted.DIR, host)) own += Item("${Hosted.DIR}/$host", "host")
        if (top.any { it.first == SyncEngine.LIBRARY && !it.second }) {
            val pc = runCatching { JSONObject(String(place.read(SyncEngine.LIBRARY) ?: ByteArray(0), Charsets.UTF_8).removePrefix("\uFEFF")).optString("pc") }.getOrDefault("")
            if (pc.isNotEmpty() && pc == deviceName) own += Item(SyncEngine.LIBRARY, "library")
        }
        val id = if (top.any { it.first == Mirror.SYNC_ID && !it.second }) SyncId.parse(place.read(Mirror.SYNC_ID)) else null
        val copies = id?.copies.orEmpty().filter { isOwnCopy(it, deviceName) }.map { it.id }
        if (copies.isNotEmpty()) own += Item(Mirror.SYNC_ID, "sync-id")
        // other devices' copies seen lately keep the whole folder (this folder's own entry doesn't count)
        val blockers = id?.copies.orEmpty().filter { c ->
            c.id != id?.copyId && !isOwnCopy(c, deviceName) && c.seen > 0 && nowS - c.seen < RECENT_S
        }.map { it.display }.distinct()
        // the exact AniBox files in it
        val whole = ArrayList<String>()
        for (n in OWN_FILES) if (top.any { it.first == n && !it.second }) whole += n
        for ((n, dir) in top) if (!dir && n.contains(".anibox-") && (n.endsWith(".tmp") || n.endsWith(".anibox-old"))) whole += n
        for (d in OWN_DIRS) if (top.any { it.first == d && it.second }) walk(place, d, whole, 0)
        return Plan(own, copies, whole, blockers)
    }

    private fun walk(place: Place, dir: String, out: MutableList<String>, depth: Int) {
        if (depth > 4 || out.size > 200_000) return
        for ((n, isDir) in place.list(dir)) {
            if (n == "." || n == "..") continue
            if (isDir) walk(place, "$dir/$n", out, depth + 1) else out += "$dir/$n"
        }
    }

    /** Removes this device's entries ([Plan.own]); returns (done, failed) paths. */
    fun removeOwn(place: Place, plan: Plan): Pair<List<String>, List<String>> {
        val done = ArrayList<String>()
        val failed = ArrayList<String>()
        for (item in plan.own) {
            try {
                when (item.kind) {
                    "sync-id" -> {
                        val raw = place.read(item.path) ?: throw IOException("not there any more")
                        val o = JSONObject(String(raw, Charsets.UTF_8).removePrefix("\uFEFF"))
                        val a = o.optJSONArray("copies") ?: JSONArray()
                        val keep = JSONArray()
                        for (i in 0 until a.length()) {
                            val c = a.optJSONObject(i)
                            if (c == null || c.optString("id") !in plan.copies) keep.put(a.get(i))
                        }
                        o.put("copies", keep)
                        place.write(item.path, o.toString(1).toByteArray(Charsets.UTF_8))
                    }
                    else -> if (!place.deleteFile(item.path)) throw IOException("not removed")
                }
                done += item.path
            } catch (e: Exception) {
                DebugLog.w("reset", "${item.path} in the old Sync folder wasn't changed", e)
                failed += item.path
            }
        }
        return done to failed
    }

    /**
     * Removes the whole AniBox Sync folder's own files ([Plan.whole]), then the folders left empty, then the folder
     * itself when nothing else is in it. Only when [Plan.wholeAllowed]. Returns how many entries stayed in it (-1: not done).
     */
    fun removeWhole(place: Place, plan: Plan): Int {
        if (!plan.wholeAllowed || !place.name.equals(SyncTarget.SYNC_DIR, ignoreCase = true)) return -1
        for (p in plan.whole) runCatching { place.deleteFile(p) }.onFailure { DebugLog.w("reset", "$p wasn't removed", it) }
        val dirs = plan.whole.flatMap { p -> generateSequence(p.substringBeforeLast('/', "")) { d -> d.substringBeforeLast('/', "").takeIf { it.isNotEmpty() } }.filter { it.isNotEmpty() }.toList() }
            .distinct().sortedByDescending { it.count { c -> c == '/' } }
        for (d in dirs) runCatching { place.deleteDir(d) }
        runCatching { place.deleteDir("") }
        return runCatching { place.list("").size }.getOrDefault(0)
    }
}
