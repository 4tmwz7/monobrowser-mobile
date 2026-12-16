package com.voluene.monobrowser.ui.tabs

import com.voluene.monobrowser.ui.common.cutoutPadding
import com.voluene.monobrowser.ui.common.maxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import com.voluene.monobrowser.ui.browser.BrowserMenu
import com.voluene.monobrowser.ui.browser.MenuEntry
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import com.voluene.monobrowser.data.TopSites
import com.voluene.monobrowser.ui.common.ConfirmDialog
import com.voluene.monobrowser.ui.common.MonoTextField
import com.voluene.monobrowser.ui.palette.PaletteEngine
import com.voluene.monobrowser.ui.start.monogram
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.zIndex
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import com.voluene.monobrowser.browser.SwipeDismiss
import kotlin.math.roundToInt
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import com.voluene.monobrowser.ui.common.mouseButtons
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import com.voluene.monobrowser.ui.common.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voluene.monobrowser.R
import com.voluene.monobrowser.browser.SplitPair
import com.voluene.monobrowser.browser.SplitSide
import com.voluene.monobrowser.browser.Tab
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.voluene.monobrowser.ui.common.MonoButton
import com.voluene.monobrowser.util.UrlUtils
import com.voluene.monobrowser.ui.theme.accent

/**
 * Full-screen tab list of the current workspace, with a workspace selector on top (tap = switch, long-press =
 * edit / reorder / delete, "+" = create). Private tabs are inverted and badged. A long press on a tab shows its
 * options ("Never sleep", "Move to workspace"); sleeping tabs are marked and their previews are shown in greyscale
 * (live tabs show theirs in colour).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TabSwitcher(
    tabs: List<Tab>,
    activeId: Long,
    canReopen: Boolean,
    onSwitch: (Long) -> Unit,
    onClose: (Long) -> Unit,
    onNewTab: () -> Unit,
    onNewPrivateTab: () -> Unit,
    onReopen: () -> Unit,
    onSetNeverSleep: (Long, Boolean) -> Unit,
    onSetPinned: (Long, Boolean) -> Unit,
    /** Drag to reorder: the tab takes the target's place; false when the move is not allowed (other group). */
    onMoveTab: (id: Long, targetId: Long) -> Boolean,
    onSetMuted: (Long, Boolean) -> Unit,
    /** Tabs that play sound right now (speaker icon; tap mutes / unmutes). */
    audible: Set<Long>,
    workspaces: WorkspaceUiState,
    onSwitchWorkspace: (String) -> Unit,
    onCreateWorkspace: (name: String, icon: String) -> Unit,
    onEditWorkspace: (id: String, name: String, icon: String) -> Unit,
    onMoveWorkspace: (id: String, delta: Int) -> Unit,
    onDeleteWorkspace: (id: String, closeTabs: Boolean) -> Unit,
    onMoveTabToWorkspace: (tabId: Long, workspaceId: String) -> Unit,
    onUndoClose: () -> Unit,
    onCloseAll: () -> Unit,
    /** "Archived tabs" of the header's menu. */
    onArchive: () -> Unit = {},
    onDismiss: () -> Unit,
    /** Page previews (tab id -> bitmap); tabs without one show their monogram. */
    thumbnails: Map<Long, ImageBitmap> = emptyMap(),
    /** The split view of this workspace (null = none): its two cards get an "L" / "R" badge. */
    split: SplitPair? = null,
    /** The window is wide enough for a split view: its entries are offered in the card menu. */
    canSplit: Boolean = false,
    /** "Open in split view": the tab goes beside the active one (the other pane's tab is replaced when a split exists). */
    onOpenSplit: (Long) -> Unit = {},
    onCloseSplit: () -> Unit = {},
    /** What the tabs cost (estimates): a small label and bar per card. Empty = off. */
    costs: com.voluene.monobrowser.cost.CostSnapshot = com.voluene.monobrowser.cost.CostSnapshot(),
    /** Optional state holder for costs (read only inside leaf badge/cost composables so 2 s ticks don't recompose the grid). */
    costState: androidx.compose.runtime.State<com.voluene.monobrowser.cost.CostSnapshot>? = null,
    /** Locked private tab ids whose cost should stay hidden. */
    lockedIds: Set<Long> = emptySet(),
    /** Live blocked-request count per tab (read inside the card's badge only so adblock ticks don't recompose the grid). */
    blockedCount: (Tab) -> Int = { it.blockedCount },
    /** Devices rows of a tab's menu ([com.voluene.monobrowser.handoff.HandoffMenu.tabEntries]) and what a tap runs. */
    devices: (Tab) -> List<com.voluene.monobrowser.handoff.DevicesEntry> = { emptyList() },
    onDevice: (Tab, com.voluene.monobrowser.handoff.DevicesEntry) -> Unit = { _, _ -> },
) {
    val scheme = MaterialTheme.colorScheme
    var optionsFor by remember { mutableStateOf<Long?>(null) }
    val dialogs = remember { WorkspaceDialogsState() }
    var query by remember { mutableStateOf("") }
    var headerMenu by remember { mutableStateOf(false) }
    var confirmCloseAll by remember { mutableStateOf(false) }
    var confirmClosePinned by remember { mutableStateOf<Long?>(null) }
    val drag = remember { TabDragState() }
    var undoTitle by remember { mutableStateOf<String?>(null) }
    var undoKey by remember { mutableIntStateOf(0) }
    LaunchedEffect(undoKey) { if (undoTitle != null) { delay(UNDO_MS); undoTitle = null } }
    val costLocale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0] ?: java.util.Locale.getDefault()
    val shown = remember(tabs, query) { TabList.filter(tabs, query) }
    val resolvedCosts = costState ?: rememberUpdatedState(costs)
    val maxMahState = remember(tabs, resolvedCosts, lockedIds) {
        derivedStateOf {
            val map = resolvedCosts.value.tabs
            tabs.maxOfOrNull { if (it.id in lockedIds) 0.0 else map[it.id]?.totalMah ?: 0.0 } ?: 0.0
        }
    }
    val grid = rememberLazyGridState(initialFirstVisibleItemIndex = (tabs.indexOfFirst { it.id == activeId } - 2).coerceAtLeast(0))
    val untitled = stringResource(R.string.tab_untitled)

    fun close(tab: Tab) {
        onClose(tab.id)
        // Only normal tabs with a page can come back (the same rule as "Reopen closed tab").
        undoTitle = if (!tab.isPrivate && tab.pageUrl.isNotBlank() && !UrlUtils.isAboutBlankUrl(tab.url)) {
            tab.title.ifBlank { UrlUtils.shortUrlLabel(tab.url) }
        } else null
        undoKey++
    }

    // Drag to reorder: the card under the finger takes the dragged tab's place; near the top / bottom edge the grid
    // scrolls (speed in dp/s, time-based: the same on any refresh rate).
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val canReorder by rememberUpdatedState(query.isEmpty())
    val moveTab by rememberUpdatedState(onMoveTab)
    fun followPointer(p: Offset) {
        val id = drag.id ?: return
        val height = grid.layoutInfo.viewportSize.height.toFloat()
        val edge = with(density) { REORDER_EDGE_DP.dp.toPx() }
        val max = with(density) { REORDER_SCROLL_DP_PER_S.dp.toPx() }
        drag.autoScroll = when {
            height <= 0f -> 0f
            p.y < edge -> -max * (1f - (p.y / edge).coerceIn(0f, 1f))
            p.y > height - edge -> max * (1f - ((height - p.y) / edge).coerceIn(0f, 1f))
            else -> 0f
        }
        val target = TabDragState.tabAt(grid, p, id) ?: return
        if (moveTab(id, target)) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }
    LaunchedEffect(drag) {
        snapshotFlow { drag.id != null && drag.autoScroll != 0f }.collect { scrolling ->
            if (!scrolling) return@collect
            var last = 0L
            while (drag.id != null && drag.autoScroll != 0f) {
                androidx.compose.runtime.withFrameNanos { now ->
                    val dt = if (last == 0L) 0f else (now - last) / 1_000_000_000f
                    last = now
                    dt
                }.let { dt -> if (dt > 0f) grid.scrollBy(drag.autoScroll * dt.coerceAtMost(0.05f)) }
                followPointer(drag.pointer)
            }
        }
    }

    val window = com.voluene.monobrowser.ui.common.rememberWindowClass()
    Column(
        Modifier.fillMaxSize().background(scheme.background).statusBarsPadding().cutoutPadding().navigationBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Header and filter: the same centred column as the buttons at the bottom (a DeX monitor is not one long row).
        Row(Modifier.maxWidth(window.contentMaxWidthDp).padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.tabs_title), color = scheme.onBackground, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(
                tabs.size.toString(), color = scheme.onBackground.copy(alpha = 0.55f), fontSize = 20.sp,
                modifier = Modifier.padding(start = 8.dp).weight(1f),
            )
            IconButton(onClick = onReopen, enabled = canReopen) {
                Icon(
                    com.voluene.monobrowser.ui.browser.MenuIcons.Restore, stringResource(R.string.tab_reopen_closed),
                    tint = scheme.onBackground.copy(alpha = if (canReopen) 1f else 0.3f),
                )
            }
            // Pinned tabs stay on "Close all": with nothing else open there is nothing to close.
            val canCloseAll = TabList.closableCount(tabs) > 0
            IconButton(onClick = { confirmCloseAll = true }, enabled = canCloseAll) {
                Icon(
                    Icons.Default.Delete, stringResource(R.string.tabs_close_all),
                    tint = scheme.onBackground.copy(alpha = if (canCloseAll) 1f else 0.3f),
                )
            }
            IconButton(onClick = { headerMenu = true }) {
                Icon(Icons.Default.MoreVert, stringResource(R.string.action_menu), tint = scheme.onBackground)
            }
            IconButton(onClick = onDismiss) {
                Icon(Icons.Default.Close, stringResource(R.string.tabs_close_switcher), tint = scheme.onBackground)
            }
        }
        WorkspaceBar(
            workspaces,
            onSwitch = onSwitchWorkspace,
            onOptions = { dialogs.options = it },
            onCreate = { dialogs.creating = true },
        )
        if (TabList.showsFilter(tabs.size, query)) {
            MonoTextField(query, { query = it }, stringResource(R.string.tabs_filter_hint), Modifier.maxWidth(window.contentMaxWidthDp).padding(start = 16.dp, end = 16.dp, bottom = 8.dp))
        }
        // Cards of ~170-240 dp: 2 on a phone, 3-4 on the unfolded Fold / tablets, up to 8 on a DeX monitor.
        val columns = window.tabColumns
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            modifier = Modifier.weight(1f).fillMaxWidth(), state = grid,
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        ) {
            items(shown, key = { it.id }, contentType = { "tab" }) { tab ->
                val dragged = drag.id == tab.id && drag.moved
                val currentTab by rememberUpdatedState(tab)
                Box(
                    // The dragged card is drawn above the others and does not animate to its slot (it follows the finger).
                    (if (dragged) Modifier.zIndex(1f) else Modifier.animateItem())
                        // Mouse: right click = the long-press menu, middle click closes (a pinned tab asks first).
                        .mouseButtons(
                            onSecondary = { optionsFor = currentTab.id },
                            onMiddle = { if (currentTab.pinned) confirmClosePinned = currentTab.id else close(currentTab) },
                        )
                        .tabReorderGesture(
                            tabId = tab.id, slotOf = { TabDragState.itemOffset(grid, it) }, state = drag,
                            canReorder = { canReorder },
                            onLongPress = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
                            onMenu = { optionsFor = currentTab.id },
                            onPointer = ::followPointer,
                            onDragEnd = {},
                        ),
                ) {
                    Box(Modifier.graphicsLayer {
                        val t = drag.translation(grid, tab.id)
                        translationX = t.x
                        translationY = t.y
                        if (t != Offset.Zero) { scaleX = 1.04f; scaleY = 1.04f }
                    }) {
                        // Pinned tabs are not closed by a swipe on its own: the card springs back and asks first.
                        SwipeToClose(
                            onClose = { if (currentTab.pinned) confirmClosePinned = currentTab.id else close(currentTab) },
                            label = stringResource(R.string.tab_close),
                            confirmFirst = tab.pinned,
                        ) {
                            TabCard(
                                ratio = window.tabCardRatio,
                                tab = tab,
                                active = tab.id == activeId,
                                splitSide = split?.sideOf(tab.id),
                                thumbnail = thumbnails[tab.id],
                                untitled = untitled,
                                audible = tab.id in audible,
                                costState = resolvedCosts,
                                maxMahState = maxMahState,
                                locked = tab.id in lockedIds,
                                costLocale = costLocale,
                                blockedCount = blockedCount,
                                lifted = dragged,
                                onClick = { onSwitch(tab.id) },
                                onClose = { close(tab) },
                                onToggleMute = { onSetMuted(tab.id, !tab.muted) },
                            )
                        }
                    }
                }
            }
        }
        undoTitle?.let { title ->
            Row(
                Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp).maxWidth(window.contentMaxWidthDp).background(scheme.onBackground)
                    .padding(start = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.tabs_closed, title), color = scheme.background, fontSize = 14.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                Text(
                    stringResource(R.string.tabs_undo).uppercase(), color = scheme.background, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp,
                    modifier = Modifier.clickable { onUndoClose(); undoTitle = null }.padding(horizontal = 16.dp, vertical = 14.dp),
                )
            }
        }
        Row(Modifier.maxWidth(window.contentMaxWidthDp).padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MonoButton(stringResource(R.string.tab_new), onNewTab, Modifier.weight(1f))
            MonoButton(stringResource(R.string.tab_new_private), onNewPrivateTab, Modifier.weight(1f), inverted = true)
        }
    }

    optionsFor?.let { id ->
        tabs.firstOrNull { it.id == id }?.let { tab ->
            val entries = tabMenuEntries(
                tab, activeId, audible, split, canSplit, workspaces,
                TabMenuCalls(
                    onOpenSplit = onOpenSplit, onCloseSplit = onCloseSplit, onSetPinned = onSetPinned, onSetMuted = onSetMuted,
                    onSetNeverSleep = onSetNeverSleep, onMoveToWorkspace = onMoveTabToWorkspace, onClose = { close(it) },
                    onDevice = onDevice,
                ),
                devices(tab),
            )
            BrowserMenu(entries, onDismiss = { optionsFor = null }, header = tab.title.ifBlank { UrlUtils.shortUrlLabel(tab.url).ifBlank { untitled } })
        }
    }

    confirmClosePinned?.let { id ->
        tabs.firstOrNull { it.id == id }?.let { tab ->
            ConfirmDialog(
                stringResource(R.string.tab_close_pinned_title),
                stringResource(R.string.tab_close_pinned_message, tab.title.ifBlank { UrlUtils.shortUrlLabel(tab.url).ifBlank { untitled } }),
                stringResource(R.string.tab_close),
                onConfirm = { close(tab) },
                onDismiss = { confirmClosePinned = null },
            )
        } ?: run { confirmClosePinned = null }
    }

    if (headerMenu) {
        BrowserMenu(listOf(MenuEntry(R.string.archive_title) { onArchive() }), onDismiss = { headerMenu = false })
    }

    if (confirmCloseAll) {
        CloseAllTabsDialog(tabs, onConfirm = { onCloseAll(); undoTitle = null }, onDismiss = { confirmCloseAll = false })
    }

    WorkspaceDialogs(dialogs, workspaces, onCreateWorkspace, onEditWorkspace, onMoveWorkspace, onDeleteWorkspace)
}

/** "Close all tabs?" (pinned tabs stay), asked by the tab switcher and the sidebar. */
@Composable
internal fun CloseAllTabsDialog(tabs: List<Tab>, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    ConfirmDialog(
        stringResource(R.string.tabs_close_all),
        stringResource(R.string.tabs_close_all_message, TabList.closableCount(tabs)),
        stringResource(R.string.tabs_close_all_confirm),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}

/** The words a card or a row is marked with. */
@Composable
internal fun tabBadgeText(badges: List<TabBadge>, blocked: Int): String = badges.map { badge ->
    when (badge) {
        TabBadge.PINNED -> stringResource(R.string.tab_pinned_badge)
        TabBadge.PRIVATE -> stringResource(R.string.tab_private_badge)
        TabBadge.DESKTOP -> stringResource(R.string.tab_desktop_badge)
        TabBadge.NEVER_SLEEP -> stringResource(R.string.tab_never_sleep_badge)
        TabBadge.SLEEPING -> stringResource(R.string.tab_sleeping_badge)
        TabBadge.SLOWED -> stringResource(R.string.tab_slowed_badge)
        TabBadge.BLOCKED -> stringResource(R.string.tab_blocked_count, blocked).uppercase()
    }
}.joinToString("  \u00b7  ")

/** What the tab [id] has cost, ready to draw; null while nothing is known (or the estimate is off). */
internal fun cardCost(id: Long, costs: com.voluene.monobrowser.cost.CostSnapshot, maxMah: Double, locale: java.util.Locale): CardCost? =
    costs.tabs[id]?.let { view ->
        CardCost(
            com.voluene.monobrowser.cost.CostFormat.tabLine(view, costs.capacityMah, locale),
            com.voluene.monobrowser.cost.CostFormat.barFraction(view.totalMah, maxMah), view.slowed,
        )
    }

/** The cost line with its bar against the dearest tab. */
@Composable
internal fun CostLine(cost: CardCost, fg: androidx.compose.ui.graphics.Color, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(cost.text, color = fg.copy(alpha = 0.85f), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Box(Modifier.padding(top = 3.dp).fillMaxWidth().height(2.dp).background(fg.copy(alpha = 0.2f))) {
            Box(Modifier.fillMaxWidth(cost.fraction.coerceIn(0f, 1f)).height(2.dp).background(fg))
        }
    }
}

private const val UNDO_MS = 4_000L
/** Auto-scroll while dragging a card: within this distance of the grid's top / bottom edge, up to this speed. */
private const val REORDER_EDGE_DP = 72
private const val REORDER_SCROLL_DP_PER_S = 900
private val WORD_BREAK = Regex("\\s+")

private fun splitQueryWords(query: String): List<String> =
    if (query.isBlank()) emptyList() else PaletteEngine.fold(query).split(WORD_BREAK).filter { it.isNotEmpty() }

private fun tabMatchesWords(tab: Tab, words: List<String>): Boolean {
    if (words.isEmpty()) return true
    val haystack = PaletteEngine.fold("${tab.title} ${tab.pageUrl}")
    return words.all { haystack.contains(it) }
}

/** Tab list filter: every word of [query] must appear in the title or the URL (accents ignored). */
internal fun tabMatches(tab: Tab, query: String): Boolean = tabMatchesWords(tab, splitQueryWords(query))

/**
 * Swipe sideways to close: the row follows the finger; released past a quarter of its width (see [SwipeDismiss]) or
 * flung sideways it flies out (in a time proportional to the distance left) and [onClose] runs, otherwise it springs
 * back. A haptic tick marks the point where letting go closes. The uncovered strip shows [label].
 */
@Composable
internal fun SwipeToClose(onClose: () -> Unit, label: String, modifier: Modifier = Modifier, confirmFirst: Boolean = false, content: @Composable () -> Unit) {
    val confirm by rememberUpdatedState(confirmFirst)
    val scheme = MaterialTheme.colorScheme
    var offsetPx by remember { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()
    var width by remember { mutableIntStateOf(1) }
    val close by rememberUpdatedState(onClose)
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current.density
    // Composition only sees which side is uncovered (it flips twice per gesture), not every drag step.
    val side by remember { derivedStateOf { sign(offsetPx) } }
    Box(modifier.fillMaxWidth().onSizeChanged { width = it.width.coerceAtLeast(1) }) {
        if (side != 0f) {
            Box(
                Modifier.matchParentSize().background(scheme.surfaceVariant).padding(horizontal = 20.dp),
                // Physical sides: the card's translation is not mirrored in right-to-left layouts.
                contentAlignment = if (side > 0) AbsoluteAlignment.CenterLeft else AbsoluteAlignment.CenterRight,
            ) {
                Text(label.uppercase(), color = scheme.onBackground, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            }
        }
        Box(
            Modifier.graphicsLayer {
                translationX = offsetPx
                alpha = 1f - (abs(offsetPx) / width).coerceIn(0f, 1f) * 0.6f
            }
                .pointerInput(density) {
                    val tracker = VelocityTracker()
                    var dragged = 0f
                    var armed = false
                    var settleJob: kotlinx.coroutines.Job? = null
                    // Touch and pen only: a mouse drag on a card reorders it (the card's close button and middle click close).
                    detectTouchHorizontalDrag(
                        onDragStart = {
                            settleJob?.cancel()
                            tracker.resetTracking()
                            dragged = offsetPx
                            armed = false
                        },
                        onDragEnd = {
                            val velocity = tracker.calculateVelocity().x
                            val w = width.toFloat()
                            settleJob = scope.launch {
                                val from = offsetPx
                                if (confirm && SwipeDismiss.shouldDismiss(from, w, velocity, density)) {
                                    // Protected (pinned): back in place, then the question.
                                    animate(from, 0f, animationSpec = spring()) { value, _ -> offsetPx = value }
                                    close()
                                } else if (SwipeDismiss.shouldDismiss(from, w, velocity, density)) {
                                    // shouldDismiss only accepts a fling in the drag's own direction.
                                    val target = if (from > 0) w else -w
                                    animate(
                                        from, target,
                                        animationSpec = tween(SwipeDismiss.flyOutMs(from, w, velocity), easing = LinearOutSlowInEasing),
                                    ) { value, _ -> offsetPx = value }
                                    close()
                                    offsetPx = 0f
                                } else {
                                    animate(from, 0f, initialVelocity = velocity, animationSpec = spring()) { value, _ -> offsetPx = value }
                                }
                            }
                        },
                        onDragCancel = {
                            settleJob = scope.launch {
                                animate(offsetPx, 0f, animationSpec = spring()) { value, _ -> offsetPx = value }
                            }
                        },
                        onHorizontalDrag = { change, delta ->
                            change.consume()
                            // Tracked in the row's own travel, not in local coordinates (the row moves under the finger).
                            dragged += delta
                            tracker.addPosition(change.uptimeMillis, Offset(dragged, 0f))
                            val nowArmed = SwipeDismiss.isArmed(dragged, width.toFloat(), density)
                            if (nowArmed && !armed) haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                            armed = nowArmed
                            offsetPx = dragged
                        },
                    )
                },
        ) { content() }
    }
}

/**
 * A tab in the grid: monogram + title + close on top, the page preview below (in colour; greyscale
 * only while the tab sleeps, applied when drawing so it follows sleep / wake-up).
 * Private tabs are inverted; the active tab has a heavy border; badges sit on the preview.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TabCard(
    ratio: Float,
    tab: Tab,
    active: Boolean,
    splitSide: SplitSide?,
    thumbnail: ImageBitmap?,
    untitled: String,
    audible: Boolean,
    costState: androidx.compose.runtime.State<com.voluene.monobrowser.cost.CostSnapshot>,
    maxMahState: androidx.compose.runtime.State<Double>,
    locked: Boolean,
    costLocale: java.util.Locale,
    blockedCount: (Tab) -> Int,
    lifted: Boolean,
    onClick: () -> Unit,
    onClose: () -> Unit,
    onToggleMute: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val bg = if (tab.isPrivate) scheme.onBackground else scheme.background
    val fg = if (tab.isPrivate) scheme.background else scheme.onBackground
    val key = TopSites.hostKey(tab.url)
    val host = tab.shortLabel.substringBefore('/')
    val cardShape = com.voluene.monobrowser.ui.theme.MonoShape.medium
    Column(
        Modifier.fillMaxWidth().aspectRatio(ratio).clip(cardShape).background(bg)
            .border(
                if (active || lifted) 3.dp else if (splitSide != null) 2.dp else 1.dp,
                if (active || lifted || splitSide != null) accent.fill else scheme.outline, cardShape,
            )
            // The long press (menu / drag to reorder) is handled by the grid item around the card.
            .clickable(onClick = onClick).pointerHoverIcon(PointerIcon.Hand),
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            com.voluene.monobrowser.ui.common.SiteMonogram(tab.url, size = 20.dp, color = fg)
            Text(
                tab.title.ifBlank { host.ifBlank { untitled } }, color = fg, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = 8.dp),
            )
            if (splitSide != null) SplitBadge(splitSide, active, fg, bg)
            if (audible || tab.muted) {
                // Sound: tap mutes / unmutes the tab.
                val label = stringResource(if (tab.muted) R.string.tab_unmute else R.string.tab_mute)
                Box(
                    Modifier.size(36.dp).clickable(onClickLabel = label, onClick = onToggleMute),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (tab.muted) com.voluene.monobrowser.ui.browser.MenuIcons.VolumeOff else com.voluene.monobrowser.ui.browser.MenuIcons.VolumeUp,
                        label, tint = fg, modifier = Modifier.size(16.dp),
                    )
                }
            }
            if (tab.pinned) {
                // Pinned: no close button (closing takes the menu, or a swipe with a question).
                Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                    Icon(com.voluene.monobrowser.ui.browser.MenuIcons.Pin, stringResource(R.string.tab_pinned_badge), tint = fg, modifier = Modifier.size(16.dp))
                }
            } else {
                Box(
                    Modifier.size(40.dp).clickable(onClickLabel = stringResource(R.string.tab_close), onClick = onClose),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Default.Close, stringResource(R.string.tab_close), tint = fg, modifier = Modifier.size(18.dp)) }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(fg.copy(alpha = 0.25f)))
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
            if (thumbnail != null) {
                Image(
                    thumbnail, contentDescription = null, contentScale = ContentScale.Crop, alignment = Alignment.TopCenter,
                    colorFilter = if (tab.sleeping) GreyScale else null, modifier = Modifier.fillMaxSize(),
                )
            } else {
                Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(if (key != null) monogram(TopSites.label(key)) else if (tab.showsLocalDocument) monogram(host) else "+", color = fg.copy(alpha = 0.8f), fontSize = 34.sp, fontWeight = FontWeight.Bold)
                    if (host.isNotBlank()) {
                        Text(host, color = fg.copy(alpha = 0.6f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                    }
                }
            }
            TabCardBadges(tab, locked, costState, blockedCount, bg, fg, Modifier.align(Alignment.BottomStart))
        }
        TabCardCostFooter(tab.id, locked, costState, maxMahState, costLocale, fg)
    }
}

/** Narrowly scoped badge overlay so per-tab adblock/throttle updates only recompose this badge text. */
@Composable
private fun TabCardBadges(
    tab: Tab,
    locked: Boolean,
    costState: androidx.compose.runtime.State<com.voluene.monobrowser.cost.CostSnapshot>,
    blockedCount: (Tab) -> Int,
    bg: androidx.compose.ui.graphics.Color,
    fg: androidx.compose.ui.graphics.Color,
    modifier: Modifier,
) {
    val blocked by remember(tab, blockedCount) { derivedStateOf { blockedCount(tab) } }
    val slowed by remember(tab.id, locked, costState) {
        derivedStateOf { !locked && costState.value.tabs[tab.id]?.slowed == true }
    }
    val badges = TabList.badges(tab, slowed, blocked)
    if (badges.isNotEmpty()) {
        Text(
            tabBadgeText(badges, blocked), color = bg, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp,
            maxLines = 2, modifier = modifier.padding(6.dp).background(fg).padding(horizontal = 5.dp, vertical = 2.dp),
        )
    }
}

/** Narrowly scoped cost footer so 2 s cost refreshes only recompose cards whose displayed cost changed. */
@Composable
private fun TabCardCostFooter(
    tabId: Long,
    locked: Boolean,
    costState: androidx.compose.runtime.State<com.voluene.monobrowser.cost.CostSnapshot>,
    maxMahState: androidx.compose.runtime.State<Double>,
    locale: java.util.Locale,
    fg: androidx.compose.ui.graphics.Color,
) {
    val cost by remember(tabId, locked, costState, maxMahState, locale) {
        derivedStateOf { if (locked) null else cardCost(tabId, costState.value, maxMahState.value, locale) }
    }
    val shown = cost ?: return
    // What the page has cost so far (an estimate): the share of the battery and the data, a bar against the dearest tab.
    Box(Modifier.fillMaxWidth().height(1.dp).background(fg.copy(alpha = 0.25f)))
    CostLine(shown, fg, Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 5.dp))
}

/** Shown in the split view: the tab's pane (the focused one is filled). */
@Composable
internal fun SplitBadge(side: SplitSide, focused: Boolean, fg: androidx.compose.ui.graphics.Color, bg: androidx.compose.ui.graphics.Color) {
    val paneLabel = stringResource(if (side == SplitSide.LEFT) R.string.split_left_pane else R.string.split_right_pane)
    val shape = com.voluene.monobrowser.ui.theme.MonoShape.small
    Box(
        Modifier.padding(end = 4.dp).size(20.dp).background(if (focused) fg else bg, shape).border(1.dp, fg, shape)
            .semantics { contentDescription = paneLabel },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            stringResource(if (side == SplitSide.LEFT) R.string.split_left_badge else R.string.split_right_badge),
            color = if (focused) bg else fg, fontSize = 10.sp, fontWeight = FontWeight.Bold,
        )
    }
}

/** The cost line of a tab card: its text, the length of its bar (0..1) and whether the tab is being slowed down. */
internal data class CardCost(val text: String, val fraction: Float, val slowed: Boolean)

/** Preview of a sleeping tab (no live WebView): desaturated. */
private val GreyScale = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
