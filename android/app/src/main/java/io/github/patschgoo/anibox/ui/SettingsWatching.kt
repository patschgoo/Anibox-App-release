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

// 0.87.0 (V6 audit CODE-004): moved out of SettingsScreen.kt unchanged.

@Composable
internal fun WatchingPage(ui: SettingsUi, actions: SettingsActions, slots: SettingsSlots, tv: Boolean) {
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
