package io.github.patschgoo.anibox.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import io.github.patschgoo.anibox.player.Languages
import io.github.patschgoo.anibox.sync.Library
import io.github.patschgoo.anibox.sync.ProfileInfo
import io.github.patschgoo.anibox.sync.Show

/*
 * Picking shows in the Library and doing something to all of them (0.30.0, the PC's 1.53/1.54 selection bar):
 * Title, Lock, Watched, Collection, Hide from a kids profile, Check matches, Subtitles. Phone only (a long press
 * starts picking). Nothing is moved or renamed: the changes go to the PC as decisions, with Undo in History.
 */

interface SelectionActions {
    /** How many changed (locked shows and shows that ask first without [confirmAsk] are left out). */
    fun titles(ids: Set<String>, pick: String, confirmAsk: Boolean): Int
    fun locks(ids: Set<String>, state: String, confirmAsk: Boolean): Int
    fun watched(ids: Set<String>, on: Boolean)
    /** Into collection [col], or into a new one called [newName]. */
    fun collect(ids: Set<String>, col: String, newName: String): Int
    fun hide(ids: Set<String>, profile: String, hide: Boolean): Int
    fun checkMatches(ids: Set<String>)
    fun openShow(id: String)
}

/** The bar at the bottom while shows are picked. */
@Composable
fun SelectionBar(count: Int, onAll: () -> Unit, onClear: () -> Unit, onDo: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier.fillMaxWidth().padding(12.dp).clip(shape).background(AniColors.s2).border(1.dp, AniColors.line2, shape).padding(start = 4.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onClear) { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.sel_clear), tint = AniColors.soft) }
        Text(pluralStringResource(R.plurals.sel_picked, count, count), style = MaterialTheme.typography.titleSmall, color = AniColors.text, modifier = Modifier.weight(1f))
        TextButton(onClick = onAll) { Text(stringResource(R.string.sel_all)) }
        PrimaryButton(stringResource(R.string.sel_do), onClick = onDo)
    }
}

private enum class Act { MENU, TITLE, LOCK, WATCHED, COLLECTION, HIDE, SUBS }

/** What to do with the picked shows: a sheet with the actions, each with its own small panel. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SelectionSheet(lib: Library, ids: Set<String>, kids: List<ProfileInfo>, subLangs: List<String>, actions: SelectionActions, onClose: () -> Unit) {
    var act by rememberSaveable { mutableStateOf(Act.MENU) }
    var said by remember { mutableStateOf<String?>(null) }
    var ask by remember { mutableStateOf<Pair<Int, (Boolean) -> Unit>?>(null) }
    val shows = remember(lib, ids) { ids.mapNotNull { lib.show(it) } }
    val askCount = shows.count { it.ask && it.lock != "locked" }
    /** Runs [run] for every show; asks once when some ask first. */
    fun guarded(run: (Boolean) -> Int, done: (Int) -> String) {
        val n = run(false)
        if (askCount > 0) ask = askCount to { yes -> val m = if (yes) run(true) else 0; said = done(n + m) } else said = done(n)
    }
    ModalBottomSheet(onDismissRequest = onClose, containerColor = AniColors.s1) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(pluralStringResource(R.plurals.sel_picked, shows.size, shows.size), style = MaterialTheme.typography.titleLarge, color = AniColors.text)
            said?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = AniColors.green) }
            val titleN = stringResource(R.string.sel_done_title)
            val lockN = stringResource(R.string.sel_done_lock)
            val colN = stringResource(R.string.sel_done_collection)
            val hideN = stringResource(R.string.sel_done_hide)
            val watchedN = stringResource(R.string.sel_done_watched)
            when (act) {
                Act.MENU -> {
                    MenuRow(stringResource(R.string.sel_title), stringResource(R.string.sel_title_note)) { act = Act.TITLE }
                    if (!AniLook.simple) MenuRow(stringResource(R.string.dec_lock), stringResource(R.string.sel_lock_note)) { act = Act.LOCK }
                    MenuRow(stringResource(R.string.sel_watched), stringResource(R.string.sel_watched_note)) { act = Act.WATCHED }
                    MenuRow(stringResource(R.string.sel_collection), stringResource(R.string.sel_collection_note)) { act = Act.COLLECTION }
                    if (kids.isNotEmpty()) MenuRow(stringResource(R.string.sel_hide), stringResource(R.string.sel_hide_note)) { act = Act.HIDE }
                    if (!AniLook.simple) MenuRow(stringResource(R.string.sel_check), stringResource(R.string.sel_check_note)) { actions.checkMatches(ids); onClose() }
                    MenuRow(stringResource(R.string.sel_subs), stringResource(R.string.sel_subs_note)) { act = Act.SUBS }
                }
                Act.TITLE -> {
                    Back { act = Act.MENU; said = null }
                    Text(stringResource(R.string.sel_title_text), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                    ChoiceChips(listOf(
                        "original" to stringResource(R.string.title_original), "english" to stringResource(R.string.title_english),
                        "german" to stringResource(R.string.title_german), "" to stringResource(R.string.title_library),
                    ), null as String?) { pick -> guarded({ yes -> actions.titles(ids, pick ?: "", yes) }) { titleN.format(it) } }
                }
                Act.LOCK -> {
                    Back { act = Act.MENU; said = null }
                    Text(stringResource(R.string.sel_lock_text), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                    ChoiceChips(listOf("open" to stringResource(R.string.dec_lock_open), "semi" to stringResource(R.string.dec_lock_semi),
                        "locked" to stringResource(R.string.dec_lock_locked)), null as String?) { st ->
                        guarded({ yes -> actions.locks(ids, st ?: "semi", yes) }) { lockN.format(it) }
                    }
                }
                Act.WATCHED -> {
                    Back { act = Act.MENU; said = null }
                    Text(stringResource(R.string.sel_watched_text), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PrimaryButton(stringResource(R.string.sel_watched_all)) { actions.watched(ids, true); said = watchedN }
                        QuietButton(stringResource(R.string.sel_watched_none)) { actions.watched(ids, false); said = watchedN }
                    }
                }
                Act.COLLECTION -> {
                    Back { act = Act.MENU; said = null }
                    var name by rememberSaveable { mutableStateOf("") }
                    val hand = lib.collections.filter { it.byHand }
                    if (hand.isEmpty()) Text(stringResource(R.string.sel_no_collections), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                    for (c in hand) MenuRow(c.name, pluralStringResource(R.plurals.shows, c.shows.size, c.shows.size)) {
                        said = colN.format(actions.collect(ids, c.id, ""), c.name)
                    }
                    OutlinedTextField(
                        value = name, onValueChange = { name = it.take(120) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.sel_new_collection)) }, colors = fieldColors(),
                    )
                    PrimaryButton(stringResource(R.string.sel_make_collection), enabled = name.isNotBlank()) {
                        said = colN.format(actions.collect(ids, "", name), name.trim()); name = ""
                    }
                }
                Act.HIDE -> {
                    Back { act = Act.MENU; said = null }
                    var who by rememberSaveable { mutableStateOf(kids.first().id) }
                    Text(stringResource(R.string.sel_hide_text), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
                    ChoiceChips(kids.map { it.id to it.label }, who) { who = it }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PrimaryButton(stringResource(R.string.sel_hide_do)) { said = hideN.format(actions.hide(ids, who, true)) }
                        QuietButton(stringResource(R.string.sel_unhide_do)) { said = hideN.format(actions.hide(ids, who, false)) }
                    }
                }
                Act.SUBS -> {
                    Back { act = Act.MENU; said = null }
                    val want = subLangs.map { Languages.two(it) }.filter { it.isNotEmpty() }.distinct()
                    val lacking = shows.filter { s -> want.isNotEmpty() && want.none { w -> s.subs.any { Languages.two(it) == w } } }
                    Text(
                        if (want.isEmpty()) stringResource(R.string.sel_subs_none_set)
                        else stringResource(R.string.sel_subs_text, want.joinToString(", ") { Languages.name(it) }, lacking.size),
                        style = MaterialTheme.typography.bodySmall, color = AniColors.muted,
                    )
                    for (s in lacking.take(60)) MenuRow(s.title, s.subs.joinToString(", ") { Languages.name(it) }.ifEmpty { stringResource(R.string.sel_subs_no_files) }) {
                        actions.openShow(s.id); onClose()
                    }
                }
            }
        }
    }
    ask?.let { (n, go) ->
        AlertDialog(
            onDismissRequest = { ask = null; go(false) },
            title = { Text(stringResource(R.string.hist_ask_title)) },
            text = { Text(pluralStringResource(R.plurals.sel_ask, n, n)) },
            confirmButton = { TextButton(onClick = { ask = null; go(true) }) { Text(stringResource(R.string.sel_ask_yes)) } },
            dismissButton = { TextButton(onClick = { ask = null; go(false) }, modifier = Modifier.firstFocus(LocalTv.current)) { Text(stringResource(R.string.sel_ask_no)) } }, // review UX-014
            containerColor = AniColors.s1,
        )
    }
}

@Composable
private fun Back(onClick: () -> Unit) {
    TextButton(onClick = onClick) { Text("← " + stringResource(R.string.common_back)) }
}

@Composable
private fun MenuRow(title: String, note: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(shape).background(AniColors.s2).focusRing(12.dp).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = AniColors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (note.isNotEmpty()) Text(note, style = MaterialTheme.typography.bodySmall, color = AniColors.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** On a show's page: add it to a collection or take it out of one (hand-picked ones only). */
@Composable
fun CollectionDialog(lib: Library, show: Show, actions: SelectionActions, onRemove: (String) -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable(show.id) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sel_collection)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (c in lib.collections.filter { it.byHand }) {
                    val inIt = show.id in c.shows
                    MenuRow(c.name, stringResource(if (inIt) R.string.sel_col_take_out else R.string.sel_col_add)) {
                        if (inIt) onRemove(c.id) else actions.collect(setOf(show.id), c.id, "")
                        onDismiss()
                    }
                }
                OutlinedTextField(
                    value = name, onValueChange = { name = it.take(120) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.sel_new_collection)) }, colors = fieldColors(),
                )
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = { actions.collect(setOf(show.id), "", name); onDismiss() }) { Text(stringResource(R.string.sel_make_collection)) }
        },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.firstFocus(LocalTv.current)) { Text(stringResource(R.string.common_close)) } }, // review UX-014
        containerColor = AniColors.s1,
    )
}

/** Under a hand-made collection the Library shows: Rename, Pin to Home and Delete (the shows stay). */
@Composable
fun CollectionTools(col: io.github.patschgoo.anibox.sync.CollectionInfo, onRename: (String) -> Unit, onPin: (Boolean) -> Unit, onDelete: () -> Unit) {
    var renaming by remember(col.id) { mutableStateOf(false) }
    var deleting by remember(col.id) { mutableStateOf(false) }
    Row {
        TextButton(onClick = { renaming = true }) { Text(stringResource(R.string.col_rename)) }
        TextButton(onClick = { onPin(!col.pinned) }) { Text(stringResource(if (col.pinned) R.string.col_unpin else R.string.col_pin)) }
        TextButton(onClick = { deleting = true }) { Text(stringResource(R.string.col_delete), color = AniColors.red) }
    }
    if (renaming) {
        var name by remember(col.id) { mutableStateOf(col.name) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text(stringResource(R.string.col_rename)) },
            text = {
                OutlinedTextField(value = name, onValueChange = { name = it.take(120) }, singleLine = true, modifier = Modifier.fillMaxWidth(), colors = fieldColors())
            },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { onRename(name); renaming = false }) { Text(stringResource(R.string.common_save)) } },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text(stringResource(R.string.common_cancel)) } },
            containerColor = AniColors.s1,
        )
    }
    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text(stringResource(R.string.col_delete_title, col.name)) },
            text = { Text(stringResource(R.string.col_delete_text)) },
            confirmButton = { TextButton(onClick = { onDelete(); deleting = false }) { Text(stringResource(R.string.col_delete), color = AniColors.red) } },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text(stringResource(R.string.common_cancel)) } },
            containerColor = AniColors.s1,
        )
    }
}
