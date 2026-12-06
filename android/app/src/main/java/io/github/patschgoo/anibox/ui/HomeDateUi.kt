package io.github.patschgoo.anibox.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.home.HomeDates
import io.github.patschgoo.anibox.sync.Show
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Wrong date?" on a home video's page (0.60.0, review D8): set its date by hand. Kept as AniBox's own info on this
 * device (never written over a file); sorting uses it, and library.json when this device keeps the library.
 * [onChanged]: the library is shown again with it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeDateCard(show: Show, dates: HomeDates, modifier: Modifier = Modifier, onChanged: () -> Unit) {
    val scope = rememberCoroutineScope()
    var open by remember(show.id) { mutableStateOf(false) }
    var typed by remember(show.id) { mutableStateOf("") }
    var problem by remember(show.id) { mutableStateOf(false) }
    val byHand = remember(show.id, show.date) { dates.get(show.id) != null }
    Card(modifier) {
        Kicker(stringResource(R.string.hdate_kicker))
        Gap(4)
        Text(
            if (show.date.isEmpty()) stringResource(R.string.hdate_none) else stringResource(
                if (byHand) R.string.hdate_by_hand else R.string.hdate_from_names, show.date,
            ),
            style = MaterialTheme.typography.bodySmall, color = AniColors.muted,
        )
        Gap(6)
        if (!open) {
            QuietButton(stringResource(R.string.hdate_wrong), Modifier.focusRing()) { typed = show.date; problem = false; open = true }
        } else {
            Field(typed, { typed = it.take(10); problem = false }, stringResource(R.string.hdate_field), "2019-07-14", last = true)
            if (problem) Text(stringResource(R.string.hdate_bad), style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
            Gap(4)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton(stringResource(R.string.hdate_save), Modifier.focusRing()) {
                    val t = typed
                    scope.launch {
                        val ok = HomeDates.clean(t) != null && withContext(Dispatchers.IO) { dates.set(show.id, t) }
                        if (!ok) problem = true else { open = false; withContext(Dispatchers.IO) { onChanged() } }
                    }
                }
                if (byHand) QuietButton(stringResource(R.string.hdate_reset), Modifier.focusRing()) {
                    scope.launch {
                        withContext(Dispatchers.IO) { dates.set(show.id, null); onChanged() }
                        open = false
                    }
                }
                QuietButton(stringResource(R.string.link_cancel), Modifier.focusRing()) { open = false }
            }
        }
    }
}
