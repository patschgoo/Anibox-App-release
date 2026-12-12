package io.github.patschgoo.anibox.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.data.DownloadState
import io.github.patschgoo.anibox.library.Watching
import io.github.patschgoo.anibox.sync.Episode
import io.github.patschgoo.anibox.sync.LocalProgress
import io.github.patschgoo.anibox.sync.Show

/** The show page's extras from 0.30.0 (null on older callers): title language, collections, Watch again, Start again. */
class ShowMore(
    /** The title language picked for this show ("" = the library's); null = can't be changed (locked, no match). */
    val titlePick: String?,
    val onTitle: (String) -> Unit,
    /** Opens the collection dialog (null on a TV). */
    val onCollections: (() -> Unit)?,
    val onWatchAgain: (Episode) -> Unit,
    val onStartAgain: (Episode) -> Unit,
)

/**
 * A show: banner, poster, badges, Play / Play on TV / More (like the PC's show page since 1.29), the
 * place to resume, the description and the episodes with their pictures and titles.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShowScreen(
    show: Show,
    progress: Map<String, LocalProgress>,
    playable: (Episode) -> Boolean,
    onBack: () -> Unit,
    onPlay: (Episode, Boolean) -> Unit,
    onWatched: (List<String>, Boolean) -> Unit,
    /** "Play on TV": the TV list (a Chromecast by AniBox itself, or through CastApp); null hides the button. */
    onTv: ((Episode, Boolean) -> Unit)? = null,
    /** Episodes kept on this phone, and the actions for them (null on a TV: it reads the drives itself). */
    downloads: Map<String, DownloadState> = emptyMap(),
    onDownload: ((Episode) -> Unit)? = null,
    onRemoveDownload: ((String) -> Unit)? = null,
    /** The "Match and lock" box (sync/Decisions.kt). */
    decide: @Composable () -> Unit = {},
    /** The tracking box (your MyAnimeList/AniList entries for this show). */
    tracking: @Composable () -> Unit = {},
    /** Other seasons, OVAs and films that aren't on your drives. */
    missing: @Composable () -> Unit = {},
    extra: ShowMore? = null,
    /** Settings → Player: "Play" passes over filler / recap episodes. Plain values (not a lambda) so the
     *  remembered "Up next" below is worked out again as soon as either setting changes. */
    skipFillers: Boolean = false,
    skipRecaps: Boolean = false,
    /** 0.36.0: the device that holds an episode's file and whether it's off (null: one device, all there). */
    place: (Episode) -> io.github.patschgoo.anibox.net.EpisodePlace? = { null },
    /** 0.38.0: play one of the show's extras (an opening, a trailer …): nothing is saved as watched. */
    onExtra: ((Episode) -> Unit)? = null,
    /** 0.68.0 (idea B): where an episode plays from on this device, shown under "Up next". */
    playsFrom: (Episode) -> io.github.patschgoo.anibox.net.PlaysFrom.Way? = { null },
    /** 0.69.0 (idea A): a genre was tapped: the Mediathek with that genre (null: genres aren't buttons). */
    onGenre: ((String) -> Unit)? = null,
) {
    val next = remember(show, progress, skipFillers, skipRecaps) {
        Watching.nextUpSkipping(show, progress, playable) { e -> io.github.patschgoo.anibox.library.EpisodeSkip.passOver(e, skipFillers, skipRecaps) }
    }
    val watched = show.episodes.count { progress[it.key]?.watched == true }
    val pictures = remember(show) { show.episodes.any { it.image.isNotEmpty() } }
    var more by rememberSaveable(show.id) { mutableStateOf(false) }
    var cut by remember(show.id) { mutableStateOf(false) }
    val tv = LocalTv.current
    val episodesHeader: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.show_episodes), style = MaterialTheme.typography.titleLarge, color = AniColors.text, modifier = Modifier.weight(1f))
            Text(show.episodes.size.toString(), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        }
    }
    val info: @Composable () -> Unit = {
        ShowInfo(show, next, watched, progress, playable, tv, more, { more = it }, cut, { cut = it }, onPlay, onWatched, onTv, extra, playsFrom, onGenre)
    }
    if (tv) {
        // On a TV: the show on the left, its episodes on the right, so they're one press away (and start at Up next).
        val nextIndex = next?.index ?: 0
        val list = androidx.compose.foundation.lazy.rememberLazyListState(if (nextIndex < 4) 0 else nextIndex)
        Row(Modifier.fillMaxSize()) {
            Column(Modifier.weight(0.46f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
                ShowHead(show, watched, onBack)
                info()
                decide()
                tracking()
                missing()
                if (onExtra != null) ShowExtras(show, playable, onExtra)
            }
            LazyColumn(Modifier.weight(0.54f).fillMaxHeight(), state = list, contentPadding = PaddingValues(top = 20.dp, bottom = 32.dp, end = 12.dp)) {
                item { Box(Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) { episodesHeader() } }
                itemsIndexed(show.episodes, key = { _, e -> e.key }) { _, e ->
                    EpisodeRow(e, progress[e.key], playable(e), next?.episode?.key == e.key, pictures, onPlay, onWatched, downloads[e.key], onDownload, onRemoveDownload, extra, place(e))
                }
            }
        }
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
        item { ShowHead(show, watched, onBack) }
        item { info() }
        item { decide() }
        item { tracking() }
        item { missing() }
        if (onExtra != null && (show.extras.isNotEmpty() || show.onlineExtras.isNotEmpty())) item { ShowExtras(show, playable, onExtra) }
        item {
            Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp)) { episodesHeader() }
        }
        itemsIndexed(show.episodes, key = { _, e -> e.key }) { _, e ->
            EpisodeRow(e, progress[e.key], playable(e), next?.episode?.key == e.key, pictures, onPlay, onWatched, downloads[e.key], onDownload, onRemoveDownload, extra, place(e))
        }
    }
}

/** Progress, Play / Play on TV / More, Up next, description, genres and studio. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShowInfo(
    show: Show,
    next: Watching.NextUp?,
    watched: Int,
    progress: Map<String, LocalProgress>,
    playable: (Episode) -> Boolean,
    tv: Boolean,
    more: Boolean,
    setMore: (Boolean) -> Unit,
    cut: Boolean,
    setCut: (Boolean) -> Unit,
    onPlay: (Episode, Boolean) -> Unit,
    onWatched: (List<String>, Boolean) -> Unit,
    onTv: ((Episode, Boolean) -> Unit)?,
    extra: ShowMore?,
    playsFrom: (Episode) -> io.github.patschgoo.anibox.net.PlaysFrom.Way? = { null },
    onGenre: ((String) -> Unit)? = null,
) {
    Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 8.dp)) {
        if (show.episodes.size > 1) {
            ProgressLine(watched.toFloat() / show.episodes.size, Modifier.fillMaxWidth())
            Gap(6)
            val count = pluralStringResource(R.plurals.episodes_watched, show.episodes.size, watched, show.episodes.size)
            // On the TV one line says both: how far you are and where it goes on.
            val line = if (tv && next != null) {
                count + " · " + if (next.start > 0) stringResource(R.string.show_next_at, next.episode.label, clock(next.start))
                else stringResource(R.string.show_next, next.episode.label)
            } else count
            Text(line, style = MaterialTheme.typography.bodySmall, color = AniColors.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            TimeLeftLine(show, progress)  // episodes and time left, and when you'd finish (FillersUi.kt)
            Gap(12)
        }
        ActionRow(show, next, watched, progress, tv, onPlay, onWatched, onTv, extra)
        if (next != null && !(tv && show.episodes.size > 1)) {
            Gap(8)
            val d = (progress[next.episode.key]?.duration ?: 0.0).takeIf { it > 0 } ?: next.episode.duration ?: 0.0
            val line = if (next.start > 0 && d > 0) stringResource(R.string.show_up_next_at, next.episode.label, clock(next.start), clock(d))
            else stringResource(R.string.show_up_next, next.episode.label)
            Text(line, style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        }
        (next?.episode ?: show.episodes.firstOrNull())?.let(playsFrom)?.let { PlaysFromLine(it) }
        // 0.73.0: the file type (the user asked for the formats; sound and picture: the player's info button)
        (next?.episode ?: show.episodes.firstOrNull())?.let { e ->
            val type = io.github.patschgoo.anibox.player.MediaFormats.containerOfName(e.fileName)
            if (type.isNotEmpty() && !tv) {
                Text(stringResource(R.string.ffi_file_type, type), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            }
        }
        if (next == null && show.episodes.isNotEmpty()) {
            Gap(4)
            Text(
                stringResource(if (show.episodes.none(playable)) R.string.show_only_pc else R.string.show_all_watched),
                style = MaterialTheme.typography.bodyMedium,
                color = AniColors.muted,
            )
        }
        if (show.description.isNotEmpty()) {
            Gap(14)
            Text(
                show.description,
                style = MaterialTheme.typography.bodyMedium,
                color = AniColors.soft,
                maxLines = if (more) Int.MAX_VALUE else if (tv) 3 else 4,
                overflow = TextOverflow.Ellipsis,
                onTextLayout = { if (!more) setCut(it.hasVisualOverflow) },
                modifier = Modifier.animateContentSize().focusRing(8.dp, inset = true).clickable { setMore(!more) },
            )
            if (!more && cut) {
                Text(stringResource(R.string.show_more), color = AniColors.acc, style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(top = 4.dp).clickable { setMore(true) })
            }
        }
        if (show.genres.isNotEmpty()) {
            Gap(12)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                show.genres.take(8).forEach { g ->
                    if (onGenre == null) Pill(g, color = AniColors.soft)
                    else Pill(g, Modifier.focusRing(12.dp).clip(RoundedCornerShape(12.dp)).clickable { onGenre(g) }.heightIn(min = 36.dp), color = AniColors.acc)
                }
            }
        }
        if (show.studio.isNotEmpty()) {
            Gap(8)
            Text(show.studio, style = MaterialTheme.typography.bodySmall, color = AniColors.muted, maxLines = 2)
        }
    }
}

/** Banner (when the PC has one), back, poster, title and badges. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShowHead(show: Show, watched: Int, onBack: () -> Unit) {
    val banner = show.banner.isNotEmpty()
    val bannerH: Dp = tvOr(200, 176)
    Box(Modifier.fillMaxWidth()) {
        if (banner) {
            Box(Modifier.fillMaxWidth().height(bannerH)) {
                NetImage(show.banner, Modifier.fillMaxSize(), stripes = false)
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(listOf(AniColors.bg.copy(alpha = 0.55f), Color.Transparent, AniColors.bg.copy(alpha = 0.7f), AniColors.bg)),
                    ),
                )
            }
        }
        Column {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(modifier = Modifier.focusRing(24.dp), onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back), tint = AniColors.text)
                }
                Text(show.library, style = MaterialTheme.typography.labelLarge, color = AniColors.soft, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                HelpButton("show")
            }
            if (banner) Spacer(Modifier.height(bannerH - tvOr(140, 136)))
            Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp), verticalAlignment = Alignment.Bottom) {
                Poster(show.poster, show.title, Modifier.width(tvOr(130, 104)).aspectRatio(2f / 3f))
                HGap(14)
                Column(Modifier.weight(1f)) {
                    // "Anime series · 2010": never "Anime · TV", which reads like two kinds.
                    val what = when {
                        show.kind == "anime" && show.type.equals("TV", ignoreCase = true) -> listOf(stringResource(R.string.kind_anime_series))
                        show.kind == "anime" && show.type.equals("MOVIE", ignoreCase = true) -> listOf(stringResource(R.string.kind_anime_movie))
                        else -> listOfNotNull(
                            kindLabel(show.kind).takeIf { it.isNotEmpty() },
                            show.type.takeIf { it.isNotEmpty() && !it.equals(show.kind, ignoreCase = true) },
                        )
                    }
                    val kicker = (what + listOfNotNull(show.date.ifEmpty { null } ?: show.year?.toString())).joinToString(" · ")
                    if (kicker.isNotEmpty()) Kicker(kicker)
                    Gap(4)
                    Text(show.title, style = MaterialTheme.typography.headlineSmall, color = AniColors.text, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    val alt = listOf(show.englishTitle, show.originalTitle).firstOrNull { it.isNotEmpty() && it != show.title }
                    if (alt != null) {
                        Gap(2)
                        Text(alt, style = MaterialTheme.typography.bodySmall, color = AniColors.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    val tvNote = tvVerdict(show)
                    if (show.badges.isNotEmpty() || tvNote != null) {
                        Gap(8)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            show.badges.take(4).forEach { Pill(it) }
                            if (tvNote != null) Pill(tvNote.first, color = tvNote.second)
                        }
                    }
                    // 0.69.0 (ask 2): the show's pages on AniList and MyAnimeList
                    if (show.malId != null) {
                        Gap(8)
                        SiteButtons(show.malId, show.anilistId, show.originalTitle.ifEmpty { show.title })
                    }
                }
            }
        }
    }
}

/** The PC's "Plays on the TV?" check, in a few words with its colour (null when it wasn't checked). */
@Composable
private fun tvVerdict(show: Show): Pair<String, Color>? {
    val level = show.tv["castapp"] ?: show.tv["plex"] ?: return null
    return when (level) {
        "ok" -> stringResource(R.string.show_tv_ok) to AniColors.green
        "slow" -> stringResource(R.string.show_tv_slow) to AniColors.gold
        "subs" -> stringResource(R.string.show_tv_subs) to AniColors.gold
        "sound" -> stringResource(R.string.show_tv_sound) to AniColors.gold
        "convert" -> stringResource(R.string.show_tv_convert) to AniColors.orange
        else -> null
    }
}

/** Play (the one loud button), Play on TV and More, like the PC. */
@Composable
private fun ActionRow(
    show: Show,
    next: Watching.NextUp?,
    watched: Int,
    progress: Map<String, LocalProgress>,
    tv: Boolean,
    onPlay: (Episode, Boolean) -> Unit,
    onWatched: (List<String>, Boolean) -> Unit,
    onTv: ((Episode, Boolean) -> Unit)?,
    extra: ShowMore?,
) {
    var menu by remember { mutableStateOf(false) }
    var titleOpen by remember { mutableStateOf(false) }
    val tvLabel = stringResource(R.string.show_play_on_tv)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
        if (next != null) {
            // The TV's line above names the episode, so its buttons stay short: Resume · From the start · ⋮
            val label = when {
                tv && next.start > 0 -> stringResource(R.string.home_resume)
                tv -> stringResource(R.string.common_play)
                next.start > 0 -> stringResource(R.string.show_resume_short, next.episode.label)
                else -> stringResource(R.string.show_play, next.episode.label)
            }
            PrimaryButton(label, Modifier.weight(1f, fill = !tv).firstFocus(tv, show.id)) { onPlay(next.episode, false) }
            if (onTv != null) {
                // A word next to the icon: a bare cast icon reads as "this phone's screen".
                OutlinedButton(
                    onClick = { onTv(next.episode, false) },
                    modifier = Modifier.focusRing().heightIn(min = 48.dp).semantics { contentDescription = tvLabel },
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, AniColors.line2),
                    colors = ButtonDefaults.outlinedButtonColors(containerColor = AniColors.s1, contentColor = AniColors.text),
                ) {
                    Icon(Icons.Filled.Cast, contentDescription = null, modifier = Modifier.size(20.dp))
                    HGap(8)
                    Text(stringResource(R.string.show_on_tv), style = MaterialTheme.typography.labelLarge, maxLines = 1)
                }
            }
            if (tv && next.start > 0) QuietButton(stringResource(R.string.show_from_start)) { onPlay(next.episode, true) }
        } else {
            Spacer(Modifier.weight(1f))
        }
        Box {
            SquareButton(Icons.Filled.MoreVert, stringResource(R.string.common_more)) { menu = true }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                if (next != null && next.start > 0 && !tv) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.show_play_start)) }, onClick = { menu = false; onPlay(next.episode, true) })
                }
                if (next != null && onTv != null && next.start > 0) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.show_tv_from_start)) }, onClick = { menu = false; onTv(next.episode, true) })
                }
                if (watched < show.episodes.size) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.show_mark_all)) }, onClick = {
                        menu = false
                        onWatched(show.episodes.map { it.key }, true)
                    })
                }
                if (watched > 0) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.show_unmark_all)) }, onClick = {
                        menu = false
                        onWatched(show.episodes.filter { progress[it.key]?.watched == true }.map { it.key }, false)
                    })
                }
                if (extra != null && watched > 0 && show.episodes.isNotEmpty()) {
                    // Whole show watched (or partly): watch it again from the first episode, earlier progress kept in History.
                    DropdownMenuItem(text = { Text(stringResource(R.string.show_start_again_show)) }, onClick = {
                        menu = false
                        extra.onStartAgain(show.episodes.first())
                    })
                }
                if (extra?.titlePick != null) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.show_title_menu)) }, onClick = { menu = false; titleOpen = true })
                }
                extra?.onCollections?.let { open ->
                    DropdownMenuItem(text = { Text(stringResource(R.string.show_collections_menu)) }, onClick = { menu = false; open() })
                }
            }
        }
    }
    if (titleOpen && extra?.titlePick != null) TitleDialog(show, extra.titlePick, { extra.onTitle(it); titleOpen = false }) { titleOpen = false }
}

/** Which title this show goes by (the PC's 1.53 title per show): Romaji, English, German or the library's. */
@Composable
private fun TitleDialog(show: Show, current: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.show_title_menu)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.show_title_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                if (show.ask) Text(stringResource(R.string.show_title_ask), style = MaterialTheme.typography.bodySmall, color = AniColors.gold)
                val opts = listOf("" to stringResource(R.string.title_library)) +
                    io.github.patschgoo.anibox.sync.Titles.PICKS.filter { it.isNotEmpty() && io.github.patschgoo.anibox.sync.Titles.has(show, it) }.map { p ->
                        p to when (p) {
                            "original" -> stringResource(R.string.title_original)
                            "english" -> stringResource(R.string.title_english)
                            else -> stringResource(R.string.title_german)
                        } + (show.titles[p]?.takeIf { it.isNotEmpty() }?.let { " · $it" } ?: "")
                    }
                for ((value, label) in opts) {
                    val on = value == current
                    Text(
                        (if (on) "● " else "○ ") + label,
                        style = MaterialTheme.typography.bodyMedium, color = if (on) AniColors.acc else AniColors.text,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).focusRing(8.dp, inset = true).clickable { onPick(value) }.padding(vertical = 10.dp),
                    )
                }
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) } },
        containerColor = AniColors.s1,
    )
}

/** A square outlined button with an icon (Play on TV, More). */
@Composable
internal fun SquareButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.focusRing().heightIn(min = 48.dp).width(52.dp),
        shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(0.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, AniColors.line2),
        colors = ButtonDefaults.outlinedButtonColors(containerColor = AniColors.s1, contentColor = AniColors.text),
    ) { Icon(icon, contentDescription = label, modifier = Modifier.size(22.dp)) }
}

@Composable
private fun EpisodeRow(
    e: Episode,
    p: LocalProgress?,
    playable: Boolean,
    isNext: Boolean,
    pictures: Boolean,
    onPlay: (Episode, Boolean) -> Unit,
    onWatched: (List<String>, Boolean) -> Unit,
    download: DownloadState? = null,
    onDownload: ((Episode) -> Unit)? = null,
    onRemoveDownload: ((String) -> Unit)? = null,
    extra: ShowMore? = null,
    place: io.github.patschgoo.anibox.net.EpisodePlace? = null,
) {
    var menu by remember { mutableStateOf(false) }
    var askRemove by remember { mutableStateOf(false) } // 0.45.0: a finished download is deleted for good
    val watched = p?.watched == true
    val spoil = Labs.hides(e.key, watched)  // spoiler-free mode (LabsUi.kt): title, picture and description wait
    val duration = (p?.duration ?: 0.0).takeIf { it > 0 } ?: e.duration ?: 0.0
    val pos = p?.position ?: 0.0
    val started = !watched && pos > 0 && duration > 0
    val alpha = if (playable) 1f else 0.45f
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .focusRing(10.dp, inset = true)
            .clickable(enabled = playable) { onPlay(e, false) }
            .background(if (isNext) AniColors.s1 else AniColors.bg)
            .padding(start = 20.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (pictures) {
            val shape = RoundedCornerShape(8.dp)
            Box(Modifier.width(tvOr(132, 108)).aspectRatio(16f / 9f).clip(shape).border(1.dp, AniColors.line, shape)) {
                if (!spoil) NetImage(e.image, Modifier.fillMaxSize())
                else if (e.image.isNotEmpty() && android.os.Build.VERSION.SDK_INT >= 31) NetImage(e.image, Modifier.fillMaxSize().blur(18.dp))
                else Box(Modifier.fillMaxSize().background(AniColors.s2))
                if (watched) {
                    Box(
                        Modifier.align(Alignment.TopEnd).padding(4.dp).size(20.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.6f)),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Check, contentDescription = stringResource(R.string.show_watched), tint = AniColors.green, modifier = Modifier.size(14.dp)) }
                }
                if (started) ProgressLine((pos / duration).toFloat(), Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(5.dp))
                if (watched) ProgressLine(1f, Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(5.dp), color = AniColors.green)
            }
        } else {
            val shape = CircleShape
            Box(
                Modifier
                    .size(34.dp)
                    .clip(shape)
                    .background(if (watched) AniColors.green.copy(alpha = 0.12f) else AniColors.s2)
                    .border(1.dp, if (watched) AniColors.green.copy(alpha = 0.5f) else AniColors.line2, shape),
                contentAlignment = Alignment.Center,
            ) {
                if (watched) Icon(Icons.Filled.Check, contentDescription = stringResource(R.string.show_watched), tint = AniColors.green, modifier = Modifier.size(18.dp))
                else Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = if (playable) AniColors.acc else AniColors.muted, modifier = Modifier.size(18.dp))
            }
        }
        HGap(14)
        Column(Modifier.weight(1f)) {
            val head = io.github.patschgoo.anibox.library.Spoilers.head(e.label, e.title, spoil)
            Text(head, style = MaterialTheme.typography.titleSmall, color = AniColors.text.copy(alpha = alpha), maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (e.plot.isNotEmpty() && !spoil) {
                Text(e.plot, style = MaterialTheme.typography.bodySmall, color = AniColors.muted.copy(alpha = alpha), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val state = when {
                place?.off == true -> stringResource(R.string.devices_off_one, place.name)
                !playable -> stringResource(R.string.show_only_pc_one)
                isNext && started -> stringResource(R.string.show_up_next_left, minutes(duration - pos))
                isNext -> stringResource(R.string.show_up_next_short)
                watched -> stringResource(R.string.show_watched)
                else -> null
            }
            val sub = listOfNotNull(
                state,
                episodeMark(e),  // "Filler" / "Recap" (MyAnimeList's marks from the PC)
                if (place != null && !place.off && playable) stringResource(R.string.devices_on, place.name) else null,
                if (duration > 0 && !(isNext && started)) minutes(duration) else null,
                when {
                    download == null -> null
                    download.ready -> stringResource(R.string.download_ready)
                    download.error != null -> stringResource(R.string.download_stopped)
                    else -> stringResource(R.string.download_running, (download.fraction * 100).toInt())
                },
            ).joinToString(" · ")
            if (sub.isNotEmpty()) {
                Text(
                    sub,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isNext && playable) AniColors.acc else AniColors.muted.copy(alpha = alpha),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (started && !pictures) {
                Gap(6)
                ProgressLine((pos / duration).toFloat(), Modifier.fillMaxWidth(0.85f))
            }
        }
        Box {
            IconButton(modifier = Modifier.focusRing(24.dp), onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.common_more), tint = AniColors.muted) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                if (playable) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.show_play_start)) }, onClick = { menu = false; onPlay(e, true) })
                }
                if (spoil && (e.title.isNotEmpty() || e.plot.isNotEmpty() || e.image.isNotEmpty())) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.labs_spoiler_show)) }, onClick = { menu = false; Labs.revealed[e.key] = true })
                }
                if (playable && onDownload != null && (download == null || (!download.ready && download.error != null))) {
                    DropdownMenuItem(text = { Text(stringResource(if (download == null) R.string.download_start else R.string.download_resume)) },
                        onClick = { menu = false; onDownload(e) })
                }
                if (download != null && onRemoveDownload != null) {
                    DropdownMenuItem(text = { Text(stringResource(if (download.ready) R.string.download_remove else R.string.download_cancel)) },
                        onClick = { menu = false; if (download.ready) askRemove = true else onRemoveDownload(e.key) })
                }
                if (watched && playable && extra != null) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.show_watch_again)) }, onClick = { menu = false; extra.onWatchAgain(e) })
                }
                if (extra != null && (watched || started)) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.show_start_again_here)) }, onClick = { menu = false; extra.onStartAgain(e) })
                }
                if (watched) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.show_unmark)) }, onClick = { menu = false; onWatched(listOf(e.key), false) })
                } else {
                    DropdownMenuItem(text = { Text(stringResource(R.string.show_mark)) }, onClick = { menu = false; onWatched(listOf(e.key), true) })
                }
            }
        }
    }
    if (askRemove && onRemoveDownload != null) {
        AskFirstDialog(stringResource(R.string.ask_download_title), stringResource(R.string.ask_download_text), stringResource(R.string.download_remove),
            onYes = { onRemoveDownload(e.key) }, onDismiss = { askRemove = false })
    }
}

/** A rounded box for small grouped content. */
@Composable
fun Card(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Column(modifier.fillMaxWidth().clip(shape).background(AniColors.s1).border(1.dp, AniColors.line, shape).padding(16.dp)) { content() }
}


/** Openings and endings without credits, trailers and PVs, bonus videos (0.38.0, like the PC's Extras on a show's page).
 *  They play like an episode, but nothing is saved as watched and nothing plays on after them. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShowExtras(show: Show, playable: (Episode) -> Boolean, onExtra: (Episode) -> Unit) {
    if (show.extras.isEmpty() && show.onlineExtras.isEmpty()) return
    val context = androidx.compose.ui.platform.LocalContext.current
    val names = mapOf(
        "op" to stringResource(R.string.extras_op), "ed" to stringResource(R.string.extras_ed),
        "trailer" to stringResource(R.string.extras_trailer), "bonus" to stringResource(R.string.extras_bonus),
    )
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.extras_title), style = MaterialTheme.typography.titleLarge, color = AniColors.text, modifier = Modifier.weight(1f))
            Text((show.extras.size + show.onlineExtras.size).toString(), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        }
        Text(stringResource(R.string.extras_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        for (kind in io.github.patschgoo.anibox.home.Extras.KINDS) {
            val list = show.extras.filter { it.extraKind == kind }
            val web = show.onlineExtras.filter { it.kind == kind }
            if (list.isEmpty() && web.isEmpty()) continue
            Kicker(names[kind] ?: kind, Modifier.padding(top = 10.dp, bottom = 6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (x in list) {
                    val ok = playable(x)
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .focusRing(12.dp)
                            .border(1.dp, AniColors.line, RoundedCornerShape(12.dp))
                            .clickable(enabled = ok) { onExtra(x) }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = if (ok) AniColors.acc else AniColors.muted, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(x.label, color = if (ok) AniColors.text else AniColors.muted, style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp))
                    }
                }
                val cantOpenYt = stringResource(R.string.ww_cant_open, "YouTube")
                for (w in web) {
                    // 0.39.0: official online extras open in the YouTube app (nothing is downloaded)
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .focusRing(12.dp)
                            .border(1.dp, if (w.missing) AniColors.acc else AniColors.line, RoundedCornerShape(12.dp))
                            .clickable {
                                if (!io.github.patschgoo.anibox.watch.OpenService.open(context, "YouTube", w.url, direct = true))
                                    android.widget.Toast.makeText(context, cantOpenYt, android.widget.Toast.LENGTH_SHORT).show()
                            }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = AniColors.acc, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(w.label + " · YouTube", color = AniColors.text, style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp))
                        if (w.missing) {
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.extras_missing), color = AniColors.acc, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }
}

/** 0.68.0 (idea B): "Plays from the SHIELD drive", "Plays from PATSCHGO-PC (AniBox open there)", "Can't play here: …". */
@Composable
private fun PlaysFromLine(way: io.github.patschgoo.anibox.net.PlaysFrom.Way) {
    val p = io.github.patschgoo.anibox.net.PlaysFrom
    val text = when (way.kind) {
        p.DOWNLOADED -> stringResource(R.string.pf_downloaded)
        p.HERE -> stringResource(R.string.pf_here)
        p.DRIVE -> stringResource(R.string.pf_drive, way.name)
        p.DEVICE -> stringResource(R.string.pf_device, way.name)
        p.PASSWORD -> stringResource(R.string.pf_password, way.name)
        else -> stringResource(R.string.pf_off, way.name)
    }
    Gap(4)
    Text(text, style = MaterialTheme.typography.bodySmall, color = if (way.kind == p.OFF || way.kind == p.PASSWORD) AniColors.orange else AniColors.soft)
}
