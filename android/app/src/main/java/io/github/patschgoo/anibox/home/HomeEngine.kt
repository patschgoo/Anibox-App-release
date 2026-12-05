package io.github.patschgoo.anibox.home

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.max

/**
 * "This device keeps the library" (Shield as home base, step 1): reads the picked library folders on the drives
 * plugged into this device, recognises the shows with the PC's rules, asks the public sites for what's missing and
 * writes library.json and posters into the AniBox Sync folder, where phones (and this app) read it.
 *
 * Writes only inside the sync folder (library.json, posters/sh-*.jpg) and the app's own storage ([dir]);
 * never next to the videos. Pure Kotlin (java.io + HTTP), so the whole run is tested on the JVM.
 */
class HomeEngine(
    private val dir: File,
    private val http: Http = Http.Real,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** The few web calls, replaceable in tests. */
    interface Http {
        fun get(url: String, accept: String = "application/json"): String
        fun post(url: String, body: String): String
        fun bytes(url: String, limit: Int): ByteArray?
        fun download(url: String, to: File)
        /** The same with bytes so far and the whole size (0 when the server doesn't say), for the percent (0.57.0). */
        fun download(url: String, to: File, progress: (Long, Long) -> Unit) = download(url, to)

        object Real : Http {
            override fun get(url: String, accept: String) = Online.get(url, accept)
            override fun post(url: String, body: String) = Online.post(url, body)
            override fun bytes(url: String, limit: Int): ByteArray? {
                val c = URL(url).openConnection() as HttpURLConnection
                c.connectTimeout = 10_000
                c.readTimeout = 20_000
                c.setRequestProperty("User-Agent", Online.AGENT)
                return try {
                    if (c.responseCode != 200) return null
                    c.inputStream.use { it.readBytes() }.takeIf { it.size in 1..limit }
                } catch (_: IOException) {
                    null
                } finally {
                    c.disconnect()
                }
            }
            override fun download(url: String, to: File) = download(url, to) { _, _ -> }
            override fun download(url: String, to: File, progress: (Long, Long) -> Unit) {
                val c = URL(url).openConnection() as HttpURLConnection
                c.connectTimeout = 15_000
                c.readTimeout = 60_000
                c.instanceFollowRedirects = true
                c.setRequestProperty("User-Agent", Online.AGENT)
                try {
                    if (c.responseCode != 200) throw IOException("The anime list download answered ${c.responseCode}.")
                    val expected = c.contentLengthLong
                    c.inputStream.use { input ->
                        to.outputStream().use { out ->
                            val buf = ByteArray(256 * 1024)
                            var got = 0L
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                got += n
                                progress(got, max(0L, expected))
                            }
                        }
                    }
                    if (expected > 0 && to.length() != expected) throw IOException("The anime list download stopped early.")
                } finally {
                    c.disconnect()
                }
            }
        }
    }

    /** [phase] is one of the PHASE_ keys (the app shows it in the device's language); [name] = the library being read. */
    data class Progress(
        val phase: String, val done: Int = 0, val total: Int = 0, val name: String = "",
        /** 0.57.0: the whole run's percent (null while unknown), time left in seconds, step n of m. */
        val percent: Int? = null, val left: Int? = null, val about: Boolean = false, val step: Int = 0, val steps: Int = 0,
    ) {
        fun with(s: LoadProgress.Snapshot) = copy(percent = s.percent, left = s.left, about = s.about, step = s.step, steps = s.steps)
    }

    data class Outcome(
        val shows: Int,
        val newShows: Int,
        val newEpisodes: Int,
        val matched: Int,
        /** Picked libraries that couldn't be read (their shows were kept as they were). */
        val unread: List<String>,
        val written: Boolean,
        val notes: List<String>,
        /** 0.60.1: video files seen in the libraries that could be read (0 = nothing to show, say so). */
        val files: Int = 0,
    )

    /** A drive plugged in here: [root] its folder (/storage/1A2B-3C4D), [share] its entry in library.json. */
    data class Drive(val root: File, val share: JSONObject)

    val titlesFile get() = File(dir, "titles.tsv")
    private val infoFile get() = File(dir, "info.json")
    private val germanFile get() = File(dir, "german.json")
    private val postersFile get() = File(dir, "posters.json")
    private val episodesDir get() = File(dir, "episodes")

    // -- the anime lists ------------------------------------------------------------------------------------

    /** The saved anime lists; downloaded again when older than a week (an old copy is used when that fails). */
    fun listsFresh(): Boolean = titlesFile.let { it.isFile && clock() - it.lastModified() < Titles.MAX_AGE_MS }

    fun titles(force: Boolean, progress: (Progress) -> Unit): Map<String, TitleEntry> {
        val f = titlesFile
        if (listsFresh() && !force) {
            progress(Progress(PHASE_LISTS))
            return Titles.read(f)
        }
        progress(Progress(PHASE_DOWNLOAD))
        dir.mkdirs()
        val raw = File(dir, "anime-lists.download")
        try {
            var lastMb = -1L
            http.download(Titles.URL, raw) { got, size ->
                val mb = got shr 20
                if (mb != lastMb && size > 0) { lastMb = mb; progress(Progress(PHASE_DOWNLOAD, mb.toInt(), (size shr 20).toInt().coerceAtLeast(1))) }
            }
            progress(Progress(PHASE_LISTS))
            val entries = raw.inputStream().buffered(256 * 1024).use { Titles.reduce(it) }
            Titles.write(entries, f)
            return entries
        } catch (e: IOException) {
            if (f.isFile) return Titles.read(f) // last week's lists are good enough
            throw e
        } finally {
            raw.delete()
        }
    }

    // -- reading the drives ---------------------------------------------------------------------------------

    /**
     * Every video below [root] as its path parts below it (hidden, system and sample folders left out), or null when
     * [root] or any folder below it couldn't be listed: a walk with a hole in it would drop that folder's shows, so
     * the library counts as unread and keeps its shows (review 2026-12-02).
     */
    fun walk(root: File, limit: Int = 200_000, found: (Int) -> Unit = {}): List<Folders.Found>? {
        if (!root.isDirectory || !root.canRead()) return null
        val out = ArrayList<Folders.Found>()
        val stack = ArrayDeque<Pair<File, List<String>>>()
        stack.addLast(root to emptyList())
        var listed = 0
        while (stack.isNotEmpty()) {
            val (d, rel) = stack.removeLast()
            val items = d.listFiles() ?: return null
            listed++
            for (f in items) {
                val name = f.name
                if (f.isDirectory) {
                    if (name.startsWith(".") || Folders.isSystem(name) || name.trim().lowercase() in Extras.SAMPLE_FOLDERS) continue // extras folders are read (0.38.0)
                    stack.addLast(f to rel + name)
                } else if (Folders.isVideo(name)) {
                    out += Folders.Found(rel + name, f.lastModified())
                    if (out.size % 100 == 0) found(out.size)
                    if (out.size >= limit) return out
                }
            }
        }
        return out
    }

    /** The folder that holds the libraries on a drive: into a lone folder (NVIDIA_SHIELD) while there's nothing else, like the PC. */
    fun base(root: File): File {
        var cur = root
        repeat(3) {
            val items = cur.listFiles() ?: return cur
            if (items.any { it.isFile && Folders.isVideo(it.name) }) return cur
            val real = items.filter { it.isDirectory && it.name.lowercase() !in Folders.SKIP_WHEN_DESCENDING && !Folders.isSystem(it.name) }
            if (real.size != 1) return cur
            cur = real[0]
        }
        return cur
    }

    /** Folders that could be libraries on these drives (inside each drive's [base]). */
    fun candidates(roots: List<File>): List<File> = roots.flatMap { r ->
        // 0.60.1: "Android" (apps' own data on a card or drive) is never a library
        base(r).listFiles()?.filter { it.isDirectory && !Folders.isSystem(it.name) && !it.name.startsWith(".") && !it.name.equals("android", ignoreCase = true) }
            ?.sortedBy { it.name.lowercase() }.orEmpty()
    }

    // -- the run --------------------------------------------------------------------------------------------

    /**
     * One whole run: lists, drives, online info, posters, library.json. [sync] is the AniBox Sync folder (on one of
     * [drives]). Returns what happened; throws only when nothing could be done (no lists, sync folder missing).
     */
    fun run(
        picks: List<LibraryPick>,
        drives: List<Drive>,
        sync: File,
        device: Builder.Device,
        forceLists: Boolean = false,
        online: Boolean = true,
        hand: Map<String, String> = emptyMap(),
        /** 0.60.0 (D8): home videos' dates set by hand (show id -> date). */
        dates: Map<String, String> = emptyMap(),
        progress: (Progress) -> Unit = {},
    ): Outcome {
        if (!sync.isDirectory) throw IOException("The AniBox Sync folder isn't there (${sync.name}).")
        val notes = ArrayList<String>()
        // 0.57.0: one percent and time left over the whole run; weights from what the last run took
        val timingFile = File(dir, TIMING_FILE)
        val timing = LoadProgress.load(timingFile)
        val keys = (if (forceLists || !listsFresh()) listOf(PHASE_DOWNLOAD) else emptyList()) +
            listOf(PHASE_LISTS, PHASE_READ) + (if (online) listOf(PHASE_ANILIST, PHASE_KITSU, PHASE_POSTERS) else emptyList()) + PHASE_WRITE
        val load = LoadProgress(keys.map { it to (STEP_DEFAULTS[it] ?: 2.0) }, timing.steps, clock)
        val outer = progress
        val progress: (Progress) -> Unit = { p ->
            load.start(p.phase)
            if (p.phase != PHASE_READ) load.update(p.done.toDouble(), p.total.toDouble())
            outer(p.with(load.snapshot()))
        }
        var filesSeen = 0
        val expectedFiles = timing.files.toDouble()
        val titles = titles(forceLists, progress)
        val matcher = Matcher(titles)
        val previous = File(sync, "library.json").takeIf { it.isFile }?.let {
            try { JSONObject(it.readText().removePrefix("\uFEFF")) } catch (_: JSONException) { null }
        }
        if (previous != null && previous.optInt("format", 1) > 1) throw IOException("library.json is from a newer AniBox; update this app first.")

        val scanned = ArrayList<ScannedLibrary>()
        val unread = ArrayList<String>()
        val prevCount = HashMap<String, Int>()
        previous?.optJSONArray("shows")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.optString("library")?.let { prevCount[it] = (prevCount[it] ?: 0) + 1 } }
        picks.forEachIndexed { i, p ->
            load.start(PHASE_READ)
            load.update(filesSeen.toDouble(), expectedFiles, about = true)
            progress(Progress(PHASE_READ, i, picks.size, p.name))
            val folder = File(p.path)
            val drive = drives.firstOrNull { folder.canonicalPath.startsWith(it.root.canonicalPath + File.separator) }
            val base = filesSeen
            val files = if (drive == null) null else walk(folder) { n ->
                load.update((base + n).toDouble(), expectedFiles, about = true)
                outer(Progress(PHASE_READ, i, picks.size, p.name).with(load.snapshot()))
            }
            if (files != null) filesSeen += files.size
            if (drive == null || files == null || (files.isEmpty() && (prevCount[p.name] ?: 0) > 0)) {
                // asleep, unplugged or not readable: never take that for "everything is gone"
                unread += p.name
                return@forEachIndexed
            }
            val prefix = folder.canonicalFile.relativeTo(drive.root.canonicalFile).invariantSeparatorsPath
            scanned += ScannedLibrary(p, drive.share.optString("id"), prefix, Folders.shows(p.name, files, p.shows))
        }
        val here = drives.map { it.share.optString("id") }.toSet()
        val info = loadInfo()
        val german = if (picks.any { it.lang == "german" }) germanTitles(online, notes) else emptyMap()
        val posters = loadPosters()
        fun infoOf(mal: String): OnlineInfo? {
            val i = info[mal]
            val g = german[mal].orEmpty()
            val eps = episodeTitles(mal)
            return when {
                i == null && g.isEmpty() && eps.isEmpty() -> null
                else -> (i ?: OnlineInfo()).copy(german = g, episodeTitles = eps)
            }
        }
        val now = clock() / 1000.0
        fun build(posterOf: (String, String) -> String) = Builder.build(
            previous, scanned, matcher, titles, ::infoOf, posterOf, here, drives.map { it.share }, device, now, keep = unread.toSet(), hand = hand,
            dates = dates,
        )

        // first pass: which shows are this device's own, and what they still need from the sites
        val first = build { id, _ -> posters[id]?.optString("name").orEmpty() }
        val mine = first.library.optJSONArray("shows")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()
            .filter { it.optString("by") == Builder.BY }
        val malIds = mine.mapNotNull { it.optString("mal_id").takeIf { m -> m.isNotEmpty() && m != "null" } }.distinct()
        if (online) {
            val need = malIds.filter { m -> info[m] == null || clock() - (infoTimes[m] ?: 0L) > INFO_MAX_AGE_MS }
            if (need.isNotEmpty()) fetchAniList(need, info, progress, notes)
            fetchEpisodes(malIds, progress, notes)
            fetchPosters(mine, titles, File(sync, "posters"), posters, progress, notes)
            saveInfo(info)
        }
        val second = build { id, _ -> posters[id]?.optString("name")?.takeIf { File(File(sync, "posters"), it).isFile }.orEmpty() }
        prunePosters(File(sync, "posters"), second.library)

        progress(Progress(PHASE_WRITE))
        val written = writeLibrary(sync, second.library)
        LoadProgress.save(timingFile, LoadProgress.Timings(LoadProgress.merge(timing.steps, load.finish()), filesSeen))
        return Outcome(second.shows, second.newShows, second.newEpisodes, second.matched, unread, written, notes, filesSeen)
    }

    /** library.json, only when something besides the time changed; atomic (temp file, then rename). */
    fun writeLibrary(sync: File, lib: JSONObject): Boolean {
        val target = File(sync, "library.json")
        val text = lib.toString(1) + "\n"
        val old = target.takeIf { it.isFile }?.let { try { JSONObject(it.readText()) } catch (_: Exception) { null } }
        if (old != null && same(old, lib)) return false
        val tmp = File(sync, ".library.json.anibox-${clock()}.tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(target)) {
            val aside = File(sync, "library.json.anibox-old")
            aside.delete()
            if (target.exists() && !target.renameTo(aside)) { tmp.delete(); throw IOException("Couldn't replace library.json on this drive.") }
            if (!tmp.renameTo(target)) {
                if (!target.exists()) aside.renameTo(target)
                tmp.delete()
                throw IOException("Couldn't replace library.json on this drive.")
            }
            aside.delete()
        }
        return true
    }

    private fun same(a: JSONObject, b: JSONObject): Boolean {
        fun strip(o: JSONObject) = JSONObject(o.toString()).apply { remove("generated"); optJSONObject("home")?.remove("built") }
        return equal(strip(a), strip(b))
    }

    /** Android's org.json has no similar(): compares two JSON values whatever the key order. */
    private fun equal(x: Any?, y: Any?): Boolean = when {
        x is JSONObject && y is JSONObject -> x.length() == y.length() && x.keys().asSequence().all { y.has(it) && equal(x.opt(it), y.opt(it)) }
        x is org.json.JSONArray && y is org.json.JSONArray -> x.length() == y.length() && (0 until x.length()).all { equal(x.opt(it), y.opt(it)) }
        x is Number && y is Number -> x.toDouble() == y.toDouble()
        else -> x == y
    }

    // -- AniList ----------------------------------------------------------------------------------------------

    private val infoTimes = HashMap<String, Long>()

    private fun loadInfo(): HashMap<String, OnlineInfo> {
        val out = HashMap<String, OnlineInfo>()
        val o = readJson(infoFile) ?: return out
        for (k in o.keys()) {
            val e = o.optJSONObject(k) ?: continue
            infoTimes[k] = e.optLong("at")
            out[k] = OnlineInfo(
                anilistId = e.optString("al"), description = e.optString("d"),
                genres = e.optJSONArray("g")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty(),
                studio = e.optString("s"), english = e.optString("en"), native = e.optString("ja"), banner = e.optString("b"),
            )
        }
        return out
    }

    private fun saveInfo(info: Map<String, OnlineInfo>) {
        val o = JSONObject()
        for ((k, v) in info) {
            o.put(k, JSONObject().put("at", infoTimes[k] ?: clock()).put("al", v.anilistId).put("d", v.description)
                .put("g", JSONArray(v.genres)).put("s", v.studio).put("en", v.english).put("ja", v.native).put("b", v.banner))
        }
        writeJson(infoFile, o)
    }

    private fun fetchAniList(ids: List<String>, info: HashMap<String, OnlineInfo>, progress: (Progress) -> Unit, notes: MutableList<String>) {
        val chunks = ids.chunked(Online.BATCH)
        for ((i, chunk) in chunks.withIndex()) {
            progress(Progress(PHASE_ANILIST, i * Online.BATCH, ids.size))
            try {
                var page = 1
                val got = HashMap<String, OnlineInfo>()
                while (page <= 3) {
                    val (found, more) = Online.parseAniList(http.post(Online.ANILIST, Online.anilistBody(chunk, page)))
                    got.putAll(found)
                    if (!more) break
                    page++
                }
                val t = clock()
                for (m in chunk) {
                    info[m] = got[m] ?: info[m] ?: OnlineInfo() // asked: an entry AniList doesn't have isn't asked again for a month
                    infoTimes[m] = t
                }
            } catch (e: Online.Busy) {
                notes += "AniList asked to wait; the rest of the show info comes with the next scan."
                return
            } catch (e: IOException) {
                notes += "AniList couldn't be reached (${e.message}); the show info comes with the next scan."
                return
            } catch (e: JSONException) {
                notes += "AniList's answer couldn't be read; the show info comes with the next scan."
                return
            }
            if (i < chunks.size - 1) Thread.sleep(PAUSE_MS)
        }
    }

    // -- German titles (Wikidata) --------------------------------------------------------------------------

    private fun germanTitles(online: Boolean, notes: MutableList<String>): Map<String, String> {
        val o = readJson(germanFile)
        val fresh = o != null && clock() - o.optLong("at") < INFO_MAX_AGE_MS
        if (!fresh && online) {
            try {
                val got = Online.parseWikidata(http.get(Online.wikidataUrl(), "application/sparql-results+json"))
                if (got.isNotEmpty()) {
                    writeJson(germanFile, JSONObject().put("at", clock()).put("de", JSONObject(got as Map<*, *>)))
                    return got
                }
            } catch (e: IOException) {
                notes += "German titles couldn't be loaded from Wikidata right now."
            } catch (e: JSONException) {
                notes += "German titles couldn't be loaded from Wikidata right now."
            }
        }
        val de = o?.optJSONObject("de") ?: return emptyMap()
        return de.keys().asSequence().associateWith { de.optString(it) }
    }

    // -- episode titles (Kitsu) ------------------------------------------------------------------------------

    fun episodeTitles(mal: String): Map<Int, String> {
        val o = readJson(File(episodesDir, "$mal.json")) ?: return emptyMap()
        val t = o.optJSONObject("t") ?: return emptyMap()
        return t.keys().asSequence().mapNotNull { k -> k.toIntOrNull()?.let { it to t.optString(k) } }.toMap()
    }

    private fun fetchEpisodes(ids: List<String>, progress: (Progress) -> Unit, notes: MutableList<String>) {
        var budget = EPISODE_REQUESTS
        val todo = ids.filter { m ->
            val f = File(episodesDir, "$m.json")
            !f.isFile || clock() - f.lastModified() > INFO_MAX_AGE_MS
        }
        for ((i, mal) in todo.withIndex()) {
            if (budget <= 0) {
                notes += "Episode titles for ${todo.size - i} more shows come with the next scans."
                return
            }
            progress(Progress(PHASE_KITSU, i, todo.size))
            try {
                budget--
                val kitsu = Online.parseKitsuMapping(http.get(Online.kitsuMappingUrl(mal), "application/vnd.api+json"))
                val titles = HashMap<Int, String>()
                if (kitsu != null) {
                    var offset = 0
                    while (budget > 0 && offset < 3000) {
                        budget--
                        val (found, more) = Online.parseKitsuEpisodes(http.get(Online.kitsuEpisodesUrl(kitsu, offset), "application/vnd.api+json"))
                        titles.putAll(found)
                        if (!more) break
                        offset += Online.KITSU_PAGE
                        Thread.sleep(KITSU_PAUSE_MS)
                    }
                }
                episodesDir.mkdirs()
                writeJson(File(episodesDir, "$mal.json"), JSONObject().put("kitsu", kitsu ?: "").put("t", JSONObject(titles.mapKeys { it.key.toString() } as Map<*, *>)))
            } catch (e: Online.Busy) {
                notes += "Kitsu asked to wait; more episode titles come with the next scan."
                return
            } catch (e: IOException) {
                notes += "Kitsu couldn't be reached; episode titles come with the next scan."
                return
            } catch (e: JSONException) {
                continue
            }
            Thread.sleep(KITSU_PAUSE_MS)
        }
    }

    // -- posters ----------------------------------------------------------------------------------------------

    private fun loadPosters(): HashMap<String, JSONObject> {
        val o = readJson(postersFile) ?: return HashMap()
        return HashMap(o.keys().asSequence().mapNotNull { k -> o.optJSONObject(k)?.let { k to it } }.toMap())
    }

    /** posters/sh-<show>-<content>.jpg for this device's shows, from MyAnimeList's picture link in the anime lists. */
    private fun fetchPosters(mine: List<JSONObject>, titles: Map<String, TitleEntry>, pdir: File, posters: HashMap<String, JSONObject>, progress: (Progress) -> Unit, notes: MutableList<String>) {
        val todo = mine.mapNotNull { s ->
            val id = s.optString("id")
            val url = titles[s.optString("mal_id")]?.picture?.takeIf { it.startsWith("https://") } ?: return@mapNotNull null
            val have = posters[id]
            if (have != null && have.optString("url") == url && File(pdir, have.optString("name")).isFile) null else id to url
        }
        if (todo.isEmpty()) return
        pdir.mkdirs()
        val pool = Executors.newFixedThreadPool(3)
        var done = 0
        var failed = 0
        val lock = Any()
        for ((id, url) in todo) pool.execute {
            val data = http.bytes(url, 15_000_000)
            synchronized(lock) {
                done++
                if (done % 10 == 0) progress(Progress(PHASE_POSTERS, done, todo.size))
                if (data == null) { failed++; return@execute }
                val ext = url.substringAfterLast('.', "jpg").substringBefore('?').lowercase().takeIf { it in setOf("jpg", "jpeg", "png", "webp") } ?: "jpg"
                val name = "sh-" + Builder.sha1(id).take(12) + "-" + Builder.sha1(data).take(8) + "." + ext
                try {
                    File(pdir, name).writeBytes(data)
                    posters[id] = JSONObject().put("name", name).put("url", url)
                } catch (_: IOException) {
                    failed++
                }
            }
        }
        pool.shutdown()
        pool.awaitTermination(30, TimeUnit.MINUTES)
        writeJson(postersFile, JSONObject(posters as Map<*, *>))
        if (failed > 0) notes += "$failed posters couldn't be loaded; they're tried again with the next scan."
    }

    /** Only this device's own posters (sh-…) that no show uses any more; the PC's are never touched. */
    private fun prunePosters(pdir: File, lib: JSONObject) {
        val used = HashSet<String>()
        lib.optJSONArray("shows")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.optString("poster")?.let { used += it } }
        pdir.listFiles()?.forEach { f -> if (f.isFile && f.name.startsWith("sh-") && f.name !in used) f.delete() }
    }

    // -- small files ------------------------------------------------------------------------------------------

    private fun readJson(f: File): JSONObject? = try { f.takeIf { it.isFile }?.readText()?.let { JSONObject(it) } } catch (_: Exception) { null }

    private fun writeJson(f: File, o: JSONObject) {
        f.parentFile?.mkdirs()
        val tmp = File(f.path + ".tmp")
        tmp.writeText(o.toString())
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }

    companion object {
        /**
         * 0.60.1 (user's Shield test: 13 libraries, 0 shows, no error): true when at least one video file can be seen
         * below [roots]. Without "All files access" Android 11+ lists an app the folders on a drive but none of the
         * files in them, so a scan would read every library as empty. Looks through at most [maxDirs] folders.
         */
        fun anyVideo(roots: List<File>, maxDirs: Int = 3000): Boolean {
            val stack = ArrayDeque<File>()
            roots.forEach { stack.addLast(it) }
            var listed = 0
            while (stack.isNotEmpty() && listed < maxDirs) {
                val items = stack.removeFirst().listFiles() ?: continue
                listed++
                for (f in items) {
                    if (f.isDirectory) {
                        if (!f.name.startsWith(".") && !Folders.isSystem(f.name)) stack.addLast(f)
                    } else if (Folders.isVideo(f.name)) return true
                }
            }
            return false
        }

        const val TIMING_FILE = "load-timing.json"
        /** Seconds per step before a first run has told how long they take (LoadProgress). */
        val STEP_DEFAULTS = mapOf("download" to 25.0, "lists" to 6.0, "read" to 20.0, "anilist" to 8.0, "kitsu" to 30.0, "posters" to 15.0, "write" to 2.0)
        const val PHASE_DOWNLOAD = "download"
        const val PHASE_LISTS = "lists"
        const val PHASE_READ = "read"
        const val PHASE_WRITE = "write"
        const val PHASE_ANILIST = "anilist"
        const val PHASE_KITSU = "kitsu"
        const val PHASE_POSTERS = "posters"
        const val INFO_MAX_AGE_MS = 30L * 24 * 3600 * 1000
        const val PAUSE_MS = 1500L
        const val KITSU_PAUSE_MS = 400L
        /** Kitsu questions per scan: the rest of the episode titles follow with later scans. */
        const val EPISODE_REQUESTS = 120
    }
}
