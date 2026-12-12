package io.github.patschgoo.anibox.ui

import io.github.patschgoo.anibox.net.AddressRole
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import io.github.patschgoo.anibox.graph
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.data.HostAddress
import io.github.patschgoo.anibox.data.SyncStatus
import io.github.patschgoo.anibox.sync.LanguagePrefs
import io.github.patschgoo.anibox.sync.SyncTarget

data class SettingsUi(
    val target: SyncTarget?,
    val status: SyncStatus,
    val pc: String,
    val journal: String,
    val pending: Int,
    val addresses: List<HostAddress>,
    /** Hosts the library's episodes are on (so an address can be typed for each). */
    val hosts: List<String>,
    /** The address each host is reached at right now (host in small letters → address); none while not connected. */
    val inUse: Map<String, String> = emptyMap(),
    val audio: String,
    val subs: String,
    val mode: String,
    val pcPrefs: LanguagePrefs?,
    val autoplay: Boolean,
    val resumeBack: Int,
    val hwdec: Boolean,
    val evenLoudness: Boolean = false,
    val castBurn: Boolean = true,
    val seekPreviews: Boolean = true,
    val skipSeconds: Int = 10,
    /** Review LOGIC-010: the PC's "Counts as watched at" in percent, and the PC that set it ("" = none yet: 95 %). */
    val watchedAtPercent: Int = 95,
    val watchedAtOn: String = "",
    val passthrough: Boolean = false,
    val matchFrameRate: Boolean = false,
    val onlinePictures: Boolean = true,
    val skipOpenings: Boolean = false,
    val skipEndings: Boolean = false,
    val version: String,
    /** Who's watching: the PC's profiles (shown only when there's more than one). */
    val profiles: List<io.github.patschgoo.anibox.sync.ProfileInfo> = emptyList(),
    val profile: String = "main",
    val askWho: Boolean = true,
    /** 0.86.0 (round 2, pick 1 A): the kids profile this device starts as ("" = Who's watching?). */
    val startAs: String = "",
    val smartDownloads: Boolean = false,
    val downloadsAhead: Int = 2,
    val newEpisodeNotices: Boolean = true,
    val aniskip: Boolean = false,
    val findSkips: Boolean = true,
    val upscale: String = "off",
    val plexAway: String = "720",
    val subLook: io.github.patschgoo.anibox.player.SubLook = io.github.patschgoo.anibox.player.SubLook(),
    val secondSubLang: String = "",
    // 0.51.0: what the status card and the groups' one-line summaries show
    /** Shows in the library, and how many of them are locked. */
    val shows: Int = 0,
    val lockedShows: Int = 0,
    /** This device has drives of its own (the Shield): Library on this device, TV, info files. */
    val drives: Boolean = false,
    /** This device keeps the library itself (Library on this device is on). */
    val homeOn: Boolean = false,
    val linkOn: Boolean = false,
    /** Linked devices (besides this one) and how many answer right now. */
    val linkMembers: Int = 0,
    val linkReachable: Int = 0,
    /** What the other devices call this one. */
    val deviceName: String = "",
    /** A newer version that's ready to install ("" = none known). */
    val updateNewer: String = "",
    /** The lists and Plex signed in here ("MyAnimeList", "Plex" …). */
    val accounts: List<String> = emptyList(),
    /** dark, light or system. */
    val theme: String = "dark",
    /** 0.52.0: the Sync folder is this device's own (its storage or one of its drives), not a share elsewhere. */
    val syncOwn: Boolean = false,
    /** 0.54.0: the Sync folder is outside this device's own storage (a drive, or a shared folder): Move into this device's storage. */
    val syncOutside: Boolean = false,
    val moveIntoOwn: suspend () -> String = { "" },
)

interface SettingsActions {
    fun syncNow()
    fun changeFolder()
    fun signInAgain()
    /** Both addresses of [host] ("" = none); an error to show, or null. */
    fun setAddress(host: String, address: String, tailscale: String): String?
    fun forgetAddress(host: String)
    fun setAudio(text: String)
    fun setSubs(text: String)
    fun setMode(mode: String)
    fun setAutoplay(on: Boolean)
    fun setResumeBack(seconds: Int)
    fun setHwdec(on: Boolean)
    fun setEvenLoudness(on: Boolean) {}
    fun setCastBurn(on: Boolean) {}
    fun setSeekPreviews(on: Boolean) {}
    fun setSkipSeconds(seconds: Int) {}
    fun setPassthrough(on: Boolean) {}
    fun setMatchFrameRate(on: Boolean)
    fun setOnlinePictures(on: Boolean) {}
    fun setSkipOpenings(on: Boolean) {}
    fun setSkipEndings(on: Boolean) {}
    fun setProfile(id: String) {}
    fun setAskWho(on: Boolean) {}
    fun setStartAs(id: String) {}
    fun setSmartDownloads(on: Boolean) {}
    fun setDownloadsAhead(n: Int) {}
    fun setNewEpisodeNotices(on: Boolean) {}
    fun setAniskip(on: Boolean) {}
    fun setFindSkips(on: Boolean) {}
    fun findSkipsAgain() {}
    fun setUpscale(mode: String) {}
    fun setPlexAway(choice: String) {}
    fun setSubLook(look: io.github.patschgoo.anibox.player.SubLook) {}
    fun setSecondSubLang(code: String) {}
}

/** The 8 groups of Settings, the same names and order as AniBox on the PC (0.51.0), and Tools and fixes. */
enum class SettingsGroup(val title: Int, val icon: ImageVector) {
    LIBRARY(R.string.settings_g_library, Icons.Filled.VideoLibrary),
    LOCKS(R.string.settings_g_locks, Icons.Filled.Lock),
    WATCHING(R.string.settings_g_watching, Icons.Filled.PlayArrow),
    DEVICES(R.string.settings_g_devices, Icons.Filled.Link),
    TV(R.string.settings_g_tv, Icons.Filled.Tv),
    SHOWINFO(R.string.settings_g_showinfo, Icons.Filled.Info),
    ACCOUNTS(R.string.settings_g_accounts, Icons.Filled.Person),
    ANIBOX(R.string.settings_g_anibox, Icons.Filled.GridView),
    TOOLS(R.string.settings_g_tools, Icons.Filled.Build),
}

/** Sub-pages inside a group. */
const val SUB_ADVANCED = "advanced"
const val SUB_SUBLOOK = "sublook"

/**
 * Where Settings is: on a phone the open group (null = the list of groups) and its sub-page; on a TV the group chosen in
 * the rail, kept while the app runs. Other pages (the profile page's "Look and text size") open a group with [open].
 */
object SettingsNav {
    var group by mutableStateOf<SettingsGroup?>(null)
    var sub by mutableStateOf<String?>(null)
    var tvGroup by mutableStateOf(SettingsGroup.LIBRARY)
    /** 0.60.0 (D4): set by the first screen's "Link it": the main screen opens on Settings (MainActivity clears it). */
    var openSettingsTab by mutableStateOf(false)
    /** 0.67.0 (full test's Take me there): "home", "library", "review", "help" or "settings"; MainActivity opens that tab and clears it. */
    var gotoTab by mutableStateOf<String?>(null)

    /** Take me there: "settings:GROUP" opens that Settings group, anything else that tab. */
    fun go(where: String) {
        if (where.startsWith("settings")) {
            open(SettingsGroup.entries.firstOrNull { it.name == where.substringAfter("settings:", "") })
            gotoTab = "settings"
        } else if (where.isNotEmpty()) {
            gotoTab = where
        }
    }

    fun open(g: SettingsGroup?, s: String? = null) {
        group = g
        sub = s
        if (g != null) tvGroup = g
    }

    /** Back on a phone: a sub-page closes first, then the group. True when something closed. */
    fun back(): Boolean = when {
        sub != null -> { sub = null; true }
        group != null -> { group = null; true }
        else -> false
    }
}

/** The pieces of Settings that MainActivity fills in (each one a card or a few). */
class SettingsSlots(
    /** Watching → Profiles: your avatar and name (opens the profile page). */
    val profile: @Composable () -> Unit = {},
    /** Watching → Skipping: filler/recap episodes, recaps and previews (FillersUi.kt). */
    val player: @Composable () -> Unit = {},
    /** Watching → Spoiler-free mode. */
    val spoiler: @Composable () -> Unit = {},
    /** AniBox → Look (with "Show newer and advanced settings"). */
    val look: @Composable () -> Unit = {},
    /** Devices and link: this device's name, Link a device, Linked devices, Share my files, Advanced. */
    val device: @Composable () -> Unit = {},
    val link: @Composable () -> Unit = {},
    val linked: @Composable () -> Unit = {},
    val share: @Composable () -> Unit = {},
    val linkAdvanced: @Composable () -> Unit = {},
    /** Library → Library on this device (only on a device with drives). */
    val homeBase: @Composable () -> Unit = {},
    /** Locks per library. */
    val locks: @Composable () -> Unit = {},
    /** Accounts and Plex: your lists, Plex, subtitle sites. */
    val lists: @Composable () -> Unit = {},
    /** Show info: Info files (NFO, drives only) and Where to watch (Labs). */
    val infoFiles: @Composable () -> Unit = {},
    val where: @Composable () -> Unit = {},
    /** TV: channels in Plex, subtitles in the picture, movie night. */
    val tv: @Composable () -> Unit = {},
    /** AniBox → Updates: the update line. */
    val update: @Composable () -> Unit = {},
    /** Tools and fixes → History of changes (null = not on this device). */
    val onHistory: (() -> Unit)? = null,
    /** 0.52.0: Devices and link → Sync folder → Change… (the dialog that moves it). */
    val moveSyncFolder: @Composable (onClose: () -> Unit) -> Unit = {},
)

/** The groups this device shows: a group with nothing on it here is left out. */
@Composable
fun settingsGroups(ui: SettingsUi): List<SettingsGroup> {
    val tv = LocalTv.current
    return SettingsGroup.entries.filter { g ->
        when (g) {
            SettingsGroup.LOCKS -> !AniLook.simple && ui.shows > 0
            SettingsGroup.TV -> (ui.drives && !AniLook.simple) || (Labs.on && (tv || ui.drives))
            else -> true
        }
    }
}

/**
 * Settings (0.51.0): on a phone a status card, Find a setting and the 8 groups, each opening its own page; on a TV a
 * rail with the groups beside the chosen group's page (Right enters the page, Left goes back to the rail).
 */
@Composable
fun SettingsScreen(ui: SettingsUi, actions: SettingsActions, slots: SettingsSlots = SettingsSlots()) {
    var editHost by rememberSaveable { mutableStateOf<String?>(null) }
    var licence by rememberSaveable { mutableStateOf<String?>(null) }
    val groups = settingsGroups(ui)
    val content: @Composable (SettingsGroup, String?) -> Unit = { g, sub ->
        GroupContent(g, sub, ui, actions, slots, groups, onEditHost = { editHost = it }, onLicence = { licence = it })
    }
    if (LocalTv.current) {
        TvSettings(ui, groups, content)
    } else {
        val g = SettingsNav.group?.takeIf { it in groups }
        BackHandler(enabled = g != null) { SettingsNav.back() }
        if (g == null) {
            SettingsHome(ui, groups)
        } else {
            val sub = SettingsNav.sub
            key(g, sub) {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    PageTitle(if (sub != null) subTitle(sub) else stringResource(g.title)) { SettingsNav.back() }
                    content(g, sub)
                    Gap(8)
                }
            }
        }
    }
    editHost?.let { h ->
        val saved = ui.addresses.firstOrNull { it.host.equals(h, ignoreCase = true) }
        AddressDialog(h, saved?.address.orEmpty(), saved?.tailscale.orEmpty(),
            onSave = { a, ts -> actions.setAddress(h, a, ts).also { if (it == null) editHost = null } },
            onForget = { actions.forgetAddress(h); editHost = null },
            onDismiss = { editHost = null })
    }
    licence?.let { f -> LicenceDialog(f) { licence = null } }
}

@Composable
private fun subTitle(sub: String): String = when (sub) {
    SUB_ADVANCED -> stringResource(R.string.settings_advanced)
    SUB_SUBLOOK -> stringResource(R.string.sublook_title)
    else -> sub
}

@Composable
private fun PageTitle(title: String, onBack: (() -> Unit)?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) {
            IconButton(modifier = Modifier.focusRing(24.dp), onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back), tint = AniColors.text)
            }
            HGap(4)
        }
        Text(title, style = MaterialTheme.typography.headlineSmall, color = AniColors.text, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        HelpButton("settings")
    }
}

// -- the phone's first page: status, search, groups --------------------------------------------------------------

@Composable
private fun SettingsHome(ui: SettingsUi, groups: List<SettingsGroup>) {
    var query by rememberSaveable { mutableStateOf("") }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.tab_settings), style = MaterialTheme.typography.headlineMedium, color = AniColors.text, modifier = Modifier.weight(1f))
            HelpButton("settings")
        }
        StatusCard(ui)
        OutlinedTextField(
            value = query,
            onValueChange = { query = it.take(60) },
            modifier = Modifier.fillMaxWidth().focusRing(14.dp, inset = true),
            placeholder = { Text(stringResource(R.string.settings_find), color = AniColors.muted) },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = AniColors.muted) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.settings_find_clear), tint = AniColors.muted) }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = AniColors.acc, unfocusedBorderColor = AniColors.line2,
                focusedTextColor = AniColors.text, unfocusedTextColor = AniColors.text, cursorColor = AniColors.acc,
                focusedContainerColor = AniColors.s1, unfocusedContainerColor = AniColors.s1,
            ),
        )
        if (query.isNotBlank()) {
            SearchResults(query.trim(), groups)
        } else {
            ListCard {
                val main = groups.filter { it != SettingsGroup.TOOLS }
                main.forEachIndexed { i, g ->
                    if (i > 0) HorizontalDivider(color = AniColors.line)
                    GroupRow(g, groupSummary(g, ui)) { SettingsNav.open(g) }
                }
            }
            ListCard { GroupRow(SettingsGroup.TOOLS, groupSummary(SettingsGroup.TOOLS, ui)) { SettingsNav.open(SettingsGroup.TOOLS) } }
        }
        Gap(8)
    }
}

/** A card for rows that reach its edges (the groups' list). */
@Composable
private fun ListCard(content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(AniColors.s1).border(1.dp, AniColors.line, shape).padding(horizontal = 8.dp, vertical = 4.dp)) { content() }
}

@Composable
private fun GroupRow(g: SettingsGroup, summary: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 68.dp).focusRing(12.dp, inset = true).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background(AniColors.s2), contentAlignment = Alignment.Center) {
            Icon(g.icon, contentDescription = null, tint = AniColors.acc, modifier = Modifier.size(22.dp))
        }
        HGap(14)
        Column(Modifier.weight(1f)) {
            Text(stringResource(g.title), style = MaterialTheme.typography.titleMedium, color = AniColors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (summary.isNotEmpty()) Text(summary, style = MaterialTheme.typography.bodySmall, color = AniColors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        HGap(8)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = AniColors.muted)
    }
}

/** Library, Sync folder, Link and Update, each with a coloured dot and one line; a tap opens its group. */
@Composable
private fun StatusCard(ui: SettingsUi) {
    val lib = libraryStatus(ui)
    val sync = (if (ui.target != null) AniColors.green else AniColors.muted) to (ui.target?.display ?: stringResource(R.string.settings_no_folder))
    val link = when {
        !ui.linkOn -> AniColors.muted to stringResource(R.string.settings_st_link_off)
        ui.linkMembers == 0 -> AniColors.muted to stringResource(R.string.settings_st_link_none)
        else -> (if (ui.linkReachable > 0) AniColors.green else AniColors.orange) to stringResource(R.string.settings_st_link_reach, ui.linkReachable, ui.linkMembers)
    }
    val update = if (ui.updateNewer.isNotEmpty()) AniColors.orange to stringResource(R.string.settings_st_update_ready, ui.updateNewer)
    else AniColors.green to stringResource(R.string.settings_st_update_this, ui.version)
    val shape = RoundedCornerShape(16.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(AniColors.s1).border(1.dp, AniColors.line, shape).padding(8.dp)) {
        Row {
            StatusItem(stringResource(R.string.settings_g_library), lib, Modifier.weight(1f)) { SettingsNav.open(SettingsGroup.LIBRARY) }
            StatusItem(stringResource(R.string.settings_st_sync), sync, Modifier.weight(1f)) { SettingsNav.open(SettingsGroup.LIBRARY) }
        }
        Row {
            StatusItem(stringResource(R.string.settings_st_link), link, Modifier.weight(1f)) { SettingsNav.open(SettingsGroup.DEVICES) }
            StatusItem(stringResource(R.string.settings_st_update), update, Modifier.weight(1f)) { SettingsNav.open(SettingsGroup.ANIBOX) }
        }
    }
}

@Composable
private fun libraryStatus(ui: SettingsUi): Pair<Color, String> {
    val s = ui.status
    return when {
        s is SyncStatus.Failed -> AniColors.orange to stringResource(R.string.settings_st_failed)
        ui.shows == 0 -> AniColors.muted to stringResource(R.string.settings_st_no_library)
        s is SyncStatus.Done -> AniColors.green to pluralStringResource(R.plurals.shows, ui.shows, ui.shows) + " · " +
            android.text.format.DateUtils.getRelativeTimeSpanString(s.time, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS)
        else -> AniColors.green to pluralStringResource(R.plurals.shows, ui.shows, ui.shows)
    }
}

@Composable
private fun StatusItem(label: String, value: Pair<Color, String>, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.focusRing(10.dp, inset = true).clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(value.first))
            HGap(6)
            Text(label, style = MaterialTheme.typography.titleSmall, color = AniColors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(value.second, style = MaterialTheme.typography.bodySmall, color = AniColors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The one-line summary under a group's name: what's set there right now. */
@Composable
fun groupSummary(g: SettingsGroup, ui: SettingsUi): String = when (g) {
    SettingsGroup.LIBRARY -> if (ui.shows == 0) stringResource(R.string.settings_st_no_library) else listOfNotNull(
        pluralStringResource(R.plurals.shows, ui.shows, ui.shows),
        when {
            ui.homeOn -> stringResource(R.string.settings_sum_here)
            ui.pc.isNotEmpty() -> stringResource(R.string.settings_sum_from, ui.pc)
            else -> null
        },
    ).joinToString(" · ")
    SettingsGroup.LOCKS -> stringResource(R.string.settings_sum_locks, ui.lockedShows, ui.shows)
    SettingsGroup.WATCHING -> {
        val audio = langCodes(ui.audio).ifEmpty { ui.pcPrefs?.audioLangs.orEmpty() }.ifEmpty { listOf("jpn") }.first()
        val subs = langCodes(ui.subs).ifEmpty { ui.pcPrefs?.subLangs.orEmpty() }.firstOrNull()
        listOfNotNull(
            langWord(audio),
            if (ui.mode == "off" || subs == null) stringResource(R.string.settings_sum_subs_off) else stringResource(R.string.settings_sum_subs, langWord(subs)),
            if (ui.skipOpenings) stringResource(R.string.settings_sum_skip) else null,
        ).joinToString(" · ")
    }
    SettingsGroup.DEVICES -> listOfNotNull(
        if (ui.linkMembers > 0) pluralStringResource(R.plurals.settings_sum_linked, ui.linkMembers, ui.linkMembers) else stringResource(R.string.settings_st_link_none),
        ui.deviceName.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.settings_sum_this, it) },
    ).joinToString(" · ")
    SettingsGroup.TV -> if (ui.drives && !AniLook.simple) stringResource(R.string.settings_sum_tv) else stringResource(R.string.party_kicker)
    SettingsGroup.SHOWINFO -> stringResource(if (ui.onlinePictures) R.string.settings_online_pictures else R.string.settings_sum_pictures_off)
    SettingsGroup.ACCOUNTS -> ui.accounts.joinToString(" · ").ifEmpty { stringResource(R.string.settings_sum_signed_out) }
    SettingsGroup.ANIBOX -> listOf(
        ui.version,
        stringResource(when (ui.theme) { "light" -> R.string.look_light; "system" -> R.string.look_system; else -> R.string.look_dark }),
        stringResource(if (Labs.on && !AniLook.simple) R.string.settings_sum_adv_on else R.string.settings_sum_adv_off),
    ).joinToString(" · ")
    SettingsGroup.TOOLS -> stringResource(R.string.settings_sum_tools)
}

// -- Find a setting: a plain text match over the rows' titles ------------------------------------------------------

private class Findable(val title: Int, val group: SettingsGroup, val sub: String? = null)

private val FINDABLE = listOf(
    Findable(R.string.settings_folder_kicker, SettingsGroup.DEVICES), Findable(R.string.common_sync_now, SettingsGroup.DEVICES),
    Findable(R.string.sync_change_title, SettingsGroup.DEVICES), Findable(R.string.home_kicker, SettingsGroup.LIBRARY),
    Findable(R.string.dec_locks_kicker, SettingsGroup.LOCKS),
    Findable(R.string.settings_profile_kicker, SettingsGroup.WATCHING), Findable(R.string.settings_who_start, SettingsGroup.WATCHING),
    Findable(R.string.settings_playback_kicker, SettingsGroup.WATCHING), Findable(R.string.settings_autoplay, SettingsGroup.WATCHING),
    Findable(R.string.settings_resume, SettingsGroup.WATCHING), Findable(R.string.settings_hwdec, SettingsGroup.WATCHING),
    Findable(R.string.ideas_upscale, SettingsGroup.WATCHING), Findable(R.string.settings_frame_rate, SettingsGroup.WATCHING),
    Findable(R.string.settings_langs_kicker, SettingsGroup.WATCHING), Findable(R.string.settings_audio, SettingsGroup.WATCHING),
    Findable(R.string.settings_subs, SettingsGroup.WATCHING), Findable(R.string.settings_subs_mode, SettingsGroup.WATCHING),
    Findable(R.string.dualsubs_title, SettingsGroup.WATCHING), Findable(R.string.sublook_title, SettingsGroup.WATCHING, SUB_SUBLOOK),
    Findable(R.string.settings_skipping_kicker, SettingsGroup.WATCHING), Findable(R.string.settings_skip_openings, SettingsGroup.WATCHING),
    Findable(R.string.settings_skip_endings, SettingsGroup.WATCHING), Findable(R.string.ideas_aniskip, SettingsGroup.WATCHING),
    Findable(R.string.skipfind_switch, SettingsGroup.WATCHING),
    Findable(R.string.fillers_skip_fillers, SettingsGroup.WATCHING), Findable(R.string.fillers_skip_recaps, SettingsGroup.WATCHING),
    Findable(R.string.fillers_skip_recap_part, SettingsGroup.WATCHING), Findable(R.string.fillers_skip_preview_part, SettingsGroup.WATCHING),
    Findable(R.string.labs_spoiler, SettingsGroup.WATCHING), Findable(R.string.ideas_smart_downloads, SettingsGroup.WATCHING),
    Findable(R.string.ideas_notices, SettingsGroup.WATCHING),
    Findable(R.string.settings_this_device, SettingsGroup.DEVICES), Findable(R.string.ask_rename, SettingsGroup.DEVICES),
    Findable(R.string.pair_card_kicker, SettingsGroup.DEVICES), Findable(R.string.pair_link_title, SettingsGroup.DEVICES),
    Findable(R.string.pair_show_me, SettingsGroup.DEVICES), Findable(R.string.ask_accept_title, SettingsGroup.DEVICES), Findable(R.string.plexlink_title, SettingsGroup.DEVICES),
    Findable(R.string.settings_linked_kicker, SettingsGroup.DEVICES), Findable(R.string.link_switch, SettingsGroup.DEVICES),
    Findable(R.string.sw_kicker, SettingsGroup.DEVICES), Findable(R.string.settings_advanced, SettingsGroup.DEVICES, SUB_ADVANCED),
    // 0.60.0 (D1, D2): the key keeper and Max linked devices sit in the Advanced linking fold of the page itself
    Findable(R.string.link_keeper, SettingsGroup.DEVICES), Findable(R.string.link_max, SettingsGroup.DEVICES),
    Findable(R.string.usecode_kicker, SettingsGroup.DEVICES), Findable(R.string.doctor_kicker, SettingsGroup.DEVICES),
    Findable(R.string.linkfold_title, SettingsGroup.DEVICES),
    Findable(R.string.link_meet, SettingsGroup.DEVICES, SUB_ADVANCED), Findable(R.string.link_relay, SettingsGroup.DEVICES, SUB_ADVANCED),
    Findable(R.string.link_port, SettingsGroup.DEVICES, SUB_ADVANCED), Findable(R.string.link_keep, SettingsGroup.DEVICES, SUB_ADVANCED),
    Findable(R.string.anywhere_title, SettingsGroup.DEVICES, SUB_ADVANCED), Findable(R.string.link_leave, SettingsGroup.DEVICES, SUB_ADVANCED),
    Findable(R.string.settings_addresses_kicker, SettingsGroup.DEVICES, SUB_ADVANCED), Findable(R.string.settings_forget_pw, SettingsGroup.DEVICES, SUB_ADVANCED),
    Findable(R.string.live_kicker, SettingsGroup.TV), Findable(R.string.burnin_kicker, SettingsGroup.TV), Findable(R.string.party_kicker, SettingsGroup.TV),
    Findable(R.string.settings_online_pictures, SettingsGroup.SHOWINFO), Findable(R.string.nfo_kicker, SettingsGroup.SHOWINFO),
    Findable(R.string.ww_kicker, SettingsGroup.SHOWINFO),
    Findable(R.string.lists_kicker, SettingsGroup.ACCOUNTS), Findable(R.string.subs_kicker, SettingsGroup.ACCOUNTS),
    Findable(R.string.look_kicker, SettingsGroup.ANIBOX), Findable(R.string.look_colours, SettingsGroup.ANIBOX),
    Findable(R.string.look_text, SettingsGroup.ANIBOX), Findable(R.string.look_simple, SettingsGroup.ANIBOX),
    Findable(R.string.settings_updates_kicker, SettingsGroup.ANIBOX), Findable(R.string.settings_about_kicker, SettingsGroup.ANIBOX),
    Findable(R.string.check_kicker, SettingsGroup.TOOLS), Findable(R.string.first_test_kicker, SettingsGroup.TOOLS),
    Findable(R.string.settings_debug_kicker, SettingsGroup.TOOLS), Findable(R.string.debug_send, SettingsGroup.TOOLS),
    Findable(R.string.hist_open, SettingsGroup.TOOLS), Findable(R.string.reset_kicker, SettingsGroup.TOOLS),
)

@Composable
private fun SearchResults(query: String, groups: List<SettingsGroup>) {
    val q = query.lowercase()
    val hits = (groups.map { Triple(stringResource(it.title), it, null as String?) } +
        FINDABLE.filter { it.group in groups }.map { Triple(stringResource(it.title), it.group, it.sub) })
        .filter { it.first.lowercase().contains(q) }
        .distinctBy { it.first.lowercase() to it.second }
    if (hits.isEmpty()) {
        Text(stringResource(R.string.settings_find_none, query), style = MaterialTheme.typography.bodyMedium, color = AniColors.muted)
        return
    }
    ListCard {
        hits.forEachIndexed { i, (title, g, sub) ->
            if (i > 0) HorizontalDivider(color = AniColors.line)
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).focusRing(12.dp, inset = true).clickable { SettingsNav.open(g, sub) }.padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(g.icon, contentDescription = null, tint = AniColors.acc, modifier = Modifier.size(20.dp))
                HGap(12)
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleSmall, color = AniColors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(stringResource(g.title) + (if (sub != null) " › " + subTitle(sub) else ""), style = MaterialTheme.typography.bodySmall, color = AniColors.muted, maxLines = 1)
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = AniColors.muted)
            }
        }
    }
}

// -- the TV: a rail of groups beside the chosen group's page ------------------------------------------------------

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun TvSettings(ui: SettingsUi, groups: List<SettingsGroup>, content: @Composable (SettingsGroup, String?) -> Unit) {
    val g = SettingsNav.tvGroup.takeIf { it in groups } ?: groups.first()
    val sub = SettingsNav.sub
    BackHandler(enabled = sub != null) { SettingsNav.sub = null }
    // Coming in from the menu or the page, the remote lands on the chosen group (not the nearest one), so the page stays.
    val requesters = remember(groups) { groups.associateWith { androidx.compose.ui.focus.FocusRequester() } }
    Row(Modifier.fillMaxSize()) {
        Column(
            Modifier.width(250.dp).fillMaxHeight().focusRestorer(requesters.getValue(g)).verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(stringResource(R.string.tab_settings), style = MaterialTheme.typography.headlineSmall, color = AniColors.text, modifier = Modifier.padding(start = 10.dp, bottom = 6.dp))
            for (x in groups) {
                if (x == SettingsGroup.TOOLS) {
                    HorizontalDivider(color = AniColors.line, modifier = Modifier.padding(vertical = 4.dp))
                }
                RailItem(x, x == g, Modifier.focusRequester(requesters.getValue(x))) { if (SettingsNav.tvGroup != x) { SettingsNav.tvGroup = x; SettingsNav.sub = null } }
            }
        }
        Box(Modifier.width(1.dp).fillMaxHeight().background(AniColors.line))
        key(g, sub) {
            Column(
                Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                PageTitle(if (sub != null) subTitle(sub) else stringResource(g.title), if (sub != null) ({ SettingsNav.sub = null }) else null)
                content(g, sub)
                Gap(8)
            }
        }
    }
}

/** A group in the TV's rail: the remote's focus picks it (the page beside it follows), Right enters the page. */
@Composable
private fun RailItem(g: SettingsGroup, selected: Boolean, modifier: Modifier, onPick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    val color = if (selected) AniColors.acc else AniColors.soft
    Row(
        modifier
            .fillMaxWidth()
            .height(44.dp)
            .onFocusChanged { if (it.isFocused) onPick() }
            .focusRing(12.dp, grow = 1.02f)
            .clip(shape)
            .background(if (selected) AniColors.s2 else Color.Transparent)
            .clickable(onClick = onPick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(g.icon, contentDescription = null, tint = color, modifier = Modifier.size(22.dp))
        HGap(12)
        Text(stringResource(g.title), style = MaterialTheme.typography.labelLarge, color = if (selected) AniColors.text else AniColors.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// -- each group's page ---------------------------------------------------------------------------------------------

/** A row that opens another page (a group or a sub-page): title, one line, and an arrow. */
@Composable
internal fun NavRow(title: String, note: String, onClick: () -> Unit) {
    Card {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing(8.dp, inset = true).clickable(onClick = onClick),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = AniColors.text)
                if (note.isNotEmpty()) Text(note, style = MaterialTheme.typography.bodySmall, color = AniColors.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            HGap(8)
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = AniColors.muted)
        }
    }
}

@Composable
private fun GroupContent(
    g: SettingsGroup, sub: String?, ui: SettingsUi, actions: SettingsActions, slots: SettingsSlots, groups: List<SettingsGroup>,
    onEditHost: (String) -> Unit, onLicence: (String) -> Unit,
) {
    val tv = LocalTv.current
    when (g) {
        SettingsGroup.LIBRARY -> {
            slots.homeBase()
            if (SettingsGroup.LOCKS in groups) NavRow(stringResource(R.string.dec_locks_kicker), groupSummary(SettingsGroup.LOCKS, ui)) { SettingsNav.open(SettingsGroup.LOCKS) }
        }
        SettingsGroup.LOCKS -> slots.locks()
        SettingsGroup.WATCHING -> if (sub == SUB_SUBLOOK) {
            Card {
                SubLookPreview(ui.subLook)
                Gap(12)
                SubLookChoices(ui.subLook, actions::setSubLook)
            }
        } else WatchingPage(ui, actions, slots, tv)
        SettingsGroup.DEVICES -> if (sub == SUB_ADVANCED) {
            slots.linkAdvanced()
            AddressesCard(ui, onEditHost)
            if (ui.syncOwn) Card {
                Text(stringResource(R.string.sync_shared_old), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
                Text(stringResource(R.string.sync_shared_old_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                Gap(8)
                QuietButton(stringResource(R.string.sync_shared_old_btn)) { actions.changeFolder() }
            }
            Card {
                Text(stringResource(R.string.settings_forget_pw), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
                Text(stringResource(R.string.settings_sign_in_short), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                Gap(8)
                AskFirstButton(
                    stringResource(R.string.settings_forget_pw_yes), stringResource(R.string.settings_forget_pw_title),
                    stringResource(R.string.settings_forget_pw_text), stringResource(R.string.settings_forget_pw_yes),
                ) { actions.signInAgain() }
            }
        } else {
            // 0.80.0: each part opens and closes (Fold.kt); the Sync folder with Sync now stays open by default
            Fold("devices.device", stringResource(if (tv) R.string.settings_this_device else R.string.settings_phone_kicker), stringResource(R.string.fold_sum_device)) { slots.device() }
            Fold("devices.link", stringResource(R.string.pair_card_kicker), stringResource(R.string.fold_sum_link)) { slots.link() }
            Fold("devices.linked", stringResource(R.string.settings_linked_kicker), stringResource(R.string.fold_sum_linked)) { slots.linked() }
            Fold("devices.sharing", stringResource(R.string.sw_kicker), stringResource(R.string.fold_sum_sharing)) { slots.share() }
            SyncFolderCard(ui, actions, slots) // 0.52.0: with the devices (the same tab as on the PC)
            NavRow(stringResource(R.string.settings_advanced), stringResource(R.string.settings_advanced_sum)) { SettingsNav.open(SettingsGroup.DEVICES, SUB_ADVANCED) }
        }
        SettingsGroup.TV -> slots.tv()
        SettingsGroup.SHOWINFO -> {
            Card {
                SwitchRow(stringResource(R.string.settings_online_pictures), stringResource(R.string.settings_online_pictures_note), ui.onlinePictures, actions::setOnlinePictures)
            }
            if (ui.drives && !AniLook.simple) Fold("info.nfo", stringResource(R.string.nfo_kicker), stringResource(R.string.fold_sum_nfo)) { slots.infoFiles() }
            if (Labs.on) Fold("info.where", stringResource(R.string.ww_kicker), stringResource(R.string.fold_sum_where)) { slots.where() }
        }
        SettingsGroup.ACCOUNTS -> slots.lists()
        SettingsGroup.ANIBOX -> {
            Fold("anibox.look", stringResource(R.string.look_kicker), stringResource(R.string.fold_sum_look)) { slots.look() }
            Card {
                Kicker(stringResource(R.string.settings_updates_kicker))
                Gap(6)
                Text(stringResource(R.string.settings_version, ui.version), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
                Text(stringResource(R.string.settings_made_by), style = MaterialTheme.typography.bodySmall, color = AniColors.violet) // 0.82.0: the credit, light purple
                slots.update()
            }
            Fold("anibox.about", stringResource(R.string.settings_about_kicker), stringResource(R.string.fold_sum_about)) { Card {
                Text(stringResource(R.string.settings_privacy), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                Gap(6)
                Text(stringResource(R.string.settings_gpl), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
                Gap(8)
                for ((name, file) in LICENCES) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 44.dp).focusRing(8.dp, inset = true).clickable { onLicence(file) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(name, style = MaterialTheme.typography.bodyMedium, color = AniColors.acc, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            } }
        }
        SettingsGroup.TOOLS -> {
            // 0.80.0: every tool opens and closes; Old update files says on its line how much can be freed
            Fold("tools.check", stringResource(R.string.check_kicker), stringResource(R.string.fold_sum_check)) { SetupCheckCard() }
            Fold("tools.tests", stringResource(R.string.tests_kicker), stringResource(R.string.fold_sum_tests)) { DeviceTestsCard() } // 0.62.0
            Fold("tools.first", stringResource(R.string.first_test_kicker), stringResource(R.string.fold_sum_first)) { FirstTestCard() }
            Fold("tools.full", stringResource(R.string.full_test_kicker), stringResource(R.string.fold_sum_full)) { FullTestCard() } // 0.67.0
            Fold("tools.debug", stringResource(R.string.settings_debug_kicker), stringResource(R.string.fold_sum_debug)) { DebugCard() }
            OldUpdatesFold()
            slots.onHistory?.let { NavRow(stringResource(R.string.hist_open), "", it) }
            Fold("tools.reset", stringResource(R.string.reset_kicker), stringResource(R.string.fold_sum_reset)) { CleanResetCard() }
        }
    }
}

/**
 * Devices and link → Sync folder (0.52.0, was under Library): where it is ("Your Sync folder: … (on this device)"), Sync
 * now, Change… (moves it), the older shared folder, and this device's progress file.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SyncFolderCard(ui: SettingsUi, actions: SettingsActions, slots: SettingsSlots) {
    var moving by rememberSaveable { mutableStateOf(false) }
    Card {
        Kicker(stringResource(R.string.settings_folder_kicker))
        Gap(6)
        val t = ui.target
        Text(
            when {
                t == null -> stringResource(R.string.settings_no_folder)
                ui.syncOwn -> stringResource(R.string.sync_own_line, t.display)
                else -> stringResource(R.string.sync_shared_line, t.display)
            },
            style = MaterialTheme.typography.titleSmall, color = AniColors.text,
        )
        if (ui.pc.isNotEmpty()) Text(stringResource(R.string.setup_from_pc, ui.pc), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        Gap(8)
        Row(verticalAlignment = Alignment.CenterVertically) { StatusPill(ui.status) }
        if (ui.status is SyncStatus.Failed) {
            Gap(6)
            Text(ui.status.message, style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
        }
        Gap(12)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PrimaryButton(stringResource(R.string.common_sync_now), enabled = ui.status != SyncStatus.Running && ui.target != null) { actions.syncNow() }
            QuietButton(stringResource(R.string.sync_change)) { moving = true }
            // 0.60.1 (user: "what does it do?"): only for devices with an AniBox from before 0.52; with the own
            // Sync folder it sits under Advanced
            if (!ui.syncOwn) QuietButton(stringResource(R.string.sync_shared_old)) { actions.changeFolder() }
        }
        if (ui.syncOutside && ui.target != null) MoveIntoOwn(ui)
        if (ui.target != null) {
            Gap(12)
            Text(stringResource(R.string.settings_journal, ui.journal), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
            Text(
                if (ui.pending == 0) stringResource(R.string.settings_pending_none) else pluralStringResource(R.plurals.settings_pending, ui.pending, ui.pending),
                style = MaterialTheme.typography.bodySmall,
                color = AniColors.muted,
            )
        }
    }
    if (moving) slots.moveSyncFolder { moving = false }
}

/**
 * 0.54.0 (map I54, point 1): Move into this device's storage, for a Sync folder outside it. The same move as Change…
 * (copy, check, switch); the old files are deleted only where this device moved the folder itself.
 */
@Composable
private fun MoveIntoOwn(ui: SettingsUi) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf("") }
    Gap(8)
    QuietButton(stringResource(R.string.sync_move_own), enabled = !busy) {
        busy = true
        scope.launch {
            result = try { ui.moveIntoOwn() } catch (e: Exception) { e.message ?: e.javaClass.simpleName }
            busy = false
        }
    }
    Text(stringResource(R.string.sync_move_own_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
    if (busy) Text(stringResource(R.string.sync_moving), style = MaterialTheme.typography.bodySmall, color = AniColors.acc)
    if (result.isNotEmpty()) Text(result, style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
}

/** Devices and link → Advanced → Addresses of your devices (hidden while there's no device to type one for). */
@Composable
private fun AddressesCard(ui: SettingsUi, onEditHost: (String) -> Unit) {
    val hosts = (ui.hosts + ui.addresses.map { it.host }).distinctBy { it.lowercase() }
    if (hosts.isEmpty()) return
    Card {
        Kicker(stringResource(R.string.settings_addresses_kicker))
        Gap(6)
        Text(stringResource(R.string.settings_addresses_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        for (h in hosts) {
            val saved = ui.addresses.firstOrNull { it.host.equals(h, ignoreCase = true) }
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing(8.dp, inset = true).clickable { onEditHost(h) }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(h, style = MaterialTheme.typography.titleSmall, color = AniColors.text)
                    Text(
                        saved?.let { a ->
                            listOfNotNull(
                                a.address.ifEmpty { null },
                                a.tailscale.ifEmpty { null }?.let { stringResource(R.string.settings_address_line_ts, it) },
                                a.how.label,
                            ).joinToString(" · ")
                        } ?: stringResource(R.string.settings_address_none),
                        style = MaterialTheme.typography.bodySmall,
                        color = AniColors.muted,
                    )
                    // Which of the two is used right now.
                    ui.inUse[h.lowercase()]?.let { a ->
                        Text(
                            stringResource(
                                when {
                                    io.github.patschgoo.anibox.net.Reach.isTailscale(a) -> R.string.settings_address_using_ts
                                    io.github.patschgoo.anibox.net.Reach.isHome(a) -> R.string.settings_address_using_home
                                    else -> R.string.settings_address_using
                                },
                                a,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = AniColors.soft,
                        )
                    }
                }
                TextButton(modifier = Modifier.focusRing(20.dp), onClick = { onEditHost(h) }) { Text(stringResource(R.string.common_edit)) }
            }
        }
    }
}

@Composable
private fun WatchingPage(ui: SettingsUi, actions: SettingsActions, slots: SettingsSlots, tv: Boolean) {
    // -- profiles
    slots.profile()
    if (ui.profiles.size > 1) Fold("watching.profiles", stringResource(R.string.settings_profile_kicker), stringResource(R.string.fold_sum_profiles)) {
        Card {
            Kicker(stringResource(R.string.settings_profile_kicker))
            Gap(8)
            ChoiceChips(ui.profiles.map { it.id to (it.label + if (it.hasPin) " 🔒" else "") }, ui.profile, actions::setProfile)
            Gap(4)
            Text(stringResource(R.string.settings_profile_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            Gap(8)
            SwitchRow(stringResource(R.string.settings_who_start), stringResource(R.string.settings_who_start_note), ui.askWho, actions::setAskWho)
            Gap(8)
            StartAsCard(ui.profiles.filter { it.kids }, ui.startAs, actions::setStartAs)
        }
    }

    // -- player (0.80.0: each card opens and closes)
    Fold("watching.player", stringResource(R.string.settings_playback_kicker), stringResource(R.string.fold_sum_player)) { Card {
        Kicker(stringResource(R.string.settings_playback_kicker))
        Gap(8)
        SwitchRow(stringResource(R.string.settings_autoplay), stringResource(R.string.settings_autoplay_note), ui.autoplay, actions::setAutoplay)
        Gap(8)
        Text(stringResource(R.string.settings_resume), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
        Gap(4)
        ChoiceChips(listOf(0, 5, 10, 15, 30).map { it to stringResource(R.string.settings_seconds, it) }, ui.resumeBack, actions::setResumeBack)
        Gap(8)
        Text(stringResource(R.string.settings_skip_time), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
        Gap(4)
        ChoiceChips(io.github.patschgoo.anibox.player.PlayerKeys.JUMPS.map { it to stringResource(R.string.settings_seconds, it) }, ui.skipSeconds, actions::setSkipSeconds)
        Text(stringResource(R.string.settings_skip_time_note), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
        Gap(8)
        // review LOGIC-010: set on the PC, followed here (read only)
        Text(stringResource(R.string.settings_watched_at), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
        Text(
            if (ui.watchedAtOn.isNotEmpty()) stringResource(R.string.settings_watched_at_on, ui.watchedAtPercent, ui.watchedAtOn)
            else stringResource(R.string.settings_watched_at_plain, ui.watchedAtPercent),
            style = MaterialTheme.typography.bodySmall, color = AniColors.soft,
        )
        Gap(8)
        SwitchRow(stringResource(R.string.settings_hwdec), stringResource(R.string.settings_hwdec_note), ui.hwdec, actions::setHwdec)
        if (!tv) {
            Gap(8)
            SwitchRow(stringResource(R.string.settings_seek_previews), stringResource(R.string.settings_seek_previews_note), ui.seekPreviews, actions::setSeekPreviews)
        }
        Gap(8)
        SwitchRow(stringResource(R.string.settings_even_loudness), stringResource(R.string.settings_even_loudness_note), ui.evenLoudness, actions::setEvenLoudness)
        Gap(8)
        SwitchRow(stringResource(R.string.settings_passthrough), stringResource(R.string.settings_passthrough_note), ui.passthrough, actions::setPassthrough)
        Gap(8)
        SwitchRow(stringResource(R.string.owncast_burn), stringResource(R.string.owncast_burn_note), ui.castBurn, actions::setCastBurn)
        if (!tv) {
            // 0.72.0 (gap review G10): Plex's smaller stream when the file can't be reached or on mobile data
            Gap(8)
            Text(stringResource(R.string.gap_plex_away), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
            Gap(4)
            ChoiceChips(
                listOf("720" to stringResource(R.string.gap_plex_720), "480" to stringResource(R.string.gap_plex_480),
                    "off" to stringResource(R.string.gap_plex_off)),
                ui.plexAway, actions::setPlexAway,
            )
            Gap(4)
            Text(stringResource(R.string.gap_plex_away_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        }
        if (Labs.on) {  // picture upscaling is a Labs feature (LabsUi.kt)
            Gap(8)
            Text(stringResource(R.string.ideas_upscale), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
            Gap(4)
            ChoiceChips(
                listOf("off" to stringResource(R.string.ideas_upscale_off), "sharp" to stringResource(R.string.ideas_upscale_sharp),
                    "soft" to stringResource(R.string.ideas_upscale_soft), "light" to stringResource(R.string.ideas_upscale_light)),
                ui.upscale, actions::setUpscale,
            )
            Gap(4)
            Text(stringResource(R.string.ideas_upscale_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        }
        if (tv && Labs.on) {
            Gap(8)
            SwitchRow(stringResource(R.string.settings_frame_rate), stringResource(R.string.settings_frame_rate_note), ui.matchFrameRate, actions::setMatchFrameRate)
        }
    } }

    // -- languages and subtitles
    Fold("watching.langs", stringResource(R.string.settings_langs_kicker), stringResource(R.string.fold_sum_langs)) { Card {
        Kicker(stringResource(R.string.settings_langs_kicker))
        Gap(8)
        val pcAudio = ui.pcPrefs?.audioLangs?.joinToString(",").orEmpty()
        val pcSubs = ui.pcPrefs?.subLangs?.joinToString(",").orEmpty()
        LangChips(stringResource(R.string.settings_audio), ui.audio, pcAudio.ifEmpty { "jpn,ger,eng" }, actions::setAudio)
        Gap(10)
        LangChips(stringResource(R.string.settings_subs), ui.subs, pcSubs.ifEmpty { "ger,eng" }, actions::setSubs)
        Gap(6)
        Text(
            if (ui.pcPrefs != null) stringResource(R.string.settings_langs_pc) else stringResource(R.string.settings_langs_default),
            style = MaterialTheme.typography.bodySmall,
            color = AniColors.muted,
        )
        Gap(12)
        Text(stringResource(R.string.settings_subs_mode), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
        Gap(4)
        ChoiceChips(
            listOf(
                "" to stringResource(if (ui.pcPrefs != null) R.string.settings_mode_like_pc else R.string.settings_mode_usual),
                "auto" to stringResource(R.string.settings_mode_auto),
                "on" to stringResource(R.string.settings_mode_on),
                "off" to stringResource(R.string.settings_mode_off),
            ),
            ui.mode,
            actions::setMode,
        )
        Gap(4)
        Text(stringResource(R.string.settings_mode_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        Gap(12)
        Text(stringResource(R.string.dualsubs_title), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
        Text(stringResource(R.string.dualsubs_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        Gap(4)
        val here = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
        ChoiceChips(
            listOf("" to stringResource(R.string.dualsubs_off)) + io.github.patschgoo.anibox.player.SecondSubs.CHOICES.map {
                it to java.util.Locale(it).getDisplayLanguage(here).replaceFirstChar { c -> c.uppercase() }
            },
            ui.secondSubLang, actions::setSecondSubLang,
        )
        Gap(10)
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing(8.dp, inset = true).clickable { SettingsNav.open(SettingsGroup.WATCHING, SUB_SUBLOOK) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.sublook_title), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
                Text(stringResource(R.string.settings_sublook_sum), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = AniColors.muted)
        }
    } }

    // -- skipping: openings, endings, AniSkip, recaps and previews, filler and recap episodes (one block)
    Fold("watching.skipping", stringResource(R.string.settings_skipping_kicker), stringResource(R.string.fold_sum_skipping)) { Card {
        Kicker(stringResource(R.string.settings_skipping_kicker))
        Gap(8)
        SwitchRow(stringResource(R.string.settings_skip_openings), stringResource(R.string.settings_skip_note), ui.skipOpenings, actions::setSkipOpenings)
        SwitchRow(stringResource(R.string.settings_skip_endings), "", ui.skipEndings, actions::setSkipEndings)
        SwitchRow(stringResource(R.string.skipfind_switch), stringResource(R.string.skipfind_note), ui.findSkips, actions::setFindSkips)
        if (ui.findSkips) QuietButton(stringResource(R.string.skipfind_again)) { actions.findSkipsAgain() }
        SwitchRow(stringResource(R.string.ideas_aniskip), stringResource(R.string.ideas_aniskip_note), ui.aniskip, actions::setAniskip)
        slots.player()
    } }

    // -- spoiler-free mode (its own row since 0.51.0)
    slots.spoiler()

    // -- smart downloads and new episode notices: phones only
    if (!tv) Fold("watching.downloads", stringResource(R.string.settings_downloads_kicker), stringResource(R.string.fold_sum_downloads)) {
        Card {
            Kicker(stringResource(R.string.settings_downloads_kicker))
            Gap(8)
            SwitchRow(stringResource(R.string.ideas_smart_downloads), stringResource(R.string.ideas_smart_downloads_note), ui.smartDownloads, actions::setSmartDownloads)
            if (ui.smartDownloads) {
                ChoiceChips(listOf(1, 2, 3, 5).map { it to pluralStringResource(R.plurals.ideas_ahead, it, it) }, ui.downloadsAhead, actions::setDownloadsAhead)
                Gap(8)
            }
            SwitchRow(stringResource(R.string.ideas_notices), stringResource(R.string.ideas_notices_note), ui.newEpisodeNotices, actions::setNewEpisodeNotices)
        }
    }
}

/** Tools and fixes → Something not working?: the debug info, sent or copied. */
@Composable
private fun DebugCard() {
    Card {
        val context = LocalContext.current
        var failed by remember { mutableStateOf<String?>(null) }
        Kicker(stringResource(R.string.settings_debug_kicker))
        Gap(6)
        Text(stringResource(R.string.settings_debug_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        Gap(10)
        PrimaryButton(stringResource(R.string.debug_send)) {
            failed = try {
                io.github.patschgoo.anibox.debug.DebugReport.send(context, "from Settings")
                null
            } catch (e: Exception) {
                "The debug info couldn't be made (${e.javaClass.simpleName})."
            }
        }
        Gap(8)
        // 0.36.3: the same report as text, to paste anywhere
        val copiedText = stringResource(R.string.debug_copied)
        val notCopied = stringResource(R.string.debug_not_copied)
        androidx.compose.material3.OutlinedButton(onClick = {
            failed = try {
                io.github.patschgoo.anibox.debug.DebugReport.copy(context, "from Settings")
                copiedText
            } catch (e: Exception) {
                String.format(notCopied, e.javaClass.simpleName)
            }
        }, modifier = Modifier.focusRing(20.dp)) { Text(stringResource(R.string.debug_copy)) }
        DebugOnPhone("from Settings, for a phone")
        // 0.77.0 (risk check R10): reports reach the Sync folder (and the linked devices) only when switched on
        val graph = context.graph
        var share by remember { mutableStateOf(graph.settings.shareReports) }
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        Gap(8)
        SwitchRow(stringResource(R.string.settings_share_reports), stringResource(R.string.settings_share_reports_note), share) { on ->
            share = on
            graph.settings.shareReports = on
            if (!on) scope.launch { graph.sync.removeOwnReports() }
        }
        failed?.let {
            Gap(6)
            Text(it, style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
        }
    }
}

/**
 * 0.60.1 (user on the Shield: "how do I send debug info? I can't find a way"): on a TV, "Get it on your phone" shows a
 * QR code; the phone opens the report on the home network and copies or saves it there. Nothing on a phone.
 */
@Composable
internal fun DebugOnPhone(why: String, title: String = "AniBox debug info", text: (() -> String)? = null) {
    SaveToDownloadsButton(why, title, text) // 0.73.0: on every phone and TV
    if (!LocalTv.current) return
    val context = LocalContext.current
    var error by remember { mutableStateOf<String?>(null) }
    var url by remember { mutableStateOf<String?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val noNetwork = stringResource(R.string.debug_phone_no_network)
    Gap(8)
    QuietButton(stringResource(R.string.debug_phone)) {
        scope.launch {
            try {
                url = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    if (text != null) io.github.patschgoo.anibox.debug.DebugReport.offerOnPhone(context, title, text())
                    else io.github.patschgoo.anibox.debug.DebugReport.onPhone(context, why)
                }
                error = null
            } catch (e: Exception) {
                error = noNetwork
            }
        }
    }
    url?.let { u ->
        Gap(10)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.background(Color.White).padding(10.dp)) { QrImage(u, Modifier.size(180.dp)) }
            HGap(16)
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.debug_phone_note), style = MaterialTheme.typography.bodyMedium, color = AniColors.soft)
                Gap(6)
                Text(u, style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                Gap(8)
                QuietButton(stringResource(R.string.debug_phone_done)) {
                    io.github.patschgoo.anibox.debug.DebugReport.stopOnPhone()
                    url = null
                }
            }
        }
    }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { io.github.patschgoo.anibox.debug.DebugReport.stopOnPhone() } }
    error?.let {
        Gap(6)
        Text(it, style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
    }
}

/** 0.73.0: writes the same report into Download/AniBox/ (user: "download into download folder for quick find"). */
@Composable
private fun SaveToDownloadsButton(why: String, title: String, text: (() -> String)?) {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var said by remember { mutableStateOf<String?>(null) }
    val savedTo = stringResource(R.string.dl_saved)
    val notSaved = stringResource(R.string.dl_failed)
    Gap(8)
    QuietButton(stringResource(R.string.dl_save)) {
        scope.launch {
            said = try {
                val where = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val bytes = if (text != null) text().toByteArray()
                    else io.github.patschgoo.anibox.debug.DebugReport.write(context, why.replace("for a phone", "saved to Downloads")).readBytes()
                    io.github.patschgoo.anibox.debug.SaveToDownloads.save(
                        context, io.github.patschgoo.anibox.debug.SaveToDownloads.fileName(title, java.util.Date()), bytes,
                    )
                }
                String.format(savedTo, where)
            } catch (e: Exception) {
                io.github.patschgoo.anibox.debug.DebugLog.w("debug", "Not saved to Downloads", e)
                String.format(notSaved, e.message ?: e.javaClass.simpleName)
            }
        }
    }
    said?.let {
        Gap(6)
        Text(it, style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
    }
}

/** Watching → Subtitle look: a line of subtitles over a dark picture, drawn the way the choices below set it. */
@Composable
private fun SubLookPreview(look: io.github.patschgoo.anibox.player.SubLook) {
    val shape = RoundedCornerShape(12.dp)
    val scale = look.size.toFloatOrNull() ?: 1f
    val colour = look.colour.takeIf { it.length == 6 }?.toLongOrNull(16)?.let { Color(0xFF000000 or it) } ?: Color.White
    val family = when (look.font) {
        "serif" -> FontFamily.Serif
        "mono" -> FontFamily.Monospace
        "casual" -> FontFamily.Cursive
        else -> FontFamily.SansSerif
    }
    val (align, lift) = when (look.pos) {
        "raised" -> Alignment.BottomCenter to 26.dp
        "higher" -> Alignment.BottomCenter to 48.dp
        "top" -> Alignment.TopCenter to 12.dp
        else -> Alignment.BottomCenter to 12.dp
    }
    Box(
        Modifier.fillMaxWidth().height(150.dp).clip(shape)
            .background(Brush.verticalGradient(listOf(Color(0xFF2B3A4F), Color(0xFF14202E), Color(0xFF0B1119))))
            .border(1.dp, AniColors.line, shape),
    ) {
        val pad = if (align == Alignment.TopCenter) Modifier.padding(top = lift) else Modifier.padding(bottom = lift)
        val back = look.back
        Text(
            stringResource(R.string.settings_sublook_preview),
            modifier = Modifier.align(align).then(pad).padding(horizontal = 12.dp)
                .then(if (back == "box") Modifier.background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 6.dp, vertical = 2.dp) else Modifier),
            style = TextStyle(
                color = colour,
                fontSize = (16 * scale).sp,
                fontFamily = family,
                textAlign = TextAlign.Center,
                shadow = if (back == "none" || back == "box") null else Shadow(Color.Black, blurRadius = 6f),
            ),
        )
    }
}

/** The licences shown under About (texts in assets/licenses/). */
val LICENCES = listOf(
    "Components and their licences" to "NOTICES.txt",
    "Sora font: SIL Open Font License 1.1" to "OFL-Sora.txt",
    "Inter font: SIL Open Font License 1.1" to "OFL-Inter.txt",
)

/** The languages the chips offer: the code AniBox keeps (like the PC) and the tag Android names it by. */
private val LANGS = listOf(
    "jpn" to "ja", "ger" to "de", "eng" to "en", "fre" to "fr", "spa" to "es", "ita" to "it", "por" to "pt",
    "rus" to "ru", "pol" to "pl", "dut" to "nl", "tur" to "tr", "kor" to "ko", "chi" to "zh", "ara" to "ar",
)
private val SAME = mapOf("deu" to "ger", "de" to "ger", "ja" to "jpn", "en" to "eng", "fra" to "fre", "fr" to "fre", "nld" to "dut", "zho" to "chi")

fun langCodes(text: String): List<String> =
    text.split(',', ' ', ';').map { it.trim().lowercase() }.filter { it.isNotEmpty() }.map { SAME[it] ?: it }.distinct()

/** "Japanese" for "jpn", in the phone's language; an unknown code stays as typed. */
fun langWord(code: String): String {
    val tag = LANGS.firstOrNull { it.first == code }?.second ?: return code
    val name = java.util.Locale.forLanguageTag(tag).getDisplayLanguage(java.util.Locale.getDefault())
    return name.replaceFirstChar { it.titlecase() }
}

/**
 * Languages as ordered chips ("1 · Japanese"): a tap takes one off, "+ Add" offers the rest by name.
 * With none picked the row shows what's used instead (the PC's choice), greyed.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun LangChips(title: String, value: String, fallback: String, onDone: (String) -> Unit) {
    val picked = langCodes(value)
    val shown = picked.ifEmpty { langCodes(fallback) }
    var adding by remember { mutableStateOf(false) }
    Text(title, style = MaterialTheme.typography.titleSmall, color = AniColors.text)
    Gap(4)
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        shown.forEachIndexed { i, code ->
            val label = "${i + 1} · ${langWord(code)}"
            val remove = stringResource(R.string.settings_lang_remove, langWord(code))
            FilterChip(
                selected = picked.isNotEmpty(),
                onClick = { if (picked.isNotEmpty()) onDone((picked - code).joinToString(",")) else adding = true },
                modifier = Modifier.focusRing(8.dp).semantics { contentDescription = if (picked.isNotEmpty()) remove else label },
                label = { Text(if (picked.isNotEmpty()) "$label  ✕" else label, maxLines = 1) },
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = AniColors.s2,
                    labelColor = AniColors.muted,
                    selectedContainerColor = AniColors.acc.copy(alpha = 0.16f),
                    selectedLabelColor = AniColors.acc,
                ),
            )
        }
        Box {
            FilterChip(
                selected = false,
                onClick = { adding = true },
                modifier = Modifier.focusRing(8.dp),
                label = { Text(stringResource(R.string.settings_lang_add), maxLines = 1) },
                colors = FilterChipDefaults.filterChipColors(containerColor = AniColors.s2, labelColor = AniColors.soft),
            )
            DropdownMenu(expanded = adding, onDismissRequest = { adding = false }) {
                for ((code, _) in LANGS) {
                    if (code in picked) continue
                    DropdownMenuItem(text = { Text(langWord(code)) }, onClick = { adding = false; onDone((picked + code).joinToString(",")) })
                }
            }
        }
    }
}

@Composable
internal fun SwitchRow(title: String, note: String, on: Boolean, onChange: (Boolean) -> Unit) {
    // 0.51.0: the one on/off row of the app (Your lists' own switch row is gone)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing(8.dp, inset = true).clickable { onChange(!on) }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = AniColors.text)
            if (note.isNotEmpty()) LongNote(note)
        }
        HGap(12)
        Switch(
            checked = on,
            onCheckedChange = null, // the whole row switches (one stop for the remote)
            colors = SwitchDefaults.colors(checkedTrackColor = AniColors.acc, checkedThumbColor = AniColors.on),
        )
    }
}

@Composable
internal fun <T> ChoiceChips(options: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit) {
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((value, label) in options) {
            FilterChip(
                selected = value == selected,
                onClick = { onPick(value) },
                modifier = Modifier.focusRing(8.dp),
                label = { Text(label, maxLines = 1) },
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = AniColors.s2,
                    labelColor = AniColors.soft,
                    selectedContainerColor = AniColors.acc.copy(alpha = 0.16f),
                    selectedLabelColor = AniColors.acc,
                ),
            )
        }
    }
}

@Composable
internal fun AddressDialog(
    host: String,
    current: String,
    currentTs: String,
    onSave: (String, String) -> String?,
    onForget: () -> Unit,
    onDismiss: () -> Unit,
) {
    // 0.36.1: the device is listed under an address of its own, so it starts in the field it most likely belongs to
    // (the user changes that with the chips below, or picks "Neither").
    val offered = AddressRole.offered(host)
    val start = if (offered && current.isEmpty() && currentTs.isEmpty()) AddressRole.apply(AddressRole.guess(host), host, "", "") else current to currentTs
    var text by rememberSaveable(host) { mutableStateOf(start.first) }
    var ts by rememberSaveable(host) { mutableStateOf(start.second) }
    var error by rememberSaveable(host) { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_address_title, host)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (offered) {
                    Text(stringResource(R.string.settings_address_is, host.trim()), style = MaterialTheme.typography.bodyMedium, color = AniColors.soft)
                    Gap(6)
                    ChoiceChips(
                        listOf(
                            AddressRole.HOME to stringResource(R.string.settings_address_role_home),
                            AddressRole.TAILSCALE to stringResource(R.string.settings_address_role_ts),
                            AddressRole.NEITHER to stringResource(R.string.settings_address_role_neither),
                        ),
                        AddressRole.of(host, text, ts),
                    ) { role -> AddressRole.apply(role, host, text, ts).let { (a, b) -> text = a; ts = b } }
                    Gap(10)
                } else {
                    Text(stringResource(R.string.settings_address_dialog), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                    Gap(10)
                }
                Field(text, { text = it }, stringResource(R.string.settings_address_home), stringResource(R.string.setup_address_hint), number = true)
                Gap(10)
                Field(ts, { ts = it }, stringResource(R.string.settings_address_tailscale), stringResource(R.string.settings_address_tailscale_hint), last = true, number = true)
                Gap(8)
                Text(stringResource(R.string.settings_address_both), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                error?.let { ErrorBox(it) }
            }
        },
        confirmButton = { TextButton(modifier = Modifier.focusRing(20.dp), onClick = { error = onSave(text, ts) }) { Text(stringResource(R.string.common_save)) } },
        dismissButton = {
            Row {
                if (current.isNotEmpty() || currentTs.isNotEmpty()) TextButton(modifier = Modifier.focusRing(20.dp), onClick = onForget) { Text(stringResource(R.string.settings_address_forget)) }
                TextButton(modifier = Modifier.focusRing(20.dp), onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
            }
        },
        containerColor = AniColors.s1,
    )
}

@Composable
private fun LicenceDialog(file: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val text = remember(file) {
        try {
            context.assets.open("licenses/$file").use { String(it.readBytes(), Charsets.UTF_8) }
        } catch (_: Exception) {
            ""
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(modifier = Modifier.focusRing(20.dp), onClick = onDismiss) { Text(stringResource(R.string.common_close)) } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(text, style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
            }
        },
        containerColor = AniColors.s1,
    )
}

/** Settings → Player → Subtitle look (0.27.0): the same choices as the PC's Settings → Sound and subtitles for TVs. */
@Composable
private fun SubLookChoices(look: io.github.patschgoo.anibox.player.SubLook, onChange: (io.github.patschgoo.anibox.player.SubLook) -> Unit) {
    val own = stringResource(R.string.sublook_own)
    Text(stringResource(R.string.sublook_title), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
    Text(stringResource(R.string.sublook_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
    Gap(6)
    Text(stringResource(R.string.sublook_size), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
    ChoiceChips(
        listOf("" to own, "0.75" to stringResource(R.string.sublook_small), "1.0" to stringResource(R.string.sublook_normal),
            "1.35" to stringResource(R.string.sublook_large), "1.75" to stringResource(R.string.sublook_huge)),
        look.size,
    ) { onChange(look.copy(size = it)) }
    Gap(4)
    Text(stringResource(R.string.sublook_pos), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
    ChoiceChips(
        listOf("" to own, "bottom" to stringResource(R.string.sublook_bottom), "raised" to stringResource(R.string.sublook_raised),
            "higher" to stringResource(R.string.sublook_higher), "top" to stringResource(R.string.sublook_top)),
        look.pos,
    ) { onChange(look.copy(pos = it)) }
    Gap(4)
    Text(stringResource(R.string.sublook_font), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
    ChoiceChips(
        listOf("" to own, "sans" to stringResource(R.string.sublook_sans), "serif" to stringResource(R.string.sublook_serif),
            "mono" to stringResource(R.string.sublook_mono), "casual" to stringResource(R.string.sublook_casual)),
        look.font,
    ) { onChange(look.copy(font = it)) }
    Gap(4)
    Text(stringResource(R.string.sublook_colour), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
    ChoiceChips(
        listOf("" to own, "FFFFFF" to stringResource(R.string.sublook_white), "FFEB3B" to stringResource(R.string.sublook_yellow),
            "4DD0E1" to stringResource(R.string.sublook_cyan), "8BC34A" to stringResource(R.string.sublook_green)),
        look.colour,
    ) { onChange(look.copy(colour = it)) }
    Gap(4)
    Text(stringResource(R.string.sublook_back), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
    ChoiceChips(
        listOf("" to own, "none" to stringResource(R.string.sublook_nothing), "shadow" to stringResource(R.string.sublook_shadow),
            "box" to stringResource(R.string.sublook_box)),
        look.back,
    ) { onChange(look.copy(back = it)) }
}
