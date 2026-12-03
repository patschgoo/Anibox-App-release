package io.github.patschgoo.anibox.ui

import io.github.patschgoo.anibox.net.AddressRole
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
    val matchFrameRate: Boolean = false,
    val onlinePictures: Boolean = true,
    val skipOpenings: Boolean = false,
    val skipEndings: Boolean = false,
    val version: String,
    /** Who's watching: the PC's profiles (shown only when there's more than one). */
    val profiles: List<io.github.patschgoo.anibox.sync.ProfileInfo> = emptyList(),
    val profile: String = "main",
    val askWho: Boolean = true,
    val smartDownloads: Boolean = false,
    val downloadsAhead: Int = 2,
    val newEpisodeNotices: Boolean = true,
    val aniskip: Boolean = false,
    val upscale: String = "off",
    val subLook: io.github.patschgoo.anibox.player.SubLook = io.github.patschgoo.anibox.player.SubLook(),
    val secondSubLang: String = "",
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
    fun setMatchFrameRate(on: Boolean)
    fun setOnlinePictures(on: Boolean) {}
    fun setSkipOpenings(on: Boolean) {}
    fun setSkipEndings(on: Boolean) {}
    fun setProfile(id: String) {}
    fun setAskWho(on: Boolean) {}
    fun setSmartDownloads(on: Boolean) {}
    fun setDownloadsAhead(n: Int) {}
    fun setNewEpisodeNotices(on: Boolean) {}
    fun setAniskip(on: Boolean) {}
    fun setUpscale(mode: String) {}
    fun setSubLook(look: io.github.patschgoo.anibox.player.SubLook) {}
    fun setSecondSubLang(code: String) {}
}

@Composable
fun SettingsScreen(
    ui: SettingsUi,
    actions: SettingsActions,
    /** "This device keeps the library" (only on a device with drives, the Shield). */
    homeBase: @Composable () -> Unit = {},
    /** The update line in About. */
    update: @Composable () -> Unit = {},
    /** Locks per library (the decisions the PC takes over). */
    locks: @Composable () -> Unit = {},
    /** MyAnimeList, AniList and Plex signed in on this device. */
    lists: @Composable () -> Unit = {},
    infoFiles: @Composable () -> Unit = {},
    /** At the top: your profile (0.30.0); below the profiles: the look and History (0.30.0). */
    top: @Composable () -> Unit = {},
    look: @Composable () -> Unit = {},
    /** "Phones, PCs and TVs": the link screen with the QR code and code (0.33.0). */
    link: @Composable () -> Unit = {},
    /** Share my files on this device (0.36.0): ShareUi.kt. */
    share: @Composable () -> Unit = {},
    /** More rows in the Player card, after AniSkip (filler/recap episodes, recaps and previews: FillersUi.kt). */
    player: @Composable () -> Unit = {},
) {
    var editHost by rememberSaveable { mutableStateOf<String?>(null) }
    var licence by rememberSaveable { mutableStateOf<String?>(null) }
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.tab_settings), style = MaterialTheme.typography.headlineMedium, color = AniColors.text, modifier = Modifier.weight(1f))
            HelpButton("settings")
        }

        top()

        // -- the sync folder
        Card {
            Kicker(stringResource(R.string.settings_folder_kicker))
            Gap(6)
            Text(ui.target?.display ?: stringResource(R.string.settings_no_folder), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
            if (ui.pc.isNotEmpty()) Text(stringResource(R.string.setup_from_pc, ui.pc), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            Gap(8)
            Row(verticalAlignment = Alignment.CenterVertically) { StatusPill(ui.status) }
            if (ui.status is SyncStatus.Failed) {
                Gap(6)
                Text(ui.status.message, style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
            }
            Gap(12)
            // One loud button; the two rare ones wait behind the dots.
            var more by remember { mutableStateOf(false) }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                PrimaryButton(stringResource(R.string.common_sync_now), enabled = ui.status != SyncStatus.Running && ui.target != null) { actions.syncNow() }
                Box {
                    SquareButton(Icons.Filled.MoreVert, stringResource(R.string.common_more)) { more = true }
                    DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.settings_change_folder)) }, onClick = { more = false; actions.changeFolder() })
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(stringResource(R.string.settings_sign_in_again))
                                    Text(stringResource(R.string.settings_sign_in_short), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                                }
                            },
                            onClick = { more = false; actions.signInAgain() },
                        )
                    }
                }
            }
        }

        link()

        share()

        homeBase()

        // -- addresses
        Card {
            Kicker(stringResource(R.string.settings_addresses_kicker))
            Gap(6)
            Text(stringResource(R.string.settings_addresses_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            val hosts = (ui.hosts + ui.addresses.map { it.host }).distinctBy { it.lowercase() }
            for (h in hosts) {
                val saved = ui.addresses.firstOrNull { it.host.equals(h, ignoreCase = true) }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing(8.dp, inset = true).clickable { editHost = h }.padding(vertical = 6.dp),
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
                    TextButton(modifier = Modifier.focusRing(20.dp), onClick = { editHost = h }) { Text(stringResource(R.string.common_edit)) }
                }
            }
        }

        // -- who's watching (the PC's profiles)
        if (ui.profiles.size > 1) {
            Card {
                Kicker(stringResource(R.string.settings_profile_kicker))
                Gap(8)
                ChoiceChips(ui.profiles.map { it.id to (it.label + if (it.hasPin) " 🔒" else "") }, ui.profile, actions::setProfile)
                Gap(4)
                Text(stringResource(R.string.settings_profile_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                Gap(8)
                SwitchRow(stringResource(R.string.settings_who_start), stringResource(R.string.settings_who_start_note), ui.askWho, actions::setAskWho)
            }
        }

        look()

        if (!AniLook.simple) locks()

        lists()

        if (!AniLook.simple) infoFiles()

        // -- playback
        Card {
            Kicker(stringResource(R.string.settings_playback_kicker))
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
            SwitchRow(stringResource(R.string.settings_autoplay), stringResource(R.string.settings_autoplay_note), ui.autoplay, actions::setAutoplay)
            SwitchRow(stringResource(R.string.settings_skip_openings), stringResource(R.string.settings_skip_note), ui.skipOpenings, actions::setSkipOpenings)
            SwitchRow(stringResource(R.string.settings_skip_endings), "", ui.skipEndings, actions::setSkipEndings)
            SwitchRow(stringResource(R.string.ideas_aniskip), stringResource(R.string.ideas_aniskip_note), ui.aniskip, actions::setAniskip)
            player()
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
            Gap(12)
            SubLookChoices(ui.subLook, actions::setSubLook)
            Gap(8)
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
            Gap(8)
            Text(stringResource(R.string.settings_resume), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
            Gap(4)
            ChoiceChips(listOf(0, 5, 10, 15, 30).map { it to stringResource(R.string.settings_seconds, it) }, ui.resumeBack, actions::setResumeBack)
            Gap(12)
            SwitchRow(stringResource(R.string.settings_hwdec), stringResource(R.string.settings_hwdec_note), ui.hwdec, actions::setHwdec)
            if (isTv(LocalContext.current) && Labs.on) {
                SwitchRow(stringResource(R.string.settings_frame_rate), stringResource(R.string.settings_frame_rate_note), ui.matchFrameRate, actions::setMatchFrameRate)
            }
            SwitchRow(stringResource(R.string.settings_online_pictures), stringResource(R.string.settings_online_pictures_note), ui.onlinePictures, actions::setOnlinePictures)
            SwitchRow(stringResource(R.string.ideas_smart_downloads), stringResource(R.string.ideas_smart_downloads_note), ui.smartDownloads, actions::setSmartDownloads)
            if (ui.smartDownloads) {
                ChoiceChips(listOf(1, 2, 3, 5).map { it to pluralStringResource(R.plurals.ideas_ahead, it, it) }, ui.downloadsAhead, actions::setDownloadsAhead)
                Gap(8)
            }
            SwitchRow(stringResource(R.string.ideas_notices), stringResource(R.string.ideas_notices_note), ui.newEpisodeNotices, actions::setNewEpisodeNotices)
        }

        // -- this phone
        Card {
            Kicker(stringResource(R.string.settings_phone_kicker))
            Gap(6)
            Text(stringResource(R.string.settings_journal, ui.journal), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
            Gap(4)
            Text(
                if (ui.pending == 0) stringResource(R.string.settings_pending_none) else pluralStringResource(R.plurals.settings_pending, ui.pending, ui.pending),
                style = MaterialTheme.typography.bodySmall,
                color = AniColors.muted,
            )
            Gap(4)
            Text(stringResource(R.string.settings_privacy), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        }

        SetupCheckCard()
        FirstTestCard()

        // -- debug info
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
            failed?.let {
                Gap(6)
                Text(it, style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
            }
        }

        CleanResetCard()

        // -- about
        Card {
            Kicker(stringResource(R.string.settings_about_kicker))
            Gap(6)
            Text(stringResource(R.string.settings_version, ui.version), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
            update()
            Gap(4)
            Text(stringResource(R.string.settings_gpl), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
            Gap(8)
            for ((name, file) in LICENCES) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 44.dp).focusRing(8.dp, inset = true).clickable { licence = file },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(name, style = MaterialTheme.typography.bodyMedium, color = AniColors.acc, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Gap(8)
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
    Row(Modifier.fillMaxWidth().focusRing(8.dp, inset = true).clickable { onChange(!on) }, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = AniColors.text)
            if (note.isNotEmpty()) Text(note, style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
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
