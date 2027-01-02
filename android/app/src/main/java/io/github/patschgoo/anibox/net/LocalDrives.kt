package io.github.patschgoo.anibox.net

import io.github.patschgoo.anibox.sync.LibraryParser
import io.github.patschgoo.anibox.sync.LibraryResult
import io.github.patschgoo.anibox.sync.SyncTarget
import java.io.File

/**
 * Drives plugged into this device (A3): the Shield shares each USB drive as "External USB drive-1a2b3c4d"
 * and mounts it itself at /storage/1A2B-3C4D. On the Shield the app reads them directly: faster than going
 * over the network to itself, and no password.
 */
object LocalDrives {
    private val hexId = Regex("([0-9A-Fa-f]{4})-?([0-9A-Fa-f]{4})(?![0-9A-Fa-f])")
    private val volumeName = Regex("^[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}$")

    private class Seen(val root: File?, val at: Long)
    private val seen = java.util.concurrent.ConcurrentHashMap<String, Seen>()

    /**
     * Where [share] is mounted on this device, or null (not plugged in here, or not readable).
     * 0.61.3 (the user's Shield froze in Settings: the info files card asked this for each of 14,074 episodes on the
     * screen thread, three drive checks each): the answer for the real /storage is kept for 5 seconds.
     */
    fun root(share: String, storage: File = File("/storage")): File? {
        if (storage.path != "/storage") return look(share, storage)
        val now = System.currentTimeMillis()
        seen[share]?.let { if (now - it.at < 5_000) return it.root }
        return look(share, storage).also { seen[share] = Seen(it, now) }
    }

    private fun look(share: String, storage: File): File? {
        val m = hexId.findAll(share).lastOrNull() ?: return null
        val a = m.groupValues[1]
        val b = m.groupValues[2]
        for (name in listOf("${a.uppercase()}-${b.uppercase()}", "${a.lowercase()}-${b.lowercase()}", "$a-$b")) {
            val f = File(storage, name)
            if (f.isDirectory && f.canRead()) return f
        }
        return null
    }

    /** The share name a mounted drive would have on the network ("…-1a2b3c4d" part only). */
    fun idOf(volume: File): String? = volume.name.takeIf { volumeName.matches(it) }?.replace("-", "")?.lowercase()

    /** A file of [share] at [path] (forward slashes) when the drive is here, else null. */
    fun file(share: String, path: String, storage: File = File("/storage")): File? {
        val r = root(share, storage) ?: return null
        if (path.split('/', '\\').any { it == ".." }) return null
        val f = File(r, path)
        return f.takeIf { it.isFile && it.canRead() }
    }

    /**
     * "AniBox Sync" folders with a library.json on this device's drives: (drive, folder relative to it).
     * Looks at most [depth] folders deep (the PC puts it near the top, e.g. NVIDIA_SHIELD/Anime/AniBox Sync).
     */
    fun syncFolders(storage: File = File("/storage"), depth: Int = 4, empty: Boolean = false): List<Pair<File, String>> {
        val out = ArrayList<Pair<File, String>>()
        // 0.36.2: Android's own list of drives too (listing /storage needs "All files access" on Android 11+)
        val volumes = volumes(storage).filter { it.isDirectory && it.canRead() }
        for (v in volumes) {
            var level = listOf(v)
            for (d in 0..depth) {
                val next = ArrayList<File>()
                for (dir in level) {
                    // [empty]: also an "AniBox Sync" folder that was made but has no library.json yet (0.36.2)
                    if (dir.name.equals("AniBox Sync", ignoreCase = true) && (empty || File(dir, "library.json").isFile)) {
                        out += v to dir.relativeTo(v).invariantSeparatorsPath
                        continue
                    }
                    if (d < depth) dir.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }?.let { next += it.take(200) }
                }
                level = next
                if (level.isEmpty()) break
            }
        }
        return out
    }

    /**
     * Sync folders on this device's drives as targets: the share named in the folder's own library.json
     * whose drive is the one it sits on (so host and share are exactly what the PC uses for the episodes).
     */
    fun targets(storage: File = File("/storage")): List<SyncTarget> = syncFolders(storage).mapNotNull { (volume, rel) ->
        val text = try { File(File(volume, rel), "library.json").readText() } catch (_: Exception) { return@mapNotNull null }
        val lib = (LibraryParser.parse(text) as? LibraryResult.Ok)?.library ?: return@mapNotNull null
        val share = lib.shares.firstOrNull { root(it.share, storage)?.canonicalPath == volume.canonicalPath } ?: return@mapNotNull null
        SyncTarget(share.host, share.share, rel, address = share.address, tailscale = share.tailscale)
    }

    /** One drive for the pickers: [label] as Android names it ("ORICO", "USB drive"), sizes in bytes (0 = unknown). */
    data class Drive(val dir: File, val label: String, val total: Long, val free: Long)

    /**
     * The drives Android's storage service knows (set by the app at start, from StorageManager). Android 11+
     * hides `/storage`'s listing until "All files access" is on, so without this the Shield's own drives
     * looked missing and "Use this device's own drives" never showed (user's photo, 2026-11-30).
     */
    @Volatile var system: () -> List<Drive> = { emptyList() }

    /** Drives mounted on this device: Android's list plus whatever `/storage` shows (no permission needed). */
    fun volumes(storage: File = File("/storage"), known: List<File> = if (storage.path == "/storage") safeSystem().map { it.dir } else emptyList()): List<File> {
        val listed = storage.listFiles()?.filter { volumeName.matches(it.name) && it.isDirectory }.orEmpty()
        return (known + listed).distinctBy { it.name.uppercase() }.sortedBy { it.name }
    }

    /** The drives with their names and sizes, for "Pick the folder". */
    fun drives(storage: File = File("/storage")): List<Drive> {
        val named = if (storage.path == "/storage") safeSystem() else emptyList()
        return volumes(storage).map { v ->
            named.firstOrNull { it.dir.name.equals(v.name, ignoreCase = true) }
                ?: Drive(v, v.name, runCatching { v.totalSpace }.getOrDefault(0L), runCatching { v.usableSpace }.getOrDefault(0L))
        }
    }

    private fun safeSystem(): List<Drive> = try { system().filter { volumeName.matches(it.dir.name) } } catch (_: Exception) { emptyList() }

    /** Folders inside [dir] for the picker (hidden ones left out), sorted by name. Empty when it can't be read. */
    fun folders(dir: File): List<File> =
        dir.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }?.sortedWith(compareBy(NaturalOrder) { it.name }).orEmpty()

    /** True when [dir] is an AniBox Sync folder (it holds a library.json). */
    fun isSyncFolder(dir: File): Boolean = File(dir, "library.json").isFile

    /** True when [dir] is called "AniBox Sync", with or without a library.json in it yet (0.36.2). */
    fun isSyncName(dir: File): Boolean = dir.name.equals(SyncTarget.SYNC_DIR, ignoreCase = true)

    /** [dir] itself when it's called "AniBox Sync", else its "AniBox Sync" child, even an empty one; else null. */
    fun syncNamedAt(dir: File): File? =
        if (isSyncName(dir)) dir else dir.listFiles()?.firstOrNull { it.isDirectory && isSyncName(it) }

    /**
     * The sync folder the user picked: [dir] itself when it holds a library.json, else its "AniBox Sync" child
     * when that has one, else null (then the app offers to make one there).
     */
    fun syncFolderAt(dir: File): File? = when {
        isSyncFolder(dir) -> dir
        else -> dir.listFiles()?.firstOrNull { it.isDirectory && it.name.equals("AniBox Sync", ignoreCase = true) && isSyncFolder(it) }
    }

    /** The sync folder at [dir] (on drive [volume]) as a target: the share from its library.json when it names this drive. */
    fun targetAt(volume: File, dir: File, host: String, ownShare: String, address: String, tailscale: String, storage: File = File("/storage")): SyncTarget {
        val rel = dir.relativeTo(volume).invariantSeparatorsPath
        val lib = try { (LibraryParser.parse(File(dir, "library.json").readText()) as? LibraryResult.Ok)?.library } catch (_: Exception) { null }
        val share = lib?.shares?.firstOrNull { root(it.share, storage)?.canonicalPath == volume.canonicalPath }
        return if (share != null) SyncTarget(share.host, share.share, rel, address = share.address.ifEmpty { address }, tailscale = share.tailscale.ifEmpty { tailscale })
        else SyncTarget(host, ownShare, rel, host, address, tailscale)
    }

    /** True when [t]'s folder is on a drive plugged into this device (then no sign-in is needed). */
    fun has(t: SyncTarget, storage: File = File("/storage")): Boolean =
        root(t.share, storage)?.let { File(File(it, t.path), "library.json").isFile } == true
}
