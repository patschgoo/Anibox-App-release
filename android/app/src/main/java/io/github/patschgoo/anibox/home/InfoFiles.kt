package io.github.patschgoo.anibox.home

import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/*
 * Kodi-style info files (.nfo) next to the videos on this device's own drives, the same files AniBox on the PC
 * writes (app/anibox/nfo.py), for Plex's "Plex NFO Series"/"Plex NFO Movie" agents. The same safety rules:
 *
 * - plan() only reads; nothing is written before write() gets that plan (after you saw the preview);
 * - only tvshow.nfo in a show folder, <video>.nfo next to a video and poster.jpg in a show folder without any
 *   poster picture; no folder is made, nothing renamed, moved or deleted;
 * - every .nfo carries AniBox's marker and a checksum line: a file without the marker is yours and is never
 *   touched, a file whose checksum doesn't fit any more was edited by you and is left alone too;
 * - each file is checked again right before it is written, written through a temporary file in the same
 *   folder, and logged with its checksum (and the old AniBox content for an update) so undo() can take it back,
 *   only while it's still exactly what AniBox wrote.
 *
 * Pure Kotlin + org.json: tested on the JVM.
 */
object Nfo {
    const val MARKER = "<!-- written by AniBox -->"
    const val DECL = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
    const val TVSHOW = "tvshow.nfo"
    const val POSTER = "poster.jpg"
    /** First line of every file this device writes: AniBox on the PC may replace such a file with its fuller one,
     *  and this device never replaces a file the PC wrote (the PC's has more in it: ratings, other IDs). */
    const val DEVICE_LINE = "<!-- made by AniBox for Android -->"
    const val MAX_NFO = 2 * 1024 * 1024
    const val MAX_POSTER = 20 * 1024 * 1024
    val POSTER_NAMES = setOf("poster", "folder", "show", "cover", "default")
    val IMAGE_EXT = setOf("jpg", "jpeg", "png", "tbn", "webp", "gif")
    private val checkLine = Regex("^<!-- AniBox checksum ([0-9a-f]{16})[^\\n]*-->\\n", RegexOption.MULTILINE)
    private val badXml = Regex("[^\\t\\n\\r\\u0020-\\uD7FF\\uE000-\\uFFFD\\x{10000}-\\x{10FFFF}]")

    fun sha256(b: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    /** Text safe for XML 1.0, line breaks as \n, trimmed (nfo.py `_text`). */
    fun text(s: String?): String = (s ?: "").replace("\r\n", "\n").replace("\r", "\n").replace(badXml, "").trim()

    /** Declaration, marker, checksum line, then the XML; the checksum covers everything else (nfo.py `_finish`). */
    fun finish(body: String): String {
        val head = "$DECL\n$MARKER\n"
        val tail = body.trimEnd('\n') + "\n"
        val check = sha256((head + tail).toByteArray(Charsets.UTF_8)).take(16)
        return "$head<!-- AniBox checksum $check: once you edit this file, AniBox leaves it alone -->\n$tail"
    }

    /** "foreign" (no marker: yours), "edited" (AniBox's, changed since) or "ours". */
    fun state(data: ByteArray): String {
        val s = String(data, Charsets.UTF_8)
        if (!s.contains(MARKER)) return "foreign"
        val m = checkLine.find(s) ?: return "edited"
        val rest = s.substring(0, m.range.first) + s.substring(m.range.last + 1)
        return if (sha256(rest.toByteArray(Charsets.UTF_8)).take(16) == m.groupValues[1]) "ours" else "edited"
    }

    /** A small XML tree written the way Python's ElementTree (indent 2 spaces) does, so both apps agree byte for byte. */
    class El(val tag: String, val text: String? = null, val attrs: List<Pair<String, String>> = emptyList()) {
        val children = ArrayList<El>()
        fun add(tag: String, text: String? = null, vararg attrs: Pair<String, String>): El = El(tag, text, attrs.toList()).also { children += it }

        fun write(sb: StringBuilder, depth: Int) {
            sb.append('<').append(tag)
            for ((k, v) in attrs) sb.append(' ').append(k).append("=\"").append(escAttr(v)).append('"')
            // ElementTree writes an element without text *or with empty text* and no children as "<tag />" (shared nfo.json)
            if (text.isNullOrEmpty() && children.isEmpty()) { sb.append(" />"); return }
            sb.append('>')
            if (children.isEmpty()) sb.append(escText(text ?: ""))
            else {
                for (c in children) { sb.append('\n').append("  ".repeat(depth + 1)); c.write(sb, depth + 1) }
                sb.append('\n').append("  ".repeat(depth))
            }
            sb.append("</").append(tag).append('>')
        }

        fun xml(): String = finish(StringBuilder(DEVICE_LINE).append('\n').also { write(it, 0) }.toString())
    }

    private fun escText(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    private fun escAttr(s: String) = escText(s).replace("\"", "&quot;").replace("\r", "&#13;").replace("\n", "&#10;").replace("\t", "&#09;")

    /** "Oshi no Ko" in quotes sorts by its first word (nfo.py `_sort_title`). */
    fun sortTitle(title: String): String {
        val stripped = title.replace(Regex("^[\\W_]+"), "")
        if (stripped == title) return title
        return stripped.replace(Regex("[\\W_]+$"), "").ifEmpty { title }
    }
}

/** What goes into the files for one show (from library.json). */
data class NfoShow(
    val id: String,
    val title: String,
    val originalTitle: String = "",
    val sortTitle: String = "",
    val plot: String = "",
    val picture: String = "",
    val malId: String? = null,
    val anilistId: String? = null,
    val genres: List<String> = emptyList(),
    val year: Int? = null,
    val studio: String = "",
    /** MyAnimeList's type (TV, MOVIE, OVA …) and episode count, when known. */
    val type: String = "",
    val malEpisodes: Int? = null,
    /** A film in a Plex movie library: "<video>.nfo" as <movie>, no tvshow.nfo. */
    val movie: Boolean = false,
)

/** One episode: [video] the file on this device; [file] its path inside the show folder ("Season 01/x.mkv"). */
data class NfoEpisode(
    val video: File,
    val file: String,
    val season: Int? = null,
    val number: Double? = null,
    val title: String = "",
    val plot: String = "",
    val image: String = "",
    /** Locked by hand on the PC: nothing at all is written for it. */
    val locked: Boolean = false,
)

/**
 * The lock rule for one show (the PC's `_is_nfo_rule`, decided by the caller): [allowed] = anything may be written;
 * [mayUpdate] = AniBox's own existing files may be updated; [reason] when not allowed. [ask]: the show asks first,
 * [confirmed]: you said yes to it for this write.
 */
data class NfoRule(val allowed: Boolean, val mayUpdate: Boolean, val reason: String = "", val ask: Boolean = false, val confirmed: Boolean = false)

data class NfoTarget(val show: NfoShow, val episodes: List<NfoEpisode>, val rule: NfoRule, val poster: (() -> ByteArray?)? = null)

object InfoFiles {
    const val NEW = "new"
    const val UPDATE = "update"
    const val SAME = "same"
    const val FOREIGN = "skip-foreign"
    const val EDITED = "skip-edited"
    const val LOCKED = "skip-locked"
    const val KEEP = "skip-keep"
    const val UNSURE = "skip-unsure"
    const val ASK = "skip-ask"
    const val UNMATCHED = "skip-unmatched"
    const val NO_NUMBER = "skip-no-number"
    const val ERROR = "skip-error"
    val WRITE = setOf(NEW, UPDATE)

    data class Item(
        val path: File,
        val action: String,
        val kind: String, // tvshow, episode, poster
        val show: String,
        val title: String,
        val reason: String = "",
        val content: ByteArray? = null,
        val oldSha: String? = null,
        val video: File? = null,
        val episode: Int? = null,
    )

    data class Plan(val items: List<Item>) {
        val counts: Map<String, Int> get() = items.groupingBy { it.action }.eachCount()
        val toWrite: List<Item> get() = items.filter { it.action in WRITE }
        val shows: Int get() = toWrite.map { it.show }.toSet().size
    }

    data class Result(val written: Int, val created: Int, val updated: Int, val aborted: Int, val failed: Int, val errors: List<String>)
    data class UndoResult(val removed: Int, val restored: Int, val kept: Int, val missing: Int, val failed: Int)

    // -- numbering (nfo.py episode_numbering) -------------------------------------------------------------------

    private fun ownNumber(e: NfoEpisode): Pair<Int, Int>? {
        val n = e.number ?: return null
        if (n != Math.floor(n) || n < 0 || n > 99999) return null
        e.season?.let { if (it in 0..999) return it to n.toInt() }
        val parts = e.file.split('/', '\\').filter { it.isNotEmpty() }
        if (parts.size > 2 || (parts.size == 2 && !Folders.isSeasonDir(parts[0]))) return null
        return (if (parts.size == 2) Folders.seasonNumber(parts[0]) else 1) to n.toInt()
    }

    private fun singleEntry(s: NfoShow) = s.malEpisodes == 1 || (s.type.equals("MOVIE", true) && (s.malEpisodes == null || s.malEpisodes == 1))

    fun numbering(show: NfoShow, eps: List<NfoEpisode>): List<Pair<Int, Int>?> {
        val nums = eps.map { ownNumber(it) }
        if (eps.size >= 3 && nums.filterNotNull().toSet().size == 1) return eps.map { null }
        if (eps.size == 1 && nums[0] == null && singleEntry(show)) {
            val parts = eps[0].file.split('/', '\\').filter { it.isNotEmpty() }
            if (parts.size == 1) return listOf(1 to 1)
            if (parts.size == 2 && Folders.isSeasonDir(parts[0])) return listOf(Folders.seasonNumber(parts[0]) to 1)
        }
        return nums
    }

    // -- the XML (nfo.py _show_root, _episode_xml) ----------------------------------------------------------------

    fun showXml(s: NfoShow, tag: String = if (s.movie) "movie" else "tvshow"): String {
        val root = Nfo.El(tag)
        val title = Nfo.text(s.title)
        root.add("title", title)
        val original = Nfo.text(s.originalTitle)
        if (original.isNotEmpty() && original != title) root.add("originaltitle", original)
        val sort = Nfo.text(s.sortTitle).ifEmpty { Nfo.sortTitle(title) }
        if (sort != title) root.add("sorttitle", sort)
        Nfo.text(s.plot).takeIf { it.isNotEmpty() }?.let { root.add("plot", it) }
        Nfo.text(s.picture).takeIf { it.startsWith("https://") }?.let { root.add("thumb", it, "aspect" to "poster") }
        s.malId?.takeIf { it.all(Char::isDigit) && it.isNotEmpty() }?.let { root.add("uniqueid", it, "type" to "mal", "default" to "true") }
        s.anilistId?.takeIf { it.all(Char::isDigit) && it.isNotEmpty() }?.let { root.add("uniqueid", it, "type" to "anilist") }
        val genres = LinkedHashSet(s.genres.map { Nfo.text(it) }.filter { it.isNotEmpty() })
        for (g in genres) root.add("genre", g)
        s.year?.takeIf { it in 1900..2100 }?.let { root.add("year", it.toString()) }
        Nfo.text(s.studio).takeIf { it.isNotEmpty() }?.let { root.add("studio", it) }
        return root.xml()
    }

    fun episodeXml(s: NfoShow, season: Int, number: Int, e: NfoEpisode, only: Boolean): String {
        val showTitle = Nfo.text(s.title)
        var plot = ""
        val name = when {
            only && singleEntry(s) && season == 1 && number == 1 -> { plot = Nfo.text(s.plot); showTitle }
            Nfo.text(e.title).isNotEmpty() -> { plot = Nfo.text(e.plot); Nfo.text(e.title) }
            season == 0 -> "Special $number"
            else -> "Episode $number"
        }
        val root = Nfo.El("episodedetails")
        root.add("title", name)
        root.add("showtitle", showTitle)
        root.add("season", season.toString())
        root.add("episode", number.toString())
        if (plot.isNotEmpty()) root.add("plot", plot)
        Nfo.text(e.image).takeIf { it.startsWith("https://") }?.let { root.add("thumb", it) }
        return root.xml()
    }

    // -- planning: only reads ------------------------------------------------------------------------------------

    private fun find(folder: File, name: String): File? {
        val names = folder.list() ?: throw IOException("can't read the folder")
        names.firstOrNull { it == name }?.let { return File(folder, it) }
        return names.firstOrNull { it.equals(name, ignoreCase = true) }?.let { File(folder, it) }
    }

    private fun read(f: File, limit: Int): ByteArray? {
        if (f.length() > limit) return null
        return f.readBytes().takeIf { it.size <= limit }
    }

    private fun target(folder: File, name: String, content: ByteArray, kind: String, show: String, title: String,
                       video: File? = null, episode: Int? = null): Item {
        val base = Item(File(folder, name), NEW, kind, show, title, video = video, episode = episode)
        val actual = try { find(folder, name) } catch (e: IOException) { return base.copy(action = ERROR, reason = "can't read the folder") }
            ?: return base.copy(content = content)
        if (!actual.isFile || java.nio.file.Files.isSymbolicLink(actual.toPath())) return base.copy(path = actual, action = FOREIGN, reason = "not a regular file")
        val data = try { read(actual, Nfo.MAX_NFO) } catch (e: IOException) { return base.copy(path = actual, action = ERROR, reason = "can't read the file") }
            ?: return base.copy(path = actual, action = FOREIGN)
        if (data.contentEquals(content)) return base.copy(path = actual, action = SAME)
        return when (Nfo.state(data)) {
            "foreign" -> base.copy(path = actual, action = FOREIGN)
            "edited" -> base.copy(path = actual, action = EDITED)
            else -> if (!String(data, Charsets.UTF_8).contains(Nfo.DEVICE_LINE))
                base.copy(path = actual, action = KEEP, reason = "written by AniBox on the PC")
            else base.copy(path = actual, action = UPDATE, content = content, oldSha = Nfo.sha256(data))
        }
    }

    private fun isJpeg(b: ByteArray?) = b != null && b.size >= 3 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() && b[2] == 0xFF.toByte() && b.size <= Nfo.MAX_POSTER

    private fun posterTarget(folder: File, t: NfoTarget): Item? {
        val get = t.poster ?: return null
        val path = File(folder, Nfo.POSTER)
        val names = folder.list() ?: return Item(path, ERROR, "poster", t.show.id, t.show.title, reason = "can't read the folder")
        val existing = names.filter { n -> n.substringBeforeLast('.').lowercase() in Nfo.POSTER_NAMES && n.substringAfterLast('.', "").lowercase() in Nfo.IMAGE_EXT }
        if (existing.isNotEmpty()) return null // the folder has its own picture: nothing to offer
        val data = try { get() } catch (_: Exception) { null }
        if (!isJpeg(data)) return null
        return Item(path, NEW, "poster", t.show.id, t.show.title, content = data)
    }

    /** Works out what would happen to each file. Reads folders and files, changes nothing. */
    fun plan(targets: List<NfoTarget>): Plan {
        val items = ArrayList<Item>()
        for (t in targets) items += planShow(t)
        // one item per file; two videos that would share one .nfo with different content make it a problem
        val byPath = LinkedHashMap<String, Item>()
        for (it in items) {
            val key = it.path.path.lowercase()
            val first = byPath[key]
            if (first == null) byPath[key] = it
            else if (first.action != it.action || !java.util.Arrays.equals(first.content, it.content)) {
                byPath[key] = first.copy(action = ERROR, reason = "two files would be written under this name", content = null)
            }
        }
        return Plan(applyRule(byPath.values.toList(), targets))
    }

    private fun planShow(t: NfoTarget): List<Item> {
        val s = t.show
        if (s.malId.isNullOrEmpty()) return listOf(Item(File(s.id), UNMATCHED, "tvshow", s.id, s.title))
        val out = ArrayList<Item>()
        val folders = LinkedHashSet<File>()
        val withVideos = HashSet<File>()
        val nums = numbering(s, t.episodes)
        for ((e, n) in t.episodes.zip(nums)) {
            val parts = e.file.split('/', '\\').filter { it.isNotEmpty() }
            val stem = e.video.name.substringBeforeLast('.', "")
            val nfo = File(e.video.parentFile, "$stem.nfo")
            val problem = when {
                stem.isEmpty() || !Folders.isVideo(e.video.name) -> "not a video file name"
                parts.isEmpty() || parts.size > 2 || (parts.size == 2 && !Folders.isSeasonDir(parts[0])) -> "unexpected folder layout"
                else -> null
            }
            val top = if (parts.size == 2) e.video.parentFile?.parentFile else e.video.parentFile
            if (problem != null || top == null) { out += Item(nfo, ERROR, "episode", s.id, s.title, reason = problem ?: "unexpected folder layout", video = e.video); continue }
            folders += top
            if (!e.video.isFile) { out += Item(nfo, ERROR, "episode", s.id, s.title, reason = "video not found (drive not connected?)", video = e.video); continue }
            withVideos += top
            if (e.locked) { out += Item(nfo, LOCKED, "episode", s.id, s.title, reason = "episode locked by hand", video = e.video); continue }
            if (s.movie) continue
            if (n == null) { out += Item(nfo, NO_NUMBER, "episode", s.id, s.title, video = e.video); continue }
            val count = s.malEpisodes
            if (count != null && count > 0 && n.second > count) {
                out += Item(nfo, UNSURE, "episode", s.id, s.title, reason = "episode ${n.second} doesn't fit (${count} episodes)", video = e.video, episode = n.second)
                continue
            }
            val content = episodeXml(s, n.first, n.second, e, t.episodes.size == 1).toByteArray(Charsets.UTF_8)
            out += target(e.video.parentFile!!, nfo.name, content, "episode", s.id, s.title, e.video, n.second)
        }
        if (s.movie) {
            val e = t.episodes.singleOrNull { it.video.isFile && !it.locked }
            if (t.episodes.size != 1 || e == null) {
                if (out.none { it.action == ERROR || it.action == LOCKED })
                    out += Item(folders.firstOrNull() ?: File(s.id), ERROR, "episode", s.id, s.title, reason = "a movie library: AniBox writes a film's file only for a folder with one video")
                return out
            }
            val stem = e.video.name.substringBeforeLast('.')
            out.add(0, target(e.video.parentFile!!, "$stem.nfo", showXml(s).toByteArray(Charsets.UTF_8), "episode", s.id, s.title, e.video, 1))
            folders.firstOrNull()?.let { f -> posterTarget(f, t)?.let { out.add(0, it) } }
            return out
        }
        val show = showXml(s).toByteArray(Charsets.UTF_8)
        val head = ArrayList<Item>()
        for (f in folders) {
            if (f !in withVideos) { head += Item(File(f, Nfo.TVSHOW), ERROR, "tvshow", s.id, s.title, reason = "no videos found in this folder"); continue }
            head += target(f, Nfo.TVSHOW, show, "tvshow", s.id, s.title)
            posterTarget(f, t)?.let { head += it }
        }
        return head + out
    }

    /** The lock rules on top (routes_nfo._apply_locks): what isn't allowed becomes a skip with its reason. */
    private fun applyRule(items: List<Item>, targets: List<NfoTarget>): List<Item> {
        val rules = targets.associate { it.show.id to it.rule }
        return items.map { it ->
            val r = rules[it.show] ?: return@map it
            if (it.action !in WRITE) return@map it
            when {
                !r.allowed -> it.copy(action = if (r.reason.startsWith("locked")) LOCKED else UNSURE, reason = r.reason, content = null)
                it.action == UPDATE && !r.mayUpdate -> it.copy(action = KEEP, content = null)
                r.ask && !r.confirmed -> it.copy(action = ASK, reason = "asks first: not confirmed", content = null)
                else -> it
            }
        }
    }

    // -- writing --------------------------------------------------------------------------------------------------

    private val random = SecureRandom()

    private fun check(it: Item) {
        val name = it.path.name
        val content = it.content ?: throw Abort("nothing to write")
        val folder = it.path.parentFile ?: throw Abort("no folder")
        when (it.kind) {
            "tvshow", "episode" -> if (!String(content, 0, minOf(content.size, 200), Charsets.UTF_8).startsWith("${Nfo.DECL}\n${Nfo.MARKER}\n")) throw Abort("the content has no AniBox marker")
        }
        when (it.kind) {
            "tvshow" -> if (!name.equals(Nfo.TVSHOW, true)) throw Abort("unexpected file name")
            "episode" -> {
                val v = it.video ?: throw Abort("no video")
                if (!name.endsWith(".nfo", true) || v.parentFile != folder || !v.name.substringBeforeLast('.').equals(name.substringBeforeLast('.'), true)) throw Abort("the .nfo doesn't belong to a video")
                if (!v.isFile) throw Abort("the video is no longer there")
            }
            "poster" -> if (!name.equals(Nfo.POSTER, true) || it.action != NEW || !isJpeg(content)) throw Abort("unexpected poster")
            else -> throw Abort("unknown kind of file")
        }
        if (!folder.isDirectory) throw Abort("the folder is no longer there (AniBox never makes folders)")
    }

    class Abort(message: String) : Exception(message)

    private fun atomicWrite(path: File, data: ByteArray, stillAsPlanned: () -> Unit) {
        var tmp: File? = null
        for (i in 0 until 10) {
            val c = File(path.parentFile, "${path.name}.${"%08x".format(random.nextInt())}.anibox-tmp")
            if (c.createNewFile()) { tmp = c; break }
        }
        val t = tmp ?: throw IOException("couldn't make a temporary file")
        try {
            FileOutputStream(t).use { it.write(data); it.flush(); try { it.fd.sync() } catch (_: IOException) {} }
            stillAsPlanned()
            if (!t.renameTo(path)) {
                // some file systems don't replace on rename: only an AniBox file that was just checked is there
                if (path.exists() && !path.delete()) throw IOException("couldn't replace the file")
                if (!t.renameTo(path)) throw IOException("couldn't put the file in place")
            }
            tmp = null
        } finally {
            tmp?.delete()
        }
    }

    private val stamp get() = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.ROOT).format(Date())

    /** Writes the plan's new and updated files; one JSON line per written file goes to [undoFile]. */
    fun write(plan: Plan, undoFile: File): Result {
        val todo = plan.toWrite
        if (todo.isEmpty()) return Result(0, 0, 0, 0, 0, emptyList())
        undoFile.parentFile?.mkdirs()
        var created = 0; var updated = 0; var aborted = 0; var failed = 0
        val errors = ArrayList<String>()
        val batch = "%x-%08x".format(System.currentTimeMillis(), random.nextInt())
        java.io.OutputStreamWriter(FileOutputStream(undoFile, true), Charsets.UTF_8).use { log ->
            for (it in todo) {
                var previous: String? = null
                try {
                    check(it)
                    atomicWrite(it.path, it.content!!) {
                        if (it.action == NEW) {
                            if (it.path.exists()) throw Abort("a file with this name appeared after the preview")
                        } else {
                            if (!it.path.isFile) throw Abort("the file is gone")
                            val now = read(it.path, Nfo.MAX_NFO) ?: throw Abort("the file changed after the preview")
                            if (Nfo.sha256(now) != it.oldSha) throw Abort("the file changed after the preview")
                            previous = String(now, Charsets.UTF_8)
                        }
                    }
                } catch (e: Abort) {
                    aborted++; errors += "${it.path.name}: ${e.message}"; continue
                } catch (e: IOException) {
                    failed++; errors += "${it.path.name}: ${e.message}"; continue
                } catch (e: SecurityException) {
                    failed++; errors += "${it.path.name}: no permission to write"; continue
                }
                if (it.action == NEW) created++ else updated++
                val rec = JSONObject().put("path", it.path.path).put("kind", it.kind).put("show", it.show).put("action", it.action)
                    .put("sha256", Nfo.sha256(it.content!!)).put("previous", previous ?: JSONObject.NULL).put("time", stamp).put("batch", batch)
                log.write(rec.toString() + "\n")
                log.flush()
            }
        }
        return Result(created + updated, created, updated, aborted, failed, errors)
    }

    /** The logged writes not taken back yet, oldest first (an undo line without "batch" takes back everything before it). */
    private fun pending(undoFile: File): List<JSONObject> {
        if (!undoFile.isFile) return emptyList()
        var entries = ArrayList<JSONObject>()
        val undone = HashSet<String>()
        for (line in undoFile.readLines(Charsets.UTF_8)) {
            val o = try { JSONObject(line) } catch (_: JSONException) { continue }
            when {
                o.has("undo") && o.has("batch") -> undone += o.optString("batch")
                o.has("undo") -> { entries = ArrayList(); undone.clear() }
                o.optString("path").isNotEmpty() && o.optString("sha256").isNotEmpty() -> entries += o
            }
        }
        return entries.filter { it.optString("batch") !in undone }
    }

    /** The last write (or, with [lastOnly] false, everything not taken back yet), newest first; a file is only
     *  removed or put back while it's still exactly what AniBox wrote. */
    fun undo(undoFile: File, lastOnly: Boolean = true): UndoResult {
        var entries = pending(undoFile)
        if (entries.isEmpty()) return UndoResult(0, 0, 0, 0, 0)
        val batch = entries.last().optString("batch")
        if (lastOnly) entries = entries.filter { it.optString("batch") == batch }
        var removed = 0; var restored = 0; var kept = 0; var missing = 0; var failed = 0
        for (rec in entries.asReversed()) {
            val path = File(rec.optString("path"))
            val kind = rec.optString("kind")
            val previous = if (rec.isNull("previous")) null else rec.optString("previous")
            val ok = when (kind) {
                "tvshow", "episode" -> path.name.endsWith(".nfo", true)
                "poster" -> path.name.equals(Nfo.POSTER, true) && previous == null
                else -> false
            }
            if (!ok) { failed++; continue }
            try {
                if (!path.exists()) { missing++; continue }
                val data = read(path, if (kind == "poster") Nfo.MAX_POSTER else Nfo.MAX_NFO)
                if (data == null || Nfo.sha256(data) != rec.optString("sha256")) { kept++; continue }
                if (previous == null) { if (path.delete()) removed++ else failed++ }
                else {
                    try {
                        atomicWrite(path, previous.toByteArray(Charsets.UTF_8)) {
                            val now = read(path, Nfo.MAX_NFO)
                            if (now == null || Nfo.sha256(now) != rec.optString("sha256")) throw Abort("changed")
                        }
                        restored++
                    } catch (_: Abort) { kept++ }
                }
            } catch (e: IOException) { failed++ } catch (e: SecurityException) { failed++ }
        }
        val line = JSONObject().put("undo", stamp).put("removed", removed).put("restored", restored).put("kept", kept).put("missing", missing).put("failed", failed)
        if (lastOnly && batch.isNotEmpty()) line.put("batch", batch)
        java.io.OutputStreamWriter(FileOutputStream(undoFile, true), Charsets.UTF_8).use { it.write(line.toString() + "\n") }
        return UndoResult(removed, restored, kept, missing, failed)
    }

    /** How many files the last write put down that weren't taken back yet (0 = nothing to undo). */
    fun lastWrite(undoFile: File): Int {
        val entries = pending(undoFile)
        val batch = entries.lastOrNull()?.optString("batch") ?: return 0
        return entries.count { it.optString("batch") == batch }
    }

    fun canUndo(undoFile: File): Boolean = pending(undoFile).isNotEmpty()
}
