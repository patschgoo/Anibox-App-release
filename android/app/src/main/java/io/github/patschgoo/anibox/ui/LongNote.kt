package io.github.patschgoo.anibox.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.patschgoo.anibox.R

/**
 * 0.70.0 (screen review item 12, the same as the PC's Settings): a long explanation shows its first sentence in full,
 * never cut with "…", and "How this works" opens the rest. A text without a sentence break shows whole.
 */
object LongNotes {
    private val BREAK = Regex("""[.!?:](?=\s+["“„(]?[A-ZÄÖÜ0-9])""")

    /** The first sentence and the rest, or null when [text] is short or has no break that leaves two real parts. */
    fun split(text: String, min: Int = 110): Pair<String, String>? {
        if (text.length < min) return null
        for (m in BREAK.findAll(text)) {
            if (m.range.first < 25) continue
            val cut = m.range.first + 1
            return if (text.length - cut >= 25) text.substring(0, cut) to text.substring(cut).trim() else null
        }
        return null
    }
}

@Composable
internal fun LongNote(note: String) {
    val parts = LongNotes.split(note)
    if (parts == null) {
        Text(note, style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        return
    }
    var open by rememberSaveable(note) { mutableStateOf(false) }
    Column {
        Text(if (open) note else parts.first, style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        Text(
            stringResource(if (open) R.string.note_less else R.string.note_how),
            style = MaterialTheme.typography.labelMedium, color = AniColors.acc,
            modifier = Modifier.focusRing(6.dp).clickable { open = !open }.padding(vertical = 4.dp),
        )
    }
}
