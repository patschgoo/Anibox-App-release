package io.github.patschgoo.anibox.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.patschgoo.anibox.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.github.patschgoo.anibox.net.NearbyDevice
import io.github.patschgoo.anibox.net.NearbyInfo

/** One folder in "Pick the folder": [label] = the drive's name and size on the first level, [sync] = an AniBox Sync folder. */
data class FolderItem(val name: String, val label: String, val sync: Boolean)

/** A folder's folders; [here] = this folder is, or holds, an AniBox Sync folder; [root] = the list of drives. */
data class FolderListing(val items: List<FolderItem>, val here: Boolean, val root: Boolean = false)

/**
 * Browse folders with the remote or a finger instead of typing a path ("a/b/c", "" = the top).
 * [pickLabel] says what the button does where the folder has no sync folder yet (null = only sync folders can be picked).
 */
@Composable
fun FolderBrowser(
    title: String,
    note: String,
    list: suspend (String) -> FolderListing,
    onPick: (path: String, listing: FolderListing) -> Unit,
    pickLabel: String?,
    busy: Boolean,
    error: String?,
    /**
     * 0.61.0 (user: "select the folder where libraries are in and then select the libraries itself"): with this set,
     * each folder inside an opened folder gets a tick box (and Open to go deeper); the button adds every ticked one
     * at once: (the opened folder's path, the ticked folders' names).
     */
    pickMany: ((path: String, names: List<String>) -> Unit)? = null,
) {
    var path by rememberSaveable { mutableStateOf("") }
    val ticked = remember(path) { androidx.compose.runtime.mutableStateListOf<String>() }
    var listing by remember { mutableStateOf<FolderListing?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(path) {
        listing = null
        problem = null
        listing = try {
            list(path)
        } catch (e: Exception) {
            problem = e.message ?: e.javaClass.simpleName
            FolderListing(emptyList(), false)
        }
    }
    val tv = LocalTv.current
    Text(title, style = MaterialTheme.typography.headlineSmall, color = AniColors.text)
    Gap(8)
    Text(note, style = MaterialTheme.typography.bodyMedium, color = AniColors.soft)
    Gap(12)
    if (path.isNotEmpty()) {
        Text(path.replace("/", "  ›  "), style = MaterialTheme.typography.titleSmall, color = AniColors.acc)
        Gap(8)
    }
    val l = listing
    if (l == null) {
        CircularProgressIndicator(Modifier.size(22.dp), color = AniColors.acc, strokeWidth = 2.dp)
        return
    }
    val many = pickMany != null && path.isNotEmpty() && !l.root
    if (many && ticked.isNotEmpty()) {
        PrimaryButton(androidx.compose.ui.res.pluralStringResource(R.plurals.home_browse_add_many, ticked.size, ticked.size), enabled = !busy) {
            pickMany!!(path, ticked.toList())
        }
        Gap(10)
    }
    if (path.isNotEmpty() && !l.root) {
        val canPick = l.here || pickLabel != null
        if (canPick) {
            PrimaryButton(if (l.here) stringResource(R.string.pair_use_folder) else pickLabel!!, Modifier.firstFocus(tv, path), enabled = !busy) { onPick(path, l) }
            Gap(10)
        }
        FolderRow(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.pair_up), "", Modifier.then(if (!canPick) Modifier.firstFocus(tv, path) else Modifier)) {
            path = path.substringBeforeLast('/', "")
        }
    }
    if (busy) {
        Gap(8)
        CircularProgressIndicator(Modifier.size(22.dp), color = AniColors.acc, strokeWidth = 2.dp)
    }
    (error ?: problem)?.let { ErrorBox(it) }
    if (l.items.isEmpty()) {
        Gap(8)
        Text(stringResource(if (l.root || path.isEmpty()) R.string.pair_no_drives else R.string.pair_no_folders), style = MaterialTheme.typography.bodyMedium, color = AniColors.muted)
    }
    if (many && l.items.isNotEmpty()) {
        Gap(8)
        Text(stringResource(R.string.home_browse_many_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
    }
    l.items.forEachIndexed { i, item ->
        Gap(8)
        if (many) {
            // a tick box row plus Open: tick the libraries here, or go deeper
            val on = item.name in ticked
            val shape = RoundedCornerShape(12.dp)
            Row(
                Modifier.fillMaxWidth().clip(shape).background(if (on) AniColors.s2 else AniColors.s1).border(1.dp, AniColors.line2, shape)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier.weight(1f).heightIn(min = 48.dp).focusRing(10.dp, inset = true)
                        .clickable { if (on) ticked.remove(item.name) else ticked.add(item.name) }.padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    androidx.compose.material3.Checkbox(
                        checked = on, onCheckedChange = null,
                        colors = androidx.compose.material3.CheckboxDefaults.colors(checkedColor = AniColors.acc, checkmarkColor = AniColors.on),
                    )
                    HGap(8)
                    Text(item.name, style = MaterialTheme.typography.titleSmall, color = AniColors.text, modifier = Modifier.weight(1f))
                }
                androidx.compose.material3.TextButton(
                    onClick = { path = "$path/${item.name}" }, modifier = Modifier.focusRing(20.dp),
                ) { Text(stringResource(R.string.home_browse_into), color = AniColors.acc) }
            }
            return@forEachIndexed
        }
        FolderRow(
            if (l.root || (path.isEmpty() && item.label.isNotEmpty())) Icons.Filled.Storage else if (item.sync) Icons.Filled.CheckCircle else Icons.Filled.Folder,
            if (l.root) item.label.ifEmpty { item.name } else item.name,
            if (item.sync) stringResource(R.string.pair_sync_here) else if (l.root) item.name else "",
            if (i == 0 && path.isEmpty()) Modifier.firstFocus(tv) else Modifier,
        ) { path = if (path.isEmpty()) item.name else "$path/${item.name}" }
    }
}

@Composable
private fun FolderRow(icon: ImageVector, title: String, hint: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier.fillMaxWidth().heightIn(min = 52.dp).focusRing(12.dp).clip(shape).background(AniColors.s1)
            .border(1.dp, AniColors.line2, shape).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = AniColors.acc, modifier = Modifier.size(22.dp))
        HGap(12)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = AniColors.text)
            if (hint.isNotEmpty()) Text(hint, style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        }
    }
}

private fun kindIcon(d: NearbyDevice): ImageVector = when {
    d.isPc -> Icons.Filled.Computer
    d.isTv -> Icons.Filled.Tv
    else -> Icons.Filled.PhoneAndroid
}

/** What a typed code did (0.44.0): [error] when nothing was linked, else [info] says what was linked. */
data class CodeResult(val error: String? = null, val info: String? = null)

/**
 * "Found on your Wi-Fi" (setup) and "Link with another device" (Settings → Link a phone or PC): the other AniBox
 * devices plus the 6-digit code field. Tapping a device asks for the code on its screen (1.63/0.35: the code proves the
 * announcement is that device's own); typing a code without tapping finds the device it belongs to, also when the
 * Wi-Fi drops multicast. 0.44.0 (user: "i cant link without libraries"): a code that fits always links the two
 * devices (AniBox Link), also when neither has a library. [linkOnly]: Settings, only the link (the library stays);
 * in the setup a device with a library is "Use the library from …" (link + library), one without it is "Link with …".
 * [linked]: the ids of devices already linked with this one.
 */
@Composable
fun NearbyChoices(
    found: List<NearbyDevice>,
    onCode: (String, String?, Boolean, (CodeResult) -> Unit) -> Unit,
    firstFocus: Boolean,
    linkOnly: Boolean = false,
    linked: Set<String> = emptySet(),
    /** 0.46.0: one tap asks a device that can be asked ("Link with this phone?" there); null = only codes. */
    onAsk: ((NearbyDevice) -> Unit)? = null,
) {
    val usable = found.filter { it.canPair || it.pairable || it.target != null }
    val tv = LocalTv.current
    var picked by remember { mutableStateOf<NearbyDevice?>(null) }
    var code by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    if (usable.isNotEmpty()) {
        Kicker(stringResource(if (linkOnly) R.string.pair_link_other else R.string.pair_found_kicker))
        if (onAsk != null && usable.any { it.canAsk }) {
            Gap(4)
            Text(stringResource(R.string.ask_tap_hint), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        }
        Gap(8)
        usable.forEachIndexed { i, d ->
            val lib = !linkOnly && d.target != null
            val hint = listOfNotNull(
                if (d.id in linked) stringResource(R.string.pair_linked) else null,
                if (d.viaTailscale) stringResource(R.string.pair_via_ts) else null,
                d.target?.display ?: stringResource(R.string.pair_no_library_there),
            ).joinToString(" · ")
            FolderRow(
                kindIcon(d), stringResource(if (lib) R.string.pair_found_use else R.string.pair_found_link, d.name), hint,
                if (i == 0 && firstFocus) Modifier.firstFocus(tv) else Modifier,
            ) {
                error = null; info = null
                // 0.46.0: a device that can be asked links with one tap (its library still needs its code)
                if (onAsk != null && d.canAsk && !lib) { picked = null; onAsk(d) } else picked = d
            }
            Gap(8)
        }
    }
    if (usable.isEmpty() && linkOnly) {
        Kicker(stringResource(R.string.pair_link_other))
        Gap(6)
        Text(stringResource(R.string.pair_seen_none), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        Gap(8)
    }
    // 0.56.0 (I56): in Settings the code is a backup now, under "Other ways to link" (the setup keeps it in view)
    var others by rememberSaveable { mutableStateOf(false) }
    if (linkOnly && picked == null && !others && usable.any { it.canAsk }) {
        QuietButton(stringResource(R.string.pair_other_ways), Modifier.focusRing()) { others = true }
        Gap(16)
        return
    }
    if (linkOnly) {
        Text(stringResource(R.string.pair_other_ways), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
        Text(stringResource(R.string.pair_other_ways_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        Gap(6)
    }
    picked?.let { d ->
        Text(stringResource(R.string.pair_code_for, d.name), style = MaterialTheme.typography.bodyMedium, color = AniColors.soft)
        Gap(6)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Field(code, { code = it.filter { c -> c.isDigit() || c == ' ' }.take(7) },
            stringResource(if (linkOnly) R.string.pair_code_field_link else R.string.pair_code_field), "482 913",
            Modifier.weight(1f), last = true, number = true)
        HGap(10)
        QuietButton(stringResource(if (linkOnly) R.string.pair_link_button else R.string.common_next), enabled = !busy && code.count { it.isDigit() } == 6) {
            busy = true
            error = null
            info = null
            onCode(code, picked?.id, !linkOnly) { r -> error = r.error; info = r.info; busy = false; if (r.error == null) code = "" }
        }
    }
    if (busy) Text(stringResource(R.string.pair_code_checking), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
    error?.let { ErrorBox(it) }
    info?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = AniColors.acc) }
    Gap(16)
}

/**
 * Settings → "Link a phone or PC": this device's QR code (the sync folder's place, never a password), its name,
 * address and 6-digit code, and the other AniBox devices it sees on the Wi-Fi.
 */
@Composable
fun LinkDialog(
    qr: String?, name: String, address: String, code: String, found: List<NearbyDevice>, showing: Boolean,
    /** 0.44.0: "Link with another device" here too (type its code); null = only this device's code (setup). */
    onCode: ((String, String?, Boolean, (CodeResult) -> Unit) -> Unit)? = null,
    linked: Set<String> = emptySet(),
    onAsk: ((NearbyDevice) -> Unit)? = null,
    onClose: () -> Unit,
) {
    // 0.44.1 (user's photo of the Shield: the QR code was cut off at the top and Close sat at the bottom edge): the
    // dialog uses the whole screen size. Wide screens (TV, tablet, phone held sideways) put the QR, name and code on the
    // left, always fully visible, and scroll only the right side (notes, other devices, Close). Narrow screens stack
    // everything and scroll it as one.
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val shape = RoundedCornerShape(16.dp)
        BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 16.dp), contentAlignment = Alignment.Center) {
            val boxW = maxWidth
            val boxH = maxHeight
            val wide = boxW >= 600.dp
            val card = Modifier.widthIn(max = if (wide) 900.dp else 560.dp).heightIn(max = boxH)
                .clip(shape).background(AniColors.s1).border(1.dp, AniColors.line2, shape)
            val rest: @Composable () -> Unit = {
                Text(
                    stringResource(if (qr == null) R.string.pair_link_no_folder else R.string.pair_link_note),
                    style = MaterialTheme.typography.bodyMedium, color = AniColors.soft,
                )
                if (!showing) Text(stringResource(R.string.pair_link_hidden), style = MaterialTheme.typography.bodySmall, color = AniColors.orange)
                if (onCode != null) {
                    NearbyChoices(found, onCode, firstFocus = false, linkOnly = true, linked = linked, onAsk = onAsk)
                } else {
                    SeenList(found)
                }
                PrimaryButton(stringResource(R.string.common_close), Modifier.firstFocus(true)) { onClose() }
            }
            if (wide) {
                // QR as big as the height allows next to the title, name and code (≤ 240 dp)
                val side = (boxH - 300.dp).coerceIn(120.dp, 220.dp)
                Row(card.padding(20.dp)) {
                    Column(Modifier.widthIn(min = side + 20.dp, max = 300.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(stringResource(R.string.pair_link_title), style = MaterialTheme.typography.titleLarge, color = AniColors.text, textAlign = TextAlign.Center)
                        Gap(12)
                        if (qr != null) {
                            Box(Modifier.background(Color.White).padding(10.dp)) { QrImage(qr, Modifier.size(side)) }
                            Gap(12)
                        }
                        LinkInfo(name, address, code, Modifier.fillMaxWidth(), center = true)
                    }
                    HGap(24)
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        rest()
                    }
                }
            } else {
                Column(
                    card.verticalScroll(rememberScrollState()).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(stringResource(R.string.pair_link_title), style = MaterialTheme.typography.titleLarge, color = AniColors.text)
                    // 0.36.1: a phone held upright has no room for the code beside the QR, so the QR goes on top, centred.
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (qr != null) {
                            val side = (boxW - 72.dp).coerceIn(140.dp, 240.dp)
                            Box(Modifier.background(Color.White).padding(10.dp)) { QrImage(qr, Modifier.size(side)) }
                            Gap(16)
                        }
                        LinkInfo(name, address, code, Modifier.fillMaxWidth(), center = true)
                    }
                    rest()
                }
            }
        }
    }
}

/** "AniBox on your Wi-Fi" without a code field (the setup's own-code window). */
@Composable
private fun SeenList(found: List<NearbyDevice>) {
    Kicker(stringResource(R.string.pair_seen_kicker))
    if (found.isEmpty()) {
        Text(stringResource(R.string.pair_seen_none), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
    }
    found.forEach { d ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(kindIcon(d), contentDescription = null, tint = AniColors.acc, modifier = Modifier.size(20.dp))
            HGap(10)
            Column(Modifier.weight(1f)) {
                Text(d.name, style = MaterialTheme.typography.titleSmall, color = AniColors.text)
                Text(
                    listOfNotNull(d.address.ifEmpty { null }, d.version.ifEmpty { null }?.let { "AniBox $it" }, d.target?.display).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = AniColors.muted,
                )
            }
        }
    }
}

/** The link window's name, address and code: beside the QR on wide screens, centred under it on narrow ones. */
@Composable
private fun LinkInfo(name: String, address: String, code: String, modifier: Modifier, center: Boolean) {
    val align = if (center) TextAlign.Center else TextAlign.Start
    Column(modifier, horizontalAlignment = if (center) Alignment.CenterHorizontally else Alignment.Start) {
        Text(name, style = MaterialTheme.typography.titleMedium, color = AniColors.text, textAlign = align)
        if (address.isNotEmpty()) Text(address, style = MaterialTheme.typography.bodyMedium, color = AniColors.soft, textAlign = align)
        Gap(12)
        Text(stringResource(R.string.pair_link_code), style = MaterialTheme.typography.bodySmall, color = AniColors.muted, textAlign = align)
        val locked by NearbyInfo.pairLocked.collectAsState()
        Text(
            if (code.isEmpty()) "…" else NearbyInfo.spaced(code), style = MaterialTheme.typography.headlineMedium,
            color = AniColors.text, maxLines = 1, softWrap = false, textAlign = align,
        )
        Gap(4)
        Text(stringResource(if (code.isEmpty() && locked) R.string.pair_locked else R.string.pair_link_code_note),
            style = MaterialTheme.typography.bodySmall, color = AniColors.muted, textAlign = align)
    }
}

/** Settings → "Phones, PCs and TVs": open the link screen, and whether the others may see this device. */
@Composable
fun LinkCard(
    qr: () -> String?,
    name: String,
    address: () -> String,
    code: String?,
    found: List<NearbyDevice>,
    showing: Boolean,
    onShowing: (Boolean) -> Unit,
    /** Security review #2: the code exists only while the link window shows (a new one each time it opens). */
    onOpenPairing: () -> Unit = {},
    onClosePairing: () -> Unit = {},
    /** 0.44.0: link with another device by typing its code (null = not offered here). */
    onCode: ((String, String?, Boolean, (CodeResult) -> Unit) -> Unit)? = null,
    linked: Set<String> = emptySet(),
    /** 0.46.0: one-tap linking, and the name / accept settings under the switch. */
    onAsk: ((NearbyDevice) -> Unit)? = null,
    more: (@Composable () -> Unit)? = null,
    /** 0.60.0 (D1): raised by "Show this device's code" in Use a code: the link window opens. */
    openRequest: Int = 0,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(openRequest) { if (openRequest > 0) open = true }
    Card {
        Kicker(stringResource(R.string.pair_card_kicker))
        Gap(6)
        Text(
            if (found.isEmpty()) stringResource(R.string.pair_seen_none) else stringResource(R.string.pair_card_seen, found.joinToString(", ") { it.name }),
            style = MaterialTheme.typography.bodySmall, color = AniColors.muted,
        )
        Gap(10)
        PrimaryButton(stringResource(R.string.pair_link_title)) { open = true }
        Gap(6)
        SwitchRow(stringResource(R.string.pair_show_me), stringResource(R.string.pair_show_me_note), showing, onShowing)
        more?.invoke()
    }
    if (open) {
        DisposableEffect(Unit) {
            onOpenPairing()
            onDispose { onClosePairing() }
        }
        // audit CODE-003: the QR text needs the Keystore, the members file and the link's lock (busy with every
        // packet): read on IO before the window shows, never while composing on the main thread
        val ready by produceState<Pair<String?, String>?>(null) {
            value = withContext(Dispatchers.IO) {
                (try { qr() } catch (_: Exception) { null }) to (try { address() } catch (_: Exception) { "" })
            }
        }
        ready?.let { (qrText, addr) ->
            LinkDialog(qrText, name, addr, code.orEmpty(), found, showing, onCode, linked, onAsk) { open = false }
        }
    }
}
