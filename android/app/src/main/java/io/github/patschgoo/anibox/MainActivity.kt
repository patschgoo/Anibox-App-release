package io.github.patschgoo.anibox

import android.content.ActivityNotFoundException
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import io.github.patschgoo.anibox.cast.CastQueue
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
import io.github.patschgoo.anibox.ui.AniLook
import io.github.patschgoo.anibox.ui.QuietButton
import io.github.patschgoo.anibox.ui.focusRing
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
                    Root(vm, ::play, { s, e, f -> playOnTv(s, e, f) }, ::tuneIn, ::fromStart, ::again, { s, e, ms -> playOnTv(s, e, false, ms) })
                    // 0.74.0: "Play on TV" asks which TV: AniBox casts by itself, CastApp is one more choice when it's there
                    val pick by io.github.patschgoo.anibox.ui.TvPick.request.collectAsState()
                    pick?.let { r ->
                        val castApp = remember { TvCast.castApp(this@MainActivity) }
                        io.github.patschgoo.anibox.ui.TvPickDialog(
                            onPick = { d -> io.github.patschgoo.anibox.ui.TvPick.request.value = null; castOwn(d, r) },
                            onCastApp = castApp?.let { { io.github.patschgoo.anibox.ui.TvPick.request.value = null; playThroughCastApp(r.show, r.episode, r.fromStart, r.atMs) } },
                            onDismiss = { io.github.patschgoo.anibox.ui.TvPick.request.value = null },
                        )
                    }
                    io.github.patschgoo.anibox.ui.AirPlayPinDialog() // 0.77.0: an Apple TV's code
                    io.github.patschgoo.anibox.ui.LinkAskDialogs(graph.linkAsk) // 0.46.0: "Link with …?" on any screen
                    io.github.patschgoo.anibox.ui.KeeperAskDialogs(graph.linkRepo) // 0.50.0: "Make … the key keeper?"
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
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    vm.idleCheck()
                    kotlinx.coroutines.delay(60_000)
                }
            }
        }
    }

    // Other AniBox devices on the Wi-Fi find this one, and it finds them, while the app is open (0.33.0).
    override fun onStart() {
        super.onStart()
        graph.nearby.start()
        graph.update.onAppOpened(this) // 0.83.0: an update that waits for Android's one tap
        graph.linkRepo.appOpened() // 0.87.0: a device missing for long is looked for every minute again
    }

    override fun onStop() {
        graph.nearby.stop()
        super.onStop()
    }

    // 0.86.0 (kids lock 5 A): a tap or a key counts as using AniBox; 30 minutes without: back to the kids profile
    override fun onUserInteraction() {
        super.onUserInteraction()
        graph.kids.touched()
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
            // 0.76.0: AniBox's own cast stops first, so the bar's and the notification's buttons reach CastApp's queue
            io.github.patschgoo.anibox.cast.own.OwnCast.stopForCastApp()
            // kept in the "cast" preferences: the activity may have been made again while CastApp's sheet was open
            val prefs = getSharedPreferences("cast", MODE_PRIVATE)
            TvCastService.start(this, prefs.getString(CAST_TITLE, "") ?: "", prefs.getInt(CAST_COUNT, 0), prefs.getString(CAST_REQUEST, "") ?: "")
        }
        if (status != "ok" && status != "cancelled") {
            DebugLog.w("cast", "CastApp answered $status")
            Toast.makeText(this, getString(R.string.cast_failed, status), Toast.LENGTH_LONG).show()
        }
    }

    private val notifyAsk = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    /** "Play on TV" (A1): the queue goes to CastApp, whose sheet picks the TV. */
    private fun playOnTv(show: Show, episode: Episode, fromStart: Boolean) { playOnTv(show, episode, fromStart, null) }

    private fun playOnTv(show: Show, episode: Episode, fromStart: Boolean, atMs: Long?) {
        if (graph.kids.blockedNow() != null) { // 0.86.0 (kids lock 9 A): not past bedtime or the limit on a TV either
            android.widget.Toast.makeText(this, getString(R.string.klock_tv_blocked), android.widget.Toast.LENGTH_LONG).show()
            return
        }
        askNotifyOnce()
        io.github.patschgoo.anibox.ui.TvPick.request.value = io.github.patschgoo.anibox.ui.TvPickRequest(show, episode, fromStart, atMs)
    }

    /** 0.74.0: AniBox's own casting to the picked TV (0.77.0: any kind, not only Chromecasts). */
    private fun castOwn(device: io.github.patschgoo.anibox.castkit.discovery.CastDevice, r: io.github.patschgoo.anibox.ui.TvPickRequest) {
        val lib = graph.sync.library.value ?: return
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                try { io.github.patschgoo.anibox.cast.own.OwnCast.start(this@MainActivity, device, lib, r.show, r.episode, r.fromStart, r.atMs) } catch (e: Exception) {
                    DebugLog.w("owncast", "Couldn't start casting", e)
                    false
                }
            }
            if (!ok) Toast.makeText(this@MainActivity, R.string.cast_none, Toast.LENGTH_LONG).show()
            else Toast.makeText(this@MainActivity, getString(R.string.owncast_starting, device.name), Toast.LENGTH_SHORT).show()
        }
    }

    private fun askNotifyOnce() {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED &&
            !getSharedPreferences("cast", MODE_PRIVATE).getBoolean("askedNotify", false)
        ) {
            getSharedPreferences("cast", MODE_PRIVATE).edit().putBoolean("askedNotify", true).apply()
            notifyAsk.launch(android.Manifest.permission.POST_NOTIFICATIONS) // for the "Playing on TV" line; asked once
        }
    }

    /** "Play on TV" through CastApp (A1, now one choice of the TV list): the queue goes to CastApp, whose sheet picks the TV. */
    private fun playThroughCastApp(show: Show, episode: Episode, fromStart: Boolean, atMs: Long?) {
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
                try { TvCast.intent(this@MainActivity, lib, show, episode, fromStart, atMs) } catch (e: Exception) {
                    DebugLog.w("cast", "Couldn't build the queue for CastApp", e)
                    null
                }
            }
            if (intent == null) {
                Toast.makeText(this@MainActivity, R.string.cast_none, Toast.LENGTH_LONG).show()
                return@launch
            }
            try {
                getSharedPreferences("cast", MODE_PRIVATE).edit()
                    .putString(CAST_TITLE, show.title)
                    .putInt(CAST_COUNT, org.json.JSONArray(intent.getStringExtra("queue") ?: "[]").length())
                    .putString(CAST_REQUEST, intent.getStringExtra("request_id"))
                    .apply()
                castLauncher.launch(intent)
                // 0.72.0 (gap review G9): say it before the TV tries, when the PC's check or the file type says it may not play
                val cant = show.episodes.dropWhile { it.key != episode.key }.take(CastQueue.MAX_ITEMS)
                    .count { it.fileName.substringAfterLast('.', "").lowercase() in CastQueue.TV_CANT_OPEN }
                val note = when {
                    show.tv["castapp"] == "convert" -> getString(R.string.gap_cast_convert)
                    cant > 0 -> resources.getQuantityString(R.plurals.gap_cast_type, cant, cant)
                    else -> null
                }
                note?.let { Toast.makeText(this@MainActivity, it, Toast.LENGTH_LONG).show() }
            } catch (e: ActivityNotFoundException) {
                Toast.makeText(this@MainActivity, getString(R.string.cast_failed, "not installed"), Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun play(show: Show, episode: Episode, fromStart: Boolean) {
        startActivity(PlayerActivity.intent(this, show.id, episode.key, fromStart))
    }

    /** "Watch again": this episode from the start, then stop. */
    private fun again(show: Show, episode: Episode) {
        startActivity(PlayerActivity.again(this, show.id, episode.key))
    }

    private fun tuneIn(channelId: String) {
        startActivity(PlayerActivity.channel(this, channelId))
    }

    /** "Missed it?": what a channel just showed, from the start. */
    private fun fromStart(item: io.github.patschgoo.anibox.extras.ChItem) {
        startActivity(PlayerActivity.intent(this, item.sh, item.k, true))
    }

    private companion object {
        /** "Play on TV": the show's title and the queue's length, for TvCastService once CastApp answers. */
        const val CAST_TITLE = "castTitle"
        const val CAST_COUNT = "castCount"
        const val CAST_REQUEST = "castRequest"
    }
}

private enum class Tab { HOME, LIBRARY, REVIEW, SETTINGS, HELP }

@Composable
private fun Root(vm: MainViewModel, play: (Show, Episode, Boolean) -> Unit, playOnTv: (Show, Episode, Boolean) -> Unit, tuneIn: (String) -> Unit,
                 fromStart: (io.github.patschgoo.anibox.extras.ChItem) -> Unit, again: (Show, Episode) -> Unit,
                 castFrom: (Show, Episode, Long) -> Unit) {
    val settingsVersion by vm.settingsVersion.collectAsState()
    val library by vm.library.collectAsState()
    val devOff by vm.graph.devices.off.collectAsState()
    // The look (0.30.0): this device's choice for the profile, else the profile's look from the PC.
    val me = remember(settingsVersion, library) { vm.graph.sync.profiles.firstOrNull { it.id == vm.graph.store.profile } }
    val look = remember(settingsVersion, me) { lookFor(vm, me) }
    val sysDark = androidx.compose.foundation.isSystemInDarkTheme()
    androidx.compose.runtime.SideEffect {
        io.github.patschgoo.anibox.ui.AniLook.light = when (look.theme) { "light" -> true; "system" -> !sysDark; else -> false }
        io.github.patschgoo.anibox.ui.AniLook.zoom = io.github.patschgoo.anibox.ui.AniLook.zoomFor(look.text)
        io.github.patschgoo.anibox.ui.AniLook.simple = look.simple
        // Labs and spoiler-free mode (0.35.0): this device's choice, else the PC's (library.json prefs)
        io.github.patschgoo.anibox.ui.Labs.on = vm.graph.settings.labsOn(library?.prefs)
        io.github.patschgoo.anibox.ui.Labs.spoilerFree = vm.graph.settings.spoilerFree(library?.prefs)
        io.github.patschgoo.anibox.ui.AniLook.accent = me?.look?.takeIf { it.tint }?.color?.let { io.github.patschgoo.anibox.ui.AniLook.parse(it) }
    }
    val activity = androidx.activity.compose.LocalActivity.current as? ComponentActivity
    val lightBars = AniColors.isLight
    LaunchedEffect(lightBars) {
        val bg = AniColors.bg.toArgb()
        activity?.enableEdgeToEdge(
            if (lightBars) SystemBarStyle.light(bg, bg) else SystemBarStyle.dark(bg),
            if (lightBars) SystemBarStyle.light(bg, bg) else SystemBarStyle.dark(bg),
        )
    }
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
                override fun useCode(code: String, onlyId: String?, withLibrary: Boolean, done: (io.github.patschgoo.anibox.ui.CodeResult) -> Unit) =
                    vm.useCode(code, onlyId, withLibrary, done)
                override fun ask(d: io.github.patschgoo.anibox.net.NearbyDevice) = vm.graph.linkAsk.ask(d)
                override suspend fun listLocal(path: String) = vm.listLocal(path)
                override fun pickLocal(path: String) = vm.pickLocal(path)
                override suspend fun listShare(path: String) = vm.listShare(path)
                override fun pickShare(path: String, hasSyncChild: Boolean) = vm.pickShare(path, hasSyncChild)
                override fun finish() = vm.closeSetup()
                override fun scanNow() = vm.graph.home.runNow()
            }
        }
        val nearby by vm.nearby.collectAsState()
        val pairCode by vm.graph.nearby.pairCode.collectAsState()
        val linkVersion by vm.graph.linkRepo.state.collectAsState()
        // 0.44.0: this device's own code during the setup too, so the PC or another device can link with it now
        // audit CODE-003: which nearby devices are linked needs the Keystore and the members file: read on IO
        val linkedNearby by androidx.compose.runtime.produceState(emptySet<String>(), nearby, linkVersion) {
            value = withContext(Dispatchers.IO) { vm.linkedIds(nearby) }
        }
        SetupScreen(state, actions, nearby = nearby, linked = linkedNearby, linkCard = {
            val s = vm.graph.settings
            val h = vm.graph.home
            io.github.patschgoo.anibox.ui.LinkCard(
                qr = { vm.linkQr() }, name = h.displayName(), address = { h.ownAddress() },
                code = pairCode, found = nearby,
                showing = s.showNearby, onShowing = vm::setShowNearby,
                onOpenPairing = { vm.graph.nearby.openPairing() }, onClosePairing = { vm.graph.nearby.closePairing() },
                onAsk = { vm.graph.linkAsk.ask(it) },
                more = { io.github.patschgoo.anibox.ui.LinkAcceptSettings(vm.graph.linkAsk, s, h.deviceName(), settingsVersion) },
            )
        }, libraries = { onDone ->
            // 0.52.0 (point 5): the drives' folders, nothing ticked; Save only saves
            val home = remember(vm) { homeActions(vm) }
            io.github.patschgoo.anibox.ui.LibrariesDialog(vm.graph.settings.homePicks, home, onSaved = { onDone(true) }) { onDone(false) }
        }, picked = remember(settingsVersion) { vm.graph.settings.homePicks.size }, update = {
            val updateState by vm.graph.update.state.collectAsState()
            LaunchedEffect(Unit) { vm.graph.update.checkIfDue() }
            io.github.patschgoo.anibox.ui.UpdateLine(updateState, remember(vm) {
                object : io.github.patschgoo.anibox.ui.UpdateActions {
                    override fun check() = vm.graph.update.check()
                    override fun install() = vm.graph.update.install()
                    override fun setAuto(on: Boolean) = vm.graph.update.setAuto(on)
                    override fun resume() = vm.graph.update.resumeAfterTest("you resumed them")
                    override fun look() = vm.graph.update.lookAllowed()
                    override fun allow() = vm.graph.update.allow()
                }
            })
        })
        return
    }
    val progress by vm.progress.collectAsState()
    val downloads by vm.downloads.collectAsState()
    val status by vm.status.collectAsState()
    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    // Audit item 6 A (RED-002): a kids profile has no Settings and no Review here (the PC refuses them too), so no
    // Reset, Leave the link, Share with friends, Plex sign-in, Live TV or Sync folder. A grown-up switches profile.
    val kids = me?.kids == true
    val askable by vm.graph.sync.locked.collectAsState()
    var askFor by remember { mutableStateOf<io.github.patschgoo.anibox.sync.Show?>(null) }
    askFor?.let { s ->
        val ctx = androidx.compose.ui.platform.LocalContext.current
        val grownup = vm.graph.kids.askName()
        val sentNote = androidx.compose.ui.res.stringResource(R.string.klock_ask_sent, grownup)
        io.github.patschgoo.anibox.ui.AskShowDialog(s.title, me?.name ?: "", grownup, vm.graph.kids.waitLeft(),
            allow = { pin, always -> vm.graph.kids.allowShow(s.id, s.title, pin, always).also { if (always && it == io.github.patschgoo.anibox.data.KidsLock.Check.Ok) vm.syncNow() } },
            onAllowed = { askFor = null },
            onSend = {
                vm.graph.kids.askLater(s.id, s.title)
                vm.syncNow()
                android.widget.Toast.makeText(ctx, sentNote, android.widget.Toast.LENGTH_LONG).show()
                askFor = null
            },
            onDismiss = { askFor = null })
    }
    LaunchedEffect(kids, tab) { if (kids && (tab == Tab.SETTINGS || tab == Tab.REVIEW)) tab = Tab.HOME }
    // 0.60.0 (D4): the first screen's "Link it" opens Settings → Devices and link
    LaunchedEffect(io.github.patschgoo.anibox.ui.SettingsNav.openSettingsTab) {
        if (io.github.patschgoo.anibox.ui.SettingsNav.openSettingsTab) {
            if (!kids) tab = Tab.SETTINGS
            io.github.patschgoo.anibox.ui.SettingsNav.openSettingsTab = false
        }
    }
    var showId by rememberSaveable { mutableStateOf<String?>(null) }
    // 0.69.0 (idea C): the Mediathek starts where you left it, also after a restart
    val savedChoice = remember { io.github.patschgoo.anibox.library.LibraryChoice.decode(vm.graph.settings.libraryChoice) }
    var kind by rememberSaveable { mutableStateOf(savedChoice.kind) }
    var atype by rememberSaveable { mutableStateOf(savedChoice.atype) }
    var libName by rememberSaveable { mutableStateOf(savedChoice.library) }
    var query by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf(savedChoice.sort) }
    var watchState by rememberSaveable { mutableStateOf(savedChoice.state) }
    var deviceFilter by rememberSaveable { mutableStateOf(savedChoice.device) }
    var genreFilter by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(kind, atype, libName, sort, watchState, deviceFilter) {
        vm.graph.settings.libraryChoice = io.github.patschgoo.anibox.library.LibraryChoice(kind, atype, libName, sort, watchState, deviceFilter).encode()
    }
    // 0.69.0 (idea D): shows taken out of Continue watching
    var hiddenContinue by remember { mutableStateOf(io.github.patschgoo.anibox.library.ContinueHidden.decode(vm.graph.settings.continueHidden)) }
    /** Counts the TV menu's Search presses: the Library page opens its search box for each. */
    var searchAsk by remember { mutableStateOf(0) }
    var langFilter by rememberSaveable { mutableStateOf(io.github.patschgoo.anibox.library.LangFilter.NONE) }
    var wwFilter by rememberSaveable { mutableStateOf("") }
    var colFilter by rememberSaveable { mutableStateOf("") }
    var playsNowFilter by rememberSaveable { mutableStateOf(false) }
    /** "profile" or "history": a page over the tabs (0.30.0). */
    var page by rememberSaveable { mutableStateOf<String?>(null) }
    /** Check matches from the Library's selection: Review shows only these. */
    var reviewOnly by rememberSaveable { mutableStateOf<List<String>?>(null) }
    var colDialog by remember { mutableStateOf(false) }
    /** Surprise me (map A29) is open. */
    var surpriseOpen by remember { mutableStateOf(false) }
    /** An entry that isn't in your library ("mal:123", "tv:456"), opened from search or "Now on …". */
    var entry by rememberSaveable { mutableStateOf<String?>(null) }
    /** The show opened last: Home puts the remote's focus back on its card. */
    var lastShow by rememberSaveable { mutableStateOf<String?>(null) }
    val lib = library
    val open = showId?.let { lib?.show(it) }
    val tvDevice = LocalTv.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val openShow: (Show) -> Unit = { showId = it.id; lastShow = it.id }
    val decide = remember(vm) { decideActions(vm) }
    val selection = remember(vm) {
        object : io.github.patschgoo.anibox.ui.SelectionActions {
            override fun titles(ids: Set<String>, pick: String, confirmAsk: Boolean) = vm.setTitles(ids, pick, confirmAsk)
            override fun locks(ids: Set<String>, state: String, confirmAsk: Boolean) = vm.setLocks(ids, state, confirmAsk)
            override fun watched(ids: Set<String>, on: Boolean) {
                val l = vm.library.value ?: return
                val keys = ids.mapNotNull { l.show(it) }.flatMap { s -> s.episodes.map { it.key } }
                    .filter { (vm.progress.value[it]?.watched == true) != on }
                if (keys.isNotEmpty()) vm.setWatched(keys, on)
            }
            override fun collect(ids: Set<String>, col: String, newName: String) = vm.addToCollection(ids, col, newName)
            override fun hide(ids: Set<String>, profile: String, hide: Boolean) = vm.hideFor(ids, profile, hide)
            override fun checkMatches(ids: Set<String>) { reviewOnly = ids.toList(); showId = null; tab = Tab.REVIEW }
            override fun openShow(id: String) { showId = id; lastShow = id }
        }
    }
    // 0.36.2: the app closed by itself last time: offer the reason once, also outside the setup.
    // 0.61.2: also after a freeze or an out-of-memory end, and the report opens right in the app
    var crashAsk by remember { mutableStateOf(io.github.patschgoo.anibox.debug.CrashMarker.present()) }
    if (crashAsk) io.github.patschgoo.anibox.ui.CrashAlert(onClose = { crashAsk = false })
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
            // 0.73.0: the player's cast button: this episode from where the player was
            is MainViewModel.Outside.Cast -> lib.show(o.show)?.let { s ->
                showId = s.id; lastShow = s.id
                s.episodes.firstOrNull { it.key == o.episode }?.let { e -> castFrom(s, e, o.atMs) }
            }
            is MainViewModel.Outside.Search -> { showId = null; entry = null; query = o.text; tab = Tab.LIBRARY; searchAsk++ }
        }
    }
    androidx.compose.runtime.LaunchedEffect(lib?.generated) { vm.graph.watch.usePcPrefs(lib) }
    pinFor?.let { p ->
        // 0.86.0 (kids lock): a grown-up's PIN to leave Kids, a minute's wait after five wrong ones
        io.github.patschgoo.anibox.ui.SwitchPinDialog(p, vm.pinKindFor(p.id).ifEmpty { "own" }, vm.graph.kids.waitLeft(), { pin -> vm.enterPin(pin) }, onDismiss = vm::cancelPin)
    }
    val kidAsks by vm.kidAsks.collectAsState()
    kidAsks.firstOrNull()?.let { (kid, showId, _) ->
        val title = vm.graph.sync.library.value?.shows?.firstOrNull { it.id == showId }?.title ?: showId.substringAfterLast('\\')
        io.github.patschgoo.anibox.ui.KidAskDialog(kid.name, title, onAnswer = { yes -> vm.answerAsk(kid, showId, yes) }, onLater = vm::asksLater)
    }
    val pinAlerts by vm.pinAlerts.collectAsState()
    if (pinAlerts.isNotEmpty()) {
        io.github.patschgoo.anibox.ui.PinAlertsDialog(pinAlerts, onHistory = { vm.alertsSeen(); page = "history" }, onClose = vm::alertsSeen)
    }
    val backNote by vm.backNote.collectAsState()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.runtime.LaunchedEffect(backNote) {
        backNote?.let { android.widget.Toast.makeText(ctx, it, android.widget.Toast.LENGTH_LONG).show(); vm.backNote.value = null }
    }
    if (whoOpen) {
        BackHandler { vm.closeWho() }
        io.github.patschgoo.anibox.ui.WhoScreen(vm.graph.sync.profiles, vm.graph.store.profile, vm.graph.kids.startAs()?.id ?: "") { vm.pickWho(it.id) }
        return
    }

    BackHandler(enabled = entry != null || open != null || page != null || tab != Tab.HOME) {
        if (entry != null) entry = null else if (open != null) showId = null
        else if (page == "history") page = if (tab == Tab.SETTINGS) null else "profile" else if (page != null) page = null else tab = Tab.HOME
    }
    LaunchedEffect(AniLook.simple) { if (tab == Tab.REVIEW && AniLook.simple && !tvDevice) tab = Tab.HOME }

    // Help: the Help tab, and "Help for this page" from a page's "?" (or the remote's menu button).
    val help = remember(tvDevice) { io.github.patschgoo.anibox.ui.loadHelp(context, tvDevice) }
    var helpFor by remember { mutableStateOf<String?>(null) }
    var helpStart by rememberSaveable { mutableStateOf<String?>(null) }
    val goto: (String) -> Unit = { where ->
        showId = null; page = null
        tab = when (where) { "library" -> Tab.LIBRARY; "review" -> Tab.REVIEW; "settings" -> Tab.SETTINGS; "help" -> Tab.HELP; else -> Tab.HOME }
            .let { if (kids && (it == Tab.SETTINGS || it == Tab.REVIEW)) Tab.HOME else it }
    }
    // 0.67.0: the full test's Take me there
    LaunchedEffect(io.github.patschgoo.anibox.ui.SettingsNav.gotoTab) {
        io.github.patschgoo.anibox.ui.SettingsNav.gotoTab?.let { where ->
            if (where == "help") helpStart = null
            goto(where)
            io.github.patschgoo.anibox.ui.SettingsNav.gotoTab = null
        }
    }
    val screen = if (open != null) "show" else page ?: tab.name.lowercase()
    helpFor?.let { s ->
        help.forScreen(s)?.let { t ->
            io.github.patschgoo.anibox.ui.HelpSheet(help, t, goto, onAll = { id -> helpStart = id; showId = null; tab = Tab.HELP }, onClose = { helpFor = null })
        }
    }

    var moreMode by remember { mutableStateOf(vm.graph.settings.moreLikeMode) } // More like this (0.32.0)
    val content: @Composable () -> Unit = {
        if (surpriseOpen && lib != null) {
            val st = vm.graph.settings
            io.github.patschgoo.anibox.ui.SurpriseDialog(
                lib, progress, io.github.patschgoo.anibox.library.Surprise.decode(st.surpriseLibs), st.surpriseWatched,
                onSave = { l, w -> st.surpriseLibs = io.github.patschgoo.anibox.library.Surprise.encode(l); st.surpriseWatched = w },
                onPlay = play,
                onShow = openShow,
                onClose = { surpriseOpen = false },
            )
        }
        val e = entry
        if (page == "history" && open == null && e == null) {
            val entries by vm.graph.history.entries.collectAsState()
            io.github.patschgoo.anibox.ui.HistoryScreen(entries, vm::undo) { page = if (tab == Tab.SETTINGS) null else "profile" }
        } else if (page == "discover" && open == null && e == null) {
            io.github.patschgoo.anibox.ui.DiscoverScreen(vm.graph.discover, lib, progress, { entry = it }, openShow) { page = null }
        } else if (page == "profile" && open == null && e == null) {
            val stats = remember(lib, progress) { lib?.let { vm.graph.extras.stats(it, progress) } }
            io.github.patschgoo.anibox.ui.ProfileScreen(
                me, stats ?: io.github.patschgoo.anibox.extras.WatchStats(0, 0.0, 0, 0, emptyList(), 0, 0),
                onBack = { page = null },
                // 0.51.0: the look has one place, Settings → AniBox (not for a kids profile: no Settings there)
                onSettings = if (kids) null else ({ page = null; tab = Tab.SETTINGS; io.github.patschgoo.anibox.ui.SettingsNav.open(io.github.patschgoo.anibox.ui.SettingsGroup.ANIBOX) }),
                // audit item 6 A: the way back to a grown-up profile (its PIN asked as usual)
                onSwitch = if (vm.graph.sync.profiles.size > 1) ({ page = null; vm.openWho() }) else null,
                // 0.86.0 (kids lock 12 A): a grown-up changes their own PIN here
                pinCard = if (me != null && !me.kids) { {
                    io.github.patschgoo.anibox.ui.PinCard(me.hasPin,
                        { pin -> vm.graph.kids.checkOwn(pin) },
                        { old, new -> vm.graph.kids.changePin(old, new).also { if (it == io.github.patschgoo.anibox.data.KidsLock.Check.Ok) vm.syncNow() } })
                } } else null,
            )
        } else if (e != null) {
            io.github.patschgoo.anibox.ui.WhereEntryScreen(e, lib, vm.graph.watch, onBack = { entry = null }, onShow = { entry = null; openShow(it) },
                // 0.69.0 (ask 5): other seasons, OVAs and films on pages from Discover and search too
                related = { mal -> lib?.let { l -> io.github.patschgoo.anibox.ui.WatchOrderBoxFor(mal, l, progress, vm.graph.extras, { entry = null; openShow(it) }, { entry = it }) } })
        } else if (open != null && lib != null) {
            ShowScreen(
                show = open,
                progress = progress,
                playable = { lib.canPlay(it) && io.github.patschgoo.anibox.net.DeviceStatus.placeId(it) !in devOff },
                place = run {
                    // 0.36.0: the device that holds each file (named only when the show's files are on more than one)
                    val pcName = lib.pc.ifEmpty { "PC" }
                    val many = io.github.patschgoo.anibox.net.DeviceStatus.devicesOf(lib, open.episodes, pcName).size > 1
                    val f: (io.github.patschgoo.anibox.sync.Episode) -> io.github.patschgoo.anibox.net.EpisodePlace? = { e ->
                        val off = io.github.patschgoo.anibox.net.DeviceStatus.placeId(e) in devOff
                        if (many || off) io.github.patschgoo.anibox.net.EpisodePlace(io.github.patschgoo.anibox.net.DeviceStatus.deviceOf(lib, e, pcName), off) else null
                    }
                    f
                },
                // 0.68.0 (idea B): where the next episode plays from on this device
                playsFrom = { ep ->
                    io.github.patschgoo.anibox.net.PlaysFrom.of(
                        lib, ep, off = io.github.patschgoo.anibox.net.DeviceStatus.placeId(ep) in devOff,
                        downloaded = downloads[ep.key]?.ready == true,
                        signedIn = { sh -> vm.graph.credentials.forShare(sh.host, sh.share) != null },
                        // no drive access on the main thread (availableNow is cached off it)
                        mounted = { sh -> vm.graph.home.availableNow() && sh.share.startsWith("External USB drive-", ignoreCase = true) && sh.host.equals(vm.graph.home.deviceName(), ignoreCase = true) },
                        pcName = lib.pc.ifEmpty { "PC" },
                    )
                },
                skipFillers = remember(settingsVersion, lib) { vm.graph.settings.skipFillers(lib.prefs) },
                skipRecaps = remember(settingsVersion, lib) { vm.graph.settings.skipRecaps(lib.prefs) },
                onBack = { showId = null },
                onPlay = { e, fromStart -> play(open, e, fromStart) },
                onWatched = { keys, w -> vm.setWatched(keys, w) },
                onTv = { e, fromStart -> playOnTv(open, e, fromStart) }, // 0.74.0: always (AniBox casts by itself)
                downloads = downloads,
                onDownload = if (!tvDevice) vm::download else null,
                onRemoveDownload = if (!tvDevice) vm::removeDownload else null,
                decide = {
                    androidx.compose.foundation.layout.Column {
                        if (!vm.graph.sync.activeKids()) io.github.patschgoo.anibox.ui.ShowDecideCard(open, decide, Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
                        // 0.60.0 (D8): "Wrong date?" for a home video, kept on this device
                        if (open.kind == io.github.patschgoo.anibox.home.HomeVideo.HOME && !vm.graph.sync.activeKids())
                            io.github.patschgoo.anibox.ui.HomeDateCard(open, vm.graph.homeDates, Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) { vm.graph.sync.reshow() }
                    }
                },
                // audit item 6 A: the MyAnimeList/AniList account is a grown-up's (a kids profile can't change it)
                tracking = { if (!kids) io.github.patschgoo.anibox.ui.TrackingBox(open, progress, vm.graph.lists, Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) },
                missing = { if (io.github.patschgoo.anibox.ui.Labs.on) io.github.patschgoo.anibox.ui.WhereShowBox(open, vm.graph.watch, Modifier.padding(horizontal = 20.dp, vertical = 8.dp)); lib?.let { l -> io.github.patschgoo.anibox.ui.WatchOrderBox(open, l, progress, vm.graph.extras, openShow, { entry = it }, Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) }
                    io.github.patschgoo.anibox.ui.PeopleBox(open, vm.graph.discover, Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
                    if (io.github.patschgoo.anibox.ui.Labs.on) lib?.let { l -> io.github.patschgoo.anibox.ui.MoreLikeBox(open, l, vm.graph.discover, vm.graph.watch, moreMode, { m -> moreMode = m; vm.graph.settings.moreLikeMode = m }, openShow, { entry = it }, Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) } },
                extra = io.github.patschgoo.anibox.ui.ShowMore(
                    titlePick = open.titlePick.takeIf { open.lock != "locked" && open.malId != null && !kids }, // shared: not for kids
                    onTitle = { pick -> vm.setTitles(listOf(open.id), pick, confirmAsk = true) },
                    onCollections = if (tvDevice || kids) null else ({ colDialog = true }),
                    onWatchAgain = { ep -> again(open, ep) },
                    onStartAgain = { ep -> vm.startAgain(open, ep.key) },
                ),
                onExtra = { x -> context.startActivity(PlayerActivity.extra(context, open.id, x.key)) },
                // 0.69.0 (idea A): a genre opens the Mediathek with that genre, every kind
                onGenre = { g -> showId = null; kind = null; atype = ""; libName = ""; genreFilter = g; query = ""; tab = Tab.LIBRARY },
            )
            if (colDialog) io.github.patschgoo.anibox.ui.CollectionDialog(lib, open, selection, { c -> vm.removeFromCollection(listOf(open.id), c) }) { colDialog = false }
        } else {
            when (tab) {
                Tab.HOME -> HomeScreen(
                    library = lib,
                    progress = progress,
                    status = status,
                    homeRun = vm.graph.home.state.collectAsState().value,
                    syncLoading = vm.graph.sync.loading.collectAsState().value,
                    // 0.60.0 (review D5): Continue watching passes over fillers/recaps like Play does
                    skipFillers = remember(settingsVersion, lib) { lib != null && vm.graph.settings.skipFillers(lib.prefs) },
                    skipRecaps = remember(settingsVersion, lib) { lib != null && vm.graph.settings.skipRecaps(lib.prefs) },
                    // 0.69.0 (idea D): long press on a Continue watching card
                    onMarkWatched = { _, ep -> vm.setWatched(listOf(ep.key), true) },
                    onHideContinue = { s ->
                        hiddenContinue = io.github.patschgoo.anibox.library.ContinueHidden.hide(hiddenContinue, s.id, System.currentTimeMillis() / 1000.0)
                        vm.graph.settings.continueHidden = io.github.patschgoo.anibox.library.ContinueHidden.encode(hiddenContinue)
                    },
                    hiddenContinue = hiddenContinue,
                    onSync = vm::syncNow,
                    onSignInAgain = vm::signInAgain,
                    onPlay = { s, e -> play(s, e, false) },
                    onShow = openShow,
                    onLibrary = { name ->
                        kind = lib?.shows?.firstOrNull { it.library == name }?.let { io.github.patschgoo.anibox.library.Browse.kindOf(it) }
                        libName = name
                        atype = ""
                        genreFilter = ""; deviceFilter = ""
                        tab = Tab.LIBRARY
                    },
                    onTv = { s, e -> playOnTv(s, e, false) },
                    focusShow = lastShow,
                    onSurprise = if (io.github.patschgoo.anibox.ui.Labs.on) ({ surpriseOpen = true }) else null,
                    greeting = {
                        if (me != null && (vm.graph.sync.profiles.size > 1 || me.look != null)) {
                            io.github.patschgoo.anibox.ui.Greeting(me, { page = "profile" }, Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                        }
                    },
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
                        if (io.github.patschgoo.anibox.ui.Labs.on) io.github.patschgoo.anibox.ui.WhereNewsBlock(vm.graph.watch, lib) { entry = it }
                        io.github.patschgoo.anibox.ui.DiscoverRows(vm.graph.discover, lib, progress, { entry = it }, openShow) { page = "discover" }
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
                    filter = LibraryFilter(kind, atype, libName, query, sort, watchState, langFilter, wwFilter, colFilter, playsNowFilter, deviceFilter, genreFilter),
                    onFilter = { f -> kind = f.kind; atype = f.atype; libName = f.library; query = f.query; sort = f.sort; watchState = f.state; langFilter = f.lang; wwFilter = f.ww; colFilter = f.collection; playsNowFilter = f.playsNow; deviceFilter = f.device; genreFilter = f.genre },
                    // 0.69.0 (ask 7): the devices each show's files are on (Shield, phone, PC …)
                    devices = remember(lib) {
                        lib?.let { l ->
                            val pcName = l.pc.ifEmpty { "PC" }
                            l.shows.associate { s -> s.id to io.github.patschgoo.anibox.net.DeviceStatus.devicesOf(l, s.episodes, pcName) }
                        }.orEmpty()
                    },
                    // 0.36.0: "Plays now" while a show's files are on more than one device or a device is off
                    playsNow = lib?.let { l ->
                        if (devOff.isEmpty() && l.hosts.isEmpty() && l.shows.none { s -> s.episodes.any { it.local } }) null
                        else ({ s: io.github.patschgoo.anibox.sync.Show -> s.episodes.any { e -> l.canPlay(e) && io.github.patschgoo.anibox.net.DeviceStatus.placeId(e) !in devOff } })
                    },
                    onShow = openShow,
                    syncing = status == SyncStatus.Running,
                    onSync = vm::syncNow,
                    searchAsk = searchAsk,
                    where = run {
                        val ws by vm.graph.watch.state.collectAsState()
                        var flags by remember { mutableStateOf(emptyMap<String, Pair<Boolean, Boolean>>()) }
                        LaunchedEffect(lib, ws.version, ws.ready, ws.country, ws.mine, ws.paid) { flags = lib?.let { vm.graph.watch.libraryFlags(it) }.orEmpty() }
                        if (io.github.patschgoo.anibox.ui.Labs.on) flags else emptyMap<String, Pair<Boolean, Boolean>>()
                    },
                    searchMore = { q ->
                        if (io.github.patschgoo.anibox.ui.Labs.on) io.github.patschgoo.anibox.ui.WhereSearchBlock(q, lib, vm.graph.watch, { entry = it }) { vm.titles(true) }
                        // 0.86.0 (round 2, pick 2 A): a kid asks a grown-up for a show it can't watch yet
                        if (kids) io.github.patschgoo.anibox.ui.AskSearchBlock(q, askable) { askFor = it }
                    },
                    // a kids profile picks nothing to lock, retitle or collect (final review #5)
                    selection = selection.takeIf { lib != null && !vm.graph.sync.activeKids() },
                    kids = vm.graph.sync.profiles.filter { it.kids },
                    subLangs = vm.graph.settings.subLangs.split(',', ' ').filter { it.isNotBlank() },
                    collectionTools = { c ->
                        io.github.patschgoo.anibox.ui.CollectionTools(c,
                            onRename = { n -> vm.renameCollection(c.id, n) },
                            onPin = { on -> vm.pinCollection(c.id, on) },
                            onDelete = { vm.deleteCollection(c.id); colFilter = "" })
                    },
                    onSurprise = if (io.github.patschgoo.anibox.ui.Labs.on) ({ surpriseOpen = true }) else null,
                    focusShow = lastShow,
                )
                Tab.REVIEW -> if (!kids) io.github.patschgoo.anibox.ui.ReviewScreen(lib, decide, openShow, reviewOnly) { reviewOnly = null } else {}
                Tab.HELP -> io.github.patschgoo.anibox.ui.HelpScreen(help, helpStart, goto)
                Tab.SETTINGS -> if (!kids) {
                    val homeState by vm.graph.home.state.collectAsState()
                    val updateState by vm.graph.update.state.collectAsState()
                    val linkState by vm.graph.linkRepo.state.collectAsState()
                    val listsState by vm.graph.lists.state.collectAsState()
                    val place by androidx.compose.runtime.produceState(false to false, settingsVersion, status) {
                        value = withContext(Dispatchers.IO) { syncPlace(vm) }
                    }
                    // audit CODE-003: the queue file of unsent progress is read on IO, not while composing
                    val pendingNow by androidx.compose.runtime.produceState(0, settingsVersion, status, progress) {
                        value = withContext(Dispatchers.IO) { vm.graph.store.pendingCount() }
                    }
                    val base = remember(settingsVersion, status, lib, progress, place, pendingNow) {
                        settingsUi(vm, status, pendingNow).copy(syncOwn = place.first, syncOutside = place.second)
                    }
                    // 0.51.0: the status card and the groups' one-line summaries
                    val ui = remember(base, linkState, listsState, updateState, look, homeState) {
                        base.copy(
                            linkOn = linkState.on,
                            linkMembers = if (linkState.linked) linkState.members.size else 0,
                            linkReachable = if (linkState.linked) linkState.members.count { it.connected } else 0,
                            updateNewer = updateState.newer,
                            accounts = listOf("mal" to "MyAnimeList", "anilist" to "AniList").filter { it.first in listsState.accounts }.map { it.second } +
                                listOfNotNull("Plex".takeIf { listsState.plex.signedIn }),
                            theme = look.theme,
                        )
                    }
                    val s = vm.graph.settings
                    val h = vm.graph.home
                    SettingsScreen(
                        ui, remember(vm) { settingsActions(vm) },
                        io.github.patschgoo.anibox.ui.SettingsSlots(
                            profile = { if (me != null) io.github.patschgoo.anibox.ui.ProfileRow(me) { page = "profile" } },
                            player = { io.github.patschgoo.anibox.ui.SkipEpisodesRows(s, lib?.prefs, settingsVersion) },
                            spoiler = { io.github.patschgoo.anibox.ui.SpoilerFreeRow(s, lib?.prefs, settingsVersion) },
                            look = {
                                // one switch for Labs and Simple mode (both keys stay underneath)
                                io.github.patschgoo.anibox.ui.LookCard(look, io.github.patschgoo.anibox.ui.Labs.on && !look.simple,
                                    onLook = { l -> s.setLook(me?.id ?: vm.graph.store.profile, l) },
                                    onAdvanced = { v ->
                                        s.labsMode = if (v) "on" else "off"
                                        io.github.patschgoo.anibox.ui.Labs.on = v
                                        s.setLook(me?.id ?: vm.graph.store.profile, look.copy(simple = !v))
                                    })
                            },
                            device = { io.github.patschgoo.anibox.ui.DeviceNameCard(vm.graph.linkAsk, s, h.deviceName(), settingsVersion) },
                            link = {
                                val found by vm.nearby.collectAsState()
                                val pairCode by vm.graph.nearby.pairCode.collectAsState()
                                var showMine by remember { mutableStateOf(0) }
                                // audit CODE-003: Keystore and file reads off the main thread (Shield freezes)
                                val linkVer by vm.graph.linkRepo.state.collectAsState()
                                val linkedFound by androidx.compose.runtime.produceState(emptySet<String>(), found, linkVer) {
                                    value = withContext(Dispatchers.IO) { vm.linkedIds(found) }
                                }
                                io.github.patschgoo.anibox.ui.LinkCard(
                                    openRequest = showMine,
                                    qr = { vm.linkQr() }, name = h.displayName(), address = { h.ownAddress() },
                                    code = pairCode, found = found,
                                    showing = remember(settingsVersion) { s.showNearby }, onShowing = vm::setShowNearby,
                                    onOpenPairing = { vm.graph.nearby.openPairing() }, onClosePairing = { vm.graph.nearby.closePairing() },
                                    onCode = vm::useCode, linked = linkedFound,
                                    onAsk = { vm.graph.linkAsk.ask(it) },
                                    // 0.60.0 (D1): found devices (Wi-Fi, Tailscale, Plex account) stay in view; Always
                                    // accept and the Tailscale key moved into the Advanced linking fold below
                                    more = {
                                        io.github.patschgoo.anibox.ui.PlexLinkSettings(vm.graph.plexLink)
                                    },
                                )
                                // 0.60.0 (D1): one box for every code (6 digits on the Wi-Fi, 12 characters from anywhere)
                                io.github.patschgoo.anibox.ui.UseCodeCard(vm.graph.linkRepo, vm::useCode) { showMine++ }
                                // 0.60.0 (D2): Link doctor and "Link: N of M devices reached"
                                io.github.patschgoo.anibox.ui.LinkDoctorCard(vm.graph.linkRepo)
                                val linkSt by vm.graph.linkRepo.state.collectAsState()
                                val tsSt by vm.graph.tsFind.state.collectAsState()
                                val foldChanged = remember(settingsVersion, linkSt.keeperName, linkSt.maxDevices, tsSt.key) {
                                    s.linkAccept == "always" || vm.graph.linkAsk.everywhereLeft() > 0 || linkSt.keeperName.isNotEmpty() ||
                                        linkSt.maxDevices != 0 || tsSt.key
                                }
                                io.github.patschgoo.anibox.ui.LinkAdvancedFold(foldChanged) {
                                    io.github.patschgoo.anibox.ui.LinkGroupSettings(vm.graph.linkRepo)
                                    io.github.patschgoo.anibox.ui.LinkAcceptSettings(vm.graph.linkAsk, s, h.deviceName(), settingsVersion, showName = false)
                                    io.github.patschgoo.anibox.ui.TsFindSettings(vm.graph.tsFind)
                                }
                            },
                            linked = {
                                io.github.patschgoo.anibox.ui.AniBoxLinkCard(vm.graph.linkRepo) { ids -> ids.filter { vm.graph.plexLink.gone(it) }.toSet() }
                                io.github.patschgoo.anibox.ui.Gap(12)
                                io.github.patschgoo.anibox.ui.GuestSettings(vm.graph.guest) // 0.59.0 (I57): Share with friends
                            },
                            share = { io.github.patschgoo.anibox.ui.ShareFilesCard(vm.graph.share) { vm.syncNow() } },
                            linkAdvanced = { io.github.patschgoo.anibox.ui.AniBoxLinkAdvanced(vm.graph.linkRepo) },
                            homeBase = {
                                val homeUi = remember(settingsVersion, homeState, lib) {
                                    io.github.patschgoo.anibox.ui.HomeUi(
                                        available = h.availableNow(), on = s.homeBase, state = homeState,
                                        lastRun = s.homeLastRun, lastResult = s.homeLastResult, picks = s.homePicks,
                                        folderHere = h.folderHereNow(), // 0.61.1: no drive access on the main thread
                                        backup = s.syncBackup,
                                        copies = (listOfNotNull(s.target?.display) + s.syncCopies.map { it.display }).distinct(),
                                        levels = s.sharedWith,
                                    )
                                }
                                io.github.patschgoo.anibox.ui.HomeBaseCard(homeUi, remember(vm) { homeActions(vm) })
                            },
                            locks = { io.github.patschgoo.anibox.ui.LibraryLocksCard(lib, decide) },
                            lists = {
                                // 0.80.0: each opens and closes (Fold.kt)
                                io.github.patschgoo.anibox.ui.Fold("accounts.lists", androidx.compose.ui.res.stringResource(R.string.lists_kicker), androidx.compose.ui.res.stringResource(R.string.fold_sum_lists)) { io.github.patschgoo.anibox.ui.ListsCard(vm.graph.lists) }
                                io.github.patschgoo.anibox.ui.Fold("accounts.subs", androidx.compose.ui.res.stringResource(R.string.subs_kicker), androidx.compose.ui.res.stringResource(R.string.fold_sum_subs)) { io.github.patschgoo.anibox.ui.SubsCard(vm.graph.subtitles) }
                            },
                            infoFiles = { io.github.patschgoo.anibox.ui.InfoFilesCard(vm.graph.infoFiles, lib) },
                            where = { if (io.github.patschgoo.anibox.ui.Labs.on) io.github.patschgoo.anibox.ui.WhereCard(vm.graph.watch) },
                            tv = {
                                if (h.availableNow() && !AniLook.simple) {
                                    io.github.patschgoo.anibox.ui.Fold("tv.live", androidx.compose.ui.res.stringResource(R.string.live_kicker), androidx.compose.ui.res.stringResource(R.string.fold_sum_live)) { io.github.patschgoo.anibox.ui.LiveTvCard(vm.graph.liveTv) }
                                    io.github.patschgoo.anibox.ui.Fold("tv.burnin", androidx.compose.ui.res.stringResource(R.string.burnin_kicker), androidx.compose.ui.res.stringResource(R.string.fold_sum_burnin)) { io.github.patschgoo.anibox.ui.BurnInCard(vm.graph.burnIn) }
                                }
                                if (io.github.patschgoo.anibox.ui.Labs.on && (tvDevice || h.availableNow())) io.github.patschgoo.anibox.ui.Fold("tv.party", androidx.compose.ui.res.stringResource(R.string.party_kicker), androidx.compose.ui.res.stringResource(R.string.fold_sum_party)) { io.github.patschgoo.anibox.ui.PartyCard(vm.graph.party) }
                            },
                            update = {
                                io.github.patschgoo.anibox.ui.UpdateLine(updateState, remember(vm) {
                                    object : io.github.patschgoo.anibox.ui.UpdateActions {
                                        override fun check() = vm.graph.update.check()
                                        override fun install() = vm.graph.update.install()
                                        override fun setAuto(on: Boolean) = vm.graph.update.setAuto(on)
                                        override fun resume() = vm.graph.update.resumeAfterTest("you resumed them")
                                        override fun look() = vm.graph.update.lookAllowed()
                                        override fun allow() = vm.graph.update.allow()
                                    }
                                })
                            },
                            onHistory = if (tvDevice) null else ({ page = "history" }),
                            moveSyncFolder = { onClose ->
                                // 0.52.0: Devices and link → Sync folder → Change… (copies, checks, switches, then deletes the old copies)
                                val places = remember { vm.graph.ownSync.ownPlaces() }
                                io.github.patschgoo.anibox.ui.SyncPlaceDialog(
                                    own = places, drives = h.availableNow(),
                                    listLocal = { p -> vm.listLocal(p) }, driveFolder = { p -> vm.localFolder(p) },
                                    move = { f -> vm.moveSyncFolder(f) }, onClose = onClose,
                                )
                            },
                        ),
                    )
                } else {}
            }
        }
    }

    val openHelp: (String) -> Unit = { s -> helpFor = s }
    if (LocalTv.current) {
        // TV: a menu on the left (Left reaches it from any page), the page on the right; no bottom bar.
        // The remote's menu button opens the help for the page on screen.
        androidx.compose.runtime.CompositionLocalProvider(io.github.patschgoo.anibox.ui.LocalHelp provides openHelp) {
            // 0.79.0: TvShell keeps the remote's focus where you'd expect it (Left to the menu, kept after a press)
            io.github.patschgoo.anibox.ui.TvShell(
                menu = if (open == null) { f ->
                    TvMenu(tab.ordinal, { tab = Tab.entries[it]; page = null; reviewOnly = null; if (Tab.entries[it] == Tab.HELP) helpStart = null }, { tab = Tab.LIBRARY; searchAsk++ }, compact = tab == Tab.SETTINGS, focus = f, grownUp = !kids)
                } else null,
                modifier = Modifier.fillMaxSize().background(AniColors.bg).onPreviewKeyEvent { e ->
                    if (e.key == Key.Menu && e.type == KeyEventType.KeyUp && tab != Tab.HELP) { helpFor = screen; true }
                    else e.key == Key.Menu && tab != Tab.HELP
                },
                pageModifier = Modifier.background(AniColors.bg).padding(top = 12.dp),
                backToMenu = tab == Tab.HOME && page == null && entry == null && open == null,
            ) { content() }
        }
        return
    }

    Scaffold(
        containerColor = AniColors.bg,
        bottomBar = {
          androidx.compose.foundation.layout.Column {
            // 0.73.0: what plays on the TV, with its buttons, on every page
            io.github.patschgoo.anibox.ui.TvNowBar()
            if (open == null) {
                NavigationBar(containerColor = AniColors.s1) {
                    // 0.84.1 (user's pick A): the labels share one size, the largest at which all of them fit on
                    // one line ("Einstellungen" split as "Einstellunge|n" in German or with a larger font).
                    val navFit = io.github.patschgoo.anibox.ui.rememberSharedFit(
                        listOfNotNull(stringResource(R.string.tab_home), stringResource(R.string.tab_library), stringResource(R.string.tab_review).takeIf { !AniLook.simple && !kids }, stringResource(R.string.tab_settings).takeIf { !kids }, stringResource(R.string.tab_help)),
                        max = androidx.compose.material3.MaterialTheme.typography.labelMedium.fontSize,
                    )
                    val colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = AniColors.acc,
                        selectedTextColor = AniColors.text,
                        indicatorColor = AniColors.s2,
                        unselectedIconColor = AniColors.muted,
                        unselectedTextColor = AniColors.muted,
                    )
                    NavigationBarItem(tab == Tab.HOME && page == null, { tab = Tab.HOME; page = null }, { Icon(Icons.Filled.Home, null) }, label = { io.github.patschgoo.anibox.ui.SharedFitLabel(stringResource(R.string.tab_home), navFit, 0) }, colors = colors)
                    NavigationBarItem(tab == Tab.LIBRARY && page == null, { tab = Tab.LIBRARY; page = null }, { Icon(Icons.Filled.VideoLibrary, null) }, label = { io.github.patschgoo.anibox.ui.SharedFitLabel(stringResource(R.string.tab_library), navFit, 1) }, colors = colors)
                    if (!AniLook.simple && !kids) NavigationBarItem(tab == Tab.REVIEW && page == null, { tab = Tab.REVIEW; page = null; reviewOnly = null }, { Icon(Icons.Filled.RateReview, null) }, label = { io.github.patschgoo.anibox.ui.SharedFitLabel(stringResource(R.string.tab_review), navFit, 2) }, colors = colors)
                    if (!kids) NavigationBarItem(tab == Tab.SETTINGS && page == null, { tab = Tab.SETTINGS; page = null; io.github.patschgoo.anibox.ui.SettingsNav.open(null) }, { Icon(Icons.Filled.Settings, null) }, label = { io.github.patschgoo.anibox.ui.SharedFitLabel(stringResource(R.string.tab_settings), navFit, 3) }, colors = colors)
                    NavigationBarItem(tab == Tab.HELP && page == null, { tab = Tab.HELP; page = null; helpStart = null }, { Icon(Icons.AutoMirrored.Filled.Help, null) }, label = { io.github.patschgoo.anibox.ui.SharedFitLabel(stringResource(R.string.tab_help), navFit, 4) }, colors = colors)
                }
            }
          }
        },
    ) { padding ->
        androidx.compose.runtime.CompositionLocalProvider(io.github.patschgoo.anibox.ui.LocalHelp provides openHelp) {
            Box(Modifier.fillMaxSize().background(AniColors.bg).padding(padding)) { content() }
        }
    }
}

private fun settingsUi(vm: MainViewModel, status: SyncStatus, pending: Int): SettingsUi {
    val g = vm.graph
    val lib = vm.library.value
    val s = g.settings
    return SettingsUi(
        target = s.target,
        status = status,
        pc = lib?.pc?.ifEmpty { null } ?: s.target?.pc.orEmpty(),
        journal = "progress/" + g.sync.journalName,
        pending = pending,
        addresses = s.addresses(),
        hosts = (listOfNotNull(s.target?.takeUnless { it.isHere }?.host) + lib?.shares?.map { it.host }.orEmpty()).distinctBy { it.lowercase() },
        inUse = (listOfNotNull(s.target?.takeUnless { it.isHere }?.host) + lib?.shares?.map { it.host }.orEmpty() + s.addresses().map { it.host })
            .mapNotNull { h -> g.shares.inUse(h)?.let { h.lowercase() to it.address } }.toMap(),
        audio = s.audioLangs,
        subs = s.subLangs,
        mode = s.subsMode,
        pcPrefs = lib?.prefs,
        autoplay = s.autoplay,
        resumeBack = s.resumeBack,
        hwdec = s.hardwareDecoding,
        evenLoudness = s.evenLoudness,
        castBurn = s.castBurn,
        seekPreviews = s.seekPreviews,
        skipSeconds = s.skipSeconds,
        // review LOGIC-010: the PC's "Counts as watched at", read-only here
        watchedAtPercent = (io.github.patschgoo.anibox.sync.ProgressStore.watchedAtFrom(lib?.prefs) * 100).toInt(),
        watchedAtOn = lib?.prefs?.takeIf { it.watchedAt != null }?.watchedAtOn.orEmpty(),
        passthrough = s.passthrough,
        matchFrameRate = s.matchFrameRate,
        onlinePictures = s.onlinePictures,
        skipOpenings = s.skipOpenings,
        skipEndings = s.skipEndings,
        version = BuildConfig.VERSION_NAME,
        profiles = g.sync.profiles,
        profile = g.store.profile,
        askWho = s.askWho,
        startAs = s.startAs,
        smartDownloads = s.smartDownloads,
        downloadsAhead = s.downloadsAhead,
        newEpisodeNotices = s.newEpisodeNotices,
        aniskip = s.aniskip,
        findSkips = s.findSkips,
        upscale = s.upscale,
        plexAway = s.plexAway,
        subLook = s.subLook,
        secondSubLang = s.secondSubLang,
        shows = lib?.shows?.size ?: 0,
        lockedShows = lib?.shows?.count { it.lock == "locked" } ?: 0,
        drives = g.home.availableNow(),
        homeOn = s.homeBase,
        deviceName = s.deviceName.ifEmpty { g.home.deviceName() },
        // 0.63.1: syncOwn/syncOutside touch the drives (getExternalFilesDirs froze the Shield), so they are filled in
        // from syncPlace() on Dispatchers.IO by the Settings tab
        syncOwn = false,
        syncOutside = false,
        moveIntoOwn = { g.ownSync.moveIntoOwn() },
    )
}

/** 0.63.1: whether the Sync folder is on this device, and outside its own storage. Drive checks: call off the main thread. */
private fun syncPlace(vm: MainViewModel): Pair<Boolean, Boolean> =
    (runCatching { vm.graph.sync.ownDir() != null }.getOrDefault(false)) to runCatching { vm.graph.ownSync.outside() }.getOrDefault(false)

private fun decideActions(vm: MainViewModel): io.github.patschgoo.anibox.ui.DecideActions = object : io.github.patschgoo.anibox.ui.DecideActions {
    override fun decide(kind: String, show: String, value: String, library: String, confirmAsk: Boolean) = vm.decide(kind, show, value, library, confirmAsk)
    override suspend fun titles(download: Boolean) = vm.titles(download)
    override suspend fun titleEntry(id: String) = vm.titleEntry(id)
}

private fun homeActions(vm: MainViewModel): io.github.patschgoo.anibox.ui.HomeActions {
    val h = vm.graph.home
    return object : io.github.patschgoo.anibox.ui.HomeActions {
        override fun setOn(on: Boolean) = h.enable(on)
        override fun scanNow() = h.runNow()
        override suspend fun candidates() = h.candidates()
        override suspend fun browse(path: String) = vm.listLocal(path).copy(here = false)
        override fun folderAt(path: String) = vm.localFolder(path)
        override fun savePicks(picks: List<io.github.patschgoo.anibox.home.LibraryPick>) {
            h.savePicks(picks) // 0.52.0: Save only saves; Scan now reads them
            vm.graph.linkRepo.aboutChanged()
        }
        override fun setBackup(on: Boolean) {
            vm.graph.settings.syncBackup = on
            if (on) vm.syncNow()
        }
        override fun setLevel(name: String, level: String) = vm.graph.share.setLevel(name, level)
    }
}

private fun settingsActions(vm: MainViewModel): SettingsActions {
    val s = vm.graph.settings
    return object : SettingsActions {
        override fun syncNow() = vm.syncNow()
        override fun changeFolder() = vm.openSetup(signInOnly = false)
        override fun setProfile(id: String) = vm.setProfile(id)
        override fun setAskWho(on: Boolean) { s.askWho = on }
        override fun setStartAs(id: String) { s.startAs = id }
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
        override fun setEvenLoudness(on: Boolean) { s.evenLoudness = on }
        override fun setCastBurn(on: Boolean) { s.castBurn = on }
        override fun setSeekPreviews(on: Boolean) { s.seekPreviews = on }
        override fun setSkipSeconds(seconds: Int) { s.skipSeconds = seconds }
        override fun setPassthrough(on: Boolean) { s.passthrough = on }
        override fun setMatchFrameRate(on: Boolean) { s.matchFrameRate = on }
        override fun setOnlinePictures(on: Boolean) { s.onlinePictures = on }
        override fun setSkipOpenings(on: Boolean) { s.skipOpenings = on }
        override fun setSkipEndings(on: Boolean) { s.skipEndings = on }
        override fun setSmartDownloads(on: Boolean) { s.smartDownloads = on }
        override fun setDownloadsAhead(n: Int) { s.downloadsAhead = n }
        override fun setNewEpisodeNotices(on: Boolean) { s.newEpisodeNotices = on }
        override fun setAniskip(on: Boolean) { s.aniskip = on }
        override fun setFindSkips(on: Boolean) { s.findSkips = on }
        override fun findSkipsAgain() { io.github.patschgoo.anibox.player.SkipFinder.forget(vm.getApplication<android.app.Application>()) }
        override fun setUpscale(mode: String) { s.upscale = mode }
        override fun setPlexAway(choice: String) { s.plexAway = choice }
        override fun setSubLook(look: io.github.patschgoo.anibox.player.SubLook) { s.subLook = look }
        override fun setSecondSubLang(code: String) { s.secondSubLang = code; if (code.isNotEmpty()) s.secondSubOn = true }
    }
}


/** The look on this device: what you picked here for the profile, else its look from the PC, else dark and normal. */
private fun lookFor(vm: MainViewModel, me: io.github.patschgoo.anibox.sync.ProfileInfo?): io.github.patschgoo.anibox.data.LookPrefs {
    val L = io.github.patschgoo.anibox.data.LookPrefs
    vm.graph.settings.look(me?.id ?: vm.graph.store.profile)?.let { return it }
    val pc = me?.look ?: return io.github.patschgoo.anibox.data.LookPrefs()
    return io.github.patschgoo.anibox.data.LookPrefs(
        pc.theme.takeIf { it in L.THEMES } ?: "dark",
        pc.text.takeIf { it in L.TEXTS } ?: "normal",
        pc.simple,
    )
}
