package io.github.patschgoo.anibox.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.data.AppUpdate
import io.github.patschgoo.anibox.data.HomeCandidate
import io.github.patschgoo.anibox.data.HomeState
import io.github.patschgoo.anibox.data.UpdateState
import io.github.patschgoo.anibox.home.LibraryPick
import java.text.DateFormat
import java.util.Date

/** What the "This Shield keeps the library" card shows. */
data class HomeUi(
    val available: Boolean,
    val on: Boolean,
    val state: HomeState,
    val lastRun: Long,
    val lastResult: String,
    val picks: List<LibraryPick>,
    /** The sync folder is on this device's drives (else this device can't keep the library). */
    val folderHere: Boolean,
    /** 0.36.0: a backup copy of the Sync folder on this device's drive (when it's elsewhere), and the copies known. */
    val backup: Boolean = true,
    val copies: List<String> = emptyList(),
    /** 0.68.0: "Shared with" per library (name -> here/devices/friends). */
    val levels: Map<String, String> = emptyMap(),
)

interface HomeActions {
    fun setOn(on: Boolean)
    fun scanNow()
    suspend fun candidates(): List<HomeCandidate>
    fun savePicks(picks: List<LibraryPick>)
    fun setBackup(on: Boolean) {}
    /** 0.52.1: browse this device's drives folder by folder ("" = the drives), for a library anywhere on them. */
    suspend fun browse(path: String): FolderListing = FolderListing(emptyList(), here = false, root = true)
    /** The folder a browsed path stands for, or null. */
    fun folderAt(path: String): java.io.File? = null
    /** 0.68.0: "Shared with" for one library. */
    fun setLevel(name: String, level: String) {}
}

/** Settings card: this device reads its own drives and keeps the library (the Shield as home base). */
@Composable
fun HomeBaseCard(ui: HomeUi, actions: HomeActions) {
    if (!ui.available) return
    var editing by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    Card {
        Kicker(stringResource(R.string.home_kicker))
        Gap(6)
        Row(
            // 0.52.0 (point 5): turned on with nothing ticked: the list opens (nothing is ticked or read by itself)
            Modifier.fillMaxWidth().focusRing(8.dp, inset = true).clickable(enabled = ui.folderHere) {
                actions.setOn(!ui.on)
                if (!ui.on && ui.picks.isEmpty()) editing = true
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.home_switch), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
                Text(stringResource(R.string.home_switch_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            }
            HGap(12)
            Switch(
                checked = ui.on, onCheckedChange = null, enabled = ui.folderHere,
                colors = SwitchDefaults.colors(checkedTrackColor = AniColors.acc, checkedThumbColor = AniColors.on),
            )
        }
        if (!ui.folderHere) {
            Gap(8)
            Text(stringResource(R.string.home_folder_elsewhere), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
            Gap(12)
            SwitchRow(stringResource(R.string.copies_backup), stringResource(R.string.copies_backup_note), ui.backup) { actions.setBackup(it) }
        }
        if (ui.copies.size > 1) {
            Gap(8)
            Text(stringResource(R.string.copies_known, ui.copies.joinToString(" · ")), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        }
        if (ui.on) {
            Gap(12)
            val s = ui.state
            when {
                s.running -> LoadLine(
                    if (s.total > 0 && s.percent == null) stringResource(R.string.home_phase_count, s.phase, s.done, s.total) else s.phase,
                    s.percent, s.left, s.about, s.step, s.steps,
                )
                s.error != null -> {
                    Text(s.error, style = MaterialTheme.typography.bodyMedium, color = AniColors.orange)
                    if (s.needsAccess) {
                        // 0.60.1: the page where Android gives AniBox the drives' files
                        val context = androidx.compose.ui.platform.LocalContext.current
                        Gap(8)
                        PrimaryButton(stringResource(R.string.home_allow_access)) { openFileAccess(context) }
                    }
                }
                ui.lastRun > 0 -> {
                    Text(
                        stringResource(R.string.home_last, DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(ui.lastRun))),
                        style = MaterialTheme.typography.titleSmall, color = AniColors.text,
                    )
                    if (ui.lastResult.isNotEmpty()) Text(ui.lastResult, style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                }
            }
            // 0.80.0 (user: "all libraries collapsed by default, so that I don't have to scroll each library down to
            // get to a scan button"): Scan now first, then one closed row per library
            Gap(12)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PrimaryButton(stringResource(R.string.home_scan), enabled = !s.running && ui.picks.isNotEmpty()) { actions.scanNow() }
                QuietButton(stringResource(R.string.home_libraries)) { editing = true }
            }
            if (saved) {
                Gap(6)
                Text(stringResource(R.string.home_saved), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
            }
            Gap(12)
            if (ui.picks.isEmpty()) Text(stringResource(R.string.home_no_picks), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
            else SharedWithRows(ui.picks.map { it.name }.distinct(), ui.levels, actions::setLevel)
            Gap(8)
            Text(stringResource(R.string.home_privacy), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        }
    }
    if (editing) LibrariesDialog(ui.picks, actions, onSaved = { saved = true }) { editing = false }
}

/**
 * Settings → Libraries: the folders on this device's drives, ticked = a library, with its kind and title language.
 * 0.52.0: nothing is ticked by itself; Save only saves ([onSaved]), Scan now reads them.
 */
@Composable
fun LibrariesDialog(current: List<LibraryPick>, actions: HomeActions, onSaved: () -> Unit = {}, onClose: () -> Unit) {
    var found by remember { mutableStateOf<List<HomeCandidate>?>(null) }
    val picks = remember { mutableStateListOf<LibraryPick>().apply { addAll(current) } }
    var browsing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { found = actions.candidates() }
    val tv = LocalTv.current
    Dialog(onDismissRequest = { if (browsing) browsing = false else { actions.savePicks(picks.toList()); onSaved(); onClose() } }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.fillMaxSize().background(AniColors.bg).verticalScroll(rememberScrollState()).padding(horizontal = if (tv) 48.dp else 16.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (browsing) {
                // 0.52.1 (user: on the Shield "I can't look around … go into folders"): any folder on the drives
                FolderBrowser(
                    stringResource(R.string.home_browse_title), stringResource(R.string.home_browse_note),
                    { p -> actions.browse(p).let { l -> l.copy(items = l.items.filterNot { it.name.equals("android", ignoreCase = true) }) } }, // 0.61.0: no "Android" folder
                    { p, _ ->
                        actions.folderAt(p)?.let { f -> if (picks.none { it.path == f.path }) picks += LibraryPick(f.path, f.name) }
                        browsing = false
                    },
                    stringResource(R.string.home_browse_add), busy = false, error = null,
                    pickMany = { p, names ->
                        // 0.61.0: every ticked folder becomes its own library
                        for (n in names) actions.folderAt("$p/$n")?.let { f -> if (picks.none { it.path == f.path }) picks += LibraryPick(f.path, f.name) }
                        browsing = false
                    },
                )
                Gap(4)
                QuietButton(stringResource(R.string.home_browse_back)) { browsing = false }
                return@Column
            }
            Text(stringResource(R.string.home_libraries_title), style = MaterialTheme.typography.headlineSmall, color = AniColors.text)
            Text(stringResource(R.string.home_libraries_note), style = MaterialTheme.typography.bodyMedium, color = AniColors.soft)
            val list = found?.let { l ->
                // folders picked by browsing (deeper than the drives' top folders) show here too, ticked
                l + picks.filter { p -> l.none { it.path == p.path } }.map { HomeCandidate(it.path, it.name, it.path.substringBeforeLast('/').substringAfterLast('/')) }
            }
            if (list == null) {
                CircularProgressIndicator(Modifier.size(22.dp), color = AniColors.acc, strokeWidth = 2.dp)
            } else if (list.isEmpty()) {
                Text(stringResource(R.string.home_libraries_none), style = MaterialTheme.typography.bodyMedium, color = AniColors.orange)
            }
            list?.forEachIndexed { i, c ->
                val pick = picks.firstOrNull { it.path == c.path }
                val shape = RoundedCornerShape(12.dp)
                Column(
                    Modifier.fillMaxWidth().clip(shape).background(if (pick != null) AniColors.s2 else AniColors.s1).border(1.dp, AniColors.line, shape).padding(12.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 44.dp).focusRing(8.dp, inset = true).then(if (i == 0) Modifier.firstFocus(tv) else Modifier)
                            .clickable { if (pick != null) picks.remove(pick) else picks += LibraryPick(c.path, c.name) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = pick != null, onCheckedChange = null, colors = CheckboxDefaults.colors(checkedColor = AniColors.acc, checkmarkColor = AniColors.on))
                        HGap(8)
                        Column(Modifier.weight(1f)) {
                            Text(c.name, style = MaterialTheme.typography.titleSmall, color = AniColors.text)
                            Text(stringResource(R.string.home_on_drive, c.drive), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                        }
                    }
                    if (pick != null) {
                        Gap(6)
                        Text(stringResource(R.string.home_kind), style = MaterialTheme.typography.labelMedium, color = AniColors.muted)
                        Chips(
                            listOf(
                                "auto" to stringResource(R.string.home_kind_auto), "anime" to stringResource(R.string.home_kind_anime),
                                "series" to stringResource(R.string.home_kind_series), "movies" to stringResource(R.string.home_kind_movies),
                                "documentary" to stringResource(R.string.home_kind_documentary), "homevideo" to stringResource(R.string.home_kind_homevideo),
                            ),
                            pick.kind,
                        ) { k -> picks[picks.indexOf(pick)] = pick.copy(kind = k) }
                        Gap(4)
                        Text(stringResource(R.string.home_titles), style = MaterialTheme.typography.labelMedium, color = AniColors.muted)
                        Chips(
                            listOf(
                                "original" to stringResource(R.string.home_lang_original), "english" to stringResource(R.string.home_lang_english),
                                "german" to stringResource(R.string.home_lang_german),
                            ),
                            pick.lang,
                        ) { l -> picks[picks.indexOf(pick)] = pick.copy(lang = l) }
                        Gap(4)
                        Text(stringResource(R.string.home_shows), style = MaterialTheme.typography.labelMedium, color = AniColors.muted)
                        Chips(
                            listOf("folders" to stringResource(R.string.home_shows_folders), "all" to stringResource(R.string.home_shows_all)),
                            pick.shows,
                        ) { m -> picks[picks.indexOf(pick)] = pick.copy(shows = m) }
                        Text(
                            stringResource(if (pick.shows == "all") R.string.home_shows_all_note else R.string.home_shows_folders_note),
                            style = MaterialTheme.typography.bodySmall, color = AniColors.muted,
                        )
                    }
                }
            }
            QuietButton(stringResource(R.string.home_browse_open)) { browsing = true }
            Gap(4)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PrimaryButton(stringResource(R.string.home_libraries_save)) { actions.savePicks(picks.toList()); onSaved(); onClose() }
                QuietButton(stringResource(R.string.common_cancel)) { onClose() }
            }
        }
    }
}

@Composable
private fun Chips(options: List<Pair<String, String>>, selected: String, onPick: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((value, label) in options) {
            FilterChip(
                selected = value == selected,
                onClick = { onPick(value) },
                modifier = Modifier.focusRing(8.dp),
                label = { Text(label, maxLines = 1) },
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = AniColors.s1, labelColor = AniColors.soft,
                    selectedContainerColor = AniColors.acc.copy(alpha = 0.16f), selectedLabelColor = AniColors.acc,
                ),
            )
        }
    }
}

@Composable
fun QrImage(text: String, modifier: Modifier) {
    val matrix = remember(text) {
        QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 0))
    }
    Canvas(modifier) {
        val n = matrix.width
        val cell = size.minDimension / n
        for (y in 0 until n) for (x in 0 until n) {
            if (matrix.get(x, y)) drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
        }
    }
}

interface UpdateActions {
    fun check()
    fun install()
    /** 0.83.0: Install updates by themselves. */
    fun setAuto(on: Boolean) {}
    /** Decision 1 A: Resume updates while the device test pauses them. */
    fun resume() {}
    /** 0.88.0: look again whether Android lets AniBox install updates; [allow] opens Android's page for it. */
    fun look() {}
    fun allow() {}
}

/** Settings → About: is there a newer version? (Download and Android's installer from here.) */
@Composable
fun UpdateLine(state: UpdateState, actions: UpdateActions) {
    Gap(8)
    // decision 1 A (audit PROD-002): the Device test (10 steps) runs here, so updates wait (the switch keeps your choice)
    if (state.paused) {
        Text(stringResource(R.string.update_test_paused, io.github.patschgoo.anibox.BuildConfig.VERSION_NAME),
            style = MaterialTheme.typography.titleSmall, color = AniColors.orange)
        Text(stringResource(R.string.update_test_paused_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        Gap(4)
        QuietButton(stringResource(R.string.update_test_resume)) { actions.resume() }
        Gap(8)
    }
    // 0.79.0: one button that changes its words, so the remote's focus stays on it while AniBox looks, downloads
    // and offers the install (it used to vanish and the focus jumped to Home)
    if (state.newer.isNotEmpty()) {
        Text(stringResource(R.string.update_ready, state.newer), style = MaterialTheme.typography.titleSmall, color = AniColors.green)
        Gap(6)
    }
    val label = when {
        state.downloading -> stringResource(R.string.update_downloading, state.percent)
        state.newer.isNotEmpty() -> stringResource(R.string.update_install)
        state.checking -> stringResource(R.string.update_checking)
        else -> stringResource(R.string.update_check)
    }
    val busy = state.downloading || (state.checking && state.newer.isEmpty())
    QuietButton(label, enabled = !busy) {
        when {
            busy -> Unit
            state.newer.isNotEmpty() -> actions.install()
            else -> actions.check()
        }
    }
    when (state.error) {
        AppUpdate.ERR_CHECK -> Text(stringResource(R.string.update_err_check), style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
        AppUpdate.ERR_DOWNLOAD -> Text(stringResource(R.string.update_err_download), style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
        AppUpdate.ERR_ALLOW -> Text(stringResource(R.string.update_err_allow), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
        AppUpdate.ERR_CHECKSUM -> Text(stringResource(R.string.update_err_checksum), style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
        AppUpdate.ERR_UNCHECKED -> Text(stringResource(R.string.update_err_unchecked), style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
        AppUpdate.ERR_KEY -> Text(stringResource(R.string.update_err_key), style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
        AppUpdate.ERR_INSTALL -> Text(stringResource(R.string.update_err_install, state.detail), style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
    }
    if (state.autoDone.isNotEmpty()) {
        Gap(4)
        Text(stringResource(R.string.update_auto_done, state.autoDone), style = MaterialTheme.typography.bodySmall, color = AniColors.green)
    }
    // 0.83.0: updates by themselves (Android 12+ without a question; older Android, the Shield, asks once per update)
    Gap(8)
    SwitchRow(
        stringResource(R.string.update_auto),
        stringResource(if (io.github.patschgoo.anibox.data.SelfInstall.silentPossible()) R.string.update_auto_note else R.string.update_auto_note_old),
        state.auto, actions::setAuto,
    )
    // 0.88.0: without Android's "Install unknown apps" the update only waits, so it's said right here. Looked at each
    // time the page comes back on screen: right after allowing it, the line is gone.
    androidx.lifecycle.compose.LifecycleResumeEffect(actions) {
        actions.look()
        onPauseOrDispose { }
    }
    if (state.auto && !state.mayInstall) {
        Text(stringResource(R.string.update_auto_blocked), style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
        Gap(6)
        QuietButton(stringResource(R.string.update_auto_allow)) { actions.allow() }
    }
}

/**
 * 0.68.0 (user: "Share my files should be the libraries I actually want to share"): one "Shared with" choice per
 * library of this device. It decides the other devices' lists and whether this device gives the files out.
 */
@Composable
fun SharedWithRows(names: List<String>, levels: Map<String, String>, onPick: (String, String) -> Unit) {
    val options = listOf(
        io.github.patschgoo.anibox.sync.SharedWith.HERE to stringResource(R.string.sw_here),
        io.github.patschgoo.anibox.sync.SharedWith.DEVICES to stringResource(R.string.sw_devices),
        io.github.patschgoo.anibox.sync.SharedWith.FRIENDS to stringResource(R.string.sw_friends),
    )
    // 0.80.0: one closed row per library ("Anime2 · My devices"); a tap or OK opens its choices. The row stays in
    // place, so the remote's focus stays on it when it opens or closes.
    var open by remember { mutableStateOf(listOf<String>()) }
    Text(stringResource(R.string.sw_title), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
    for (name in names) {
        val level = io.github.patschgoo.anibox.sync.SharedWith.level(levels, name)
        val shown = name in open
        Gap(6)
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing(8.dp, inset = true)
                .clickable { open = if (shown) open - name else open + name }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.bodyMedium, color = AniColors.text, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Text(options.firstOrNull { it.first == level }?.second.orEmpty(), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            }
            androidx.compose.material3.Icon(
                if (shown) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                contentDescription = null, tint = AniColors.muted,
            )
        }
        if (shown) {
            Text(stringResource(R.string.sw_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            Gap(4)
            Chips(options, level) { onPick(name, it) }
        }
    }
}
