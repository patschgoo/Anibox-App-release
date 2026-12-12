package io.github.patschgoo.anibox.net.link

import org.json.JSONArray
import org.json.JSONObject

/**
 * 0.52.0 / PC 1.82.0 (map I50): the ABOUT frame ([LinkWire.F_ABOUT]) a linked device sends after its INFO, so the
 * other devices show its libraries and where its Sync folder is. Body (UTF-8 JSON, one packet, at most
 * [LinkWire.INFO_MAX]): `{"v":1,"t":<unix s>,"libs":[{"n":"<name ≤40>","s":<shows>}],"more":<libs left out>,"sync":"<place ≤120>"}`.
 * Libraries are left out from the end until it fits (counted in `more`). Old devices ignore the frame type.
 * Shared cases: app/tests/shared/linkabout.json.
 */
object LinkAbout {
    const val VERSION = 1
    const val NAME_MAX = 40
    const val SYNC_MAX = 120
    /** Sent again at most this often when the libraries or the Sync folder change. */
    const val EVERY_MS = 60_000L
    /** More are never read from one frame. */
    private const val LIBS_READ_MAX = 64

    data class Lib(val name: String, val shows: Int)

    /** What another device said about itself; [t] when it said so (Unix s). */
    data class About(val t: Long, val libs: List<Lib>, val more: Int, val sync: String) {
        fun json(): JSONObject = JSONObject().put("v", VERSION).put("t", t)
            .put("libs", JSONArray().apply { libs.forEach { put(JSONObject().put("n", it.name).put("s", it.shows)) } })
            .put("more", more).put("sync", sync)
    }

    /** Control characters out, trimmed, at most [max] characters, never half of an emoji. */
    fun clean(text: String?, max: Int): String {
        val t = text.orEmpty().filter { it.code >= 0x20 && it.code != 0x7f }.trim()
        if (t.length <= max) return t
        val cut = if (Character.isHighSurrogate(t[max - 1])) max - 1 else max
        return t.substring(0, cut).trimEnd()
    }

    /**
     * The frame's body: [libs] (name, shows) in order, trimmed from the end until it fits [max] bytes; null when even
     * no library fits (never with a sane [sync]).
     */
    fun encode(libs: List<Pair<String, Int>>, sync: String, t: Long, max: Int = LinkWire.INFO_MAX): ByteArray? {
        val all = libs.map { Lib(clean(it.first, NAME_MAX), maxOf(0, it.second)) }.filter { it.name.isNotEmpty() }
        val place = clean(sync, SYNC_MAX)
        for (k in all.size downTo 0) {
            val body = About(t, all.take(k), all.size - k, place).json().toString().toByteArray(Charsets.UTF_8)
            if (body.size <= max) return body
        }
        return null
    }

    /** A received body, or null when it isn't one. */
    fun parse(body: ByteArray): About? = try {
        fromJson(JSONObject(String(body, Charsets.UTF_8)))
    } catch (_: Exception) {
        null
    }

    /** From the frame or from the saved list of linked devices. */
    fun fromJson(o: JSONObject?): About? {
        if (o == null || o.optInt("v", 0) < 1) return null
        val a = o.optJSONArray("libs") ?: JSONArray()
        val libs = ArrayList<Lib>()
        for (i in 0 until minOf(a.length(), LIBS_READ_MAX)) {
            val e = a.optJSONObject(i) ?: continue
            val n = clean(e.optString("n"), NAME_MAX)
            if (n.isNotEmpty()) libs += Lib(n, maxOf(0, e.optInt("s", 0)))
        }
        val more = maxOf(0, o.optInt("more", 0)) + maxOf(0, a.length() - LIBS_READ_MAX)
        return About(maxOf(0L, o.optLong("t", 0L)), libs, more, clean(o.optString("sync"), SYNC_MAX))
    }
}

/**
 * 0.52.0 (map I51, user's point 7): a linked device that isn't connected now, with the same name (trimmed, any case)
 * and kind as a device that is joining (or another linked device that is connected), is "probably the old one".
 */
object OldSelf {
    fun same(aName: String, aKind: String, bName: String, bKind: String): Boolean {
        val a = aName.trim()
        return a.isNotEmpty() && a.equals(bName.trim(), ignoreCase = true) && aKind.equals(bKind, ignoreCase = true)
    }

    /** Ids of [members] (id, name, kind, connected) that are offline twins of a connected one: id -> the twin's name. */
    fun twins(members: List<LinkNode.Member>): Map<String, String> {
        val on = members.filter { it.connected }
        val out = LinkedHashMap<String, String>()
        for (m in members) {
            if (m.connected) continue
            val t = on.firstOrNull { it.id != m.id && same(it.name, it.kind, m.name, m.kind) } ?: continue
            out[m.id] = t.name
        }
        return out
    }
}
