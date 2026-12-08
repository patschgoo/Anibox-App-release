package io.github.patschgoo.anibox.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.filled.Check
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.ui.window.Dialog
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.library.Browse
import io.github.patschgoo.anibox.library.Kind
import io.github.patschgoo.anibox.library.Sort
import io.github.patschgoo.anibox.library.LangFilter
import io.github.patschgoo.anibox.library.WatchState
import androidx.compose.material.icons.filled.FilterList
import io.github.patschgoo.anibox.sync.Library
import io.github.patschgoo.anibox.sync.LocalProgress
import io.github.patschgoo.anibox.sync.Show

/** What the Library page shows; kept by the caller so it survives switching tabs. */
data class LibraryFilter(
    val kind: Kind? = null,
    val atype: String = "",
    val library: String = "",
    val query: String = "",
    val sort: Sort = Sort.TITLE,
    val state: WatchState = WatchState.ALL,
    val lang: LangFilter = LangFilter.NONE,
    /** Where to watch: "" = any, "mine" = on one of your services, "any" = on any service. */
    val ww: String = "",
    /** A collection's id ("" = all shows). */
    val collection: String = "",
    /** 0.36.0: only shows with an episode whose device answers now. */
    val playsNow: Boolean = false,
    /** 0.69.0 (ask 7): only shows with files on this device ("" = all devices). */
    val device: String = "",
    /** 0.69.0 (idea A): only shows of this genre ("" = all). */
    val genre: String = "",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    library: Library?,
    progress: Map<String, LocalProgress>,
    filter: LibraryFilter,
    onFilter: (LibraryFilter) -> Unit,
    onShow: (Show) -> Unit,
    syncing: Boolean = false,
    onSync: () -> Unit = {},
    /** Goes up each time the TV menu's Search is pressed: the search box opens and takes the focus. */
    searchAsk: Int = 0,
    /** Where to watch per show id: (on one of your services, on any service); empty = the filter isn't offered. */
    where: Map<String, Pair<Boolean, Boolean>> = emptyMap(),
    /** Under the search results: what isn't in your library (Where to watch). */
    searchMore: @Composable (String) -> Unit = {},
    /** Picking shows (phone only, 0.30.0): null = not offered. */
    selection: SelectionActions? = null,
    kids: List<io.github.patschgoo.anibox.sync.ProfileInfo> = emptyList(),
    subLangs: List<String> = emptyList(),
    /** Rename, pin or delete the hand-made collection the filter shows. */
    collectionTools: @Composable (io.github.patschgoo.anibox.sync.CollectionInfo) -> Unit = {},
    /** Surprise me (map A29): the dice button; null hides it. */
    onSurprise: (() -> Unit)? = null,
    /** 0.36.0: true when a show has an episode that plays now; null hides the "Plays now" filter. */
    playsNow: ((Show) -> Boolean)? = null,
    /** 0.69.0 (ask 7): the devices each show's files are on, by show id; the row shows when there are two or more. */
    devices: Map<String, Set<String>> = emptyMap(),
    /** 0.79.0: the show opened last; back from its page the grid shows it and the remote's focus is on it (TV). */
    focusShow: String? = null,
) {
    val all = library?.shows.orEmpty()
    val kinds = remember(all) { Browse.kinds(all) }
    // 0.69.0 (ask 6): no kind picked = All (every library type at once)
    val kind = filter.kind?.takeIf { it in kinds }
    val deviceNames = remember(devices) { devices.values.flatten().distinct().sorted() }
    val device = filter.device.takeIf { it in deviceNames }.orEmpty()
    val genre = filter.genre
    val inKind = remember(all, kind) { all.filter { kind == null || Browse.kindOf(it) == kind } }
    val libs = remember(inKind) { inKind.map { it.library }.distinct().sorted() }
    val lib = filter.library.takeIf { it in libs } ?: ""
    val inLib = remember(inKind, lib) { if (lib.isEmpty()) inKind else inKind.filter { it.library == lib } }
    val types = remember(inLib, kind) { if (kind == Kind.ANIME) Browse.animeTypes(inLib) else emptyList() }
    val atype = filter.atype.takeIf { t -> types.any { it.first == t } } ?: ""
    val langs = remember(inLib) { Browse.langFilters(inLib) }
    val lang = filter.lang.takeIf { it in langs } ?: LangFilter.NONE
    val ww = filter.ww.takeIf { where.isNotEmpty() }.orEmpty()
    val cols = library?.collections.orEmpty()
    val col = cols.firstOrNull { it.id == filter.collection }
    val now = filter.playsNow && playsNow != null
    val shown = remember(inLib, kind, atype, filter.query, filter.sort, filter.state, lang, progress, ww, where, col, now, playsNow, device, devices, genre) {
        Browse.sort(Browse.filter(inLib, kind, atype, filter.query, filter.state, lang, progress), filter.sort, progress, kind)
            .filter { s -> when (ww) { "mine" -> where[s.id]?.first == true; "any" -> where[s.id]?.second == true; else -> true } }
            .filter { s -> col == null || s.id in col.shows }
            .filter { s -> !now || playsNow?.invoke(s) != false }
            .filter { s -> device.isEmpty() || device in devices[s.id].orEmpty() }
            .filter { s -> genre.isEmpty() || s.genres.any { it.equals(genre, ignoreCase = true) } }
    }
    var picked by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val pickedSet = picked.toSet()
    var sheetOpen by remember { mutableStateOf(false) }
    val canPick = selection != null && !LocalTv.current && library != null
    androidx.activity.compose.BackHandler(enabled = picked.isNotEmpty()) { picked = emptyList() }
    var filterOpen by remember { mutableStateOf(false) }
    val tv = LocalTv.current
    var searching by rememberSaveable { mutableStateOf(filter.query.isNotEmpty()) }
    val searchFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    androidx.compose.runtime.LaunchedEffect(searchAsk) {
        if (searchAsk > 0) {
            searching = true
            kotlinx.coroutines.delay(150)
            runCatching { searchFocus.requestFocus() }
        }
    }

    Box(Modifier.fillMaxSize()) {
    PhonePullToRefresh(refreshing = syncing, onRefresh = onSync, modifier = Modifier.fillMaxSize()) {
    // 0.79.0: back from a show page the grid starts at that show again instead of the top
    val target = remember(shown, focusShow) { shown.indexOfFirst { it.id == focusShow }.takeIf { it >= 0 } ?: 0 }
    val gridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState(if (target > 0) target + 1 else 0)
    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Adaptive(minSize = 108.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = if (picked.isNotEmpty()) 96.dp else 24.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column {
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.tab_library), style = MaterialTheme.typography.headlineMedium, color = AniColors.text, modifier = Modifier.weight(1f))
                    if (onSurprise != null && all.isNotEmpty()) SurpriseButton(onSurprise)
                    HelpButton("library")
                    IconButton(modifier = Modifier.focusRing(24.dp), onClick = { searching = !searching; if (!searching) onFilter(filter.copy(query = "")) }) {
                        Icon(if (searching) Icons.Filled.Close else Icons.Filled.Search, contentDescription = stringResource(R.string.lib_search))
                    }
                }
                if (searching) {
                    val ctx = androidx.compose.ui.platform.LocalContext.current
                    val canSpeak = remember { VoiceSearch.available(ctx) }
                    val speak = androidx.activity.compose.rememberLauncherForActivityResult(
                        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
                    ) { r -> VoiceSearch.text(r.data)?.let { onFilter(filter.copy(query = it)) } }
                    OutlinedTextField(
                        trailingIcon = if (canSpeak) { {
                            IconButton(modifier = Modifier.focusRing(24.dp), onClick = { runCatching { speak.launch(VoiceSearch.intent(ctx)) } }) {
                                Icon(Icons.Filled.Mic, contentDescription = stringResource(R.string.voice_search))
                            }
                        } } else null,
                        value = filter.query,
                        onValueChange = { onFilter(filter.copy(query = it)) },
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 4.dp).focusRequester(searchFocus),
                        placeholder = { Text(stringResource(R.string.lib_search_hint)) },
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        colors = fieldColors(),
                    )
                }
                // One row: the kinds, then one Filter chip for everything else (type, watched, language, sorting).
                val active = listOf(lib.isNotEmpty(), atype.isNotEmpty(), filter.state != WatchState.ALL, lang != LangFilter.NONE, ww.isNotEmpty(), col != null).count { it }
                TvLazyRow(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (kinds.size > 1) {
                        item { Chip(stringResource(R.string.tidy_all), kind == null) { onFilter(filter.copy(kind = null, atype = "", library = "")) } }
                        items(kinds) { k ->
                            Chip(kindName(k), k == kind) { onFilter(filter.copy(kind = k, atype = "", library = "")) }
                        }
                    }
                    item {
                        Chip(
                            if (active > 0) stringResource(R.string.lib_filter_n, active) else stringResource(R.string.lib_filter),
                            active > 0,
                            icon = Icons.Filled.FilterList,
                        ) { filterOpen = true }
                    }
                }
                // 0.69.0 (ask 7): which device the files are on (Shield, phone, PC …)
                if (deviceNames.size > 1) {
                    TvLazyRow(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item { Chip(stringResource(R.string.tidy_all_devices), device.isEmpty()) { onFilter(filter.copy(device = "")) } }
                        items(deviceNames) { d -> Chip(d, d == device, icon = Icons.Filled.Devices) { onFilter(filter.copy(device = if (d == device) "" else d)) } }
                    }
                }
                // 0.69.0 (idea B): started / not started / watched, one tap (the Filter panel has them too)
                TvLazyRow(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val states = listOf(
                        WatchState.WATCHING to R.string.lib_state_watching,
                        WatchState.NOT_STARTED to R.string.lib_state_not_started,
                        WatchState.WATCHED to R.string.lib_state_watched,
                    )
                    items(states) { (st, label) ->
                        Chip(stringResource(label), filter.state == st) { onFilter(filter.copy(state = if (filter.state == st) WatchState.ALL else st)) }
                    }
                    if (genre.isNotEmpty()) item {
                        Chip(stringResource(R.string.tidy_genre, genre), true, icon = Icons.Filled.Close) { onFilter(filter.copy(genre = "")) }
                    }
                }
                Text(
                    pluralStringResource(R.plurals.shows, shown.size, shown.size) + " · " + sortLabel(filter.sort),
                    style = MaterialTheme.typography.bodySmall,
                    color = AniColors.muted,
                    modifier = Modifier.padding(top = 6.dp),
                )
                if (col != null) {
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(col.name, style = MaterialTheme.typography.titleSmall, color = AniColors.acc, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (col.byHand && canPick) collectionTools(col)
                    }
                }
                if (canPick && picked.isEmpty() && shown.isNotEmpty()) {
                    Text(stringResource(R.string.sel_hint), style = MaterialTheme.typography.labelSmall, color = AniColors.muted, modifier = Modifier.padding(top = 2.dp))
                }
            }
        }
        if (library == null) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(stringResource(R.string.home_no_library), color = AniColors.muted, style = MaterialTheme.typography.bodyLarge)
            }
        }
        itemsIndexed(shown, key = { _, s -> s.id }) { i, s ->
            val toggle = { picked = if (s.id in pickedSet) picked - s.id else picked + s.id }
            GridCard(
                s, progress,
                onShow = { if (picked.isNotEmpty()) toggle() else onShow(it) },
                focus = Modifier.firstFocus(tv && i == target && !searching && !filterOpen, focusShow, whenFree = true),
                onLong = if (canPick) toggle else null,
                picked = if (picked.isNotEmpty()) s.id in pickedSet else null,
            )
        }
        if (searching && filter.query.trim().length >= 2) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "where-search") { searchMore(filter.query) }
        }
    }
    }
    if (picked.isNotEmpty()) {
        SelectionBar(
            picked.size,
            onAll = { picked = (picked + shown.map { it.id }).distinct() },
            onClear = { picked = emptyList() },
            onDo = { sheetOpen = true },
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
    }
    if (sheetOpen && selection != null && library != null) {
        SelectionSheet(library, pickedSet, kids, subLangs, selection) { sheetOpen = false }
    }
    if (filterOpen) {
        FilterPanel(
            count = shown.size,
            onClose = { filterOpen = false },
            onClear = { onFilter(filter.copy(library = "", atype = "", state = WatchState.ALL, lang = LangFilter.NONE, ww = "", collection = "", device = "", genre = "")) },
        ) {
            if (libs.size > 1) FilterGroup(stringResource(R.string.lib_group_library), listOf("" to stringResource(R.string.lib_all_libraries)) + libs.map { it to it }, lib) {
                onFilter(filter.copy(library = it, atype = ""))
            }
            if (types.size > 2) FilterGroup(stringResource(R.string.lib_group_type), types.map { (k, label, n) -> k to "${typeName(k, label)} · $n" }, atype) {
                onFilter(filter.copy(atype = it))
            }
            FilterGroup(
                stringResource(R.string.lib_group_watched),
                listOf(
                    WatchState.ALL to stringResource(R.string.lib_type_all),
                    WatchState.WATCHING to stringResource(R.string.lib_state_watching),
                    WatchState.NOT_STARTED to stringResource(R.string.lib_state_not_started),
                    WatchState.WATCHED to stringResource(R.string.lib_state_watched),
                ),
                filter.state,
            ) { onFilter(filter.copy(state = it)) }
            if (langs.size > 1) FilterGroup(stringResource(R.string.lib_filters), langs.map { it to langName(it) }, lang) { onFilter(filter.copy(lang = it)) }
            if (where.isNotEmpty()) FilterGroup(
                stringResource(R.string.ww_lib_group),
                listOf("" to stringResource(R.string.ww_lib_any), "mine" to stringResource(R.string.ww_lib_mine), "any" to stringResource(R.string.ww_lib_streams)),
                ww,
            ) { onFilter(filter.copy(ww = it)) }
            if (cols.isNotEmpty()) FilterGroup(
                stringResource(R.string.lib_group_collection),
                listOf("" to stringResource(R.string.lib_all_shows)) + cols.sortedWith(compareBy({ !it.pinned }, { it.name.lowercase() })).map { it.id to (if (it.pinned) "📌 " else "") + it.name },
                col?.id ?: "",
            ) { onFilter(filter.copy(collection = it)) }
            if (playsNow != null) FilterGroup(
                stringResource(R.string.devices_group),
                listOf(false to stringResource(R.string.devices_everything), true to stringResource(R.string.devices_plays_now)),
                filter.playsNow,
            ) { onFilter(filter.copy(playsNow = it)) }
            FilterGroup(stringResource(R.string.lib_group_sort), Sort.entries.map { it to sortLabel(it) }, filter.sort) { onFilter(filter.copy(sort = it)) }
        }
    }
}

/** The Filter panel: a sheet from the bottom on a phone, a centred box on a TV (the remote's focus stays inside). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FilterPanel(count: Int, onClose: () -> Unit, onClear: () -> Unit, groups: @Composable () -> Unit) {
    val body = @Composable {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.lib_filter), style = MaterialTheme.typography.titleLarge, color = AniColors.text, modifier = Modifier.weight(1f))
                TextButton(onClick = onClear, modifier = Modifier.focusRing(20.dp)) { Text(stringResource(R.string.lib_filter_clear)) }
            }
            groups()
            Gap(18)
            Button(onClick = onClose, modifier = Modifier.fillMaxWidth().focusRing(24.dp, grow = 1.01f).firstFocus(LocalTv.current)) {
                Text(pluralStringResource(R.plurals.lib_filter_show, count, count))
            }
        }
    }
    if (LocalTv.current) {
        Dialog(onDismissRequest = onClose) {
            Surface(shape = RoundedCornerShape(20.dp), color = AniColors.s1, modifier = Modifier.width(520.dp)) {
                Box(Modifier.padding(top = 20.dp)) { body() }
            }
        }
    } else {
        ModalBottomSheet(onDismissRequest = onClose, containerColor = AniColors.s1) { body() }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> FilterGroup(title: String, options: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit) {
    Kicker(title, Modifier.padding(top = 16.dp, bottom = 8.dp), color = AniColors.muted)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for ((value, label) in options) Chip(label, value == selected) { onPick(value) }
    }
}

@Composable
private fun Chip(label: String, selected: Boolean, icon: androidx.compose.ui.graphics.vector.ImageVector? = null, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        modifier = Modifier.focusRing(8.dp),
        label = { Text(label, maxLines = 1) },
        leadingIcon = if (icon != null) { { Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp)) } } else null,
        colors = FilterChipDefaults.filterChipColors(
            containerColor = AniColors.s1,
            labelColor = AniColors.soft,
            iconColor = AniColors.soft,
            selectedContainerColor = AniColors.s2,
            selectedLabelColor = AniColors.acc,
            selectedLeadingIconColor = AniColors.acc,
        ),
        border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selected,
            borderColor = AniColors.line2,
            selectedBorderColor = AniColors.acc.copy(alpha = 0.6f),
        ),
    )
}

@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun GridCard(
    s: Show, progress: Map<String, LocalProgress>, onShow: (Show) -> Unit, focus: Modifier = Modifier,
    onLong: (() -> Unit)? = null,
    /** null = not picking; else whether this one is picked. */
    picked: Boolean? = null,
) {
    val watched = s.episodes.count { progress[it.key]?.watched == true }
    val click = if (onLong != null) Modifier.combinedClickable(onClick = { onShow(s) }, onLongClick = onLong) else Modifier.clickable { onShow(s) }
    Column(focus.focusRing(10.dp).then(click)) {
        Box {
            Poster(s.poster, s.title, Modifier.fillMaxWidth().aspectRatio(2f / 3f), corner = 10)
            if (picked != null) {
                val shape = RoundedCornerShape(10.dp)
                Box(
                    Modifier.matchParentSize().clip(shape)
                        .background(if (picked) AniColors.acc.copy(alpha = 0.28f) else androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.18f))
                        .border(if (picked) 3.dp else 0.dp, AniColors.acc, shape),
                )
                Box(
                    Modifier.align(Alignment.TopEnd).padding(6.dp).size(26.dp).clip(androidx.compose.foundation.shape.CircleShape)
                        .background(if (picked) AniColors.acc else androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.45f))
                        .border(2.dp, androidx.compose.ui.graphics.Color.White, androidx.compose.foundation.shape.CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (picked) Icon(Icons.Filled.Check, contentDescription = stringResource(R.string.sel_picked_one), tint = AniColors.on, modifier = Modifier.size(18.dp))
                }
            }
            if (s.episodes.isNotEmpty() && watched > 0) {
                ProgressLine(watched.toFloat() / s.episodes.size, Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(6.dp),
                    color = if (watched >= s.episodes.size) AniColors.green else AniColors.acc)
            }
        }
        Gap(6)
        Text(s.title, style = MaterialTheme.typography.bodySmall, color = AniColors.soft, maxLines = 2, overflow = TextOverflow.Ellipsis)
        val count = when {
            s.episodes.size <= 1 -> null
            watched >= s.episodes.size -> stringResource(R.string.lib_card_watched)
            watched > 0 -> stringResource(R.string.x_of_y, watched, s.episodes.size)
            else -> pluralStringResource(R.plurals.episodes, s.episodes.size, s.episodes.size)
        }
        // 0.38.0: "12 episodes + 3 extras" (extras never count as episodes)
        val xs = if (s.extras.isNotEmpty() && watched == 0) pluralStringResource(R.plurals.extras_count, s.extras.size, s.extras.size) else null
        val meta = listOfNotNull(s.date.ifEmpty { null } ?: s.year?.toString(), listOfNotNull(count, xs).joinToString(" + ").ifEmpty { null }).joinToString(" · ")
        if (meta.isNotEmpty()) Text(meta, style = MaterialTheme.typography.labelSmall, color = AniColors.muted, maxLines = 1)
    }
}

@Composable
fun langName(l: LangFilter): String = when (l) {
    LangFilter.NONE -> stringResource(R.string.lib_lang_any)
    LangFilter.JA -> stringResource(R.string.lib_lang_ja)
    LangFilter.DUB_DE -> stringResource(R.string.lib_lang_dub_de)
    LangFilter.DUB_EN -> stringResource(R.string.lib_lang_dub_en)
    LangFilter.SUB_DE -> stringResource(R.string.lib_lang_sub_de)
    LangFilter.SUB_EN -> stringResource(R.string.lib_lang_sub_en)
}

@Composable
fun kindName(k: Kind): String = when (k) {
    Kind.ANIME -> stringResource(R.string.kind_anime)
    Kind.SERIES -> stringResource(R.string.kind_series)
    Kind.MOVIES -> stringResource(R.string.kind_movies)
    Kind.DOCUMENTARIES -> stringResource(R.string.kind_documentaries)
    Kind.HOME_VIDEOS -> stringResource(R.string.kind_home_videos)
}

@Composable
private fun typeName(key: String, fallback: String): String = when (key) {
    "" -> stringResource(R.string.lib_type_all)
    "tv" -> stringResource(R.string.kind_series)
    "movie" -> stringResource(R.string.kind_movies)
    "ova" -> stringResource(R.string.lib_type_ova)
    "special" -> stringResource(R.string.lib_type_special)
    "ona" -> stringResource(R.string.lib_type_ona)
    "music" -> stringResource(R.string.lib_type_music)
    else -> fallback
}

@Composable
fun sortLabel(s: Sort): String = when (s) {
    Sort.TITLE -> stringResource(R.string.lib_sort_title)
    Sort.YEAR -> stringResource(R.string.lib_sort_year)
    Sort.YEAR_OLD -> stringResource(R.string.lib_sort_year_old)
    Sort.RECENT -> stringResource(R.string.lib_sort_recent)
}
