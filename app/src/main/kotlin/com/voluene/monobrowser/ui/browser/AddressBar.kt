package com.voluene.monobrowser.ui.browser

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.mandatorySystemGestures
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.layout.union
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.rememberTextMeasurer
import com.voluene.monobrowser.ui.common.handCursor
import com.voluene.monobrowser.ui.common.rememberScreenAwareShape
import com.voluene.monobrowser.ui.common.ScreenAwareShape
import com.voluene.monobrowser.ui.common.CornerInsets
import com.voluene.monobrowser.ui.common.cornerInsetsPadding
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.unit.Dp
import com.voluene.monobrowser.ui.common.cornerSafeHorizontalPadding
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import com.voluene.monobrowser.ui.common.mouseButtons
import com.voluene.monobrowser.ui.common.isExtraMouseButtonPress
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import com.voluene.monobrowser.settings.BarItem
import com.voluene.monobrowser.settings.BarLayout
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.defaultMinSize
import com.voluene.monobrowser.ui.common.cutoutPadding
import com.voluene.monobrowser.ui.common.maxWidth
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import com.voluene.monobrowser.ui.common.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voluene.monobrowser.R
import com.voluene.monobrowser.browser.Tab
import com.voluene.monobrowser.data.HistoryEntry
import com.voluene.monobrowser.util.UrlUtils
import com.voluene.monobrowser.util.AddressDisplay
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Warning
import kotlin.math.roundToInt
import androidx.compose.ui.zIndex
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Shape
import com.voluene.monobrowser.settings.BarGesture
import com.voluene.monobrowser.settings.GestureAction
import com.voluene.monobrowser.settings.GestureBindings
import com.voluene.monobrowser.settings.GesturePreset
import kotlinx.coroutines.launch

/**
 * Slides the bar out of view when [visible] is false and back in when it is true ([fromTop]: up for a top toolbar,
 * else down). The slide is a graphics-layer translation over the page; the page's size changes only once per
 * transition (when hiding starts, when showing ends) instead of every frame: resizing the WebView each frame meant a
 * full Chromium re-layout per frame (11-26 of them per hide), exactly while the user scrolls. An [overlay] bar (the
 * floating one) floats over the page and takes no room at all: the page never changes size.
 */
@Composable
fun CollapsingBar(visible: Boolean, modifier: Modifier = Modifier, fromTop: Boolean = false, overlay: Boolean = false, content: @Composable () -> Unit) {
    val shown = remember { androidx.compose.animation.core.Animatable(if (visible) 1f else 0f) }
    androidx.compose.runtime.LaunchedEffect(visible) {
        shown.animateTo(if (visible) 1f else 0f, androidx.compose.animation.core.tween(BAR_SLIDE_MS))
    }
    // Layout only sees whether the bar has fully arrived (flips once per transition); the slide is read while drawing.
    val settled by remember { androidx.compose.runtime.derivedStateOf { shown.value >= 1f } }
    Box(
        // Above the page (it slides over it); the screen keeps the top status strip above this.
        modifier.zIndex(1f).layout { measurable, constraints ->
            val placeable = measurable.measure(constraints)
            // [overlay] (the floating bar): the bar never takes room from the page, so the page is not resized when it hides.
            val height = if (visible && settled && !overlay) placeable.height else 0
            layout(placeable.width, height) {
                // A zero-height slot: the bottom bar is drawn upwards from it, the top bar downwards, over the page.
                placeable.placeWithLayer(0, if (fromTop) 0 else height - placeable.height) {
                    translationY = (1f - shown.value) * placeable.height * (if (fromTop) -1f else 1f)
                }
            }
        },
    ) { content() }
}

/** The tab is blank (nothing loaded, no history): the browser shows the start page instead of a page. */
internal fun Tab.showsStartPage(): Boolean =
    !canGoBack && !isLoading && !showsLocalDocument && (url.isBlank() || UrlUtils.isAboutBlankUrl(url))

/** Slide of the address bar when it hides or comes back (time based: the same at 60 and 144 Hz). */
private const val BAR_SLIDE_MS = 180

/**
 * The address bar: a row of the elements chosen in the settings ([items], see `BarLayout`; by default back, forward,
 * the address, reload/stop, menu and the tab counter) with a thin load-progress line on the edge facing the page. It
 * sits at the bottom (thumb reach) or the top ([toolbarTop]). Private tabs get an inverted bar. Dragging it follows
 * the finger: sideways it slides to the neighbouring tab (whose bar slides in; past the last tab a "new tab" bar),
 * away from the screen edge it pulls up the tab list ([onTabsDrag] / [onTabsRelease]).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AddressBar(
    tab: Tab,
    tabCount: Int,
    toolbarTop: Boolean,
    onOpenPalette: () -> Unit,
    onAddressLongPress: () -> Unit,
    onSiteInfo: () -> Unit,
    /** Long press on back (false) / forward (true): the tab's history in that direction. */
    onHistory: (forward: Boolean) -> Unit,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onReloadOrStop: () -> Unit,
    onMenu: () -> Unit,
    onTabs: () -> Unit,
    onNewTab: () -> Unit,
    onSwipeTab: (Int) -> Unit,
    /** The tab sidebar, for screen readers (an action of the address field): the swipe to it has no button of its own. */
    onShowTabs: (() -> Unit)? = null,
    /** Drives the sideways swipe; owned by the screen too, because the page slides with the bar (see [BarSwipeState]). */
    swipe: BarSwipeState = rememberBarSwipeState(tab.id),
    /**
     * The gesture's axis was horizontal (after the touch slop): a swipe may follow. The screen refreshes the current
     * page's thumbnail now, while the page is still in place (it slides away with the swipe, and becomes the
     * neighbour's preview if the user swipes back). Once per gesture, not on every touch.
     */
    onBarTouch: () -> Unit = {},
    /** Swiping past the last tab: open a new tab. */
    onSwipeNewTab: () -> Unit = onNewTab,
    /** Vertical drag towards the page that pulls the tab grid in: [onTabsDrag] gets the progress (0..1), [onTabsRelease] the decision. */
    tabsPull: TabsPull? = null,
    /** Neighbours of [tab] (null = none): their bars slide in while the bar is dragged. [previousTab] is the one a swipe to the right brings. */
    previousTab: Tab? = null,
    nextTab: Tab? = null,
    /** Elements of the row in order. */
    items: List<BarItem> = BarLayout.DEFAULT,
    bookmarked: Boolean = false,
    onBookmarks: () -> Unit = {},
    onToggleBookmark: () -> Unit = {},
    onShare: () -> Unit = {},
    /** Show the whole URL instead of the site's host. */
    fullAddress: Boolean = false,
    /** Live load percentage (0..100) of a tab, read while drawing. */
    loadProgress: (Tab) -> Int = { it.progress },
    /** Whether a tab's page is bookmarked (the neighbour's bar shows its star as the real bar will). */
    neighbourBookmarked: (Tab) -> Boolean = { false },
    /** Shown when the page is an article: opens reader view. */
    onReader: (() -> Unit)? = null,
    /** Requests blocked on a tab's page; read only by the small counter badge (it changes many times per load). */
    blockedCount: (Tab) -> Int = { it.blockedCount },
    /** What each swipe does (see `GestureBindings.resolve`); the default is the classic set. */
    bindings: Map<BarGesture, GestureAction> = GestureBindings.preset(GesturePreset.CLASSIC),
    /** Right swipe = tab sidebar: its progress while dragged (0..1) and decision; [sidebarWidth] px is its full travel. */
    sidebarDrag: TabsPull? = null,
    sidebarWidth: Float = 0f,
    /** Swipe towards the page = new tab: the start page's progress while dragged and the decision. */
    newTabDrag: TabsPull? = null,
    /** An action that runs when the finger is lifted (no interactive preview): the swipe it came from and the action. */
    onGesture: (BarGesture, GestureAction) -> Unit = { _, _ -> },
    /** The page can slide away with the bar (false in a split view: the sliding swipes become plain actions). */
    slide: Boolean = true,
    /** The bar floats over the page as a pill (see [FloatingBar]) instead of sitting docked at the screen edge. */
    floating: Boolean = false,
    /** Navigation gestures are on: the bar's area is excluded from the system back gesture, so a swipe from the edge is ours. */
    excludeSystemGestures: Boolean = false,
    /** Receives the bar's shapes and insets, so a picture of the bar elsewhere (the new-tab sheet) is identical. */
    chromeOut: androidx.compose.runtime.MutableState<BarChrome?>? = null,
    /**
     * Goes on the area that takes the bar's touches (a drop target): the whole docked bar, or only the pill and the
     * buttons beside it when floating - the page beside a floating pill stays the page's.
     */
    areaModifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val gapPx = with(density) { SWIPE_GAP.toPx() }
    val flingVelocity = with(density) { 600.dp.toPx() }
    val minFlingDistance = with(density) { 24.dp.toPx() }
    // Decision distances are absolute (capped in dp), so a 1920 dp wide DeX bar does not need a drag across the screen.
    val commitMin = with(density) { BarSwipe.COMMIT_MIN_DP.dp.toPx() }
    // Only on wide windows (DeX, tablets): a phone, in landscape too, keeps a third of the bar.
    val wide = com.voluene.monobrowser.ui.common.rememberWindowClass().widthDp >= BarSwipe.CAP_FROM_WIDTH_DP
    val commitMax = if (wide) with(density) { BarSwipe.COMMIT_MAX_DP.dp.toPx() } else Float.MAX_VALUE
    val openMax = with(density) { TabsPullMath.OPEN_MAX_DP.dp.toPx() }
    val newTabMax = with(density) { NewTabPull.COMMIT_MAX_DP.dp.toPx() }
    val instantLimit = with(density) { INSTANT_PULL_DP.dp.toPx() }
    val instantMinVertical = with(density) { INSTANT_VERTICAL_DP.dp.toPx() }
    val actions = rememberUpdatedState(SwipeActions(onSwipeTab, onSwipeNewTab, tab.id, previousTab, nextTab))
    val neighbours = rememberUpdatedState((previousTab != null) to (nextTab != null))
    val pull = rememberUpdatedState(tabsPull)
    val sidebar = rememberUpdatedState(sidebarDrag)
    val newTabPull = rememberUpdatedState(newTabDrag)
    val gestureCall = rememberUpdatedState(onGesture)
    val barTouched = rememberUpdatedState(onBarTouch)
    val currentTabId = rememberUpdatedState(tab.id)
    val bound = rememberUpdatedState(bindings)
    val pullDistance = TabsPullMath.distance(with(density) { androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp.toPx() })
    val haptics = LocalHapticFeedback.current
    // Past the last tab a new one opens only with the classic neighbour swipe (a swipe to "the tab used before" has no new tab behind it).
    val newTabAtEnd = BarGestureLogic.sideTarget(bindings.getValue(BarGesture.SWIPE_LEFT), BarGesture.SWIPE_LEFT) == BarGestureLogic.SideTarget.NEIGHBOUR
    val newTabAtEndNow = rememberUpdatedState(newTabAtEnd)
    // A swipe that runs only when the finger is lifted: the bar is nudged a little along the finger and springs back.
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val nudgeBack = remember { arrayOfNulls<kotlinx.coroutines.Job>(1) }
    var nudge by remember { androidx.compose.runtime.mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    // Shapes and corner insets are measured by the real bar and shared with the neighbour's copy, which sits where
    // the real bar will: nothing jumps when the swiped-to bar takes over. While the bar moves (a drag, the settle
    // animation after a release) the measurement is frozen: boundsInWindow rides with the translated bar, so a
    // measurement taken mid-gesture would change the radii and insets every frame and the content would "swim".
    // Derived: layout-time readers see a flag that flips twice per gesture, not every drag step.
    val moving = remember(swipe) {
        androidx.compose.runtime.derivedStateOf {
            swipe.busy || swipe.dragging || swipe.shownOffset(currentTabId.value) != 0f || nudge != androidx.compose.ui.geometry.Offset.Zero
        }
    }
    val chrome = rememberBarChrome(frozen = { moving.value })
    if (chromeOut != null) androidx.compose.runtime.SideEffect { chromeOut.value = chrome }
    val calls = remember(
        onOpenPalette, onAddressLongPress, onSiteInfo, onHistory, onBack, onForward, onReloadOrStop, onMenu, onTabs, onNewTab,
        onBookmarks, onToggleBookmark, onShare, onReader, blockedCount, onShowTabs,
    ) {
        BarCalls(
            onOpenPalette, onAddressLongPress, onSiteInfo, onHistory, onBack, onForward, onReloadOrStop, onMenu, onTabs, onNewTab,
            onBookmarks, onToggleBookmark, onShare, onReader, blockedCount, onShowTabs,
        )
    }
    val insets = barInsets(toolbarTop, floating)
    // The bar's touch area: the whole docked bar, only the pill (and its side buttons) of a floating one.
    val gestures = areaModifier
            .pointerInput(toolbarTop, gapPx, flingVelocity, minFlingDistance, commitMin, commitMax, openMax, pullDistance, swipe, slide, sidebarWidth, newTabMax) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (isExtraMouseButtonPress(down)) return@awaitEachGesture // a right / middle click (mouseButtons)
                    // A committed swipe is still settling, or an overlay is still sliding in from a pull: this
                    // gesture must not start while either animation moves the page (see BarSwipeState.busy).
                    if (swipe.busy || pull.value?.busy() == true || sidebar.value?.busy() == true || newTabPull.value?.busy() == true) return@awaitEachGesture
                    val slop = awaitTouchSlopOrCancellation(down.id) { change, _ -> change.consume() } ?: return@awaitEachGesture
                    val dx0 = slop.position.x - down.position.x
                    val dy0 = slop.position.y - down.position.y
                    val tracker = VelocityTracker()
                    tracker.addPosition(down.uptimeMillis, down.position)
                    tracker.addPointerInputChange(slop)
                    val upSign = if (toolbarTop) 1f else -1f
                    nudgeBack[0]?.cancel() // a spring back of the last gesture must not pull against this one
                    nudge = androidx.compose.ui.geometry.Offset.Zero
                    val gesture = BarGestureLogic.resolve(dx0, dy0, toolbarTop)
                    if (gesture == null) {
                        // Away from the page: no gesture, but the touch is ours (the page below must not see it).
                        drag(slop.id) { it.consume() }
                        return@awaitEachGesture
                    }
                    val action = bound.value.getValue(gesture)
                    when (BarGestureLogic.mode(gesture, action, slide)) {
                        BarGestureLogic.Mode.NONE -> {
                            drag(slop.id) { it.consume() }
                            return@awaitEachGesture
                        }
                        // Towards the page (up for a bottom bar, down for a top one) pulls the tab list in.
                        BarGestureLogic.Mode.TAB_GRID -> {
                            interactiveDrag(
                                slop, tracker, vertical = true, sign = upSign, target = pull.value,
                                progressOf = { TabsPullMath.progress(it, pullDistance) },
                                shouldOpen = { travel, velocity -> TabsPullMath.shouldOpen(travel, velocity, pullDistance, flingVelocity, minFlingDistance, openMax) },
                                onOpen = { haptics.performHapticFeedback(HapticFeedbackType.SegmentTick) },
                            )
                            return@awaitEachGesture
                        }
                        // The start page of a new tab rises with the finger.
                        BarGestureLogic.Mode.NEW_TAB -> {
                            barTouched.value() // the page as it is now, before the sheet covers it
                            interactiveDrag(
                                slop, tracker, vertical = true, sign = upSign, target = newTabPull.value,
                                progressOf = { NewTabPull.progress(it, pullDistance) },
                                shouldOpen = { travel, velocity -> NewTabPull.shouldCommit(travel, velocity, pullDistance, flingVelocity, minFlingDistance, newTabMax) },
                                onOpen = { haptics.performHapticFeedback(HapticFeedbackType.SegmentTick) },
                            )
                            return@awaitEachGesture
                        }
                        // The tab sidebar follows the finger in from the left edge.
                        BarGestureLogic.Mode.SIDEBAR -> {
                            barTouched.value()
                            interactiveDrag(
                                slop, tracker, vertical = false, sign = 1f, target = sidebar.value,
                                progressOf = { SidebarMath.progress(it, sidebarWidth) },
                                shouldOpen = { travel, velocity -> SidebarMath.shouldOpen(SidebarMath.progress(travel, sidebarWidth), velocity, flingVelocity) },
                                onOpen = { haptics.performHapticFeedback(HapticFeedbackType.SegmentTick) },
                            )
                            return@awaitEachGesture
                        }
                        // Nudged along the finger; the action runs on release when the finger went far enough or flicked.
                        BarGestureLogic.Mode.INSTANT -> {
                            val vertical = gesture == BarGesture.SWIPE_UP
                            val sign = when (gesture) { BarGesture.SWIPE_RIGHT -> 1f; BarGesture.SWIPE_LEFT -> -1f; BarGesture.SWIPE_UP -> upSign }
                            val distance = if (vertical) instantMinVertical.coerceAtLeast(commitMin)
                                else BarGestureLogic.instantDistance(swipe.width, commitMin, commitMax)
                            var travel = 0f
                            var armed = false
                            try {
                                val finished = drag(slop.id) { change ->
                                    change.consume()
                                    tracker.addPointerInputChange(change)
                                    travel = (if (vertical) change.position.y - slop.position.y else change.position.x - slop.position.x) * sign
                                    val shift = BarGestureLogic.instantOffset(travel, instantLimit) * sign
                                    nudge = if (vertical) androidx.compose.ui.geometry.Offset(0f, shift) else androidx.compose.ui.geometry.Offset(shift, 0f)
                                    val nowArmed = travel >= distance
                                    if (nowArmed && !armed) haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                                    armed = nowArmed
                                }
                                val velocity = if (finished) tracker.calculateVelocity().let { (if (vertical) it.y else it.x) * sign } else 0f
                                val runs = finished && BarGestureLogic.instantRuns(travel, velocity, distance, flingVelocity, minFlingDistance)
                                if (runs) {
                                    haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                    gestureCall.value(gesture, action)
                                }
                            } finally {
                                // Whatever ended the gesture (also a restarted handler), the bar goes back.
                                val from = nudge
                                if (from != androidx.compose.ui.geometry.Offset.Zero) {
                                    nudgeBack[0] = scope.launch { animate(1f, 0f, 0f, spring(dampingRatio = 0.8f, stiffness = 500f)) { f, _ -> nudge = from * f } }
                                }
                            }
                            return@awaitEachGesture
                        }
                        BarGestureLogic.Mode.SLIDE_TABS -> Unit
                    }
                    // The axis is decided (a sideways swipe to a tab): copy the page once, while it still sits in place -
                    // it slides away with the swipe and becomes the neighbour's preview if the user swipes back.
                    barTouched.value()
                    swipe.beginDrag()
                    var released = false
                    try {
                        val finished = drag(slop.id) { change ->
                            change.consume()
                            tracker.addPointerInputChange(change)
                            swipe.drag(change.position.x - slop.position.x, gapPx, neighbours.value.first, neighbours.value.second || newTabAtEndNow.value)
                        }
                        val velocity = if (finished) tracker.calculateVelocity().x else 0f
                        val outcome = if (finished) {
                            BarSwipe.decide(
                                swipe.total, velocity, swipe.width, neighbours.value.first, neighbours.value.second, flingVelocity, minFlingDistance,
                                commitMin, commitMax, newTabAtEnd = newTabAtEndNow.value,
                            )
                        } else BarSwipe.Outcome.NONE
                        if (outcome != BarSwipe.Outcome.NONE) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        released = true
                        swipe.release(outcome, velocity, gapPx, actions.value)
                    } finally {
                        // The handler was restarted mid-swipe (rotation, split screen): slide everything back
                        // instead of leaving the bar and page parked off-centre with the corner measuring frozen.
                        if (!released) swipe.release(BarSwipe.Outcome.NONE, 0f, gapPx, actions.value)
                    }
                }
            }
    // Only the bar's own row is kept from the system back gesture (not the keyboard or navigation area under it). It
    // goes after the handler in the chain: switching it on and off must not restart a running gesture.
    val exclusion = if (excludeSystemGestures) Modifier.systemGestureExclusion() else Modifier
    // The whole bar follows the finger; the neighbour's bar waits beside it (one gap away) and slides in.
    Box(
        Modifier.fillMaxWidth().then(if (floating) Modifier else Modifier.clipToBounds())
            .onSizeChanged { swipe.width = it.width.toFloat() }
            .then(if (floating) Modifier else gestures),
    ) {
        BarBody(
            tab = tab, tabCount = tabCount, items = items, toolbarTop = toolbarTop,
            bg = if (tab.isPrivate) scheme.onBackground else scheme.background,
            fg = if (tab.isPrivate) scheme.background else scheme.onBackground,
            fullAddress = fullAddress, bookmarked = bookmarked, interactive = true, chrome = chrome, calls = calls,
            progress = { loadProgress(tab) }, newTabHint = false, insets = insets, floating = floating,
            modifier = Modifier.fillMaxWidth(),
            motion = Modifier.graphicsLayer {
                translationX = swipe.shownOffset(tab.id) + nudge.x
                translationY = nudge.y
            },
            touchArea = if (floating) gestures.then(exclusion) else exclusion,
        )
        val side = swipe.shownSide(tab.id)
        // Dragged right before the first tab there is only the rubber band: nothing slides in.
        val incoming = BarSwipe.incoming(side, previousTab != null, nextTab != null, newTabAtEnd)
        if (incoming != BarSwipe.Incoming.NONE) {
            // The bar the swiped-to tab will have: the same row of elements, in that tab's colours, with its state.
            // Past the last tab: the bar of the empty tab a new one would be (a normal tab, labelled "+ New tab").
            val shown = if (incoming == BarSwipe.Incoming.CARD) (if (side < 0) nextTab else previousTab) else null
            val blank = remember { Tab(id = NEW_TAB_PREVIEW_ID) }
            val neighbour = shown ?: blank
            BarBody(
                tab = neighbour, tabCount = if (shown == null) tabCount + 1 else tabCount, items = items, toolbarTop = toolbarTop,
                bg = if (neighbour.isPrivate) scheme.onBackground else scheme.background,
                fg = if (neighbour.isPrivate) scheme.background else scheme.onBackground,
                fullAddress = fullAddress, bookmarked = shown != null && neighbourBookmarked(shown), interactive = false,
                chrome = chrome, calls = BarCalls(onReader = {}, blockedCount = blockedCount),
                progress = { loadProgress(neighbour) }, newTabHint = shown == null, insets = insets, floating = floating,
                // A picture of a bar, not a control: invisible to screen readers.
                modifier = Modifier.matchParentSize().clearAndSetSemantics {},
                motion = Modifier.graphicsLayer { translationX = BarSwipe.neighbourX(swipe.shownOffset(tab.id), swipe.width, gapPx) },
            )
        }
    }
}

/** How far (dp) an [BarGestureLogic.Mode.INSTANT] swipe pulls the bar at most. */
private const val INSTANT_PULL_DP = 36

/** How far (dp) a vertical [BarGestureLogic.Mode.INSTANT] swipe has to go. */
private const val INSTANT_VERTICAL_DP = 72

/**
 * Follows the finger of a vertical or sideways pull ([sign] +1 = positive travel on the axis counts) and reports it to
 * [target] (progress 0..1, then the decision). Always ends with a release - also when the handler is restarted
 * mid-gesture (rotation, split screen), or the pull would stay "active" and block the bar's gestures for good.
 */
private suspend fun androidx.compose.ui.input.pointer.AwaitPointerEventScope.interactiveDrag(
    slop: androidx.compose.ui.input.pointer.PointerInputChange,
    tracker: VelocityTracker,
    vertical: Boolean,
    sign: Float,
    target: TabsPull?,
    progressOf: (Float) -> Float,
    shouldOpen: (travel: Float, velocity: Float) -> Boolean,
    onOpen: () -> Unit,
) {
    var travel = 0f
    var released = false
    try {
        val finished = drag(slop.id) { change ->
            change.consume()
            tracker.addPointerInputChange(change)
            travel = (if (vertical) change.position.y - slop.position.y else change.position.x - slop.position.x) * sign
            target?.onDrag(progressOf(travel))
        }
        val velocity = if (finished) tracker.calculateVelocity().let { (if (vertical) it.y else it.x) * sign } else 0f
        val open = finished && shouldOpen(travel, velocity)
        if (open) onOpen()
        released = true
        target?.onRelease(open, velocity)
    } finally {
        if (!released) target?.onRelease(false, 0f)
    }
}

/**
 * What a bottom floating pill stands above: the navigation bar, the keyboard and the system gesture strips at the
 * bottom. The strips are taller than the navigation bar with gesture navigation, and a swipe up that starts in them is
 * the system's "home" (the mandatory area cannot be excluded), so the pill's whole touch area stays clear of them.
 */
@Composable
internal fun pillBottomInsets(): WindowInsets =
    WindowInsets.navigationBars.union(WindowInsets.mandatorySystemGestures).union(WindowInsets.systemGestures)
        .union(WindowInsets.ime).only(WindowInsetsSides.Bottom)

/** Non-IME bottom inset of the floating pill (gesture area / navigation bar), read in layout without IME recompositions. */
@Composable
internal fun pillBottomStaticInsets(): WindowInsets {
    val nav = WindowInsets.navigationBars
    val mandatory = WindowInsets.mandatorySystemGestures
    val gestures = WindowInsets.systemGestures
    return remember(nav, mandatory, gestures) {
        nav.union(mandatory).union(gestures).only(WindowInsetsSides.Bottom)
    }
}

/**
 * Insets of the bar's row. Top: the status-bar strip is drawn by the screen (it must stay when the bar collapses); a
 * navigation bar at the side (landscape, 3-button) still keeps the row clear. Bottom: navigation bar on any side +
 * keyboard, and for a [floating] pill the gesture strips too (see [pillBottomInsets]).
 */
@Composable
internal fun barInsets(toolbarTop: Boolean, floating: Boolean): Modifier = when {
    toolbarTop -> Modifier.windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal))
    floating -> Modifier.windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime).only(WindowInsetsSides.Horizontal))
        .windowInsetsPadding(pillBottomInsets())
    else -> Modifier.navigationBarsPadding().imePadding()
}

/** A picture of the bar of [tab] (not interactive): the bar a new tab will have, drawn on the new-tab sheet. */
@Composable
internal fun BarPicture(
    tab: Tab,
    tabCount: Int,
    items: List<BarItem>,
    toolbarTop: Boolean,
    floating: Boolean,
    fullAddress: Boolean,
    chrome: BarChrome?,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val own = rememberBarChrome(frozen = { true })
    BarBody(
        tab = tab, tabCount = tabCount, items = items, toolbarTop = toolbarTop,
        bg = if (tab.isPrivate) scheme.onBackground else scheme.background,
        fg = if (tab.isPrivate) scheme.background else scheme.onBackground,
        fullAddress = fullAddress, bookmarked = false, interactive = false, chrome = chrome ?: own,
        calls = PREVIEW_BAR_CALLS, progress = { 0 }, newTabHint = tab.url.isBlank(), insets = barInsets(toolbarTop, floating),
        floating = floating, modifier = modifier.fillMaxWidth().clearAndSetSemantics {},
    )
}

private const val NEW_TAB_PREVIEW_ID = -1L

private val PREVIEW_BAR_CALLS = BarCalls(onReader = {})

/** What the elements of the bar do when tapped (the neighbour's copy has none and is not interactive). */
@androidx.compose.runtime.Immutable
internal data class BarCalls(
    val onOpenPalette: () -> Unit = {},
    val onAddressLongPress: () -> Unit = {},
    val onSiteInfo: () -> Unit = {},
    /** Long press on back (false) / forward (true): the tab's history in that direction. */
    val onHistory: (forward: Boolean) -> Unit = {},
    val onBack: () -> Unit = {},
    val onForward: () -> Unit = {},
    val onReloadOrStop: () -> Unit = {},
    val onMenu: () -> Unit = {},
    val onTabs: () -> Unit = {},
    val onNewTab: () -> Unit = {},
    val onBookmarks: () -> Unit = {},
    val onToggleBookmark: () -> Unit = {},
    val onShare: () -> Unit = {},
    val onReader: (() -> Unit)? = null,
    val blockedCount: (Tab) -> Int = { it.blockedCount },
    /** Screen readers' "Show tabs" on the address field (null = no tab sidebar swipe). */
    val onShowTabs: (() -> Unit)? = null,
)

/** Shapes and corner insets that depend on where the bar sits on the screen; measured by the real bar, shared with copies. */
@androidx.compose.runtime.Stable
internal class BarChrome(val field: ScreenAwareShape, val counter: ScreenAwareShape, val insets: CornerInsets, val frozen: () -> Boolean) {
    /** The tab count a picture of the bar shows while it slides in. */
    val pictured = com.voluene.monobrowser.ui.common.PicturedCount()
}

@Composable
internal fun rememberBarChrome(frozen: () -> Boolean): BarChrome {
    val field = rememberScreenAwareShape(frozen)
    val counter = rememberScreenAwareShape(frozen)
    return remember(field, counter) { BarChrome(field, counter, CornerInsets(), frozen) }
}

/**
 * The bar of one tab: the load-progress line on the page side and the row of [items]. Used for the real bar
 * ([interactive]) and for the picture of the neighbour's bar that slides in while swiping (not interactive: no taps,
 * no measuring; it takes the shapes and insets from [chrome], so it is identical to the bar that replaces it).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BarBody(
    tab: Tab,
    tabCount: Int,
    items: List<BarItem>,
    toolbarTop: Boolean,
    bg: Color,
    fg: Color,
    fullAddress: Boolean,
    bookmarked: Boolean,
    interactive: Boolean,
    chrome: BarChrome,
    calls: BarCalls,
    progress: () -> Int,
    newTabHint: Boolean,
    insets: Modifier,
    floating: Boolean,
    modifier: Modifier,
    /** Moves the bar with the finger (a graphics layer). */
    motion: Modifier = Modifier,
    /** Docked: what goes on the row without the insets. Floating: the touch area around the pill, which does not move. */
    touchArea: Modifier = Modifier,
) {
    val isWeb = UrlUtils.isHttpUrl(tab.url)
    val line: @Composable () -> Unit = {
        // Thin loading progress bar, drawn in the draw phase: progress steps repaint this line only.
        com.voluene.monobrowser.ui.common.LoadLine(tab.id, tab.isLoading, progress, fg)
    }
    // Wide windows (DeX, tablets, unfolded landscape): the row is a centred band of readable width, the bar's
    // background stays full width. The row keeps clear of a landscape display cutout.
    val window = com.voluene.monobrowser.ui.common.rememberWindowClass()
    val rowMax = window.barMaxWidthDp
    // Very large font on a narrow window: fewer buttons, so the address stays readable.
    val shownItems = remember(items, window.barMaxButtons) { BarLayout.limit(items, window.barMaxButtons) }
    // One element of the row; [first] / [last] are its place in the group it is drawn in (the address field pads its outer side).
    // [bare]: a round button beside the floating pill, which has its own outline.
    // [fit]: how the row fits: the field's width decides what is shown inside it, compact rows pad less (see [BarFit]).
    val renderItem: @Composable androidx.compose.foundation.layout.RowScope.(BarItem, Boolean, Boolean, Boolean, BarFit.Fit) -> Unit = { item, first, last, bare, fit ->
        val buttonWidth = BarFit.buttonDp(fit.compact).dp
        val edge = BarFit.fieldEdgeDp(fit.compact).dp
        when (item) {
            BarItem.BACK -> BarButton(Icons.AutoMirrored.Filled.ArrowBack, R.string.action_back, tab.canGoBack, fg, interactive, onLongClick = { calls.onHistory(false) }, width = buttonWidth, onClick = calls.onBack)
            BarItem.FORWARD -> BarButton(Icons.AutoMirrored.Filled.ArrowForward, R.string.action_forward, tab.canGoForward, fg, interactive, onLongClick = { calls.onHistory(true) }, width = buttonWidth, onClick = calls.onForward)
            BarItem.ADDRESS -> AddressField(
                tab, fg, fullAddress, interactive, chrome.field, newTabHint, calls, fit,
                Modifier.weight(1f).padding(start = if (first) edge else 0.dp, end = if (last) edge else 0.dp),
            )
            // A blank tab has nothing to reload: the button stays, greyed out like back / forward without history.
            BarItem.RELOAD -> BarButton(
                if (tab.isLoading) Icons.Default.Close else Icons.Default.Refresh,
                if (tab.isLoading) R.string.action_stop else R.string.action_reload,
                !tab.showsStartPage(), fg, interactive, width = buttonWidth, onClick = calls.onReloadOrStop,
            )
            BarItem.MENU -> BarButton(Icons.Default.MoreVert, R.string.action_menu, true, fg, interactive, width = buttonWidth, onClick = calls.onMenu)
            BarItem.TABS -> {
                val tabsLabel = stringResource(R.string.action_tabs, tabCount)
                // Follows the curve of the screen when it sits right in a corner.
                val counterCorners = chrome.counter
                Box(
                    // 32 dp square; with a large font it widens / grows instead of the number spilling out.
                    Modifier
                        .then(
                            if (bare) Modifier.defaultMinSize(48.dp, 48.dp)
                            else Modifier.padding(horizontal = if (fit.compact) 3.dp else 6.dp).defaultMinSize(32.dp, 32.dp)
                                .then(if (interactive) counterCorners.modifier else Modifier).clip(counterCorners.shape)
                                .border(1.dp, fg, counterCorners.shape),
                        )
                        .then(
                            if (interactive) Modifier.mouseButtons(onSecondary = calls.onNewTab).combinedClickable(
                                onClickLabel = tabsLabel,
                                onLongClickLabel = stringResource(R.string.tab_new),
                                onLongClick = calls.onNewTab,
                                onClick = calls.onTabs,
                            ).handCursor() else Modifier,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    val number: @Composable (Int) -> Unit = { n ->
                        Text(n.toString(), color = fg, fontSize = com.voluene.monobrowser.ui.common.cappedSp(14f), lineHeight = com.voluene.monobrowser.ui.common.cappedLineHeight(14f), maxLines = 1, modifier = Modifier.padding(horizontal = 4.dp))
                    }
                    if (interactive) com.voluene.monobrowser.ui.common.RollingCount(tabCount, chrome.pictured, number)
                    else {
                        androidx.compose.runtime.DisposableEffect(tabCount) {
                            chrome.pictured.show(tabCount)
                            onDispose { chrome.pictured.gone() }
                        }
                        number(tabCount)
                    }
                }
            }
            BarItem.NEW_TAB -> BarButton(Icons.Default.Add, R.string.tab_new, true, fg, interactive, width = buttonWidth, onClick = calls.onNewTab)
            BarItem.BOOKMARKS -> BarButton(MenuIcons.Bookmark, R.string.menu_bookmarks, true, fg, interactive, width = buttonWidth, onClick = calls.onBookmarks)
            BarItem.BOOKMARK -> BarButton(
                if (bookmarked) Icons.Filled.Star else MenuIcons.StarOutline,
                if (bookmarked) R.string.menu_bookmark_remove else R.string.menu_bookmark_add,
                isWeb && !tab.isPrivate, fg, interactive, width = buttonWidth, onClick = calls.onToggleBookmark,
            )
            BarItem.SHARE -> BarButton(Icons.Default.Share, R.string.menu_share, isWeb, fg, interactive, width = buttonWidth, onClick = calls.onShare)
        }
    }
    if (floating) {
        FloatingBarBody(shownItems, toolbarTop, bg, fg, line, insets, modifier, motion, touchArea, renderItem)
        return
    }
    // The progress line is the bar's edge towards the page: it spans the whole window, like the background. Only the
    // row below / above it keeps clear of the navigation bar, the cutout and (bottom bar) the keyboard.
    Column(modifier.then(motion).background(bg)) {
        if (!toolbarTop) line()
        Column(Modifier.fillMaxWidth().then(insets).then(touchArea).cutoutPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            // On phones with rounded screen corners the outermost buttons move in just enough to stay clear of the curve.
            // At least 48 dp high; grows with a large system font instead of clipping the address.
            Row(
                Modifier.maxWidth(rowMax).heightIn(min = 48.dp).then(
                    if (interactive) Modifier.cornerSafeHorizontalPadding(fromBottom = !toolbarTop, shared = chrome.insets, frozen = chrome.frozen)
                    else Modifier.cornerInsetsPadding(chrome.insets),
                ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BarRow(shownItems, Modifier.weight(1f), renderItem)
            }
        }
        if (toolbarTop) line()
    }
}

/** The elements of the bar that fit the row's width (see [BarFit]), measured where they are laid out. */
@Composable
private fun BarRow(
    items: List<BarItem>,
    modifier: Modifier,
    renderItem: @Composable androidx.compose.foundation.layout.RowScope.(BarItem, Boolean, Boolean, Boolean, BarFit.Fit) -> Unit,
    /** The row's own padding at each side (shrunk with the others in a compact row). */
    sidePadding: Dp = 0.dp,
) {
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
        val width = maxWidth.value
        val fit = remember(items, width, sidePadding) { BarFit.fit(width, items, sidePadding.value) }
        Row(Modifier.fillMaxWidth().padding(horizontal = fit.sideDp.dp), verticalAlignment = Alignment.CenterVertically) {
            fit.items.forEachIndexed { index, item -> renderItem(item, index == 0, index == fit.items.lastIndex, false, fit) }
        }
    }
}

/**
 * The floating bar: a pill with the elements of the bar (shadow and slightly see-through in MATERIAL, opaque with a
 * border in MONO), the tab counter and the menu button beside it as small round buttons; at most [FloatingBar.MAX_WIDTH_DP]
 * wide, centred, and lifted off the edge by [FloatingBar.LIFT_DP] (above the navigation area for a bottom bar, see [insets]).
 */
@Composable
private fun FloatingBarBody(
    items: List<BarItem>,
    toolbarTop: Boolean,
    bg: Color,
    fg: Color,
    line: @Composable () -> Unit,
    insets: Modifier,
    modifier: Modifier,
    motion: Modifier,
    touchArea: Modifier,
    renderItem: @Composable androidx.compose.foundation.layout.RowScope.(BarItem, Boolean, Boolean, Boolean, BarFit.Fit) -> Unit,
) {
    val tokens = com.voluene.monobrowser.ui.theme.LocalUiTokens.current
    val material = tokens.isMaterial
    val pillShape = if (material) androidx.compose.foundation.shape.RoundedCornerShape(percent = 50) else com.voluene.monobrowser.ui.theme.MonoShape.container
    val roundShape = if (material) androidx.compose.foundation.shape.CircleShape else com.voluene.monobrowser.ui.theme.MonoShape.container
    // Slightly see-through in MATERIAL (the page shows faintly through it), solid in MONO.
    val fill = if (material) bg.copy(alpha = 0.94f) else bg
    val surface: @Composable (Modifier, Shape) -> Modifier = { base, shape ->
        base.then(if (material) Modifier.shadow(tokens.elevation, shape, clip = false) else Modifier)
            .clip(shape).background(fill)
            .then(if (material) Modifier else Modifier.border(1.dp, fg, shape))
    }
    val (inside, aside) = remember(items) { FloatingBar.split(items) }
    // In the capsule the line keeps to the straight part of the edge (the round ends would cut it off).
    val pillLine: @Composable () -> Unit = {
        Box(Modifier.padding(horizontal = if (material) 24.dp else 0.dp)) { line() }
    }
    Box(
        modifier.then(insets).cutoutPadding().padding(
            start = FloatingBar.LIFT_DP.dp, end = FloatingBar.LIFT_DP.dp,
            top = if (toolbarTop) 8.dp else 0.dp, bottom = if (toolbarTop) 0.dp else FloatingBar.LIFT_DP.dp,
        ),
        contentAlignment = Alignment.Center,
    ) {
        // Only this box, as wide as the pill and its buttons, takes touches; it stays put while the row slides in it.
        Box(Modifier.widthIn(max = FloatingBar.MAX_WIDTH_DP.dp).fillMaxWidth().then(touchArea)) {
            Row(
                motion.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(surface(Modifier.weight(1f), pillShape)) {
                    if (!toolbarTop) pillLine()
                    BarRow(inside, Modifier.heightIn(min = 48.dp), renderItem, sidePadding = 4.dp)
                    if (toolbarTop) pillLine()
                }
                aside.forEach { item ->
                    Box(surface(Modifier.defaultMinSize(48.dp, 48.dp), roundShape), contentAlignment = Alignment.Center) {
                        Row(verticalAlignment = Alignment.CenterVertically) { renderItem(item, true, true, true, BarFit.Fit(aside, false, 0f, 0f)) }
                    }
                }
            }
        }
    }
}

/**
 * The address field: lock, host (or the whole address), reader button and blocked counter; tap = palette. As a
 * non-[interactive] copy it only draws. [newTabHint]: the field of a tab that does not exist yet reads "+ New tab".
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AddressField(
    tab: Tab,
    fg: Color,
    fullAddress: Boolean,
    interactive: Boolean,
    fieldCorners: ScreenAwareShape,
    newTabHint: Boolean,
    calls: BarCalls,
    fit: BarFit.Fit,
    modifier: Modifier,
) {
    val shown = when {
        tab.showsLocalDocument -> tab.localName.orEmpty()
        UrlUtils.isAboutBlankUrl(tab.url) -> ""
        else -> UrlUtils.displayUrl(tab.url)
    }
    val searchLabel = stringResource(R.string.address_hint)
    val showTabsLabel = stringResource(R.string.address_show_tabs)
    val showTabs = calls.onShowTabs?.takeIf { interactive }
    Row(
        modifier.heightIn(min = 36.dp).then(if (interactive) fieldCorners.modifier else Modifier).clip(fieldCorners.shape).border(1.dp, fg, fieldCorners.shape)
            .then(
                if (interactive) Modifier.semantics {
                    if (showTabs != null) customActions = listOf(CustomAccessibilityAction(showTabsLabel) { showTabs(); true })
                }.mouseButtons(onSecondary = calls.onAddressLongPress).combinedClickable(
                    onClickLabel = searchLabel,
                    onLongClickLabel = stringResource(R.string.address_copy),
                    onLongClick = calls.onAddressLongPress,
                    onClick = calls.onOpenPalette,
                ).pointerHoverIcon(androidx.compose.ui.input.pointer.PointerIcon.Text) else Modifier,
            ).padding(horizontal = BarFit.fieldPaddingDp(fit.compact).dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // A page shown past a certificate warning is "Not secure" even over https.
        val display = AddressDisplay.of(tab.url).let { if (tab.certBypassed && it.secure == true) it.copy(secure = false) else it }
        // A narrow field keeps the address readable: the extras only take what is left beside it.
        val warningDp = if (tab.certBypassed) {
            val measurer = rememberTextMeasurer()
            val warningText = stringResource(R.string.site_not_secure_short)
            val density = LocalDensity.current
            val warningStyle = androidx.compose.material3.LocalTextStyle.current.copy(
                fontSize = com.voluene.monobrowser.ui.common.cappedSp(12f),
                fontWeight = FontWeight.Bold,
            )
            remember(warningText, warningStyle, density) {
                val words = measurer.measure(warningText, style = warningStyle, maxLines = 1)
                with(density) { words.size.width.toDp().value } + NOT_SECURE_GAP_DP
            }
        } else 0f
        val onReader = calls.onReader?.takeIf { tab.readerAvailable && !tab.isLoading }
        val extras = BarFit.extras(fit.fieldDp, display.secure != null, warningDp, onReader != null, fit.compact)
        if (display.secure != null) {
            // Lock (https) or warning (http): opens the site information sheet.
            val siteLabel = stringResource(if (display.secure) R.string.site_secure else R.string.site_not_secure)
            Box(
                Modifier.padding(end = 2.dp).size(24.dp)
                    .then(if (interactive) Modifier.clickable(onClickLabel = stringResource(R.string.site_info), onClick = calls.onSiteInfo).semantics { contentDescription = siteLabel } else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (display.secure) Icons.Filled.Lock else Icons.Filled.Warning, contentDescription = null,
                    tint = fg.copy(alpha = if (display.secure) 0.8f else 1f), modifier = Modifier.size(15.dp),
                )
            }
        }
        if (extras.warning) {
            // Certificate warning passed: said in words, not only by the icon.
            Text(
                stringResource(R.string.site_not_secure_short), color = fg, fontSize = com.voluene.monobrowser.ui.common.cappedSp(12f),
                lineHeight = com.voluene.monobrowser.ui.common.cappedLineHeight(12f), fontWeight = FontWeight.Bold, maxLines = 1,
                modifier = Modifier.padding(end = NOT_SECURE_GAP_DP.dp),
            )
        }
        if (display.secure != null && !fullAddress) {
            // Modern browsers show the site; the full address is one tap away (the palette).
            Text(
                display.host, color = fg, fontSize = com.voluene.monobrowser.ui.common.cappedSp(14f), lineHeight = com.voluene.monobrowser.ui.common.cappedLineHeight(14f), fontWeight = FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
        } else if (newTabHint) {
            // Clear about what the swipe will do.
            Text(
                "+  " + stringResource(R.string.tab_new), color = fg, fontSize = com.voluene.monobrowser.ui.common.cappedSp(14f), lineHeight = com.voluene.monobrowser.ui.common.cappedLineHeight(14f), fontWeight = FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
        } else {
            Text(
                shown.ifEmpty { searchLabel },
                color = fg.copy(alpha = if (shown.isEmpty()) 0.5f else 1f),
                fontSize = com.voluene.monobrowser.ui.common.cappedSp(14f), lineHeight = com.voluene.monobrowser.ui.common.cappedLineHeight(14f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        if (onReader != null && extras.reader) {
            val readerLabel = stringResource(R.string.menu_reader)
            Box(
                Modifier.size(BarFit.READER_DP.dp)
                    .then(if (interactive) Modifier.clickable(onClickLabel = readerLabel, onClick = onReader).semantics { contentDescription = readerLabel } else Modifier),
                contentAlignment = Alignment.Center,
            ) { Icon(MenuIcons.Article, contentDescription = null, tint = fg, modifier = Modifier.size(17.dp)) }
        }
        BlockedBadge(tab, fg, calls.blockedCount, extras.badgeRoomDp)
    }
}

/** The gap after the "Not secure" words. */
private const val NOT_SECURE_GAP_DP = 6f

/**
 * Blocked-requests counter of the page: a shield and the number (not a boxed number, which reads as the tab counter).
 * Its own recomposition scope, so a new count redraws only this badge. Left out when wider than [roomDp].
 */
@Composable
internal fun BlockedBadge(tab: Tab, fg: Color, count: (Tab) -> Int, roomDp: Float = Float.MAX_VALUE) {
    val blocked = count(tab)
    if (blocked <= 0 || BarFit.badgeDp(blocked) > roomDp) return
    val description = stringResource(R.string.tab_blocked_count, blocked)
    Row(
        Modifier.padding(start = 2.dp).clearAndSetSemantics { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(MenuIcons.Shield, contentDescription = null, tint = fg.copy(alpha = 0.7f), modifier = Modifier.size(11.dp))
        Text(blocked.toString(), color = fg, fontSize = com.voluene.monobrowser.ui.common.cappedSp(11f), lineHeight = com.voluene.monobrowser.ui.common.cappedLineHeight(11f), fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.padding(start = 2.dp))
    }
}

@Composable
internal fun BarButton(
    icon: ImageVector,
    label: Int,
    enabled: Boolean,
    tint: Color,
    interactive: Boolean,
    onLongClick: (() -> Unit)? = null,
    /** Narrower in a compact row (see [BarFit]). */
    width: Dp = BarFit.BUTTON_DP.dp,
    onClick: () -> Unit,
) {
    val iconTint = tint.copy(alpha = if (enabled) 1f else 0.35f)
    if (!interactive) {
        // Same size and place as the real button, but only a picture.
        Box(Modifier.size(width, 38.dp), contentAlignment = Alignment.Center) { Icon(icon, contentDescription = null, tint = iconTint) }
        return
    }
    if (onLongClick == null) {
        IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(width, 38.dp)) {
            Icon(icon, contentDescription = stringResource(label), tint = iconTint)
        }
        return
    }
    // Back / forward: a long press lists the tab's history in that direction.
    Box(
        Modifier.size(width, 38.dp).mouseButtons(onSecondary = if (enabled) onLongClick else null).combinedClickable(
            enabled = enabled,
            role = androidx.compose.ui.semantics.Role.Button,
            onClickLabel = stringResource(label),
            onLongClickLabel = stringResource(R.string.tab_history),
            onLongClick = onLongClick,
            onClick = onClick,
        ).handCursor(enabled),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = stringResource(label), tint = iconTint)
    }
}
