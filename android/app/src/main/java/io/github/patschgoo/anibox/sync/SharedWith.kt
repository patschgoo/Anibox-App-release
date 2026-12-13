package io.github.patschgoo.anibox.sync

import org.json.JSONArray
import org.json.JSONObject

/**
 * "Shared with" per library (0.68.0 / PC 1.96.0, user: "Share my files should be the libraries I actually want to
 * share"; ideas A + B, canvas H31zVF6a). One choice per library of this device:
 *
 * - [HERE] "Only this device": the other devices don't list it and nobody is given its files. Its shows stay in
 *   library.json (one file for all devices) but carry `"only": "<this device's id>"`, and every other device leaves
 *   them out when it reads the file ([hidden]).
 * - [DEVICES] "My devices": listed everywhere, and this device gives its files out while AniBox runs (the old
 *   Share my files tick).
 * - [FRIENDS] "My devices + friends": the same, and it can also be offered under Share with friends.
 *
 * Libraries that existed before 0.68.0 start at [DEVICES] (nothing disappears); a new one starts at [HERE].
 */
object SharedWith {
    const val HERE = "here"
    const val DEVICES = "devices"
    const val FRIENDS = "friends"
    val ALL = listOf(HERE, DEVICES, FRIENDS)

    fun clean(v: String?): String? = v?.takeIf { it in ALL }

    /** The level of [name] in [map]; a library missing there (new since the update) is [HERE]. */
    fun level(map: Map<String, String>, name: String): String = clean(map[name]) ?: HERE

    /** Whether [level] lets the other devices list and play it. */
    fun shared(level: String): Boolean = level == DEVICES || level == FRIENDS

    /** A show marked only for device [only] is hidden on any other device ([self] = this device's id). */
    fun hidden(only: String, self: String): Boolean = only.isNotEmpty() && self.isNotEmpty() && only != self

    /**
     * Marks this device's own shows in [lib] (library.json): a show built here (`"by": "home"`) with an episode on
     * one of [here] (share ids of the drives plugged in here) gets `"only": self` when its library is in [private],
     * and loses a mark of this device otherwise. Shows of other devices are never touched. True when it changed.
     */
    fun mark(lib: JSONObject, self: String, private: Set<String>, here: Set<String>,
             /** 0.72.0 (gap review G4): this device's own libraries ([own]) set to [FRIENDS] get `"friends": true`. */
             friends: Set<String> = emptySet(), own: Set<String> = emptySet()): Boolean {
        if (self.isEmpty()) return false
        var changed = markFriends(lib, friends, own)
        val shows = lib.optJSONArray("shows") ?: return changed
        for (i in 0 until shows.length()) {
            val s = shows.optJSONObject(i) ?: continue
            val only = s.optString("only")
            if (only.isNotEmpty() && only != self) continue
            val mine = only == self || (s.optString("by") == "home" && onHere(s.optJSONArray("episodes"), here))
            if (!mine) continue
            if (s.optString("library") in private) {
                if (only != self) { s.put("only", self); changed = true }
            } else if (only == self) {
                s.remove("only"); changed = true
            }
        }
        // DATA-008: format 2 while any show carries "only", so an app that doesn't know the mark refuses the file
        val format = LibraryParser.formatFor((0 until shows.length()).mapNotNull { shows.optJSONObject(it) })
        if (lib.optInt("format", 1) != format) { lib.put("format", format); changed = true }
        return changed
    }

    /**
     * 0.72.0 (gap review G4, like the PC 1.102): the library entries of [own] say whether their device lets friends have
     * them (`"friends": true`), so another device never offers them under Share with friends without that.
     */
    fun markFriends(lib: JSONObject, friends: Set<String>, own: Set<String>): Boolean {
        val libs = lib.optJSONArray("libraries") ?: return false
        var changed = false
        for (i in 0 until libs.length()) {
            val l = libs.optJSONObject(i) ?: continue
            val n = l.optString("name")
            if (n !in own) continue
            if (n in friends) { if (!l.optBoolean("friends")) { l.put("friends", true); changed = true } }
            else if (l.has("friends")) { l.remove("friends"); changed = true }
        }
        return changed
    }

    /** 0.72.0: the names of the libraries in [lib] whose device lets friends have them. */
    fun friendsLibraries(lib: JSONObject?): Set<String> {
        val libs = lib?.optJSONArray("libraries") ?: return emptySet()
        return (0 until libs.length()).mapNotNull { libs.optJSONObject(it) }.filter { it.optBoolean("friends") }.map { it.optString("name") }.toSet()
    }

    /**
     * 0.78.0 / PC 1.107 (sharedwith.private_folders): the show folders other devices keep to themselves, as (share
     * name, folder inside the share), both lower case: every episode folder of a show [hidden] from [self]. The
     * drive password reaches every drive, so AniBox itself skips them. Shared cases `app/tests/shared/privatefolders.json`.
     */
    fun privateFolders(lib: JSONObject, self: String): Set<Pair<String, String>> {
        val names = shareNames(lib)
        val out = HashSet<Pair<String, String>>()
        val shows = lib.optJSONArray("shows") ?: return out
        for (i in 0 until shows.length()) {
            val s = shows.optJSONObject(i) ?: continue
            if (!hidden(s.optString("only"), self)) continue
            val eps = s.optJSONArray("episodes") ?: continue
            for (j in 0 until eps.length()) {
                val e = eps.optJSONObject(j) ?: continue
                val share = names[e.optString("share")]?.takeIf { it.isNotEmpty() } ?: continue
                val path = e.optString("path").replace('\\', '/').trim('/')
                val file = e.optString("file").replace('\\', '/').trim('/')
                if (path.isEmpty()) continue
                val folder = if (file.isNotEmpty() && path.lowercase().endsWith(file.lowercase())) path.dropLast(file.length).trimEnd('/')
                             else path.substringBeforeLast('/', "")
                if (folder.isNotEmpty()) out += key(share, folder)
            }
        }
        return out
    }

    fun key(share: String, folder: String): Pair<String, String> =
        share.lowercase() to folder.replace('\\', '/').split('/').filter { it.isNotEmpty() }.joinToString("/").lowercase()

    /** Whether any episode of [show] (not marked "only") lies in one of [private] or inside one. */
    fun shareNames(lib: JSONObject): Map<String, String> {
        val names = HashMap<String, String>()
        lib.optJSONArray("shares")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { names[it.optString("id")] = it.optString("share") } }
        return names
    }

    fun inPrivate(show: JSONObject, names: Map<String, String>, private: Set<Pair<String, String>>): Boolean {
        if (private.isEmpty() || show.optString("only").isNotEmpty()) return false
        val eps = show.optJSONArray("episodes") ?: return false
        for (j in 0 until eps.length()) {
            val e = eps.optJSONObject(j) ?: continue
            val share = names[e.optString("share")] ?: continue
            val (sh, path) = key(share, e.optString("path"))
            val parts = path.split('/')
            for (n in 1 until parts.size) if ((sh to parts.take(n).joinToString("/")) in private) return true
        }
        return false
    }

    private fun onHere(eps: JSONArray?, here: Set<String>): Boolean {
        if (eps == null || here.isEmpty()) return false
        for (j in 0 until eps.length()) if (eps.optJSONObject(j)?.optString("share") in here) return true
        return false
    }
}
