package com.voluene.monobrowser.ui.tabs

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import com.voluene.monobrowser.ui.common.sideSafe
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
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
import com.voluene.monobrowser.browser.SplitPair
import com.voluene.monobrowser.browser.Tab
import com.voluene.monobrowser.data.TopSites
import com.voluene.monobrowser.ui.browser.MenuIcons
import com.voluene.monobrowser.ui.common.HoverTooltip
import com.voluene.monobrowser.ui.common.PointerAnchor
import com.voluene.monobrowser.ui.common.SiteMonogram
import com.voluene.monobrowser.ui.common.TooltipSide
import com.voluene.monobrowser.ui.common.handCursor
import com.voluene.monobrowser.ui.common.mouseButtons
import com.voluene.monobrowser.ui.common.tabDropOn
import com.voluene.monobrowser.ui.common.urlDropOn
import androidx.compose.foundation.layout.widthIn
import com.voluene.monobrowser.ui.start.StartIcons
import com.voluene.monobrowser.ui.start.rememberFavicon
import com.voluene.monobrowser.util.UrlUtils
import com.voluene.monobrowser.ui.theme.accent
import kotlinx.coroutines.launch

/** What the tab bar shows (equal models let unchanged rows skip recomposition; already restricted to the current workspace; locked private tabs arrive without title / address). */
@androidx.compose.runtime.Immutable
data class TabStripModel(
    val tabs: List<Tab>,
    val activeId: Long,
    val split: SplitPair?,
    val audible: Set<Long>,
    val workspaceIcon: String,
    val workspaceName: String,
    val icons: StartIcons,
    val lockedIds: Set<Long>,
    val untitled: String,
    val collapsed: Boolean = false,
)

/** What the tab bar runs. */
@androidx.compose.runtime.Immutable
class TabStripCalls(
    val onSwitch: (Long) -> Unit,
    /** The close button (never shown on a pinned tab). */
    val onClose: (Tab) -> Unit,
    /** Middle click: a pinned tab asks first. */
    val onMiddleClose: (Tab) -> Unit,
    val onNewTab: () -> Unit,
    val onNewPrivateTab: () -> Unit,
    val onMoveTab: (id: Long, targetId: Long) -> Boolean,
    val onToggleMute: (Tab) -> Unit,
    val onTabMenu: (Tab, PointerAnchor) -> Unit,
    val onWorkspace: (PointerAnchor) -> Unit,
    val onToggleCollapsed: () -> Unit = {},
    /** Something dropped on a tab (loads there) / on the empty part or "+" (new tab); null = drops not handled. */
    val onDropOnTab: ((tabId: Long, text: String) -> Unit)? = null,
    val onDropNew: ((text: String) -> Unit)? = null,
)

private enum class ItemLayout { STRIP, ROW, RAIL }

private val GreyScale = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })

/** The strip across the top of a wide window: workspace chip, tabs (pinned compact), "+" at the end. */
@Composable
fun TopTabStrip(model: TabStripModel, calls: TabStripCalls, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val list = rememberLazyListState()
    val drag = remember { TabDragState() }
    ReorderEffects(model, calls, list, drag, vertical = false)
    RevealActive(model, list)
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    // ONE line between the strip and the page's bar: it runs behind the tabs, and the active tab (filled to the strip's
    // bottom edge) covers it, so the active tab opens into the bar below like Chrome's. Inactive tabs have no bottom border.
    Box(modifier.fillMaxWidth().height(TabStripLogic.STRIP_HEIGHT_DP.dp).background(scheme.background)) {
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(1.dp).background(scheme.outline))
        Row(Modifier.fillMaxSize().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            WorkspaceChip(model, calls, compact = false, modifier = Modifier.padding(bottom = 1.dp))
            BoxWithConstraints(Modifier.weight(1f).fillMaxHeight().padding(start = 6.dp)) {
                val plus = PLUS_DP + 6f
                val pinned = model.tabs.count { it.pinned }
                val normal = model.tabs.size - pinned
                val activeNormal = model.tabs.any { it.id == model.activeId && !it.pinned }
                val widths = TabStripLogic.widths(
                    normal, activeNormal, maxWidth.value - plus - EDGE_SLACK_DP - pinned * (TabStripLogic.PINNED_DP + TabStripLogic.GAP_DP),
                )
                // The empty part behind the tabs: a double click opens a tab, a drop opens its content in a new tab.
                Box(
                    Modifier.fillMaxSize().urlDropOn(calls.onDropNew)
                        .pointerInput(Unit) { detectTapGestures(onDoubleTap = { calls.onNewTab() }) },
                )
                Row(Modifier.fillMaxHeight(), verticalAlignment = Alignment.Bottom) {
                    LazyRow(
                        state = list,
                        modifier = Modifier.weight(1f, fill = false).pointerInput(Unit) {
                            // The mouse wheel scrolls the strip sideways (a plain row only answers to a horizontal wheel).
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    if (event.type != PointerEventType.Scroll) continue
                                    val change = event.changes.firstOrNull() ?: continue
                                    val px = TabStripLogic.wheelScroll(change.scrollDelta.x, change.scrollDelta.y, with(density) { TabStripLogic.WHEEL_STEP_DP.dp.toPx() })
                                    if (px != 0f) {
                                        scope.launch { list.scrollBy(px) }
                                        change.consume()
                                    }
                                }
                            }
                        },
                        horizontalArrangement = Arrangement.spacedBy(TabStripLogic.GAP_DP.dp),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        items(model.tabs, key = { it.id }, contentType = { "tab" }) { tab ->
                            val active = tab.id == model.activeId
                            val w = TabStripLogic.tabWidth(tab, active, widths)
                            StripTab(tab, model, calls, list, drag, ItemLayout.STRIP, w.dp, vertical = false)
                        }
                    }
                    // A borderless icon button with a little room after the last tab, centred in the strip's height.
                    PlusButton(calls, Modifier.align(Alignment.CenterVertically).padding(start = 6.dp, bottom = 1.dp))
                }
            }
        }
    }
}

/** The list at the left edge of a wide window: title rows, or an icon rail when [TabStripModel.collapsed]. */
@Composable
fun SideTabStrip(model: TabStripModel, calls: TabStripCalls, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val list = rememberLazyListState()
    val drag = remember { TabDragState() }
    ReorderEffects(model, calls, list, drag, vertical = true)
    RevealActive(model, list)
    val rail = model.collapsed
    val layout = if (rail) ItemLayout.RAIL else ItemLayout.ROW
    Row(modifier.fillMaxHeight().width(TabStripLogic.sideWidthDp(rail).dp)) {
        Column(Modifier.weight(1f).fillMaxHeight().background(scheme.background), horizontalAlignment = if (rail) Alignment.CenterHorizontally else Alignment.Start) {
            Row(
                Modifier.fillMaxWidth().height(TabStripLogic.STRIP_HEIGHT_DP.dp + 4.dp).padding(horizontal = if (rail) 0.dp else 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (rail) Arrangement.Center else Arrangement.Start,
            ) {
                if (!rail) {
                    WorkspaceChip(model, calls, compact = false, modifier = Modifier.weight(1f, fill = false))
                    Box(Modifier.weight(1f))
                }
                CollapseButton(rail, calls)
            }
            if (rail) WorkspaceChip(model, calls, compact = true)
            Box(Modifier.fillMaxWidth().height(1.dp).background(scheme.outline))
            // The empty part behind the rows: a double click opens a tab, a drop opens its content in a new tab.
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Box(
                    Modifier.fillMaxSize().urlDropOn(calls.onDropNew)
                        .pointerInput(Unit) { detectTapGestures(onDoubleTap = { calls.onNewTab() }) },
                )
                LazyColumn(
                    state = list, modifier = Modifier.fillMaxWidth(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = if (rail) 0.dp else 6.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(TabStripLogic.GAP_DP.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    items(model.tabs, key = { it.id }, contentType = { "tab" }) { tab ->
                        StripTab(tab, model, calls, list, drag, layout, if (rail) 40.dp else Dp.Unspecified, vertical = true)
                    }
                    item(key = "new-tab", contentType = "plus") { PlusButton(calls, Modifier.padding(top = 2.dp), wide = !rail) }
                }
            }
        }
        Box(Modifier.width(1.dp).fillMaxHeight().background(scheme.outline))
    }
}

private const val PLUS_DP = 28f

/** Room kept free at the end of the tab row: rounding to pixels must never clip the last tab's right border. */
private const val EDGE_SLACK_DP = 4f

@Composable
private fun PlusButton(calls: TabStripCalls, modifier: Modifier = Modifier, wide: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    val label = stringResource(R.string.tab_new)
    val privateLabel = stringResource(R.string.tab_new_private)
    HoverTooltip(label, privateLabel, modifier) {
        Row(
            (if (wide) Modifier.fillMaxWidth().padding(horizontal = 6.dp).height(PLUS_DP.dp) else Modifier.size(PLUS_DP.dp))
                .mouseButtons(onSecondary = calls.onNewPrivateTab)
                .urlDropOn(calls.onDropNew)
                .clickable(onClickLabel = label, onClick = calls.onNewTab).handCursor()
                .semantics { contentDescription = label },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (wide) Arrangement.Start else Arrangement.Center,
        ) {
            Icon(Icons.Default.Add, null, tint = scheme.onBackground, modifier = Modifier.size(18.dp).then(if (wide) Modifier.padding(start = 4.dp) else Modifier))
            if (wide) Text(label, color = scheme.onBackground, fontSize = 12.sp, modifier = Modifier.padding(start = 10.dp))
        }
    }
}

@Composable
private fun CollapseButton(collapsed: Boolean, calls: TabStripCalls) {
    val scheme = MaterialTheme.colorScheme
    val label = stringResource(if (collapsed) R.string.tabstrip_expand else R.string.tabstrip_collapse)
    Box(
        Modifier.size(PLUS_DP.dp).clickable(onClickLabel = label, onClick = calls.onToggleCollapsed).handCursor().semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Text(if (collapsed) "»" else "«", color = scheme.onBackground, fontSize = 16.sp, fontWeight = FontWeight.Bold) }
}

/** The current workspace as a small chip; a click lists the workspaces. */
@Composable
private fun WorkspaceChip(model: TabStripModel, calls: TabStripCalls, compact: Boolean, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val label = stringResource(R.string.tabstrip_workspace, model.workspaceName)
    val coords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    Row(
        modifier.height(PLUS_DP.dp).border(1.dp, scheme.onBackground, com.voluene.monobrowser.ui.theme.MonoShape.medium)
            .onPlaced { coords[0] = it }
            .clickable(onClickLabel = label) {
                coords[0]?.takeIf { it.isAttached }?.boundsInWindow()?.let { b ->
                    calls.onWorkspace(PointerAnchor.Below(b.left.toInt(), b.top.toInt(), b.bottom.toInt()))
                }
            }
            .handCursor().semantics { contentDescription = label }
            .padding(horizontal = if (compact) 8.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(monoGlyph(model.workspaceIcon), color = scheme.onBackground, fontSize = 13.sp)
        if (!compact) {
            Text(model.workspaceName, color = scheme.onBackground, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 120.dp))
        }
    }
}


/** One tab: favicon / letter, title, sound button, close; the whole look follows [TabStripLogic] and the app's mono style. */
@Composable
private fun StripTab(
    tab: Tab,
    model: TabStripModel,
    calls: TabStripCalls,
    list: LazyListState,
    drag: TabDragState,
    layout: ItemLayout,
    width: Dp,
    vertical: Boolean,
) {
    val scheme = MaterialTheme.colorScheme
    val active = tab.id == model.activeId
    val mark = TabStripLogic.mark(tab.id, model.activeId, model.split)
    val currentTab by rememberUpdatedState(tab)
    val locked = tab.id in model.lockedIds
    val audible = tab.id in model.audible
    val dragged = drag.id == tab.id && drag.moved
    val bg = when {
        active -> accent.fill
        tab.isPrivate -> scheme.onBackground.copy(alpha = 0.14f).compositeOver(scheme.background)
        else -> scheme.background
    }
    val fg = if (active) accent.on else scheme.onBackground
    val label = TabStripLogic.label(tab.title, tab.shortLabel.substringBefore('/'), model.untitled)
    val iconOnly = layout == ItemLayout.RAIL || (layout == ItemLayout.STRIP && !TabStripLogic.showsTitle(width.value, tab.pinned))
    val widthDp = if (layout == ItemLayout.ROW) 999f else width.value
    val coords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    fun anchor(): PointerAnchor = coords[0]?.takeIf { it.isAttached }?.boundsInWindow()
        ?.let { PointerAnchor.Below(it.left.toInt(), it.top.toInt(), it.bottom.toInt()) } ?: PointerAnchor.Point(0, 0)
    val slotOf = remember(list, vertical) {
        { id: Long ->
            list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == id }?.let { if (vertical) Offset(0f, it.offset.toFloat()) else Offset(it.offset.toFloat(), 0f) }
        }
    }
    val height = if (layout == ItemLayout.STRIP) 32.dp else 32.dp
    HoverTooltip(
        title = if (locked) "" else label, subtitle = if (locked) "" else TabStripLogic.tooltipUrl(tab),
        side = if (vertical) TooltipSide.RIGHT else TooltipSide.BELOW,
        enabled = !dragged,
        modifier = (if (dragged) Modifier.zIndex(1f) else Modifier)
            .then(if (layout == ItemLayout.ROW) Modifier.fillMaxWidth() else Modifier.width(width))
            .height(height)
            .graphicsLayer {
                val t = drag.translation(slotOf(tab.id), tab.id)
                if (vertical) translationY = t.y else translationX = t.x
            },
    ) { hovered ->
        val tapped = Modifier
            .fillMaxSize()
            .onPlaced { coords[0] = it }
            .background(bg)
            .then(
                when {
                    active -> Modifier
                    // The strip's tabs sit on its one line (drawn here, over the tab's fill): sides and top only; the active
                    // tab has none of it and so interrupts the line.
                    layout == ItemLayout.STRIP -> Modifier.drawBehind {
                        val w = 1.dp.toPx()
                        drawLine(scheme.outline, Offset(0f, size.height - w / 2), Offset(size.width, size.height - w / 2), strokeWidth = w)
                        drawLine(scheme.outline, Offset(0f, w / 2), Offset(size.width, w / 2), strokeWidth = w)
                        drawLine(scheme.outline, Offset(w / 2, 0f), Offset(w / 2, size.height), strokeWidth = w)
                        drawLine(scheme.outline, Offset(size.width - w / 2, 0f), Offset(size.width - w / 2, size.height), strokeWidth = w)
                    }
                    else -> Modifier.border(1.dp, scheme.outline, com.voluene.monobrowser.ui.theme.MonoShape.medium)
                },
            )
            .then(
                if (tab.isPrivate) {
                    val density = androidx.compose.ui.platform.LocalDensity.current
                    val dashEffect = remember(density) {
                        with(density) { PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())) }
                    }
                    Modifier.drawBehind {
                        drawLine(fg, Offset(0f, 1.dp.toPx()), Offset(size.width, 1.dp.toPx()), strokeWidth = 2.dp.toPx(), pathEffect = dashEffect)
                    }
                } else Modifier,
            )
            .mouseButtons(onSecondary = { calls.onTabMenu(currentTab, anchor()) }, onMiddle = { calls.onMiddleClose(currentTab) })
            .tabReorderGesture(
                tabId = tab.id, slotOf = slotOf, state = drag, canReorder = { true },
                onLongPress = {}, onMenu = { calls.onTabMenu(currentTab, anchor()) },
                onPointer = { p -> reorderTo(list, vertical, p, tab.id, calls) }, onDragEnd = {},
            )
            // A locked private tab takes nothing (the drop would navigate it behind the lock).
            .tabDropOn(calls.onDropOnTab?.takeIf { !locked }?.let { f -> { text: String -> f(tab.id, text) } })
            .clickable(onClickLabel = label) { calls.onSwitch(currentTab.id) }
            .handCursor()
            .semantics { contentDescription = label }
        Box(tapped) {
            if (tab.isLoading) Box(Modifier.align(Alignment.TopStart).fillMaxWidth().height(2.dp).background(fg.copy(alpha = 0.55f)))
            if (mark == StripMark.FOCUSED_PANE || mark == StripMark.OTHER_PANE) {
                // A tab shown in a pane of the split view: underlined (the focused pane's is the inverted active one).
                Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(if (active) fg else scheme.onBackground))
            }
            Row(
                Modifier.fillMaxSize().padding(start = if (iconOnly) 0.dp else 8.dp, end = if (iconOnly) 0.dp else 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (iconOnly) Arrangement.Center else Arrangement.spacedBy(6.dp),
            ) {
                TabIcon(tab, model, fg, locked)
                if (!iconOnly) {
                    Text(
                        label, color = fg.copy(alpha = if (tab.sleeping && !active) 0.6f else 1f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        fontStyle = if (tab.isPrivate) FontStyle.Italic else null, fontWeight = if (active) FontWeight.Medium else null,
                        modifier = Modifier.weight(1f),
                    )
                    if (tab.pinned) {
                        Icon(MenuIcons.Pin, stringResource(R.string.tab_pinned_badge), tint = fg, modifier = Modifier.size(14.dp).padding(end = 0.dp))
                    }
                    if (TabStripLogic.showsAudio(widthDp, audible || tab.muted)) {
                        val muteLabel = stringResource(if (tab.muted) R.string.tab_unmute else R.string.tab_mute)
                        Box(
                            Modifier.size(22.dp).clickable(onClickLabel = muteLabel) { calls.onToggleMute(currentTab) }.handCursor().semantics { contentDescription = muteLabel },
                            contentAlignment = Alignment.Center,
                        ) { Icon(if (tab.muted) MenuIcons.VolumeOff else MenuIcons.VolumeUp, null, tint = fg, modifier = Modifier.size(14.dp)) }
                    }
                    if (TabStripLogic.showsClose(widthDp, tab.pinned, active, hovered)) {
                        val closeLabel = stringResource(R.string.tab_close)
                        Box(
                            Modifier.size(22.dp).clickable(onClickLabel = closeLabel) { calls.onClose(currentTab) }.handCursor().semantics { contentDescription = closeLabel },
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Default.Close, null, tint = fg, modifier = Modifier.size(14.dp)) }
                    }
                }
            }
        }
    }
}

/** The tab's mark: the lock of a private tab, the site's icon, else its letter tile. */
@Composable
private fun TabIcon(tab: Tab, model: TabStripModel, fg: Color, locked: Boolean) {
    val scheme = MaterialTheme.colorScheme
    if (tab.isPrivate) {
        Icon(Icons.Default.Lock, null, tint = fg, modifier = Modifier.size(14.dp))
        return
    }
    val host = TopSites.hostKey(tab.url)
    val icon = if (!locked && host != null && model.icons.show) rememberFavicon(model.icons.store, host) else null
    if (icon != null) {
        Box(Modifier.size(18.dp).background(scheme.background), contentAlignment = Alignment.Center) {
            Image(icon, null, contentScale = ContentScale.Fit, colorFilter = if (model.icons.grayscale) GreyScale else null, modifier = Modifier.size(14.dp))
        }
    } else {
        SiteMonogram(tab.url, size = 16.dp, color = fg)
    }
}

/** The pointer is over another tab's slot: the dragged tab takes its place (same rules as the grid: same workspace and pinned group). */
private fun reorderTo(list: LazyListState, vertical: Boolean, p: Offset, id: Long, calls: TabStripCalls) {
    val slots = list.layoutInfo.visibleItemsInfo.map { StripSlot(it.key, it.offset.toFloat(), it.size.toFloat()) }
    val target = TabStripLogic.slotAt(slots, if (vertical) p.y else p.x, id) as? Long ?: return
    calls.onMoveTab(id, target)
}

/** Auto-scroll of the list while a tab is dragged near its ends. */
@Composable
private fun ReorderEffects(model: TabStripModel, calls: TabStripCalls, list: LazyListState, drag: TabDragState, vertical: Boolean) {
    val density = LocalDensity.current
    val moveTab by rememberUpdatedState(calls.onMoveTab)
    LaunchedEffect(drag, list, vertical) {
        snapshotFlow { drag.id != null && drag.moved }.collect { dragging ->
            if (!dragging) return@collect
            var last = 0L
            while (drag.id != null) {
                val viewport = (if (vertical) list.layoutInfo.viewportSize.height else list.layoutInfo.viewportSize.width).toFloat()
                val position = if (vertical) drag.pointer.y else drag.pointer.x
                val speed = TabStripLogic.edgeScroll(
                    position, viewport, with(density) { TabStripLogic.EDGE_DP.dp.toPx() }, with(density) { TabStripLogic.EDGE_SPEED_DP_PER_S.dp.toPx() },
                )
                val dt = androidx.compose.runtime.withFrameNanos { now ->
                    val d = if (last == 0L) 0f else (now - last) / 1_000_000_000f
                    last = now
                    d
                }
                if (speed != 0f && dt > 0f) {
                    list.scrollBy(speed * dt.coerceAtMost(0.05f))
                    val id = drag.id ?: break
                    val slots = list.layoutInfo.visibleItemsInfo.map { StripSlot(it.key, it.offset.toFloat(), it.size.toFloat()) }
                    (TabStripLogic.slotAt(slots, position, id) as? Long)?.let { moveTab(id, it) }
                }
            }
        }
    }
}

/** Keeps the active tab on screen: scrolls the list when it changes (or the tab list does) and the tab is cut off. */
@Composable
private fun RevealActive(model: TabStripModel, list: LazyListState) {
    LaunchedEffect(model.activeId, model.tabs.size) {
        val index = model.tabs.indexOfFirst { it.id == model.activeId }
        val info = list.layoutInfo
        val viewport = info.viewportEndOffset
        val full = info.visibleItemsInfo.filter { it.offset >= 0 && it.offset + it.size <= viewport }
        val target = TabStripLogic.revealIndex(index, full.firstOrNull()?.index ?: -1, full.lastOrNull()?.index ?: -1)
        if (target != null) list.animateScrollToItem(target)
    }
}

/**
 * Puts the tab bar around the page area: the strip across the top (it takes the status bar's place, so the page area below
 * is told the status bar is used up) or the list at the left edge (it takes the side insets). Without a bar ([model] null
 * or [StripPlacement.NONE]) the content is untouched.
 */
@Composable
fun TabBarChrome(placement: StripPlacement, model: TabStripModel?, calls: TabStripCalls, content: @Composable () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    if (model == null || placement == StripPlacement.NONE) {
        content()
        return
    }
    when (placement) {
        StripPlacement.TOP -> Column(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxWidth().background(scheme.background).statusBarsPadding().windowInsetsPadding(WindowInsets.sideSafe)) {
                TopTabStrip(model, calls)
            }
            Box(Modifier.weight(1f).fillMaxWidth().consumeWindowInsets(WindowInsets.statusBars)) { content() }
        }
        else -> Row(Modifier.fillMaxSize()) {
            val start = WindowInsets.sideSafe.only(WindowInsetsSides.Start)
            SideTabStrip(
                model, calls,
                Modifier.background(scheme.background).statusBarsPadding().windowInsetsPadding(start)
                    .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)),
            )
            Box(Modifier.weight(1f).fillMaxHeight().consumeWindowInsets(start)) { content() }
        }
    }
}
