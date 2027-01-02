package io.github.patschgoo.anibox.cast.own

import android.content.Context
import io.github.patschgoo.anibox.cast.CastQueue
import io.github.patschgoo.anibox.cast.TvCast
import io.github.patschgoo.anibox.cast.TvCastService
import io.github.patschgoo.anibox.cast.TvRemote
import io.github.patschgoo.anibox.cast.TvReports
import io.github.patschgoo.anibox.castkit.discovery.CastDevice
import io.github.patschgoo.anibox.castkit.subtitles.SubtitleBackground
import io.github.patschgoo.anibox.castkit.subtitles.SubtitleColor
import io.github.patschgoo.anibox.castkit.subtitles.SubtitleFont
import io.github.patschgoo.anibox.castkit.subtitles.SubtitlePosition
import io.github.patschgoo.anibox.castkit.subtitles.SubtitleSize
import io.github.patschgoo.anibox.castkit.subtitles.SubtitleStyle
import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.graph
import io.github.patschgoo.anibox.net.LocalDrives
import io.github.patschgoo.anibox.net.Use
import io.github.patschgoo.anibox.player.SubLook
import io.github.patschgoo.anibox.player.Sidecars
import io.github.patschgoo.anibox.stream.MediaSource
import io.github.patschgoo.anibox.sync.Episode
import io.github.patschgoo.anibox.sync.Library
import io.github.patschgoo.anibox.sync.Show
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.security.SecureRandom

/**
 * 0.74.0: "Play on TV" without CastApp. Builds the episode list from the library (local drives or the shares),
 * starts an [OwnCastSession] on the picked Chromecast and keeps AniBox running with the "Playing on TV"
 * notification ([TvCastService]). The bar's and the notification's buttons reach the session through [TvRemote].
 */
object OwnCast {
    @Volatile var session: OwnCastSession? = null
        private set
    private val random = SecureRandom()

    val active: Boolean get() = session?.active == true

    /** Starts playing [from] and the episodes after it on [device]. Off the main thread (it lists folders). */
    fun start(context: Context, device: CastDevice, lib: Library, show: Show, from: Episode, fromStart: Boolean, atMs: Long? = null): Boolean {
        val g = context.graph
        val eps = CastQueue.episodes(show, from, { lib.playable(it) })
        if (eps.isEmpty()) return false
        io.github.patschgoo.anibox.player.SkipFinder.request(context, lib, show, from, "TV") // 0.81.0
        val prefs = g.settings.effectiveLanguages(lib.prefs)
        val showLang = g.settings.showLanguage(show.id)
        val offsetMs = OwnRules.offsetMs(io.github.patschgoo.anibox.library.SubDelay.effective(g.settings.subDelay(show.id), show.subDelay))
        val listed = HashMap<String, List<String>>()
        val items = ArrayList<OwnItem>()
        val ids = JSONObject()
        for (e in eps) {
            val share = lib.share(e.share) ?: continue
            val local = LocalDrives.file(share.share, e.path)
            val conn = if (local == null) g.shares.connection(share.host, share.share, g.sync.hints(share.host, share.address, share.tailscale), Use.CAST) else null
            val source = local?.let(::fileSource) ?: conn?.mediaSource(e.path) ?: continue
            val folder = e.path.substringBeforeLast('/', "")
            val names = listed.getOrPut(share.id + "/" + folder) {
                try {
                    local?.parentFile?.listFiles()?.filter { it.isFile }?.map { it.name } ?: conn?.list(folder)?.filter { !it.folder }?.map { it.name }.orEmpty()
                } catch (x: IOException) {
                    DebugLog.w("owncast", "Couldn't list the folder for subtitles", x)
                    emptyList()
                }
            }
            val wanted = listOf(showLang.sub).filter { it.isNotEmpty() && it != "no" } + prefs.subs
            val subs = Sidecars.find(e.fileName, names, folder, wanted).mapNotNull { s ->
                val src = local?.parentFile?.let { File(it, s.name) }?.takeIf { it.isFile }?.let(::fileSource) ?: conn?.mediaSource(s.path)
                src?.let { OwnSub(s.name, s.lang, s.forced, it) }
            }
            val id = CastQueue.itemId(e.key)
            items += OwnItem(
                itemId = id,
                title = CastQueue.titleLine(show.title, e, CastQueue.hidesTitle(context, lib, e)), // review INT-005
                fileName = e.fileName,
                mime = io.github.patschgoo.anibox.cast.CastFiles.mime(e.fileName),
                source = source,
                subs = subs,
                subOffsetMs = offsetMs,
            )
            ids.put(id, e.key)
        }
        if (items.isEmpty()) return false
        val request = ByteArray(16).also { random.nextBytes(it) }.joinToString("") { "%02x".format(it) }
        TvCast.remember(context, request, ids, g.settings.profile)
        val poster = try { posterBytes(context, show) } catch (_: Exception) { null }
        val options = OwnOptions(
            subsOn = prefs.mode != "off" && showLang.sub != "no",
            subLangs = wanted(showLang.sub, prefs.subs),
            audioLangs = wanted(showLang.audio, prefs.audio),
            style = style(g.settings.subLook),
            burn = g.settings.castBurn,
            evenLoudness = g.settings.evenLoudness,
            poster = poster?.first,
            posterMime = poster?.second ?: "image/jpeg",
        )
        val startAt = atMs?.coerceAtLeast(0) ?: CastQueue.startMs(g.store, eps.first().key, fromStart, g.settings.resumeBack)
        session?.stop()
        val s = OwnCastSession(context.applicationContext, device, items, 0, startAt, options) { state, index, pos, dur, reason, message ->
            val itemId = items.getOrNull(index)?.itemId ?: return@OwnCastSession
            TvReports.handle(context.applicationContext, request, itemId, state, index, reason, device.name, pos, dur, message)
        }
        session = s
        TvCastService.start(context, show.title, items.size, request, own = true)
        DebugLog.i("owncast", "Play on TV: ${items.size} episode(s) to ${device.name} (${device.model ?: "Chromecast"}), without CastApp")
        s.start()
        return true
    }

    /**
     * 0.76.0: the session is over: "Playing on TV" ends with it, also when it ended before the TV started (no
     * "stopped" was said then) or couldn't start at all. A newer session keeps its bar.
     */
    internal fun ended(s: OwnCastSession) {
        if (session !== s) return
        session = null
        TvCastService.end(s.context)
    }

    /** 0.76.0: CastApp took a queue: the own cast stops, so the bar's buttons go to CastApp's queue. */
    fun stopForCastApp() {
        val s = session ?: return
        session = null
        DebugLog.i("owncast", "CastApp plays a list now: AniBox's own casting stops")
        s.stop()
    }

    private fun wanted(show: String, list: List<String>): List<String> = (listOf(show).filter { it.isNotEmpty() && it != "no" } + list).distinct()

    private fun fileSource(f: File): MediaSource = object : MediaSource {
        override val length: Long get() = f.length()
        override fun open(offset: Long): InputStream = FileInputStream(f).also { if (offset > 0) it.channel.position(offset) }
    }

    /** AniBox's subtitle look (SubLook, the PC's sublook.py) as the Chromecast's text style; "" = castkit's default. */
    fun style(l: SubLook): SubtitleStyle {
        val c = l.clean()
        val d = SubtitleStyle()
        return SubtitleStyle(
            size = when (c.size) { "0.75" -> SubtitleSize.SMALL; "1.35" -> SubtitleSize.LARGE; "1.75" -> SubtitleSize.HUGE; "1.0" -> SubtitleSize.NORMAL; else -> d.size },
            color = when (c.colour) { "FFEB3B" -> SubtitleColor.YELLOW; "4DD0E1" -> SubtitleColor.CYAN; "8BC34A" -> SubtitleColor.GREEN; "FFFFFF" -> SubtitleColor.WHITE; else -> d.color },
            background = when (c.back) { "none" -> SubtitleBackground.NONE; "shadow" -> SubtitleBackground.SHADOW; "box" -> SubtitleBackground.BOX; else -> d.background },
            position = when (c.pos) { "raised" -> SubtitlePosition.RAISED; "higher" -> SubtitlePosition.HIGHER; "top" -> SubtitlePosition.TOP; "bottom" -> SubtitlePosition.BOTTOM; else -> d.position },
            font = when (c.font) { "serif" -> SubtitleFont.SERIF; "mono" -> SubtitleFont.MONO; "casual" -> SubtitleFont.CASUAL; "sans" -> SubtitleFont.SANS; else -> d.font },
        )
    }

    /** The show's poster for the TV: from the Sync folder (or the web address the library holds). */
    private fun posterBytes(context: Context, show: Show): Pair<ByteArray, String>? {
        val name = show.poster.ifBlank { return null }
        val g = context.graph
        val bytes = if (name.startsWith("https://")) {
            // 0.76.0: a slow server doesn't hold up the cast
            (java.net.URL(name).openConnection() as java.net.HttpURLConnection).run {
                connectTimeout = 5_000
                readTimeout = 5_000
                try { inputStream.use { it.readBytes() } } finally { disconnect() }
            }
        } else {
            kotlinx.coroutines.runBlocking { g.sync.poster(name) }?.readBytes()
        } ?: return null
        if (bytes.size > 5 * 1024 * 1024) return null
        val png = bytes.size > 4 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte()
        return bytes to (if (png) "image/png" else "image/jpeg")
    }
}
