package io.github.patschgoo.anibox.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.data.DiscoverRepo
import io.github.patschgoo.anibox.data.WatchRepo
import io.github.patschgoo.anibox.extras.DiscoverItem
import io.github.patschgoo.anibox.extras.MoreLike
import io.github.patschgoo.anibox.sync.Library
import io.github.patschgoo.anibox.sync.Show

/*
 * More like this (0.32.0, the PC's 1.57 E10) at the end of a show page: AniList's recommendations, yours first,
 * with All / On my server / New to me / Server + my services. Only the show's MyAnimeList number goes to AniList;
 * "my services" asks TMDB like Where to watch does (only when that's switched on and services are ticked).
 */

private val MODE_LABELS = listOf("all" to R.string.ml_all, "server" to R.string.ml_server, "new" to R.string.ml_new, "services" to R.string.ml_services)

@Composable
fun MoreLikeBox(
    show: Show, lib: Library, repo: DiscoverRepo, watch: WatchRepo, mode: String, onMode: (String) -> Unit,
    onShow: (Show) -> Unit, onEntry: (String) -> Unit, modifier: Modifier = Modifier,
) {
    val mal = show.malId ?: return
    val where by watch.state.collectAsState()
    var data by remember(mal) { mutableStateOf<Pair<List<String>, List<DiscoverItem>>?>(null) }
    var loaded by remember(mal) { mutableStateOf(false) }
    var picks by remember(mal) { mutableStateOf<List<MoreLike.Pick>>(emptyList()) }
    LaunchedEffect(mal) { data = repo.moreLike(mal); loaded = true }
    LaunchedEffect(data, mode, lib.generated, where.version, where.mine) {
        val d = data ?: return@LaunchedEffect
        val owned = lib.shows.filter { it.malId != null && it.id != show.id }.groupBy { it.malId!! }
        val base = d.second.filter { it.malId != mal }.map { i ->
            val mine = owned[i.malId]?.firstOrNull()
            MoreLike.Pick(i, mine, if (mine == null) watch.mineFor(i.malId, fetch = mode == "services") else emptyList())
        }
        val fill = if (mode != "server") emptyList() else {
            val genres = d.first.ifEmpty { show.genres }
            val skip = base.map { it.item.malId }.toSet() + mal
            MoreLike.genreMatches(genres, lib.shows.filter { it.id != show.id }, skip).take(MoreLike.GENRE_FILL).map { s ->
                MoreLike.Pick(DiscoverItem(0, s.malId!!, s.title, cover = s.poster, year = s.year, genres = s.genres.take(4)), s, alike = true)
            }
        }
        picks = MoreLike.rank(base, mode, fill)
    }
    if (!loaded || data == null) return
    val servicesOff = !where.ready || where.mine.isEmpty()
    Column(modifier) {
        Kicker(stringResource(R.string.ml_kicker))
        TvLazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 6.dp)) {
            items(MODE_LABELS) { (value, label) ->
                FilterChip(
                    selected = value == mode,
                    onClick = { if (value != mode) onMode(value) },
                    modifier = Modifier.focusRing(8.dp),
                    label = { Text(stringResource(label), maxLines = 1) },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = AniColors.s2, labelColor = AniColors.soft,
                        selectedContainerColor = AniColors.acc.copy(alpha = 0.16f), selectedLabelColor = AniColors.acc,
                    ),
                )
            }
        }
        if (picks.isNotEmpty()) {
            TvLazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 6.dp)) {
                items(picks, key = { it.item.malId }) { p -> MoreCard(p, onShow, onEntry) }
            }
        } else {
            Text(stringResource(when (mode) {
                "server" -> R.string.ml_none_server
                "new" -> R.string.ml_none_new
                "services" -> if (servicesOff) R.string.ml_services_hint else R.string.ml_none_services
                else -> R.string.ml_none_all
            }), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        }
        if (mode == "services" && servicesOff && picks.isNotEmpty()) {
            Text(stringResource(R.string.ml_services_hint), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        }
    }
}

@Composable
private fun MoreCard(p: MoreLike.Pick, onShow: (Show) -> Unit, onEntry: (String) -> Unit) {
    val i = p.item
    Column(Modifier.width(tvOr(132, 112)).focusRing(10.dp).clickable { if (p.show != null) onShow(p.show) else onEntry("mal:" + i.malId) }) {
        Box {
            Poster(i.cover, i.title, Modifier.fillMaxWidth().aspectRatio(2f / 3f), corner = 10)
            when {
                p.show != null -> Pill(stringResource(R.string.disc_have), Modifier.align(Alignment.TopStart).padding(6.dp), color = AniColors.green)
                p.services.isNotEmpty() -> Pill(stringResource(R.string.ml_on_service, p.services.first()), Modifier.align(Alignment.TopStart).padding(6.dp))
            }
        }
        Gap(6)
        Text(i.title, style = MaterialTheme.typography.bodySmall, color = AniColors.soft, maxLines = 2, overflow = TextOverflow.Ellipsis)
        val meta = if (p.alike) stringResource(R.string.ml_same_genres)
            else listOfNotNull(i.year?.toString(), i.score?.let { "★ ${it / 10.0}" }).joinToString(" · ")
        if (meta.isNotEmpty()) Text(meta, style = MaterialTheme.typography.labelSmall, color = AniColors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
