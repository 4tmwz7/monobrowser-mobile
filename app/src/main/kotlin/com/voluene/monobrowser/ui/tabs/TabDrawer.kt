package com.voluene.monobrowser.ui.tabs

import android.view.View
import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.AbsoluteRoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voluene.monobrowser.R
import com.voluene.monobrowser.browser.SplitPair
import com.voluene.monobrowser.cost.CostSnapshot
import com.voluene.monobrowser.ui.browser.MenuEntry
import com.voluene.monobrowser.ui.common.IconButton
import com.voluene.monobrowser.ui.common.MonoTextField
import com.voluene.monobrowser.ui.common.PointerMenu
import com.voluene.monobrowser.browser.Tab
import com.voluene.monobrowser.data.TopSites
import androidx.compose.ui.zIndex
import com.voluene.monobrowser.ui.browser.MenuIcons
import com.voluene.monobrowser.ui.browser.TabsPull
import com.voluene.monobrowser.ui.browser.SidebarMath
import com.voluene.monobrowser.ui.common.BackGesture
import com.voluene.monobrowser.ui.common.MonoButton
import com.voluene.monobrowser.ui.common.PointerAnchor
import com.voluene.monobrowser.ui.common.SiteMonogram
import com.voluene.monobrowser.ui.common.handCursor
import com.voluene.monobrowser.ui.common.mouseButtons
import com.voluene.monobrowser.ui.common.sideSafe
import com.voluene.monobrowser.ui.start.StartIcons
import com.voluene.monobrowser.ui.start.rememberFavicon
import com.voluene.monobrowser.ui.theme.BlurredViews
import com.voluene.monobrowser.ui.theme.LocalMonoShapes
import com.voluene.monobrowser.ui.theme.LocalUiTokens
import com.voluene.monobrowser.ui.theme.ShapeSize
import com.voluene.monobrowser.ui.theme.MonoShape
import com.voluene.monobrowser.ui.theme.clearUiBlur
import com.voluene.monobrowser.ui.theme.setUiBlur
import com.voluene.monobrowser.util.UrlUtils
import com.voluene.monobrowser.ui.theme.accent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * State of the tab sidebar: how far it is in ([progress] 0 = gone, 1 = fully in). The address bar's swipe drives it 1:1
 * ([dragTarget]); a release, a tap outside, the back gesture or a swipe to the left settle it with a spring that stops
 * at both ends (no overshoot: the panel never comes off the screen's edge). [progress] is only read in the layout /
 * draw phase; composition reads [visible] and [open], which flip once per opening and closing.
 */
@Stable
class SidebarState(private val scope: CoroutineScope) {
    var progress by mutableFloatStateOf(0f)
        private set

    /** The sidebar has been opened and not yet closed (also while it springs open): back closes it. */
    var open by mutableStateOf(false)
        private set

    /** The sidebar is composed: from the first drag step until it has sprung all the way shut. */
    var visible by mutableStateOf(false)
        private set

    private var job: Job? = null

    /** A settle animation is running (the bar's own gestures wait for it). */
    val settling: Boolean get() = job?.isActive == true

    private fun settle(target: Float, velocity: Float) {
        job?.cancel()
        job = null
        if (progress == target) return arrived(target)
        job = scope.launch {
            val anim = Animatable(progress)
            anim.updateBounds(0f, 1f) // the animation ends at a bound: no overshoot, no bounce back into view
            anim.animateTo(target, spring(dampingRatio = 0.85f, stiffness = 420f), velocity) { progress = value }
            // Only reached when nothing took over (a cancelled settle must not overwrite the new drag's progress).
            arrived(target)
        }
    }

    private fun arrived(target: Float) {
        progress = target
        if (target == 0f) visible = false
    }

    /** The bar's drag: the sidebar follows the finger. */
    fun drag(p: Float) {
        job?.cancel()
        job = null
        visible = true
        progress = p.coerceIn(0f, 1f)
    }

    /** Release of a drag (from the bar when opening, from the sidebar / page when closing); [velocity] is in progress per second. */
    fun release(open: Boolean, velocity: Float) {
        this.open = open
        if (open) visible = true
        settle(if (open) 1f else 0f, velocity)
    }

    fun openNow() = release(true, 0f)
    fun close() = release(false, 0f)

    /** Gone at once, without an animation (picture in picture). */
    fun snapClosed() {
        job?.cancel()
        job = null
        open = false
        arrived(0f)
    }

    /** The back gesture's progress: the sidebar pulls back a little (it is only committed with [close] when the gesture completes). */
    fun back(p: Float) {
        if (!open) return
        job?.cancel()
        job = null
        progress = 1f - 0.3f * BackGesture.ease(p)
    }

    /** The back gesture was abandoned: back to where it was - unless something else has closed the sidebar meanwhile. */
    fun backCancelled() {
        if (open) openNow()
    }

    /** The bar's end of the sidebar: what a swipe on the address bar reports to. */
    fun dragTarget(widthPx: () -> Float): TabsPull = TabsPull(
        onDrag = { p ->
            if (!visible) open = false
            drag(p)
        },
        // The bar reports px/s along the swipe; the state wants progress per second.
        onRelease = { open, velocity -> release(open, velocity / widthPx().coerceAtLeast(1f)) },
        busy = { settling },
    )
}

@Composable
fun rememberSidebarState(): SidebarState {
    val scope = rememberCoroutineScope()
    return remember { SidebarState(scope) }
}

/** What the sidebar shows (already restricted to the current workspace; locked private tabs arrive without title / address). */
@Immutable
class DrawerModel(
    val tabs: List<Tab>,
    val activeId: Long,
    val lockedIds: Set<Long>,
    val audible: Set<Long>,
    val workspaces: WorkspaceUiState,
    val icons: StartIcons,
    /** "Reopen closed tab" has something to bring back. */
    val canReopen: Boolean = false,
    /** The split view of this workspace where the window fits one: its two rows get an "L" / "R" badge. */
    val split: SplitPair? = null,
)

/** What the sidebar runs. */
class DrawerCalls(
    val onSwitch: (Long) -> Unit,
    /** The close control / a swipe on a row (the screen asks first for a pinned tab and brings the undo). */
    val onClose: (Tab) -> Unit,
    val onUndo: () -> Unit,
    val onNewTab: () -> Unit,
    val onNewPrivateTab: () -> Unit,
    val onMoveTab: (id: Long, targetId: Long) -> Boolean,
    val onTabMenu: (Tab, PointerAnchor) -> Unit,
    val onToggleMute: (Tab) -> Unit,
    val onSwitchWorkspace: (String) -> Unit,
    val onCreateWorkspace: (name: String, icon: String) -> Unit,
    val onEditWorkspace: (id: String, name: String, icon: String) -> Unit,
    val onMoveWorkspace: (id: String, delta: Int) -> Unit,
    val onDeleteWorkspace: (id: String, closeTabs: Boolean) -> Unit,
    val onReopen: () -> Unit,
    val onCloseAll: () -> Unit,
    /** Read by a row only (it changes several times a second while a page loads). */
    val blockedCount: (Tab) -> Int = { it.blockedCount },
)

/**
 * The layer of the sidebar over the page: the scrim (it closes the sidebar by a tap or a swipe to the left), the panel
 * sliding in from the left edge with [SidebarState.progress], and the back gesture. Nothing is composed while the
 * sidebar is gone. [undoTitle] shows the "closed - undo" strip for the tab the screen just closed. The panel is on the
 * left also in right-to-left layouts: it follows the physical "swipe right" that opens it. [costs] (what the tabs cost,
 * estimates; empty = off) is only composed, and its refreshes only read, while the sidebar is up.
 */
@Composable
fun SidebarLayer(
    state: SidebarState,
    widthDp: Float,
    model: DrawerModel?,
    calls: DrawerCalls,
    undoTitle: String?,
    modifier: Modifier = Modifier,
    costs: @Composable () -> androidx.compose.runtime.State<CostSnapshot> = { remember { mutableStateOf(CostSnapshot()) } },
) {
    val density = LocalDensity.current
    val widthPx = with(density) { widthDp.dp.toPx() }
    val flingV = with(density) { 600.dp.toPx() }
    val tokens = LocalUiTokens.current
    PredictiveBackHandler(enabled = state.open) { events ->
        try {
            events.collect { event -> state.back(event.progress) }
            state.close()
        } catch (e: CancellationException) {
            state.backCancelled()
            throw e
        }
    }
    if (!state.visible || model == null) return
    val costState = costs()
    val dialogs = remember { SidebarDialogs() }
    // Closing by a swipe to the left on the scrim (the page's strip beside the panel): the sidebar follows the finger back.
    val closeDrag = Modifier.pointerInput(widthPx) {
        val tracker = VelocityTracker()
        var travel = 0f
        var start = 0f
        detectHorizontalDragGestures(
            onDragStart = { tracker.resetTracking(); travel = 0f; start = state.progress },
            onHorizontalDrag = { change, delta ->
                change.consume()
                travel += delta
                tracker.addPosition(change.uptimeMillis, Offset(travel, 0f))
                state.drag(start + travel / widthPx.coerceAtLeast(1f))
            },
            onDragEnd = {
                val velocity = tracker.calculateVelocity().x / widthPx.coerceAtLeast(1f) // progress per second
                state.release(SidebarMath.shouldStayOpen(state.progress, velocity * widthPx, flingV), velocity)
            },
            onDragCancel = { state.release(true, 0f) },
        )
    }
    Box(
        modifier.fillMaxSize()
            // Swallows everything that reaches the layer: the page below is not touchable while the sidebar is up.
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } },
    ) {
        Box(
            Modifier.fillMaxSize().drawBehind { drawRect(tokens.scrimColor(state.progress)) }
                .then(closeDrag)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClickLabel = stringResource(R.string.tab_sidebar_close)) { state.close() },
        )
        val scheme = MaterialTheme.colorScheme
        // The style's container corners on the free side (square in MONO without "rounded corners").
        val radius = LocalMonoShapes.current.radius(ShapeSize.Container)
        val panelShape: Shape = if (radius.value > 0f) AbsoluteRoundedCornerShape(topRight = radius, bottomRight = radius) else RectangleShape
        Box(
            Modifier.align(AbsoluteAlignment.TopLeft).fillMaxHeight().width(widthDp.dp)
                .graphicsLayer { translationX = -(1f - state.progress) * size.width }
                .then(if (tokens.isMaterial) Modifier.shadow(tokens.elevation, panelShape, clip = false) else Modifier)
                .clip(panelShape)
                .background(tokens.surface(scheme))
                .then(if (tokens.dividers) Modifier.drawBehind {
                    drawLine(scheme.onBackground, Offset(size.width - 0.5f, 0f), Offset(size.width - 0.5f, size.height), strokeWidth = 1.dp.toPx())
                } else Modifier),
        ) {
            DrawerContent(model, costState, calls, undoTitle, closeDrag, dialogs, state.open, onClose = state::close)
        }
        // Outside the panel: the menu and the dialogs cover the screen, not the clipped, sliding column.
        dialogs.menuAt?.let { anchor ->
            val entries = listOf(
                MenuEntry(R.string.tab_reopen_closed, enabled = model.canReopen) { calls.onReopen() },
                MenuEntry(R.string.tabs_close_all, enabled = TabList.closableCount(model.tabs) > 0) { dialogs.confirmCloseAll = true },
            )
            PointerMenu(entries, anchor, onDismiss = { dialogs.menuAt = null })
        }
        if (dialogs.confirmCloseAll) {
            CloseAllTabsDialog(model.tabs, onConfirm = calls.onCloseAll, onDismiss = { dialogs.confirmCloseAll = false })
        }
        WorkspaceDialogs(
            dialogs.workspaces, model.workspaces, calls.onCreateWorkspace, calls.onEditWorkspace, calls.onMoveWorkspace, calls.onDeleteWorkspace,
        )
    }
}

/** What the sidebar has open above itself. */
@Stable
private class SidebarDialogs {
    val workspaces = WorkspaceDialogsState()
    var menuAt by mutableStateOf<PointerAnchor?>(null)
    var confirmCloseAll by mutableStateOf(false)
}

/**
 * A blur of the page behind the sidebar (Android 12+, MATERIAL): follows [SidebarState.progress] in a few steps. Every
 * view it blurred is cleared again: when the sidebar goes, when another tab or workspace comes up, when it leaves the
 * composition. [targets] must not create a WebView (only live ones).
 */
@Composable
fun SidebarBlurEffect(state: SidebarState, targets: () -> List<View>) {
    val tokens = LocalUiTokens.current
    val density = LocalDensity.current
    val current by rememberUpdatedState(targets)
    if (!tokens.blur) return
    val maxPx = with(density) { tokens.blurRadius.toPx() }
    val blurred = remember { BlurredViews<View>(apply = { view, radius -> view.setUiBlur(radius) }, clear = { it.clearUiBlur() }) }
    DisposableEffect(blurred) { onDispose { blurred.clearAll() } }
    LaunchedEffect(blurred, state, maxPx) {
        snapshotFlow { SidebarMath.blurRadius(state.progress, maxPx) to current() }.collect { (radius, views) -> blurred.update(views, radius) }
    }
}

private val GreyScale = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })

/**
 * The sidebar: what the tab switcher has, as a column. A header with the rarer actions in its menu, the workspaces, the
 * filter, the tabs of the current workspace and "new tab" at the bottom.
 */
@Composable
private fun DrawerContent(
    model: DrawerModel,
    costState: androidx.compose.runtime.State<CostSnapshot>,
    calls: DrawerCalls,
    undoTitle: String?,
    closeDrag: Modifier,
    dialogs: SidebarDialogs,
    open: Boolean,
    onClose: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val tokens = LocalUiTokens.current
    // A list of its own per workspace (switching keeps the sidebar up).
    val list = key(model.workspaces.currentId) {
        rememberLazyListState(initialFirstVisibleItemIndex = (model.tabs.indexOfFirst { it.id == model.activeId } - 2).coerceAtLeast(0))
    }
    val drag = remember { TabDragState() }
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val moveTab by rememberUpdatedState(calls.onMoveTab)
    val untitled = stringResource(R.string.tab_untitled)
    // The filter searches the current workspace and does not carry over to another one.
    var query by remember(model.workspaces.currentId) { mutableStateOf("") }
    val shown = remember(model.tabs, query) { TabList.filter(model.tabs, query) }
    // A filtered list is not the tab order: nothing is reordered in it.
    val canReorder by rememberUpdatedState(query.isEmpty())
    val focus = LocalFocusManager.current
    var filtering by remember { mutableStateOf(false) }
    // The keyboard of the filter goes with the sidebar.
    LaunchedEffect(open) { if (!open && filtering) focus.clearFocus() }
    val maxMahState = remember(model.tabs, model.lockedIds, costState) {
        androidx.compose.runtime.derivedStateOf {
            val map = costState.value.tabs
            model.tabs.maxOfOrNull { if (it.id in model.lockedIds) 0.0 else map[it.id]?.totalMah ?: 0.0 } ?: 0.0
        }
    }
    val locale = LocalConfiguration.current.locales[0] ?: java.util.Locale.getDefault()
    fun reorderTo(p: Offset, id: Long) {
        val slots = list.layoutInfo.visibleItemsInfo.map { StripSlot(it.key, it.offset.toFloat(), it.size.toFloat()) }
        val target = TabStripLogic.slotAt(slots, p.y, id) as? Long ?: return
        if (moveTab(id, target)) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
    }
    // Auto-scroll of the list while a row is dragged near its ends (time based, in dp/s).
    LaunchedEffect(drag, list) {
        snapshotFlow { drag.id != null && drag.moved }.collect { dragging ->
            if (!dragging) return@collect
            var last = 0L
            while (drag.id != null) {
                val viewport = list.layoutInfo.viewportSize.height.toFloat()
                val speed = TabStripLogic.edgeScroll(
                    drag.pointer.y, viewport, with(density) { TabStripLogic.EDGE_DP.dp.toPx() }, with(density) { TabStripLogic.EDGE_SPEED_DP_PER_S.dp.toPx() },
                )
                val dt = androidx.compose.runtime.withFrameNanos { now ->
                    val d = if (last == 0L) 0f else (now - last) / 1_000_000_000f
                    last = now
                    d
                }
                if (speed != 0f && dt > 0f) {
                    list.scrollBy(speed * dt.coerceAtMost(0.05f))
                    val id = drag.id ?: break
                    reorderTo(drag.pointer, id)
                }
            }
        }
    }
    Column(Modifier.fillMaxSize().statusBarsPadding().windowInsetsPadding(WindowInsets.sideSafe.only(WindowInsetsSides.Left)).imePadding()) {
        DrawerHeader(model.tabs.size, onMenu = { dialogs.menuAt = it }, onClose = onClose, modifier = closeDrag)
        // Workspaces: the switcher's chips (tap = switch, long press = options, "+" = create).
        Box(closeDrag) {
            WorkspaceBar(
                state = model.workspaces, onSwitch = calls.onSwitchWorkspace,
                onOptions = { dialogs.workspaces.options = it }, onCreate = { dialogs.workspaces.creating = true },
            )
        }
        if (TabList.showsFilter(model.tabs.size, query)) {
            MonoTextField(
                query, { query = it }, stringResource(R.string.tabs_filter_hint),
                Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp).onFocusChanged { filtering = it.hasFocus },
                onDone = { focus.clearFocus() },
            )
        }
        if (tokens.dividers) Box(Modifier.fillMaxWidth().height(1.dp).background(scheme.outline))
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                state = list, modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(shown, key = { it.id }, contentType = { "tab" }) { tab ->
                    DrawerRow(tab, model, calls, list, drag, { canReorder }, ::reorderTo, untitled, costState, maxMahState, locale)
                }
            }
            // The row the user closed last, with "Undo" (the screen's message bar is behind the sidebar).
            if (undoTitle != null) {
                Row(
                    Modifier.align(Alignment.BottomCenter).padding(8.dp).fillMaxWidth().clip(MonoShape.medium)
                        .background(scheme.onBackground).padding(start = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.tabs_closed, undoTitle), color = scheme.background, fontSize = 13.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                    Box(Modifier.heightIn(min = 40.dp).clickable(onClick = calls.onUndo).handCursor().padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                        Text(stringResource(R.string.tabs_undo).uppercase(), color = scheme.background, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        if (tokens.dividers) Box(Modifier.fillMaxWidth().height(1.dp).background(scheme.outline))
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(8.dp).then(closeDrag),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MonoButton(stringResource(R.string.tab_new), calls.onNewTab, Modifier.weight(1f), inverted = true, horizontalPadding = DRAWER_BUTTON_PADDING, maxLines = 1)
            DrawerPrivateButton(calls.onNewPrivateTab, Modifier.weight(1f))
        }
    }
}

private val DRAWER_BUTTON_PADDING = 8.dp

/** "Tabs" and their number, the menu of the rarer actions, close. */
@Composable
private fun DrawerHeader(count: Int, onMenu: (PointerAnchor) -> Unit, onClose: () -> Unit, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    val coords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    Row(modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.tabs_title), color = scheme.onBackground, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(
            count.toString(), color = scheme.onBackground.copy(alpha = 0.55f), fontSize = 20.sp,
            modifier = Modifier.padding(start = 8.dp).weight(1f),
        )
        IconButton(
            onClick = {
                val rect = coords[0]?.takeIf { it.isAttached }?.boundsInWindow()
                onMenu(rect?.let { PointerAnchor.Below(it.left.toInt(), it.top.toInt(), it.bottom.toInt()) } ?: PointerAnchor.Point(0, 0))
            },
            modifier = Modifier.onPlaced { coords[0] = it },
        ) { Icon(Icons.Default.MoreVert, stringResource(R.string.action_menu), tint = scheme.onBackground) }
        IconButton(onClick = onClose) { Icon(Icons.Default.Close, stringResource(R.string.tab_sidebar_close), tint = scheme.onBackground) }
    }
}

/** "New private tab" on one line: where it does not fit (a narrow sidebar), the short label, spoken in full. */
@Composable
private fun DrawerPrivateButton(onClick: () -> Unit, modifier: Modifier) {
    val full = stringResource(R.string.tab_new_private)
    val measurer = rememberTextMeasurer()
    val style = LocalTextStyle.current.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium)
    val density = LocalDensity.current
    val fullWidthPx = remember(full, style, density) { measurer.measure(full, style, maxLines = 1).size.width }
    val padPx = with(density) { (DRAWER_BUTTON_PADDING * 2).roundToPx() }
    BoxWithConstraints(modifier) {
        val room = constraints.maxWidth - padPx
        val fits = fullWidthPx <= room
        MonoButton(
            if (fits) full else stringResource(R.string.tab_new_private_short), onClick,
            Modifier.fillMaxWidth().then(if (fits) Modifier else Modifier.semantics { contentDescription = full }),
            horizontalPadding = DRAWER_BUTTON_PADDING, maxLines = 1,
        )
    }
}

/** One tab: its mark, title and address, the close control; swipe = close, long press = menu / drag to reorder. */
@Composable
private fun DrawerRow(
    tab: Tab,
    model: DrawerModel,
    calls: DrawerCalls,
    list: androidx.compose.foundation.lazy.LazyListState,
    drag: TabDragState,
    canReorder: () -> Boolean,
    reorderTo: (Offset, Long) -> Unit,
    untitled: String,
    costState: androidx.compose.runtime.State<CostSnapshot>,
    maxMahState: androidx.compose.runtime.State<Double>,
    locale: java.util.Locale,
) {
    val scheme = MaterialTheme.colorScheme
    val tokens = LocalUiTokens.current
    val active = tab.id == model.activeId
    val locked = tab.id in model.lockedIds
    val currentTab by rememberUpdatedState(tab)
    val dragged = drag.id == tab.id && drag.moved
    val host = tab.shortLabel.substringBefore('/')
    val label = TabStripLogic.label(tab.title, host, untitled)
    val fillActive = if (tokens.isMaterial) accent.fill.copy(alpha = 0.12f) else accent.fill
    val fg = if (active && !tokens.isMaterial) accent.on else scheme.onBackground
    val shape = MonoShape.medium
    val coords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    fun anchor(): PointerAnchor = coords[0]?.takeIf { it.isAttached }?.boundsInWindow()
        ?.let { PointerAnchor.Below(it.left.toInt(), it.top.toInt(), it.bottom.toInt()) } ?: PointerAnchor.Point(0, 0)
    val slotOf = remember(list) {
        { id: Long -> list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == id }?.let { Offset(0f, it.offset.toFloat()) } }
    }
    val closeLabel = stringResource(R.string.tab_close)
    val haptics = LocalHapticFeedback.current
    Box(
        (if (dragged) Modifier.zIndex(1f) else Modifier)
            // Outside the graphics layer that moves the dragged row: inside it the pointer's position would shift with
            // the row and the drag would jump back and forth every frame.
            .tabReorderGesture(
                tabId = tab.id, slotOf = slotOf, state = drag, canReorder = canReorder,
                onLongPress = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
                onMenu = { calls.onTabMenu(currentTab, anchor()) },
                onPointer = { p -> reorderTo(p, tab.id) }, onDragEnd = {},
            )
            .mouseButtons(onSecondary = { calls.onTabMenu(currentTab, anchor()) }, onMiddle = { calls.onClose(currentTab) })
            .graphicsLayer { translationY = drag.translation(slotOf(tab.id), tab.id).y },
    ) {
        SwipeToClose(onClose = { calls.onClose(currentTab) }, label = closeLabel, confirmFirst = tab.pinned) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(shape)
                    .background(if (active) fillActive else if (tab.isPrivate) scheme.onBackground.copy(alpha = 0.08f) else Color.Transparent)
                    .then(if (!active && !tokens.isMaterial) Modifier.border(1.dp, scheme.outline, shape) else Modifier)
                    .onPlaced { coords[0] = it }
                    .clickable(onClickLabel = label) { calls.onSwitch(currentTab.id) }
                    .handCursor()
                    .padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DrawerTabMark(tab, model, fg, locked)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Text(
                        label, color = fg.copy(alpha = if (tab.sleeping && !active) 0.65f else 1f), fontSize = 14.sp,
                        fontWeight = if (active) FontWeight.Medium else FontWeight.Normal, fontStyle = if (tab.isPrivate) FontStyle.Italic else null,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (host.isNotBlank() && !locked) {
                        Text(host, color = fg.copy(alpha = 0.6f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    DrawerRowBadges(tab, locked, calls, costState, fg)
                    DrawerRowCost(tab.id, locked, costState, maxMahState, locale, fg)
                }
                model.split?.sideOf(tab.id)?.let { side -> SplitBadge(side, active, fg, if (fg == scheme.background) scheme.onBackground else scheme.background) }
                if (tab.id in model.audible || tab.muted) {
                    val muteLabel = stringResource(if (tab.muted) R.string.tab_unmute else R.string.tab_mute)
                    Box(
                        Modifier.size(40.dp).clickable(onClickLabel = muteLabel) { calls.onToggleMute(currentTab) }.handCursor(),
                        contentAlignment = Alignment.Center,
                    ) { Icon(if (tab.muted) MenuIcons.VolumeOff else MenuIcons.VolumeUp, muteLabel, tint = fg, modifier = Modifier.size(16.dp)) }
                }
                if (tab.pinned) {
                    Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                        Icon(MenuIcons.Pin, stringResource(R.string.tab_pinned_badge), tint = fg, modifier = Modifier.size(16.dp))
                    }
                } else {
                    Box(
                        Modifier.size(40.dp).clickable(onClickLabel = closeLabel) { calls.onClose(currentTab) }.handCursor()
                            .semantics { contentDescription = closeLabel },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Default.Close, null, tint = fg, modifier = Modifier.size(18.dp)) }
                }
            }
        }
    }
}

/** The tab's mark: the lock of a private tab, the site's icon, else its letter tile. */
@Composable
private fun DrawerTabMark(tab: Tab, model: DrawerModel, fg: Color, locked: Boolean) {
    if (tab.isPrivate) {
        Icon(Icons.Default.Lock, null, tint = fg, modifier = Modifier.size(24.dp).padding(2.dp))
        return
    }
    val host = TopSites.hostKey(tab.url)
    val icon = if (!locked && host != null && model.icons.show) rememberFavicon(model.icons.store, host) else null
    if (icon != null) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            Image(icon, null, contentScale = ContentScale.Fit, colorFilter = if (model.icons.grayscale) GreyScale else null, modifier = Modifier.size(20.dp))
        }
    } else {
        SiteMonogram(tab.url, size = 24.dp, color = fg)
    }
}

/** Narrowly scoped badge line so per-tab adblock/throttle ticks only recompose this row's badge. */
@Composable
private fun DrawerRowBadges(
    tab: Tab,
    locked: Boolean,
    calls: DrawerCalls,
    costState: androidx.compose.runtime.State<CostSnapshot>,
    fg: Color,
) {
    val blocked by remember(tab, calls) { androidx.compose.runtime.derivedStateOf { calls.blockedCount(tab) } }
    val slowed by remember(tab.id, locked, costState) {
        androidx.compose.runtime.derivedStateOf { !locked && costState.value.tabs[tab.id]?.slowed == true }
    }
    val badges = TabList.rowBadges(tab, slowed, blocked)
    if (badges.isNotEmpty()) {
        Text(
            tabBadgeText(badges, blocked), color = fg.copy(alpha = 0.7f), fontSize = 9.sp, fontWeight = FontWeight.Bold,
            letterSpacing = 0.5.sp, maxLines = 2,
        )
    }
}

/** Narrowly scoped cost line so 2 s cost refreshes only recompose rows whose formatted cost changed. */
@Composable
private fun DrawerRowCost(
    tabId: Long,
    locked: Boolean,
    costState: androidx.compose.runtime.State<CostSnapshot>,
    maxMahState: androidx.compose.runtime.State<Double>,
    locale: java.util.Locale,
    fg: Color,
) {
    val cost by remember(tabId, locked, costState, maxMahState, locale) {
        androidx.compose.runtime.derivedStateOf { if (locked) null else cardCost(tabId, costState.value, maxMahState.value, locale) }
    }
    if (cost != null) CostLine(cost!!, fg, Modifier.fillMaxWidth().padding(top = 2.dp))
}
