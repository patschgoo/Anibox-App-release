package io.github.patschgoo.anibox.ui

import android.os.Build
import android.text.format.Formatter
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.data.UpdateFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 0.80.0: Tools and fixes → Old update files. Closed, its line says how much can be freed; the button stays in place
 * after it's pressed (only its words below change), so the remote's focus stays on it.
 */
@Composable
fun OldUpdatesFold() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<UpdateFiles.Item>?>(null) }
    var freed by remember { mutableStateOf(-1L) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { items = withContext(Dispatchers.IO) { runCatching { UpdateFiles.find(context.applicationContext) }.getOrDefault(emptyList()) } }
    val total = items?.sumOf { it.size } ?: 0L
    val size = { b: Long -> Formatter.formatShortFileSize(context, b) }
    val line = when {
        items == null -> stringResource(R.string.clean_looking)
        total > 0 -> stringResource(R.string.clean_found, size(total))
        freed >= 0 -> stringResource(R.string.clean_done, size(freed))
        else -> stringResource(R.string.clean_none)
    }
    Fold("tools.updates", stringResource(R.string.clean_kicker), line) {
        Card {
            Text(stringResource(R.string.clean_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            Gap(8)
            for (i in items.orEmpty()) {
                Text(
                    (if (i.inDownload) "Download/" + (if (i.file.parentFile?.name == "AniBox") "AniBox/" else "") + i.name else i.name) + " · " + size(i.size),
                    style = MaterialTheme.typography.bodySmall, color = AniColors.soft,
                )
            }
            Text(line, style = MaterialTheme.typography.titleSmall, color = if (total > 0) AniColors.text else AniColors.muted)
            if (Build.VERSION.SDK_INT >= 30 && !UpdateFiles.canReadDownload()) {
                Text(stringResource(R.string.clean_no_access), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            }
            Gap(8)
            QuietButton(stringResource(R.string.clean_button), enabled = total > 0 && !busy) {
                val list = items.orEmpty()
                busy = true
                scope.launch {
                    freed = withContext(Dispatchers.IO) { UpdateFiles.remove(list) }
                    items = withContext(Dispatchers.IO) { runCatching { UpdateFiles.find(context.applicationContext) }.getOrDefault(emptyList()) }
                    busy = false
                }
            }
        }
    }
}
