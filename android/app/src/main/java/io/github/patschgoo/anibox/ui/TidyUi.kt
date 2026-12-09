package io.github.patschgoo.anibox.ui

import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.extras.OrderEntry
import io.github.patschgoo.anibox.sync.Library
import io.github.patschgoo.anibox.sync.Show

/*
 * 0.69.0, the user's tidy-up of the show pages and the Mediathek (map I62): AniList and MyAnimeList buttons, the
 * "Belongs to it" poster row (other seasons, OVAs and films from the title list's links), the season picker on
 * Discover and the small helpers they share.
 */

/** Web addresses for a show's pages on the two anime sites (pure, tested). */
object SiteLinks {
    fun anilist(anilistId: String?, malId: String?, title: String): String? = when {
        !anilistId.isNullOrBlank() -> "https://anilist.co/anime/" + anilistId.trim()
        title.isNotBlank() && (!malId.isNullOrBlank()) -> "https://anilist.co/search/anime?search=" + java.net.URLEncoder.encode(title.trim(), "UTF-8").replace("+", "%20")
        else -> null
    }

    fun mal(malId: String?): String? = malId?.trim()?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }?.let { "https://myanimelist.net/anime/$it" }
}

/** Opens [url] in the browser; on a box without one, says where to open it instead. */
fun openWeb(context: android.content.Context, url: String, noBrowser: String) {
    val ok = try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
    } catch (_: Exception) { false }
    if (!ok) android.widget.Toast.makeText(context, noBrowser.format(url), android.widget.Toast.LENGTH_LONG).show()
}

/** Two small buttons: AniList and MyAnimeList (nothing when the show has no MyAnimeList entry). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SiteButtons(malId: String?, anilistId: String?, title: String, modifier: Modifier = Modifier) {
    val mal = SiteLinks.mal(malId) ?: return
    val ani = SiteLinks.anilist(anilistId, malId, title)
    val ctx = LocalContext.current
    val noBrowser = stringResource(R.string.tidy_no_browser)
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (ani != null) SiteButton(stringResource(R.string.tidy_anilist)) { openWeb(ctx, ani, noBrowser) }
        SiteButton(stringResource(R.string.tidy_mal)) { openWeb(ctx, mal, noBrowser) }
    }
}

@Composable
private fun SiteButton(label: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier.heightIn(min = 40.dp).focusRing(10.dp).clip(shape).background(AniColors.s2).border(1.dp, AniColors.line2, shape)
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = AniColors.acc, maxLines = 1)
        HGap(6)
        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, tint = AniColors.acc, modifier = Modifier.size(15.dp))
    }
}

/** "Belongs to it": the franchise as posters, this entry marked, yours opening your show, others their page. */
@Composable
fun RelatedRow(order: List<OrderEntry>, lib: Library, here: String, onShow: (Show) -> Unit, onEntry: (String) -> Unit) {
    val list = order.filter { !it.short }
    if (list.size < 2) return
    Kicker(stringResource(R.string.tidy_related), Modifier.padding(bottom = 8.dp))
    val start = list.indexOfFirst { it.malId == here }.coerceAtLeast(0)
    TvLazyRow(
        state = androidx.compose.foundation.lazy.rememberLazyListState((start - 1).coerceAtLeast(0)),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(vertical = 2.dp),
    ) {
        items(list, key = { it.malId }) { e ->
            val mine = lib.show(e.show)
            val isHere = e.malId == here
            val (state, color) = when {
                isHere -> stringResource(R.string.tidy_related_here) to AniColors.acc
                e.watch == "watched" -> stringResource(R.string.disc_order_watched) to AniColors.green
                e.watch.isNotEmpty() -> stringResource(R.string.tidy_related_have) to AniColors.green
                else -> stringResource(R.string.tidy_related_missing) to AniColors.gold
            }
            Column(
                Modifier.width(tvOr(120, 96)).focusRing(10.dp).clickable(enabled = !isHere) { if (mine != null) onShow(mine) else onEntry("mal:" + e.malId) },
            ) {
                val shape = RoundedCornerShape(10.dp)
                Box(if (isHere) Modifier.border(2.dp, AniColors.acc, shape) else Modifier) {
                    Poster(mine?.poster?.ifEmpty { null } ?: e.picture, e.title, Modifier.fillMaxWidth().aspectRatio(2f / 3f), corner = 10)
                }
                Gap(6)
                Text(e.title, style = MaterialTheme.typography.labelMedium, color = AniColors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(typeWord(e.type), e.year?.toString()).joinToString(" · "), style = MaterialTheme.typography.labelSmall, color = AniColors.muted, maxLines = 1)
                Text(state, style = MaterialTheme.typography.labelSmall, color = color, maxLines = 1)
            }
        }
    }
}

@Composable
private fun typeWord(t: String): String? = when (t.uppercase()) {
    "" -> null
    "TV" -> stringResource(R.string.kind_series)
    "MOVIE" -> stringResource(R.string.tidy_type_movie)
    "OVA" -> "OVA"
    "ONA" -> "ONA"
    "SPECIAL", "TV_SPECIAL" -> stringResource(R.string.tidy_type_special)
    else -> t
}

/** Discover's quick season picker: every year down to 1970, four seasons each; the newest allowed is [last]. */
@Composable
fun SeasonPickerDialog(year: Int, season: String, last: Pair<Int, String>, name: @Composable (String) -> String, onPick: (Int, String) -> Unit, onDismiss: () -> Unit) {
    val seasons = io.github.patschgoo.anibox.extras.DiscoverQ.SEASONS
    val lastIndex = last.first * 4 + seasons.indexOf(last.second)
    val years = (last.first downTo 1970).toList()
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AniColors.s1,
        title = { Text(stringResource(R.string.tidy_pick_season), color = AniColors.text) },
        text = {
            LazyColumn(
                Modifier.heightIn(max = 420.dp),
                state = androidx.compose.foundation.lazy.rememberLazyListState(years.indexOf(year).coerceAtLeast(0)),
            ) {
                items(years) { y ->
                    // 0.84.0: two seasons per row with their full names, and a year column as wide as the year
                    // (four equal chips cut German names to "So…" and the year to "202" with a larger font).
                    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.Top) {
                        Text(y.toString(), style = MaterialTheme.typography.labelLarge, color = AniColors.muted, maxLines = 1, softWrap = false, modifier = Modifier.padding(top = 8.dp, end = 8.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            for (pair in seasons.chunked(2)) Row(Modifier.fillMaxWidth()) {
                                for (s in pair) {
                                    val ok = y * 4 + seasons.indexOf(s) <= lastIndex
                                    val on = y == year && s == season
                                    Box(Modifier.weight(1f).padding(horizontal = 2.dp)) {
                                        FilterChip(
                                            selected = on,
                                            enabled = ok,
                                            onClick = { onPick(y, s) },
                                            modifier = Modifier.fillMaxWidth().focusRing(8.dp).firstFocus(LocalTv.current && on),
                                            label = { WholeWordsFitText(name(s), Modifier.fillMaxWidth(), style = MaterialTheme.typography.labelLarge, maxLines = 1, textAlign = TextAlign.Center) },
                                            colors = FilterChipDefaults.filterChipColors(
                                                containerColor = AniColors.s2, labelColor = AniColors.soft,
                                                selectedContainerColor = AniColors.acc.copy(alpha = 0.18f), selectedLabelColor = AniColors.acc,
                                            ),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(modifier = Modifier.focusRing(20.dp), onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

/** Steps from [from] to [to] along the seasons (what Discover's arrows count). */
fun seasonSteps(from: Pair<Int, String>, to: Pair<Int, String>): Int {
    val s = io.github.patschgoo.anibox.extras.DiscoverQ.SEASONS
    return (to.first * 4 + s.indexOf(to.second)) - (from.first * 4 + s.indexOf(from.second))
}
