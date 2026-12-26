package io.github.patschgoo.anibox.sync

import io.github.patschgoo.anibox.net.Reach
import org.json.JSONException
import org.json.JSONObject

/** library.json (format 1), as AniBox on the PC writes it (app/anibox/routes_phonesync.py `_ps_library`). */
data class Library(
    val format: Int,
    val version: String,
    val generated: Double,
    val pc: String,
    val libraries: List<LibrarySection>,
    val shares: List<ShareInfo>,
    val prefs: LanguagePrefs?,
    val shows: List<Show>,
    /** Who's watching (profiles without a PIN on the PC). Empty from an older PC. */
    val profiles: List<ProfileInfo> = emptyList(),
    /** How many profiles the PC left out because they have a PIN (the phone can't ask for one). */
    val profilesLeftOut: Int = 0,
    /** Profiles with a PIN (PC 1.40.0 on): this app asks for the PIN before it shows their shows. */
    val pinProfiles: List<ProfileInfo> = emptyList(),
    /** How far the PC read each device's decisions journal (bytes): what comes after is shown on top. */
    val decisionsRead: Map<String, Long> = emptyMap(),
    /** The public Client IDs of your own MyAnimeList/AniList apps (from the PC), for signing in on this device. */
    val listClients: Map<String, String> = emptyMap(),
    /** The PC marks episodes locked by hand (1.41.1 on); before that this device can't know them. */
    val episodeLocks: Boolean = false,
    /** Your collections from the PC (1.41.2 on), their shows in order. */
    val collections: List<CollectionInfo> = emptyList(),
    /** Your own TV channels from the PC (1.41.3 on), each with the PC's schedule as it was then. */
    val channels: List<ChannelInfo> = emptyList(),
    /** Your channel clips for breaks (PC 1.48 on), copied into the sync folder's clips/. */
    val clips: List<io.github.patschgoo.anibox.extras.ChClip> = emptyList(),
    /** Chapter starts (seconds) the PC knows for episodes that get a break inside. */
    val chapters: Map<String, List<Double>> = emptyMap(),
    /** The PC's Where to watch picks (PC 1.49.1 on), used here until you pick your own. */
    val watch: WatchPrefs? = null,
    /** Devices that give out their own files (PC 1.64 on, and the phones' hosts files): their address and key. */
    val hosts: List<HostInfo> = emptyList(),
    /** 0.60.1: the device that wrote this library.json (the PC's name, or the Shield/phone that keeps the library); "" = [pc]. */
    val madeOn: String = "",
    /** 0.66.0: lower-case names of devices that left the link: their episodes show greyed out ([GoneDevices]). */
    val gone: Set<String> = emptySet(),
    /** 0.86.0 (PC 1.112): the PIN hashes of every grown-up profile, so leaving a kids profile asks for one of them even
     *  when the PC offers no PIN profiles to this device. */
    val grownupPins: List<String> = emptyList(),
    /** The grown-up profile each of [grownupPins] belongs to, in the same order (PC 1.112). */
    val grownupPinIds: List<String> = emptyList(),
) {
    /** Every profile this app may offer: without a PIN, then with one. */
    val allProfiles: List<ProfileInfo> get() = profiles + pinProfiles.filter { p -> profiles.none { it.id == p.id } }

    /** What [profile] may see: a kids profile only its shows, everyone else everything. */
    fun forProfile(profile: ProfileInfo?): Library = when {
        profile == null && (profilesLeftOut > 0 || pinProfiles.isNotEmpty()) -> copy(shows = emptyList()) // every profile has a PIN: show nothing
        profile == null -> this
        profile.shows == null && profile.hidden.isEmpty() -> this
        // hidden from a kids profile on the phone (0.30.0) counts at once, before the PC has read it
        // INT-002: a show the PC's list doesn't name (found here after the PC's export) by the profile's own limits
        else -> copy(shows = shows.filter {
            (profile.shows == null || it.id in profile.shows || (profile.rule?.allows(it) == true && it.id !in profile.locked)) &&
                it.id !in profile.hidden
        })
    }

    /**
     * Who watches on this device: the saved profile while the PC still offers it; otherwise the most limited one
     * (a kids profile first), never everything for a profile the PC no longer lists. Null: no profiles at all
     * (an older PC: everyone is "main"), or every profile has a PIN.
     */
    fun pickProfile(saved: String, unlocked: Set<String> = emptySet()): ProfileInfo? {
        val all = allProfiles
        if (all.isEmpty()) return null
        all.firstOrNull { ProgressStore.sameProfile(it.id, saved) && (!it.hasPin || it.id in unlocked) }?.let { return it }
        return profiles.firstOrNull { it.kids } ?: profiles.firstOrNull()
    }

    private val showsById: Map<String, Show> by lazy { shows.associateBy { it.id } }
    private val sharesById: Map<String, ShareInfo> by lazy { shares.associateBy { it.id } }
    private val episodeIndex: Map<String, Pair<Show, Int>> by lazy {
        val m = HashMap<String, Pair<Show, Int>>()
        for (s in shows) s.episodes.forEachIndexed { i, e -> m[e.key] = s to i }
        m
    }

    fun show(id: String): Show? = showsById[id]
    fun share(id: String?): ShareInfo? = id?.let { sharesById[it] }
    fun episode(key: String): Pair<Show, Int>? = episodeIndex[key]

    /** True when the phone can open the episode: on a share this library lists (not "only on the PC"). */
    fun playable(e: Episode): Boolean = !e.local && e.path.isNotEmpty() && share(e.share)?.let { it.host.trim().lowercase() !in gone } == true

    private val hostsById: Map<String, HostInfo> by lazy { hosts.associateBy { it.id } }

    /** The device that gives out [e] itself (Share my files), when it says it does. */
    fun hosted(e: Episode): HostInfo? = e.host?.let { hostsById[it] }?.takeIf { it.on && it.key.isNotEmpty() && it.name.trim().lowercase() !in gone }

    /** 0.66.0: the device an episode comes from (lower case: its share's host or the device that gives it out), or "". */
    fun sourceOf(e: Episode): String =
        e.host?.let { hostsById[it]?.name }?.trim()?.lowercase()?.ifEmpty { null } ?: share(e.share)?.host?.trim()?.lowercase().orEmpty()

    /** [playable] or given out by its own device: what the screens and the player may offer. Casting, channels
     *  and downloads still need [playable] (a file on a share). */
    fun canPlay(e: Episode): Boolean = playable(e) || hosted(e) != null

    fun kindOf(library: String): String = libraries.firstOrNull { it.name == library }?.kind ?: ""
}

/**
 * INT-002 (PC 1.111 on): a kids profile's limits as the PC has them, for shows its "shows" list doesn't name (the
 * Shield's own, found after the PC's export). Only in [libraries] (empty = every library); with [hideAdult] only a
 * show without a MyAnimeList match, because whether an anime is adult is known on the PC only. Never wider than the
 * PC: a show the PC left out for its library or as adult is left out here too.
 */
data class KidsRule(val libraries: Set<String>, val hideAdult: Boolean,
                    /** 0.86.0 (PC 1.112): an age limit; this device can't tell a show's rating, so then only [allowed] ones. */
                    val maxRating: String = "", val allowed: Set<String> = emptySet()) {
    fun allows(show: Show): Boolean =
        if (maxRating.isNotEmpty()) show.id in allowed
        else (libraries.isEmpty() || show.library in libraries) && (!hideAdult || show.malId.isNullOrEmpty())
}

/** A profile from the PC. [shows]: the only shows a kids profile may see (null: no limit). */
data class ProfileInfo(
    val id: String, val name: String, val emoji: String = "", val kids: Boolean = false, val shows: Set<String>? = null,
    /** The PC's salted hash of the PIN ("pbkdf2_sha256$…"), "" = no PIN. */
    val pin: String = "",
    /** How it looks (PC 1.56 on; null from an older PC). */
    val look: ProfileLook? = null,
    /** Shows hidden from this kids profile (PC 1.56 on). */
    val hidden: Set<String> = emptySet(),
    /** Its limits for shows [shows] doesn't name (PC 1.111 on; null from an older PC: only [shows]). */
    val rule: KidsRule? = null,
    /** 0.86.0 (PC 1.112), kids profiles only: bedtime ("HH:MM", "" = none) and the daily limit in minutes (0 = none). */
    val bedtime: String = "",
    val dailyMinutes: Int = 0,
    /** What this profile watched on the PC on [pcDay] (seconds), for the daily limit on every device. */
    val pcDay: String = "",
    val pcSeconds: Double = 0.0,
    /** Shows this kids profile may ask a grown-up for (PC 1.112; never adult anime, never hidden by hand). */
    val locked: Set<String> = emptySet(),
) {
    val hasPin: Boolean get() = pin.isNotEmpty()
    val label: String get() = listOf(emoji, name).filter { it.isNotEmpty() }.joinToString(" ")
}

/**
 * How a profile looks (the PC's 1.55 profile page): its [color] ("#RRGGBB"), the [frame] round its avatar (color,
 * gold, frost, none), its [banner] (color, aurora, ice, night, ember, sakura, picture), whether the app takes its
 * colour ([tint]), the pictures (names in the sync folder's posters/, "" = none), the light/dark, text size and
 * Simple mode it picked on the PC ([theme], [text], [simple]) and since when it watches ([since], unix seconds).
 */
data class ProfileLook(
    val color: String = "", val frame: String = "color", val banner: String = "color", val tint: Boolean = true,
    val photo: String = "", val bannerPicture: String = "",
    val theme: String = "dark", val text: String = "normal", val simple: Boolean = false, val since: Double = 0.0,
)

/** A library as the PC shows it: [kind] is "anime", "series", "movies", "homevideo" or "documentary". */
/** [shows]: "all" when every video folder of the library is its own show (the PC's "Shows" column), else "folders". */
data class LibrarySection(val name: String, val kind: String, val shows: String = "folders")

/** A collection made on the PC; [pinned] = shown on Home. */
/** A channel from the PC and the schedule the PC had for it (null: none yet). */
data class ChannelInfo(val def: io.github.patschgoo.anibox.extras.ChannelDef, val playout: io.github.patschgoo.anibox.extras.ChState?)

/** [kind] "hand" (picked by hand: the phone may change it) or "smart" (fills itself on the PC). */
data class CollectionInfo(val id: String, val name: String, val pinned: Boolean, val shows: List<String>, val kind: String = "hand") {
    val byHand: Boolean get() = kind != "smart"
}

/**
 * A share the episodes are on; [address] is the host's home-network IPv4 address as the PC (or the
 * Shield itself) found it, [tailscale] its Tailscale address (both optional).
 */
data class ShareInfo(val id: String, val host: String, val share: String, val address: String = "", val tailscale: String = "")

/**
 * A device that gives out its own files (Share my files, 1.64 / 0.36.0): the PC or a phone. Asked at
 * `http://<address or tailscale>:<port>/anibox/file?id=<ref>&k=<key>`; [on] false = its switch is off.
 */
data class HostInfo(
    val id: String, val name: String, val kind: String, val address: String, val tailscale: String,
    val port: Int, val key: String, val on: Boolean,
)

/** Where to watch as set on the PC: [country] "" = the device's own; [services] TMDB's provider numbers. */
data class WatchPrefs(val on: Boolean, val country: String, val services: List<Int>, val onlyMine: Boolean, val paid: Boolean,
                      /** PC 1.67: YouTube always shown (free official channels, rent and buy). */
                      val youtube: Boolean = true)

/** The PC's preferred languages (codes as mpv takes them) and subtitle mode "auto" | "on" | "off"; since PC 1.63
 *  also its spoiler-free mode and its Labs switch (defaults for this device's own choice). */
data class LanguagePrefs(
    val audioLangs: List<String>,
    val subLangs: List<String>,
    val subs: String,
    val spoilerFree: Boolean = false,
    val labs: Boolean = true,
    /** The PC's "Skip filler episodes" / "Skip recap episodes" and its recap/preview parts set to "Skip by itself". */
    val skipFillers: Boolean = false,
    val skipRecaps: Boolean = false,
    val skipRecap: Boolean = false,
    val skipPreview: Boolean = false,
    /** Review LOGIC-010: the PC's "Counts as watched at" (0.5 to 1.0), null in a library.json from before it. */
    val watchedAt: Double? = null,
    /** The PC that set [watchedAt] (Settings → Watching shows it read-only). */
    val watchedAtOn: String = "",
)

data class Show(
    val id: String,
    val library: String,
    val folder: String,
    val title: String,
    val originalTitle: String = "",
    val englishTitle: String = "",
    val sortTitle: String = "",
    val malId: String? = null,
    val anilistId: String? = null,
    /** MyAnimeList's type as the PC has it ("TV", "MOVIE", "OVA" …) or the own info's kind. */
    val type: String = "",
    /** "anime", "series", "movie", "homevideo" or "documentary" (PC 1.88). */
    val kind: String = "",
    /** For anime: tv, movie, ova, special, ona, music (lower case); for a documentary "movie" or "tv"; else "". */
    val atype: String = "",
    val year: Int? = null,
    /** A home video's date ("2019-07-14" or "2019", PC 1.88), else "". */
    val date: String = "",
    val description: String = "",
    val genres: List<String> = emptyList(),
    val studio: String = "",
    val poster: String = "",
    /** MyAnimeList's length of one episode in seconds, if known. */
    val episodeLength: Double? = null,
    /** AniList's wide picture (https), or "". */
    val banner: String = "",
    /** Sound and subtitle languages ("ja", "de" …) and the PC's badges ("DUB DE", "SUB DE·EN"). */
    val audio: List<String> = emptyList(),
    val subs: List<String> = emptyList(),
    val badges: List<String> = emptyList(),
    /** Subtitles some TVs can't show (ASS, PGS, VobSub). */
    val subWarn: Boolean = false,
    /** The PC's "Plays on the TV?" check: "plex"/"castapp" -> "ok", "slow", "convert" … (only what was checked). */
    val tv: Map<String, String> = emptyMap(),
    /** "open", "semi" or "locked": the app never changes files; a lock picked here goes to the PC as a decision. */
    val lock: String = "open",
    /** The match is by hand or sure (the folder name is the entry's title). */
    val certain: Boolean = false,
    val manual: Boolean = false,
    /** Changes to this show need a separate yes (Ask first). */
    val ask: Boolean = false,
    /** The PC's Review pile: needs, new, nomatch, later, approved, locked ("" = not told). */
    val review: String = "",
    /** "home": this device found the show itself (no PC has it yet). */
    val by: String = "",
    /** The PC's TMDB entry for Where to watch, "tv:1234" or "movie:99" ("" = not known there). */
    val tmdb: String = "",
    /** The show's own title language ("original", "english", "german"; "" = its library's). */
    val titlePick: String = "",
    /** Its title in each language (PC 1.56 on; "" where there is none), the library's language, and whether
     * your own typed title wins over every pick. */
    val titles: Map<String, String> = emptyMap(),
    val libraryLang: String = "original",
    val ownTitle: Boolean = false,
    val episodes: List<Episode> = emptyList(),
    /** Openings and endings without credits, trailers, bonus videos (PC 1.66 / [io.github.patschgoo.anibox.home.Extras]):
     *  played like an episode, never counted, saved or sent to MyAnimeList. [Episode.extraKind] says which. */
    val extras: List<Episode> = emptyList(),
    /** PC 1.67: the show's official online extras (YouTube videos); [OnlineExtra.missing] when not in the folder. */
    val onlineExtras: List<OnlineExtra> = emptyList(),
    /** The subtitle timing the PC keeps for this show (seconds, + = later; 0 = none), PC 1.63 on. */
    val subDelay: Double = 0.0,
    /** 0.63.0: where this device found a series or film without MyAnimeList ("tvmaze:501", "wikidata:Q901"), else "". */
    val other: String = "",
)

/** A trailer, PV or creditless opening/ending on YouTube (an 11-character video id). */
data class OnlineExtra(val kind: String, val label: String, val id: String, val missing: Boolean = false) {
    val url: String get() = "https://www.youtube.com/watch?v=$id"
}

/** An opening ("opening") or ending ("ending") from the PC, in seconds; in the player also "recap" and "preview". */
data class SkipMark(val kind: String, val start: Double, val end: Double)

data class Episode(
    /** `<library>\<show folder>\<file>` (backslashes), the same key as on the PC. */
    val key: String,
    val file: String,
    val season: Int? = null,
    val number: Double? = null,
    val label: String = "",
    val title: String = "",
    /** Seconds, as AniBox measured it (null when unknown). */
    val duration: Double? = null,
    /** Id from [Library.shares] and the path inside that share (forward slashes). */
    val share: String? = null,
    val path: String = "",
    /** Only on the PC (a local drive there): the phone can't play it. */
    val local: Boolean = false,
    val plot: String = "",
    /** An episode picture (https), or "". */
    val image: String = "",
    /** Openings/endings the PC found by sound. */
    val skip: List<SkipMark> = emptyList(),
    /** Locked by hand on the PC: no info file is written for it. */
    val locked: Boolean = false,
    /** MyAnimeList marks it as filler / as a recap (the PC's fillers.py; only sent when set). */
    val filler: Boolean = false,
    val recap: Boolean = false,
    /** Given out by this device itself ([Library.hosts]): its id, the id to ask it for, and the subtitle files
     *  next to it there (names). */
    val host: String? = null,
    val hostRef: String = "",
    val subFiles: List<String> = emptyList(),
    /** Only on [Show.extras]: "op", "ed", "trailer" or "bonus". */
    val extraKind: String = "",
) {
    val fileName: String get() = file.substringAfterLast('/')
}

sealed class LibraryResult {
    data class Ok(val library: Library) : LibraryResult()

    /** library.json is newer than this app understands. */
    data class TooNew(val format: Int) : LibraryResult()
    data class Broken(val reason: String) : LibraryResult()
}

object LibraryParser {
    /**
     * DATA-008: the newest library.json format this app reads. 2 = a show carries "only" (a device keeps it to
     * itself): an app that didn't know the mark would list those shows, so older apps answer "update the app"
     * ([LibraryResult.TooNew]) instead. Files without such shows stay format 1 ([formatFor]).
     */
    const val FORMAT = 2

    /** DATA-008: the format a library.json needs: 2 when any show is marked "only", else 1. */
    fun formatFor(shows: Iterable<JSONObject>): Int = if (shows.any { it.optString("only").isNotEmpty() }) 2 else 1
    private val posterName = Regex("^[A-Za-z0-9._-]{1,120}$")
    /** A subtitle file's plain name next to a hosted episode (no folders). */
    private val subName = Regex("^[^/\\\\]{1,200}\\.(srt|ass|ssa|vtt|sub|idx|sup)$", RegexOption.IGNORE_CASE)

    /**
     * 0.68.0 ("Shared with", [SharedWith]): this device's id ("dev-…", Share my files' id). Shows another device
     * keeps to itself (`"only"` naming that device) are left out; empty = keep every show (tests, before start-up).
     */
    @Volatile var selfId: String = ""

    fun parse(text: String): LibraryResult {
        val root = try {
            JSONObject(text.removePrefix("\uFEFF"))
        } catch (e: JSONException) {
            return LibraryResult.Broken("library.json can't be read (${e.message?.take(80)}).")
        }
        val format = root.int("format") ?: return LibraryResult.Broken("library.json has no format number.")
        if (format > FORMAT) return LibraryResult.TooNew(format)
        if (format < 1) return LibraryResult.Broken("library.json has an unknown format ($format).")
        val shares = root.arr("shares").objects().mapNotNull { s ->
            val id = s.str("id")
            if (id.isEmpty()) {
                null
            } else {
                val given = listOf(s.str("address"), s.str("tailscale")).filter { QrCode.isIpv4(it) }
                ShareInfo(
                    id, s.str("host"), s.str("share"),
                    given.firstOrNull { !Reach.isTailscale(it) } ?: "", given.firstOrNull { Reach.isTailscale(it) } ?: "",
                )
            }
        }
        val prefs = root.obj("prefs")?.let { p ->
            LanguagePrefs(
                audioLangs = p.arr("audioLangs").strings().map { it.trim().lowercase() }.filter { it.isNotEmpty() },
                subLangs = p.arr("subLangs").strings().map { it.trim().lowercase() }.filter { it.isNotEmpty() },
                subs = p.str("subs").takeIf { it in setOf("auto", "on", "off") } ?: "auto",
                spoilerFree = p.optBoolean("spoilerFree", false),
                labs = p.optBoolean("labs", true),
                skipFillers = p.optBoolean("skipFillers", false),
                skipRecaps = p.optBoolean("skipRecaps", false),
                skipRecap = p.optBoolean("skipRecap", false),
                skipPreview = p.optBoolean("skipPreview", false),
                watchedAt = p.optInt("watchedAt", 0).takeIf { it in 50..100 }?.let { it / 100.0 },
                watchedAtOn = p.str("watchedAtOn").take(60),
            )
        }
        val self = selfId
        // 0.78.0 / PC 1.107: a show another device's AniBox put in (an older PC that reached the Shield's drives with
        // their password) whose folder that device keeps to itself is left out too
        val private = SharedWith.privateFolders(root, self)
        val shareNames = if (private.isEmpty()) emptyMap() else SharedWith.shareNames(root)
        val shows = root.arr("shows").objects().mapNotNull { o ->
            if (SharedWith.hidden(o.str("only"), self) || SharedWith.inPrivate(o, shareNames, private)) null else parseShow(o)
        }
        return LibraryResult.Ok(
            Library(
                format = format,
                version = root.str("version"),
                generated = root.num("generated") ?: 0.0,
                pc = root.str("pc"),
                madeOn = if (root.str("app") == "AniBox for Android") root.obj("home")?.str("device")?.ifEmpty { null } ?: root.str("pc") else root.str("pc"),
                libraries = root.arr("libraries").objects().mapNotNull { l ->
                    l.str("name").takeIf { it.isNotEmpty() }?.let { LibrarySection(it, l.str("kind"), if (l.str("shows") == "all") "all" else "folders") }
                },
                shares = shares,
                hosts = root.arr("hosts").objects().mapNotNull { hostInfo(it) },
                prefs = prefs,
                shows = shows,
                profilesLeftOut = (root.num("profilesLeftOut") ?: 0.0).toInt().coerceAtLeast(0),
                profiles = profiles(root.arr("profiles"), pin = false),
                pinProfiles = profiles(root.arr("pinProfiles"), pin = true),
                grownupPins = root.arr("grownupPins").strings().take(12).let { l -> l.filter { Pin.looksRight(it) } },
                grownupPinIds = root.arr("grownupPins").strings().take(12).let { l ->
                    val ids = root.arr("grownupPinIds").strings()
                    l.indices.filter { Pin.looksRight(l[it]) }.map { ids.getOrElse(it) { "" } }
                },
                decisionsRead = root.obj("decisionsRead")?.let { r ->
                    r.keys().asSequence().associateWith { r.optLong(it, 0L) }
                } ?: emptyMap(),
                listClients = root.obj("lists")?.let { r ->
                    listOf("malClientId", "anilistClientId").associateWith { r.optString(it).trim().take(200) }.filterValues { it.isNotEmpty() }
                } ?: emptyMap(),
                episodeLocks = root.bool("episodeLocks"),
                collections = root.arr("collections").objects().mapNotNull { c ->
                    val id = c.str("id")
                    if (id.isEmpty()) null else CollectionInfo(id, c.str("name").ifEmpty { id }.take(120), c.bool("pinned"), c.arr("shows").strings(),
                        c.str("kind").takeIf { it == "smart" } ?: "hand")
                },
                channels = root.arr("channels").objects().mapNotNull { c ->
                    io.github.patschgoo.anibox.extras.Channels.parse(c)?.let { d ->
                        ChannelInfo(d, c.obj("playout")?.let { p -> try { io.github.patschgoo.anibox.extras.Channels.stateFromJson(p) } catch (_: Exception) { null } })
                    }
                }.distinctBy { it.def.id }.sortedBy { it.def.number },
                clips = root.arr("clips").objects().mapNotNull { c ->
                    val id = c.str("id")
                    val file = c.str("file")
                    if (!Regex("[0-9a-f]{12}").matches(id) || !Regex("[0-9a-f]{12}-[0-9a-f]{8}\\.[a-z0-9]{1,5}").matches(file)) null
                    else io.github.patschgoo.anibox.extras.ChClip(id, c.str("kind"), c.optDouble("seconds", 0.0).takeIf { it.isFinite() } ?: 0.0, file, c.bool("picture"))
                },
                watch = root.obj("watch")?.let { w ->
                    WatchPrefs(
                        w.bool("on"), w.str("country").uppercase().takeIf { Regex("[A-Z]{2}").matches(it) } ?: "",
                        w.arr("services")?.let { a -> (0 until a.length()).mapNotNull { i -> a.optInt(i, -1).takeIf { it > 0 } } }.orEmpty().take(300),
                        if (w.has("onlyMine")) w.bool("onlyMine") else true, w.bool("paid"),
                        if (w.has("youtube")) w.bool("youtube") else true,
                    )
                },
                chapters = root.obj("chapters")?.let { o ->
                    o.keys().asSequence().take(50_000).mapNotNull { k ->
                        o.optJSONArray(k)?.let { a -> k to (0 until a.length()).map { a.optDouble(it) }.filter { it.isFinite() } }
                    }.toMap()
                } ?: emptyMap(),
            ),
        )
    }

    /** One entry of library.json's `hosts` or a device's own hosts/<device>.json (same fields). */
    fun hostInfo(h: JSONObject): HostInfo? {
        val id = h.str("id").take(80)
        if (id.isEmpty()) return null
        val port = (h.num("port") ?: 0.0).toInt().takeIf { it in 1..65535 } ?: return null
        val home = h.str("address").takeIf { QrCode.isIpv4(it) && !Reach.isTailscale(it) } ?: ""
        val ts = h.str("tailscale").takeIf { QrCode.isIpv4(it) && Reach.isTailscale(it) } ?: ""
        return HostInfo(id, h.str("name").ifEmpty { id }.take(60), h.str("kind").ifEmpty { "pc" }, home, ts, port, h.str("key").take(200), h.bool("on"))
    }

    private fun profiles(a: org.json.JSONArray?, pin: Boolean): List<ProfileInfo> = a.objects().mapNotNull { p ->
        val id = p.str("id").take(60)
        val hash = p.str("pin").takeIf { Pin.looksRight(it) } ?: ""
        if (id.isEmpty() || (pin && hash.isEmpty())) null else ProfileInfo(
            id, p.str("name").ifEmpty { id }, p.str("emoji"), p.bool("kids"),
            if (p.bool("kids")) p.arr("shows").strings().toSet() else null,
            if (pin) hash else "",
            p.obj("look")?.let { look(it) },
            if (p.bool("kids")) p.arr("hidden").strings().toSet() else emptySet(),
            if (p.bool("kids")) p.obj("rule")?.let { r -> KidsRule(r.arr("libraries").strings().toSet(), r.opt("hideAdult") != false,
                r.str("maxRating").takeIf { it in setOf("G", "PG", "PG-13", "R") } ?: "", r.arr("allowed").strings().toSet()) } else null,
            bedtime = if (p.bool("kids")) p.str("bedtime").takeIf { KidsRules.parseTime(it) != null } ?: "" else "",
            dailyMinutes = if (p.bool("kids")) (p.num("dailyMinutes") ?: 0.0).toInt().coerceIn(0, 24 * 60) else 0,
            pcDay = p.obj("watchToday")?.str("day")?.takeIf { KidsRules.isDay(it) } ?: "",
            pcSeconds = (p.obj("watchToday")?.num("seconds") ?: 0.0).coerceIn(0.0, 86_400.0 * 2),
            locked = if (p.bool("kids")) p.arr("locked").strings().toSet() else emptySet(),
        )
    }

    private val colorRe = Regex("#[0-9A-Fa-f]{6}")

    private fun look(o: JSONObject): ProfileLook {
        val ui = o.obj("ui")
        val pic = { k: String -> o.str(k).takeIf { posterName.matches(it) && !it.startsWith(".") } ?: "" }
        return ProfileLook(
            color = o.str("color").takeIf { colorRe.matches(it) } ?: "",
            frame = o.str("frame").takeIf { it in setOf("color", "gold", "frost", "none") } ?: "color",
            banner = o.str("banner").takeIf { it in setOf("color", "aurora", "ice", "night", "ember", "sakura", "picture") } ?: "color",
            tint = if (o.has("tint")) o.bool("tint") else true,
            photo = pic("photo"),
            bannerPicture = pic("bannerPicture"),
            theme = ui?.str("theme")?.takeIf { it in setOf("dark", "light", "system") } ?: "dark",
            text = ui?.str("text")?.takeIf { it in setOf("normal", "large", "larger") } ?: "normal",
            simple = ui?.bool("simple") ?: false,
            since = o.num("since")?.takeIf { it > 0 } ?: 0.0,
        )
    }

    private fun parseShow(o: JSONObject): Show? {
        val id = o.str("id")
        if (id.isEmpty()) return null
        val folder = o.str("folder").ifEmpty { id.substringAfterLast('\\') }
        val episodes = o.arr("episodes").objects().mapNotNull { parseEpisode(it) }
        val year = o.num("year")?.toInt()?.takeIf { it in 1800..3000 }
        return Show(
            id = id,
            library = o.str("library").ifEmpty { id.substringBefore('\\') },
            folder = folder,
            title = o.str("title").ifEmpty { folder },
            originalTitle = o.str("originalTitle"),
            englishTitle = o.str("englishTitle"),
            sortTitle = o.str("sortTitle"),
            malId = o.strOrNull("mal_id"),
            anilistId = o.strOrNull("anilist_id"),
            type = o.str("type"),
            kind = o.str("kind"),
            atype = o.str("atype").lowercase(),
            year = year,
            date = o.str("date").takeIf { Regex("^\\d{4}(-\\d{2}-\\d{2})?$").matches(it) }.orEmpty(),
            description = o.str("description"),
            genres = o.arr("genres").strings(),
            studio = o.str("studio"),
            poster = o.str("poster").takeIf { posterName.matches(it) && !it.startsWith(".") } ?: "",
            episodeLength = o.num("episodeLength")?.takeIf { it > 0 },
            banner = o.str("banner").takeIf { it.startsWith("https://") } ?: "",
            audio = o.arr("audio").strings(),
            subs = o.arr("subs").strings(),
            badges = o.arr("badges").strings(),
            subWarn = o.bool("subWarn"),
            tv = o.obj("tv")?.let { t -> t.keys().asSequence().associateWith { t.optString(it) }.filterValues { it.isNotEmpty() } } ?: emptyMap(),
            lock = o.str("lock").takeIf { it in setOf("open", "semi", "locked") } ?: "open",
            certain = o.bool("certain"),
            manual = o.bool("manual"),
            ask = o.bool("ask"),
            review = o.str("review").takeIf { it in setOf("needs", "new", "nomatch", "later", "approved", "locked") } ?: "",
            by = o.str("by"),
            tmdb = o.str("tmdb").takeIf { Regex("(tv|movie):\\d{1,10}").matches(it) } ?: "",
            titlePick = o.str("titlePick").takeIf { it in setOf("original", "english", "german") } ?: "",
            titles = o.obj("titles")?.let { t -> listOf("original", "english", "german").associateWith { t.optString(it).trim().take(300) } }
                ?.filterValues { it.isNotEmpty() } ?: emptyMap(),
            libraryLang = o.str("libraryLang").takeIf { it in setOf("original", "english", "german") } ?: "original",
            ownTitle = o.bool("ownTitle"),
            episodes = episodes,
            extras = o.arr("extras").objects().mapNotNull { x ->
                val kind = x.str("kind").takeIf { it in io.github.patschgoo.anibox.home.Extras.KINDS } ?: return@mapNotNull null
                parseEpisode(x)?.copy(extraKind = kind, season = null, number = null, skip = emptyList())
            }.take(200),
            onlineExtras = o.arr("onlineExtras").objects().mapNotNull { x ->
                val id = x.str("id")
                val kind = x.str("kind")
                if (!Regex("[A-Za-z0-9_-]{11}").matches(id) || kind !in io.github.patschgoo.anibox.home.Extras.KINDS) null
                else OnlineExtra(kind, x.str("label").take(80).ifEmpty { "YouTube" }, id, x.bool("missing"))
            }.take(40),
            subDelay = io.github.patschgoo.anibox.library.SubDelay.clean(o.optDouble("subDelay", 0.0)),
            other = o.str("other").takeIf { Regex("tvmaze:\\d{1,10}|wikidata:Q\\d{1,12}").matches(it) } ?: "",
        )
    }

    private fun parseEpisode(o: JSONObject): Episode? {
        val key = o.str("key")
        if (key.isEmpty()) return null
        val local = o.bool("local")
        // "..": only a changed sync folder has it, and it could reach outside the share or drive (review R18)
        if (o.str("path").split('/', '\\').any { it == ".." }) return null
        return Episode(
            key = key,
            file = o.str("file").ifEmpty { key.substringAfterLast('\\') },
            season = o.num("season")?.toInt(),
            number = o.num("number"),
            label = o.str("label").ifEmpty { o.str("file").substringAfterLast('/') },
            title = o.str("title"),
            duration = o.num("duration")?.takeIf { it > 0 },
            share = if (local) null else o.strOrNull("share"),
            path = if (local) "" else SyncTarget.filePath(o.str("path")),
            local = local,
            plot = o.str("plot"),
            // 0.63.0: or "picture", a name in the Sync folder's posters/ (the Shield's copy of "<video>.jpg")
            image = o.str("image").takeIf { it.startsWith("https://") }
                ?: o.str("picture").takeIf { Regex("ep-[0-9a-f]{12}-[0-9a-f]{8}\\.(jpg|png)").matches(it) } ?: "",
            skip = o.arr("skip")?.let { a ->
                (0 until a.length()).mapNotNull { i ->
                    val m = a.optJSONArray(i) ?: return@mapNotNull null
                    val start = m.optDouble(1, Double.NaN)
                    val end = m.optDouble(2, Double.NaN)
                    if (m.length() < 3 || start.isNaN() || end.isNaN() || end <= start) null
                    else SkipMark(m.optString(0), start, end)
                }
            } ?: emptyList(),
            locked = o.bool("locked"),
            filler = o.bool("filler"),
            recap = o.bool("recap"),
            host = o.strOrNull("host")?.take(80),
            hostRef = if (o.strOrNull("host") != null) key else "",
            subFiles = o.arr("subFiles").strings().filter { subName.matches(it) && !it.startsWith(".") }.take(20),
        )
    }
}
