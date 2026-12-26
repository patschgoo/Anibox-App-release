package io.github.patschgoo.anibox.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.patschgoo.anibox.BuildConfig
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.help.Help
import io.github.patschgoo.anibox.help.HelpLine
import io.github.patschgoo.anibox.help.HelpTopic

/** Opens the help for a screen ("library", "settings" …); null where no help can open (tests, previews). */
val LocalHelp = staticCompositionLocalOf<((String) -> Unit)?> { null }

private var cached: Pair<String, Help>? = null

/** The help in the device's language (German or English), only what this device needs. */
fun loadHelp(context: Context, tv: Boolean): Help {
    val lang = Help.language()
    val all = cached?.takeIf { it.first == lang }?.second ?: runCatching {
        Help.parse(context.assets.open("help/$lang.md").bufferedReader().use { it.readText() })
    }.getOrElse { Help(emptyList(), emptyList(), emptyList()) }.also { cached = lang to it }
    return all.forDevice(tv)
}

/** The round "?" next to a page's title. */
@Composable
fun HelpButton(screen: String, modifier: Modifier = Modifier) {
    val open = LocalHelp.current ?: return
    val desc = stringResource(R.string.help_button)
    IconButton(modifier = modifier.focusRing(24.dp).semantics { contentDescription = desc }, onClick = { open(screen) }) {
        Box(Modifier.size(30.dp).clip(CircleShape).border(1.dp, AniColors.line2, CircleShape), contentAlignment = Alignment.Center) {
            Text("?", style = MaterialTheme.typography.titleMedium, color = AniColors.soft)
        }
    }
}

/** "Bold" between ** pairs, the way the help files mark buttons. */
fun helpText(text: String): AnnotatedString = buildAnnotatedString {
    text.split("**").forEachIndexed { i, part ->
        if (i % 2 == 1) withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = AniColors.text)) { append(part) } else append(part)
    }
}

/** One topic: summary, steps, good to know, see also. [onGoto] gets a tab, [onTopic] a topic id. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HelpTopicBody(topic: HelpTopic, help: Help, onGoto: ((String) -> Unit)?, onTopic: ((String) -> Unit)?, kicker: String? = null) {
    val tv = LocalTv.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        kicker?.let { Kicker(it) }
        Text(topic.title, style = if (tv) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineSmall, color = AniColors.text)
        Text(helpText(topic.summary), style = MaterialTheme.typography.bodyLarge, color = AniColors.soft)
        topic.steps.forEachIndexed { i, step -> StepRow(i + 1, step, onGoto) }
        Notes(topic.notes, onGoto)
        topic.parts.forEach { p ->
            Gap(8)
            Text(p.title, style = MaterialTheme.typography.titleMedium, color = AniColors.text)
            p.steps.forEachIndexed { i, step -> StepRow(i + 1, step, onGoto) }
            Notes(p.notes, onGoto)
        }
        val see = topic.see.mapNotNull { help.topic(it) }
        if (see.isNotEmpty() && onTopic != null) {
            Gap(4)
            Kicker(stringResource(R.string.help_see_also), color = AniColors.muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                see.forEach { t ->
                    FilterChip(
                        selected = false, onClick = { onTopic(t.id) }, modifier = Modifier.focusRing(8.dp),
                        label = { Text(t.title, maxLines = 1) },
                        colors = FilterChipDefaults.filterChipColors(containerColor = AniColors.s1, labelColor = AniColors.soft),
                    )
                }
            }
        }
    }
}

@Composable
private fun Notes(notes: List<HelpLine>, onGoto: ((String) -> Unit)?) {
    if (notes.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Gap(4)
        Kicker(stringResource(R.string.help_good_to_know), color = AniColors.muted)
        notes.forEach { n ->
            Row {
                Text("•  ", style = MaterialTheme.typography.bodyMedium, color = AniColors.muted)
                Text(helpText(n.text), style = MaterialTheme.typography.bodyMedium, color = AniColors.soft)
            }
            n.goto?.let { g -> if (onGoto != null) GotoButton(g, onGoto) }
        }
    }
}

@Composable
private fun StepRow(n: Int, step: HelpLine, onGoto: ((String) -> Unit)?) {
    Column {
        Row {
            Text("$n.", style = MaterialTheme.typography.bodyLarge, color = AniColors.acc, modifier = Modifier.width(28.dp))
            Text(helpText(step.text), style = MaterialTheme.typography.bodyLarge, color = AniColors.text)
        }
        step.goto?.let { g -> if (onGoto != null) Box(Modifier.padding(start = 28.dp, top = 4.dp)) { GotoButton(g, onGoto) } }
    }
}

@Composable
private fun GotoButton(tab: String, onGoto: (String) -> Unit) {
    QuietButton(stringResource(R.string.help_take_me)) { onGoto(tab) }
}

/**
 * The Help page: search, groups and every topic (phone), or the topic list on the left and the focused
 * topic on the right (TV). [start] opens that topic first.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HelpScreen(help: Help, start: String?, onGoto: (String) -> Unit) {
    if (LocalTv.current) return TvHelp(help, start, onGoto)
    var open by rememberSaveable(start) { mutableStateOf(start) }
    var query by rememberSaveable { mutableStateOf("") }
    var group by rememberSaveable { mutableStateOf("") }
    val topic = open?.let { help.topic(it) }
    if (topic != null) {
        androidx.activity.compose.BackHandler { open = null }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
            IconButton(modifier = Modifier.focusRing(24.dp), onClick = { open = null }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back), tint = AniColors.text)
            }
            HelpTopicBody(topic, help, onGoto, { open = it }, kicker = help.groups.firstOrNull { it.id == topic.group }?.name)
            Gap(24)
        }
        return
    }
    val shown = remember(help, query, group) { help.search(query).filter { group.isEmpty() || it.group == group } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Text(stringResource(R.string.help_title), style = MaterialTheme.typography.headlineMedium, color = AniColors.text) }
        item {
            OutlinedTextField(
                value = query, onValueChange = { query = it }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                placeholder = { Text(stringResource(R.string.help_search)) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            )
        }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                help.groups.filter { g -> help.topics.any { it.group == g.id } }.forEach { g ->
                    FilterChip(
                        selected = group == g.id, onClick = { group = if (group == g.id) "" else g.id },
                        label = { Text(g.name, maxLines = 1) },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = AniColors.s1, labelColor = AniColors.soft,
                            selectedContainerColor = AniColors.acc.copy(alpha = 0.16f), selectedLabelColor = AniColors.acc,
                        ),
                    )
                }
            }
        }
        if (query.isEmpty() && group.isEmpty()) help.newsFor(BuildConfig.VERSION_NAME)?.let { news ->
            item {
                Card {
                    Kicker(stringResource(R.string.help_new, news.version))
                    Gap(4)
                    Text(news.title, style = MaterialTheme.typography.titleMedium, color = AniColors.text)
                    news.items.forEach { Text(helpText("•  " + it.text), style = MaterialTheme.typography.bodyMedium, color = AniColors.soft, modifier = Modifier.padding(top = 4.dp)) }
                }
            }
        }
        if (shown.isEmpty()) item { Text(stringResource(R.string.help_none), color = AniColors.muted) }
        items(shown, key = { it.id }) { t ->
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(AniColors.s1).border(1.dp, AniColors.line, RoundedCornerShape(14.dp))
                    .clickable { open = t.id }.padding(16.dp),
            ) {
                Text(t.title, style = MaterialTheme.typography.titleMedium, color = AniColors.text)
                Text(help.groups.firstOrNull { it.id == t.group }?.name.orEmpty(), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            }
        }
    }
}

@Composable
private fun TvHelp(help: Help, start: String?, onGoto: (String) -> Unit) {
    var shown by rememberSaveable(start) { mutableStateOf(start ?: help.topics.firstOrNull()?.id) }
    val topic = shown?.let { help.topic(it) }
    Row(Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp)) {
        LazyColumn(Modifier.width(360.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Kicker(stringResource(R.string.help_title).uppercase(), Modifier.padding(bottom = 4.dp)) }
            help.groups.forEach { g ->
                val list = help.topics.filter { it.group == g.id }
                if (list.isEmpty()) return@forEach
                item(key = "g-" + g.id) { Text(g.name, style = MaterialTheme.typography.labelLarge, color = AniColors.muted, modifier = Modifier.padding(top = 8.dp)) }
                items(list, key = { it.id }) { t ->
                    val here = t.id == shown
                    Box(
                        Modifier.fillMaxWidth().heightIn(min = 52.dp)
                            .firstFocus(t.id == (start ?: help.topics.firstOrNull()?.id))
                            .onFocusChanged { if (it.isFocused) shown = t.id }
                            .focusRing(12.dp, grow = 1.02f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (here) AniColors.s2 else AniColors.s1)
                            .clickable { shown = t.id }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) { Text(t.title, style = MaterialTheme.typography.titleSmall, color = if (here) AniColors.text else AniColors.soft) }
                }
            }
            item { Text(stringResource(R.string.help_menu_hint), style = MaterialTheme.typography.bodySmall, color = AniColors.muted, modifier = Modifier.padding(vertical = 16.dp)) }
        }
        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(start = 32.dp, bottom = 24.dp)) {
            topic?.let { HelpTopicBody(it, help, onGoto, { id -> shown = id }) }
        }
    }
}

/** "Help for this page": a sheet on the phone, a dialog on the TV. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HelpSheet(help: Help, topic: HelpTopic, onGoto: (String) -> Unit, onAll: (String) -> Unit, onClose: () -> Unit) {
    var current by remember(topic) { mutableStateOf(topic) }
    val body: @Composable () -> Unit = {
        HelpTopicBody(current, help, { onClose(); onGoto(it) }, { id -> help.topic(id)?.let { current = it } }, kicker = stringResource(R.string.help_for_page).uppercase())
        Gap(12)
        QuietButton(stringResource(R.string.help_all), Modifier.firstFocus(LocalTv.current)) { onClose(); onAll(current.id) }
    }
    if (LocalTv.current) {
        Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            val shape = RoundedCornerShape(16.dp)
            Column(
                Modifier.widthIn(max = 760.dp).padding(32.dp).clip(shape).background(AniColors.s1).border(1.dp, AniColors.line2, shape)
                    .verticalScroll(rememberScrollState()).padding(28.dp),
            ) { body() }
        }
    } else {
        ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false), containerColor = AniColors.s1) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 28.dp)) { body() }
        }
    }
}
