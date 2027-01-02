package io.github.patschgoo.anibox.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.home.Matcher
import io.github.patschgoo.anibox.home.TitleEntry
import io.github.patschgoo.anibox.library.Review
import io.github.patschgoo.anibox.sync.Decision
import io.github.patschgoo.anibox.sync.Library
import io.github.patschgoo.anibox.sync.ProfileInfo
import io.github.patschgoo.anibox.sync.Show
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.runtime.produceState

/** What the match, review, lock and profile screens may do (MainActivity wires them to the view model). */
interface DecideActions {
    fun decide(kind: String, show: String = "", value: String = "", library: String = "", confirmAsk: Boolean = false)

    /** The anime lists; [download] fetches them (about 60 MB) when this device has none yet. */
    suspend fun titles(download: Boolean): Pair<Map<String, TitleEntry>, Matcher>?
    /** One entry of the anime lists (no search index needed), or null when they aren't on this device. */
    suspend fun titleEntry(id: String): TitleEntry? = titles(false)?.first?.get(id)
}

/** The anime lists for a screen: null while loading or when this device has none (then [missing] is true). */
private class TitleState {
    var data by mutableStateOf<Pair<Map<String, TitleEntry>, Matcher>?>(null)
    var missing by mutableStateOf(false)
    var loading by mutableStateOf(true)
    var failed by mutableStateOf(false)
}

@Composable
private fun rememberTitles(actions: DecideActions): Pair<TitleState, (Boolean) -> Unit> {
    val st = remember { TitleState() }
    val scope = rememberCoroutineScope()
    val load: (Boolean) -> Unit = { download ->
        st.loading = true
        st.failed = false
        scope.launch {
            val got = try { actions.titles(download) } catch (_: Exception) { st.failed = true; null }
            st.data = got
            st.missing = got == null
            st.loading = false
        }
    }
    LaunchedEffect(Unit) { load(false) }
    return st to load
}

@Composable
private fun TitlesMissing(st: TitleState, load: (Boolean) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.dec_lists_missing), style = MaterialTheme.typography.bodyMedium, color = AniColors.soft)
        if (st.failed) Text(stringResource(R.string.dec_lists_failed), style = MaterialTheme.typography.bodySmall, color = AniColors.red)
        PrimaryButton(stringResource(R.string.dec_lists_load), enabled = !st.loading) { load(true) }
    }
}

// -- the show page: match, lock, Ask first ---------------------------------------------------------------------

/** The show page's "Match and lock" box. Changes only AniBox's own lists; the PC takes them over when it runs. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShowDecideCard(show: Show, actions: DecideActions, modifier: Modifier = Modifier) {
    var matching by rememberSaveable(show.id) { mutableStateOf(false) }
    var ask by remember(show.id) { mutableStateOf<Pair<String, String>?>(null) } // (kind, value) waiting for a yes
    var entry by remember(show.id, show.malId) { mutableStateOf<TitleEntry?>(null) }
    LaunchedEffect(show.malId) {
        entry = show.malId?.let { id -> try { actions.titleEntry(id) } catch (_: Exception) { null } }
    }
    fun change(kind: String, value: String, loosens: Boolean) {
        if (loosens && show.ask) ask = kind to value else actions.decide(kind, show.id, value)
    }
    // 0.69.0 (ask 3): folded to one line unless the match still needs a look; tap to open
    var open by rememberSaveable(show.id) { mutableStateOf(show.malId == null || !(show.certain || show.manual)) }
    Card(modifier) {
        val matchText = when {
            show.malId == null -> stringResource(R.string.dec_no_match)
            entry != null -> stringResource(R.string.dec_matched, entry!!.title, listOfNotNull(entry!!.type.ifEmpty { null }, entry!!.year?.toString()).joinToString(", "))
            else -> stringResource(R.string.dec_matched_id, show.malId.orEmpty())
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 44.dp).focusRing(8.dp, inset = true).clickable { open = !open },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Kicker(stringResource(R.string.dec_kicker))
                if (!open) {
                    Gap(2)
                    Text(matchText, style = MaterialTheme.typography.bodySmall, color = AniColors.muted, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
            }
            HGap(8)
            val (lockLabel, lockColor) = when (show.lock) {
                "locked" -> R.string.dec_lock_locked to AniColors.red
                "semi" -> R.string.dec_lock_semi to AniColors.gold
                else -> R.string.dec_lock_open to AniColors.green
            }
            Pill(stringResource(lockLabel), color = lockColor)
            HGap(4)
            Icon(
                if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                contentDescription = stringResource(if (open) R.string.tidy_collapse else R.string.tidy_expand),
                tint = AniColors.soft,
            )
        }
        if (!open) return@Card
        Gap(8)
        Text(matchText, style = MaterialTheme.typography.titleSmall, color = AniColors.text)
        Text(
            stringResource(if (show.manual) R.string.dec_match_hand else if (show.certain) R.string.dec_match_sure else R.string.dec_match_check),
            style = MaterialTheme.typography.bodySmall, color = if (show.certain || show.manual) AniColors.muted else AniColors.gold,
        )
        Gap(10)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (show.malId != null && !show.manual) PrimaryButton(stringResource(R.string.dec_this_is_right)) { change(Decision.SURE, "", false) }
            QuietButton(stringResource(R.string.dec_change_match)) { matching = true }
        }
        Gap(14)
        Text(stringResource(R.string.dec_lock), style = MaterialTheme.typography.labelLarge, color = AniColors.soft)
        Gap(6)
        LockChips(show.lock) { state -> change(Decision.LOCK, state, Decision.rank(state) < Decision.rank(show.lock)) }
        Gap(4)
        Text(stringResource(lockNote(show.lock)), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        Gap(10)
        Row(Modifier.fillMaxWidth().focusRing(8.dp, inset = true).clickable { change(Decision.ASK, if (show.ask) "0" else "1", show.ask) }, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.dec_ask_first), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
                Text(stringResource(R.string.dec_ask_first_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            }
            HGap(12)
            Switch(checked = show.ask, onCheckedChange = null, colors = SwitchDefaults.colors(checkedTrackColor = AniColors.acc, checkedThumbColor = AniColors.on))
        }
        Gap(10)
        Text(stringResource(R.string.dec_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
    }
    if (matching) MatchDialog(show, actions, onDismiss = { matching = false })
    ask?.let { (kind, value) ->
        AlertDialog(
            onDismissRequest = { ask = null },
            containerColor = AniColors.s1,
            title = { Text(stringResource(R.string.dec_ask_title, show.title), color = AniColors.text) },
            text = { Text(stringResource(R.string.dec_ask_text), color = AniColors.soft) },
            confirmButton = { TextButton(modifier = Modifier.focusRing(20.dp), onClick = { actions.decide(kind, show.id, value, confirmAsk = true); ask = null }) { Text(stringResource(R.string.dec_ask_yes)) } },
            dismissButton = { TextButton(modifier = Modifier.focusRing(20.dp), onClick = { ask = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

private fun lockNote(state: String): Int = when (state) {
    "locked" -> R.string.dec_lock_locked_note
    "semi" -> R.string.dec_lock_semi_note
    else -> R.string.dec_lock_open_note
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LockChips(selected: String, onPick: (String) -> Unit) {
    val labels = listOf("open" to R.string.dec_lock_open, "semi" to R.string.dec_lock_semi, "locked" to R.string.dec_lock_locked)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((value, label) in labels) {
            val color = when (value) { "open" -> AniColors.green; "semi" -> AniColors.gold; else -> AniColors.red }
            FilterChip(
                selected = value == selected,
                onClick = { if (value != selected) onPick(value) },
                modifier = Modifier.focusRing(8.dp),
                label = { Text(stringResource(label), maxLines = 1) },
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = AniColors.s2, labelColor = AniColors.soft,
                    selectedContainerColor = color.copy(alpha = 0.18f), selectedLabelColor = color,
                ),
            )
        }
    }
}

/** Match by hand: the folder's likely entries, a search box, and "Not on MyAnimeList". */
@Composable
fun MatchDialog(show: Show, actions: DecideActions, onDismiss: () -> Unit) {
    val (st, load) = rememberTitles(actions)
    var query by rememberSaveable(show.id) { mutableStateOf(show.folder) }
    val data = st.data
    val results by produceState<List<TitleEntry>>(emptyList(), data, query) {
        value = withContext(Dispatchers.Default) {
            when {
                data == null -> emptyList()
                query.trim() == show.folder -> Review.candidates(show, data.first, data.second, 8)
                else -> data.second.search(query, 12)
            }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AniColors.s1,
        title = { Text(stringResource(R.string.dec_match_title, show.folder), color = AniColors.text, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    data != null -> {
                        OutlinedTextField(query, { query = it }, singleLine = true, label = { Text(stringResource(R.string.dec_search)) }, modifier = Modifier.fillMaxWidth())
                        if (results.isEmpty()) Text(stringResource(R.string.dec_nothing_found), color = AniColors.muted)
                        for (e in results) EntryRow(e, show.episodes.size, e.id == show.malId) {
                            actions.decide(Decision.MATCH, show.id, e.id)
                            onDismiss()
                        }
                    }
                    st.loading -> CircularProgressIndicator(color = AniColors.acc)
                    else -> TitlesMissing(st, load)
                }
            }
        },
        confirmButton = {
            TextButton(modifier = Modifier.focusRing(20.dp), onClick = { actions.decide(Decision.MATCH, show.id, ""); onDismiss() }) {
                Text(stringResource(R.string.dec_not_on_mal))
            }
        },
        dismissButton = { TextButton(modifier = Modifier.focusRing(20.dp), onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

/** One MyAnimeList entry to pick: picture, title, type, year, episodes (and whether they fit the files). */
@Composable
private fun EntryRow(e: TitleEntry, files: Int, current: Boolean, picked: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .focusRing(12.dp)
            .clip(shape)
            .background(if (picked) AniColors.acc.copy(alpha = 0.14f) else AniColors.s2)
            .border(1.dp, if (picked) AniColors.acc else AniColors.line, shape)
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(46.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp))) { NetImage(e.picture, Modifier.fillMaxSize()) }
        HGap(12)
        Column(Modifier.weight(1f)) {
            Text(e.title, style = MaterialTheme.typography.titleSmall, color = AniColors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val eps = e.episodes?.takeIf { it > 0 }
            val facts = listOfNotNull(e.type.ifEmpty { null }, e.year?.toString(), eps?.let { pluralStringResource(R.plurals.dec_episodes, it, it) }).joinToString(" · ")
            Text(facts, style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            if (eps != null && files > eps) Text(stringResource(R.string.dec_more_files, files), style = MaterialTheme.typography.bodySmall, color = AniColors.gold)
        }
        if (current) Pill(stringResource(R.string.dec_current))
    }
}

// -- Review on the TV ------------------------------------------------------------------------------------------

/** One show at a time: the folder next to the entries it could be; pick one, then Approve or Later. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReviewScreen(library: Library?, actions: DecideActions, onShow: (Show) -> Unit,
                 /** Check matches from the Library's selection: only these shows (null = the piles). */
                 only: List<String>? = null, onAllPiles: () -> Unit = {}) {
    val (st, load) = rememberTitles(actions)
    var pile by rememberSaveable { mutableStateOf(Review.Pile.NEEDS) }
    var index by rememberSaveable { mutableIntStateOf(0) }
    val lib = library
    val shows = remember(lib, pile, only) { lib?.let { l -> only?.mapNotNull { l.show(it) } ?: Review.pile(l, pile) }.orEmpty() }
    val counts = remember(lib) { Review.Pile.entries.associateWith { p -> lib?.let { Review.pile(it, p).size } ?: 0 } }
    val at = index.coerceIn(0, (shows.size - 1).coerceAtLeast(0))
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.review_title), style = MaterialTheme.typography.headlineMedium, color = AniColors.text, modifier = Modifier.weight(1f))
            HelpButton("review")
        }
        Text(stringResource(R.string.review_intro), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        if (only != null) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(pluralStringResource(R.plurals.review_only, only.size, only.size), style = MaterialTheme.typography.titleSmall, color = AniColors.acc, modifier = Modifier.weight(1f))
            TextButton(onClick = { index = 0; onAllPiles() }, modifier = Modifier.focusRing(20.dp)) { Text(stringResource(R.string.review_all_piles)) }
        } else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val names = mapOf(Review.Pile.NEEDS to R.string.review_needs, Review.Pile.LATER to R.string.review_later, Review.Pile.APPROVED to R.string.review_approved)
            for (p in Review.Pile.entries) {
                FilterChip(
                    selected = p == pile, onClick = { pile = p; index = 0 }, modifier = Modifier.focusRing(8.dp),
                    label = { Text(stringResource(names.getValue(p), counts[p] ?: 0)) },
                    colors = FilterChipDefaults.filterChipColors(containerColor = AniColors.s2, labelColor = AniColors.soft, selectedContainerColor = AniColors.acc.copy(alpha = 0.16f), selectedLabelColor = AniColors.acc),
                )
            }
        }
        val data = st.data
        when {
            lib == null -> Text(stringResource(R.string.review_no_library), color = AniColors.muted)
            shows.isEmpty() -> Card { Text(stringResource(if (pile == Review.Pile.NEEDS) R.string.review_all_done else R.string.review_pile_empty), color = AniColors.soft) }
            data == null && st.loading -> CircularProgressIndicator(color = AniColors.acc)
            data == null -> Card { TitlesMissing(st, load) }
            else -> ReviewOne(shows[at], at, shows.size, data, actions, onShow, { index = (at + 1).coerceAtMost(shows.size - 1) }, { index = (at - 1).coerceAtLeast(0) })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReviewOne(
    show: Show, index: Int, total: Int, data: Pair<Map<String, TitleEntry>, Matcher>, actions: DecideActions,
    onShow: (Show) -> Unit, next: () -> Unit, previous: () -> Unit,
) {
    // 0.71.0: worked out off the main thread (it froze the Shield on a big library)
    val candidates by produceState<List<TitleEntry>>(emptyList(), show.id, show.malId, data) {
        value = withContext(Dispatchers.Default) { Review.candidates(show, data.first, data.second) }
    }
    var picked by remember(show.id, show.malId) { mutableStateOf(show.malId) }
    LaunchedEffect(candidates) { if (picked == null) picked = candidates.firstOrNull()?.id }
    var ask by remember(show.id) { mutableStateOf<(() -> Unit)?>(null) }
    var matching by remember(show.id) { mutableStateOf(false) }
    val entry = show.malId?.let { data.first[it] }
    fun guarded(confirmed: Boolean = false, act: (Boolean) -> Unit) { if (show.ask && !confirmed) ask = { act(true) } else act(confirmed) }
    Text(stringResource(R.string.review_position, index + 1, total), style = MaterialTheme.typography.labelLarge, color = AniColors.muted)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        // the folder
        Column(Modifier.weight(0.38f)) {
            Card {
                Kicker(stringResource(R.string.review_folder))
                Gap(8)
                Row {
                    Poster(show.poster, show.title, Modifier.width(84.dp).aspectRatio(2f / 3f))
                    HGap(12)
                    Column(Modifier.weight(1f)) {
                        Text(show.folder, style = MaterialTheme.typography.titleSmall, color = AniColors.text, maxLines = 4, overflow = TextOverflow.Ellipsis)
                        Text(show.library, style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                        Gap(4)
                        Text(pluralStringResource(R.plurals.review_files, show.episodes.size, show.episodes.size), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
                        show.episodes.firstOrNull()?.let { Text(it.fileName, style = MaterialTheme.typography.bodySmall, color = AniColors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        if (show.episodes.size > 1) Text(show.episodes.last().fileName, style = MaterialTheme.typography.bodySmall, color = AniColors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Gap(8)
                Text(stringResource(reasonText(Review.reason(show, entry))), style = MaterialTheme.typography.bodySmall, color = AniColors.gold)
                if (show.ask) Text(stringResource(R.string.review_asks_first), style = MaterialTheme.typography.bodySmall, color = AniColors.violet)
            }
        }
        // the entries it could be
        Column(Modifier.weight(0.62f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (candidates.isEmpty()) Text(stringResource(R.string.dec_nothing_found), color = AniColors.muted)
            for (e in candidates) EntryRow(e, show.episodes.size, e.id == show.malId, picked = e.id == picked) { picked = e.id }
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PrimaryButton(stringResource(R.string.review_approve), enabled = picked != null) {
            val p = picked ?: return@PrimaryButton
            guarded { yes ->
                if (p != show.malId) actions.decide(Decision.MATCH, show.id, p, confirmAsk = yes)
                actions.decide(Decision.APPROVE, show.id, p, confirmAsk = yes) // it leaves the pile: the next one moves up
            }
        }
        if (show.review != "later") QuietButton(stringResource(R.string.review_later_button)) { actions.decide(Decision.LATER, show.id, "1") }
        else QuietButton(stringResource(R.string.review_back_button)) { actions.decide(Decision.LATER, show.id, "0") }
        QuietButton(stringResource(R.string.dec_change_match)) { matching = true }
        QuietButton(stringResource(R.string.review_open_show)) { onShow(show) }
        if (index > 0) QuietButton(stringResource(R.string.review_previous)) { previous() }
        if (index < total - 1) QuietButton(stringResource(R.string.review_skip)) { next() }
    }
    if (matching) MatchDialog(show, actions, onDismiss = { matching = false })
    ask?.let { go ->
        AlertDialog(
            onDismissRequest = { ask = null },
            containerColor = AniColors.s1,
            title = { Text(stringResource(R.string.dec_ask_title, show.title), color = AniColors.text) },
            text = { Text(stringResource(R.string.dec_ask_text), color = AniColors.soft) },
            confirmButton = { TextButton(modifier = Modifier.focusRing(20.dp), onClick = { ask = null; go() }) { Text(stringResource(R.string.dec_ask_yes)) } },
            dismissButton = { TextButton(modifier = Modifier.focusRing(20.dp), onClick = { ask = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

private fun reasonText(reason: String): Int = when (reason) {
    "nomatch" -> R.string.review_why_nomatch
    "new" -> R.string.review_why_new
    "episodes" -> R.string.review_why_episodes
    "unsure" -> R.string.review_why_unsure
    else -> R.string.review_why_unchecked
}

// -- locks for a whole library (Settings) ---------------------------------------------------------------------

/** Settings → Locks: Open / Semi-lock / Lock every show of a library (shows that ask first need a separate yes). */
@Composable
fun LibraryLocksCard(library: Library?, actions: DecideActions) {
    val lib = library ?: return
    val names = remember(lib) { lib.shows.map { it.library }.distinct().sortedBy { it.lowercase() } }
    if (names.isEmpty()) return
    var ask by remember { mutableStateOf<Pair<String, String>?>(null) }
    Card {
        Kicker(stringResource(R.string.dec_locks_kicker))
        Gap(6)
        Text(stringResource(R.string.dec_locks_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        for (name in names) {
            val shows = lib.shows.filter { it.library == name }
            val counts = Decision.LOCKS.associateWith { s -> shows.count { it.lock == s } }
            Gap(12)
            Text(name, style = MaterialTheme.typography.titleSmall, color = AniColors.text)
            Text(
                stringResource(R.string.dec_locks_counts, counts["open"] ?: 0, counts["semi"] ?: 0, counts["locked"] ?: 0),
                style = MaterialTheme.typography.bodySmall, color = AniColors.muted,
            )
            Gap(6)
            val all = Decision.LOCKS.firstOrNull { s -> counts[s] == shows.size } ?: ""
            LockChips(all) { state ->
                val loosensAsk = shows.any { it.ask && Decision.rank(state) < Decision.rank(it.lock) }
                if (loosensAsk) ask = name to state else actions.decide(Decision.LIBRARY, library = name, value = state)
            }
        }
    }
    ask?.let { (name, state) ->
        val n = lib.shows.count { it.library == name && it.ask && Decision.rank(state) < Decision.rank(it.lock) }
        AlertDialog(
            onDismissRequest = { ask = null },
            containerColor = AniColors.s1,
            title = { Text(name, color = AniColors.text) },
            text = { Text(pluralStringResource(R.plurals.dec_locks_ask, n, n), color = AniColors.soft) },
            confirmButton = { TextButton(modifier = Modifier.focusRing(20.dp), onClick = { actions.decide(Decision.LIBRARY, library = name, value = state, confirmAsk = true); ask = null }) { Text(stringResource(R.string.dec_locks_all)) } },
            dismissButton = { TextButton(modifier = Modifier.focusRing(20.dp), onClick = { actions.decide(Decision.LIBRARY, library = name, value = state); ask = null }) { Text(stringResource(R.string.dec_locks_others)) } },
        )
    }
}

// -- who's watching -------------------------------------------------------------------------------------------

/** "Who's watching?" at start: every profile, a lock on the ones with a PIN. */
@OptIn(ExperimentalLayoutApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun WhoScreen(profiles: List<ProfileInfo>, current: String,
              /** 0.86.0 (round 2, pick 1 A): this device starts as this kids profile; the others show after a long press. */
              onlyId: String = "",
              onPick: (ProfileInfo) -> Unit) {
    var all by remember(onlyId) { mutableStateOf(onlyId.isEmpty() || profiles.none { it.id == onlyId }) }
    val shownProfiles = if (all) profiles else profiles.filter { it.id == onlyId }
    Column(Modifier.fillMaxSize().background(AniColors.bg).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text(stringResource(R.string.who_title), style = MaterialTheme.typography.headlineMedium, color = AniColors.text)
        Gap(24)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            shownProfiles.forEachIndexed { i, p ->
                val shape = RoundedCornerShape(18.dp)
                Column(
                    Modifier
                        .width(150.dp)
                        .firstFocus(i == 0 || p.id == current, p.id)
                        .focusRing(18.dp)
                        .clip(shape)
                        .background(AniColors.s1)
                        .border(1.dp, if (p.id == current) AniColors.acc else AniColors.line, shape)
                        .combinedClickable(onClick = { onPick(p) }, onLongClick = { all = true })
                        .padding(vertical = 20.dp, horizontal = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Avatar(p, 64.dp)
                    Gap(8)
                    Text(p.name, style = MaterialTheme.typography.titleMedium, color = AniColors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val note = when { p.hasPin -> stringResource(R.string.who_pin); p.kids -> stringResource(R.string.who_kids); else -> "" }
                    Text(note, style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                }
            }
        }
    }
}

/** The PIN, typed with the remote's arrows and OK (or by touch): digits on big buttons. */
@Composable
fun PinDialog(profile: ProfileInfo, check: suspend (String) -> Boolean, onDone: () -> Unit, onDismiss: () -> Unit) =
    PinPad(stringResource(R.string.pin_title, profile.label), null, profile.id, { pin ->
        if (check(pin)) io.github.patschgoo.anibox.data.KidsLock.Check.Ok else io.github.patschgoo.anibox.data.KidsLock.Check.Wrong
    }, onDone, onDismiss)

/**
 * 0.86.0 (kids lock): the PIN pad with any [title] and [note] ("To leave Kids, enter the PIN of any grown-up."); a check
 * can also answer "wait" after five wrong PINs. [extra] goes under the keys (the "Time's up" screen's choices).
 */
@Composable
fun PinPad(
    title: String, note: String?, key: String,
    check: suspend (String) -> io.github.patschgoo.anibox.data.KidsLock.Check,
    onDone: () -> Unit, onDismiss: () -> Unit,
    initialWait: Int = 0,
) {
    var pin by remember(key) { mutableStateOf("") }
    var wrong by remember(key) { mutableStateOf(false) }
    var busy by remember(key) { mutableStateOf(false) }
    var wait by remember(key) { mutableStateOf(initialWait) }
    val scope = rememberCoroutineScope()
    androidx.compose.runtime.LaunchedEffect(wait > 0) {
        while (wait > 0) { kotlinx.coroutines.delay(1000); wait-- }
    }
    fun submit() {
        if (pin.length < 4 || busy || wait > 0) return
        busy = true
        scope.launch {
            val r = check(pin)
            busy = false
            when (r) {
                io.github.patschgoo.anibox.data.KidsLock.Check.Ok -> onDone()
                io.github.patschgoo.anibox.data.KidsLock.Check.Wrong -> { wrong = true; pin = "" }
                is io.github.patschgoo.anibox.data.KidsLock.Check.Wait -> { wrong = false; pin = ""; wait = r.seconds }
            }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AniColors.s1,
        title = { Text(title, color = AniColors.text) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                if (note != null) Text(note, style = MaterialTheme.typography.bodyMedium, color = AniColors.muted, modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp))
                Text("•".repeat(pin.length).ifEmpty { " " }, style = MaterialTheme.typography.headlineMedium, color = AniColors.text)
                if (wait > 0) Text(stringResource(R.string.klock_pin_wait, wait), style = MaterialTheme.typography.bodySmall, color = AniColors.red)
                else if (wrong) Text(stringResource(R.string.pin_wrong), style = MaterialTheme.typography.bodySmall, color = AniColors.red)
                Gap(8)
                PinKeys(busy) { k ->
                    if (busy || wait > 0) return@PinKeys
                    wrong = false
                    when (k) {
                        "⌫" -> pin = pin.dropLast(1)
                        "OK" -> submit()
                        else -> if (pin.length < 8) pin += k
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(modifier = Modifier.focusRing(20.dp), onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

/** The PIN window's keys (0.86.0: shared with the Ask a grown-up window). */
@Composable
fun PinKeys(busy: Boolean, onKey: (String) -> Unit) {
    val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("⌫", "0", "OK"))
    rows.forEachIndexed { r, row ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 4.dp)) {
            for (k in row) {
                val shape = RoundedCornerShape(12.dp)
                Box(
                    Modifier
                        .size(width = 64.dp, height = 52.dp)
                        .firstFocus(r == 0 && k == "1")
                        .focusRing(12.dp)
                        .clip(shape)
                        .background(if (k == "OK") AniColors.acc else AniColors.s2)
                        .clickable { onKey(k) },
                    contentAlignment = Alignment.Center,
                ) {
                    if (k == "OK" && busy) CircularProgressIndicator(Modifier.size(20.dp), color = AniColors.on, strokeWidth = 2.dp)
                    else Text(k, style = MaterialTheme.typography.titleMedium, color = if (k == "OK") AniColors.on else AniColors.text)
                }
            }
        }
    }
}

