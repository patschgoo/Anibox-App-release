package io.github.patschgoo.anibox.cast

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.edit
import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.graph
import io.github.patschgoo.anibox.library.Watching
import io.github.patschgoo.anibox.net.LocalDrives
import io.github.patschgoo.anibox.net.Use
import io.github.patschgoo.anibox.player.PlaybackSession
import io.github.patschgoo.anibox.player.Sidecars
import io.github.patschgoo.anibox.sync.Episode
import io.github.patschgoo.anibox.sync.Library
import io.github.patschgoo.anibox.sync.ProgressStore
import io.github.patschgoo.anibox.sync.Show
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.SecureRandom

/** The parts of "Play on TV" that need no Android (the tests drive them). */
object CastQueue {
    const val MAX_ITEMS = 50
    /** CastApp's limits (its automation/QueueRequest.kt): one longer text refuses the whole queue (review R7). */
    const val MAX_TITLE = 300
    const val MAX_LABEL = 100

    /** The item id CastApp gets: short, whatever the folder names (CastApp allows 200 characters). */
    fun itemId(key: String): String {
        val d = java.security.MessageDigest.getInstance("SHA-1").digest(key.toByteArray(Charsets.UTF_8))
        return "e" + d.take(10).joinToString("") { "%02x".format(it) }
    }

    /** A subtitle's label for CastApp's list: the language and whether it's only signs, never the file name. */
    fun subLabel(lang: String, forced: Boolean): String {
        val name = if (lang.isEmpty()) "Subtitles" else (java.util.Locale.forLanguageTag(lang).getDisplayLanguage(java.util.Locale.ENGLISH).ifEmpty { lang.uppercase() })
        return (name + if (forced) " (signs)" else " (full)").take(MAX_LABEL)
    }

    /** [from] and the playable episodes after it, at most [max]. */
    fun episodes(show: Show, from: Episode, playable: (Episode) -> Boolean, max: Int = MAX_ITEMS): List<Episode> {
        val i = show.episodes.indexOfFirst { it.key == from.key }
        if (i < 0) return emptyList()
        return show.episodes.drop(i).filter(playable).take(max)
    }

    /** Where CastApp starts the first item, in ms: 0 when it's watched or [fromStart], else the resume place. */
    fun startMs(store: ProgressStore, key: String, fromStart: Boolean, back: Int): Long {
        val p = store.get(key) ?: return 0
        if (fromStart || p.watched) return 0
        return (Watching.resumeFrom(p.position, p.duration, back) * 1000).toLong()
    }

    /**
     * "Show · Episode 5 · Title" for CastApp's list, the TV and the Playing on TV bar; [hideTitle] (spoiler-free mode and
     * not watched yet, review INT-005): without the episode's own title, like the lists on this device.
     */
    fun titleLine(showTitle: String, e: Episode, hideTitle: Boolean): String =
        listOf(showTitle, e.label, if (hideTitle) "" else e.title).filter { it.isNotEmpty() }.joinToString(" · ").take(MAX_TITLE)

    /** Spoiler-free mode is on for this library and [e] isn't watched yet: its title stays hidden (review INT-005). */
    fun hidesTitle(context: Context, lib: Library?, e: Episode): Boolean {
        val g = context.graph
        return io.github.patschgoo.anibox.library.Spoilers.hide(g.settings.spoilerFree(lib?.prefs), g.store.get(e.key)?.watched == true, false)
    }

    /** One queue item as CAST_QUEUE wants it (AUTOMATION.md in CastApp). */
    fun item(e: Episode, show: Show, url: String, mime: String, subs: List<Triple<String, String, String>>,
             langs: Pair<String?, String?> = null to null,
             /** 0.81.0: openings/endings/recaps/previews (CastApp 4.12+ shows a Skip button for them). */
             skip: List<io.github.patschgoo.anibox.sync.SkipMark> = emptyList(),
             /** Review INT-005: spoiler-free and not watched: no episode title. */
             hideTitle: Boolean = false): JSONObject =
        JSONObject().apply {
            put("id", itemId(e.key))
            langs.first?.let { put("audio_language", it) }
            langs.second?.let { put("subtitle_language", it) }
            put("url", url)
            put("title", titleLine(show.title, e, hideTitle))
            put("mime", mime)
            if (subs.isNotEmpty()) {
                put("subtitles", JSONArray().apply {
                    subs.take(20).forEach { (u, lang, label) -> put(JSONObject().put("url", u).put("language", lang).put("label", label.take(MAX_LABEL))) }
                })
            }
            val parts = skip.filter { it.kind in SKIP_KINDS && it.end - it.start >= 5 && it.start >= 0 }.sortedBy { it.start }.take(8)
            if (parts.isNotEmpty()) {
                put("skip", JSONArray().apply {
                    parts.forEach { m -> put(JSONObject().put("kind", m.kind).put("start_ms", (m.start * 1000).toLong()).put("end_ms", (m.end * 1000).toLong())) }
                })
            }
        }

    /** The kinds CAST_QUEUE's `skip` takes (CastApp's AUTOMATION.md). */
    val SKIP_KINDS = setOf("opening", "ending", "recap", "preview")

    const val END = "end"
    const val SOON = "soon"
    const val ON = "on"

    /**
     * 0.72.0 (gap review G8): what a report means for "Playing on TV": [END] after the last episode finished or failed,
     * [SOON] after stopped or failed (CastApp says that too when Next skips one or one can't be played, and goes on),
     * else [ON]. [last] = the index of the last episode (-1: unknown).
     */
    fun after(state: String, index: Int, last: Int, reason: String? = null): String = when {
        (state == "finished" || state == "failed") && last >= 0 && index >= last -> END
        // 0.73.0: the TV went away (unplugged, switched off): the whole list is over, not only this episode
        state == "failed" && reason == "connection_lost" -> END
        state == "stopped" || state == "failed" -> SOON
        else -> ON
    }

    /**
     * 0.72.0 (gap review G9): the sound and subtitle languages CastApp asks the TV for, as the phone's own player picks
     * them: this show's last pick on this phone, else the preferred ones; subtitles "off" when they're switched off.
     * Null for a part that has nothing to say. Codes as CastApp takes them (two or three letters).
     */
    fun languages(audio: List<String>, subs: List<String>, mode: String, show: io.github.patschgoo.anibox.player.ShowLanguage): Pair<String?, String?> {
        fun code(v: String): String? = io.github.patschgoo.anibox.player.Languages.two(v).ifEmpty { v.lowercase() }.takeIf { LANG.matches(it) }
        val a = (listOf(show.audio) + audio).filter { it.isNotEmpty() }.firstNotNullOfOrNull(::code)
        val s = if (mode == "off" || show.sub == "no") "off"
            else (listOf(show.sub) + subs).filter { it.isNotEmpty() && it != "no" }.firstNotNullOfOrNull(::code)
        return a to s
    }
    private val LANG = Regex("^[a-z]{2,3}$")

    /** 0.72.0: file types CastApp TV can't open (its capabilities: container_m2ts, _ogg_video, _asf false). */
    val TV_CANT_OPEN = setOf("m2ts", "mts", "ogv", "wmv", "asf")

    /**
     * A PLAYBACK report from CastApp: saves the place (or "watched") for [key]. CastApp calls 90 % "finished";
     * AniBox's own rule (95 % or the last 20 s) decides, so a finish a little early only keeps the place.
     * Returns true when something was saved.
     */
    fun report(store: ProgressStore, key: String, state: String, positionMs: Long, durationMs: Long): Boolean {
        val pos = positionMs / 1000.0
        val dur = durationMs / 1000.0
        when (state) {
            "finished" -> {
                if (dur > 0 && pos > 0 && !PlaybackSession.reachedEnd(pos, dur)) store.savePosition(key, pos, dur, journal = true)
                else store.finished(key, if (dur > 0) dur else store.get(key)?.duration ?: 0.0)
            }
            "progress", "paused", "stopped", "resumed" -> {
                if (pos <= 0 || dur <= 0) return false // nothing played yet: the saved place stays
                store.savePosition(key, pos, dur, journal = true)
            }
            else -> return false
        }
        store.save()
        return true
    }
}

/** "Play on TV" through CastApp (A1): the phone builds the queue, CastApp's sheet picks the TV. */
object TvCast {
    const val ACTION_QUEUE = "io.github.patschgoo.castapp.automation.CAST_QUEUE"
    const val ACTION_PLAYBACK = "io.github.patschgoo.castapp.automation.PLAYBACK"
    private val PACKAGES = listOf("io.github.patschgoo.castapp", "io.github.patschgoo.castapp.debug")
    private val random = SecureRandom()

    /** CastApp's package on this phone, or null (then the button isn't shown). */
    fun castApp(context: Context): String? = PACKAGES.firstOrNull { p ->
        val certs = try { signers(context, p) } catch (_: PackageManager.NameNotFoundException) { return@firstOrNull false }
        val ok = certs.any { it in (if (p.endsWith(".debug")) DEBUG_CERTS else RELEASE_CERTS) }
        if (!ok) DebugLog.w("cast", "$p is installed but not signed with CastApp's key: Play on TV stays off")
        ok
    }

    /**
     * CastApp's signing certificates (SHA-256 of the certificate): the user's own key for the real app, plus
     * CastApp's public test key for its debug build. Before Android 14 a report's sender can't be checked, so
     * the queue (and the read grant) only goes to a CastApp signed like this (review R24).
     */
    private val RELEASE_CERTS = setOf("50c0d1fe346e53e3e3c280729285f71564c71df6e216c2b01dae8895d6500c44")
    private val DEBUG_CERTS = RELEASE_CERTS + "b292cebc7414ac0ab6197752fc76e19e486c9aafcd34d7e1331ae91325700518"

    @Suppress("DEPRECATION")
    private fun signers(context: Context, pkg: String): List<String> {
        val pm = context.packageManager
        val sigs = if (Build.VERSION.SDK_INT >= 28) {
            val info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo ?: return emptyList()
            if (info.hasMultipleSigners()) info.apkContentsSigners else info.signingCertificateHistory
        } else {
            pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES).signatures
        } ?: return emptyList()
        val md = { b: ByteArray -> java.security.MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) } }
        return sigs.map { md(it.toByteArray()) }
    }

    /** The intent for CastApp (built off the main thread: it lists the episodes' folders for subtitles). */
    fun intent(context: Context, lib: Library, show: Show, from: Episode, fromStart: Boolean, atMs: Long? = null): Intent? {
        val pkg = castApp(context) ?: return null
        val g = context.graph
        val eps = CastQueue.episodes(show, from, { lib.playable(it) })
        if (eps.isEmpty()) return null
        io.github.patschgoo.anibox.player.SkipFinder.request(context, lib, show, from, "TV")
        val queueId = CastFiles.newQueue(context)
        val prefs = g.settings.effectiveLanguages(lib.prefs)
        val langs = CastQueue.languages(prefs.audio, prefs.subs, prefs.mode, g.settings.showLanguage(show.id))
        val listed = HashMap<String, List<String>>()
        val uris = ArrayList<Uri>()
        val queue = JSONArray()
        val ids = JSONObject()
        for (e in eps) {
            val share = lib.share(e.share) ?: continue
            val local = LocalDrives.file(share.share, e.path)
            val url = CastFiles.add(context, queueId, e.fileName, CastFiles.mime(e.fileName), local, share.host, share.share, share.address, e.path)
            uris += url
            val folder = e.path.substringBeforeLast('/', "")
            val names = listed.getOrPut(share.id + "/" + folder) {
                try {
                    local?.parentFile?.listFiles()?.filter { it.isFile }?.map { it.name }
                        ?: g.shares.connection(share.host, share.share, g.sync.hints(share.host, share.address, share.tailscale), Use.CAST)
                            .list(folder).filter { !it.folder }.map { it.name }
                } catch (x: IOException) {
                    DebugLog.w("cast", "Couldn't list the folder for subtitles", x)
                    emptyList()
                }
            }
            val subs = Sidecars.find(e.fileName, names, folder, prefs.subs).map { s ->
                val subLocal = local?.parentFile?.let { File(it, s.name) }?.takeIf { it.isFile }
                val u = CastFiles.add(context, queueId, s.name, CastFiles.mime(s.name), subLocal, share.host, share.share, share.address, s.path)
                uris += u
                Triple(u.toString(), s.lang, CastQueue.subLabel(s.lang, s.forced))
            }
            // 0.81.0: the skip marks this device knows (the PC's or found by sound), with the preview after the ending
            val dur = e.duration ?: io.github.patschgoo.anibox.player.SkipFinder.duration(context, e)
            val skip = io.github.patschgoo.anibox.player.PlayerExtras.withPreview(io.github.patschgoo.anibox.player.SkipFinder.marks(context, e), dur)
            queue.put(CastQueue.item(e, show, url.toString(), CastFiles.mime(e.fileName), subs, langs, skip,
                hideTitle = CastQueue.hidesTitle(context, lib, e)))
            ids.put(CastQueue.itemId(e.key), e.key)
        }
        CastFiles.save(context)
        if (queue.length() == 0) return null
        val request = ByteArray(16).also { random.nextBytes(it) }.joinToString("") { "%02x".format(it) }
        remember(context, request, ids, g.settings.profile)
        DebugLog.i("cast", "Play on TV: ${queue.length()} episode(s) to CastApp")
        return Intent(ACTION_QUEUE).apply {
            setPackage(pkg)
            putExtra("queue", queue.toString())
            putExtra("start_index", 0)
            // 0.73.0: from the phone's player: where it was (else the saved place, a little before it)
            putExtra("start_position_ms", atMs?.coerceAtLeast(0) ?: CastQueue.startMs(g.store, eps.first().key, fromStart, g.settings.resumeBack))
            putExtra("title", show.title.take(CastQueue.MAX_TITLE))
            putExtra("report_to", context.packageName)
            putExtra("request_id", request)
            val clip = ClipData.newRawUri(show.title, uris.first())
            uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
            clipData = clip
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    internal fun remember(context: Context, request: String, ids: JSONObject, profile: String) {
        val p = context.getSharedPreferences("cast", Context.MODE_PRIVATE)
        val list = (p.getString("requests", "") ?: "").split(',').filter { it.isNotEmpty() }.takeLast(4) + request
        // item id -> episode key, for the reports (the last two queues: the playing one and the new one)
        val old = try { JSONObject(p.getString("items", "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
        val keep = JSONObject()
        old.optJSONObject("last")?.let { keep.put("before", it) }
        keep.put("last", ids)
        // 0.88.0: who sent it: its place and marks stay theirs, also when this device goes back to the kids profile
        val was = try { JSONObject(p.getString("who", "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
        val who = JSONObject()
        list.forEach { r -> was.optString(r).takeIf { it.isNotEmpty() }?.let { who.put(r, it) } }
        who.put(request, profile)
        p.edit {
            putString("requests", list.joinToString(","))
            putString("items", keep.toString())
            putString("who", who.toString())
        }
    }

    /** The profile that sent [request] to the TV, or null (a queue from before 0.88.0). */
    internal fun whoSent(context: Context, request: String): String? =
        try { JSONObject(context.getSharedPreferences("cast", Context.MODE_PRIVATE).getString("who", "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
            .optString(request).ifEmpty { null }

    /** The episode key of CastApp's [itemId] (an older queue sent the key itself). */
    internal fun keyOf(context: Context, itemId: String): String {
        val o = try { JSONObject(context.getSharedPreferences("cast", Context.MODE_PRIVATE).getString("items", "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
        return o.optJSONObject("last")?.optString(itemId)?.ifEmpty { null }
            ?: o.optJSONObject("before")?.optString(itemId)?.ifEmpty { null }
            ?: itemId
    }

    internal fun known(context: Context, request: String?): Boolean =
        !request.isNullOrEmpty() &&
            (context.getSharedPreferences("cast", Context.MODE_PRIVATE).getString("requests", "") ?: "").split(',').contains(request)

    @Volatile private var lastFlush = 0L

    /** True at most once a minute (progress reports). */
    internal fun flushDue(now: Long = System.currentTimeMillis()): Boolean {
        if (now - lastFlush < 60_000) return false
        lastFlush = now
        return true
    }

    internal fun fromCastApp(r: BroadcastReceiver): Boolean {
        if (Build.VERSION.SDK_INT < 34) return true // only the request id can be checked before Android 14
        return r.sentFromPackage in PACKAGES
    }
}

/** CastApp's PLAYBACK reports: the place and "watched" go into the progress like the phone's own player. */
class CastReportReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TvCast.ACTION_PLAYBACK) return
        if (!TvCast.fromCastApp(this) || !TvCast.known(context, intent.getStringExtra("request_id"))) return
        val pending = goAsync()
        TvReports.handle(
            context, intent.getStringExtra("request_id").orEmpty(), intent.getStringExtra("item_id") ?: return pending.finish(),
            intent.getStringExtra("state") ?: return pending.finish(), intent.getIntExtra("item_index", -1), intent.getStringExtra("reason"),
            intent.getStringExtra("device"), intent.getLongExtra("position_ms", 0), intent.getLongExtra("duration_ms", 0),
            intent.getStringExtra("message"), done = { pending.finish() },
        )
    }
}

/**
 * 0.74.0: one place for what the TV says, from CastApp's broadcasts or from AniBox's own casting (OwnCast):
 * the "Playing on TV" bar and notification, a failed episode's notice, and the saved place or "watched".
 */
object TvReports {
    fun handle(
        context: Context, request: String, itemId: String, state: String, index: Int, reason: String?, device: String?,
        positionMs: Long, durationMs: Long, message: String?, done: () -> Unit = {},
    ) {
        val key = TvCast.keyOf(context, itemId)
        val g = context.graph
        TvCastService.report(context, state, index, reason)
        g.scope.launch {
            var flush = false
            try {
                // a report may be what started the app: the library is read in the background (local file, short wait)
                g.sync.awaitLoaded(5_000)
                val found = g.sync.library.value?.episode(key)
                // 0.73.0: the "Playing on TV" bar and notification follow the TV
                // review INT-005: spoiler-free mode hides an unwatched episode's title here too
                val label = found?.let { (s, i) -> s.episodes.getOrNull(i)?.let { e -> CastQueue.titleLine("", e, CastQueue.hidesTitle(context, g.sync.library.value, e)) } }
                if (TvCast.known(context, request)) {
                    // AniBox was closed by Android while the TV played: the bar comes back with the next report
                    if (!TvRemote.now.value.active && state in setOf("started", "progress", "resumed", "paused")) {
                        TvRemote.started(request, found?.first?.title.orEmpty())
                    }
                    TvRemote.report(state, label, device, positionMs, durationMs, key)
                }
                // 0.81.0: no marks for this episode yet: this device finds them by sound for the TV bar's Skip button
                if (found != null && state == "started") {
                    val (s, i) = found
                    val lib = g.sync.library.value
                    s.episodes.getOrNull(i)?.let { e -> if (lib != null) io.github.patschgoo.anibox.player.SkipFinder.request(context, lib, s, e, "TV") }
                }
                // kept for whoever sent it (0.88.0): a grown-up's show isn't in the kids profile's library any more
                val who = TvCast.whoSent(context, request) ?: g.settings.profile
                if (found == null && !g.sync.hasEpisode(key)) return@launch
                if (state == "failed" && found != null) {
                    DebugLog.w("cast", "The TV couldn't play an episode ($reason)")
                    val (show, i) = found
                    val e = show.episodes.getOrNull(i)
                    TvCastService.failed(context, listOfNotNull(show.title, e?.label).filter { it.isNotEmpty() }.joinToString(" · "),
                        message.orEmpty().take(200))
                }
                if (g.store.inProfile(who) { CastQueue.report(it, key, state, positionMs, durationMs) }) {
                    // progress comes about every 30 s: the share gets it at most once a minute (R24); the rest right away
                    flush = state != "progress" || TvCast.flushDue()
                }
            } finally {
                // the broadcast is done once the progress is kept on this phone: the share's I/O has no time limit
                done()
            }
            if (flush) g.scope.launch { g.sync.flush() }
        }
    }
}
