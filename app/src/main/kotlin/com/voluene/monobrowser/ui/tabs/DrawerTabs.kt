package com.voluene.monobrowser.ui.tabs

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.voluene.monobrowser.R
import com.voluene.monobrowser.browser.Tab
import com.voluene.monobrowser.cost.CostSnapshot
import com.voluene.monobrowser.data.TopSites
import com.voluene.monobrowser.settings.TabSidebarStyle
import com.voluene.monobrowser.ui.browser.MenuIcons
import com.voluene.monobrowser.ui.common.PointerAnchor
import com.voluene.monobrowser.ui.common.SiteMonogram
import com.voluene.monobrowser.ui.common.handCursor
import com.voluene.monobrowser.ui.common.mouseButtons
import com.voluene.monobrowser.ui.start.rememberFavicon
import com.voluene.monobrowser.ui.theme.LocalUiTokens
import com.voluene.monobrowser.ui.theme.MonoShape
import com.voluene.monobrowser.ui.theme.accent

private val GreyScale = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })

private val GRID_PREVIEW_HEIGHT = 150.dp
private val ROW_THUMBNAIL_WIDTH = 64.dp
private val ROW_THUMBNAIL_HEIGHT = 84.dp

/** The colours of one tab's item. */
private class DrawerTabColors(
    /** Fill of the card / row. */
    val surface: Color,
    /** Fill on top of [surface] behind the title (the card's header, the whole row). */
    val title: Color,
    /** Text and icons on [title]. */
    val fg: Color,
)

@Composable
private fun drawerTabColors(tab: Tab, active: Boolean): DrawerTabColors {
    val scheme = MaterialTheme.colorScheme
    val material = LocalUiTokens.current.isMaterial
    val surface = if (material) lerp(scheme.background, scheme.onBackground, 0.12f) else scheme.background
    val title = when {
        active -> if (material) accent.fill.copy(alpha = 0.12f) else accent.fill
        tab.isPrivate -> scheme.onBackground.copy(alpha = 0.08f)
        else -> Color.Transparent
    }
    return DrawerTabColors(surface, title, if (active && !material) accent.on else scheme.onBackground)
}

/** The card / row itself: its shape and fill, the accent outline of the active tab (MONO outlines the others too), the tap. */
@Composable
private fun Modifier.drawerTabFrame(active: Boolean, surface: Color, shape: Shape, label: String, onClick: () -> Unit): Modifier {
    val outline = MaterialTheme.colorScheme.outline
    val material = LocalUiTokens.current.isMaterial
    return clip(shape).background(surface)
        .then(if (active) Modifier.border(2.dp, accent.fill, shape) else if (!material) Modifier.border(1.dp, outline, shape) else Modifier)
        .clickable(onClickLabel = label, onClick = onClick)
        .handCursor()
}

/**
 * One tab of the sidebar in the chosen view, with the page's preview; swipe = close, long press = menu / drag to
 * reorder.
 */
@Composable
internal fun DrawerTabItem(
    tab: Tab,
    model: DrawerModel,
    calls: DrawerCalls,
    grid: LazyGridState,
    drag: TabDragState,
    canReorder: () -> Boolean,
    reorderTo: (Offset, Long) -> Unit,
    untitled: String,
    preview: (Long) -> ImageBitmap?,
    costState: androidx.compose.runtime.State<CostSnapshot>,
    maxMahState: androidx.compose.runtime.State<Double>,
    locale: java.util.Locale,
) {
    val active = tab.id == model.activeId
    val locked = tab.id in model.lockedIds
    val currentTab by rememberUpdatedState(tab)
    val dragged = drag.id == tab.id && drag.moved
    val host = tab.shortLabel.substringBefore('/')
    val label = TabStripLogic.label(tab.title, host, untitled)
    val columns = TabSidebarLayout.columns(model.style)
    val shape = MonoShape.medium
    val coords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    fun anchor(): PointerAnchor = coords[0]?.takeIf { it.isAttached }?.boundsInWindow()
        ?.let { PointerAnchor.Below(it.left.toInt(), it.top.toInt(), it.bottom.toInt()) } ?: PointerAnchor.Point(0, 0)
    val slotOf = remember(grid) { { id: Long -> TabDragState.itemOffset(grid, id) } }
    val closeLabel = stringResource(R.string.tab_close)
    val haptics = LocalHapticFeedback.current
    Box(
        (if (dragged) Modifier.zIndex(1f) else Modifier)
            // Outside the graphics layer that moves the dragged item: inside it the pointer's position would shift with
            // the item and the drag would jump back and forth every frame.
            .tabReorderGesture(
                tabId = tab.id, slotOf = slotOf, state = drag, canReorder = canReorder,
                onLongPress = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
                onMenu = { calls.onTabMenu(currentTab, anchor()) },
                onPointer = { p -> reorderTo(p, tab.id) }, onDragEnd = {},
            )
            .mouseButtons(onSecondary = { calls.onTabMenu(currentTab, anchor()) }, onMiddle = { calls.onClose(currentTab) })
            .graphicsLayer {
                // Only the dragged item looks up its slot: that read would redraw every item on each scroll frame.
                val move = if (drag.id == tab.id && drag.moved) drag.translation(slotOf(tab.id), tab.id) else Offset.Zero
                translationY = move.y
                if (columns > 1) translationX = move.x
            }
            .onPlaced { coords[0] = it },
    ) {
        // A card slides out inside its own cell, not over its neighbour.
        SwipeToClose(
            onClose = { calls.onClose(currentTab) }, label = closeLabel, confirmFirst = tab.pinned,
            modifier = Modifier.clip(shape),
        ) {
            val colors = drawerTabColors(tab, active)
            val frame = Modifier.fillMaxWidth().drawerTabFrame(active, colors.surface, shape, label) { calls.onSwitch(currentTab.id) }
            if (model.style == TabSidebarStyle.ROWS) {
                DrawerThumbnailRow(frame, tab, model, calls, colors, label, host, active, locked, preview, costState, maxMahState, locale)
            } else {
                DrawerCard(frame, tab, model, calls, colors, label, active, locked, preview, costState, maxMahState, locale)
            }
        }
    }
}

/** A header line (mark, title, close) above the page's preview; badges and cost lie on the preview, so cards line up. */
@Composable
private fun DrawerCard(
    modifier: Modifier,
    tab: Tab,
    model: DrawerModel,
    calls: DrawerCalls,
    colors: DrawerTabColors,
    label: String,
    active: Boolean,
    locked: Boolean,
    preview: (Long) -> ImageBitmap?,
    costState: androidx.compose.runtime.State<CostSnapshot>,
    maxMahState: androidx.compose.runtime.State<Double>,
    locale: java.util.Locale,
) {
    val scheme = MaterialTheme.colorScheme
    val large = model.style == TabSidebarStyle.LARGE
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().height(40.dp).background(colors.title).padding(start = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DrawerTabMark(tab, model, colors.fg, locked, size = 18.dp)
            DrawerTabTitle(tab, label, active, colors.fg, if (large) 14 else 12, Modifier.weight(1f).padding(start = 6.dp, end = 2.dp))
            DrawerTabControls(tab, model, calls, colors.fg, active, width = if (large) 40.dp else 32.dp)
        }
        DrawerPreview(
            tab, model, locked, preview, markSize = if (large) 56.dp else 40.dp,
            modifier = Modifier.fillMaxWidth().then(if (large) Modifier.aspectRatio(16f / 10f) else Modifier.height(GRID_PREVIEW_HEIGHT)),
        ) {
            // Empty (zero height, nothing drawn) while there is neither a badge nor a cost. Opaque: page text must not show through.
            Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(colors.surface)) {
                val line = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 3.dp)
                DrawerRowBadges(tab, locked, calls, costState, scheme.onBackground, line)
                DrawerRowCost(tab.id, locked, costState, maxMahState, locale, scheme.onBackground, line)
            }
        }
    }
}

/** A small portrait thumbnail at the left, the title and the site beside it. */
@Composable
private fun DrawerThumbnailRow(
    modifier: Modifier,
    tab: Tab,
    model: DrawerModel,
    calls: DrawerCalls,
    colors: DrawerTabColors,
    label: String,
    host: String,
    active: Boolean,
    locked: Boolean,
    preview: (Long) -> ImageBitmap?,
    costState: androidx.compose.runtime.State<CostSnapshot>,
    maxMahState: androidx.compose.runtime.State<Double>,
    locale: java.util.Locale,
) {
    Row(modifier.background(colors.title).padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
        DrawerPreview(
            tab, model, locked, preview, markSize = 32.dp,
            modifier = Modifier.width(ROW_THUMBNAIL_WIDTH).height(ROW_THUMBNAIL_HEIGHT).clip(MonoShape.small),
        )
        Column(Modifier.weight(1f).heightIn(min = 40.dp).padding(horizontal = 10.dp), verticalArrangement = Arrangement.Center) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                DrawerTabMark(tab, model, colors.fg, locked, size = 16.dp)
                DrawerTabTitle(tab, label, active, colors.fg, 14, Modifier.padding(start = 6.dp))
            }
            if (host.isNotBlank() && !locked) {
                Text(host, color = colors.fg.copy(alpha = 0.6f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            DrawerRowBadges(tab, locked, calls, costState, colors.fg)
            DrawerRowCost(tab.id, locked, costState, maxMahState, locale, colors.fg, Modifier.fillMaxWidth().padding(top = 2.dp))
        }
        DrawerTabControls(tab, model, calls, colors.fg, active, width = 40.dp)
    }
}

@Composable
private fun DrawerTabTitle(tab: Tab, label: String, active: Boolean, fg: Color, size: Int, modifier: Modifier) {
    Text(
        label, color = fg.copy(alpha = if (tab.sleeping && !active) 0.65f else 1f), fontSize = size.sp,
        fontWeight = if (active) FontWeight.Medium else FontWeight.Normal, fontStyle = if (tab.isPrivate) FontStyle.Italic else null,
        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = modifier,
    )
}

/** The end of a title line: the split pane's badge, mute, and close (a pinned tab shows its pin instead). */
@Composable
private fun RowScope.DrawerTabControls(tab: Tab, model: DrawerModel, calls: DrawerCalls, fg: Color, active: Boolean, width: Dp) {
    val scheme = MaterialTheme.colorScheme
    val currentTab by rememberUpdatedState(tab)
    val closeLabel = stringResource(R.string.tab_close)
    val button = Modifier.width(width).height(40.dp)
    model.split?.sideOf(tab.id)?.let { side -> SplitBadge(side, active, fg, if (fg == scheme.background) scheme.onBackground else scheme.background) }
    if (tab.id in model.audible || tab.muted) {
        val muteLabel = stringResource(if (tab.muted) R.string.tab_unmute else R.string.tab_mute)
        Box(
            button.clickable(onClickLabel = muteLabel) { calls.onToggleMute(currentTab) }.handCursor(),
            contentAlignment = Alignment.Center,
        ) { Icon(if (tab.muted) MenuIcons.VolumeOff else MenuIcons.VolumeUp, muteLabel, tint = fg, modifier = Modifier.size(16.dp)) }
    }
    if (tab.pinned) {
        Box(button, contentAlignment = Alignment.Center) {
            Icon(MenuIcons.Pin, stringResource(R.string.tab_pinned_badge), tint = fg, modifier = Modifier.size(16.dp))
        }
    } else {
        Box(
            button.clickable(onClickLabel = closeLabel) { calls.onClose(currentTab) }.handCursor()
                .semantics { contentDescription = closeLabel },
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Default.Close, null, tint = fg, modifier = Modifier.size(18.dp)) }
    }
}

/**
 * The top of the tab's page from the previews in memory (grey while the tab sleeps). Without one, the site's mark on
 * the surface colour; a locked private tab only ever shows a lock. Its own state read: a new preview of one tab
 * recomposes that tab's preview alone.
 */
@Composable
private fun DrawerPreview(
    tab: Tab,
    model: DrawerModel,
    locked: Boolean,
    preview: (Long) -> ImageBitmap?,
    markSize: Dp,
    modifier: Modifier,
    overlay: @Composable BoxScope.() -> Unit = {},
) {
    val scheme = MaterialTheme.colorScheme
    val image by remember(tab.id, locked, preview) { derivedStateOf { if (locked) null else preview(tab.id) } }
    Box(modifier.background(lerp(scheme.background, scheme.onBackground, 0.05f)), contentAlignment = Alignment.Center) {
        val shown = image
        when {
            locked -> Icon(Icons.Default.Lock, stringResource(R.string.tabprev_locked), tint = scheme.onBackground.copy(alpha = 0.6f), modifier = Modifier.size(markSize * 0.7f))
            shown != null -> Image(
                shown, contentDescription = null, contentScale = ContentScale.Crop, alignment = Alignment.TopCenter,
                colorFilter = if (tab.sleeping) GreyScale else null, modifier = Modifier.fillMaxSize(),
            )
            else -> DrawerSiteMark(tab, model, scheme.onBackground.copy(alpha = 0.7f), locked, markSize)
        }
        overlay()
    }
}

/** The tab's mark: the lock of a private tab, else the site's. */
@Composable
private fun DrawerTabMark(tab: Tab, model: DrawerModel, fg: Color, locked: Boolean, size: Dp) {
    if (tab.isPrivate) {
        Icon(Icons.Default.Lock, null, tint = fg, modifier = Modifier.size(size))
        return
    }
    DrawerSiteMark(tab, model, fg, locked, size)
}

/** The site's icon, else its letter tile. A private tab's host never reaches the favicons of the normal profile. */
@Composable
private fun DrawerSiteMark(tab: Tab, model: DrawerModel, fg: Color, locked: Boolean, size: Dp) {
    val host = TopSites.hostKey(tab.url)
    val stored = if (!locked && !tab.isPrivate && host != null && model.icons.show) rememberFavicon(model.icons.store, host) else null
    // As a large placeholder a tiny icon would be mush (the letter instead); in a row it is small enough anyway.
    val icon = stored?.takeIf { size < 32.dp || com.voluene.monobrowser.browser.FaviconPolicy.isSharpEnough(it.width, it.height) }
    if (icon != null) {
        Image(icon, null, contentScale = ContentScale.Fit, colorFilter = if (model.icons.grayscale) GreyScale else null, modifier = Modifier.size(size * 0.85f))
    } else {
        SiteMonogram(tab.url, size = size, color = fg)
    }
}

/** Narrowly scoped badge line so per-tab adblock/throttle ticks only recompose this item's badge. */
@Composable
private fun DrawerRowBadges(
    tab: Tab,
    locked: Boolean,
    calls: DrawerCalls,
    costState: androidx.compose.runtime.State<CostSnapshot>,
    fg: Color,
    modifier: Modifier = Modifier,
) {
    // A locked private tab tells nothing about its page: no modes, no count of what was blocked.
    if (locked) return
    val blocked by remember(tab, calls) { derivedStateOf { calls.blockedCount(tab) } }
    val slowed by remember(tab.id, costState) {
        derivedStateOf { costState.value.tabs[tab.id]?.slowed == true }
    }
    val badges = TabList.rowBadges(tab, slowed, blocked)
    if (badges.isNotEmpty()) {
        Text(
            tabBadgeText(badges, blocked), color = fg.copy(alpha = 0.7f), fontSize = 9.sp, fontWeight = FontWeight.Bold,
            letterSpacing = 0.5.sp, maxLines = 2, modifier = modifier,
        )
    }
}

/** Narrowly scoped cost line so 2 s cost refreshes only recompose items whose formatted cost changed. */
@Composable
private fun DrawerRowCost(
    tabId: Long,
    locked: Boolean,
    costState: androidx.compose.runtime.State<CostSnapshot>,
    maxMahState: androidx.compose.runtime.State<Double>,
    locale: java.util.Locale,
    fg: Color,
    modifier: Modifier,
) {
    val cost by remember(tabId, locked, costState, maxMahState, locale) {
        derivedStateOf { if (locked) null else cardCost(tabId, costState.value, maxMahState.value, locale) }
    }
    cost?.let { CostLine(it, fg, modifier) }
}
