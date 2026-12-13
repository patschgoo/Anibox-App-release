package io.github.patschgoo.anibox.sync

import org.json.JSONArray
import org.json.JSONObject

/** One video a device shares (its hosts/<device>.json). */
data class HostVideo(val id: String, val title: String, val folder: String, val file: String, val size: Long)

/**
 * A device's hosts/<device>.json: who it is, how to ask it ([HostInfo]) and what it shares. 0.65.0 (user: "Share my
 * files picks libraries"): [libraries] = the names of this device's own libraries it gives out, [shares] = the
 * library.json share ids plugged into it. Their episodes are asked for by episode key; older versions ignore both.
 */
data class HostFile(
    val info: HostInfo,
    val videos: List<HostVideo>,
    val updated: Double,
    val libraries: List<String> = emptyList(),
    val shares: List<String> = emptyList(),
) {
    fun encode(): ByteArray = JSONObject()
        .put("id", info.id).put("name", info.name).put("kind", info.kind)
        .put("address", info.address).put("tailscale", info.tailscale)
        .put("port", info.port).put("key", info.key).put("on", info.on).put("updated", updated)
        .put("videos", JSONArray().apply {
            videos.forEach { v -> put(JSONObject().put("id", v.id).put("title", v.title).put("folder", v.folder).put("file", v.file).put("size", v.size)) }
        })
        .apply {
            if (libraries.isNotEmpty()) put("libraries", JSONArray(libraries))
            if (shares.isNotEmpty()) put("shares", JSONArray(shares))
        }
        .toString().toByteArray(Charsets.UTF_8)
}

/**
 * Share my files on phones (0.36.0, "Every device a host", step 3): each device that shares writes
 * `hosts/<device>.json` into the Sync folder, and every other device adds its videos to the library as
 * "From <device>" (one show per folder). The PC lists itself in library.json instead (its own episodes keep their
 * shows and only get a `host`).
 */
object Hosted {
    const val DIR = "hosts"
    private val safeId = Regex("[A-Za-z0-9_-]{1,80}")

    /** hosts/<this>.json for a device whose journal is [journalName] ("pixel-7-ab12.jsonl" -> "pixel-7-ab12.json"). */
    fun fileName(journalName: String): String = journalName.removeSuffix(".jsonl") + ".json"

    fun parse(bytes: ByteArray?): HostFile? {
        if (bytes == null || bytes.size > 4_000_000) return null
        val o = try { JSONObject(String(bytes, Charsets.UTF_8)) } catch (_: org.json.JSONException) { return null }
        val info = LibraryParser.hostInfo(o) ?: return null
        if (!safeId.matches(info.id)) return null
        val videos = o.arr("videos").objects().mapNotNull { v ->
            val id = v.str("id")
            val file = v.str("file").substringAfterLast('/').substringAfterLast('\\')
            if (!safeId.matches(id) || file.isEmpty() || file.startsWith(".")) null
            else HostVideo(id, v.str("title").ifEmpty { file.substringBeforeLast('.') }.take(200), v.str("folder").replace('\\', '/').trim('/').take(200), file.take(200), (v.num("size") ?: 0.0).toLong())
        }.distinctBy { it.id }.take(5000)
        val libraries = o.arr("libraries").strings().filter { it.isNotEmpty() }.distinct().take(200)
        val shares = o.arr("shares").strings().filter { it.isNotEmpty() }.distinct().take(50)
        return HostFile(info, videos, o.num("updated") ?: 0.0, libraries, shares)
    }

    /** [lib] with the other devices' shared videos ([files], not [ownId]) as shows, and their [HostInfo] in hosts. */
    fun merge(lib: Library, files: List<HostFile>, ownId: String): Library {
        val others = files.filter { it.info.id != ownId && lib.hosts.none { h -> h.id == it.info.id } }
        if (others.isEmpty()) return lib
        // 0.65.0: a device that gives out whole libraries: their episodes on its own drives get it as host (asked by
        // episode key). A file on a share still plays from the share first; the host is the way without a sign-in.
        val byLibrary = others.filter { it.info.on && it.libraries.isNotEmpty() && it.shares.isNotEmpty() }
        val shows = ArrayList(if (byLibrary.isEmpty()) lib.shows else lib.shows.map { s ->
            val f = byLibrary.firstOrNull { s.library in it.libraries } ?: return@map s
            if (s.episodes.none { it.host == null && it.share in f.shares }) s
            else s.copy(episodes = s.episodes.map { e -> if (e.host == null && e.share in f.shares) e.copy(host = f.info.id, hostRef = e.key) else e })
        })
        val sections = ArrayList(lib.libraries)
        for (f in others.filter { it.info.on && it.videos.isNotEmpty() }) {
            val library = "From ${f.info.name}"
            if (sections.none { it.name == library }) sections += LibrarySection(library, "series")
            for ((folder, vids) in f.videos.groupBy { it.folder.substringAfterLast('/').ifEmpty { f.info.name } }.toSortedMap(String.CASE_INSENSITIVE_ORDER)) {
                val id = "$library\\$folder"
                shows += Show(
                    id = id, library = library, folder = folder, title = folder, kind = "series", by = "host",
                    episodes = vids.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.file }).map { v ->
                        Episode(key = "$id\\${v.file}", file = v.file, label = v.title, host = f.info.id, hostRef = v.id)
                    },
                )
            }
        }
        return lib.copy(shows = shows, libraries = sections, hosts = lib.hosts + others.map { it.info })
    }
}
