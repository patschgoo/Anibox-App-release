package io.github.patschgoo.anibox.ui

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Help
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.RateReview
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import io.github.patschgoo.anibox.R
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import kotlinx.coroutines.launch
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.focus.focusRestorer

/** True on a TV (the Shield, Android TV, Google TV): bigger text, a side menu, remote-first. */
val LocalTv = staticCompositionLocalOf { false }

fun isTv(context: Context): Boolean {
    val ui = context.getSystemService(UiModeManager::class.java)
    if (ui?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION) return true
    return context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
}

/** A camera that can scan the PC's QR code (TVs have none). */
fun hasCamera(context: Context): Boolean = context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)

/**
 * The remote's focus: a 3 dp white ring with a 3 dp gap around the element, and a slight grow (like the
 * TV mockups and CastApp TV). Put it before `clickable` in the chain. Touch never focuses a clickable, so
 * phones only see it with a keyboard or a D-pad.
 *
 * [inset] draws the ring inside the bounds and doesn't grow: for rows as wide as the screen.
 */
fun Modifier.focusRing(corner: Dp = 12.dp, inset: Boolean = false, grow: Float = 1.04f): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused && !inset) grow else 1f, label = "focus")
    // 0.79.0: every ringed element is a spot the TV's focus keeper knows (Left to the menu, focus kept after a press)
    val spots = LocalTvSpots.current
    val back = LocalCanScrollBack.current
    val ownView = androidx.compose.ui.platform.LocalView.current
    val spot = remember { TvSpot(FocusRequester(), ownView) }
    spot.canScrollBack = back
    if (spots != null) {
        DisposableEffect(spots) {
            spots.add(spot)
            onDispose { spots.remove(spot) }
        }
    }
    this
        .then(if (spots != null) Modifier.focusRequester(spot.requester).onGloballyPositioned { spot.coords = it; spots.moved(spot) } else Modifier)
        .onFocusChanged {
            focused = it.isFocused
            spot.focused = it.isFocused
            if (it.isFocused) spots?.focusedOn(spot)
        }
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .drawWithContent {
            drawContent()
            if (focused) {
                val w = RING_WIDTH.toPx()
                val o = if (inset) -w / 2 else RING_GAP.toPx() + w / 2
                drawRoundRect(
                    Color.White,
                    topLeft = Offset(-o, -o),
                    size = Size(size.width + 2 * o, size.height + 2 * o),
                    cornerRadius = CornerRadius((corner.toPx() + o).coerceAtLeast(0f)),
                    style = Stroke(w),
                )
            }
        }
}

private val RING_WIDTH = 3.dp
private val RING_GAP = 3.dp

/**
 * Gives this element the remote's focus when it first shows (on a TV only), so the first press of the
 * remote does something. Put it before `clickable`. [whenFree]: only while nothing on the page has the focus
 * (for items of long lists, which show again each time you scroll back to them).
 */
fun Modifier.firstFocus(enabled: Boolean, key: Any? = Unit, whenFree: Boolean = false): Modifier = composed {
    if (!enabled) return@composed this
    val requester = remember { FocusRequester() }
    val spots = LocalTvSpots.current
    LaunchedEffect(key) {
        // 0.79.0 [whenFree]: an item of a long list comes back into view while you scroll: don't pull the focus to it
        if (whenFree && spots?.contentHas == true) return@LaunchedEffect
        // Lazy rows place their items a frame later.
        repeat(5) {
            if (runCatching { requester.requestFocus() }.isSuccess) return@LaunchedEffect
            delay(50)
        }
    }
    this.focusRequester(requester)
}

@Composable
fun tvOr(tv: Int, phone: Int): Dp = (if (LocalTv.current) tv else phone).dp

/**
 * The TV's side menu (Home 0, Library 1, Review 2, Settings 3, Help 4: [selected]), like the TV mockup; without
 * Review and Settings for a kids profile ([grownUp] false).
 * 0.70.0 (screen review item 10): with [compact] (Settings, which has its own list of groups) it is a thin strip of
 * icons and opens to full width while the remote is on it, so Settings shows only one menu.
 */
@Composable
fun TvMenu(selected: Int, onSelect: (Int) -> Unit, onSearch: () -> Unit = {}, compact: Boolean = false, focus: FocusRequester? = null,
           /** Audit item 6 A: false for a kids profile, which gets no Review and no Settings. */
           grownUp: Boolean = true) {
    var inside by remember { mutableStateOf(false) }
    val narrow = compact && !inside
    Column(
        Modifier
            .width(if (narrow) 76.dp else 176.dp)
            .fillMaxHeight()
            .background(AniColors.s1)
            .onFocusChanged { inside = it.hasFocus }
            .padding(horizontal = 16.dp, vertical = 27.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.padding(start = 6.dp, bottom = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Logo()
            if (!narrow) {
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.brand), style = MaterialTheme.typography.titleLarge, color = AniColors.text)
            }
        }
        TvMenuItem(Icons.Filled.Home, stringResource(R.string.tab_home), selected == 0, narrow, focus.takeIf { selected == 0 }) { onSelect(0) }
        TvMenuItem(Icons.Filled.Search, stringResource(R.string.lib_search), false, narrow, onClick = onSearch)
        TvMenuItem(Icons.Filled.VideoLibrary, stringResource(R.string.tab_library), selected == 1, narrow, focus.takeIf { selected == 1 }) { onSelect(1) }
        if (grownUp) TvMenuItem(Icons.Filled.RateReview, stringResource(R.string.tab_review), selected == 2, narrow, focus.takeIf { selected == 2 }) { onSelect(2) }
        Spacer(Modifier.weight(1f))
        TvMenuItem(Icons.AutoMirrored.Filled.Help, stringResource(R.string.tab_help), selected == 4, narrow, focus.takeIf { selected == 4 }) { onSelect(4) }
        if (grownUp) TvMenuItem(Icons.Filled.Settings, stringResource(R.string.tab_settings), selected == 3, narrow, focus.takeIf { selected == 3 }) { onSelect(3) }
    }
}

@Composable
private fun TvMenuItem(icon: ImageVector, label: String, selected: Boolean, iconOnly: Boolean = false, focus: FocusRequester? = null, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    val color = if (selected) AniColors.acc else AniColors.soft
    Row(
        Modifier
            .fillMaxWidth()
            .height(48.dp)
            .then(if (focus != null) Modifier.focusRequester(focus) else Modifier)
            .focusRing(12.dp, grow = 1.02f)
            .clip(shape)
            .background(if (selected) AniColors.s2 else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = if (iconOnly) label else null, tint = color, modifier = Modifier.size(22.dp))
        if (!iconOnly) {
            Spacer(Modifier.width(12.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, color = color, maxLines = 1)
        }
    }
}

/** A spot inside a horizontal list that can still scroll back: Left stays in the list (0.79.0). */
val LocalCanScrollBack = compositionLocalOf<(() -> Boolean)?> { null }

/** Marks a LazyRow's items, so Left scrolls the row back before it goes to the menu. */
@Composable
fun TvRowScroll(state: LazyListState, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalCanScrollBack provides { state.canScrollBackward }, content = content)
}

/** One element with the focus ring, as the TV's focus keeper sees it. */
class TvSpot(val requester: FocusRequester, val view: Any? = null) {
    var coords: LayoutCoordinates? = null
    var focused = false
    var canScrollBack: (() -> Boolean)? = null

    /** Where it is, also the parts scrolled out of sight. */
    fun full(): Rect? = coords?.takeIf { it.isAttached }?.let { c ->
        val p = c.positionInRoot()
        Rect(p.x, p.y, p.x + c.size.width, p.y + c.size.height)
    }

    /** The part you can see, or null. */
    fun seen(): Rect? = coords?.takeIf { it.isAttached }?.boundsInRoot()?.takeIf { it.width > 1f && it.height > 1f }
}

val LocalTvSpots = staticCompositionLocalOf<TvSpots?> { null }

/**
 * 0.79.0 (the user's report: Left from Play went to "More in Discover", the update and Scan now buttons sent the focus
 * to Home): the ringed elements of the page on the TV, the last key and where the focus was last.
 */
class TvSpots {
    private val spots = LinkedHashSet<TvSpot>()
    var current: TvSpot? = null
        private set
    var lastRect: Rect? = null
    /** The page (not the menu) has the remote's focus. */
    var contentHas by mutableStateOf(false)
    var area: Rect? = null
    private var lastKey: Key? = null
    private var lastKeyAt = 0L

    /** The TV frame's window: spots in a dialog (its own window) don't count. */
    var view: Any? = null

    fun add(s: TvSpot) { if (view == null || s.view == null || s.view === view) spots += s }
    fun remove(s: TvSpot) { spots -= s; if (current === s) current = null }
    fun focusedOn(s: TvSpot) { current = s; s.full()?.let { lastRect = it } }
    fun moved(s: TvSpot) { if (s.focused) s.full()?.let { lastRect = it } }

    fun keyDown(k: Key, now: Long = System.currentTimeMillis()) { lastKey = k; lastKeyAt = now }

    /** The focus left the page because of an arrow or Back key, not because its button went away. */
    fun movedByUser(now: Long = System.currentTimeMillis()): Boolean =
        now - lastKeyAt < 700 && lastKey in USER_MOVES

    fun leftGoesToMenu(): Boolean {
        val cur = current?.takeIf { it.focused } ?: return false
        if (cur.canScrollBack?.invoke() == true) return false
        val r = cur.full() ?: return false
        val others = spots.filter { it !== cur }.mapNotNull { s -> s.full()?.let { it to s.seen() } }
        return TvFocusRules.leftGoesToMenu(r, others, area)
    }

    /** The spots you can see, nearest to where the focus was first. */
    fun nearest(): List<TvSpot> {
        val last = lastRect ?: return emptyList()
        val seen = spots.mapNotNull { s -> s.seen()?.let { s to it } }
        return TvFocusRules.byDistance(last, seen.map { it.second }, area).map { seen[it].first }
    }

    companion object {
        private val USER_MOVES = setOf(Key.DirectionLeft, Key.DirectionRight, Key.DirectionUp, Key.DirectionDown, Key.Back, Key.Escape)
    }
}

/** The geometry behind [TvSpots], kept apart so plain JVM tests can check it. */
object TvFocusRules {
    private const val SLACK = 2f

    /**
     * Left goes to the side menu when nothing with a ring is left of [cur] in its own row, and nothing you can see
     * on the page is fully left of it (Settings' list of groups is, so Left still reaches it). Compose alone picks
     * the nearest element further down the page, which may be off screen ("More in Discover").
     * [others]: each element's full place and the part you can see (null = off screen).
     */
    fun leftGoesToMenu(cur: Rect, others: List<Pair<Rect, Rect?>>, area: Rect? = null): Boolean {
        for ((full, seen) in others) {
            val leftOf = full.right <= cur.left + SLACK
            if (!leftOf) continue
            val sameRow = full.top < cur.bottom - SLACK && full.bottom > cur.top + SLACK
            if (sameRow) return false
            if (seen != null && (area == null || area.overlaps(seen)) && seen.right <= cur.left + SLACK) return false
        }
        return true
    }

    /** Indexes of [seen] on the page ([area]), nearest to [last] first. */
    fun byDistance(last: Rect, seen: List<Rect>, area: Rect? = null): List<Int> =
        seen.indices.filter { area == null || area.overlaps(seen[it]) }
            .sortedBy { i ->
                val c = seen[i].center
                val dx = c.x - last.center.x
                val dy = c.y - last.center.y
                dx * dx + dy * dy
            }
}

/**
 * The TV's frame (0.79.0): [menu] on the left (null while a show page is open), the page on the right.
 * - Left goes to the menu when nothing is left of the focus in its row ([TvSpots.leftGoesToMenu]).
 * - When the focused button goes away or turns off (Look for an update, Scan now …), the focus moves to the
 *   nearest element on the page instead of jumping to Home in the menu.
 * - Right from the menu goes back to where you were on the page.
 * - [backToMenu]: Back moves to the menu first instead of closing AniBox.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun TvShell(
    menu: (@Composable (FocusRequester) -> Unit)?,
    modifier: Modifier = Modifier,
    pageModifier: Modifier = Modifier,
    /** Back on this page first moves the focus to the menu (Home: a second Back closes AniBox). */
    backToMenu: Boolean = false,
    content: @Composable () -> Unit,
) {
    val spots = remember { TvSpots() }
    val menuFocus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    spots.view = androidx.compose.ui.platform.LocalView.current
    val hasMenu = menu != null
    androidx.activity.compose.BackHandler(enabled = hasMenu && backToMenu && spots.contentHas) {
        runCatching { menuFocus.requestFocus() }
    }
    Row(modifier.onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown) spots.keyDown(e.key); false }) {
        if (menu != null) {
            // Right from the menu: back to the element you left (Compose alone takes the nearest one)
            Box(Modifier.onKeyEvent { e ->
                if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionRight) {
                    val back = spots.current
                    if (back != null && back.full() != null) { runCatching { back.requester.requestFocus() }; back.focused } else false
                } else false
            }) { menu(menuFocus) }
        }
        CompositionLocalProvider(LocalTvSpots provides spots) {
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .onGloballyPositioned { spots.area = it.boundsInRoot() }
                    .onFocusChanged { st ->
                        val lost = spots.contentHas && !st.hasFocus
                        spots.contentHas = st.hasFocus
                        if (lost && !spots.movedByUser()) scope.launch { keepFocus(spots) }
                    }
                    .onKeyEvent { e ->
                        if (hasMenu && e.type == KeyEventType.KeyDown && e.key == Key.DirectionLeft && spots.leftGoesToMenu()) {
                            runCatching { menuFocus.requestFocus() }.isSuccess
                        } else false
                    }
                    .focusRestorer()
                    .focusGroup()
                    .then(pageModifier),
            ) { content() }
        }
    }
}

/** The focused button went away: give the focus to the nearest one you can see (a few tries while the page settles). */
private suspend fun keepFocus(spots: TvSpots) {
    repeat(4) {
        delay(60)
        if (spots.contentHas) return
        for (s in spots.nearest().take(5)) {
            runCatching { s.requester.requestFocus() }
            if (s.focused) return
        }
    }
}

/** A LazyRow whose items Left scrolls back through before it goes to the side menu (0.79.0). */
@Composable
fun TvLazyRow(
    modifier: Modifier = Modifier,
    state: LazyListState = androidx.compose.foundation.lazy.rememberLazyListState(),
    contentPadding: androidx.compose.foundation.layout.PaddingValues = androidx.compose.foundation.layout.PaddingValues(0.dp),
    horizontalArrangement: Arrangement.Horizontal = Arrangement.Start,
    verticalAlignment: Alignment.Vertical = Alignment.Top,
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    TvRowScroll(state) {
        androidx.compose.foundation.lazy.LazyRow(
            modifier = modifier,
            state = state,
            contentPadding = contentPadding,
            horizontalArrangement = horizontalArrangement,
            verticalAlignment = verticalAlignment,
            content = content,
        )
    }
}
