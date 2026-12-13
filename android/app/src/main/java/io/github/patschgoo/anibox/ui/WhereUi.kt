package io.github.patschgoo.anibox.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.data.WatchRepo
import io.github.patschgoo.anibox.data.WhereBox
import io.github.patschgoo.anibox.data.WhereEntry
import io.github.patschgoo.anibox.sync.Library
import io.github.patschgoo.anibox.sync.Show
import io.github.patschgoo.anibox.watch.OpenService
import io.github.patschgoo.anibox.watch.Provider
import io.github.patschgoo.anibox.watch.WatchRow
import io.github.patschgoo.anibox.watch.Where
import kotlinx.coroutines.launch

/** "Included", "Free with ads", "Rent" … for TMDB's kinds of offer. */
@Composable
private fun offerWord(kind: String): String = when (kind) {
    "flatrate" -> stringResource(R.string.ww_kind_flatrate)
    "free" -> stringResource(R.string.ww_kind_free)
    "ads" -> stringResource(R.string.ww_kind_ads)
    "rent" -> stringResource(R.string.ww_kind_rent)
    "buy" -> stringResource(R.string.ww_kind_buy)
    else -> kind
}

@Composable
private fun countryName(code: String): String =
    remember(code) { runCatching { java.util.Locale.Builder().setRegion(code).build().displayCountry }.getOrNull()?.ifEmpty { null } ?: code }

// -- Settings --------------------------------------------------------------------------------------------------

/** Settings card: on/off, your country, your services, only mine, rent/buy, and the TMDB key from your phone. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WhereCard(repo: WatchRepo) {
    val s by repo.state.collectAsState()
    var services by remember { mutableStateOf<List<Provider>?>(null) }
    var regions by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var picking by remember { mutableStateOf(false) }
    var showAll by remember { mutableStateOf(false) }
    LaunchedEffect(s.hasKey, s.country, s.on) {
        if (s.hasKey && s.on) services = repo.services(s.country)
    }
    Card {
        Kicker(stringResource(R.string.ww_kicker))
        Gap(6)
        Text(stringResource(R.string.ww_intro), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        Gap(8)
        WhereSwitch(stringResource(R.string.ww_on), stringResource(R.string.ww_on_note), s.on) { repo.setOn(it) }
        if (s.fromPc) {
            Gap(4)
            Text(stringResource(R.string.ww_from_pc), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
        } else if (s.pcHasPicks) {
            Gap(4)
            QuietButton(stringResource(R.string.ww_back_to_pc)) { repo.backToPc() }
        }
        Gap(8)
        Text(
            if (s.hasKey) stringResource(R.string.ww_key_set) else stringResource(R.string.ww_key_none),
            style = MaterialTheme.typography.bodyMedium, color = if (s.hasKey) AniColors.green else AniColors.orange,
        )
        Gap(6)
        Row {
            PrimaryButton(stringResource(if (s.hasKey) R.string.ww_key_change else R.string.ww_key_set_up)) { repo.startPage() }
            if (s.hasKey) {
                HGap(10)
                AskFirstButton(stringResource(R.string.ww_key_forget), stringResource(R.string.ask_keys_title), stringResource(R.string.ask_ww_key_text)) { repo.forgetKey() }
            }
        }
        if (s.pageError.isNotEmpty()) {
            Gap(6)
            Text(s.pageError, style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
        }
        if (!s.on || !s.hasKey) return@Card
        Gap(12)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.ww_country, countryName(s.country)), style = MaterialTheme.typography.titleSmall, color = AniColors.text, modifier = Modifier.weight(1f))
            QuietButton(stringResource(R.string.ww_country_change)) { picking = true }
        }
        if (s.ownCountry.isEmpty()) Text(stringResource(R.string.ww_country_device), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        Gap(10)
        Text(stringResource(R.string.ww_services, s.mine.size), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
        Text(stringResource(R.string.ww_services_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        Gap(6)
        val list = services
        if (list == null) {
            CircularProgressIndicator(Modifier.size(18.dp), color = AniColors.acc, strokeWidth = 2.dp)
        } else if (list.isEmpty()) {
            Text(stringResource(R.string.ww_services_none), style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
        } else {
            val shown = if (showAll) list else (list.filter { it.id in s.mine } + list.filter { it.id !in s.mine }.take(24))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (p in shown) {
                    WhereChip(p.name, p.id in s.mine) { repo.setService(p.id, p.id !in s.mine) }
                }
            }
            if (!showAll && list.size > shown.size) {
                Gap(4)
                QuietButton(pluralStringResource(R.plurals.ww_more_services, list.size - shown.size, list.size - shown.size)) { showAll = true }
            }
        }
        Gap(10)
        WhereSwitch(stringResource(R.string.ww_only_mine), stringResource(R.string.ww_only_mine_note), s.wantsOnlyMine) { repo.setOnlyMine(it) }
        WhereSwitch(stringResource(R.string.ww_paid), stringResource(R.string.ww_paid_note), s.paid) { repo.setPaid(it) }
        if (s.job.isNotEmpty()) {
            Gap(6)
            Text(s.job, style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
        }
        Gap(8)
        Text(stringResource(R.string.ww_credit) + " " + stringResource(R.string.ww_attribution), style = MaterialTheme.typography.labelSmall, color = AniColors.muted)
    }
    if (picking) {
        LaunchedEffect(Unit) { regions = repo.regions() }
        DialogBox({ picking = false }) {
            Text(stringResource(R.string.ww_country_pick), style = MaterialTheme.typography.titleLarge, color = AniColors.text)
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                item {
                    WhereListRow(stringResource(R.string.ww_country_auto, countryName(LocalLocale.current.platformLocale.country.ifEmpty { "US" })), s.ownCountry.isEmpty(), Modifier.firstFocus(LocalTv.current && s.ownCountry.isEmpty())) {
                        repo.setCountry(""); picking = false
                    }
                }
                items(regions, key = { it.first }) { (code, name) ->
                    WhereListRow(name, code == s.ownCountry, Modifier.firstFocus(LocalTv.current && code == s.ownCountry)) { repo.setCountry(code); picking = false }
                }
            }
            QuietButton(stringResource(R.string.common_close)) { picking = false }
        }
    }
    if (s.pageUrl.isNotEmpty()) {
        DialogBox({ repo.stopPage() }) {
            Text(stringResource(R.string.ww_kicker), style = MaterialTheme.typography.titleLarge, color = AniColors.text)
            if (s.pageDone) {
                Text(stringResource(R.string.subs_qr_done), style = MaterialTheme.typography.bodyMedium, color = AniColors.green)
            } else {
                Box(Modifier.background(Color.White).padding(12.dp)) { QrImage(s.pageUrl, Modifier.size(220.dp)) }
                Text(stringResource(R.string.ww_qr_note), style = MaterialTheme.typography.bodyMedium, color = AniColors.soft)
                Text(s.pageUrl, style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            }
            PrimaryButton(stringResource(R.string.common_close), Modifier.firstFocus(true)) { repo.stopPage() }
        }
    }
}

@Composable
private fun WhereSwitch(title: String, note: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing(8.dp, inset = true).clickable { onChange(!on) }, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = AniColors.text)
            if (note.isNotEmpty()) Text(note, style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        }
        HGap(12)
        Switch(checked = on, onCheckedChange = null, colors = SwitchDefaults.colors(checkedTrackColor = AniColors.acc, checkedThumbColor = AniColors.on))
    }
}

@Composable
private fun WhereListRow(text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Text(
        (if (selected) "✓ " else "") + text, style = MaterialTheme.typography.bodyLarge, color = if (selected) AniColors.acc else AniColors.text,
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing(8.dp, inset = true).clickable(onClick = onClick).padding(vertical = 12.dp, horizontal = 8.dp),
    )
}

@Composable
private fun WhereChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected, onClick = onClick, modifier = Modifier.focusRing(8.dp),
        label = { Text(label, maxLines = 1) },
        colors = FilterChipDefaults.filterChipColors(
            containerColor = AniColors.s1, labelColor = AniColors.soft, selectedContainerColor = AniColors.s2, selectedLabelColor = AniColors.acc,
        ),
        border = FilterChipDefaults.filterChipBorder(enabled = true, selected = selected, borderColor = AniColors.line2, selectedBorderColor = AniColors.acc.copy(alpha = 0.6f)),
    )
}

// -- the box (show page and entry page) -----------------------------------------------------------------------

/** The buttons of one show or entry: a row per service, yours first. OK opens the service's app (or page). */
@Composable
private fun WhereRows(box: WhereBox, country: String, onlyMine: Boolean, picked: Int) {
    val context = LocalContext.current
    var note by remember { mutableStateOf("") }
    if (box.rows.isEmpty()) {
        Text(
            when {
                box.error.isNotEmpty() -> box.error
                box.paidOnly -> stringResource(R.string.ww_paid_only)
                box.state == "unknown" -> stringResource(R.string.ww_unknown)
                onlyMine && box.hidden > 0 -> pluralStringResource(R.plurals.ww_only_others, box.hidden, box.hidden)
                onlyMine && picked > 0 -> stringResource(R.string.ww_nothing_mine, countryName(country))
                else -> stringResource(R.string.ww_nothing, countryName(country))
            },
            style = MaterialTheme.typography.bodySmall, color = AniColors.soft,
        )
    }
    for (r in box.rows) {
        val cant = stringResource(R.string.ww_cant_open, r.name)
        ServiceRow(r) { if (!OpenService.open(context, r.name, r.url, r.direct)) note = cant }
    }
    if (box.rows.isNotEmpty() && onlyMine && box.hidden > 0) {
        Text(pluralStringResource(R.plurals.ww_hidden, box.hidden, box.hidden), style = MaterialTheme.typography.labelSmall, color = AniColors.muted)
    }
    if (box.others.isNotEmpty()) {
        Gap(6)
        Text(stringResource(R.string.ww_others), style = MaterialTheme.typography.labelSmall, color = AniColors.muted)
        for (o in box.others) {
            val cant = stringResource(R.string.ww_cant_open, o.site)
            Text(
                o.site + if (o.lang.isNotEmpty()) " · ${o.lang}" else "", style = MaterialTheme.typography.bodyMedium, color = AniColors.acc,
                modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).focusRing(8.dp, inset = true)
                    .clickable { if (!OpenService.open(context, o.site, o.url, true)) note = cant }.padding(vertical = 10.dp),
            )
        }
    }
    if (note.isNotEmpty()) Text(note, style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
    Gap(6)
    Text(stringResource(R.string.ww_credit), style = MaterialTheme.typography.labelSmall, color = AniColors.muted)
}

@Composable
private fun ServiceRow(r: WatchRow, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).focusRing(10.dp, inset = true).clip(RoundedCornerShape(10.dp)).clickable(onClick = onOpen).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val logo = Where.logoUrl(r.logo)
        if (logo.isNotEmpty()) NetImage(logo, Modifier.size(36.dp).clip(RoundedCornerShape(8.dp)), stripes = false)
        else Box(Modifier.size(36.dp).clip(RoundedCornerShape(8.dp)).background(AniColors.s2))
        HGap(12)
        Column(Modifier.weight(1f)) {
            Text(r.name + if (r.mine) " ★" else "", style = MaterialTheme.typography.titleSmall, color = AniColors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(r.kinds.map { offerWord(it) }.joinToString(" · ") + (if (r.lang.isNotEmpty()) " · ${r.lang}" else "") +
                if (r.note == "official") " · " + stringResource(R.string.ww_official) else "",
                style = MaterialTheme.typography.bodySmall, color = AniColors.muted, maxLines = 1)
        }
        Text(stringResource(R.string.ww_open), style = MaterialTheme.typography.labelLarge, color = AniColors.acc)
    }
}

/** Show page: where this show streams in your country, and the episodes that aren't on your drives. */
@Composable
fun WhereShowBox(show: Show, repo: WatchRepo, modifier: Modifier = Modifier) {
    val s by repo.state.collectAsState()
    if (!s.ready) return
    var box by remember(show.id) { mutableStateOf<WhereBox?>(null) }
    var note by remember(show.id) { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    LaunchedEffect(show.id, s.country, s.mine, s.onlyMine, s.paid) { box = repo.forShow(show) }
    Box(modifier) {
        Card {
            Kicker(stringResource(R.string.ww_box_kicker, countryName(s.country)))
            Gap(6)
            val b = box
            if (b == null) {
                CircularProgressIndicator(Modifier.size(18.dp), color = AniColors.acc, strokeWidth = 2.dp)
                return@Card
            }
            WhereRows(b, s.country, s.onlyMine, s.mine.size)
            b.missing?.let { m ->
                Gap(10)
                Text(stringResource(R.string.ww_missing, m.text, m.total), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
                val context = LocalContext.current
                m.episode?.let { e ->
                    Text(
                        stringResource(R.string.ww_missing_stream, m.first, e.site), style = MaterialTheme.typography.bodyMedium, color = AniColors.acc,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).focusRing(8.dp, inset = true)
                            .clickable { OpenService.open(context, e.site, e.url, true) }.padding(vertical = 10.dp),
                    )
                }
                val signed = repo.listsSignedIn()
                if (signed && show.malId != null) {
                    QuietButton(stringResource(R.string.ww_elsewhere, m.upto)) {
                        scope.launch { note = repo.watchedElsewhere(show, m.upto, m.total) }
                    }
                }
                if (note.isNotEmpty()) Text(note, style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
            }
        }
    }
}

// -- Home --------------------------------------------------------------------------------------------------------

/** Home: what arrived on your services (from your Plan to watch and What's missing). */
@Composable
fun WhereNewsBlock(repo: WatchRepo, lib: Library?, onOpen: (String) -> Unit) {
    val s by repo.state.collectAsState()
    if (!s.ready) return
    LaunchedEffect(lib?.generated, s.ready) { repo.usePcPrefs(lib); repo.fillSoon(lib) }
    val items = remember(s.version, s.country, s.mine) { repo.arrivals() }
    if (items.isEmpty()) return
    val scope = rememberCoroutineScope()
    Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp)) {
        Kicker(stringResource(R.string.ww_news_kicker))
        Gap(6)
        for (a in items.take(6)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).focusRing(8.dp, inset = true).clickable { onOpen(a.thing) }.padding(vertical = 6.dp)) {
                    Text(a.title, style = MaterialTheme.typography.titleSmall, color = AniColors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(stringResource(R.string.ww_news_now_on, a.name), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
                }
                QuietButton(stringResource(R.string.ww_news_hide)) { scope.launch { repo.hideArrival(a.thing, a.service) } }
            }
        }
        Text(stringResource(R.string.ww_credit), style = MaterialTheme.typography.labelSmall, color = AniColors.muted)
    }
}

// -- search results that aren't in your library ------------------------------------------------------------

/** Under the Library's search: anime from the title list on this device, series and films from TMDB. */
@Composable
fun WhereSearchBlock(query: String, lib: Library?, repo: WatchRepo, onOpen: (String) -> Unit, onTitles: (suspend () -> Unit)? = null) {
    val s by repo.state.collectAsState()
    var res by remember { mutableStateOf<WatchRepo.SearchResult?>(null) }
    var reload by remember { mutableStateOf(0) }
    var fetching by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(query, s.ready, reload) {
        res = null
        if (query.trim().length < 2) return@LaunchedEffect
        kotlinx.coroutines.delay(450) // wait until typing stops
        res = repo.search(query, lib)
    }
    val r = res ?: return
    if (r.anime.isEmpty() && r.other.isEmpty() && !r.needsTitles && r.error.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Kicker(stringResource(R.string.ww_search_kicker))
        Gap(4)
        if (!s.ready) Text(stringResource(R.string.ww_search_off), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        if (r.needsTitles) {
            Text(stringResource(R.string.ww_search_titles), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            if (fetching) CircularProgressIndicator(Modifier.size(18.dp), color = AniColors.acc, strokeWidth = 2.dp)
            else onTitles?.let { get -> QuietButton(stringResource(R.string.ww_search_titles_get)) { scope.launch { fetching = true; try { get() } finally { fetching = false; reload++ } } } }
        }
        for (e in r.anime) {
            HitRow(e.title, listOfNotNull(e.type.ifEmpty { null }, e.year?.toString()).joinToString(" · "), e.picture) { onOpen("mal:" + e.id) }
        }
        for (h in r.other) {
            HitRow(h.title, listOfNotNull(stringResource(if (h.kind == "tv") R.string.kind_series else R.string.ww_film), h.year?.toString()).joinToString(" · "),
                Where.posterUrl(h.poster)) { onOpen("${h.kind}:${h.id}") }
        }
        if (r.error.isNotEmpty()) Text(r.error, style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
    }
}

@Composable
private fun HitRow(title: String, meta: String, poster: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).focusRing(8.dp, inset = true).clickable(onClick = onClick).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        NetImage(poster, Modifier.width(40.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp)))
        HGap(12)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = AniColors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (meta.isNotEmpty()) Text(meta, style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        }
    }
}

// -- an entry that isn't in your library -------------------------------------------------------------------

/** A page for a search result or "Now on …": poster, facts, description, where it streams, Add to Plan to watch. */
@Composable
fun WhereEntryScreen(
    thing: String, lib: Library?, repo: WatchRepo, onBack: () -> Unit, onShow: (Show) -> Unit,
    /** 0.69.0 (ask 5): under the description for an anime (its MyAnimeList number): "Belongs to it". */
    related: @Composable (String) -> Unit = {},
) {
    val s by repo.state.collectAsState()
    var data by remember(thing) { mutableStateOf<Pair<WhereEntry, WhereBox>?>(null) }
    var loaded by remember(thing) { mutableStateOf(false) }
    var note by remember(thing) { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    LaunchedEffect(thing, s.country, s.mine, s.onlyMine, s.paid) { data = repo.entry(thing, lib); loaded = true }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp)) {
        QuietButton("← " + stringResource(R.string.ww_back), Modifier.firstFocus(LocalTv.current && loaded && data == null)) { onBack() }
        Gap(8)
        val d = data
        if (d == null) {
            if (loaded) Text(stringResource(R.string.ww_entry_gone), style = MaterialTheme.typography.bodyMedium, color = AniColors.soft)
            else CircularProgressIndicator(Modifier.size(22.dp), color = AniColors.acc, strokeWidth = 2.dp)
            return@Column
        }
        val (e, box) = d
        Row {
            NetImage(e.poster, Modifier.width(120.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(10.dp)))
            HGap(16)
            Column(Modifier.weight(1f)) {
                Text(e.title, style = MaterialTheme.typography.headlineSmall, color = AniColors.text)
                val facts = listOfNotNull(
                    when (e.type.uppercase()) { "SERIES" -> stringResource(R.string.kind_series); "MOVIE" -> stringResource(R.string.ww_film); "" -> null; else -> e.type },
                    e.year?.toString(), e.episodes?.takeIf { it > 1 }?.let { pluralStringResource(R.plurals.episodes, it, it) },
                )
                Text(facts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                if (e.genres.isNotEmpty()) Text(e.genres.take(5).joinToString(", "), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
                // 0.69.0 (ask 2): AniList and MyAnimeList for anime pages too
                if (e.mal.isNotEmpty()) {
                    Gap(8)
                    SiteButtons(e.mal, null, e.title)
                }
                Gap(8)
                lib?.show(e.show)?.let { owned ->
                    PrimaryButton(stringResource(R.string.ww_in_library), Modifier.firstFocus(LocalTv.current)) { onShow(owned) }
                } ?: run {
                    if (e.mal.isNotEmpty() && repo.listsSignedIn()) {
                        PrimaryButton(stringResource(R.string.ww_plan), Modifier.firstFocus(LocalTv.current)) {
                            scope.launch { note = repo.addToPlan(e.mal, e.title) }
                        }
                    }
                }
                if (note.isNotEmpty()) Text(note, style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
            }
        }
        if (e.description.isNotEmpty()) {
            Gap(12)
            Text(e.description, style = MaterialTheme.typography.bodyMedium, color = AniColors.soft, maxLines = 12, overflow = TextOverflow.Ellipsis)
        }
        if (e.mal.isNotEmpty()) {
            Gap(14)
            related(e.mal)
        }
        Gap(14)
        Card {
            Kicker(stringResource(R.string.ww_box_kicker, countryName(s.country)))
            Gap(6)
            if (!s.ready) Text(stringResource(R.string.ww_search_off), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            else WhereRows(box, s.country, s.onlyMine, s.mine.size)
        }
        if (s.ready) {
            Gap(6)
            Text(stringResource(R.string.ww_attribution), style = MaterialTheme.typography.labelSmall, color = AniColors.muted)
        }
    }
}
