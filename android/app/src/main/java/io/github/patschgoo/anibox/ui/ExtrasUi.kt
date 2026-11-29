package io.github.patschgoo.anibox.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.draw.clip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.data.ChannelNow
import io.github.patschgoo.anibox.data.ExtrasRepo
import io.github.patschgoo.anibox.data.NewEpisodes
import io.github.patschgoo.anibox.extras.MissingEntry
import io.github.patschgoo.anibox.extras.WatchStats
import io.github.patschgoo.anibox.sync.Library
import io.github.patschgoo.anibox.sync.Show

/** "New" / "Repeat" after a title, when the channel shows these marks. */
@Composable
private fun chMark(item: io.github.patschgoo.anibox.extras.ChItem, labels: Boolean): String = when {
    !labels || item.off -> ""
    item.rep -> " · " + stringResource(R.string.ch_mark_repeat)
    item.isNew -> " · " + stringResource(R.string.ch_mark_new)
    else -> ""
}

/** Home: your own channels from the PC, each with what's on now and next. OK tunes in; "Missed it?" plays what just
 *  ended from the start. */
@Composable
fun ChannelsBlock(items: List<ChannelNow>, onTune: (String) -> Unit, onMissed: (io.github.patschgoo.anibox.extras.ChItem) -> Unit = {}) {
    if (items.isEmpty()) return
    val now = System.currentTimeMillis() / 1000.0
    val clock = remember { java.time.format.DateTimeFormatter.ofLocalizedTime(java.time.format.FormatStyle.SHORT) }
    fun at(t: Double) = clock.format(java.time.Instant.ofEpochSecond(t.toLong()).atZone(java.time.ZoneId.systemDefault()))
    Column(Modifier.padding(top = 22.dp)) {
        Kicker(stringResource(R.string.ch_kicker), Modifier.padding(horizontal = 20.dp))
        Gap(8)
        androidx.compose.foundation.lazy.LazyRow(
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 20.dp),
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
        ) {
            items(items.size, key = { items[it].channel.def.id }) { i ->
                val c = items[i]
                val d = c.channel.def
                val item = c.onAir.item?.takeIf { !it.off }
                Column(
                    Modifier.width(260.dp).focusRing(12.dp).clip(RoundedCornerShape(12.dp)).background(AniColors.s2)
                        .clickable { onTune(d.id) }.padding(14.dp),
                ) {
                    Text(listOf(if (d.number > 0) d.number.toString() else "", d.name).filter { it.isNotEmpty() }.joinToString(" · "),
                        style = MaterialTheme.typography.titleSmall, color = AniColors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Gap(4)
                    if (item != null) {
                        Text(listOf(item.t, item.l).filter { it.isNotEmpty() }.joinToString(" · ") + chMark(item, d.labels),
                            style = MaterialTheme.typography.bodySmall, color = AniColors.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Gap(6)
                        ProgressLine(((now - item.s) / (item.e - item.s).coerceAtLeast(1.0)).toFloat().coerceIn(0f, 1f), Modifier.fillMaxWidth())
                    } else {
                        Text(stringResource(R.string.ch_off_air_short), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
                    }
                    c.onAir.next?.let { n ->
                        Gap(6)
                        Text(stringResource(R.string.ch_next_at, at(n.s), listOf(n.t, n.l).filter { it.isNotEmpty() }.joinToString(" · ") + chMark(n, d.labels)),
                            style = MaterialTheme.typography.bodySmall, color = AniColors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    c.missed?.let { m ->
                        Gap(6)
                        Text(stringResource(R.string.ch_missed, listOf(m.t, m.l).filter { it.isNotEmpty() }.joinToString(" · ")),
                            style = MaterialTheme.typography.bodySmall, color = AniColors.acc, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp).focusRing(8.dp, inset = true).clickable { onMissed(m) }.padding(vertical = 8.dp))
                    }
                }
            }
        }
    }
}

/** Home: shows you watch with episodes out that aren't on your drives yet. */
@Composable
fun NewEpisodesBlock(items: List<NewEpisodes>, onShow: (Show) -> Unit) {
    if (items.isEmpty()) return
    Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp)) {
        Kicker(stringResource(R.string.ext_new_kicker))
        Gap(6)
        for (n in items.take(6)) {
            val r = n.notice.missing
            val which = if (n.notice.missingCount == 1) stringResource(R.string.ext_new_one, r.first().first)
            else stringResource(R.string.ext_new_many, n.notice.missingCount, r.first().first, r.last().last)
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing(8.dp, inset = true).clickable { onShow(n.show) }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(n.show.title, style = MaterialTheme.typography.titleSmall, color = AniColors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(which, style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
                }
            }
        }
        Text(stringResource(R.string.ext_new_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
    }
}

/** Home, at the bottom: what you watched. */
@Composable
fun StatsBlock(s: WatchStats) {
    if (s.episodes == 0) return
    Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 26.dp)) {
        Kicker(stringResource(R.string.ext_stats_kicker))
        Gap(6)
        Text(
            stringResource(R.string.ext_stats_total, s.episodes, hours(s.hours), s.shows, s.finished),
            style = MaterialTheme.typography.bodyMedium, color = AniColors.soft,
        )
        val month = s.months.last()
        Text(
            stringResource(R.string.ext_stats_month, month.episodes, hours(month.hours)) + " · " +
                if (s.streak > 0) pluralStringResource(R.plurals.ext_streak, s.streak, s.streak) else stringResource(R.string.ext_no_streak),
            style = MaterialTheme.typography.bodySmall, color = AniColors.muted,
        )
        Gap(8)
        // the last 12 months as a row of bars (text only: no chart library on a TV)
        val most = s.months.maxOf { it.episodes }.coerceAtLeast(1)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            for (m in s.months) {
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    val h = (4 + 44 * m.episodes / most).dp
                    androidx.compose.foundation.layout.Box(
                        Modifier.padding(horizontal = 2.dp).fillMaxWidth().heightIn(min = h, max = h)
                            .background(if (m.episodes > 0) AniColors.acc else AniColors.line, RoundedCornerShape(3.dp)),
                    )
                    Text(monthLetter(m.month), style = MaterialTheme.typography.labelSmall, color = AniColors.muted)
                }
            }
        }
    }
}

private fun monthLetter(m: Int): String =
    java.time.Month.of(m).getDisplayName(java.time.format.TextStyle.NARROW, java.util.Locale.getDefault())

private fun hours(h: Double): String = if (h < 10) "%.1f".format(h) else h.toInt().toString()

/** Show page: other seasons, OVAs and films of this show that aren't on your drives. */
@Composable
fun MissingBox(show: Show, lib: Library, repo: ExtrasRepo, modifier: Modifier = Modifier) {
    if (show.malId == null) return
    var list by remember(show.id) { mutableStateOf<List<MissingEntry>?>(null) }
    var loaded by remember(show.id) { mutableStateOf(false) }
    LaunchedEffect(show.id) { list = repo.missing(lib, show); loaded = true }
    val l = list
    if (loaded && (l == null || l.isEmpty())) return
    androidx.compose.foundation.layout.Box(modifier) {
        Card {
            Kicker(stringResource(R.string.ext_missing_kicker))
            if (l == null) {
                Gap(8)
                CircularProgressIndicator(Modifier.size(18.dp), color = AniColors.acc, strokeWidth = 2.dp)
                return@Card
            }
            Gap(4)
            Text(stringResource(R.string.ext_missing_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            Gap(6)
            for (e in l) {
                val facts = listOfNotNull(typeWord(e.type), e.year?.toString(), e.episodes?.takeIf { it > 1 }?.let { pluralStringResource(R.plurals.episodes, it, it) })
                Column(Modifier.fillMaxWidth().focusRing(8.dp, inset = true).focusable().padding(vertical = 5.dp)) {
                    Text(e.title, style = MaterialTheme.typography.bodyMedium, color = AniColors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(facts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                }
            }
        }
    }
}

@Composable
private fun typeWord(type: String): String? = when (type.uppercase()) {
    "TV" -> stringResource(R.string.ext_type_tv)
    "MOVIE" -> stringResource(R.string.ext_type_movie)
    "OVA" -> "OVA"
    "ONA" -> "ONA"
    "SPECIAL" -> stringResource(R.string.ext_type_special)
    "" -> null
    else -> type
}
