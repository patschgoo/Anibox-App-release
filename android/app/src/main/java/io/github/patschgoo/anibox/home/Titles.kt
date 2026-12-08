package io.github.patschgoo.anibox.home

import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader

/**
 * The anime lists the PC uses (anime-offline-database, cedya77's fork: about 60 MB), read once a week and kept
 * on the device as a small text file of only what matching needs (`titles.tsv`, a few MB). The big download
 * is read as a stream, so it never sits in memory as a whole.
 */
object Titles {
    const val URL = "https://github.com/cedya77/anime-offline-database/releases/download/latest/anime-offline-database-minified.json"
    const val MAX_AGE_MS = 7L * 24 * 3600 * 1000
    private const val HEADER = "anibox-titles\t1"
    private val malUrl = Regex("myanimelist\\.net/anime/(\\d+)")

    /** Reads the download into entries keyed by MyAnimeList id (entries without one are left out). */
    fun reduce(input: InputStream): Map<String, TitleEntry> {
        val out = LinkedHashMap<String, TitleEntry>(40_000)
        JsonReader(InputStreamReader(input, Charsets.UTF_8)).use { r ->
            r.beginObject()
            var sawData = false
            while (r.hasNext()) {
                if (r.nextName() == "data" && r.peek() == JsonToken.BEGIN_ARRAY) {
                    sawData = true
                    r.beginArray()
                    while (r.hasNext()) entry(r)?.let { out[it.id] = it }
                    r.endArray()
                } else {
                    r.skipValue()
                }
            }
            r.endObject()
            if (!sawData) throw IOException("The anime list download doesn't look right (no data).")
        }
        if (out.isEmpty()) throw IOException("The anime list download had no entries.")
        return out
    }

    private fun entry(r: JsonReader): TitleEntry? {
        if (r.peek() != JsonToken.BEGIN_OBJECT) { r.skipValue(); return null }
        var mal: String? = null
        var title = ""
        var type = ""
        var episodes: Int? = null
        var year: Int? = null
        var picture = ""
        var thumbnail = ""
        var duration: Int? = null
        val syn = ArrayList<String>()
        val rel = ArrayList<String>()
        r.beginObject()
        while (r.hasNext()) {
            when (r.nextName()) {
                "sources" -> strings(r).forEach { s -> malUrl.find(s)?.let { mal = it.groupValues[1] } }
                "title" -> title = string(r)
                "type" -> type = string(r)
                "episodes" -> episodes = int(r)
                "picture" -> picture = string(r)
                "thumbnail" -> thumbnail = string(r)
                "synonyms" -> syn += strings(r)
                "relatedAnime" -> strings(r).forEach { s -> malUrl.find(s)?.let { rel += it.groupValues[1] } }
                "animeSeason" -> year = objectInt(r, "year")
                "duration" -> duration = objectInt(r, "value")
                else -> r.skipValue()
            }
        }
        r.endObject()
        val id = mal ?: return null
        return TitleEntry(
            id = id, title = title, type = type, episodes = episodes, year = year,
            picture = picture.ifEmpty { thumbnail }, syn = syn.filter { it.isNotBlank() }.toSortedSet().take(40),
            rel = rel.toSortedSet().toList(), duration = duration,
        )
    }

    private fun string(r: JsonReader): String = when (r.peek()) {
        JsonToken.STRING, JsonToken.NUMBER -> r.nextString()
        else -> { r.skipValue(); "" }
    }

    private fun int(r: JsonReader): Int? = when (r.peek()) {
        JsonToken.NUMBER -> r.nextString().toDoubleOrNull()?.toInt()
        else -> { r.skipValue(); null }
    }

    private fun strings(r: JsonReader): List<String> {
        if (r.peek() != JsonToken.BEGIN_ARRAY) { r.skipValue(); return emptyList() }
        val out = ArrayList<String>()
        r.beginArray()
        while (r.hasNext()) if (r.peek() == JsonToken.STRING) out += r.nextString() else r.skipValue()
        r.endArray()
        return out
    }

    private fun objectInt(r: JsonReader, name: String): Int? {
        if (r.peek() != JsonToken.BEGIN_OBJECT) { r.skipValue(); return null }
        var v: Int? = null
        r.beginObject()
        while (r.hasNext()) if (r.nextName() == name) v = int(r) else r.skipValue()
        r.endObject()
        return v
    }

    // -- the small file on the device -----------------------------------------------------------------------

    private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').replace('\u001f', ' ')

    fun write(entries: Map<String, TitleEntry>, file: File) {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".part")
        tmp.bufferedWriter(Charsets.UTF_8).use { w ->
            w.write(HEADER); w.write("\n")
            for (e in entries.values) {
                w.write(listOf(
                    e.id, clean(e.title), clean(e.type), e.episodes?.toString() ?: "", e.year?.toString() ?: "",
                    e.duration?.toString() ?: "", clean(e.picture), e.syn.joinToString("\u001f") { clean(it) }, e.rel.joinToString(","),
                ).joinToString("\t"))
                w.write("\n")
            }
        }
        if (!tmp.renameTo(file)) {
            file.delete()
            if (!tmp.renameTo(file)) throw IOException("Couldn't save the anime list.")
        }
    }

    fun read(file: File): Map<String, TitleEntry> {
        val out = HashMap<String, TitleEntry>(40_000)
        file.bufferedReader(Charsets.UTF_8).use { r ->
            if (r.readLine() != HEADER) throw IOException("The saved anime list is from another version.")
            while (true) {
                val line = r.readLine() ?: break
                val p = line.split('\t')
                if (p.size < 9 || p[0].isEmpty()) continue
                out[p[0]] = TitleEntry(
                    id = p[0], title = p[1], type = p[2], episodes = p[3].toIntOrNull(), year = p[4].toIntOrNull(),
                    duration = p[5].toIntOrNull(), picture = p[6],
                    syn = if (p[7].isEmpty()) emptyList() else p[7].split('\u001f'),
                    rel = if (p[8].isEmpty()) emptyList() else p[8].split(','),
                )
            }
        }
        return out
    }
}
