package io.github.patschgoo.anibox

import android.content.ActivityNotFoundException
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import io.github.patschgoo.anibox.cast.CastFiles
import io.github.patschgoo.anibox.cast.TvCast
import io.github.patschgoo.anibox.cast.TvCastService
import io.github.patschgoo.anibox.debug.DebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.unit.dp
import io.github.patschgoo.anibox.ui.LocalTv
import io.github.patschgoo.anibox.ui.TvMenu
import io.github.patschgoo.anibox.ui.isTv
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Help
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.RateReview
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.github.patschgoo.anibox.data.SyncStatus
import io.github.patschgoo.anibox.library.Kind
import io.github.patschgoo.anibox.library.Sort
import io.github.patschgoo.anibox.player.PlayerActivity
import io.github.patschgoo.anibox.sync.Episode
import io.github.patschgoo.anibox.sync.Show
import io.github.patschgoo.anibox.ui.AniBoxTheme
import io.github.patschgoo.anibox.ui.AniColors
import io.github.patschgoo.anibox.ui.HomeScreen
import io.github.patschgoo.anibox.ui.LibraryFilter
import io.github.patschgoo.anibox.ui.LibraryScreen
import io.github.patschgoo.anibox.ui.LocalPosters
import io.github.patschgoo.anibox.ui.PosterLoader
import io.github.patschgoo.anibox.ui.PosterMemory
import io.github.patschgoo.anibox.ui.SettingsActions
import io.github.patschgoo.anibox.ui.SettingsScreen
import io.github.patschgoo.anibox.ui.SettingsUi
import io.github.patschgoo.anibox.ui.SetupActions
import io.github.patschgoo.anibox.ui.SetupScreen
import io.github.patschgoo.anibox.ui.ShowScreen
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(AniColors.bg.toArgb()), SystemBarStyle.dark(AniColors.bg.toArgb()))
        super.onCreate(savedInstanceState)
        val posters = PosterLoader { name ->
            if (name.startsWith("https://")) graph.webImages.load(name) else PosterMemory.decode(name, graph.sync.poster(name))
        }
        val tv = isTv(this)
        if (savedInstanceState == null) vm.fromOutside(intent)
        setContent {
            AniBoxTheme(tv = tv) {
                CompositionLocalProvider(LocalPosters provides posters) {
                    Root(vm, ::play, ::playOnTv, ::tuneIn, ::fromStart)
                }
            }
        }
        // Back from the player (or the background): the progress it saved shows at once; send what waits.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.syncIfStale()
                graph.sync.flush()
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        vm.fromOutside(intent)
    }

    /** CastApp's answer to a queue: anything but "ok" or "cancelled" is said. */
    private val castLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val status = r.data?.getStringExtra("status") ?: if (r.resultCode == RESULT_OK) "ok" else "cancelled"
        if (status == "ok") {
            // CastApp took it: the queue before is forgotten, and AniBox stays running while the TV reads from it
            CastFiles.accept(this, CastFiles.pending)
            TvCastService.start(this, castTitle, castCount)
        }
        if (status != "ok" && status != "cancelled") {
            DebugLog.w("cast", "CastApp answered $status")
            Toast.makeText(this, getString(R.string.cast_failed, status), Toast.LENGTH_LONG).show()
        }
    }

    private var castTitle = ""
    private var castCount = 0
    private val notifyAsk = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    /** "Play on TV" (A1): the queue goes to CastApp, whose sheet picks the TV. */
    private fun playOnTv(show: Show, episode: Episode, fromStart: Boolean) {
        val lib = graph.sync.library.value ?: return
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED &&
            !getSharedPreferences("cast", MODE_PRIVATE).getBoolean("askedNotify", false)
        ) {
            getSharedPreferences("cast", MODE_PRIVATE).edit().putBoolean("askedNotify", true).apply()
            notifyAsk.launch(android.Manifest.permission.POST_NOTIFICATIONS) // for the "Playing on TV" line; asked once
        }
        lifecycleScope.launch {
            val intent = withContext(Dispatchers.IO) {
                try { TvCast.intent(this@MainActivity, lib, show, episode, fromStart) } catch (e: Exception) {
                    DebugLog.w("cast", "Couldn't build the queue for CastApp", e)
                    null
                }
            }
            if (intent == null) {
                Toast.makeText(this@MainActivity, R.string.cast_none, Toast.LENGTH_LONG).show()
                return@launch
            }
            try {
                castTitle = show.title
                castCount = org.json.JSONArray(intent.getStringExtra("queue") ?: "[]").length()
                castLauncher.launch(intent)
            } catch (e: ActivityNotFoundException) {
                Toast.makeText(this@MainActivity, getString(R.string.cast_failed, "not installed"), Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun play(show: Show, episode: Episode, fromStart: Boolean) {
        startActivity(PlayerActivity.intent(this, show.id, episode.key, fromStart))
    }

    private fun tuneIn(channelId: String) {
        startActivity(PlayerActivity.channel(this, channelId))
    }

    /** "Missed it?": what a channel just showed, from the start. */
    private fun fromStart(item: io.github.patschgoo.anibox.extras.ChItem) {
        startActivity(PlayerActivity.intent(this, item.sh, item.k, true))
    }
}

private enum class Tab { HOME, LIBRARY, REVIEW, SETTINGS, HELP }

@Composable
private fun Root(vm: MainViewModel, play: (Show, Episode, Boolean) -> Unit, playOnTv: (Show, Episode, Boolean) -> Unit, tuneIn: (String) -> Unit,
                 fromStart: (io.github.patschgoo.anibox.extras.ChItem) -> Unit) {
    val setupOpen by vm.setupOpen.collectAsState()
    if (setupOpen) {
        val state by vm.setup.collectAsState()
        BackHandler(enabled = state.step != SetupStep.CHOOSE || state.fromSettings) { vm.setupBack() }
        val actions = remember(vm) {
            object : SetupActions {
                override fun step(step: SetupStep) = vm.setupStep(step)
                override fun back() { vm.setupBack() }
                override fun qrText(text: String) = vm.useQrText(text)
                override fun typed(host: String, share: String, folder: String) = vm.useTyped(host, share, folder)
                override fun connect(user: String, password: String, address: String) = vm.connect(user, password, address)
                override fun useLocal() = vm.useLocal()
                override fun startWithoutPc() = vm.startWithoutPc()
            }
        }
        SetupScreen(state, actions)
        return
    }
    val library by vm.library.collectAsState()
    val progress by vm.progress.collectAsState()
    val downloads by vm.downloads.collectAsState()
    val status by vm.status.collectAsState()
    val settingsVersion by vm.settingsVersion.collectAsState()
    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    var showId by rememberSaveable { mutableStateOf<String?>(null) }
    var kind by rememberSaveable { mutableStateOf<Kind?>(null) }
    var atype by rememberSaveable { mutableStateOf("") }
    var libName by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf(Sort.TITLE) }
    var watchState by rememberSaveable { mutableStateOf(io.github.patschgoo.anibox.library.WatchState.ALL) }
    /** Counts the TV menu's Search presses: the Library page opens its search box for each. */
    var searchAsk by remember { mutableStateOf(0) }
    var langFilter by rememberSaveable { mutableStateOf(io.github.patschgoo.anibox.library.LangFilter.NONE) }
    var wwFilter by rememberSaveable { mutableStateOf("") }
    /** An entry that isn't in your library ("mal:123", "tv:456"), opened from search or "Now on …". */
    var entry by rememberSaveable { mutableStateOf<String?>(null) }
    /** The show opened last: Home puts the remote's focus back on its card. */
    var lastShow by rememberSaveable { mutableStateOf<String?>(null) }
    val lib = library
    val open = showId?.let { lib?.show(it) }
    val tvDevice = LocalTv.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val castApp = remember { TvCast.castApp(context) }
    val openShow: (Show) -> Unit = { showId = it.id; lastShow = it.id }
    val decide = remember(vm) { decideActions(vm) }
    val whoOpen by vm.whoOpen.collectAsState()
    val pinFor by vm.pinFor.collectAsState()
    androidx.compose.runtime.LaunchedEffect(lib != null) { vm.maybeAskWho() }
    // The TV home screen's Continue watching and the remote's search (voice or typed) land here.
    val outside by vm.outside.collectAsState()
    androidx.compose.runtime.LaunchedEffect(outside, lib != null) {
        val o = outside ?: return@LaunchedEffect
        if (lib == null) return@LaunchedEffect
        vm.outside.value = null
        when (o) {
            is MainViewModel.Outside.Play -> lib.show(o.show)?.let { s ->
                showId = s.id; lastShow = s.id
                s.episodes.firstOrNull { it.key == o.episode }?.let { e -> play(s, e, false) }
            }
            is MainViewModel.Outside.Open -> lib.show(o.show)?.let { s -> entry = null; showId = s.id; lastShow = s.id }
            is MainViewModel.Outside.Search -> { showId = null; entry = null; query = o.text; tab = Tab.LIBRARY; searchAsk++ }
        }
    }
    androidx.compose.runtime.LaunchedEffect(lib?.generated) { vm.graph.watch.usePcPrefs(lib) }
    pinFor?.let { p ->
        io.github.patschgoo.anibox.ui.PinDialog(p, { pin -> vm.enterPin(pin) }, onDone = {}, onDismiss = vm::cancelPin)
    }
    if (whoOpen) {
        BackHandler { vm.closeWho() }
        io.github.patschgoo.anibox.ui.WhoScreen(vm.graph.sync.profiles, vm.graph.store.profile) { vm.pickWho(it.id) }
        return
    }

    BackHandler(enabled = entry != null || open != null || tab != Tab.HOME) {
        if (entry != null) entry = null else if (open != null) showId = null else tab = Tab.HOME
    }

    // Help: the Help tab, and "Help for this page" from a page's "?" (or the remote's menu button).
    val help = remember(tvDevice) { io.github.patschgoo.anibox.ui.loadHelp(context, tvDevice) }
    var helpFor by remember { mutableStateOf<String?>(null) }
    var helpStart by rememberSaveable { mutableStateOf<String?>(null) }
    val goto: (String) -> Unit = { where ->
        showId = null
        tab = when (where) { "library" -> Tab.LIBRARY; "review" -> Tab.REVIEW; "settings" -> Tab.SETTINGS; else -> Tab.HOME }
    }
    val screen = if (open != null) "show" else tab.name.lowercase()
    helpFor?.let { s ->
        help.forScreen(s)?.let { t ->
            io.github.patschgoo.anibox.ui.HelpSheet(help, t, goto, onAll = { id -> helpStart = id; showId = null; tab = Tab.HELP }, onClose = { helpFor = null })
        }
    }

    val content: @Composable () -> Unit = {
        val e = entry
        if (e != null) {
            io.github.patschgoo.anibox.ui.WhereEntryScreen(e, lib, vm.graph.watch, onBack = { entry = null }) { entry = null; openShow(it) }
        } else if (open != null && lib != null) {
            ShowScreen(
                show = open,
                progress = progress,
                playable = { lib.playable(it) },
                onBack = { showId = null },
                onPlay = { e, fromStart -> play(open, e, fromStart) },
                onWatched = { keys, w -> vm.setWatched(keys, w) },
                onTv = if (castApp != null && !tvDevice) { e, fromStart -> playOnTv(open, e, fromStart) } else null,
                downloads = downloads,
                onDownload = if (!tvDevice) vm::download else null,
                onRemoveDownload = if (!tvDevice) vm::removeDownload else null,
                decide = { io.github.patschgoo.anibox.ui.ShowDecideCard(open, decide, Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) },
                tracking = { io.github.patschgoo.anibox.ui.TrackingBox(open, progress, vm.graph.lists, Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) },
                missing = { io.github.patschgoo.anibox.ui.WhereShowBox(open, vm.graph.watch, Modifier.padding(horizontal = 20.dp, vertical = 8.dp)); lib?.let { l -> io.github.patschgoo.anibox.ui.MissingBox(open, l, vm.graph.extras, Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) } },
            )
        } else {
            when (tab) {
                Tab.HOME -> HomeScreen(
                    library = lib,
                    progress = progress,
                    status = status,
                    onSync = vm::syncNow,
                    onSignInAgain = vm::signInAgain,
                    onPlay = { s, e -> play(s, e, false) },
                    onShow = openShow,
                    onLibrary = { name ->
                        kind = lib?.shows?.firstOrNull { it.library == name }?.let { io.github.patschgoo.anibox.library.Browse.kindOf(it) }
                        libName = name
                        atype = ""
                        tab = Tab.LIBRARY
                    },
                    onTv = if (castApp != null && !tvDevice) { s, e -> playOnTv(s, e, false) } else null,
                    focusShow = lastShow,
                    notices = {
                        lib?.takeIf { it.channels.isNotEmpty() }?.let { l ->
                            var tick by remember { mutableStateOf(0) }
                            LaunchedEffect(l.generated) { while (true) { kotlinx.coroutines.delay(60_000); tick++ } }
                            var list by remember { mutableStateOf(emptyList<io.github.patschgoo.anibox.data.ChannelNow>()) }
                            LaunchedEffect(l, tick) {
                                list = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { vm.graph.channels.now(l, vm.graph.store.all()) }
                            }
                            io.github.patschgoo.anibox.ui.ChannelsBlock(list, tuneIn, fromStart)
                        }
                        val airing by vm.graph.extras.airing.collectAsState()
                        lib?.let { l ->
                            LaunchedEffect(l.generated) { vm.graph.extras.refresh(l, progress) }
                            val items = remember(l, progress, airing) { vm.graph.extras.newEpisodes(l, progress) }
                            io.github.patschgoo.anibox.ui.NewEpisodesBlock(items, openShow)
                        }
                        io.github.patschgoo.anibox.ui.WhereNewsBlock(vm.graph.watch, lib) { entry = it }
                    },
                    footer = {
                        lib?.let { l ->
                            val st = remember(l, progress) { vm.graph.extras.stats(l, progress) }
                            io.github.patschgoo.anibox.ui.StatsBlock(st)
                        }
                    },
                )
                Tab.LIBRARY -> LibraryScreen(
                    library = lib,
                    progress = progress,
                    filter = LibraryFilter(kind, atype, libName, query, sort, watchState, langFilter, wwFilter),
                    onFilter = { f -> kind = f.kind; atype = f.atype; libName = f.library; query = f.query; sort = f.sort; watchState = f.state; langFilter = f.lang; wwFilter = f.ww },
                    onShow = openShow,
                    syncing = status == SyncStatus.Running,
                    onSync = vm::syncNow,
                    searchAsk = searchAsk,
                    where = run {
                        val ws by vm.graph.watch.state.collectAsState()
                        var flags by remember { mutableStateOf(emptyMap<String, Pair<Boolean, Boolean>>()) }
                        LaunchedEffect(lib, ws.version, ws.ready, ws.country, ws.mine, ws.paid) { flags = lib?.let { vm.graph.watch.libraryFlags(it) }.orEmpty() }
                        flags
                    },
                    searchMore = { q -> io.github.patschgoo.anibox.ui.WhereSearchBlock(q, lib, vm.graph.watch, { entry = it }) { vm.titles(true) } },
                )
                Tab.REVIEW -> io.github.patschgoo.anibox.ui.ReviewScreen(lib, decide, openShow)
                Tab.HELP -> io.github.patschgoo.anibox.ui.HelpScreen(help, helpStart, goto)
                Tab.SETTINGS -> {
                    val ui = remember(settingsVersion, status, lib, progress) { settingsUi(vm, status) }
                    val homeState by vm.graph.home.state.collectAsState()
                    val updateState by vm.graph.update.state.collectAsState()
                    SettingsScreen(
                        ui, remember(vm) { settingsActions(vm) },
                        homeBase = {
                            val h = vm.graph.home
                            val s = vm.graph.settings
                            val homeUi = remember(settingsVersion, homeState, lib) {
                                io.github.patschgoo.anibox.ui.HomeUi(
                                    available = h.available(), on = s.homeBase, state = homeState,
                                    lastRun = s.homeLastRun, lastResult = s.homeLastResult, picks = s.homePicks,
                                    folderHere = h.syncFolder() != null,
                                )
                            }
                            io.github.patschgoo.anibox.ui.HomeBaseCard(homeUi, remember(vm) { homeActions(vm) })
                        },
                        locks = { io.github.patschgoo.anibox.ui.LibraryLocksCard(lib, decide) },
                        lists = {
                            io.github.patschgoo.anibox.ui.ListsCard(vm.graph.lists)
                            io.github.patschgoo.anibox.ui.SubsCard(vm.graph.subtitles)
                            io.github.patschgoo.anibox.ui.WhereCard(vm.graph.watch)
                        },
                        infoFiles = {
                            if (vm.graph.home.available()) {
                                io.github.patschgoo.anibox.ui.InfoFilesCard(vm.graph.infoFiles, lib)
                                io.github.patschgoo.anibox.ui.LiveTvCard(vm.graph.liveTv)
                                io.github.patschgoo.anibox.ui.BurnInCard(vm.graph.burnIn)
                            }
                        },
                        update = {
                            io.github.patschgoo.anibox.ui.UpdateLine(updateState, remember(vm) {
                                object : io.github.patschgoo.anibox.ui.UpdateActions {
                                    override fun check() = vm.graph.update.check()
                                    override fun install() = vm.graph.update.install()
                                }
                            })
                        },
                    )
                }
            }
        }
    }

    val openHelp: (String) -> Unit = { s -> helpFor = s }
    if (LocalTv.current) {
        // TV: a menu on the left (Left reaches it from any page), the page on the right; no bottom bar.
        // The remote's menu button opens the help for the page on screen.
        androidx.compose.runtime.CompositionLocalProvider(io.github.patschgoo.anibox.ui.LocalHelp provides openHelp) {
            Row(
                Modifier.fillMaxSize().background(AniColors.bg).onPreviewKeyEvent { e ->
                    if (e.key == Key.Menu && e.type == KeyEventType.KeyUp && tab != Tab.HELP) { helpFor = screen; true }
                    else e.key == Key.Menu && tab != Tab.HELP
                },
            ) {
                if (open == null) TvMenu(tab.ordinal, { tab = Tab.entries[it]; if (Tab.entries[it] == Tab.HELP) helpStart = null }) { tab = Tab.LIBRARY; searchAsk++ }
                Box(Modifier.weight(1f).fillMaxHeight().background(AniColors.bg).padding(top = 12.dp)) { content() }
            }
        }
        return
    }

    Scaffold(
        containerColor = AniColors.bg,
        bottomBar = {
            if (open == null) {
                NavigationBar(containerColor = AniColors.s1) {
                    val colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = AniColors.acc,
                        selectedTextColor = AniColors.text,
                        indicatorColor = AniColors.s2,
                        unselectedIconColor = AniColors.muted,
                        unselectedTextColor = AniColors.muted,
                    )
                    NavigationBarItem(tab == Tab.HOME, { tab = Tab.HOME }, { Icon(Icons.Filled.Home, null) }, label = { Text(stringResource(R.string.tab_home)) }, colors = colors)
                    NavigationBarItem(tab == Tab.LIBRARY, { tab = Tab.LIBRARY }, { Icon(Icons.Filled.VideoLibrary, null) }, label = { Text(stringResource(R.string.tab_library)) }, colors = colors)
                    NavigationBarItem(tab == Tab.REVIEW, { tab = Tab.REVIEW }, { Icon(Icons.Filled.RateReview, null) }, label = { Text(stringResource(R.string.tab_review)) }, colors = colors)
                    NavigationBarItem(tab == Tab.SETTINGS, { tab = Tab.SETTINGS }, { Icon(Icons.Filled.Settings, null) }, label = { Text(stringResource(R.string.tab_settings)) }, colors = colors)
                    NavigationBarItem(tab == Tab.HELP, { tab = Tab.HELP; helpStart = null }, { Icon(Icons.AutoMirrored.Filled.Help, null) }, label = { Text(stringResource(R.string.tab_help)) }, colors = colors)
                }
            }
        },
    ) { padding ->
        androidx.compose.runtime.CompositionLocalProvider(io.github.patschgoo.anibox.ui.LocalHelp provides openHelp) {
            Box(Modifier.fillMaxSize().background(AniColors.bg).padding(padding)) { content() }
        }
    }
}

private fun settingsUi(vm: MainViewModel, status: SyncStatus): SettingsUi {
    val g = vm.graph
    val lib = vm.library.value
    val s = g.settings
    return SettingsUi(
        target = s.target,
        status = status,
        pc = lib?.pc?.ifEmpty { null } ?: s.target?.pc.orEmpty(),
        journal = "progress/" + g.sync.journalName,
        pending = g.store.pendingCount(),
        addresses = s.addresses(),
        hosts = (listOfNotNull(s.target?.host) + lib?.shares?.map { it.host }.orEmpty()).distinctBy { it.lowercase() },
        inUse = (listOfNotNull(s.target?.host) + lib?.shares?.map { it.host }.orEmpty() + s.addresses().map { it.host })
            .mapNotNull { h -> g.shares.inUse(h)?.let { h.lowercase() to it.address } }.toMap(),
        audio = s.audioLangs,
        subs = s.subLangs,
        mode = s.subsMode,
        pcPrefs = lib?.prefs,
        autoplay = s.autoplay,
        resumeBack = s.resumeBack,
        hwdec = s.hardwareDecoding,
        onlinePictures = s.onlinePictures,
        skipOpenings = s.skipOpenings,
        skipEndings = s.skipEndings,
        version = BuildConfig.VERSION_NAME,
        profiles = g.sync.profiles,
        profile = g.store.profile,
        askWho = s.askWho,
        smartDownloads = s.smartDownloads,
        downloadsAhead = s.downloadsAhead,
        newEpisodeNotices = s.newEpisodeNotices,
        aniskip = s.aniskip,
        upscale = s.upscale,
        subLook = s.subLook,
        secondSubLang = s.secondSubLang,
    )
}

private fun decideActions(vm: MainViewModel): io.github.patschgoo.anibox.ui.DecideActions = object : io.github.patschgoo.anibox.ui.DecideActions {
    override fun decide(kind: String, show: String, value: String, library: String, confirmAsk: Boolean) = vm.decide(kind, show, value, library, confirmAsk)
    override suspend fun titles(download: Boolean) = vm.titles(download)
}

private fun homeActions(vm: MainViewModel): io.github.patschgoo.anibox.ui.HomeActions {
    val h = vm.graph.home
    return object : io.github.patschgoo.anibox.ui.HomeActions {
        override fun setOn(on: Boolean) = h.enable(on)
        override fun scanNow() = h.runNow()
        override suspend fun candidates() = h.candidates()
        override fun savePicks(picks: List<io.github.patschgoo.anibox.home.LibraryPick>) {
            vm.graph.settings.homePicks = picks
            h.runNow()
        }
        override fun phoneCode(): String? = h.phoneCode()
    }
}

private fun settingsActions(vm: MainViewModel): SettingsActions {
    val s = vm.graph.settings
    return object : SettingsActions {
        override fun syncNow() = vm.syncNow()
        override fun changeFolder() = vm.openSetup(signInOnly = false)
        override fun setProfile(id: String) = vm.setProfile(id)
        override fun setAskWho(on: Boolean) { s.askWho = on }
        override fun signInAgain() = vm.signInAgain()
        override fun setAddress(host: String, address: String, tailscale: String): String? {
            val a = address.trim()
            val t = tailscale.trim()
            val ip = io.github.patschgoo.anibox.sync.QrCode::isIpv4
            if (a.isEmpty() && t.isEmpty()) return io.github.patschgoo.anibox.ui.Txt.sOr(R.string.err_type_address, "Type the address as four numbers with dots, for example 192.168.0.20.")
            if ((a.isNotEmpty() && !ip(a)) || (t.isNotEmpty() && !ip(t))) {
                return io.github.patschgoo.anibox.ui.Txt.sOr(R.string.err_type_address, "Type the address as four numbers with dots, for example 192.168.0.20.")
            }
            s.setAddresses(host, a, t)
            vm.graph.shares.reset(host)
            return null
        }
        override fun forgetAddress(host: String) {
            s.forgetAddress(host)
            vm.graph.shares.reset(host)
        }
        override fun setAudio(text: String) { s.audioLangs = text }
        override fun setSubs(text: String) { s.subLangs = text }
        override fun setMode(mode: String) { s.subsMode = mode }
        override fun setAutoplay(on: Boolean) { s.autoplay = on }
        override fun setResumeBack(seconds: Int) { s.resumeBack = seconds }
        override fun setHwdec(on: Boolean) { s.hardwareDecoding = on }
        override fun setOnlinePictures(on: Boolean) { s.onlinePictures = on }
        override fun setSkipOpenings(on: Boolean) { s.skipOpenings = on }
        override fun setSkipEndings(on: Boolean) { s.skipEndings = on }
        override fun setSmartDownloads(on: Boolean) { s.smartDownloads = on }
        override fun setDownloadsAhead(n: Int) { s.downloadsAhead = n }
        override fun setNewEpisodeNotices(on: Boolean) { s.newEpisodeNotices = on }
        override fun setAniskip(on: Boolean) { s.aniskip = on }
        override fun setUpscale(mode: String) { s.upscale = mode }
        override fun setSubLook(look: io.github.patschgoo.anibox.player.SubLook) { s.subLook = look }
        override fun setSecondSubLang(code: String) { s.secondSubLang = code; if (code.isNotEmpty()) s.secondSubOn = true }
    }
}
