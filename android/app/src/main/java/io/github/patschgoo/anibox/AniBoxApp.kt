package io.github.patschgoo.anibox

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import io.github.patschgoo.anibox.data.AppSettings
import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.data.DeviceIdentity
import io.github.patschgoo.anibox.data.SyncRepository
import io.github.patschgoo.anibox.net.Credentials
import io.github.patschgoo.anibox.net.HostResolver
import io.github.patschgoo.anibox.net.Link
import io.github.patschgoo.anibox.net.NetBios
import io.github.patschgoo.anibox.net.ShareAccess
import io.github.patschgoo.anibox.sync.ProgressStore
import kotlinx.coroutines.launch
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** The app's parts, made once per process. */
class AppGraph(context: Context) {
    private val app = context.applicationContext
    val settings = AppSettings(app)

    init {
        // 0.52.0 (map I52): a new install (or one just reset) gets its Sync folder in its own storage at once
        io.github.patschgoo.anibox.data.OwnSync.ensure(app, settings)
    }

    val credentials = Credentials(java.io.File(app.filesDir, "signin.json"))
    val store = ProgressStore(java.io.File(app.filesDir, "progress")).also { it.switchProfile(settings.profile) } // whoever watched last
    val resolver = HostResolver(
        saved = { settings.savedFor(it) },
        dns = { dnsLookup(it) },
        netbios = { NetBios.lookup(it, broadcastAddresses(app)) },
        reachable = { ShareAccess.answers(it) },
    )
    val shares = ShareAccess(credentials, settings, resolver, link = { link(app) })
    val sync = SyncRepository(
        app.filesDir, settings, credentials, store, shares,
        DeviceIdentity.journalName(app.filesDir, Build.MODEL ?: "phone").also { j ->
            // 0.68.0 ("Shared with"): shows another device keeps to itself are left out of this device's library
            io.github.patschgoo.anibox.sync.LibraryParser.selfId = io.github.patschgoo.anibox.data.ShareMyFiles.idFor(j)
        },
    )

    /** Work that must finish even when the screen that started it closes (the last progress lines). */
    val scope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO +
            // 0.36.2: background work that fails is logged; it never closes the app
            kotlinx.coroutines.CoroutineExceptionHandler { _, e -> DebugLog.e("app", "Background work failed: ${e.stackTraceToString().take(4000)}") },
    )

    /** Episodes kept on this phone (in the app's own storage: removed with the app, no permission needed). */
    val downloads = io.github.patschgoo.anibox.data.Downloads(
        java.io.File(app.getExternalFilesDir(null) ?: app.filesDir, "downloads").also { it.mkdirs() }, scope,
    )

    /** Banners and episode pictures from the web, cached in the app's cache folder. */
    val webImages = io.github.patschgoo.anibox.data.WebImages(java.io.File(app.cacheDir, "web-images")) { settings.onlinePictures }

    /** "This device keeps the library" (the Shield as home base). */
    /** 0.60.0 (D8 "Wrong date?"): home videos' dates set by hand on this device, used for sorting and library.json. */
    val homeDates = io.github.patschgoo.anibox.home.HomeDates(java.io.File(app.filesDir, "home-dates.json")).also { d ->
        sync.dateOverlay = { lib -> d.apply(lib) }
    }

    val home = io.github.patschgoo.anibox.data.HomeBase(app, settings, sync, scope).also { h ->
        h.settingsName = { settings.deviceName }
        h.handDates = { homeDates.all() }
        h.onSeen = { settings.redraw() } // 0.61.1
    }

    /** Share my files on this device (0.36.0, step 3): off until you turn it on in Settings. */
    /** 0.66.0 (risk check R5): Share my files and the party page answer only at home (or over Tailscale). */
    val homeGate = io.github.patschgoo.anibox.data.HomeGate(settings) {
        io.github.patschgoo.anibox.net.HomeNet.networkIds(home.ownAddress(), routers = { io.github.patschgoo.anibox.net.HomeNet.routerIds(app) })
    }

    val share = io.github.patschgoo.anibox.data.ShareMyFiles(app, settings, scope, home, sync.journalName, homeGate).also { sh ->
        sync.ownHost = { sh.entry() }
        sync.ownHostId = sh.id
        sh.library = { sync.fullLibrary }
        sh.onLevels = { home.markShared() }
        sh.refresh()
    }


    /** Which device holds each file and whether it answers now (0.36.0, "Every device a host", step 2). */
    val devices = io.github.patschgoo.anibox.net.DeviceStatus(scope) { sync.hints(it) }.also { d ->
        d.ownHostId = share.id
        d.isLocalHost = { s -> home.available() && s.share.startsWith("External USB drive-", ignoreCase = true) && s.host.equals(home.deviceName(), ignoreCase = true) }
    }

    /** The other AniBox devices on the home Wi-Fi, and this one announced to them while the app is open (0.33.0). */
    val nearby = io.github.patschgoo.anibox.net.Nearby(app) {
        val tv = app.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK)
        val t = settings.target?.takeIf { !it.isHere } // 0.52.0: a Sync folder in its own storage is no share to offer
            ?.takeIf { homeGate.atHome() } // review SEC-004: a network that isn't home doesn't hear where the Sync folder is
        // The drives are here: the address to tell the others is this device's own.
        val local = t != null && io.github.patschgoo.anibox.net.LocalDrives.root(t.share) != null
        io.github.patschgoo.anibox.net.Nearby.Own(
            settings.showNearby, settings.nearbyId,
            if (tv) io.github.patschgoo.anibox.net.NearbyInfo.KIND_TV else io.github.patschgoo.anibox.net.NearbyInfo.KIND_PHONE,
            home.displayName(), BuildConfig.VERSION_NAME,
            // Security review #1: a device that pairs is reached only at the address it proves, so the drives' own
            // address is always announced (its pairing code lives in Nearby, only while "Link a phone or PC" is open).
            if (local && t != null && t.address.isEmpty()) t.copy(address = home.ownAddress()) else t,
        )
    }.also { n ->
        settings.forgetOldPairCode()
        // review LOGIC-010: the PC's "Counts as watched at" from library.json, 95 % without one
        scope.launch { sync.library.collect { lib -> io.github.patschgoo.anibox.sync.ProgressStore.watchedAt = io.github.patschgoo.anibox.sync.ProgressStore.watchedAtFrom(lib?.prefs) } }
        // review SEC-004: at home or not decides whether the Sync folder's place is announced
        scope.launch {
            var last: Boolean? = null
            homeGate.state.collect { st -> if (last != null && last != st.atHome) n.refresh(); last = st.atHome }
        }
    }

    /** 0.60.0 (review B4): router ports a previous run opened and never closed (it crashed) are taken back. */
    private val upnpCleanUp = io.github.patschgoo.anibox.net.link.Upnp.let { u ->
        u.openedFile = java.io.File(app.filesDir, "upnp-opened.json")
        scope.launch(kotlinx.coroutines.Dispatchers.IO) { runCatching { u.cleanUp() } }
    }

    /** AniBox Link (0.40.0, map I42): your AniBox devices reach each other from anywhere, nobody else. */
    val linkRepo = io.github.patschgoo.anibox.data.LinkRepo(app, settings, scope, home, share).also { l ->
        shares.viaLink = { h, hints -> l.smbVia(h, hints) }
        shares.linkAlive = { port -> l.forwardAlive(port) }
        io.github.patschgoo.anibox.net.HostLink.viaLink = { l.hostVia(it) }
        // 0.53.0: with the name and kind it announced (an old self of it doesn't count toward Max linked devices)
        nearby.linkKey = { offer, count, who ->
            val d = if (who.isEmpty()) null else nearby.found.value.firstOrNull { it.id == who }
            l.keyFor(offer, count, who, name = d?.name.orEmpty(), kind = d?.kind.orEmpty())
        }
        io.github.patschgoo.anibox.net.NearbyInfo.linkOffer = { l.offer() }
        io.github.patschgoo.anibox.net.NearbyInfo.myId = { settings.nearbyId }
        l.busy = { downloads.states.value.values.any { !it.ready && it.error == null } }
    }

    /** Link by Plex account (0.55.0, map I55): devices on the same Plex account link by themselves. */
    /** 0.56.0 (I56): find your AniBoxes through Tailscale with an optional read-only key. */
    val tsFind = io.github.patschgoo.anibox.data.TsFindRepo(app).also { t -> nearby.tsPeers = { t.peers() } }

    /** Shared links (0.59.0, map I57): share this device with one friend's device, watch what friends share here. */
    val guest = io.github.patschgoo.anibox.data.GuestRepo(app, settings, sync, home, shares, scope).also { g ->
        g.linkOn = { linkRepo.on } // 0.60.0 (review B3): shares follow the AniBox Link switch
        g.start()
    }
    val plexLink = io.github.patschgoo.anibox.data.PlexLinkRepo(app, settings, scope, linkRepo).also { p ->
        nearby.plexFp = { p.txtFp() }
        linkRepo.onRemoved = { ids -> p.block(ids) } // 0.60.0 (review A6): removed/left devices don't link again by themselves
        linkRepo.linkedByPlex = { p.linkedByPlex(it) }
        p.found = { nearby.found.value }
        p.onChanged = { nearby.refresh() }
    }

    /** One-tap linking on the same network (0.46.0, map I45): asks, Accept/Decline, Ask me / Always accept. */
    val linkAsk = io.github.patschgoo.anibox.data.LinkAskRepo(app, settings, scope, home, linkRepo, plexLink).also { a ->
        nearby.askPort = { a.port() }
        nearby.askStart = { a.start(); plexLink.start() }
        nearby.askStop = { a.stop(); plexLink.stop() }
        plexLink.asker = { d -> a.autoAsk(d) }
        linkRepo.onSwitch = { nearby.refresh(); guest.linkSwitched() }
        a.onRenamed = { nearby.refresh(); linkRepo.sync(true) }
        a.heard = { nearby.candidates() }
    }

    /**
     * 0.52.0 (map I50, I52): this device's own Sync folder offered to linked devices (`sync`), their files fetched here,
     * Change… moving it; and what linked devices see about this one (ABOUT: its libraries and the Sync folder's place).
     */
    val ownSync = io.github.patschgoo.anibox.data.OwnSync(app, settings, sync, home, linkRepo, scope).also { o ->
        linkRepo.answerHeld = { take -> o.answerHeld(take) } // 0.66.0 (risk check R4)
        // 0.66.0 (user, 2026-12-06): shows of a device that left stay greyed out; Hide / Show again on the Link card
        sync.goneOverlay = { lib ->
            val r = io.github.patschgoo.anibox.sync.GoneDevices.apply(lib, linkRepo.knownNames(), linkRepo.memberNames(),
                setOf(home.displayName(), home.deviceName()), linkRepo.hiddenGone())
            linkRepo.gone.value = r.gone
            r.library
        }
        linkRepo.onGoneChanged = { sync.reshow() }
        linkRepo.aboutNow = {
            val lib = sync.decided ?: sync.library.value
            // 0.71.0: an "Only this device" library isn't named to the other devices either
            val levels = settings.sharedWith
            val picks = (if (settings.homeBase) settings.homePicks else emptyList())
                .filter { io.github.patschgoo.anibox.sync.SharedWith.shared(io.github.patschgoo.anibox.sync.SharedWith.level(levels, it.name)) }
            Pair(picks.map { p -> p.name to (lib?.shows?.count { it.library == p.name } ?: 0) }, settings.target?.display.orEmpty())
        }
        o.start()
        scope.launch { sync.library.collect { linkRepo.aboutChanged() } }
        scope.launch { settings.version.collect { linkRepo.aboutChanged() } }
    }

    /** New episodes out, what's missing per show and statistics (step 4 of the home-base plan). */
    val extras = io.github.patschgoo.anibox.data.ExtrasRepo(java.io.File(app.filesDir, "extras"), home, scope)
    val discover = io.github.patschgoo.anibox.data.DiscoverRepo(java.io.File(app.filesDir, "discover"))
    /** Movie night (0.32.0): the guests' page and the shared list. */
    val party = io.github.patschgoo.anibox.party.MovieNight({ sync.library.value }, { home.ownAddress() }, gate = { homeGate.allows(it) })

    /** Your own TV channels from the PC, which this device goes on airing by itself. */
    val channels = io.github.patschgoo.anibox.data.ChannelsRepo(java.io.File(app.filesDir, "channels"))

    /** The TV home screen's Continue watching row (Android TV only; tv/WatchNext.kt). */
    val watchNext = io.github.patschgoo.anibox.tv.WatchNextPublisher(app, sync, store, scope, { lib -> settings.spoilerFree(lib.prefs) }) { lib ->
        val f = settings.skipFillers(lib.prefs)
        val r = settings.skipRecaps(lib.prefs)
        val skip: (io.github.patschgoo.anibox.sync.Episode) -> Boolean = { e -> io.github.patschgoo.anibox.library.EpisodeSkip.passOver(e, f, r) }
        skip
    }

    /** A notice when the library brings new episodes of a show you're watching. */
    val newEpisodes = io.github.patschgoo.anibox.data.EpisodeNotices(app, java.io.File(app.filesDir, "seen-episodes.json"), settings)
        .also { io.github.patschgoo.anibox.data.watchEpisodeNotices(it, sync, store, scope) }

    /** Smart downloads: a watched download goes, the next episodes come. */
    val smartDownloads = io.github.patschgoo.anibox.data.SmartDownloads(settings, sync, store, downloads, scope, { link(app).kind != io.github.patschgoo.anibox.net.Link.Kind.MOBILE }, { downloadRequest(it) }, java.io.File(app.filesDir, "smart-downloads.json"))

    /** What to copy for one episode: the video and its subtitle files in your languages (null = no share for it). */
    fun downloadRequest(e: io.github.patschgoo.anibox.sync.Episode): io.github.patschgoo.anibox.data.Downloads.Request? {
        val lib = sync.library.value ?: return null
        val share = lib.share(e.share) ?: return null
        val c = shares.connection(share.host, share.share, sync.hints(share.host, share.address, share.tailscale), io.github.patschgoo.anibox.net.Use.DOWNLOAD)
        val folder = e.path.substringBeforeLast('/', "")
        val names = try { c.list(folder).filter { !it.folder }.map { it.name } } catch (_: java.io.IOException) { emptyList() }
        val langs = settings.effectiveLanguages(lib.prefs).subs
        val subs = io.github.patschgoo.anibox.player.Sidecars.find(e.fileName, names, folder, langs).map { it.name to c.mediaSource(it.path) }
        return io.github.patschgoo.anibox.data.Downloads.Request(e.key, e.fileName to c.mediaSource(e.path), subs)
    }

    /** Subtitles online with your own keys (Jimaku, OpenSubtitles), kept in this app's storage. */
    val subtitles = io.github.patschgoo.anibox.data.SubtitlesRepo(java.io.File(app.filesDir, "subs"), { home.ownAddress() })

    /** Info files for Plex written by this device to its own drives (step 3 of the home-base plan). */
    val infoFiles = io.github.patschgoo.anibox.data.InfoFilesRepo(java.io.File(app.filesDir, "nfo"), sync, home, scope)

    /** MyAnimeList, AniList and Plex signed in on this device (step 3 of the home-base plan). */
    val lists = io.github.patschgoo.anibox.data.ListsRepo(
        java.io.File(app.filesDir, "lists"), settings, sync, store, scope, { home.ownAddress() },
    ).also { l ->
        home.onNewEpisodes = { shows, lib -> l.plexScan(shows.mapNotNull { io.github.patschgoo.anibox.data.ListsRepo.plexFolder(lib, it) }) }
        home.plex = { l.plexForScan()?.let { io.github.patschgoo.anibox.lists.PlexHomeInfo(it) } } // 0.64.0
    }

    /** Where to watch: streaming services per country, with your own TMDB key (the PC's 1.44 feature). */
    val watch = io.github.patschgoo.anibox.data.WatchRepo(java.io.File(app.filesDir, "watch"), home, lists, scope, { home.ownAddress() })

    /** "Show my channels in Plex": this device as a TV tuner for Plex Live TV (a test). */
    val liveTv by lazy { io.github.patschgoo.anibox.data.LiveTvRepo(app, this) }
    val burnIn by lazy { io.github.patschgoo.anibox.data.BurnInRepo(app, this) }

    /** The changes made on this device, with Undo (0.30.0). */
    val history = io.github.patschgoo.anibox.data.HistoryLog(java.io.File(app.filesDir, "history.jsonl"))

    /** 0.86.0: the kids lock (grown-up PIN to leave Kids, back to Kids by itself, bedtime and daily limit, PIN notes). */
    val kids = io.github.patschgoo.anibox.data.KidsLock(app, sync, settings, history) { home.deviceName() }

    /** Updates inside the app (Settings → About). */
    val update = io.github.patschgoo.anibox.data.AppUpdate(app, settings, scope)

    companion object {
        private val dnsPool = Executors.newCachedThreadPool { r -> Thread(r, "anibox-dns").apply { isDaemon = true } }

        /** Android's own name lookup, given up after 3 s (a name it can't find can hang much longer). */
        fun dnsLookup(name: String): List<String> = try {
            dnsPool.submit(Callable { InetAddress.getAllByName(name).filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress } })
                .get(3, TimeUnit.SECONDS)
        } catch (_: Exception) {
            emptyList()
        }

        /** Wi-Fi, mobile data or none, and whether a VPN (Tailscale) is on: only for the wording of "doesn't answer". */
        fun link(context: Context): Link {
            val cm = context.getSystemService(ConnectivityManager::class.java) ?: return Link.UNKNOWN
            val active = cm.activeNetwork ?: return Link(Link.Kind.NONE)
            val caps = cm.getNetworkCapabilities(active) ?: return Link.UNKNOWN
            val vpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            var kind = kindOf(caps)
            if (vpn && kind == Link.Kind.OTHER) {
                // The VPN's own entry may not say what it runs over: look at the phone's other networks.
                @Suppress("DEPRECATION")
                val under = cm.allNetworks.mapNotNull { cm.getNetworkCapabilities(it) }
                    .filterNot { it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) }.map { kindOf(it) }
                kind = when {
                    Link.Kind.WIFI in under -> Link.Kind.WIFI
                    Link.Kind.MOBILE in under -> Link.Kind.MOBILE
                    else -> Link.Kind.OTHER
                }
            }
            // Which networks these are (Android's numbers for the active one and for every Wi-Fi/cable one under a
            // VPN): another Wi-Fi counts as a change, mobile data coming and going in the background doesn't.
            @Suppress("DEPRECATION")
            val nets = (listOf(active) + cm.allNetworks.filter { n ->
                cm.getNetworkCapabilities(n)?.let { !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && kindOf(it) == Link.Kind.WIFI } == true
            }).map { it.networkHandle }.distinct().sorted().joinToString(",")
            return Link(kind, vpn, nets)
        }

        private fun kindOf(caps: NetworkCapabilities): Link.Kind = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> Link.Kind.WIFI
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> Link.Kind.MOBILE
            else -> Link.Kind.OTHER
        }

        /** The broadcast address of each IPv4 network this phone is on (Wi-Fi), then 255.255.255.255. */
        fun broadcastAddresses(context: Context): List<InetAddress> {
            val out = ArrayList<InetAddress>()
            try {
                val cm = context.getSystemService(ConnectivityManager::class.java)
                val lp = cm?.getLinkProperties(cm.activeNetwork)
                for (la in lp?.linkAddresses.orEmpty()) {
                    val a = la.address as? Inet4Address ?: continue
                    val prefix = la.prefixLength
                    if (prefix !in 8..30) continue
                    val ip = a.address.fold(0) { acc, b -> (acc shl 8) or (b.toInt() and 0xFF) }
                    val mask = if (prefix == 0) 0 else (-1 shl (32 - prefix))
                    val bc = ip or mask.inv()
                    out += InetAddress.getByAddress(byteArrayOf((bc ushr 24).toByte(), (bc ushr 16).toByte(), (bc ushr 8).toByte(), bc.toByte()))
                }
            } catch (_: Exception) {
            }
            out += InetAddress.getByName("255.255.255.255")
            return out
        }
    }
}

class AniBoxApp : Application() {
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        io.github.patschgoo.anibox.ui.Txt.context = this
        val wasReset = io.github.patschgoo.anibox.debug.CleanReset.applyPending(this) // before anything opens a file
        // 0.53.0: data that came back from a backup or a device transfer (no install marker) is wiped here, also before
        // anything opens a file; an install from before 0.53.0 only gets the marker
        val start = io.github.patschgoo.anibox.debug.CleanReset.guardRestored(this)
        DebugLog.init(java.io.File(filesDir, "logs"))
        if (wasReset) DebugLog.i("reset", "Reset to clean install done")
        when (start) {
            io.github.patschgoo.anibox.debug.CleanReset.Start.RESTORED ->
                DebugLog.i("reset", "Data from a backup or another device was found on a new install and wiped: AniBox starts clean")
            io.github.patschgoo.anibox.debug.CleanReset.Start.EXISTING -> DebugLog.i("reset", "Install marker written (an install from before 0.53.0)")
            else -> {}
        }
        DebugLog.i(
            "app",
            "AniBox ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) started on ${Build.MANUFACTURER} ${Build.MODEL}, " +
                "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}), ${Build.SUPPORTED_ABIS.joinToString(",")}",
        )
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        io.github.patschgoo.anibox.debug.CrashMarker.init(filesDir)
        io.github.patschgoo.anibox.debug.CrashMarker.checkExits(this) // 0.61.2: freezes and out-of-memory ends too
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            DebugLog.e("app", "Crash in ${t.name}: ${e.stackTraceToString().take(4000)}")
            io.github.patschgoo.anibox.debug.CrashMarker.write(io.github.patschgoo.anibox.debug.CrashMarker.crashText(t.name, e))
            DebugLog.files() // waits until the line is on disk
            previous?.uncaughtException(t, e)
        }
        io.github.patschgoo.anibox.net.LocalDrives.system = { systemDrives(this) }
        graph = AppGraph(this)
        // 0.83.0: updates by themselves (Settings → AniBox → Updates), only while AniBox isn't in use
        io.github.patschgoo.anibox.data.InUse.register(this)
        io.github.patschgoo.anibox.data.UpdateJob.schedule(this, graph.settings.autoUpdate)
        // "Show my channels in Plex" was on: the tuner comes back with the app.
        if (graph.liveTv.enabled) io.github.patschgoo.anibox.live.LiveTvService.start(this)
        // AniBox Link: phones while AniBox is in use, the Shield all the time.
        graph.linkRepo.watch(this)
        graph.linkRepo.sync()
        // 0.86.0 (kids lock 5 A): the screen goes off (a phone locked, the Shield asleep): back to the kids profile
        androidx.core.content.ContextCompat.registerReceiver(this, object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context, i: android.content.Intent) {
                graph.kids.flushWatch()
                graph.kids.backToKids("the screen went off")
            }
        }, android.content.IntentFilter(android.content.Intent.ACTION_SCREEN_OFF), androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        // 0.67.1 (the Shield's ANR of 7 Dec: Settings → TV opened "burnin" settings on the main thread while another
        // thread held Android's lock for this app's folders): every settings file and the folder list are opened once
        // here in the background, so a screen later finds them ready and never waits for that lock.
        Thread({
            for (name in WARM_PREFS) runCatching { getSharedPreferences(name, MODE_PRIVATE) }
            runCatching { graph.burnIn }
            io.github.patschgoo.anibox.data.AppDirs.external(this)
        }, "anibox-warm").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
    }

    companion object {
        /** The settings files screens open (warmed at start, see onCreate). */
        val WARM_PREFS = listOf("burnin", "cast", "first_test", "full_test", "guest", "identity", "link", "live_tv", "kids", "plexlink", "settings", "tsfind")
    }
}

val Context.graph: AppGraph get() = (applicationContext as AniBoxApp).graph

/**
 * The USB drives Android's storage service has mounted (the Shield's drives), with their names. Works without
 * any permission, unlike listing `/storage` on Android 11+.
 */
fun systemDrives(context: Context): List<io.github.patschgoo.anibox.net.LocalDrives.Drive> {
    val sm = context.getSystemService(android.os.storage.StorageManager::class.java) ?: return emptyList()
    return sm.storageVolumes.mapNotNull { v ->
        if (v.isPrimary || v.state != android.os.Environment.MEDIA_MOUNTED) return@mapNotNull null
        val dir = (if (Build.VERSION.SDK_INT >= 30) v.directory else null)
            ?: v.uuid?.let { java.io.File("/storage", it) } ?: return@mapNotNull null
        val label = try { v.getDescription(context) } catch (_: Exception) { null }?.trim()?.ifEmpty { null } ?: dir.name
        io.github.patschgoo.anibox.net.LocalDrives.Drive(dir, label, runCatching { dir.totalSpace }.getOrDefault(0L), runCatching { dir.usableSpace }.getOrDefault(0L))
    }
}
