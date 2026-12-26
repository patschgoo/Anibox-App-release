package io.github.patschgoo.anibox.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import io.github.patschgoo.anibox.net.AddressBook
import io.github.patschgoo.anibox.net.Found
import io.github.patschgoo.anibox.net.Reach
import io.github.patschgoo.anibox.player.Languages
import io.github.patschgoo.anibox.player.ShowLanguage
import io.github.patschgoo.anibox.sync.LanguagePrefs
import io.github.patschgoo.anibox.sync.QrCode
import io.github.patschgoo.anibox.sync.SyncTarget
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONException
import org.json.JSONObject

/** A saved host address and how it was found (shown in Settings). */
data class HostAddress(val host: String, val address: String, val how: Found, val tailscale: String = "")

/**
 * The app's settings (no passwords: those are in [io.github.patschgoo.anibox.net.Credentials]).
 * Languages left empty follow the PC's choice from library.json.
 */
class AppSettings(context: Context) : AddressBook {
    private val prefs: SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** This device's own ids and keys (1.70 / 0.42.0). 0.53.0: AniBox is out of every backup now (allowBackup="false",
     *  res/xml/backup_rules.xml leaves everything out), so nothing comes back on a new install; a nearby id here also
     *  tells CleanReset.guardRestored that this is an install from before 0.53.0 (only the marker is written). */
    private val identity: SharedPreferences = context.getSharedPreferences("identity", Context.MODE_PRIVATE)

    init {
        // 0.41.0 and older kept them in "settings" (which then had to stay out of backups): moved once
        val old = IDENTITY_KEYS.filter { prefs.contains(it) }
        if (old.isNotEmpty()) {
            identity.edit(commit = true) { for (k in old) if (!identity.contains(k)) putString(k, prefs.getString(k, "")) }
            prefs.edit(commit = true) { for (k in old) remove(k) }
        }
    }
    private val _version = MutableStateFlow(0)

    /** Goes up on every change (the Settings screen redraws). */
    val version: StateFlow<Int> = _version.asStateFlow()

    private fun changed() {
        _version.value += 1
    }

    /** 0.61.1: redraw the Settings screen without a change here (a looked-up answer about the drives arrived). */
    fun redraw() = changed()

    var target: SyncTarget?
        get() {
            val host = prefs.getString("host", "") ?: ""
            val share = prefs.getString("share", "") ?: ""
            if (host.isEmpty() || share.isEmpty()) return null
            return SyncTarget(
                host, share, prefs.getString("path", "") ?: "", prefs.getString("pc", "") ?: "",
                prefs.getString("address", "") ?: "", prefs.getString("tailscale", "") ?: "",
            )
        }
        set(t) {
            prefs.edit {
                putString("host", t?.host ?: "")
                putString("share", t?.share ?: "")
                putString("path", t?.path ?: "")
                putString("pc", t?.pc ?: "")
                putString("address", t?.address ?: "")
                putString("tailscale", t?.tailscale ?: "")
            }
            changed()
        }

    /** Every copy of the Sync folder its sync-id.json named at the last good sync (0.36.0): used when the chosen one
     *  can't be reached. */
    var syncCopies: List<io.github.patschgoo.anibox.sync.SyncCopy>
        get() = try {
            val a = org.json.JSONArray(prefs.getString("sync_copies", "[]") ?: "[]")
            (0 until a.length()).mapNotNull { io.github.patschgoo.anibox.sync.SyncCopy.fromJson(a.optJSONObject(it)) }
        } catch (_: org.json.JSONException) {
            emptyList()
        }
        set(v) {
            prefs.edit { putString("sync_copies", org.json.JSONArray().apply { v.forEach { put(it.toJson()) } }.toString()) }
            changed()
        }

    /**
     * 0.52.0: the first setup was closed. A new install gets its Sync folder at once ([io.github.patschgoo.anibox.data.OwnSync.ensure]),
     * so the setup can't wait for "no folder yet" any more; it opens once until this is set (installs from before: set).
     */
    /** 0.53.0: where Change… last moved this device's own Sync folder ("" = never moved): Reset offers to remove it there. */
    var syncMovedTo: String
        get() = prefs.getString("sync_moved_to", "") ?: ""
        set(v) { prefs.edit { putString("sync_moved_to", v) } }

    var setupDone: Boolean
        get() = prefs.getBoolean("setup_done", true)
        set(v) {
            prefs.edit { putBoolean("setup_done", v) }
            changed()
        }

    /** Keep a backup copy of the Sync folder on this device's own drives when the chosen one is elsewhere (0.36.0). */
    var syncBackup: Boolean
        get() = prefs.getBoolean("sync_backup", true)
        set(v) {
            prefs.edit { putBoolean("sync_backup", v) }
            changed()
        }

    /** Share my files on this device (0.36.0): off until you turn it on. Once on, the Sync folder keeps saying
     *  whether it is ([shareEverOn]). */
    var shareFiles: Boolean
        get() = prefs.getBoolean("share_files", false)
        set(v) {
            prefs.edit { putBoolean("share_files", v); if (v) putBoolean("share_ever_on", true) }
            changed()
        }
    val shareEverOn: Boolean get() = prefs.getBoolean("share_ever_on", false)

    /**
     * The folders you share (document tree addresses from the system's folder picker), none = nothing picked. 0.44.0
     * (user: "adding multiple folders for android isnt working"): several folders; the one folder of 0.36.0
     * (`share_folder`) is taken over the first time.
     */
    var shareFolders: List<String>
        get() {
            val raw = prefs.getString("share_folders", null)
            if (raw == null) return listOfNotNull(prefs.getString("share_folder", "")?.takeIf { it.isNotEmpty() })
            return try {
                val a = org.json.JSONArray(raw)
                (0 until a.length()).map { a.optString(it) }.filter { it.isNotEmpty() }.distinct()
            } catch (_: JSONException) { emptyList() }
        }
        set(v) {
            prefs.edit {
                putString("share_folders", org.json.JSONArray().apply { v.distinct().forEach { put(it) } }.toString())
                remove("share_folder")
            }
            changed()
        }

    /** 0.65.0 (user: "Share my files picks libraries"): the names of this device's own libraries it gives out. A
     *  library added later starts unticked (it isn't in the list). */
    var shareLibraries: List<String>
        get() = try {
            val a = org.json.JSONArray(prefs.getString("share_libraries", "[]") ?: "[]")
            (0 until a.length()).map { a.optString(it) }.filter { it.isNotEmpty() }.distinct()
        } catch (_: JSONException) { emptyList() }
        set(v) {
            prefs.edit { putString("share_libraries", org.json.JSONArray().apply { v.distinct().forEach { put(it) } }.toString()) }
            changed()
        }

    /**
     * 0.68.0 "Shared with" per library ([io.github.patschgoo.anibox.sync.SharedWith]): library name -> here, devices
     * or friends. Saved the first time it's read with a library: every library this device had then starts at
     * "devices" (they were listed on the other devices before, so nothing disappears), a library added later at "here".
     */
    var sharedWith: Map<String, String>
        get() {
            val raw = prefs.getString("shared_with", null)
            if (raw == null) {
                val first = homePicks.map { it.name }.distinct().associateWith { io.github.patschgoo.anibox.sync.SharedWith.DEVICES }
                // no library yet: nothing saved, so the first libraries picked start at "devices" too
                if (first.isNotEmpty()) prefs.edit { putString("shared_with", JSONObject(first).toString()) }
                return first
            }
            return try {
                val o = JSONObject(raw)
                o.keys().asSequence().mapNotNull { k -> io.github.patschgoo.anibox.sync.SharedWith.clean(o.optString(k))?.let { k to it } }.toMap()
            } catch (_: JSONException) { emptyMap() }
        }
        set(v) {
            prefs.edit { putString("shared_with", JSONObject(v.filterValues { io.github.patschgoo.anibox.sync.SharedWith.clean(it) != null }).toString()) }
            changed()
        }

    /** 0.68.0: the level of one of this device's libraries ("here" for one new since the update). */
    fun sharedWith(name: String): String = io.github.patschgoo.anibox.sync.SharedWith.level(sharedWith, name)

    /** The key your other devices send with every request (in the Sync folder, never shown). */
    var shareKey: String
        get() = identity.getString("share_key", "") ?: ""
        set(v) = identity.edit { putString("share_key", v) }

    // -- host addresses ----------------------------------------------------------------------------------

    fun addresses(): List<HostAddress> {
        val o = json("addresses")
        return o.keys().asSequence().mapNotNull { h ->
            val e = o.optJSONObject(h) ?: return@mapNotNull null
            val (home, ts) = slots(e)
            val how = runCatching { Found.valueOf(e.optString("how", "SAVED")) }.getOrDefault(Found.SAVED)
            HostAddress(e.optString("host", h), home, how, ts)
        }.filter { it.address.isNotEmpty() || it.tailscale.isNotEmpty() }.sortedBy { it.host.lowercase() }.toList()
    }

    /** An entry's home and Tailscale address, sorted by kind (older versions kept either one under "address"). */
    private fun slots(e: JSONObject): Pair<String, String> {
        val values = listOf(e.optString("address", ""), e.optString("tailscale", "")).map { it.trim() }.filter { QrCode.isIpv4(it) }
        return (values.firstOrNull { !Reach.isTailscale(it) } ?: "") to (values.firstOrNull { Reach.isTailscale(it) } ?: "")
    }

    override fun savedFor(host: String): List<String> {
        val key = host.trim().lowercase()
        val o = json("addresses")
        val out = LinkedHashSet<String>()
        o.optJSONObject(key)?.let { slots(it).toList().filterTo(out) { it.isNotEmpty() } }
        // the host is one of a device's addresses (the code named it by its home address): its other one too
        if (QrCode.isIpv4(key)) for (h in o.keys()) {
            val (home, ts) = slots(o.optJSONObject(h) ?: continue)
            if (home == key || ts == key) listOf(home, ts).filterTo(out) { it.isNotEmpty() }
        }
        return out.toList()
    }

    /** Saves [address] in its slot (home or Tailscale, by the address itself); the other slot stays. */
    override fun remember(host: String, address: String, how: Found) {
        val a = address.trim()
        if (!QrCode.isIpv4(a)) return
        val (home, ts) = entry(host)
        if (Reach.isTailscale(a)) put(host, home, a, how) else put(host, a, ts, how)
    }

    /** Settings → Host addresses: both typed at once ("" = none). */
    fun setAddresses(host: String, home: String, tailscale: String) = put(host, home.trim(), tailscale.trim(), Found.SAVED)

    private fun entry(host: String): Pair<String, String> =
        json("addresses").optJSONObject(host.trim().lowercase())?.let { slots(it) } ?: ("" to "")

    private fun put(host: String, home: String, tailscale: String, how: Found) {
        val o = json("addresses")
        if (home.isEmpty() && tailscale.isEmpty()) {
            o.remove(host.trim().lowercase())
        } else {
            val e = JSONObject().put("host", host.trim()).put("address", home).put("how", how.name)
            if (tailscale.isNotEmpty()) e.put("tailscale", tailscale)
            o.put(host.trim().lowercase(), e)
        }
        prefs.edit { putString("addresses", o.toString()) }
        changed()
    }

    fun forgetAddress(host: String) {
        val o = json("addresses")
        o.remove(host.trim().lowercase())
        prefs.edit { putString("addresses", o.toString()) }
        changed()
    }

    // -- playback ----------------------------------------------------------------------------------------

    /** Your own audio languages ("" = the PC's). */
    var audioLangs: String
        get() = prefs.getString("audio_langs", "") ?: ""
        set(v) {
            prefs.edit { putString("audio_langs", Languages.clean(v).joinToString(",")) }
            changed()
        }

    /** More like this (0.32.0): all, server, new or services, like the PC's more_like_mode. */
    var moreLikeMode: String
        get() = prefs.getString("more_like_mode", "all")?.takeIf { it in setOf("all", "server", "new", "services") } ?: "all"
        set(v) { prefs.edit { putString("more_like_mode", v) } }

    /** Surprise me (map A29): the libraries picked ("" = all, one per line) and whether watched shows may come up. */
    /** 0.69.0 (idea C): the Mediathek's last choice, kept over restarts ([LibraryChoice]). */
    var libraryChoice: String
        get() = prefs.getString("library_choice", "") ?: ""
        set(v) { prefs.edit { putString("library_choice", v) } }

    /** 0.69.0 (idea D): shows taken out of Continue watching ([ContinueHidden]). */
    var continueHidden: String
        get() = prefs.getString("continue_hidden", "") ?: ""
        set(v) { prefs.edit { putString("continue_hidden", v) } }

    var surpriseLibs: String
        get() = prefs.getString("surprise_libs", "") ?: ""
        set(v) { prefs.edit { putString("surprise_libs", v) } }
    var surpriseWatched: Boolean
        get() = prefs.getBoolean("surprise_watched", false)
        set(v) { prefs.edit { putBoolean("surprise_watched", v) } }

    var subLangs: String
        get() = prefs.getString("sub_langs", "") ?: ""
        set(v) {
            prefs.edit { putString("sub_langs", Languages.clean(v).joinToString(",")) }
            changed()
        }

    /** "auto" | "on" | "off", or "" = the PC's. */
    var subsMode: String
        get() = prefs.getString("subs", "") ?: ""
        set(v) {
            prefs.edit { putString("subs", if (v in setOf("auto", "on", "off")) v else "") }
            changed()
        }

    /** The PC profile whose progress this phone shows and writes ("main" unless picked). */
    var profile: String
        get() = prefs.getString("profile", "main") ?: "main"
        set(v) {
            prefs.edit { putString("profile", v) }
            changed()
        }

    var autoplay: Boolean
        get() = prefs.getBoolean("autoplay", true)
        set(v) {
            prefs.edit { putBoolean("autoplay", v) }
            changed()
        }

    /** Seconds to go back when resuming (the PC's "resume_back", 10 by default). */
    var resumeBack: Int
        get() = prefs.getInt("resume_back", 10)
        set(v) {
            prefs.edit { putInt("resume_back", v.coerceIn(0, 60)) }
            changed()
        }

    /** Openings/endings the PC found are skipped without a press (else a Skip button shows). */
    var skipOpenings: Boolean
        get() = prefs.getBoolean("skip_openings", false)
        set(v) {
            prefs.edit { putBoolean("skip_openings", v) }
            changed()
        }

    var skipEndings: Boolean
        get() = prefs.getBoolean("skip_endings", false)
        set(v) {
            prefs.edit { putBoolean("skip_endings", v) }
            changed()
        }

    /** Smart downloads: a watched download goes, the next episodes of that show come (0.26.0). */
    var smartDownloads: Boolean
        get() = prefs.getBoolean("smart_downloads", false)
        set(v) { prefs.edit { putBoolean("smart_downloads", v) }; changed() }

    /** How many unwatched episodes of a show smart downloads keep on this device. */
    var downloadsAhead: Int
        get() = prefs.getInt("downloads_ahead", 2)
        set(v) { prefs.edit { putInt("downloads_ahead", v.coerceIn(1, 10)) }; changed() }

    /** A notice when the library has new episodes of shows you're watching (0.26.0). */
    var newEpisodeNotices: Boolean
        get() = prefs.getBoolean("new_episode_notices", true)
        set(v) { prefs.edit { putBoolean("new_episode_notices", v) }; changed() }

    /** Opening and ending times other viewers shared on aniskip.com, for files without chapters (0.26.0). */
    var aniskip: Boolean
        get() = prefs.getBoolean("aniskip", false)
        set(v) { prefs.edit { putBoolean("aniskip", v) }; changed() }

    /** 0.81.0: openings/endings found by comparing the sound of a show's episodes on this device (SkipFinder). */
    var findSkips: Boolean
        get() = prefs.getBoolean("find_skips", true)
        set(v) { prefs.edit { putBoolean("find_skips", v) }; changed() }

    // -- filler/recap episodes and the recap/preview parts (like the PC's fillers.py and aniskip.py) ---------

    /** "Next" and the next episode that starts by itself pass over filler / recap episodes: this device's
     *  choice once made, else the PC's ([LanguagePrefs.skipFillers] / [LanguagePrefs.skipRecaps]). */
    fun skipFillers(pc: LanguagePrefs?): Boolean = if (prefs.contains("skip_fillers")) prefs.getBoolean("skip_fillers", false) else pc?.skipFillers ?: false
    fun skipRecaps(pc: LanguagePrefs?): Boolean = if (prefs.contains("skip_recaps")) prefs.getBoolean("skip_recaps", false) else pc?.skipRecaps ?: false
    fun setSkipFillers(on: Boolean) { prefs.edit { putBoolean("skip_fillers", on) }; changed() }
    fun setSkipRecaps(on: Boolean) { prefs.edit { putBoolean("skip_recaps", on) }; changed() }

    /** A recap at the start / the next episode's preview after the ending are skipped without a press
     *  (else a Skip button shows): this device's choice once made, else the PC's "Skip by itself". */
    fun skipRecapPart(pc: LanguagePrefs?): Boolean = if (prefs.contains("skip_recap_part")) prefs.getBoolean("skip_recap_part", false) else pc?.skipRecap ?: false
    fun skipPreviewPart(pc: LanguagePrefs?): Boolean = if (prefs.contains("skip_preview_part")) prefs.getBoolean("skip_preview_part", false) else pc?.skipPreview ?: false
    fun setSkipRecapPart(on: Boolean) { prefs.edit { putBoolean("skip_recap_part", on) }; changed() }
    fun setSkipPreviewPart(on: Boolean) { prefs.edit { putBoolean("skip_preview_part", on) }; changed() }

    /** 0.72.0 (gap review G10): Away from home through Plex: "720", "480" or "off" (the plan's Q7: 720p by default). */
    var plexAway: String
        get() = prefs.getString("plex_away", io.github.patschgoo.anibox.player.PlexAway.DEFAULT)
            ?.takeIf { it in io.github.patschgoo.anibox.player.PlexAway.CHOICES } ?: io.github.patschgoo.anibox.player.PlexAway.DEFAULT
        set(v) { prefs.edit { putString("plex_away", v) }; changed() }

    /** Anime4K in the player: "off", "sharp", "soft" or "light" (0.26.0, like the PC's 1.50). */
    var upscale: String
        get() = prefs.getString("upscale", "off") ?: "off"
        set(v) { prefs.edit { putString("upscale", v) }; changed() }

    /** A second subtitle language shown at the top (0.28.0, like the PC's 1.52): a code like "en", "" = off. */
    var secondSubLang: String
        get() = prefs.getString("sub_second_lang", "") ?: ""
        set(v) { prefs.edit { putString("sub_second_lang", v) }; changed() }

    /** The one/two switch in the player's subtitle list (the language stays set). */
    var secondSubOn: Boolean
        get() = prefs.getBoolean("sub_second_on", true)
        set(v) { prefs.edit { putBoolean("sub_second_on", v) }; changed() }

    /** The subtitle look in the player (0.27.0, like the PC's 1.51): size, colour, background, position, font; "" = mpv's own. */
    var subLook: io.github.patschgoo.anibox.player.SubLook
        get() = io.github.patschgoo.anibox.player.SubLook(
            prefs.getString("sub_size", "") ?: "", prefs.getString("sub_colour", "") ?: "", prefs.getString("sub_back", "") ?: "",
            prefs.getString("sub_pos", "") ?: "", prefs.getString("sub_font", "") ?: "",
        )
        set(v) {
            val l = v.clean()
            prefs.edit {
                putString("sub_size", l.size); putString("sub_colour", l.colour); putString("sub_back", l.back)
                putString("sub_pos", l.pos); putString("sub_font", l.font)
            }
            changed()
        }

    /** Banners and episode pictures loaded from their web address (AniList, Kitsu, TMDB), like the PC window. */
    /** "Show this device to my other AniBox devices" (0.33.0): announce it on the home Wi-Fi while the app is open. */
    var showNearby: Boolean
        get() = prefs.getBoolean("show_nearby", true)
        set(v) {
            prefs.edit { putBoolean("show_nearby", v) }
            changed()
        }

    /** 0.46.0: what the other devices call this one ("" = Android's device name). Only for showing: the Shield's
     *  share host stays Android's own name. */
    var deviceName: String
        get() = prefs.getString("device_name", "").orEmpty()
        set(v) {
            prefs.edit { putString("device_name", io.github.patschgoo.anibox.net.LinkAsk.cleanText(v)) }
            changed()
        }

    /** 0.46.0 one-tap linking: "ask" (default) or "always" when another device asks to link. */
    var linkAccept: String
        get() = prefs.getString("link_accept", "ask").takeIf { it == "always" } ?: "ask"
        set(v) { prefs.edit { putString("link_accept", if (v == "always") "always" else "ask") }; changed() }

    /** "home" (default: only on a network marked as home) or "everywhere", for Always accept. */
    var linkAcceptWhere: String
        get() = prefs.getString("link_accept_where", "home").takeIf { it == "everywhere" } ?: "home"
        set(v) { prefs.edit { putString("link_accept_where", if (v == "everywhere") "everywhere" else "home") }; changed() }

    /** 0.55.0 (map I55): AniBoxes signed into the same Plex account link by themselves (data/PlexLinkRepo.kt). */
    var plexLinkOn: Boolean
        get() = prefs.getBoolean("plex_link_on", false)
        set(v) { prefs.edit { putBoolean("plex_link_on", v) }; changed() }

    /** 0.55.0: Always accept also takes a device on Tailscale (this device can't tell a shared-in one apart). */
    var linkTsHome: Boolean
        get() = prefs.getBoolean("link_ts_home", false)
        set(v) { prefs.edit { putBoolean("link_ts_home", v) }; changed() }

    /** The networks marked as home (net/HomeNet.kt names). */
    var linkHomeNets: List<String>
        get() = prefs.getString("link_home_nets", "").orEmpty().split('\n').filter { it.isNotBlank() }
        set(v) { prefs.edit { putString("link_home_nets", v.joinToString("\n")) }; changed() }

    /** 0.66.0 (risk check R5, HomeGate): when each home network was added (Unix seconds). */
    var homeNetAdded: Map<String, Long>
        get() = prefs.getString("home_net_added", "").orEmpty().split('\n').mapNotNull { l ->
            val i = l.lastIndexOf('='); if (i <= 0) null else l.substring(0, i) to (l.substring(i + 1).toLongOrNull() ?: 0L)
        }.toMap()
        set(v) { prefs.edit { putString("home_net_added", v.entries.joinToString("\n") { "${it.key}=${it.value}" }) } }

    /** 0.66.0: "Home for now" ends then (Unix seconds; 0 = off). */
    var homeForNowUntil: Long
        get() = prefs.getLong("home_for_now_until", 0L)
        set(v) { prefs.edit { putLong("home_for_now_until", v) } }

    /** 0.66.0: the first check after the update made the network of that moment home. */
    var homeGateSeeded: Boolean
        get() = prefs.getBoolean("home_gate_seeded", false)
        set(v) { prefs.edit { putBoolean("home_gate_seeded", v) } }

    /** A random id for this device on the home Wi-Fi (its pairing code comes from it). */
    /** Made once, under a lock, so two threads at the first start can't make two ids (security review #5). */
    val nearbyId: String
        get() = synchronized(idLock) {
            identity.getString("nearby_id", null) ?: java.util.UUID.randomUUID().toString().replace("-", "").take(16).also { id ->
                identity.edit(commit = true) { putString("nearby_id", id) }
            }
        }

    private val idLock = Any()

    /**
     * Security review #2: the pairing code lives only while "Link a phone or PC" is open (net/Nearby.kt keeps it in
     * memory, a new one each time). 0.35 kept one code for good in these settings: forgotten here.
     */
    fun forgetOldPairCode() {
        if (prefs.contains("pair_secret") || prefs.contains("pair_salt")) prefs.edit { remove("pair_secret"); remove("pair_salt") }
    }

    var onlinePictures: Boolean
        get() = prefs.getBoolean("online_pictures", true)
        set(v) {
            prefs.edit { putBoolean("online_pictures", v) }
            changed()
        }

    var hardwareDecoding: Boolean
        get() = prefs.getBoolean("hwdec", true)
        set(v) {
            prefs.edit { putBoolean("hwdec", v) }
            changed()
        }

    /** 0.75.0: seconds one press of back/forward jumps (the PC's "skip_seconds"; 5, 10, 15, 30 or 60). */
    var skipSeconds: Int
        get() = io.github.patschgoo.anibox.player.PlayerKeys.cleanJump(prefs.getInt("skip_seconds", 10))
        set(v) {
            prefs.edit { putInt("skip_seconds", io.github.patschgoo.anibox.player.PlayerKeys.cleanJump(v)) }
            changed()
        }

    /** 0.74.0: a small picture over the bar while dragging it (SeekPreview). On by default. */
    var seekPreviews: Boolean
        get() = prefs.getBoolean("seek_previews", true)
        set(v) {
            prefs.edit { putBoolean("seek_previews", v) }
            changed()
        }

    /**
     * 0.77.0 (risk check R10): debug info, device tests and full tests leave a copy in the Sync folder (which linked
     * devices read, so the PC's "Test report from all devices" holds this device too) only while this is on. Off by
     * default: reports and the show names in them stay on this device.
     */
    var shareReports: Boolean
        get() = prefs.getBoolean("share_reports", false)
        set(v) {
            prefs.edit { putBoolean("share_reports", v) }
            changed()
        }

    /** 0.74.0: Even loudness in AniBox's player (MpvPlayer.soundOptions). Off by default, like the PC. */
    var evenLoudness: Boolean
        get() = prefs.getBoolean("even_loudness", false)
        set(v) {
            prefs.edit { putBoolean("even_loudness", v) }
            changed()
        }

    /**
     * 0.74.0: casting to a Chromecast without CastApp: styled subtitles (ASS) and those inside the file are burned
     * into the picture (like the PC's cast_burn_subs "styled"). Off: plain text in AniBox's look instead.
     */
    var castBurn: Boolean
        get() = prefs.getBoolean("cast_burn", true)
        set(v) {
            prefs.edit { putBoolean("cast_burn", v) }
            changed()
        }

    /** 0.74.0: Dolby/DTS passthrough over HDMI (MpvPlayer.PASSTHROUGH). Off by default: without a TV or amplifier that takes it, there's no sound. */
    var passthrough: Boolean
        get() = prefs.getBoolean("passthrough", false)
        set(v) {
            prefs.edit { putBoolean("passthrough", v) }
            changed()
        }

    /** 0.35.0: the TV switches to the video's frame rate (24 Hz for anime) while it plays. Off by default. */
    var matchFrameRate: Boolean
        get() = prefs.getBoolean("match_frame_rate", false)
        set(v) {
            prefs.edit { putBoolean("match_frame_rate", v) }
            changed()
        }

    // -- Labs, spoiler-free mode, subtitle timing (0.35.0, like the PC's 1.63) --------------------------------

    /** Labs (newer features) on this device: "" = as on the PC (on when it doesn't say), "on" or "off". */
    var labsMode: String
        get() = prefs.getString("labs", "")?.takeIf { it in setOf("on", "off") } ?: ""
        set(v) { prefs.edit { putString("labs", v.takeIf { it in setOf("on", "off") } ?: "") }; changed() }

    /** Spoiler-free mode on this device: "" = as on the PC, "on" or "off". */
    var spoilerMode: String
        get() = prefs.getString("spoiler_free", "")?.takeIf { it in setOf("on", "off") } ?: ""
        set(v) { prefs.edit { putString("spoiler_free", v.takeIf { it in setOf("on", "off") } ?: "") }; changed() }

    /** Labs in use: this device's choice, else the PC's ([LanguagePrefs.labs]). Off hides the newer features' buttons. */
    fun labsOn(pc: LanguagePrefs?): Boolean = io.github.patschgoo.anibox.library.Spoilers.pick(labsMode, pc?.labs ?: true)

    /** Spoiler-free mode in use (only while Labs is on). */
    fun spoilerFree(pc: LanguagePrefs?): Boolean =
        labsOn(pc) && io.github.patschgoo.anibox.library.Spoilers.pick(spoilerMode, pc?.spoilerFree ?: false)

    /** The subtitle timing set on this device for a show (seconds), or null: then the PC's. */
    fun subDelay(showId: String): Double? {
        val o = json("sub_delays")
        return if (o.has(showId)) io.github.patschgoo.anibox.library.SubDelay.clean(o.optDouble(showId, 0.0)) else null
    }

    /** Keeps this device's timing for a show (0 too: "on time" then wins over the PC's). */
    fun setSubDelay(showId: String, seconds: Double) {
        val o = json("sub_delays")
        o.put(showId, io.github.patschgoo.anibox.library.SubDelay.clean(seconds))
        prefs.edit { putString("sub_delays", o.toString()) }
    }

    // -- this device keeps the library (the Shield as home base) ------------------------------------------

    /** On: this device reads its own drives and writes library.json itself (Settings → "This Shield keeps the library"). */
    /** 0.86.0 (kids lock, round 2 pick 1 A): this device always starts as this kids profile ("" = Who's watching?, as
     *  before); grown-ups show only after holding OK / a long press on Who's watching, then with a grown-up's PIN. */
    var startAs: String
        get() = prefs.getString("start_as", "") ?: ""
        set(v) {
            prefs.edit { putString("start_as", v) }
            changed()
        }

    /** "Who's watching?" when the app starts and there's more than one profile. */
    var askWho: Boolean
        get() = prefs.getBoolean("ask_who", true)
        set(v) {
            prefs.edit { putBoolean("ask_who", v) }
        }

    var homeBase: Boolean
        get() = prefs.getBoolean("home_base", false)
        set(v) {
            prefs.edit { putBoolean("home_base", v) }
            changed()
        }

    /** The library folders picked on this device's drives. */
    var homePicks: List<io.github.patschgoo.anibox.home.LibraryPick>
        get() = try {
            val a = org.json.JSONArray(prefs.getString("home_picks", "[]") ?: "[]")
            (0 until a.length()).mapNotNull { i ->
                val o = a.optJSONObject(i) ?: return@mapNotNull null
                val path = o.optString("path")
                if (path.isEmpty()) null else io.github.patschgoo.anibox.home.LibraryPick(
                    path, o.optString("name").ifEmpty { java.io.File(path).name }, o.optString("kind", "auto"), o.optString("lang", "original"),
                    if (o.optString("shows") == "all") "all" else "folders",
                )
            }
        } catch (_: JSONException) {
            emptyList()
        }
        set(v) {
            if (!prefs.contains("shared_with")) sharedWith // 0.68.0: the libraries from before start at "devices", not the new ones
            val a = org.json.JSONArray()
            v.forEach { a.put(JSONObject().put("path", it.path).put("name", it.name).put("kind", it.kind).put("lang", it.lang).put("shows", it.shows)) }
            prefs.edit { putString("home_picks", a.toString()) }
            changed()
        }

    /**
     * 0.61.2: when this device's library run began, 0 once it ended. Still set at the next start = AniBox closed during
     * the run (the Shield froze while scanning and every start scanned again), so it isn't started again by itself.
     */
    var homeRunOpen: Long
        get() = prefs.getLong("home_run_open", 0)
        set(v) { prefs.edit(commit = true) { putLong("home_run_open", v) } }

    /** When this device last read its drives (ms), and what came of it (one line, for Settings). */
    var homeLastRun: Long
        get() = prefs.getLong("home_last", 0)
        set(v) {
            prefs.edit { putLong("home_last", v) }
            changed()
        }

    var homeLastResult: String
        get() = prefs.getString("home_result", "") ?: ""
        set(v) {
            prefs.edit { putString("home_result", v) }
            changed()
        }

    /** Updates: when the app last looked for a new version (ms), and the newest one it saw. */
    var updateChecked: Long
        get() = prefs.getLong("update_checked", 0)
        set(v) = prefs.edit { putLong("update_checked", v) }

    var updateSeen: String
        get() = prefs.getString("update_seen", "") ?: ""
        set(v) {
            prefs.edit { putString("update_seen", v) }
            changed()
        }

    /** 0.83.0: download and install updates by themselves (on unless switched off). */
    var autoUpdate: Boolean
        get() = prefs.getBoolean("auto_update", true)
        set(v) = prefs.edit { putBoolean("auto_update", v) }

    /**
     * Decision 1 A (audit PROD-002): when the Device test (10 steps) was opened here (Unix s, 0: never) and when it
     * ended (dt10 answered or Resume updates; 0: still running). While it runs automatic updates wait; [autoUpdate]
     * keeps the user's own choice.
     */
    var deviceTestSince: Long
        get() = prefs.getLong("device_test_since", 0L)
        set(v) = prefs.edit { putLong("device_test_since", v) }

    var deviceTestEnded: Long
        get() = prefs.getLong("device_test_ended", 0L)
        set(v) = prefs.edit { putLong("device_test_ended", v) }

    val deviceTestPaused: Boolean get() = deviceTestSince > 0L && deviceTestEnded == 0L

    /** 0.83.0: the version handed to Android by the automatic update (UpdatedReceiver says so once it runs). */
    var updateAutoPending: String
        get() = prefs.getString("update_auto_pending", "") ?: ""
        set(v) = prefs.edit(commit = true) { putString("update_auto_pending", v) }

    var updateAutoDone: String
        get() = prefs.getString("update_auto_done", "") ?: ""
        set(v) = prefs.edit { putString("update_auto_done", v) }

    /** 0.83.0, Android 11 and older: when the update was last offered with Android's Install button, and which one. */
    var updateAskedAt: Long
        get() = prefs.getLong("update_asked_at", 0)
        set(v) = prefs.edit { putLong("update_asked_at", v) }

    var updateAskedFor: String
        get() = prefs.getString("update_asked_for", "") ?: ""
        set(v) = prefs.edit { putString("update_asked_for", v) }

    data class Effective(val audio: List<String>, val subs: List<String>, val mode: String)

    /** The languages in use: your own, else the PC's, else AniBox's defaults. */
    fun effectiveLanguages(pc: LanguagePrefs?): Effective {
        val audio = Languages.clean(audioLangs).ifEmpty { pc?.audioLangs?.let { Languages.clean(it.joinToString(",")) }.orEmpty() }
            .ifEmpty { DEFAULT_AUDIO }
        val subs = Languages.clean(subLangs).ifEmpty { pc?.subLangs?.let { Languages.clean(it.joinToString(",")) }.orEmpty() }
            .ifEmpty { DEFAULT_SUBS }
        val mode = subsMode.ifEmpty { pc?.subs ?: "auto" }
        return Effective(audio, subs, mode)
    }

    /** The audio/subtitle language you last picked for a show on this phone. */
    fun showLanguage(showId: String): ShowLanguage {
        val e = json("show_langs").optJSONObject(showId) ?: return ShowLanguage()
        return ShowLanguage(e.optString("audio", ""), e.optString("sub", ""))
    }

    fun setShowLanguage(showId: String, audio: String? = null, sub: String? = null) {
        val o = json("show_langs")
        val e = o.optJSONObject(showId) ?: JSONObject()
        audio?.let { e.put("audio", it) }
        sub?.let { e.put("sub", it) }
        o.put(showId, e)
        prefs.edit { putString("show_langs", o.toString()) }
    }

    /** How the app looks for a profile on this device (0.30.0), or null: then the PC's choice for that profile. */
    fun look(profile: String): LookPrefs? {
        val e = json("looks").optJSONObject(profile) ?: return null
        return LookPrefs(
            e.optString("theme").takeIf { it in LookPrefs.THEMES } ?: "dark",
            e.optString("text").takeIf { it in LookPrefs.TEXTS } ?: "normal",
            e.optBoolean("simple"),
        )
    }

    fun setLook(profile: String, l: LookPrefs) {
        val o = json("looks")
        o.put(profile, JSONObject().put("theme", l.theme).put("text", l.text).put("simple", l.simple))
        prefs.edit { putString("looks", o.toString()) }
        changed()
    }

    private fun json(name: String): JSONObject = try {
        JSONObject(prefs.getString(name, "{}") ?: "{}")
    } catch (_: JSONException) {
        JSONObject()
    }

    companion object {
        val DEFAULT_AUDIO = listOf("jpn", "ger", "eng")
        val DEFAULT_SUBS = listOf("ger", "eng")

        /** Kept in "identity", never in a backup: this device's Nearby id and its Share my files key. */
        val IDENTITY_KEYS = listOf("nearby_id", "share_key")
    }
}

/** Light or dark ("system" follows Android), text size and Simple mode (the PC's Look panel, 1.50). */
data class LookPrefs(val theme: String = "dark", val text: String = "normal", val simple: Boolean = false) {
    companion object {
        val THEMES = listOf("dark", "light", "system")
        val TEXTS = listOf("normal", "large", "larger")
    }
}
