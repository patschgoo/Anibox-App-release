package io.github.patschgoo.anibox.screenshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.RateReview
import androidx.compose.material.icons.automirrored.filled.Help
import androidx.compose.material3.NavigationBarItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureScreenRoboImage
import io.github.patschgoo.anibox.SetupState
import io.github.patschgoo.anibox.SetupStep
import io.github.patschgoo.anibox.data.HostAddress
import io.github.patschgoo.anibox.data.SyncStatus
import io.github.patschgoo.anibox.library.Kind
import io.github.patschgoo.anibox.net.Found
import io.github.patschgoo.anibox.net.Problem
import io.github.patschgoo.anibox.player.PlayerControlActions
import io.github.patschgoo.anibox.player.PlayerControls
import io.github.patschgoo.anibox.player.PlayerUi
import io.github.patschgoo.anibox.player.Track
import io.github.patschgoo.anibox.sync.LibraryParser
import io.github.patschgoo.anibox.sync.LibraryResult
import io.github.patschgoo.anibox.sync.LocalProgress
import io.github.patschgoo.anibox.sync.SyncTarget
import io.github.patschgoo.anibox.ui.AniBoxTheme
import io.github.patschgoo.anibox.ui.AniColors
import io.github.patschgoo.anibox.ui.HomeScreen
import io.github.patschgoo.anibox.ui.LibraryFilter
import io.github.patschgoo.anibox.ui.LibraryScreen
import io.github.patschgoo.anibox.ui.LocalPosters
import io.github.patschgoo.anibox.ui.PosterLoader
import io.github.patschgoo.anibox.ui.SettingsActions
import io.github.patschgoo.anibox.ui.SettingsGroup
import io.github.patschgoo.anibox.ui.SettingsNav
import io.github.patschgoo.anibox.ui.SettingsScreen
import io.github.patschgoo.anibox.ui.SettingsSlots
import io.github.patschgoo.anibox.ui.SettingsUi
import io.github.patschgoo.anibox.ui.SetupActions
import io.github.patschgoo.anibox.ui.SetupScreen
import io.github.patschgoo.anibox.ui.ShowScreen
import io.github.patschgoo.anibox.ui.TvMenu
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The screens with made-up data, rendered on the JVM (opt-in: `-Pscreenshots`), as PNGs in
 * app/build/outputs/roborazzi/. Look at them after UI changes: cut-off text and broken layouts show.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-port-night-xxhdpi")
class Screenshots {
    @get:Rule val compose = createComposeRule()

    private val out = File(System.getProperty("anibox.outDir") ?: "build/outputs/roborazzi")

    /** `-Pscreenshots=big`: every screen in German with the largest font and display size (see [BigText]). */
    private val big = System.getProperty("anibox.screenshots") == "big"
    private val library = (LibraryParser.parse(fakeLibrary()) as LibraryResult.Ok).library
    private val now = 1_763_900_000.0
    private val progress = mapOf(
        "Anime\\Kaze no Tabi\\Kaze no Tabi 01.mkv" to LocalProgress(0.0, 1420.0, true, now - 3000),
        "Anime\\Kaze no Tabi\\Kaze no Tabi 02.mkv" to LocalProgress(0.0, 1420.0, true, now - 2000),
        "Anime\\Kaze no Tabi\\Kaze no Tabi 03.mkv" to LocalProgress(612.0, 1420.0, false, now - 100),
        "Anime\\Umi to Sora no Aida ni Saku Hana no Monogatari\\Umi 01.mkv" to LocalProgress(0.0, 1440.0, true, now - 500),
        "TV-Shows\\Example Street\\Season 01\\Example Street S01E01.mkv" to LocalProgress(0.0, 2600.0, true, now - 9000),
    )

    private val posters = PosterLoader { name ->
        if (name.isEmpty()) null else gradient(name.hashCode())
    }

    private fun gradient(seed: Int): ImageBitmap {
        val bmp = ImageBitmap(200, 300)
        val c = Canvas(bmp)
        val hue = (seed and 0xFFFF) % 360
        val a = Color.hsv(hue.toFloat(), 0.55f, 0.55f)
        val b = Color.hsv(((hue + 50) % 360).toFloat(), 0.7f, 0.25f)
        c.drawRect(0f, 0f, 200f, 300f, Paint().apply { color = a })
        c.drawRect(0f, 150f, 200f, 300f, Paint().apply { color = b })
        c.drawCircle(Offset(140f, 90f), 46f, Paint().apply { color = Color.White.copy(alpha = 0.25f) })
        return bmp
    }

    private fun shoot(name: String, interact: () -> Unit = {}, tv: Boolean = false, content: @Composable () -> Unit) {
        // A TV has no touch screen: the remote's white focus ring shows.
        if (tv) runCatching { androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false) }
        compose.setContent {
            BigText(big) {
                AniBoxTheme(tv = tv) {
                    CompositionLocalProvider(LocalPosters provides posters) {
                        Box(Modifier.fillMaxSize().background(AniColors.bg)) { content() }
                    }
                }
            }
        }
        compose.waitForIdle()
        // The taps look for English texts; in the German big-text run a screen just stays as it opened.
        if (big) runCatching { interact() } else interact()
        compose.waitForIdle()
        val picture = File(out, (if (big) "big/" else "") + "$name.png")
        picture.parentFile?.mkdirs()
        captureScreenRoboImage(picture.path)
        Audit.write(compose, picture)
    }

    @Test fun home() = shoot("home") {
        HomeScreen(library, progress, SyncStatus.Done(1_763_900_000_000, library.shows.size, 3, 1), {}, {}, { _, _ -> }, {}, {}, onTv = { _, _ -> })
    }

    /*
     * Mockup for the bottom bar (A1 at normal text size, A1b at 130 %), German, 360 dp wide:
     * today, A = one shared size for all labels, B = only a label that doesn't fit shrinks,
     * C = only the open tab shows its label. The app itself still draws "today".
     */
    @Config(qualifiers = "de-w360dp-h640dp-port-night-xxhdpi")
    @Test fun navToday() = shoot("nav_mock/today_100") { navMock('T', 1f) }
    @Config(qualifiers = "de-w360dp-h640dp-port-night-xxhdpi")
    @Test fun navA() = shoot("nav_mock/a_100") { navMock('A', 1f) }
    @Config(qualifiers = "de-w360dp-h640dp-port-night-xxhdpi")
    @Test fun navB() = shoot("nav_mock/b_100") { navMock('B', 1f) }
    @Config(qualifiers = "de-w360dp-h640dp-port-night-xxhdpi")
    @Test fun navC() = shoot("nav_mock/c_100") { navMock('C', 1f) }
    @Config(qualifiers = "de-w360dp-h640dp-port-night-xxhdpi")
    @Test fun navTodayBig() = shoot("nav_mock/today_130") { navMock('T', 1.3f) }
    @Config(qualifiers = "de-w360dp-h640dp-port-night-xxhdpi")
    @Test fun navABig() = shoot("nav_mock/a_130") { navMock('A', 1.3f) }
    @Config(qualifiers = "de-w360dp-h640dp-port-night-xxhdpi")
    @Test fun navBBig() = shoot("nav_mock/b_130") { navMock('B', 1.3f) }
    @Config(qualifiers = "de-w360dp-h640dp-port-night-xxhdpi")
    @Test fun navCBig() = shoot("nav_mock/c_130") { navMock('C', 1.3f) }

    @Composable
    private fun navMock(option: Char, font: Float) {
        val d = androidx.compose.ui.platform.LocalDensity.current
        CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density, font)) {
            androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f)) {
                    HomeScreen(library, progress, SyncStatus.Done(1_763_900_000_000, library.shows.size, 3, 1), {}, {}, { _, _ -> }, {}, {}, onTv = { _, _ -> })
                }
                val labels = listOf(
                    androidx.compose.ui.res.stringResource(io.github.patschgoo.anibox.R.string.tab_home),
                    androidx.compose.ui.res.stringResource(io.github.patschgoo.anibox.R.string.tab_library),
                    androidx.compose.ui.res.stringResource(io.github.patschgoo.anibox.R.string.tab_review),
                    androidx.compose.ui.res.stringResource(io.github.patschgoo.anibox.R.string.tab_settings),
                    androidx.compose.ui.res.stringResource(io.github.patschgoo.anibox.R.string.tab_help),
                )
                val icons = listOf(
                    Icons.Filled.Home,
                    Icons.Filled.VideoLibrary,
                    Icons.Filled.RateReview,
                    Icons.Filled.Settings,
                    Icons.AutoMirrored.Filled.Help,
                )
                val max = androidx.compose.material3.MaterialTheme.typography.labelMedium.fontSize
                val fit = io.github.patschgoo.anibox.ui.rememberSharedFit(labels, max = max)
                val colors = androidx.compose.material3.NavigationBarItemDefaults.colors(
                    selectedIconColor = AniColors.acc, selectedTextColor = AniColors.text, indicatorColor = AniColors.s2,
                    unselectedIconColor = AniColors.muted, unselectedTextColor = AniColors.muted,
                )
                androidx.compose.material3.NavigationBar(containerColor = AniColors.s1) {
                    labels.forEachIndexed { i, l ->
                        NavigationBarItem(
                            i == (if (option == 'C') 3 else 0), {}, { androidx.compose.material3.Icon(icons[i], null) },
                            alwaysShowLabel = option != 'C',
                            label = {
                                when (option) {
                                    'A' -> io.github.patschgoo.anibox.ui.SharedFitLabel(l, fit, i)
                                    'B', 'C' -> androidx.compose.material3.Text(l, maxLines = 1, softWrap = false,
                                        autoSize = io.github.patschgoo.anibox.ui.WholeWordsAutoSize(min = (8f / font).coerceAtMost(8f).let { androidx.compose.ui.unit.TextUnit(it, androidx.compose.ui.unit.TextUnitType.Sp) }, max = max))
                                    else -> androidx.compose.material3.Text(l)
                                }
                            },
                            colors = colors,
                        )
                    }
                }
            }
        }
    }

    /** 0.84.0: Discover's season picker, two seasons per row with full names. */
    @Config(qualifiers = "de-w411dp-h891dp-port-night-xxhdpi")
    @Test fun seasonPickerGerman() = shoot("season_picker_de") {
        io.github.patschgoo.anibox.ui.SeasonPickerDialog(2026, "FALL", 2026 to "FALL", { io.github.patschgoo.anibox.ui.seasonName(it) }, { _, _ -> }, {})
    }

    @Test fun homeOffline() = shoot("home_offline") {
        HomeScreen(library, progress, SyncStatus.Failed(Problem.WRONG_SIGN_IN, "The user name or password for “Drive A” on MEDIABOX isn't right.", 0), {}, {}, { _, _ -> }, {}, {})
    }

    @Config(qualifiers = "de-w411dp-h891dp-port-night-xxhdpi")
    @Test fun homeGerman() = shoot("home_de") {
        HomeScreen(library, progress, SyncStatus.Done(1_763_900_000_000, library.shows.size, 3, 1), {}, {}, { _, _ -> }, {}, {}, onTv = { _, _ -> })
    }

    @Config(qualifiers = "de-w411dp-h891dp-port-night-xxhdpi")
    @Test fun showGerman() = shoot("show_de") {
        val s = library.show("Anime\\Kaze no Tabi")!!
        ShowScreen(s, progress, { library.playable(it) }, {}, { _, _ -> }, { _, _ -> })
    }

    @Test fun libraryAnime() = shoot("library_anime") {
        LibraryScreen(library, progress, LibraryFilter(kind = Kind.ANIME), {}, {})
    }

    @Test fun librarySearch() = shoot("library_search") {
        LibraryScreen(library, progress, LibraryFilter(kind = Kind.ANIME, query = "kaze"), {}, {})
    }

    @Test fun showPage() = shoot("show") {
        val s = library.show("Anime\\Kaze no Tabi")!!
        ShowScreen(s, progress, { library.playable(it) }, {}, { _, _ -> }, { _, _ -> })
    }

    @Test fun showPageMenu() = shoot("show_menu", interact = {
        compose.onAllNodesWithText("Episode 2").onFirst().assertExists()
    }) {
        val s = library.show("Anime\\Umi to Sora no Aida ni Saku Hana no Monogatari")!!
        ShowScreen(s, progress, { library.playable(it) }, {}, { _, _ -> }, { _, _ -> })
    }

    // 0.51.0: Settings in 8 groups + Tools and fixes (phone: a first page and a page per group; TV: rail + page)
    private fun settingsAt(g: SettingsGroup?, sub: String? = null) { SettingsNav.open(g, sub); if (g == null) SettingsNav.tvGroup = SettingsGroup.LIBRARY }

    private val fakeSlots = SettingsSlots(
        look = { io.github.patschgoo.anibox.ui.LookCard(io.github.patschgoo.anibox.data.LookPrefs(), false, {}, {}) },
        link = {
            io.github.patschgoo.anibox.ui.LinkCard(qr = { null }, name = "Pixel", address = { "192.0.2.31" }, code = "063703", found = emptyList(),
                showing = true, onShowing = {})
        },
        update = { io.github.patschgoo.anibox.ui.UpdateLine(io.github.patschgoo.anibox.data.UpdateState(newer = "0.52.0", mayInstall = false), object : io.github.patschgoo.anibox.ui.UpdateActions { override fun check() {}; override fun install() {} }) },
        onHistory = {},
    )

    @Test fun settings() = settingsAt(null).let { shoot("settings") {
        SettingsScreen(settingsUi(), noSettings, fakeSlots)
    } }

    @Config(qualifiers = "de-w411dp-h891dp-port-night-xxhdpi")
    @Test fun settingsGerman() = settingsAt(null).let { shoot("settings_de") {
        SettingsScreen(settingsUi(), noSettings, fakeSlots)
    } }

    @Test fun settingsLibrary() = settingsAt(SettingsGroup.LIBRARY).let { shoot("settings_library") {
        SettingsScreen(settingsUi(), noSettings, fakeSlots)
    } }

    @Test fun settingsWatching() = settingsAt(SettingsGroup.WATCHING).let { shoot("settings_watching") {
        SettingsScreen(settingsUi(), noSettings, fakeSlots)
    } }

    @Test fun settingsSubLook() = settingsAt(SettingsGroup.WATCHING, io.github.patschgoo.anibox.ui.SUB_SUBLOOK).let { shoot("settings_sublook") {
        SettingsScreen(settingsUi().copy(subLook = io.github.patschgoo.anibox.player.SubLook(size = "1.35", colour = "FFEB3B", back = "box")), noSettings, fakeSlots)
    } }

    @Test fun settingsDevices() = settingsAt(SettingsGroup.DEVICES).let { shoot("settings_devices") {
        SettingsScreen(settingsUi(), noSettings, fakeSlots)
    } }

    @Test fun settingsAdvanced() = settingsAt(SettingsGroup.DEVICES, io.github.patschgoo.anibox.ui.SUB_ADVANCED).let { shoot("settings_advanced") {
        SettingsScreen(settingsUi(), noSettings, fakeSlots)
    } }

    @Test fun settingsAniBox() = settingsAt(SettingsGroup.ANIBOX).let { shoot("settings_anibox") {
        SettingsScreen(settingsUi(), noSettings, fakeSlots)
    } }

    @Test fun settingsTools() = settingsAt(SettingsGroup.TOOLS).let { shoot("settings_tools") {
        SettingsScreen(settingsUi(), noSettings, fakeSlots)
    } }

    @Config(qualifiers = TV)
    @Test fun tvSettings() = settingsAt(SettingsGroup.DEVICES).let { shoot("tv_settings", tv = true) {
        androidx.compose.foundation.layout.Row {
            TvMenu(3, {}, compact = true)
            SettingsScreen(settingsUi().copy(drives = true, homeOn = true), noSettings, fakeSlots)
        }
    } }

    @Config(qualifiers = TV)
    @Test fun tvSettingsWatching() = settingsAt(SettingsGroup.WATCHING).let { shoot("tv_settings_watching", tv = true) {
        androidx.compose.foundation.layout.Row {
            TvMenu(3, {}, compact = true)
            SettingsScreen(settingsUi().copy(drives = true, homeOn = true), noSettings, fakeSlots)
        }
    } }

    // 0.70.0 (screen review item 13): the pages that had no screenshot yet
    @Test fun settingsLocks() = settingsAt(SettingsGroup.LOCKS).let { shoot("settings_locks") { SettingsScreen(settingsUi(), noSettings, fakeSlots) } }
    @Test fun settingsTv() = settingsAt(SettingsGroup.TV).let { shoot("settings_tv") { SettingsScreen(settingsUi(), noSettings, fakeSlots) } }
    @Test fun settingsShowInfo() = settingsAt(SettingsGroup.SHOWINFO).let { shoot("settings_showinfo") { SettingsScreen(settingsUi(), noSettings, fakeSlots) } }
    @Test fun settingsAccounts() = settingsAt(SettingsGroup.ACCOUNTS).let { shoot("settings_accounts") { SettingsScreen(settingsUi(), noSettings, fakeSlots) } }

    @Config(qualifiers = TV)
    @Test fun tvSettingsLocks() = settingsAt(SettingsGroup.LOCKS).let { shoot("tv_settings_locks", tv = true) { tvSettingsRow() } }
    @Config(qualifiers = TV)
    @Test fun tvSettingsTv() = settingsAt(SettingsGroup.TV).let { shoot("tv_settings_tv", tv = true) { tvSettingsRow() } }
    @Config(qualifiers = TV)
    @Test fun tvSettingsShowInfo() = settingsAt(SettingsGroup.SHOWINFO).let { shoot("tv_settings_showinfo", tv = true) { tvSettingsRow() } }
    @Config(qualifiers = TV)
    @Test fun tvSettingsAccounts() = settingsAt(SettingsGroup.ACCOUNTS).let { shoot("tv_settings_accounts", tv = true) { tvSettingsRow() } }
    @Config(qualifiers = TV)
    @Test fun tvSettingsTools() = settingsAt(SettingsGroup.TOOLS).let { shoot("tv_settings_tools", tv = true) { tvSettingsRow() } }

    @Composable private fun tvSettingsRow() = androidx.compose.foundation.layout.Row {
        TvMenu(3, {}, compact = true)
        SettingsScreen(settingsUi().copy(drives = true, homeOn = true), noSettings, fakeSlots)
    }

    private val profiles = listOf(
        io.github.patschgoo.anibox.sync.ProfileInfo("main", "Alex", look = io.github.patschgoo.anibox.sync.ProfileLook(color = "#7FD3FF", since = now - 86400.0 * 40)),
        io.github.patschgoo.anibox.sync.ProfileInfo("p2", "Sam", look = io.github.patschgoo.anibox.sync.ProfileLook(color = "#F472B6", banner = "sakura")),
        io.github.patschgoo.anibox.sync.ProfileInfo("p3", "Kids", kids = true, look = io.github.patschgoo.anibox.sync.ProfileLook(color = "#5EE0A0", banner = "aurora")),
    )
    private val stats = io.github.patschgoo.anibox.extras.WatchStats(
        episodes = 42, hours = 16.5, shows = 5, finished = 2,
        months = listOf(io.github.patschgoo.anibox.extras.WatchStats.Month(2026, 10, 12, 4.8), io.github.patschgoo.anibox.extras.WatchStats.Month(2026, 11, 30, 11.7)),
        streak = 3, longest = 6,
    )

    @Test fun profilePage() = shoot("profile") { io.github.patschgoo.anibox.ui.ProfileScreen(profiles[0], stats, {}, {}) }
    @Config(qualifiers = TV)
    @Test fun tvProfilePage() = shoot("tv_profile", tv = true) { io.github.patschgoo.anibox.ui.ProfileScreen(profiles[0], stats, {}, {}) }

    @Test fun whoIsWatching() = shoot("who") { io.github.patschgoo.anibox.ui.WhoScreen(profiles, "main") {} }
    @Config(qualifiers = TV)
    @Test fun tvWhoIsWatching() = shoot("tv_who", tv = true) { io.github.patschgoo.anibox.ui.WhoScreen(profiles, "main") {} }

    private val history = listOf(
        io.github.patschgoo.anibox.data.HistoryEntry("h1", now - 600, "Kaze no Tabi: Episode 3 watched", "On this phone"),
        io.github.patschgoo.anibox.data.HistoryEntry("h2", now - 7200, "Hoshi Movie: match confirmed", "MyAnimeList 99902"),
        io.github.patschgoo.anibox.data.HistoryEntry("h3", now - 90000, "Kawa: locked", "", undone = now - 80000),
    )
    @Test fun historyPage() = shoot("history") { io.github.patschgoo.anibox.ui.HistoryScreen(history, { null }, {}) }
    @Config(qualifiers = TV)
    @Test fun tvHistoryPage() = shoot("tv_history", tv = true) { io.github.patschgoo.anibox.ui.HistoryScreen(history, { null }, {}) }

    private val noDecide = object : io.github.patschgoo.anibox.ui.DecideActions {
        override fun decide(kind: String, show: String, value: String, library: String, confirmAsk: Boolean) {}
        override suspend fun titles(download: Boolean): Pair<Map<String, io.github.patschgoo.anibox.home.TitleEntry>, io.github.patschgoo.anibox.home.Matcher>? = null
    }
    @Test fun reviewPage() = shoot("review") { io.github.patschgoo.anibox.ui.ReviewScreen(library, noDecide, {}) }
    @Config(qualifiers = TV)
    @Test fun tvReviewPage() = shoot("tv_review", tv = true) {
        androidx.compose.foundation.layout.Row { TvMenu(2, {}); io.github.patschgoo.anibox.ui.ReviewScreen(library, noDecide, {}) }
    }

    @Test fun deviceTests() = shoot("device_tests") {
        androidx.compose.foundation.layout.Column(Modifier.padding(16.dp)) { io.github.patschgoo.anibox.ui.DeviceTestsCard() }
    }
    @Test fun fullTest() = shoot("full_test") {
        androidx.compose.foundation.layout.Column(Modifier.padding(16.dp)) { io.github.patschgoo.anibox.ui.FullTestCard() }
    }

    @Test fun setupChoose() = shoot("setup_choose") {
        SetupScreen(SetupState(), noSetup, update = { io.github.patschgoo.anibox.ui.UpdateLine(io.github.patschgoo.anibox.data.UpdateState(newer = "0.45.0"), object : io.github.patschgoo.anibox.ui.UpdateActions { override fun check() {}; override fun install() {} }) }) { _, _ -> }
    }

    @Test fun setupSignIn() = shoot("setup_signin") {
        SetupScreen(
            SetupState(
                step = SetupStep.SIGN_IN,
                target = SyncTarget("MEDIABOX", "Drive A", "Anime/AniBox Sync", "DESKTOP-TEST"),
                user = "viewer",
                error = "Can't find MEDIABOX on this network. Type its address (your router's list of devices shows it).",
                problem = Problem.HOST_NOT_FOUND,
                askAddress = true,
            ),
            noSetup,
        ) { _, _ -> }
    }

    @Test fun setupType() = shoot("setup_type") {
        SetupScreen(SetupState(step = SetupStep.TYPE), noSetup) { _, _ -> }
    }

    @Config(qualifiers = "w891dp-h411dp-land-night-xxhdpi")
    @Test fun player() = shoot("player") {
        PlayerControls(playerUi(), noPlayer)
    }

    @Config(qualifiers = "w891dp-h411dp-land-night-xxhdpi")
    @Test fun playerCountdown() = shoot("player_countdown") {
        PlayerControls(playerUi().copy(countdown = 7, nextLabel = "Episode 4", nextTitle = "The Fourth Wind", nextImage = "https://example.invalid/kaze-4.jpg", position = 1420.0), noPlayer)
    }

    @Config(qualifiers = "w891dp-h411dp-land-night-xxhdpi")
    @Test fun playerSkip() = shoot("player_skip") {
        PlayerControls(playerUi().copy(controls = false, skip = io.github.patschgoo.anibox.sync.SkipMark("opening", 60.0, 150.0), position = 75.0, sleep = 30, sleepLeft = 23), noPlayer)
    }

    @Config(qualifiers = "w891dp-h411dp-land-night-xxhdpi")
    @Test fun playerStillWatching() = shoot("player_still") {
        PlayerControls(playerUi().copy(stillWatching = true, nextLabel = "Episode 5", position = 1420.0), noPlayer)
    }

    @Config(qualifiers = "w891dp-h411dp-land-night-xxhdpi")
    @Test fun playerSignIn() = shoot("player_signin") {
        PlayerControls(
            PlayerUi(
                title = "Hoshi Movie", episode = "Hoshi Movie",
                error = "The user name or password for “Drive B” on MEDIABOX isn't right.", signInShare = "Drive B", signInHost = "MEDIABOX",
            ),
            noPlayer,
        )
    }

    @Config(qualifiers = "w891dp-h411dp-land-night-xxhdpi")
    @Test fun playerSubtitles() = shoot("player_subtitles", interact = {
        compose.onAllNodesWithContentDescription("Subtitles").onFirst().performClick()
    }) {
        PlayerControls(playerUi(), noPlayer)
    }

    // -- the Shield (960 x 540 dp, remote) ----------------------------------------------------------------

    @Config(qualifiers = TV)
    @Test fun tvHome() = shoot("tv_home", tv = true) {
        androidx.compose.foundation.layout.Row {
            TvMenu(0, {})
            HomeScreen(library, progress, SyncStatus.Done(1_763_900_000_000, library.shows.size, 3, 1), {}, {}, { _, _ -> }, {}, {})
        }
    }

    // Audit item 6 A: a kids profile's menu has no Review and no Settings; its profile page offers Switch profile
    @Config(qualifiers = TV)
    @Test fun tvKidsHome() = shoot("tv_kids_home", tv = true) {
        androidx.compose.foundation.layout.Row {
            TvMenu(0, {}, grownUp = false)
            HomeScreen(library, progress, SyncStatus.Done(1_763_900_000_000, library.shows.size, 3, 1), {}, {}, { _, _ -> }, {}, {})
        }
    }

    @Config(qualifiers = TV)
    @Test fun tvKidsProfilePage() = shoot("tv_kids_profile", tv = true) {
        io.github.patschgoo.anibox.ui.ProfileScreen(profiles[0], stats, {}, null, onSwitch = {})
    }

    @Config(qualifiers = TV)
    @Test fun tvLibrary() = shoot("tv_library", tv = true) {
        androidx.compose.foundation.layout.Row {
            TvMenu(1, {})
            LibraryScreen(library, progress, LibraryFilter(kind = Kind.ANIME), {}, {})
        }
    }

    @Config(qualifiers = TV)
    @Test fun tvShow() = shoot("tv_show", tv = true) {
        val s = library.show("Anime\\Kaze no Tabi")!!
        ShowScreen(s, progress, { library.playable(it) }, {}, { _, _ -> }, { _, _ -> })
    }

    @Config(qualifiers = TV)
    @Test fun tvPlayer() = shoot("tv_player", tv = true) {
        PlayerControls(playerUi(), noPlayer)
    }

    private fun help(lang: String, tv: Boolean) = io.github.patschgoo.anibox.help.Help.parse(
        listOf("src/main/assets/help/$lang.md", "app/src/main/assets/help/$lang.md").map(::File).first { it.exists() }.readText(),
    ).forDevice(tv)

    @Test fun helpPage() = shoot("help") {
        io.github.patschgoo.anibox.ui.HelpScreen(help("en", false), null) {}
    }

    @Test fun helpTopic() = shoot("help_topic") {
        io.github.patschgoo.anibox.ui.HelpScreen(help("en", false), "away") {}
    }

    @Config(qualifiers = "de-w411dp-h891dp-port-night-xxhdpi")
    @Test fun helpGerman() = shoot("help_de") {
        io.github.patschgoo.anibox.ui.HelpScreen(help("de", false), "start") {}
    }

    @Config(qualifiers = TV)
    @Test fun tvHelp() = shoot("tv_help", tv = true) {
        androidx.compose.foundation.layout.Row {
            TvMenu(4, {})
            io.github.patschgoo.anibox.ui.HelpScreen(help("en", true), "plexlive") {}
        }
    }

    @Config(qualifiers = TV)
    @Test fun tvSetup() = shoot("tv_setup", tv = true) {
        SetupScreen(SetupState(), noSetup, update = { io.github.patschgoo.anibox.ui.UpdateLine(io.github.patschgoo.anibox.data.UpdateState(newer = "0.45.0"), object : io.github.patschgoo.anibox.ui.UpdateActions { override fun check() {}; override fun install() {} }) }) { _, _ -> }
    }

    // 0.36.1: the link window on a phone held upright (the QR on top, the code under it) and on a TV (side by side).
    private val pairQr = "anibox://sync?host=192.168.0.20&share=Drive-0000&folder=AniBox%20Sync"

    @Config(qualifiers = "de-w411dp-h891dp-port-night-xxhdpi")
    @Test fun pairLinkGerman() = shoot("pair_link_de") {
        io.github.patschgoo.anibox.ui.LinkDialog(pairQr, "Wohnzimmer-Shield", "192.168.0.20", "988190", emptyList(), true) {}
    }

    @Config(qualifiers = TV)
    @Test fun tvPairLink() = shoot("tv_pair_link", tv = true) {
        io.github.patschgoo.anibox.ui.LinkDialog(pairQr, "Living room Shield", "192.168.0.20", "988190", emptyList(), true) {}
    }

    // 0.44.1: the Settings window on a TV, with the code field (the user's photo: QR cut off at the top)
    @Config(qualifiers = TV)
    @Test fun tvPairLinkSettings() = shoot("tv_pair_link_settings", tv = true) {
        io.github.patschgoo.anibox.ui.LinkDialog(pairQr, "SHIELD", "192.168.0.20", "063703", emptyList(), true,
            onCode = { _, _, _, _ -> }) {}
    }

    @Config(qualifiers = "w411dp-h891dp-port-night-xxhdpi")
    @Test fun pairLinkSettings() = shoot("pair_link_settings") {
        io.github.patschgoo.anibox.ui.LinkDialog(pairQr, "Pixel", "192.168.0.31", "063703", emptyList(), true,
            onCode = { _, _, _, _ -> }) {}
    }

    private fun playerUi() = PlayerUi(
        title = "Kaze no Tabi",
        episode = "Episode 3 · The Third Wind",
        position = 612.0,
        duration = 1420.0,
        paused = true,
        controls = true,
        decoder = "no",
        hasPrevious = true,
        hasNext = true,
        tracks = listOf(
            Track(1, "audio", "jpn", "", "aac", true, false, false),
            Track(2, "audio", "ger", "German dub", "ac3", false, false, false),
            Track(1, "sub", "ger", "Full", "ass", true, false, false),
            Track(2, "sub", "ger", "Signs & Songs", "ass", false, false, true),
            Track(3, "sub", "eng", "", "subrip", false, true, false),
        ),
    )

    private fun settingsUi() = SettingsUi(
        target = SyncTarget("MEDIABOX", "Drive A", "Anime/AniBox Sync", "DESKTOP-TEST"),
        status = SyncStatus.Done(1_763_900_000_000, 4, 3, 1),
        pc = "DESKTOP-TEST",
        journal = "progress/android-pixel-8-3fa2.jsonl",
        pending = 2,
        addresses = listOf(HostAddress("MEDIABOX", "192.0.2.10", Found.NETBIOS)),
        hosts = listOf("MEDIABOX"),
        audio = "",
        subs = "",
        mode = "",
        pcPrefs = library.prefs,
        autoplay = true,
        resumeBack = 10,
        hwdec = true,
        version = "0.51.0",
        shows = 10,
        lockedShows = 4,
        linkOn = true,
        linkMembers = 2,
        linkReachable = 1,
        deviceName = "Pixel",
        updateNewer = "0.52.0",
        accounts = listOf("MyAnimeList", "Plex"),
        skipOpenings = true,
    )

    private val noSetup = object : SetupActions {
        override fun step(step: SetupStep) {}
        override fun back() {}
        override fun qrText(text: String): String? = null
        override fun typed(host: String, share: String, folder: String): String? = null
        override fun connect(user: String, password: String, address: String) {}
    }

    private val noSettings = object : SettingsActions {
        override fun syncNow() {}
        override fun changeFolder() {}
        override fun signInAgain() {}
        override fun setAddress(host: String, address: String, tailscale: String): String? = null
        override fun forgetAddress(host: String) {}
        override fun setAudio(text: String) {}
        override fun setSubs(text: String) {}
        override fun setMode(mode: String) {}
        override fun setAutoplay(on: Boolean) {}
        override fun setResumeBack(seconds: Int) {}
        override fun setHwdec(on: Boolean) {}
        override fun setMatchFrameRate(on: Boolean) {}
    }

    private val noPlayer = object : PlayerControlActions {
        override fun togglePause() {}
        override fun seekTo(seconds: Double) {}
        override fun seekBy(seconds: Double) {}
        override fun toggleControls() {}
        override fun showControls() {}
        override fun next() {}
        override fun previous() {}
        override fun playNow() {}
        override fun cancelCountdown() {}
        override fun audio(track: Track) {}
        override fun subtitle(track: Track?) {}
        override fun close() {}
        override fun retry() {}
        override fun signIn(user: String, password: String) {}
    }

    private fun fakeLibrary(): String {
        val sb = StringBuilder()
        sb.append("""{"format":1,"version":"1.15.0","generated":1763900000.5,"pc":"DESKTOP-TEST",""")
        sb.append(""""libraries":[{"name":"Anime","kind":"anime"},{"name":"TV-Shows","kind":"series"},{"name":"Movies","kind":"movies"}],""")
        sb.append(""""shares":[{"id":"s1","host":"MEDIABOX","share":"Drive A","address":"192.0.2.10"}],""")
        sb.append(""""prefs":{"audioLangs":["jpn","ger"],"subLangs":["ger","eng"],"subs":"auto"},"shows":[""")
        val shows = listOf(
            Triple("Anime", "Kaze no Tabi", "tv"), Triple("Anime", "Umi to Sora no Aida ni Saku Hana no Monogatari", "tv"),
            Triple("Anime", "Hoshi Movie", "movie"), Triple("Anime", "Yama OVA", "ova"), Triple("Anime", "Tsuki Special", "special"),
            Triple("Anime", "Kawa", "tv"), Triple("Anime", "Mori no Uta", "tv"), Triple("Anime", "Hikari", "ona"),
            Triple("TV-Shows", "Example Street", ""), Triple("Movies", "The Made-up Film", ""),
        )
        shows.forEachIndexed { i, (lib, name, at) ->
            if (i > 0) sb.append(',')
            val kind = when (lib) { "Anime" -> "anime"; "Movies" -> "movie"; else -> "series" }
            val n = when (at) { "movie", "special" -> 1; "ova" -> 2; else -> if (lib == "Movies") 1 else 6 }
            val poster = if (i % 4 == 3) "" else "%012x-%08x.jpg".format(i * 77777L, i * 999L)
            sb.append("""{"id":"$lib\\$name","library":"$lib","folder":"$name","title":"$name","originalTitle":"${if (i == 0) "風の旅" else ""}",""")
            sb.append(""""englishTitle":"${if (i == 0) "Journey of the Wind" else if (i == 1) "The Flower Between Sea and Sky" else ""}","sortTitle":"","mal_id":"${99900 + i}",""")
            sb.append(""""type":"${at.uppercase()}","kind":"$kind","atype":"$at","year":${2010 + i},"description":"${if (i < 2) "A made-up show for the screenshots. Two friends follow the wind across a country of islands, looking for the place where it starts. On the way they meet a lighthouse keeper, a travelling cook and a cat that knows every shortcut." else ""}",""")
            sb.append(""""genres":["Adventure","Slice of Life","Fantasy"],"studio":"Studio Example","poster":"$poster","episodeLength":1440,""")
            if (i == 0) sb.append(""""banner":"https://example.invalid/banner-kaze.jpg","badges":["JA","SUB DE·EN"],"tv":{"castapp":"ok"},""")
            if (i == 1) sb.append(""""badges":["DUB DE"],"tv":{"castapp":"convert"},""")
            sb.append(""""episodes":[""")
            for (e in 1..n) {
                if (e > 1) sb.append(',')
                val file = if (lib == "TV-Shows") "Season 01/Example Street S01E0$e.mkv" else if (name == "Kaze no Tabi") "Kaze no Tabi 0$e.mkv" else if (name.startsWith("Umi")) "Umi 0$e.mkv" else "$name 0$e.mkv"
                val key = "$lib\\$name\\" + file.replace('/', '\\')
                val label = if (lib == "TV-Shows") "S01E0$e" else if (n == 1) name else "Episode $e"
                val title = if (name == "Kaze no Tabi") listOf("The First Wind", "A Lighthouse at Night", "The Third Wind", "", "", "")[e - 1] else ""
                val local = name == "Kaze no Tabi" && e == 6
                sb.append("""{"key":"${key.replace("\\", "\\\\")}","file":"$file","season":null,"number":$e,"label":"$label","title":"$title","duration":${if (e < 4) 1420.0 else "null"},""")
                if (name == "Kaze no Tabi" && e < 5) sb.append(""""image":"https://example.invalid/kaze-$e.jpg","plot":"Episode $e of the made-up show: the friends reach another island and the wind turns.",""")
                sb.append(if (local) """"local":true}""" else """"share":"s1","path":"$lib/$name/$file"}""")
            }
            sb.append("]}")
        }
        sb.append("]}")
        return sb.toString()
    }
}

private const val TV = "w960dp-h540dp-land-television-night-xhdpi"
