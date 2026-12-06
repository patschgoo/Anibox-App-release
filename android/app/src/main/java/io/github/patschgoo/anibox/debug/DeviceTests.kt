package io.github.patschgoo.anibox.debug

import android.app.ActivityManager
import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Environment
import io.github.patschgoo.anibox.AppGraph
import io.github.patschgoo.anibox.BuildConfig
import io.github.patschgoo.anibox.graph
import io.github.patschgoo.anibox.home.Folders
import io.github.patschgoo.anibox.home.Titles
import io.github.patschgoo.anibox.net.LocalDrives
import io.github.patschgoo.anibox.net.link.LinkDoctor
import io.github.patschgoo.anibox.sync.Library
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.Date
import java.util.Locale

/**
 * 0.62.0 (user: "can you add more tests that i can copy/send for you to analyze all devices", then "Yes, all 7 on
 * every device"): six tests that only read (drives, library, playback, network and link, online services, memory and
 * speed) and Test everything. The report is English, names and addresses replaced like the debug info, and it also
 * goes into the AniBox Sync folder so the PC's Test report from all devices zips it with the others.
 * The PC has the same six tests (devicetests.py) with the same section names.
 */
object DeviceTests {
    enum class Test(val key: String, val title: String) {
        DRIVES("drives", "Drives"),
        LIBRARY("library", "Library"),
        PLAYBACK("playback", "Playback"),
        NETWORK("network", "Network and link"),
        ONLINE("online", "Online services"),
        MEMORY("memory", "Memory and speed"),
    }

    /** Runs [tests] one after the other (call it off the screen's thread; up to a few minutes for all). */
    fun run(context: Context, tests: List<Test>, showNames: Boolean = false, step: (Test) -> Unit = {}): String {
        val g = context.graph
        val names = DebugReport.Placeholders().apply { learn(g) }
        val out = ArrayList<String>()
        out += "AniBox for Android — device tests"
        out += "Made: ${Date()}"
        out += "App: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) ${BuildConfig.APPLICATION_ID}"
        out += "Device: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}), " +
            if (context.packageManager.hasSystemFeature("android.software.leanback")) "TV" else "phone/tablet"
        out += "Tests: ${tests.joinToString(", ") { it.title }}"
        for (t in tests) {
            step(t)
            out += ""
            out += "==== ${t.title} ===="
            val began = System.currentTimeMillis()
            try {
                out += when (t) {
                    Test.DRIVES -> drives()
                    Test.LIBRARY -> library(g)
                    Test.PLAYBACK -> playback(g)
                    Test.NETWORK -> network(context, g)
                    Test.ONLINE -> online() + filmPosterProbe(context)
                    Test.MEMORY -> memory(context, g)
                }
            } catch (e: Throwable) {
                out += "The test stopped: ${e.javaClass.simpleName}: ${e.message.orEmpty().take(200)}"
            }
            out += "(took ${System.currentTimeMillis() - began} ms)"
        }
        DebugLog.i("tests", "Device tests done: ${tests.joinToString(",") { it.key }}")
        val text = out.joinToString("\n") { names.scrub(it) } + "\n"
        // 0.64.0: names only when asked for (Show names), and then not replaced
        return if (showNames && Test.LIBRARY in tests) text + "\n" + notIdentified(context, g).joinToString("\n") + "\n" else text
    }

    /** 0.64.0: every show and film of this library that wasn't identified, by library, with the reason. */
    private fun notIdentified(context: Context, g: AppGraph): List<String> {
        val lib: Library = g.sync.library.value ?: return emptyList()
        val out = ArrayList<String>()
        out += "==== Not identified (names shown) ===="
        val other = try {
            io.github.patschgoo.anibox.home.OtherLookup(java.io.File(context.filesDir, "home/other.json"), io.github.patschgoo.anibox.home.HomeEngine.Http.Real)
        } catch (_: Exception) { null }
        var n = 0
        for (sec in lib.libraries) {
            val anime = sec.kind == "anime"
            val shows = lib.shows.filter { it.library == sec.name }
                .filter { if (anime) it.malId.isNullOrEmpty() else it.malId.isNullOrEmpty() && it.tmdb.isEmpty() && it.other.isEmpty() }
                .sortedBy { it.folder.lowercase() }
            if (shows.isEmpty()) continue
            out += "${sec.name} (${shows.size}):"
            for (s in shows) {
                n++
                val why = when {
                    anime -> "no MyAnimeList entry has this name (match it by hand on the PC)"
                    s.by != io.github.patschgoo.anibox.home.Builder.BY -> "scanned by another device; see its report"
                    else -> other?.why(s.id)?.ifEmpty { null } ?: "not looked up yet (Scan now asks for it)"
                }
                out += "  ${s.folder}: $why"
            }
        }
        if (n == 0) out += "Every show and film was identified."
        return out
    }

    private fun mb(bytes: Long) = String.format(Locale.ROOT, "%.1f MB", bytes / 1048576.0)
    private fun gb(bytes: Long) = String.format(Locale.ROOT, "%.1f GB", bytes / 1073741824.0)

    // -- 1 drives -----------------------------------------------------------------------------------------------------

    private fun drives(): List<String> {
        val out = ArrayList<String>()
        val access = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager().toString() else "not needed"
        val vols = LocalDrives.volumes()
        out += "Drives found: ${vols.size}; All files access: $access"
        if (vols.isEmpty()) out += "No drives plugged into this device."
        vols.forEachIndexed { i, v ->
            val n = "drive${i + 1}"
            if (!v.canRead()) { out += "$n: can't be read"; return@forEachIndexed }
            out += "$n: ${gb(v.totalSpace)} in all, ${gb(v.usableSpace)} free"
            // how fast the drive answers: its top folder listed 5 times
            val times = (1..5).map { val t = System.nanoTime(); v.listFiles(); (System.nanoTime() - t) / 1_000_000.0 }
            out += "  Answers in: first ${"%.0f".format(Locale.ROOT, times[0])} ms, then ${"%.1f".format(Locale.ROOT, times.drop(1).average())} ms on average"
            // folders and videos, at most 15 s or 20,000 folders
            var folders = 0; var videos = 0; var bytes = 0L; var biggest: File? = null; var unreadable = 0
            val kinds = HashMap<String, Int>() // 0.63.4: the most common file endings, to see where videos are missing
            val stack = ArrayDeque<File>().apply { add(v) }
            val stop = System.currentTimeMillis() + 15_000
            while (stack.isNotEmpty() && folders < 20_000 && System.currentTimeMillis() < stop) {
                // 0.63.2: level by level, so one huge folder (an app's cache, Plex's data) can't use up the 15 s
                val d = stack.removeFirst()
                val items = d.listFiles()
                if (items == null) { unreadable++; continue }
                folders++
                for (f in items) {
                    if (f.isDirectory) { if (!Folders.isSystem(f.name) && !f.name.equals("android", true)) stack.add(f) }
                    else if (!Folders.isVideo(f.name)) {
                        val ext = f.name.substringAfterLast('.', "").lowercase().take(8).ifEmpty { "(none)" }
                        kinds[ext] = (kinds[ext] ?: 0) + 1
                    } else {
                        videos++
                        val len = f.length()
                        bytes += len
                        if (biggest == null && len > 100L * 1048576) biggest = f
                    }
                }
            }
            val all = stack.isEmpty()
            out += "  ${if (all) "" else "At least "}$folders folders, $videos videos (${gb(bytes)})" +
                (if (unreadable > 0) ", $unreadable folders couldn't be listed" else "") + (if (all) "" else " (stopped after 15 s)")
            if (kinds.isNotEmpty()) out += "  Other files by ending: " + kinds.entries.sortedByDescending { it.value }.take(8).joinToString(", ") { "${it.key} ${it.value}" }
            else if (videos == 0) out += "  No files at all in these folders, only folders (Android may be hiding them from AniBox)"
            // read speed: 32 MB of one video
            val f = biggest
            if (f == null) out += "  Read speed: no video over 100 MB found to test with"
            else try {
                val buf = ByteArray(1 shl 20)
                var read = 0L
                val t = System.nanoTime()
                f.inputStream().use { s -> while (read < 32L shl 20) { val r = s.read(buf); if (r < 0) break; read += r } }
                val s = (System.nanoTime() - t) / 1e9
                out += "  Read speed: ${mb(read)} in ${"%.2f".format(Locale.ROOT, s)} s = ${"%.1f".format(Locale.ROOT, read / 1048576.0 / s)} MB/s"
            } catch (e: Exception) {
                out += "  Read speed: reading failed (${e.javaClass.simpleName})"
            }
        }
        return out
    }

    // -- 2 library ----------------------------------------------------------------------------------------------------

    private fun library(g: AppGraph): List<String> {
        val lib: Library = g.sync.library.value ?: return listOf("No library on this device yet (Settings → Library → Scan now, or link a device that has one).")
        val out = ArrayList<String>()
        val eps = lib.shows.sumOf { it.episodes.size }
        out += "Library: ${lib.shows.size} shows, $eps episodes, written by ${lib.madeOn.ifEmpty { lib.pc }} (AniBox ${lib.version})"
        out += "Libraries in it: ${lib.libraries.size}; profiles ${lib.allProfiles.size}; collections ${lib.collections.size}; channels ${lib.channels.size}"
        var checked = 0
        val stop = System.currentTimeMillis() + 20_000
        val byName = lib.shows.groupBy { it.library }
        for (sec in lib.libraries) {
            val shows = byName[sec.name].orEmpty()
            val e = shows.sumOf { it.episodes.size }
            val anime = sec.kind == "anime"
            val unmatched = if (anime) shows.count { it.malId.isNullOrEmpty() } else shows.count { it.malId.isNullOrEmpty() && it.tmdb.isEmpty() && it.other.isEmpty() }
            val notSure = shows.count { !it.malId.isNullOrEmpty() && !it.certain && !it.manual && it.review != "approved" }
            val noPoster = shows.count { it.poster.isEmpty() }
            val noEpisodes = shows.count { it.episodes.isEmpty() }
            // the same episode number twice in one show (season and number)
            val doubles = shows.sumOf { s -> s.episodes.filter { it.number != null }.groupBy { (it.season ?: 1) to it.number }.count { it.value.size > 1 } }
            // files listed in the library but not on this device's drives (only drives plugged in here, at most 20 s)
            var here = 0; var missing = 0
            for (s in shows) for (ep in s.episodes) {
                if (System.currentTimeMillis() > stop) break
                val share = lib.shares.firstOrNull { it.id == ep.share }?.share ?: continue
                if (ep.local || ep.path.isEmpty() || LocalDrives.root(share) == null) continue
                here++; checked++
                if (LocalDrives.file(share, ep.path) == null) missing++
            }
            out += "${sec.name} (${sec.kind}): ${shows.size} shows, $e episodes; unmatched $unmatched, match not sure $notSure, " +
                "no poster $noPoster, no episodes $noEpisodes, same episode number twice $doubles; " +
                if (here == 0) "files not on this device" else "$missing of $here files missing on the drives"
        }
        val noSection = lib.shows.count { s -> lib.libraries.none { it.name == s.library } }
        if (noSection > 0) out += "Shows in no listed library: $noSection"
        if (System.currentTimeMillis() > stop) out += "File check stopped after 20 s ($checked files checked)."
        return out
    }

    /** 0.62.1: how this device is connected right now, in words: cable, Wi-Fi, mobile data (+ VPN). The setup check and
     *  debug info said "WIFI" for a cable too (AppGraph.link counts both as the home network). */
    fun transport(context: Context): String {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return "unknown"
        val caps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) } ?: return "none"
        val vpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        @Suppress("DEPRECATION")
        val all = if (vpn) cm.allNetworks.mapNotNull { cm.getNetworkCapabilities(it) }.filterNot { it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) } else listOf(caps)
        val base = when {
            all.any { it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) } -> "cable (Ethernet)"
            all.any { it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) } -> "Wi-Fi"
            all.any { it.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) } -> "mobile data"
            vpn -> "VPN"
            else -> "other"
        }
        return if (vpn && base != "VPN") "$base + VPN" else base
    }

    // -- 3 playback ---------------------------------------------------------------------------------------------------

    private fun decoders(mime: String, profile: Int?): String {
        val infos = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { c -> !c.isEncoder && c.supportedTypes.any { it.equals(mime, true) } }
        if (infos.isEmpty()) return "no decoder on this device (AniBox's player decodes it in software)"
        fun hw(c: MediaCodecInfo) = if (Build.VERSION.SDK_INT >= 29) c.isHardwareAccelerated
        else !c.name.startsWith("OMX.google.") && !c.name.startsWith("c2.android.")
        val fit = if (profile == null) infos else infos.filter { c ->
            runCatching { c.getCapabilitiesForType(mime).profileLevels.any { it.profile == profile } }.getOrDefault(false)
        }
        val h = fit.count { hw(it) }
        val s = fit.size - h
        return when {
            fit.isEmpty() -> "decoders for $mime exist but none for this profile (software in AniBox's player)"
            h > 0 -> "hardware decoder (${fit.first { hw(it) }.name})"
            // 0.62.1: sound is always fine in software; only a picture in HD may stutter
            mime.startsWith("audio/") -> "software decoder (${fit.first().name}), fine for sound"
            else -> "software decoder only (${fit.first().name}); HD may stutter"
        }.let { if (s > 0 && h > 0) "$it, also software" else it }
    }

    private fun profileName(mime: String, p: Int?): String = when {
        p == null -> ""
        mime == MediaFormat.MIMETYPE_VIDEO_AVC && p == MediaCodecInfo.CodecProfileLevel.AVCProfileHigh10 -> " Hi10P (10-bit H.264)"
        mime == MediaFormat.MIMETYPE_VIDEO_HEVC && p == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10 -> " Main 10 (10-bit HEVC)"
        else -> " profile $p"
    }

    private fun playback(g: AppGraph): List<String> {
        val lib = g.sync.library.value ?: return listOf("No library on this device yet.")
        val out = ArrayList<String>()
        out += "One video per library, from this device's own drives: its tracks, whether this device has a decoder, and the first 10 s read."
        val byName = lib.shows.groupBy { it.library }
        for (sec in lib.libraries) {
            var file: File? = null
            loop@ for (s in byName[sec.name].orEmpty()) for (ep in s.episodes) {
                val share = lib.shares.firstOrNull { it.id == ep.share }?.share ?: continue
                if (ep.path.isEmpty()) continue
                file = LocalDrives.file(share, ep.path) ?: continue
                break@loop
            }
            val f = file
            if (f == null) { out += "${sec.name}: no video of it on this device's drives"; continue }
            out += "${sec.name}: a .${f.extension.lowercase()} file, ${mb(f.length())}"
            val x = MediaExtractor()
            try {
                x.setDataSource(f.path)
                var video = -1
                for (i in 0 until x.trackCount) {
                    val fmt = x.getTrackFormat(i)
                    val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                    val profile = if (fmt.containsKey(MediaFormat.KEY_PROFILE)) fmt.getInteger(MediaFormat.KEY_PROFILE) else null
                    val lang = if (fmt.containsKey(MediaFormat.KEY_LANGUAGE)) fmt.getString(MediaFormat.KEY_LANGUAGE).orEmpty() else ""
                    when {
                        mime.startsWith("video/") -> {
                            if (video < 0) video = i
                            val size = if (fmt.containsKey(MediaFormat.KEY_WIDTH)) "${fmt.getInteger(MediaFormat.KEY_WIDTH)}x${fmt.getInteger(MediaFormat.KEY_HEIGHT)}" else "?"
                            out += "  video $mime $size${profileName(mime, profile)}: ${decoders(mime, profile)}"
                        }
                        mime.startsWith("audio/") -> out += "  sound $mime${if (lang.isNotEmpty() && lang != "und") " ($lang)" else ""}: ${decoders(mime, null)}"
                        else -> out += "  other $mime${if (lang.isNotEmpty() && lang != "und") " ($lang)" else ""}"
                    }
                }
                if (x.trackCount == 0) out += "  Android can't read this file's tracks (AniBox's player may still play it)"
                if (video >= 0) {
                    x.selectTrack(video)
                    val buf = java.nio.ByteBuffer.allocate(8 shl 20)
                    var bytes = 0L; var frames = 0
                    val t = System.nanoTime()
                    while (true) {
                        val n = x.readSampleData(buf, 0)
                        if (n < 0 || x.sampleTime > 10_000_000) break
                        bytes += n; frames++
                        x.advance()
                    }
                    val ms = (System.nanoTime() - t) / 1_000_000
                    out += "  First 10 s: $frames pictures, ${mb(bytes)} read in $ms ms" + if (ms > 10_000) " (slower than playing: it may stutter)" else ""
                }
            } catch (e: Exception) {
                out += "  Android couldn't open it (${e.javaClass.simpleName}); AniBox's player may still play it"
            } finally {
                x.release()
            }
        }
        return out
    }

    // -- 4 network and link -------------------------------------------------------------------------------------------

    private fun reach(host: String, port: Int): String = try {
        val t = System.nanoTime()
        Socket().use { it.connect(InetSocketAddress(host, port), 3000) }
        "reached in ${(System.nanoTime() - t) / 1_000_000} ms"
    } catch (e: Exception) {
        "not reached (${e.javaClass.simpleName})"
    }

    @Suppress("DEPRECATION")
    private fun network(context: Context, g: AppGraph): List<String> {
        val out = ArrayList<String>()
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val net = cm?.activeNetwork
        val caps = net?.let { cm.getNetworkCapabilities(it) }
        val kind = transport(context)
        // 0.62.1: Android has no real figure for a cable (it says 100 Mbit/s on the Shield), so only Wi-Fi and mobile data
        val guess = caps?.takeIf { !it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) }
        out += "Network now: $kind" + (guess?.let { ", down ${it.linkDownstreamBandwidthKbps / 1000} Mbit/s, up ${it.linkUpstreamBandwidthKbps / 1000} Mbit/s (Android's guess)" } ?: "")
        if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) {
            val wi = (context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)?.connectionInfo
            if (wi != null) out += "Wi-Fi: signal ${wi.rssi} dBm (${when { wi.rssi >= -60 -> "good"; wi.rssi >= -70 -> "fair"; else -> "weak" }}), " +
                "${wi.linkSpeed} Mbit/s, ${if (wi.frequency > 4900) "5 GHz" else "2.4 GHz"}"
        }
        val addrs = net?.let { cm.getLinkProperties(it) }?.linkAddresses?.map { it.address.hostAddress.orEmpty() }.orEmpty()
        val ts = java.net.NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .flatMap { it.inetAddresses.toList() }.any { a -> a.hostAddress.orEmpty().let { h -> h.startsWith("100.") && h.split('.').getOrNull(1)?.toIntOrNull()?.let { n -> n in 64..127 } == true } }
        out += "Addresses: ${addrs.size} on this network; Tailscale: ${if (ts) "on" else "not on"}"
        // the shares of the library: on this device, or reached over the network
        val lib = g.sync.library.value
        lib?.shares?.forEach { s ->
            val where = when {
                LocalDrives.root(s.share) != null -> "plugged into this device"
                s.address.isNotEmpty() -> "network (port 445) ${reach(s.address, 445)}" + if (s.tailscale.isNotEmpty()) "; over Tailscale ${reach(s.tailscale, 445)}" else ""
                else -> "no address known"
            }
            out += "Share ${s.share}: $where"
        }
        lib?.hosts?.forEach { h -> out += "Host ${h.name} (${h.kind}): ${if (h.address.isNotEmpty() && h.port > 0) reach(h.address, h.port) else "no address"}" }
        // AniBox Link, the same checks as Check linking
        val link = g.linkRepo
        link.refreshState()
        val s = link.state.value
        val checks = LinkDoctor.checks(LinkDoctor.Input(
            on = s.on, running = s.running, port = s.port, linked = s.linked, meetingPoint = s.meetingPoint,
            meetingOk = s.meetingOk, meetingError = s.meetingError, router = s.router?.state.orEmpty(), askedForPort = s.openPort,
            devices = s.members.map { LinkDoctor.Device(it.name, it.connected, it.lastSeen, it.state) },
            batteryOptimized = null, now = System.currentTimeMillis() / 1000,
        ))
        out += "AniBox Link: ${if (s.on) "on" else "off"}, port ${s.port}, ${s.members.count { it.connected }} of ${s.members.size} linked devices reached, " +
            "key keeper ${if (s.keeperMe) "this device" else s.keeperName.ifEmpty { "none" }}"
        for (c in checks) out += "  ${when (c.ok) { true -> "ok  "; false -> "FAIL"; null -> "info" }} ${c.id}${if (c.arg.isNotEmpty()) ": ${c.arg}" else ""}"
        s.members.forEach { m -> out += "  device ${m.name} (${m.kind}): ${if (m.connected) "connected" else "not connected"}, ${m.state}" }
        return out
    }

    // -- 5 online services --------------------------------------------------------------------------------------------

    private class Service(val name: String, val url: String, val body: String? = null)

    private val SERVICES = listOf(
        Service("AniList (show info)", "https://graphql.anilist.co", """{"query":"{Media(id:1){id}}"}"""),
        Service("Kitsu (episode titles)", "https://kitsu.io/api/edge/anime/1"),
        Service("MyAnimeList", "https://myanimelist.net/"),
        Service("Anime lists (once a week)", Titles.URL),
        Service("Wikidata (German titles)", "https://query.wikidata.org/"),
        Service("Updates (GitHub)", "https://github.com/patschgoo/Anibox-App-release/releases/latest/download/AniBox.apk"),
        Service("YouTube (extras)", "https://www.youtube.com/"),
    )

    private fun online(): List<String> = SERVICES.map { s ->
        val t = System.nanoTime()
        try {
            val c = URL(s.url).openConnection() as HttpURLConnection
            c.connectTimeout = 8000; c.readTimeout = 8000
            c.setRequestProperty("User-Agent", "AniBox-Android/${BuildConfig.VERSION_NAME}")
            if (s.body != null) {
                c.requestMethod = "POST"; c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(s.body.toByteArray()) }
            } else c.requestMethod = "HEAD"
            val code = c.responseCode
            c.disconnect()
            val ms = (System.nanoTime() - t) / 1_000_000
            "${s.name}: ${if (code in 200..399) "ok" else "answered $code"} in $ms ms"
        } catch (e: Exception) {
            "${s.name}: not reached in ${(System.nanoTime() - t) / 1_000_000} ms (${e.javaClass.simpleName})"
        }
    }

    /**
     * 0.63.5: the Shield found films on Wikidata but got no posters, so the whole way once with a well-known film:
     * Wikidata, the Wikipedia article's picture, and the picture's download (the same code as a scan).
     */
    private fun filmPosterProbe(context: Context): List<String> {
        val t = System.nanoTime()
        val f = java.io.File(context.cacheDir, "film-probe.json")
        return try {
            f.delete()
            val l = io.github.patschgoo.anibox.home.OtherLookup(f, io.github.patschgoo.anibox.home.HomeEngine.Http.Real)
            val hit = l.lookUp("probe", "Inception (2010)", "movie")
            val name = "Film posters (Wikidata + Wikipedia)"
            val ms = { (System.nanoTime() - t) / 1_000_000 }
            when {
                hit == null -> listOf("$name: the test film wasn't found (${l.filmLine()}) in ${ms()} ms")
                hit.poster.isEmpty() -> listOf("$name: film found, no picture (${l.filmLine()}) in ${ms()} ms")
                else -> {
                    val data = io.github.patschgoo.anibox.home.HomeEngine.Http.Real.bytes(hit.poster, 15_000_000)
                    if (data == null) listOf("$name: picture found on ${java.net.URI(hit.poster).host}, but its download failed (see the log) in ${ms()} ms")
                    else listOf("$name: ok, picture ${data.size / 1024} KB in ${ms()} ms")
                }
            }
        } catch (e: Exception) {
            listOf("Film posters (Wikidata + Wikipedia): stopped (${e.javaClass.simpleName}: ${e.message.orEmpty().substringBefore('?').take(80)})")
        } finally {
            f.delete()
        }
    }

    // -- 6 memory and speed -------------------------------------------------------------------------------------------

    private fun memory(context: Context, g: AppGraph): List<String> {
        val out = ArrayList<String>()
        val rt = Runtime.getRuntime()
        val am = context.getSystemService(ActivityManager::class.java)
        val mi = ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }
        out += "AniBox may use: ${mb(rt.maxMemory())} (normal ${am?.memoryClass} MB, large ${am?.largeMemoryClass} MB); uses now ${mb(rt.totalMemory() - rt.freeMemory())}"
        out += "Whole app now: ${android.os.Debug.getPss() / 1024} MB; device: ${gb(mi.totalMem)} in all, ${gb(mi.availMem)} free" +
            (if (mi.lowMemory) ", Android says memory is low" else "") + (if (am?.isLowRamDevice == true) ", a low-memory device" else "")
        out += "Processors: ${rt.availableProcessors()}"
        val st = g.settings
        out += "Last library scan here: ${if (st.homeLastRun > 0) Date(st.homeLastRun).toString() else "never"}${if (st.homeLastResult.isNotEmpty()) " (${st.homeLastResult})" else ""}"
        // how long the library takes: reading library.json again, timed (as at each start)
        val t = System.nanoTime()
        val lib = g.sync.library.value
        if (lib != null) {
            val shows = lib.shows.size
            val sorted = lib.shows.sortedBy { it.title.lowercase() }.size
            out += "Sorting the $shows shows by title: ${(System.nanoTime() - t) / 1_000_000} ms ($sorted)"
        }
        // the log's own timings: scans, syncs, library.json
        val timed = Regex("Library run done|Sync done|library\\.json read|Library: \\d+ shows")
        DebugLog.recent().filter { timed.containsMatchIn(it) }.takeLast(8).forEach { out += "  log: $it" }
        out += DebugReport.exitLines(context)
        return out
    }
}
