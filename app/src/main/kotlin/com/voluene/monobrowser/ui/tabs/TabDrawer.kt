package com.voluene.monobrowser.ui.tabs

import android.view.View
import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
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
import com.voluene.monobrowser.R
import com.voluene.monobrowser.browser.Tab
import com.voluene.monobrowser.data.TopSites
import com.voluene.monobrowser.data.WorkspaceOps
import androidx.compose.ui.zIndex
import com.voluene.monobrowser.ui.browser.MenuIcons
import com.voluene.monobrowser.ui.browser.TabsPull
import com.voluene.monobrowser.ui.browser.SidebarMath
import com.voluene.monobrowser.ui.common.BackGesture
import com.voluene.monobrowser.ui.common.MonoButton
import com.voluene.monobrowser.ui.common.PointerAnchor
import com.voluene.monobrowser.ui.common.SiteMonogram
import com.voluene.monobrowser.ui.common.handCursor
import com.voluene.monobrowser.ui.start.StartIcons
import com.voluene.monobrowser.ui.start.rememberFavicon
import com.voluene.monobrowser.ui.theme.LocalUiTokens
import com.voluene.monobrowser.ui.theme.MonoShape
import com.voluene.monobrowser.ui.theme.clearUiBlur
import com.voluene.monobrowser.ui.theme.setUiBlur
import com.voluene.monobrowser.util.UrlUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * State of the tab sidebar: how far it is in ([progress] 0 = gone, 1 = fully in). The address bar's swipe drives it 1:1
 * ([dragTarget]); a release, a tap outside, the back gesture or a swipe to the left settle it with a spring. Reading
 * [progress] in the draw / layer phase keeps a drag from recomposing anything.
 */
@Stable
class SidebarState(private val scope: CoroutineScope) {
    var progress by mutableFloatStateOf(0f)
        private set

    /** The sidebar has been opened and not yet closed (also while it springs open): back closes it. */
    var open by mutableStateOf(false)
        private set

    private var job: Job? = null

    /** Anything of the sidebar is on screen. */
    val visible: Boolean get() = progress > 0f

    /** A settle animation is running (the bar's own gestures wait for it). */
    val settling: Boolean get() = job?.isActive == true

    private fun settle(target: Float, velocity: Float) {
        job?.cancel()
        job = scope.launch {
            try {
                animate(progress, target, velocity, spring(dampingRatio = 0.85f, stiffness = 420f)) { value, _ -> progress = value }
            } finally {
                progress = target
            }
        }
    }

    /** The bar's drag: the sidebar follows the finger. */
    fun drag(p: Float) {
        job?.cancel()
        job = null
        progress = p.coerceIn(0f, 1f)
    }

    /** Release of a drag (from the bar when opening, from the sidebar / page when closing); [velocity] is in progress per second. */
    fun release(open: Boolean, velocity: Float) {
        this.open = open
        settle(if (open) 1f else 0f, velocity)
    }

    fun openNow() = release(true, 0f)
    fun close() = release(false, 0f)

    /** The back gesture's progress: the sidebar pulls back a little (it is only committed with [close] when the gesture completes). */
    fun back(p: Float) {
        job?.cancel()
        job = null
        progress = 1f - 0.3f * BackGesture.ease(p)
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
class DrawerModel(
    val tabs: List<Tab>,
    val activeId: Long,
    val lockedIds: Set<Long>,
    val audible: Set<Long>,
    val workspaces: WorkspaceUiState,
    val icons: StartIcons,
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
)

/**
 * The layer of the sidebar over the page: the scrim (it closes the sidebar by a tap or a swipe to the left), the panel
 * sliding in from the left edge with [SidebarState.progress], and the back gesture. Nothing is composed while the
 * sidebar is gone. [undoTitle] / [undoKey] show the "closed - undo" strip for the tab the screen just closed.
 */
@Composable
fun SidebarLayer(
    state: SidebarState,
    widthDp: Float,
    model: DrawerModel?,
    calls: DrawerCalls,
    undoTitle: String?,
    modifier: Modifier = Modifier,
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
            state.openNow()
            throw e
        }
    }
    if (!state.visible || model == null) return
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
        val panelShape: Shape = if (tokens.isMaterial) RoundedCornerShape(topEnd = 28.dp, bottomEnd = 28.dp) else androidx.compose.ui.graphics.RectangleShape
        Box(
            Modifier.fillMaxHeight().width(widthDp.dp)
                .graphicsLayer { translationX = -(1f - state.progress) * size.width }
                .then(if (tokens.isMaterial) Modifier.shadow(tokens.elevation, panelShape, clip = false) else Modifier)
                .clip(panelShape)
                .background(tokens.surface(scheme))
                .then(if (tokens.dividers) Modifier.drawBehind {
                    drawLine(scheme.onBackground, Offset(size.width - 0.5f, 0f), Offset(size.width - 0.5f, size.height), strokeWidth = 1.dp.toPx())
                } else Modifier),
        ) {
            DrawerContent(model, calls, undoTitle, closeDrag)
        }
    }
}

/** A blur of the page behind the sidebar (Android 12+, MATERIAL): follows [SidebarState.progress] in steps, off when it is gone. */
@Composable
fun SidebarBlurEffect(state: SidebarState, targets: () -> List<View>) {
    val tokens = LocalUiTokens.current
    val density = LocalDensity.current
    val current by rememberUpdatedState(targets)
    if (!tokens.blur) return
    val maxPx = with(density) { tokens.blurRadius.toPx() }
    androidx.compose.runtime.DisposableEffect(state, maxPx) {
        onDispose { current().forEach { it.clearUiBlur() } }
    }
    LaunchedEffect(state, maxPx) {
        var applied = -1f
        snapshotFlow { (state.progress * maxPx / BLUR_STEP_PX).toInt() * BLUR_STEP_PX }.collect { radius ->
            if (radius == applied) return@collect
            applied = radius
            current().forEach { view -> if (radius <= 0f) view.clearUiBlur() else view.setUiBlur(radius) }
        }
    }
}

/** The blur radius changes in steps of this many px (a render effect is rebuilt for each). */
private const val BLUR_STEP_PX = 3f

private val GreyScale = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })

/** The sidebar: workspaces on top, the tabs of the current one below, "new tab" at the bottom. */
@Composable
private fun DrawerContent(model: DrawerModel, calls: DrawerCalls, undoTitle: String?, closeDrag: Modifier) {
    val scheme = MaterialTheme.colorScheme
    val tokens = LocalUiTokens.current
    var workspaceOptions by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<String?>(null) }
    fun byId(id: String?) = model.workspaces.workspaces.firstOrNull { it.id == id }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (model.tabs.indexOfFirst { it.id == model.activeId } - 2).coerceAtLeast(0))
    val drag = remember { TabDragState() }
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val moveTab by rememberUpdatedState(calls.onMoveTab)
    val untitled = stringResource(R.string.tab_untitled)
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
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        // Workspaces: the switcher's chips (tap = switch, long press = options, "+" = create).
        Box(closeDrag) {
            WorkspaceBar(
                state = model.workspaces, onSwitch = calls.onSwitchWorkspace, onOptions = { workspaceOptions = it }, onCreate = { creating = true },
            )
        }
        if (tokens.dividers) Box(Modifier.fillMaxWidth().height(1.dp).background(scheme.outline))
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                state = list, modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(model.tabs, key = { it.id }, contentType = { "tab" }) { tab ->
                    DrawerRow(tab, model, calls, list, drag, ::reorderTo, untitled)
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
            MonoButton(stringResource(R.string.tab_new), calls.onNewTab, Modifier.weight(1f), inverted = true)
            MonoButton(stringResource(R.string.tab_new_private), calls.onNewPrivateTab, Modifier.weight(1f))
        }
    }
    // Workspace dialogs: the same ones as the tab switcher's.
    val optionsId = workspaceOptions
    val optionsWorkspace = byId(optionsId)
    if (optionsId != null && optionsWorkspace != null) {
        val index = model.workspaces.workspaces.indexOfFirst { it.id == optionsId }
        WorkspaceOptionsDialog(
            workspace = optionsWorkspace, name = model.workspaces.names[optionsId].orEmpty(),
            canMoveLeft = index > 0, canMoveRight = index < model.workspaces.workspaces.lastIndex,
            onEdit = { editing = optionsId }, onMove = { delta -> calls.onMoveWorkspace(optionsId, delta) },
            onDelete = { deleting = optionsId }, onDismiss = { workspaceOptions = null },
        )
    }
    if (creating) {
        WorkspaceEditorDialog(
            title = stringResource(R.string.workspace_new), initial = null, initialName = "", confirmLabel = stringResource(R.string.workspace_create),
            onConfirm = calls.onCreateWorkspace, onDismiss = { creating = false },
        )
    }
    editing?.let { id ->
        val workspace = byId(id)
        if (workspace == null) editing = null else {
            WorkspaceEditorDialog(
                title = stringResource(R.string.workspace_edit), initial = workspace, initialName = model.workspaces.names[id].orEmpty(),
                confirmLabel = stringResource(R.string.dialog_ok), onConfirm = { name, icon -> calls.onEditWorkspace(id, name, icon) },
                onDismiss = { editing = null },
            )
        }
    }
    deleting?.let { id ->
        if (byId(id) == null) deleting = null else {
            WorkspaceDeleteDialog(
                name = model.workspaces.names[id].orEmpty(), tabCount = model.workspaces.counts[id] ?: 0,
                mainName = model.workspaces.names[WorkspaceOps.MAIN_ID].orEmpty(),
                onDelete = { close -> calls.onDeleteWorkspace(id, close) }, onDismiss = { deleting = null },
            )
        }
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
    reorderTo: (Offset, Long) -> Unit,
    untitled: String,
) {
    val scheme = MaterialTheme.colorScheme
    val tokens = LocalUiTokens.current
    val active = tab.id == model.activeId
    val locked = tab.id in model.lockedIds
    val currentTab by rememberUpdatedState(tab)
    val dragged = drag.id == tab.id && drag.moved
    val host = UrlUtils.shortUrlLabel(tab.url).substringBefore('/')
    val label = TabStripLogic.label(tab.title, host, untitled)
    val fillActive = if (tokens.isMaterial) scheme.onBackground.copy(alpha = 0.12f) else scheme.onBackground
    val fg = if (active && !tokens.isMaterial) scheme.background else scheme.onBackground
    val shape = MonoShape.medium
    val bounds = remember { arrayOfNulls<androidx.compose.ui.geometry.Rect>(1) }
    fun anchor(): PointerAnchor = bounds[0]?.let { PointerAnchor.Below(it.left.toInt(), it.top.toInt(), it.bottom.toInt()) } ?: PointerAnchor.Point(0, 0)
    val slotOf = remember(list) {
        { id: Long -> list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == id }?.let { Offset(0f, it.offset.toFloat()) } }
    }
    val closeLabel = stringResource(R.string.tab_close)
    Box(
        (if (dragged) Modifier.zIndex(1f) else Modifier)
            .graphicsLayer { translationY = drag.translation(slotOf(tab.id), tab.id).y },
    ) {
        SwipeToClose(onClose = { calls.onClose(currentTab) }, label = closeLabel, confirmFirst = tab.pinned) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(shape)
                    .background(if (active) fillActive else if (tab.isPrivate) scheme.onBackground.copy(alpha = 0.08f) else Color.Transparent)
                    .then(if (!active && !tokens.isMaterial) Modifier.border(1.dp, scheme.outline, shape) else Modifier)
                    .onGloballyPositioned { bounds[0] = it.boundsInWindow() }
                    .tabReorderGesture(
                        tabId = tab.id, slotOf = slotOf, state = drag, canReorder = { true },
                        onLongPress = {}, onMenu = { calls.onTabMenu(currentTab, anchor()) },
                        onPointer = { p -> reorderTo(p, tab.id) }, onDragEnd = {},
                    )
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
                }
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
