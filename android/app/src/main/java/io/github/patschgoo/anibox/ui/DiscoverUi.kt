package io.github.patschgoo.anibox.ui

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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.data.DiscoverRepo
import io.github.patschgoo.anibox.data.ExtrasRepo
import io.github.patschgoo.anibox.extras.DiscoverItem
import io.github.patschgoo.anibox.extras.DiscoverQ
import io.github.patschgoo.anibox.extras.OrderEntry
import io.github.patschgoo.anibox.extras.ShowPeople
import io.github.patschgoo.anibox.extras.WatchOrder
import io.github.patschgoo.anibox.extras.YearReview
import io.github.patschgoo.anibox.sync.Library
import io.github.patschgoo.anibox.sync.LocalProgress
import io.github.patschgoo.anibox.sync.Show
import java.time.LocalDate

/*
 * Discover (0.31.0, the PC's 1.50 E7–E9), a show's cast and trailer (the PC's 1.11) and the franchise's watch order
 * (the PC's insights.watch_order). Entries that aren't on your drives open "mal:<id>" (Where to watch).
 */

@Composable
internal fun seasonName(s: String): String = when (s) {
    "WINTER" -> stringResource(R.string.disc_winter)
    "SPRING" -> stringResource(R.string.disc_spring)
    "SUMMER" -> stringResource(R.string.disc_summer)
    else -> stringResource(R.string.disc_fall)
}

/** One AniList entry as a poster card; [have] = it's in your library. */
@Composable
private fun DiscoverCard(i: DiscoverItem, have: Boolean, onOpen: () -> Unit, note: String = "", modifier: Modifier = Modifier.width(tvOr(132, 112))) {
    Column(modifier.focusRing(10.dp).clickable(onClick = onOpen)) {
        Box {
            Poster(i.cover, i.title, Modifier.fillMaxWidth().aspectRatio(2f / 3f), corner = 10)
            if (have) Pill(stringResource(R.string.disc_have), Modifier.align(Alignment.TopStart).padding(6.dp), color = AniColors.green)
        }
        Gap(6)
        Text(i.title, style = MaterialTheme.typography.bodySmall, color = AniColors.soft, maxLines = 2, overflow = TextOverflow.Ellipsis)
        val meta = note.ifEmpty { listOfNotNull(i.score?.let { "★ ${it / 10.0}" }, i.format.takeIf { it.isNotEmpty() }?.replace('_', ' ')).joinToString(" · ") }
        if (meta.isNotEmpty()) Text(meta, style = MaterialTheme.typography.labelSmall, color = AniColors.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun DiscRow(title: String, items: List<DiscoverItem>, owned: Map<String, Show>, onEntry: (String) -> Unit, onShow: (Show) -> Unit, note: @Composable (DiscoverItem) -> String = { "" }) {
    if (items.isEmpty()) return
    Kicker(title, Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 8.dp))
    TvLazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(items, key = { it.anilist }) { i ->
            val mine = owned[i.malId]
            DiscoverCard(i, mine != null, { if (mine != null) onShow(mine) else if (i.malId.isNotEmpty()) onEntry("mal:" + i.malId) }, note(i))
        }
    }
}

/** Home: this season's new anime and "Because you watched …", with a way into Discover. */
@Composable
fun DiscoverRows(repo: DiscoverRepo, lib: Library?, progress: Map<String, LocalProgress>, onEntry: (String) -> Unit, onShow: (Show) -> Unit, onMore: () -> Unit) {
    if (lib == null || lib.shows.none { it.kind == "anime" || it.malId != null }) return
    val (year, season) = remember { DiscoverQ.seasonOf(LocalDate.now()) }
    var now by remember { mutableStateOf<List<DiscoverItem>?>(null) }
    var forYou by remember { mutableStateOf<List<DiscoverItem>>(emptyList()) }
    LaunchedEffect(lib.generated) { now = repo.season(year, season) }
    LaunchedEffect(lib.generated, progress.size) { forYou = repo.forYou(lib, progress) }
    val owned = remember(lib) { lib.shows.filter { it.malId != null }.associateBy { it.malId!! } }
    val becauseWord = stringResource(R.string.disc_because_short)
    Column {
        DiscRow(stringResource(R.string.disc_season_kicker, seasonName(season), year), now.orEmpty().take(15), owned, onEntry, onShow)
        DiscRow(stringResource(R.string.disc_for_you), forYou.take(15), owned, onEntry, onShow) { i -> i.because.firstOrNull()?.let { "$becauseWord $it" }.orEmpty() }
        if (!now.isNullOrEmpty() || forYou.isNotEmpty()) {
            TextButton(onClick = onMore, modifier = Modifier.padding(start = 12.dp).focusRing(20.dp)) { Text(stringResource(R.string.disc_open)) }
        }
    }
}

/** The Discover page: any season, everything AniList recommends for you, and your year. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DiscoverScreen(repo: DiscoverRepo, lib: Library?, progress: Map<String, LocalProgress>, onEntry: (String) -> Unit, onShow: (Show) -> Unit, onBack: () -> Unit) {
    val start = remember { DiscoverQ.seasonOf(LocalDate.now()) }
    var step by rememberSaveable { mutableIntStateOf(0) }
    val (year, season) = DiscoverQ.neighbour(start.first, start.second, step)
    var list by remember { mutableStateOf<List<DiscoverItem>?>(null) }
    var loading by remember { mutableStateOf(true) }
    LaunchedEffect(year, season) { loading = true; list = repo.season(year, season); loading = false }
    var forYou by remember { mutableStateOf<List<DiscoverItem>>(emptyList()) }
    LaunchedEffect(lib?.generated) { forYou = lib?.let { repo.forYou(it, progress) }.orEmpty() }
    val owned = remember(lib) { lib?.shows.orEmpty().filter { it.malId != null }.associateBy { it.malId!! } }
    var reviewYear by rememberSaveable { mutableIntStateOf(LocalDate.now().year) }
    val review = remember(lib, progress, reviewYear) { lib?.let { YearReview.compute(it, progress, reviewYear) } }
    val becauseWord = stringResource(R.string.disc_because_short)
    var picking by remember { mutableStateOf(false) }
    if (picking) {
        SeasonPickerDialog(year, season, DiscoverQ.neighbour(start.first, start.second, 1), { seasonName(it) },
            onPick = { y, s -> step = seasonSteps(start, y to s).coerceAtMost(1); picking = false }, onDismiss = { picking = false })
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 28.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(modifier = Modifier.focusRing(24.dp), onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back), tint = AniColors.text)
                }
                Text(stringResource(R.string.disc_title), style = MaterialTheme.typography.headlineSmall, color = AniColors.text, modifier = Modifier.weight(1f))
            }
            Text(stringResource(R.string.disc_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted, modifier = Modifier.padding(horizontal = 20.dp))
        }
        item {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(modifier = Modifier.focusRing(24.dp), onClick = { step-- }) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = stringResource(R.string.disc_earlier), tint = AniColors.soft)
                }
                // 0.69.0 (ask 4): the season's name opens a picker, instead of stepping one season at a time
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    TextButton(modifier = Modifier.focusRing(20.dp), onClick = { picking = true }) {
                        Text(seasonName(season) + " " + year, style = MaterialTheme.typography.titleMedium, color = AniColors.acc)
                        Icon(Icons.Filled.ArrowDropDown, contentDescription = stringResource(R.string.tidy_pick_season), tint = AniColors.acc)
                    }
                }
                IconButton(modifier = Modifier.focusRing(24.dp), onClick = { step++ }, enabled = step < 1) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = stringResource(R.string.disc_later), tint = AniColors.soft)
                }
            }
        }
        item {
            val l = list
            when {
                loading -> CircularProgressIndicator(Modifier.padding(20.dp).size(22.dp), color = AniColors.acc, strokeWidth = 2.dp)
                l == null -> Text(stringResource(R.string.disc_offline), color = AniColors.muted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(20.dp))
                l.isEmpty() -> Text(stringResource(R.string.disc_empty), color = AniColors.muted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(20.dp))
                // 0.69.0 (ask 4): the cards share the whole width (a fixed card width left a gap on the right)
                else -> androidx.compose.foundation.layout.BoxWithConstraints(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                    val gap = 10.dp
                    val cols = ((maxWidth + gap) / (tvOr(132, 96) + gap)).toInt().coerceIn(2, 8)
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        for (rowItems in l.take(60).chunked(cols)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                                for (i in rowItems) {
                                    val mine = owned[i.malId]
                                    DiscoverCard(i, mine != null, { if (mine != null) onShow(mine) else if (i.malId.isNotEmpty()) onEntry("mal:" + i.malId) }, modifier = Modifier.weight(1f))
                                }
                                repeat(cols - rowItems.size) { androidx.compose.foundation.layout.Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
            }
        }
        item {
            DiscRow(stringResource(R.string.disc_for_you), forYou, owned, onEntry, onShow) { i -> i.because.firstOrNull()?.let { "$becauseWord $it" }.orEmpty() }
        }
        if (review != null) item { YearCard(review, { reviewYear-- }, if (reviewYear < LocalDate.now().year) ({ reviewYear++ }) else null, onShow) }
    }
}

/** Your year in anime: from this device's progress. */
@Composable
private fun YearCard(r: YearReview, onEarlier: () -> Unit, onLater: (() -> Unit)?, onShow: (Show) -> Unit) {
    Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 26.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Kicker(stringResource(R.string.disc_year_kicker, r.year), Modifier.weight(1f))
            IconButton(modifier = Modifier.focusRing(24.dp), onClick = onEarlier) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = stringResource(R.string.disc_earlier), tint = AniColors.soft)
            }
            IconButton(modifier = Modifier.focusRing(24.dp), onClick = { onLater?.invoke() }, enabled = onLater != null) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = stringResource(R.string.disc_later), tint = AniColors.soft)
            }
        }
        Card {
            if (r.episodes == 0) {
                Text(stringResource(R.string.disc_year_none), style = MaterialTheme.typography.bodyMedium, color = AniColors.muted)
                return@Card
            }
            Text(stringResource(R.string.disc_year_total, r.episodes, r.hours, r.days), style = MaterialTheme.typography.titleMedium, color = AniColors.text)
            Gap(4)
            val month = r.busiestMonth?.let { java.time.Month.of(it + 1).getDisplayName(java.time.format.TextStyle.FULL, androidx.compose.ui.platform.LocalConfiguration.current.locales[0]) }
            Text(listOfNotNull(month?.let { stringResource(R.string.disc_year_busiest, it) }, pluralStringResource(R.plurals.disc_year_run, r.longest, r.longest)).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            Gap(10)
            for ((i, t) in r.top.withIndex()) {
                Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).focusRing(8.dp, inset = true).clickable { onShow(t.show) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${i + 1}", style = MaterialTheme.typography.titleMedium, color = AniColors.acc, modifier = Modifier.width(26.dp))
                    Column(Modifier.weight(1f)) {
                        Text(t.show.title, style = MaterialTheme.typography.bodyMedium, color = AniColors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(pluralStringResource(R.plurals.episodes, t.episodes, t.episodes) + " · " + stringResource(R.string.disc_hours, t.hours) +
                            if (t.finished) " · " + stringResource(R.string.disc_finished) else "", style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                    }
                }
            }
        }
    }
}

/** A show's characters with their Japanese voices, the staff and the trailer (YouTube). */
@Composable
fun PeopleBox(show: Show, repo: DiscoverRepo, modifier: Modifier = Modifier) {
    val mal = show.malId ?: return
    var people by remember(mal) { mutableStateOf<ShowPeople?>(null) }
    var loaded by remember(mal) { mutableStateOf(false) }
    LaunchedEffect(mal) { people = repo.people(mal); loaded = true }
    val p = people
    if (!loaded || p == null || (p.characters.isEmpty() && p.trailer == null)) return
    val ctx = LocalContext.current
    val cantOpen = stringResource(R.string.ww_cant_open, "YouTube")
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Kicker(stringResource(R.string.disc_cast), Modifier.weight(1f))
            p.trailer?.let { id ->
                TextButton(modifier = Modifier.focusRing(20.dp), onClick = {
                    if (!io.github.patschgoo.anibox.watch.OpenService.open(ctx, "YouTube", "https://www.youtube.com/watch?v=$id", direct = true))
                        android.widget.Toast.makeText(ctx, cantOpen, android.widget.Toast.LENGTH_SHORT).show()
                }) { Text("▶ " + stringResource(R.string.disc_trailer)) }
            }
        }
        if (p.characters.isNotEmpty()) {
            TvLazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 6.dp)) {
                items(p.characters) { c ->
                    Column(Modifier.width(tvOr(104, 88)).focusRing(10.dp).clickable { }, horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(tvOr(72, 64)).clip(CircleShape).background(AniColors.s2).border(1.dp, AniColors.line2, CircleShape)) {
                            NetImage(c.image, Modifier.fillMaxSize(), stripes = false)
                        }
                        Gap(4)
                        Text(c.name, style = MaterialTheme.typography.labelMedium, color = AniColors.text, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        if (c.actor.isNotEmpty()) Text(c.actor, style = MaterialTheme.typography.labelSmall, color = AniColors.muted, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                }
            }
        }
        if (p.staff.isNotEmpty()) {
            Text(p.staff.take(5).joinToString(" · ") { (n, r) -> if (r.isNotEmpty()) "$n ($r)" else n }, style = MaterialTheme.typography.bodySmall, color = AniColors.muted, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The franchise in watch order: what you have and have watched, and what comes next. Replaces "Not on your drives". */
@Composable
fun WatchOrderBox(show: Show, lib: Library, progress: Map<String, LocalProgress>, repo: ExtrasRepo, onShow: (Show) -> Unit, onEntry: (String) -> Unit, modifier: Modifier = Modifier) {
    WatchOrderBoxFor(show.malId ?: return, lib, progress, repo, onShow, onEntry, modifier)
}

/**
 * 0.69.0 (map I62, the user's tidy-up): "Belongs to it" (the franchise as posters, ask 5) on top, then what comes
 * next; the whole watch order (idea E) opens under it. Also on pages of entries that aren't on your drives.
 */
@Composable
fun WatchOrderBoxFor(mal: String, lib: Library, progress: Map<String, LocalProgress>, repo: ExtrasRepo, onShow: (Show) -> Unit, onEntry: (String) -> Unit, modifier: Modifier = Modifier) {
    var order by remember(mal) { mutableStateOf<List<OrderEntry>?>(null) }
    var loaded by remember(mal) { mutableStateOf(false) }
    LaunchedEffect(mal, lib.generated, progress.size) { order = repo.orderFor(lib, mal, progress); loaded = true }
    val o = order
    if (loaded && (o == null || o.count { !it.short } < 2)) return
    var all by rememberSaveable(mal) { mutableStateOf(false) }
    var listOpen by rememberSaveable(mal) { mutableStateOf(false) }
    Box(modifier) {
        Column {
            if (o == null) {
                Kicker(stringResource(R.string.tidy_related))
                Gap(8)
                CircularProgressIndicator(Modifier.size(18.dp), color = AniColors.acc, strokeWidth = 2.dp)
                return@Column
            }
            RelatedRow(o, lib, mal, onShow, onEntry)
            val next = remember(o, mal) { WatchOrder.next(o, mal) }
            if (next != null) {
                Gap(6)
                Text(stringResource(if (next.second) R.string.disc_order_next else R.string.disc_order_before, next.first.title),
                    style = MaterialTheme.typography.bodyMedium, color = AniColors.acc)
            }
            val list = o.filter { !it.short }
            TextButton(onClick = { listOpen = !listOpen }, modifier = Modifier.focusRing(20.dp)) {
                Text(if (listOpen) stringResource(R.string.tidy_order_hide) else stringResource(R.string.tidy_order_show, list.size))
            }
            if (!listOpen) return@Column
        Card {
            Kicker(stringResource(R.string.disc_order_kicker))
            Gap(6)
            val shown = if (all || list.size <= 8) list else {
                val at = list.indexOfFirst { it.malId == mal }.coerceAtLeast(0)
                list.drop((at - 3).coerceAtLeast(0)).take(8)
            }
            for (e in shown) {
                val here = e.malId == mal
                val mine = lib.show(e.show)
                val state = when (e.watch) {
                    "watched" -> stringResource(R.string.disc_order_watched)
                    "partly" -> stringResource(R.string.disc_order_partly)
                    "unwatched" -> stringResource(R.string.disc_order_unwatched)
                    else -> stringResource(R.string.disc_order_missing)
                }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(8.dp)).background(if (here) AniColors.s2 else AniColors.s1)
                        .focusRing(8.dp, inset = true).clickable(enabled = !here) { if (mine != null) onShow(mine) else onEntry("mal:" + e.malId) }
                        .padding(horizontal = 6.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(e.step.toString(), style = MaterialTheme.typography.titleSmall, color = if (e.watch == "watched") AniColors.green else AniColors.acc, modifier = Modifier.width(28.dp))
                    Column(Modifier.weight(1f)) {
                        Text(e.title, style = MaterialTheme.typography.bodyMedium, color = if (e.watch.isEmpty()) AniColors.muted else AniColors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(listOfNotNull(e.type.takeIf { it.isNotEmpty() }, e.year?.toString(), if (e.optional) stringResource(R.string.disc_order_optional) else null, state).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                    }
                }
            }
            if (!all && list.size > 8) TextButton(onClick = { all = true }, modifier = Modifier.focusRing(20.dp)) { Text(stringResource(R.string.disc_order_all, list.size)) }
        }
        }
    }
}
