package io.github.patschgoo.anibox.home

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/** A library folder picked on this device: [name] is the folder's own name (= the library, as on the PC). */
data class LibraryPick(
    /** The folder on the device (absolute). */
    val path: String,
    val name: String,
    /** "auto", "anime", "series", "movies", "homevideo" or "documentary" (the last two never guessed). */
    val kind: String = "auto",
    /** "original", "english" or "german". */
    val lang: String = "original",
    /** How folders become shows (like the PC's "Shows" column): "folders" = one show per folder inside the library
     *  (subfolders belong to it), "all" = every folder with videos is its own show. */
    val shows: String = "folders",
)

/** What the online sites said about one MyAnimeList entry (AniList, Wikidata), kept on the device. */
data class OnlineInfo(
    val anilistId: String = "",
    val description: String = "",
    val genres: List<String> = emptyList(),
    val studio: String = "",
    val english: String = "",
    val native: String = "",
    val german: String = "",
    val banner: String = "",
    /** Episode titles by number (from Kitsu), if fetched. */
    val episodeTitles: Map<Int, String> = emptyMap(),
)

/** One picked library as read from its drive: [shareId] and [prefix] place it on the network (prefix = the library folder inside the share). */
data class ScannedLibrary(val pick: LibraryPick, val shareId: String, val prefix: String, val shows: List<Folders.FoundShow>)

/**
 * Makes library.json (format 1, the same file AniBox on the PC writes, so phones read it unchanged) from what this
 * device found on its own drives, on top of the library.json that was there before:
 *
 * - a show the PC wrote keeps everything the PC knew (match, info, poster, episode titles); only its episode list
 *   follows the drive (new files added, gone ones dropped, the PC's lines for the others kept);
 * - a show only this device knows is matched here and filled from [info];
 * - shows of a library read in this run that are on a drive plugged in here but no longer found are left out
 *   (shows this device made of a library that isn't picked any more too); the PC's shows of libraries that weren't
 *   read here stay as they were;
 *   everything else the PC wrote (other shares, the PC's own drives, profiles, languages) stays as it was.
 *
 * Shows this device made carry `"by": "home"`, so the next build may change them again.
 */
object Builder {
    const val BY = "home"

    data class Device(val name: String, val app: String, val version: String)

    /** The PC's short id for a share ("s" + 8 hex), the same on both sides (phonesync.share_id). */
    fun shareId(host: String, share: String): String = "s" + sha1("${host.lowercase()}\\${share.lowercase()}").take(8)

    fun sha1(text: String): String = sha1(text.toByteArray(Charsets.UTF_8))

    /**
     * 0.72.0 (gap review G1): [decisions] about [show] (a show this device builds, JSON as in library.json) or its
     * [library], in the order they were made, with the PC's rules (like [io.github.patschgoo.anibox.sync.Decisions.overlay]):
     * a match by hand, This match is right, Approve, Later, a lock, Ask first, a whole library's lock, the title.
     */
    fun applyDecisions(show: JSONObject, decisions: List<io.github.patschgoo.anibox.sync.Decision>, library: String) {
        val id = show.optString("id")
        val mine = decisions.filter { (it.show == id && it.show.isNotEmpty()) || (it.kind == io.github.patschgoo.anibox.sync.Decision.LIBRARY && it.library == library) }
        if (mine.isEmpty()) return
        fun lockTo(state: String, confirmAsk: Boolean) {
            if (state !in io.github.patschgoo.anibox.sync.Decision.LOCKS) return
            val now = show.optString("lock", "open")
            if (io.github.patschgoo.anibox.sync.Decision.rank(state) < io.github.patschgoo.anibox.sync.Decision.rank(now) && show.optBoolean("ask") && !confirmAsk) return
            show.put("lock", state)
            val review = show.optString("review")
            show.put("review", if (state == "locked") "locked" else if (review == "locked") "needs" else review)
        }
        for (d in mine.sortedBy { it.t }) {
            val malId = show.opt("mal_id").takeIf { it != null && it != JSONObject.NULL }
            val review = show.optString("review")
            when (d.kind) {
                io.github.patschgoo.anibox.sync.Decision.MATCH -> {
                    show.put("manual", true).put("certain", true)
                    show.put("review", if (d.value.isEmpty()) "nomatch" else if (review == "later") "later" else "needs")
                }
                io.github.patschgoo.anibox.sync.Decision.SURE -> if (malId != null) show.put("certain", true).put("manual", true)
                io.github.patschgoo.anibox.sync.Decision.APPROVE ->
                    if (show.optString("lock") != "locked" && malId != null && (!show.optBoolean("ask") || d.confirmAsk))
                        show.put("certain", true).put("manual", true).put("review", "approved")
                io.github.patschgoo.anibox.sync.Decision.LATER -> when {
                    d.value == "1" && review in setOf("needs", "new", "nomatch", "") -> show.put("review", "later")
                    d.value == "0" && review == "later" -> show.put("review", if (malId == null) "nomatch" else "needs")
                }
                io.github.patschgoo.anibox.sync.Decision.LOCK, io.github.patschgoo.anibox.sync.Decision.LIBRARY -> lockTo(d.value, d.confirmAsk)
                io.github.patschgoo.anibox.sync.Decision.ASK ->
                    if (!(d.value == "0" && show.optBoolean("ask") && !d.confirmAsk)) show.put("ask", d.value == "1")
                io.github.patschgoo.anibox.sync.Decision.TITLE ->
                    if (d.value in io.github.patschgoo.anibox.sync.Decision.TITLE_PICKS && show.optString("lock") != "locked" && (!show.optBoolean("ask") || d.confirmAsk))
                        show.put("titlePick", d.value)
            }
        }
    }

    fun sha1(bytes: ByteArray): String = MessageDigest.getInstance("SHA-1").digest(bytes).joinToString("") { "%02x".format(it) }

    data class Result(val library: JSONObject, val shows: Int, val newShows: Int, val newEpisodes: Int, val matched: Int)

    /**
     * [here]: share ids of the drives plugged into this device (shows on them that weren't found are left out).
     * [shares]: share entries for those drives (added when library.json doesn't list them yet).
     * [poster]: the poster file name in posters/ for a show this device made ("" = none yet).
     */
    fun build(
        previous: JSONObject?,
        scanned: List<ScannedLibrary>,
        matcher: Matcher?,
        titles: Map<String, TitleEntry>,
        info: (String) -> OnlineInfo?,
        poster: (showId: String, picture: String) -> String,
        here: Set<String>,
        shares: List<JSONObject>,
        device: Device,
        now: Double,
        /** Picked libraries that couldn't be read this time (asleep, no permission): their shows stay as they were. */
        keep: Set<String> = emptySet(),
        /** Matches picked by hand on a device for shows found here (show id -> MyAnimeList id, "" = not on it). */
        hand: Map<String, String> = emptyMap(),
        /** 0.60.0 (D8 "Wrong date?"): home videos' dates set by hand on this device (show id -> date), over the names'. */
        dates: Map<String, String> = emptyMap(),
        /**
         * 0.72.0 (gap review G1): every device's decisions (all of each journal, not only what a PC hasn't read), applied
         * to the shows this device builds. Before, a lock, Ask first, Approve or match by hand made for a show only the
         * Shield has lived only as an overlay until a PC "read" it, and was gone after the next run.
         */
        decisions: List<io.github.patschgoo.anibox.sync.Decision> = emptyList(),
    ): Result {
        val prev = previous ?: JSONObject()
        // Final review #21: Japanese script in original titles only when the PC's setting allows it
        val kanaOk = prev.optJSONObject("prefs")?.optBoolean("originalKana") == true
        val prevShows = LinkedHashMap<String, JSONObject>()
        prev.optJSONArray("shows")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { s -> s.optString("id").takeIf { it.isNotEmpty() }?.let { prevShows[it] = s } } }
        val prevKinds = HashMap<String, String>()
        prev.optJSONArray("libraries")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { prevKinds[it.optString("name")] = it.optString("kind") } }

        // 0.72.0: the last match by hand per show from the journals counts like [hand] (a newer one in [hand] wins)
        val handAll = HashMap<String, String>()
        for (d in decisions.sortedBy { it.t }) if (d.kind == io.github.patschgoo.anibox.sync.Decision.MATCH && d.show.isNotEmpty()) handAll[d.show] = d.value
        handAll.putAll(hand)
        val lastTitle = HashMap<String, String>()
        for (d in decisions.sortedBy { it.t }) if (d.kind == io.github.patschgoo.anibox.sync.Decision.TITLE && d.show.isNotEmpty()) lastTitle[d.show] = d.value
        val out = LinkedHashMap<String, JSONObject>()
        var newShows = 0
        var newEpisodes = 0
        var matched = 0
        val kinds = LinkedHashMap<String, String>()
        val everyFolder = HashSet<String>()
        for (lib in scanned) {
            val name = lib.pick.name
            val autoMatches = HashMap<String, Pair<String?, Boolean>>()
            for (s in lib.shows) {
                val m = matcher?.match(s.folder, name, s.counted)?.first
                autoMatches[s.id] = m to (m != null && matcher?.isCertain(s.folder, m) == true)
            }
            val kind = HomeVideo.clean(lib.pick.kind).ifEmpty { null }
                ?: HomeVideo.clean(prevKinds[name]).ifEmpty { null }
                ?: Folders.autoKind(name, lib.shows, autoMatches.values.count { it.first != null })
            kinds[name] = kind
            if (lib.pick.shows == "all") everyFolder += name
            for (s in lib.shows) {
                val old = prevShows[s.id]
                val oldEpisodes = HashMap<String, JSONObject>()
                old?.optJSONArray("episodes")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { oldEpisodes[it.optString("key")] = it } }
                val mine = old == null || old.optString("by") == BY
                // home videos are never matched (never looked up online), not even by an old match by hand
                val (malId, certain) = if (kind == HomeVideo.HOME) null to false
                    else handAll[s.id]?.let { m -> m.takeIf { it.isNotEmpty() && it in titles } to true }
                    ?: if (kind == "anime") autoMatches[s.id] ?: (null to false) else (null to false)
                val entry = malId?.let { titles[it] }
                val online = malId?.let(info)
                val episodes = JSONArray()
                for (e in s.episodes) {
                    val was = oldEpisodes[e.key]
                    if (was == null) newEpisodes++
                    val o = was?.let { JSONObject(it.toString()) } ?: JSONObject()
                        .put("key", e.key).put("file", e.file.replace('\\', '/'))
                        .put("season", e.season ?: JSONObject.NULL).put("number", e.number ?: JSONObject.NULL)
                        .put("label", e.label).put("title", "").put("duration", JSONObject.NULL)
                    o.put("share", lib.shareId)
                    o.put("path", (if (lib.prefix.isEmpty()) "" else lib.prefix + "/") + s.folder + "/" + e.file.replace('\\', '/'))
                    o.remove("local")
                    if (mine && o.optString("title").isEmpty() && (e.season == null || e.season == 1) && e.number != null) {
                        online?.episodeTitles?.get(e.number)?.let { o.put("title", it) }
                    }
                    episodes.put(o)
                }
                val hvDate = if (kind == HomeVideo.HOME) dates[s.id] ?: HomeVideo.showDate(
                    s.folder, s.episodes.map { it.file }, (s.episodes.maxOfOrNull { it.modified } ?: 0L) / 1000.0,
                ) else null
                val show = if (!mine) JSONObject(old.toString()) else {
                    if (old == null) newShows++
                    if (malId != null) matched++
                    // A show's own title language (PC 1.53: the Title toggle) wins over the library's.
                    // 0.72.0: a title decided on a device counts at once (not for a locked show or one that asks first)
                    val pick = lastTitle[s.id]?.takeIf { old?.optString("lock") != "locked" && old?.optBoolean("ask") != true && it in io.github.patschgoo.anibox.sync.Decision.TITLE_PICKS }
                        ?: old?.optString("titlePick").orEmpty()
                    val title = when (pick.ifEmpty { lib.pick.lang }) {
                        "english" -> online?.english
                        "german" -> online?.german
                        else -> null
                    }?.ifEmpty { null } ?: entry?.title?.ifEmpty { null } ?: s.folder
                    val type = entry?.type.orEmpty()
                    JSONObject()
                        .put("id", s.id).put("library", name).put("folder", s.folder)
                        .put("title", title)
                        .put("originalTitle", romajiOriginal(title, entry?.title.orEmpty(), kanaOk))
                        .put("titlePick", pick)
                        .put("englishTitle", online?.english.orEmpty())
                        .put("sortTitle", "")
                        .put("mal_id", malId ?: JSONObject.NULL)
                        .put("anilist_id", online?.anilistId?.ifEmpty { null } ?: JSONObject.NULL)
                        .put("type", type)
                        .put("kind", when (kind) {
                            "anime" -> "anime"; "movies" -> "movie"; HomeVideo.HOME -> HomeVideo.HOME; HomeVideo.DOCS -> HomeVideo.DOCS
                            else -> "series"
                        })
                        .put("atype", when (kind) {
                            "anime" -> type.lowercase()
                            HomeVideo.DOCS -> if (s.episodes.size <= 1) "movie" else "tv"
                            else -> ""
                        })
                        .put("year", entry?.year ?: hvDate?.let { HomeVideo.yearOf(it) } ?: yearIn(s.folder) ?: JSONObject.NULL)
                        .put("date", hvDate.orEmpty())
                        .put("description", online?.description.orEmpty())
                        .put("genres", JSONArray(online?.genres.orEmpty()))
                        .put("studio", online?.studio.orEmpty())
                        .put("poster", poster(s.id, entry?.picture.orEmpty()))
                        .put("episodeLength", entry?.duration?.takeIf { it > 0 } ?: JSONObject.NULL)
                        .put("banner", online?.banner?.takeIf { it.startsWith("https://") }.orEmpty())
                        .put("audio", old?.optJSONArray("audio") ?: JSONArray())
                        .put("subs", old?.optJSONArray("subs") ?: JSONArray())
                        .put("badges", old?.optJSONArray("badges") ?: JSONArray())
                        .put("subWarn", false)
                        .put("tv", JSONObject())
                        // shown only; a show found here is semi-locked once its match is certain, as on the PC
                        .put("lock", if (certain) "semi" else "open")
                        .put("certain", certain)
                        .put("by", BY)
                        .also { applyDecisions(it, decisions, name) }
                }
                show.put("episodes", episodes)
                // openings, endings, trailers, bonus videos found on this drive (0.38.0, Extras.kt): never episodes
                if (s.extras.isNotEmpty()) show.put("extras", JSONArray().also { xs ->
                    for (x in s.extras) xs.put(JSONObject().put("key", x.key).put("kind", x.kind).put("label", x.label)
                        .put("file", x.file.replace('\\', '/')).put("share", lib.shareId)
                        .put("path", (if (lib.prefix.isEmpty()) "" else lib.prefix + "/") + s.folder + "/" + x.file.replace('\\', '/')))
                }) else show.remove("extras")
                out[s.id] = show
            }
        }

        // What isn't on this device's drives (or is on one that isn't plugged in) stays as the PC wrote it.
        val picked = scanned.map { it.pick.name }.toSet()
        for ((id, s) in prevShows) {
            if (id in out) continue
            val onHere = s.optJSONArray("episodes")?.let { a -> (0 until a.length()).any { a.optJSONObject(it)?.optString("share") in here } } ?: false
            // gone from the drive: only when its library was read in this run; a PC show of a library this device
            // didn't pick (or couldn't read) stays exactly as the PC wrote it (review 2026-12-02)
            if (onHere && s.optString("library") in picked) continue
            // 0.64.4: only this device's own shows of a library it no longer picks go. A show another linked device built
            // from its own drives ("by": "home" too, but none of its episodes on a drive here) stays: before, a phone with
            // one empty library of its own dropped all of the Shield's shows from its copy
            if (onHere && s.optString("by") == BY && s.optString("library") !in picked && s.optString("library") !in keep) continue
            out[id] = s
        }

        val libraries = JSONArray()
        val seen = HashSet<String>()
        prev.optJSONArray("libraries")?.let { a ->
            for (i in 0 until a.length()) {
                val l = a.optJSONObject(i) ?: continue
                val n = l.optString("name")
                if (n.isEmpty() || !seen.add(n)) continue
                if (n in kinds) libraries.put(libraryEntry(n, kinds.getValue(n), n in everyFolder))
                else if (out.values.any { it.optString("library") == n }) libraries.put(l)
            }
        }
        for ((n, k) in kinds) if (seen.add(n)) libraries.put(libraryEntry(n, k, n in everyFolder))

        val shareList = JSONArray()
        val shareIds = HashSet<String>()
        prev.optJSONArray("shares")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { if (shareIds.add(it.optString("id"))) shareList.put(it) } }
        for (s in shares) {
            val id = s.optString("id")
            if (shareIds.add(id)) shareList.put(s)
            else for (i in 0 until shareList.length()) {
                // the address this device has now is the freshest one
                val e = shareList.getJSONObject(i)
                if (e.optString("id") == id) {
                    if (s.optString("address").isNotEmpty()) e.put("address", s.optString("address"))
                    if (s.optString("tailscale").isNotEmpty()) e.put("tailscale", s.optString("tailscale"))
                }
            }
        }

        val lib = JSONObject()
        // DATA-008: format 2 once a show is marked "only" (set after the shows, below)
        lib.put("format", 1)
        lib.put("app", device.app)
        lib.put("version", device.version)
        lib.put("generated", now)
        lib.put("pc", prev.optString("pc").ifEmpty { device.name })
        lib.put("home", JSONObject().put("device", device.name).put("version", device.version).put("built", now))
        lib.put("libraries", libraries)
        lib.put("shares", shareList)
        prev.optJSONObject("prefs")?.let { lib.put("prefs", it) }
        prev.optJSONArray("profiles")?.let { lib.put("profiles", it) }
        if (prev.has("profilesLeftOut")) lib.put("profilesLeftOut", prev.optInt("profilesLeftOut"))
        prev.optJSONArray("pinProfiles")?.let { lib.put("pinProfiles", it) }
        prev.optJSONObject("decisionsRead")?.let { lib.put("decisionsRead", it) }
        prev.optJSONObject("lists")?.let { lib.put("lists", it) }
        if (prev.optBoolean("episodeLocks")) lib.put("episodeLocks", true)
        prev.optJSONArray("collections")?.let { lib.put("collections", it) }
        prev.optJSONArray("channels")?.let { lib.put("channels", it) }
        // channel clips and chapter marks (PC 1.48) and Where to watch (PC 1.49.1): kept as the PC wrote them
        prev.optJSONArray("clips")?.let { lib.put("clips", it) }
        prev.optJSONObject("chapters")?.let { lib.put("chapters", it) }
        prev.optJSONObject("watch")?.let { lib.put("watch", it) }
        // 0.72.0 (gap review G2): the devices that give out their own files (the PC's entry lives only here): kept, so
        // the PC's episodes still play from it after a run on this device
        prev.optJSONArray("hosts")?.let { lib.put("hosts", it) }
        if (prev.has("leftOut")) lib.put("leftOut", prev.optInt("leftOut"))
        lib.put("shows", JSONArray(out.values.sortedBy { it.optString("id").lowercase() }))
        lib.put("format", io.github.patschgoo.anibox.sync.LibraryParser.formatFor(out.values))
        return Result(lib, out.size, newShows, newEpisodes, matched)
    }

    /** The second title (PC 1.53): MyAnimeList's title, no kana or kanji unless [kanaOk] (the PC's setting
     *  `original_title_kana`, sent as prefs.originalKana), and nothing when it's the same as the title. Like
     *  nfo.original_title on the PC. */
    fun romajiOriginal(title: String, romaji: String, kanaOk: Boolean = false): String {
        val r = romaji.trim()
        if (r.isEmpty() || (!kanaOk && hasJapaneseScript(r)) || r.equals(title.trim(), ignoreCase = true)) return ""
        return r
    }

    private val japaneseScript = Regex("[\\u3040-\\u30ff\\u3400-\\u4dbf\\u4e00-\\u9fff\\uf900-\\ufaff\\uff66-\\uff9f]")

    fun hasJapaneseScript(text: String): Boolean = japaneseScript.containsMatchIn(text)

    private fun yearIn(folder: String): Int? = Regex("\\((19\\d\\d|20\\d\\d)\\)").find(folder)?.groupValues?.get(1)?.toInt()
}

/** One entry of library.json's "libraries": "shows": "all" only when every video folder is its own show (as the PC writes it). */
internal fun libraryEntry(name: String, kind: String, everyFolder: Boolean): JSONObject =
    JSONObject().put("name", name).put("kind", kind).apply { if (everyFolder) put("shows", "all") }
