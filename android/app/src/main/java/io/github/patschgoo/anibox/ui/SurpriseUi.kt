package io.github.patschgoo.anibox.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.library.Browse
import io.github.patschgoo.anibox.library.Surprise
import io.github.patschgoo.anibox.library.Watching
import io.github.patschgoo.anibox.library.WatchState
import io.github.patschgoo.anibox.sync.Episode
import io.github.patschgoo.anibox.sync.Library
import io.github.patschgoo.anibox.sync.LocalProgress
import io.github.patschgoo.anibox.sync.Show

/** The dice button that opens Surprise me (Home and Library top bars). */
@Composable
fun SurpriseButton(onClick: () -> Unit) {
    IconButton(modifier = Modifier.focusRing(24.dp), onClick = onClick) {
        Icon(Icons.Filled.Casino, contentDescription = stringResource(R.string.surprise_title), tint = AniColors.soft)
    }
}

/**
 * Surprise me (map A29, like the PC's): tick libraries or "All libraries", say whether watched shows may come
 * up, get one show at random, then Play, Show info or Re-roll. The picks are kept on this device.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SurpriseDialog(
    library: Library,
    progress: Map<String, LocalProgress>,
    savedLibs: List<String>,
    savedWatched: Boolean,
    onSave: (List<String>, Boolean) -> Unit,
    onPlay: (Show, Episode, Boolean) -> Unit,
    onShow: (Show) -> Unit,
    onClose: () -> Unit,
) {
    val tv = LocalTv.current
    val available: (Episode) -> Boolean = { library.playable(it) }
    val libs = remember(library) { Surprise.libraries(library.shows) }
    val names = libs.map { it.first }
    var picked by remember { mutableStateOf(savedLibs.filter { it in names }) }
    var watched by remember { mutableStateOf(savedWatched) }
    var recent by remember { mutableStateOf(emptyList<String>()) }
    var current by remember { mutableStateOf<Show?>(null) }
    var count by remember { mutableStateOf(0) }
    var empty by remember { mutableStateOf(false) }
    fun changed(l: List<String>, w: Boolean) {
        picked = if (l.size == names.size) emptyList() else l  // every one ticked = All libraries
        watched = w; recent = emptyList(); onSave(picked, watched)
    }
    fun roll() {
        val pool = Surprise.candidates(library.shows, Surprise.cleanLibs(picked, names), watched, progress, available)
        val s = Surprise.pick(pool, recent)
        current = s; count = pool.size; empty = s == null
        if (s != null) recent = recent + s.id
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(shape = RoundedCornerShape(20.dp), color = AniColors.s1, modifier = Modifier.padding(16.dp).width(if (tv) 640.dp else 520.dp)) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp)) {
                Kicker(stringResource(R.string.surprise_title))
                Gap(4)
                Text(stringResource(R.string.surprise_question), style = MaterialTheme.typography.titleLarge, color = AniColors.text)
                Gap(12)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SpChip(stringResource(R.string.surprise_all), picked.isEmpty(), Modifier.firstFocus(tv && current == null)) { changed(emptyList(), watched) }
                    for ((name, n) in libs) {
                        val on = name in picked
                        SpChip("$name  $n", on) { changed(if (on) picked - name else picked + name, watched) }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 10.dp).focusRing(12.dp).clickable { changed(picked, !watched) }.padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.surprise_watched), color = AniColors.soft, modifier = Modifier.weight(1f))
                    Switch(checked = watched, onCheckedChange = null,
                        colors = SwitchDefaults.colors(checkedTrackColor = AniColors.acc, checkedThumbColor = AniColors.on))
                }
                val s = current
                if (s != null) {
                    Gap(12)
                    ShowPick(s, progress, count, available, onPlay = { e, fromStart -> onClose(); onPlay(s, e, fromStart) }, onShow = { onClose(); onShow(s) })
                } else if (empty) {
                    Gap(12)
                    Text(stringResource(if (watched) R.string.surprise_none else R.string.surprise_all_watched), color = AniColors.muted)
                }
                Gap(16)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = ::roll, modifier = Modifier.focusRing(24.dp, grow = 1.02f)) {
                        Icon(Icons.Filled.Casino, contentDescription = null, modifier = Modifier.size(18.dp))
                        HGap(8)
                        Text(stringResource(if (current == null) R.string.surprise_pick else R.string.surprise_reroll))
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onClose, modifier = Modifier.focusRing(20.dp)) { Text(stringResource(R.string.surprise_close)) }
                }
            }
        }
    }
}

@Composable
private fun ShowPick(
    s: Show,
    progress: Map<String, LocalProgress>,
    count: Int,
    available: (Episode) -> Boolean,
    onPlay: (Episode, Boolean) -> Unit,
    onShow: () -> Unit,
) {
    val tv = LocalTv.current
    val card = Watching.card(s, progress, available)
    val next = card.next
    val first = s.episodes.firstOrNull(available)
    val state = Browse.stateOf(s, progress)
    Row {
        Poster(s.poster, s.title, Modifier.width(tvOr(130, 96)).aspectRatio(2f / 3f), corner = 10)
        HGap(14)
        Column(Modifier.weight(1f)) {
            Text(s.title, style = MaterialTheme.typography.titleMedium, color = AniColors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val how = when (state) {
                WatchState.WATCHED -> stringResource(R.string.surprise_watched_all)
                WatchState.WATCHING -> stringResource(R.string.surprise_of_watched, card.watched, card.total)
                else -> if (card.total > 1) pluralStringResource(R.plurals.surprise_episodes, card.total, card.total) else ""
            }
            Text(listOfNotNull(s.year?.toString(), s.type.takeIf { it.isNotEmpty() }, how.takeIf { it.isNotEmpty() }, s.library).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            if (s.genres.isNotEmpty()) {
                Gap(4)
                Text(s.genres.take(4).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
            }
            if (s.description.isNotBlank()) {
                Gap(6)
                Text(s.description, style = MaterialTheme.typography.bodySmall, color = AniColors.soft, maxLines = if (tv) 4 else 5, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    Gap(12)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        val ep = next?.episode ?: first
        if (ep != null) {
            Button(onClick = { onPlay(ep, next == null) }, modifier = Modifier.focusRing(24.dp, grow = 1.02f).firstFocus(tv, s.id)) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                HGap(6)
                Text(when {
                    next == null -> stringResource(R.string.surprise_again)
                    next.start > 0 -> stringResource(R.string.surprise_resume, ep.label.ifEmpty { ep.file })
                    else -> stringResource(R.string.surprise_play, ep.label.ifEmpty { ep.file })
                }, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        OutlinedButton(onClick = onShow, modifier = Modifier.focusRing(24.dp, grow = 1.02f)) { Text(stringResource(R.string.surprise_info)) }
    }
    Gap(6)
    Text(if (count == 1) stringResource(R.string.surprise_only_one) else pluralStringResource(R.plurals.surprise_from, count, count),
        style = MaterialTheme.typography.labelSmall, color = AniColors.muted)
}

@Composable
private fun SpChip(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        modifier = modifier.focusRing(8.dp),
        label = { Text(label, maxLines = 1) },
        colors = FilterChipDefaults.filterChipColors(
            containerColor = AniColors.s1,
            labelColor = AniColors.soft,
            selectedContainerColor = AniColors.s2,
            selectedLabelColor = AniColors.acc,
        ),
        border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selected,
            borderColor = AniColors.line2,
            selectedBorderColor = AniColors.acc.copy(alpha = 0.6f),
        ),
    )
}
