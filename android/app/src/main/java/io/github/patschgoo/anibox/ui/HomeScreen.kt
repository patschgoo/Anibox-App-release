package io.github.patschgoo.anibox.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.data.SyncStatus
import io.github.patschgoo.anibox.library.Browse
import io.github.patschgoo.anibox.library.Sort
import io.github.patschgoo.anibox.library.Watching
import io.github.patschgoo.anibox.net.Problem
import io.github.patschgoo.anibox.sync.Episode
import io.github.patschgoo.anibox.sync.Library
import io.github.patschgoo.anibox.sync.LocalProgress
import io.github.patschgoo.anibox.sync.Show
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    library: Library?,
    progress: Map<String, LocalProgress>,
    status: SyncStatus,
    onSync: () -> Unit,
    onSignInAgain: () -> Unit,
    onPlay: (Show, Episode) -> Unit,
    onShow: (Show) -> Unit,
    onLibrary: (String) -> Unit,
    /** Play on TV: the TV list (a Chromecast by AniBox itself, or through CastApp); phone only, null hides the button. */
    onTv: ((Show, Episode) -> Unit)? = null,
    /** The show opened last: its card gets the remote's focus again when coming back (TV). */
    focusShow: String? = null,
    /** New episodes out (below Continue watching). */
    notices: @Composable () -> Unit = {},
    /** At the bottom: your statistics. */
    footer: @Composable () -> Unit = {},
    /** Under the top bar: "Good evening, Mia" with the profile's banner (0.30.0). */
    greeting: @Composable () -> Unit = {},
    /** Surprise me (map A29): the dice button; null hides it. */
    onSurprise: (() -> Unit)? = null,
    /** 0.57.0: this device reading its own drives (Shield), shown with percent while the library is still empty. */
    homeRun: io.github.patschgoo.anibox.data.HomeState? = null,
    /** 0.57.0: percent of a big library.json read so far, null when none is being read. */
    syncLoading: Int? = null,
    /** 0.60.0 (review D5): Settings → Player "Skip filler episodes" / "Skip recap episodes": the cards pass over them. */
    skipFillers: Boolean = false,
    skipRecaps: Boolean = false,
    /** 0.69.0 (idea D): long press on a Continue watching card: mark its episode watched, or take the show out of the row. */
    onMarkWatched: ((Show, Episode) -> Unit)? = null,
    onHideContinue: ((Show) -> Unit)? = null,
    /** Shows taken out of the row, with when (seconds): they come back once something of them is played after that. */
    hiddenContinue: Map<String, Double> = emptyMap(),
) {
    val tv = LocalTv.current
    val playable: (Episode) -> Boolean = { e -> library?.canPlay(e) == true }
    val cont = remember(library, progress, skipFillers, skipRecaps, hiddenContinue) {
        library?.let { l ->
            Watching.continueWatching(l.shows, progress, 40, playable) { e -> io.github.patschgoo.anibox.library.EpisodeSkip.passOver(e, skipFillers, skipRecaps) }
                .filter { c -> hiddenContinue[c.show.id]?.let { c.lastPlayed > it } ?: true }
                .take(20)
        }.orEmpty()
    }
    val menu = ContinueActions(onShow, onMarkWatched, onHideContinue)
    PhonePullToRefresh(refreshing = status == SyncStatus.Running, onRefresh = onSync, modifier = Modifier.fillMaxSize()) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        // The remote starts on the show opened last, else on the first card.
        val target = cont.indexOfFirst { it.show.id == focusShow }.takeIf { it >= 0 } ?: 0
        item {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (tv) {
                    // The side menu shows the name already.
                    Text(stringResource(R.string.tab_home), style = MaterialTheme.typography.headlineSmall, color = AniColors.text)
                } else {
                    Logo()
                    HGap(10)
                    Text(stringResource(R.string.brand), style = MaterialTheme.typography.headlineSmall, color = AniColors.text)
                }
                Spacer(Modifier.weight(1f))
                if (onSurprise != null && library?.shows?.isNotEmpty() == true) SurpriseButton(onSurprise)
                HelpButton("home")
                IconButton(modifier = Modifier.focusRing(24.dp), onClick = { if (status != SyncStatus.Running) onSync() }) {
                    if (status == SyncStatus.Running) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = AniColors.acc)
                    } else {
                        Icon(Icons.Filled.Sync, contentDescription = stringResource(R.string.common_sync_now), tint = AniColors.soft)
                    }
                }
            }
        }
        item { greeting() }
        item { SyncLine(status, library?.generated, library?.let { it.madeOn.ifEmpty { it.pc } }.orEmpty()) }
        item { StatusBanner(status, onSync, onSignInAgain) }
        if (library == null) {
            item {
                Column(Modifier.padding(20.dp)) {
                    if (homeRun?.running == true) {
                        LoadLine(homeRun.phase, homeRun.percent, homeRun.left, homeRun.about, homeRun.step, homeRun.steps)
                    } else {
                        Text(
                            when {
                                status == SyncStatus.Running && syncLoading != null -> stringResource(R.string.load_reading_library, syncLoading)
                                status == SyncStatus.Running -> stringResource(R.string.home_loading)
                                else -> stringResource(R.string.home_no_library)
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            color = AniColors.muted,
                        )
                        if (status == SyncStatus.Running && syncLoading != null) {
                            Gap(8)
                            androidx.compose.material3.LinearProgressIndicator(
                                progress = { syncLoading / 100f }, modifier = Modifier.fillMaxWidth(), color = AniColors.acc, trackColor = AniColors.line2,
                            )
                        }
                    }
                }
            }
            return@LazyColumn
        }
        if (cont.isNotEmpty()) {
            // The show watched last gets a big card; the others follow in a row, like the PC's Home.
            item {
                // 0.69.0 (ask 1): on a phone a slim card, a third of the old height; the TV keeps its big card
                if (tv) Hero(cont.first(), progress, onPlay, onShow, onTv, Modifier.firstFocus(tv && target == 0, focusShow, whenFree = true))
                else SlimHero(cont.first(), progress, onPlay, onTv, menu)
            }
            val rest = cont.drop(1)
            if (rest.isNotEmpty()) {
                item {
                    Text(
                        stringResource(R.string.home_also_watching),
                        style = MaterialTheme.typography.titleLarge,
                        color = AniColors.text,
                        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 10.dp),
                    )
                }
                item {
                    TvLazyRow(
                        state = androidx.compose.foundation.lazy.rememberLazyListState((target - 1).coerceAtLeast(0)),
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(tvOr(16, 10)),
                    ) {
                        itemsIndexed(rest, key = { _, c -> c.show.id }) { i, c ->
                            ContinueCard(c, progress, onPlay, onShow, Modifier.firstFocus(tv && i + 1 == target, focusShow, whenFree = true), menu)
                        }
                    }
                }
            }
        } else {
            item {
                Text(
                    stringResource(R.string.home_nothing_started),
                    style = MaterialTheme.typography.bodyMedium,
                    color = AniColors.muted,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                )
            }
        }
        item(key = "notices") { notices() }
        // collections you pinned to Home on the PC, in their own order
        for (c in library.collections.filter { it.pinned }) {
            val byId = library.shows.associateBy { it.id }
            val shows = c.shows.mapNotNull { byId[it] }
            if (shows.isEmpty()) continue
            item(key = "col-" + c.id) {
                LibraryRow(c.name, stringResource(R.string.ext_collection), shows, progress, onShow, false, keepOrder = true, onAll = null)
            }
        }
        for (section in library.libraries) {
            val all = library.shows.filter { it.library == section.name }
            if (all.isEmpty()) continue
            // home videos (PC 1.88): newest date first instead of last watched
            val homeVideos = section.kind == "homevideo"
            val shows = if (homeVideos) Browse.sort(all, Sort.YEAR, progress) else all
            val first = tv && cont.isEmpty() && section == library.libraries.firstOrNull { l -> library.shows.any { it.library == l.name } }
            item(key = "lib-" + section.name) {
                LibraryRow(section.name, kindLabel(section.kind), shows, progress, onShow, first, keepOrder = homeVideos) { onLibrary(section.name) }
            }
        }
        item(key = "footer") { footer() }
    }
    }
}

@Composable
fun kindLabel(kind: String): String = when (kind) {
    "anime" -> stringResource(R.string.kind_anime)
    "movies" -> stringResource(R.string.kind_movies)
    "series" -> stringResource(R.string.kind_series)
    "documentary" -> stringResource(R.string.kind_documentaries)
    "homevideo" -> stringResource(R.string.kind_home_videos)
    else -> ""
}

/** One quiet line under the header: when the library came from the PC, instead of a pill. */
@Composable
private fun SyncLine(status: SyncStatus, generated: Double?, madeOn: String = "") {
    val now = System.currentTimeMillis()
    val shared = generated?.takeIf { it > 0 }?.let { (it * 1000).toLong() }
    val (text, color) = when {
        status == SyncStatus.Running -> stringResource(R.string.status_running) to AniColors.muted
        status is SyncStatus.Failed || status is SyncStatus.TooNew -> return
        // 0.60.1 (user: "why does it say PC when no PC is on?"): names the device that wrote the library
        status is SyncStatus.Done && shared != null && madeOn.isNotEmpty() ->
            stringResource(R.string.home_up_to_date_on, madeOn, sharedWhen(shared, now)) to AniColors.muted
        status is SyncStatus.Done && shared != null -> stringResource(R.string.home_up_to_date, sharedWhen(shared, now)) to AniColors.muted
        status is SyncStatus.Done -> stringResource(R.string.status_done, DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(status.time))) to AniColors.muted
        else -> return
    }
    Row(Modifier.padding(horizontal = 20.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(if (status is SyncStatus.Running) AniColors.acc else AniColors.green))
        HGap(8)
        Text(text, style = MaterialTheme.typography.bodySmall, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun sharedWhen(at: Long, now: Long): String {
    val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(at))
    val day = 86_400_000L
    val startOfToday = java.util.Calendar.getInstance().apply {
        timeInMillis = now; set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0)
        set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
    }.timeInMillis
    return when {
        at >= startOfToday -> stringResource(R.string.home_today_at, time)
        at >= startOfToday - day -> stringResource(R.string.home_yesterday_at, time)
        else -> DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(at))
    }
}

/** The big "Continue watching" card: banner (or poster), title, the next episode, Resume and Play on TV. */
@Composable
private fun Hero(
    c: Watching.Card,
    progress: Map<String, LocalProgress>,
    onPlay: (Show, Episode) -> Unit,
    onShow: (Show) -> Unit,
    onTv: ((Show, Episode) -> Unit)?,
    focus: Modifier = Modifier,
) {
    val next = c.next ?: return
    val state = Watching.state(next.episode, progress)
    val shape = RoundedCornerShape(18.dp)
    val started = next.start > 0 && state.duration > 0
    val tv = LocalTv.current
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp)) {
        Kicker(stringResource(R.string.home_continue), Modifier.padding(start = 4.dp, bottom = 8.dp))
        Box(
            Modifier.fillMaxWidth().clip(shape).background(AniColors.s1).border(1.dp, AniColors.line, shape),
        ) {
            if (c.show.banner.isNotEmpty()) {
                NetImage(c.show.banner, Modifier.matchParentSize())
            }
            Box(
                Modifier.matchParentSize().background(
                    androidx.compose.ui.graphics.Brush.horizontalGradient(
                        listOf(AniColors.bg.copy(alpha = 0.94f), AniColors.bg.copy(alpha = 0.78f), AniColors.bg.copy(alpha = 0.35f)),
                    ),
                ),
            )
            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Poster(c.show.poster, c.show.title, Modifier.width(tvOr(104, 84)).aspectRatio(2f / 3f).then(if (tv) Modifier else Modifier.clickable { onShow(c.show) }), corner = 10)
                HGap(14)
                Column(Modifier.weight(1f)) {
                    Text(c.show.title, style = MaterialTheme.typography.titleLarge, color = AniColors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Gap(2)
                    val spoil = Labs.hides(next.episode.key, false)  // spoiler-free mode: "Episode 5" only (LabsUi.kt)
                    val ep = listOf(next.episode.label, if (spoil) "" else next.episode.title).filter { it.isNotEmpty() }.joinToString(" · ")
                    val left = if (started) stringResource(R.string.home_min_left, minutes(state.duration - next.start))
                        else pluralStringResource(R.plurals.episodes_watched, c.total, c.watched, c.total)
                    if (tv) {
                        // The TV has the width: episode and what's left on one line.
                        Text("$ep · $left", style = MaterialTheme.typography.bodyMedium, color = AniColors.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    } else {
                        Text(ep, style = MaterialTheme.typography.bodyMedium, color = AniColors.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(left, style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                    }
                    if (started) {
                        Gap(6)
                        ProgressLine(state.fraction, Modifier.fillMaxWidth())
                    }
                    Gap(10)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PrimaryButton(
                            if (started) stringResource(R.string.home_resume) else stringResource(R.string.common_play),
                            focus.weight(1f, fill = false),
                        ) { onPlay(c.show, next.episode) }
                        if (onTv != null) {
                            HGap(8)
                            SquareButton(Icons.Filled.Cast, stringResource(R.string.show_play_on_tv)) { onTv(c.show, next.episode) }
                        }
                        if (tv) {
                            HGap(12)
                            QuietButton(stringResource(R.string.show_episodes)) { onShow(c.show) }
                        }
                    }
                }
                if (tv && next.episode.image.isNotEmpty() && !Labs.hides(next.episode.key, false)) {
                    HGap(18)
                    NetImage(next.episode.image, Modifier.width(232.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)), stripes = false)
                }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ContinueCard(
    c: Watching.Card,
    progress: Map<String, LocalProgress>,
    onPlay: (Show, Episode) -> Unit,
    onShow: (Show) -> Unit,
    focus: Modifier = Modifier,
    actions: ContinueActions? = null,
) {
    val next = c.next ?: return
    val state = Watching.state(next.episode, progress)
    val started = next.start > 0 && state.duration > 0
    var menuOpen by remember { mutableStateOf(false) }
    val line = if (started) {
        stringResource(R.string.home_left, next.episode.label, minutes(state.duration - next.start))
    } else {
        stringResource(R.string.home_next, next.episode.label)
    }
    if (LocalTv.current) {
        // On the TV: a wide, low card (the row stays short, so the first library row peeks in below). OK plays.
        val shape = RoundedCornerShape(14.dp)
        Row(
            focus.width(300.dp).focusRing(14.dp, grow = 1.02f).clip(shape).background(AniColors.s1).border(1.dp, AniColors.line, shape)
                .clickable { onPlay(c.show, next.episode) }.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Poster(c.show.poster, c.show.title, Modifier.width(54.dp).aspectRatio(2f / 3f), corner = 8)
            HGap(14)
            Column(Modifier.weight(1f)) {
                Text(c.show.title, style = MaterialTheme.typography.titleSmall, color = AniColors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Gap(2)
                Text(line, style = MaterialTheme.typography.bodySmall, color = AniColors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (started) {
                    Gap(8)
                    ProgressLine(state.fraction, Modifier.fillMaxWidth())
                }
            }
        }
        return
    }
    // On the phone: small cards, so four fit across. The poster plays; the title below opens the show.
    Column(Modifier.width(84.dp)) {
        Box(focus.focusRing().combinedClickable(onClick = { onPlay(c.show, next.episode) }, onLongClick = { if (actions != null) menuOpen = true })) {
            if (actions != null) ContinueMenu(menuOpen, { menuOpen = false }, c.show, next.episode, actions)
            Poster(c.show.poster, c.show.title, Modifier.fillMaxWidth().aspectRatio(2f / 3f), corner = 10)
            Box(
                Modifier
                    .align(Alignment.Center)
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f))
                    .border(1.dp, AniColors.acc.copy(alpha = 0.7f), CircleShape),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.PlayArrow, contentDescription = stringResource(R.string.common_play), tint = AniColors.acc, modifier = Modifier.size(20.dp)) }
            if (started) {
                ProgressLine(state.fraction, Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(6.dp))
            }
        }
        Gap(6)
        Column(Modifier.focusRing(8.dp).clickable { onShow(c.show) }) {
            Text(c.show.title, style = MaterialTheme.typography.bodySmall, color = AniColors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(line, style = MaterialTheme.typography.labelSmall, color = AniColors.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun LibraryRow(
    name: String,
    kind: String,
    shows: List<Show>,
    progress: Map<String, LocalProgress>,
    onShow: (Show) -> Unit,
    focusFirst: Boolean,
    keepOrder: Boolean = false,
    onAll: (() -> Unit)?,
) {
    val sorted = remember(shows, progress) { (if (keepOrder) shows else Browse.sort(shows, Sort.RECENT, progress)).take(20) }
    Column(Modifier.padding(top = 22.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                if (kind.isNotEmpty() && !kind.equals(name, ignoreCase = true)) Kicker(kind)
                Text(name, style = MaterialTheme.typography.titleLarge, color = AniColors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(pluralStringResource(R.plurals.shows, shows.size, shows.size), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            }
            if (onAll != null) TextButton(modifier = Modifier.focusRing(20.dp), onClick = onAll) { Text(stringResource(R.string.home_see_all)) }
        }
        Gap(8)
        TvLazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            itemsIndexed(sorted, key = { _, s -> s.id }) { i, s ->
                Column(Modifier.width(110.dp).firstFocus(focusFirst && i == 0, whenFree = true).focusRing(10.dp).clickable { onShow(s) }) {
                    Poster(s.poster, s.title, Modifier.fillMaxWidth().aspectRatio(2f / 3f), corner = 10)
                    Gap(6)
                    Text(s.title, style = MaterialTheme.typography.bodySmall, color = AniColors.soft, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
fun StatusPill(status: SyncStatus) {
    when (status) {
        SyncStatus.Never -> {}
        SyncStatus.Running -> Pill(stringResource(R.string.status_running))
        is SyncStatus.Done -> Pill(stringResource(R.string.status_done, DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(status.time))), color = AniColors.green)
        is SyncStatus.TooNew -> Pill(stringResource(R.string.status_too_new_short), color = AniColors.orange)
        is SyncStatus.Failed -> Pill(stringResource(R.string.status_failed), color = AniColors.orange)
    }
}

@Composable
fun StatusBanner(status: SyncStatus, onRetry: () -> Unit, onSignInAgain: () -> Unit) {
    val (text, problem) = when (status) {
        is SyncStatus.TooNew -> stringResource(R.string.status_too_new) to null
        is SyncStatus.Failed -> status.message to status.problem
        // 0.36.0: the chosen Sync folder is down, another copy answered
        is SyncStatus.Done -> if (status.via.isNotEmpty()) stringResource(R.string.copies_using_other, status.down, status.via) to null else return
        else -> return
    }
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .fillMaxWidth()
            .clip(shape)
            .background(AniColors.orange.copy(alpha = 0.07f))
            .border(1.dp, AniColors.orange.copy(alpha = 0.3f), shape)
            .padding(14.dp),
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = AniColors.text)
        if (status is SyncStatus.Failed) {
            Gap(2)
            Text(stringResource(R.string.copies_own_copy), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            ButtonRow { // 0.84.0: wraps instead of squeezing "Neu anmelden" letter by letter
                TextButton(modifier = Modifier.focusRing(20.dp), onClick = onRetry) { Text(stringResource(R.string.common_try_again)) }
                if (problem == Problem.WRONG_SIGN_IN) TextButton(modifier = Modifier.focusRing(20.dp), onClick = onSignInAgain) { Text(stringResource(R.string.settings_sign_in_again)) }
            }
        }
    }
}

/** What a long press on a Continue watching card offers (0.69.0, idea D). */
class ContinueActions(
    val onShow: (Show) -> Unit,
    val onMarkWatched: ((Show, Episode) -> Unit)?,
    val onHide: ((Show) -> Unit)?,
)

@Composable
private fun ContinueMenu(open: Boolean, onClose: () -> Unit, show: Show, episode: Episode, a: ContinueActions) {
    androidx.compose.material3.DropdownMenu(expanded = open, onDismissRequest = onClose, containerColor = AniColors.s2) {
        a.onMarkWatched?.let { mark ->
            androidx.compose.material3.DropdownMenuItem(
                text = { Text(stringResource(R.string.tidy_menu_watched, episode.label), color = AniColors.text) },
                onClick = { onClose(); mark(show, episode) },
            )
        }
        a.onHide?.let { hide ->
            androidx.compose.material3.DropdownMenuItem(
                text = { Text(stringResource(R.string.tidy_menu_hide), color = AniColors.text) },
                onClick = { onClose(); hide(show) },
            )
        }
        androidx.compose.material3.DropdownMenuItem(
            text = { Text(stringResource(R.string.tidy_menu_show), color = AniColors.text) },
            onClick = { onClose(); a.onShow(show) },
        )
    }
}

/** 0.69.0 (ask 1): the phone's Continue watching: one low row (poster, title, episode, progress, Play, TV).
 *  Tap opens the show, long press offers Mark watched / Remove from the row / Open the show. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun SlimHero(
    c: Watching.Card,
    progress: Map<String, LocalProgress>,
    onPlay: (Show, Episode) -> Unit,
    onTv: ((Show, Episode) -> Unit)?,
    actions: ContinueActions,
) {
    val next = c.next ?: return
    val state = Watching.state(next.episode, progress)
    val started = next.start > 0 && state.duration > 0
    var menuOpen by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
        Kicker(stringResource(R.string.home_continue), Modifier.padding(start = 4.dp, bottom = 6.dp))
        Box {
            Row(
                Modifier.fillMaxWidth().clip(shape).background(AniColors.s1).border(1.dp, AniColors.line, shape)
                    .combinedClickable(onClick = { actions.onShow(c.show) }, onLongClick = { menuOpen = true })
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Poster(c.show.poster, c.show.title, Modifier.width(48.dp).aspectRatio(2f / 3f), corner = 8)
                HGap(12)
                Column(Modifier.weight(1f)) {
                    Text(c.show.title, style = MaterialTheme.typography.titleSmall, color = AniColors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val left = if (started) stringResource(R.string.home_min_left, minutes(state.duration - next.start))
                        else pluralStringResource(R.plurals.episodes_watched, c.total, c.watched, c.total)
                    Text(next.episode.label + " · " + left, style = MaterialTheme.typography.bodySmall, color = AniColors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (started) {
                        Gap(6)
                        ProgressLine(state.fraction, Modifier.fillMaxWidth())
                    }
                }
                HGap(8)
                Box(
                    Modifier.size(44.dp).clip(CircleShape).background(AniColors.acc).clickable { onPlay(c.show, next.episode) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = stringResource(if (started) R.string.home_resume else R.string.common_play), tint = AniColors.on)
                }
                if (onTv != null) {
                    HGap(6)
                    IconButton(onClick = { onTv(c.show, next.episode) }) {
                        Icon(Icons.Filled.Cast, contentDescription = stringResource(R.string.show_play_on_tv), tint = AniColors.soft)
                    }
                }
            }
            ContinueMenu(menuOpen, { menuOpen = false }, c.show, next.episode, actions)
        }
    }
}
