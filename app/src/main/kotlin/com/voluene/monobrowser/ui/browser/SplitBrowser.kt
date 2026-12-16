package com.voluene.monobrowser.ui.browser

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.voluene.monobrowser.R
import com.voluene.monobrowser.browser.SplitOps
import com.voluene.monobrowser.browser.SplitPair
import com.voluene.monobrowser.browser.SplitSide
import com.voluene.monobrowser.browser.Tab
import com.voluene.monobrowser.ui.common.IconButton
import com.voluene.monobrowser.ui.common.cappedLineHeight
import com.voluene.monobrowser.ui.common.cappedSp
import com.voluene.monobrowser.ui.common.handCursor
import com.voluene.monobrowser.ui.common.mouseButtons
import com.voluene.monobrowser.util.AddressDisplay
import com.voluene.monobrowser.util.UrlUtils
import kotlin.math.roundToInt

/** Width of the invisible strip around the divider that a mouse or a finger grabs (the visible line is 1 dp). */
private val DIVIDER_HIT = 12.dp

/**
 * Two panes with a divider: [left] | line | [right]. The line is 1 dp in the theme's line colour; a 12 dp strip around
 * it drags (horizontal-resize cursor for a mouse) and a double click / double tap resets the split to half and half.
 * The share is clamped to 25-75 % and each pane keeps at least 320 dp. While the divider is dragged the row is laid
 * out again for each step (the ratio lives in local state, the session only gets the value on release); nothing runs
 * while it is idle.
 */
@Composable
internal fun SplitBrowserLayout(
    pair: SplitPair,
    onRatio: (Float) -> Unit,
    modifier: Modifier = Modifier,
    /** The left pane's width in px, whenever it changes (sheets hang from the focused pane's edge). */
    onLeftWidth: (Int) -> Unit = {},
    left: @Composable () -> Unit,
    right: @Composable () -> Unit,
) {
    val line = MaterialTheme.colorScheme.outline
    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val totalPx = constraints.maxWidth.toFloat()
        val totalDp = totalPx / density.density
        val linePx = with(density) { 1.dp.toPx() }
        val usablePx = (totalPx - linePx).coerceAtLeast(1f)
        // The ratio being dragged (null when idle). The hit strip stays where the committed ratio put it while a drag
        // runs, so the pointer's coordinates stay steady in its local space.
        var dragged by remember { mutableStateOf<Float?>(null) }
        val committed = SplitOps.clampRatio(pair.ratio, totalDp)
        val ratio = dragged ?: committed
        val leftPx = (usablePx * ratio).roundToInt()
        val currentCommitted by rememberUpdatedState(committed)
        val currentTotalDp by rememberUpdatedState(totalDp)
        val currentUsable by rememberUpdatedState(usablePx)
        val commit by rememberUpdatedState(onRatio)

        Row(Modifier.fillMaxSize()) {
            Box(Modifier.width(with(density) { leftPx.toDp() }).fillMaxHeight().onSizeChanged { onLeftWidth(it.width) }) { left() }
            Box(Modifier.width(1.dp).fillMaxHeight().background(line))
            Box(Modifier.weight(1f).fillMaxHeight()) { right() }
        }

        val hitPx = with(density) { DIVIDER_HIT.roundToPx() }
        val resize = stringResource(R.string.split_resize)
        val context = LocalContext.current
        val cursor = remember(context) {
            PointerIcon(android.view.PointerIcon.getSystemIcon(context, android.view.PointerIcon.TYPE_HORIZONTAL_DOUBLE_ARROW))
        }
        val committedLeftPx = (usablePx * committed).roundToInt()
        Box(
            Modifier
                .offset { IntOffset(committedLeftPx + linePx.roundToInt() / 2 - hitPx / 2, 0) }
                .width(DIVIDER_HIT).fillMaxHeight().zIndex(2f)
                .pointerHoverIcon(cursor)
                .semantics { contentDescription = resize }
                .pointerInput(Unit) {
                    detectTapGestures(onDoubleTap = { commit(SplitOps.DEFAULT_RATIO) })
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { dragged = currentCommitted },
                        onDragEnd = { dragged?.let(commit); dragged = null },
                        onDragCancel = { dragged?.let(commit); dragged = null },
                        onHorizontalDrag = { change, dx ->
                            change.consume()
                            val start = dragged ?: currentCommitted
                            dragged = SplitOps.clampRatio(SplitOps.dragRatio(start, dx, currentUsable), currentTotalDp)
                        },
                    )
                },
        )
    }
}

/** What the pane's own buttons do (each one focuses its pane first, see BrowserScreen). */
@androidx.compose.runtime.Immutable
internal data class PaneCalls(
    val onFocus: () -> Unit,
    val onOpenPalette: () -> Unit,
    val onAddressLongPress: () -> Unit,
    val onSiteInfo: () -> Unit,
    val onHistory: (forward: Boolean) -> Unit,
    val onBack: () -> Unit,
    val onForward: () -> Unit,
    val onReloadOrStop: () -> Unit,
    val onClosePane: () -> Unit,
    val onReader: () -> Unit,
)

/** The controls that exist once for the window: at the trailing end of the right pane's bar. */
@androidx.compose.runtime.Immutable
internal data class PaneShared(
    val tabCount: Int,
    val onTabs: () -> Unit,
    val onNewTab: () -> Unit,
    val onMenu: () -> Unit,
    val onSwap: () -> Unit,
)

/** A press anywhere inside (any pointer, before the content sees it) runs [onFocus]; nothing is consumed. */
@Composable
internal fun Modifier.focusOnPress(onFocus: () -> Unit): Modifier {
    val focus by rememberUpdatedState(onFocus)
    return pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type == PointerEventType.Press) focus()
            }
        }
    }
}

/**
 * The compact bar of one pane, always shown while the split is (no hiding on scroll: two pages scroll on their own):
 * back, forward, the address, reload / stop, the pane's close; the right pane's bar ends with the shared swap, tab
 * counter and menu. The focused pane's address has a 2 dp border and an accent line on the bar's outer edge, the other
 * pane a 1 dp border and softer icons (the page itself is never dimmed). The load line sits on the page-facing edge.
 * Back and forward are always there; a narrow pane drops reload and narrows the two, so the address stays readable.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PaneBar(
    tab: Tab,
    focused: Boolean,
    toolbarTop: Boolean,
    shared: PaneShared?,
    fullAddress: Boolean,
    insets: Modifier,
    progress: () -> Int,
    blockedCount: (Tab) -> Int,
    calls: PaneCalls,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val bg = if (tab.isPrivate) scheme.onBackground else scheme.background
    val fg = if (tab.isPrivate) scheme.background else scheme.onBackground
    val loadLine: @Composable () -> Unit = {
        Box(
            Modifier.fillMaxWidth().height(2.dp).drawBehind {
                val p = progress()
                if (tab.isLoading && p in 0..99) drawRect(fg, size = androidx.compose.ui.geometry.Size(size.width * p / 100f, size.height))
            },
        )
    }
    val accent: @Composable () -> Unit = {
        Box(Modifier.fillMaxWidth().height(2.dp).then(if (focused) Modifier.background(fg) else Modifier))
    }
    BoxWithConstraints(modifier.fillMaxWidth().background(bg)) {
        // The width the row has: the shared cluster takes about 130 dp of it.
        val room = maxWidth - if (shared != null) 130.dp else 0.dp
        val showReload = room >= 240.dp
        val navWidth = BarFit.buttonDp(compact = !showReload).dp
        Column {
            if (toolbarTop) accent() else loadLine()
            Column(Modifier.fillMaxWidth().then(insets)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        Modifier.weight(1f).focusOnPress(calls.onFocus).graphicsLayer { alpha = if (focused) 1f else 0.62f },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BarButton(
                            Icons.AutoMirrored.Filled.ArrowBack, R.string.action_back, tab.canGoBack, fg, true,
                            onLongClick = { calls.onHistory(false) }, width = navWidth, onClick = calls.onBack,
                        )
                        BarButton(
                            Icons.AutoMirrored.Filled.ArrowForward, R.string.action_forward, tab.canGoForward, fg, true,
                            onLongClick = { calls.onHistory(true) }, width = navWidth, onClick = calls.onForward,
                        )
                        PaneAddress(tab, fg, focused, fullAddress, calls, blockedCount, Modifier.weight(1f).padding(horizontal = 4.dp))
                        if (showReload) {
                            BarButton(
                                if (tab.isLoading) Icons.Default.Close else Icons.Default.Refresh,
                                if (tab.isLoading) R.string.action_stop else R.string.action_reload,
                                !tab.showsStartPage(), fg, true, onClick = calls.onReloadOrStop,
                            )
                        }
                    }
                    // Outside the row that focuses its pane on press: closing the unfocused pane must not first move the focus
                    // (that would close the other pane's find bar and full screen) only to come back.
                    val closeLabel = stringResource(R.string.split_pane_close)
                    IconButton(
                        onClick = calls.onClosePane,
                        modifier = Modifier.size(38.dp).graphicsLayer { alpha = if (focused) 1f else 0.62f },
                    ) {
                        Icon(Icons.Default.Close, contentDescription = closeLabel, tint = fg, modifier = Modifier.size(18.dp))
                    }
                    if (shared != null) {
                        BarButton(MenuIcons.Swap, R.string.split_swap, true, fg, true, onClick = shared.onSwap)
                        val tabsLabel = stringResource(R.string.action_tabs, shared.tabCount)
                        Box(
                            Modifier.padding(horizontal = 6.dp).defaultMinSize(32.dp, 32.dp).border(1.dp, fg, com.voluene.monobrowser.ui.theme.MonoShape.medium)
                                .mouseButtons(onSecondary = shared.onNewTab)
                                .combinedClickable(
                                    onClickLabel = tabsLabel, onLongClickLabel = stringResource(R.string.tab_new),
                                    onLongClick = shared.onNewTab, onClick = shared.onTabs,
                                ).handCursor(),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                shared.tabCount.toString(), color = fg, fontSize = cappedSp(14f), lineHeight = cappedLineHeight(14f),
                                maxLines = 1, modifier = Modifier.padding(horizontal = 4.dp),
                            )
                        }
                        BarButton(Icons.Default.MoreVert, R.string.action_menu, true, fg, true, onClick = shared.onMenu)
                    }
                }
                // The focused pane's accent is the bar's outer edge: above the navigation bar / keyboard, not behind them.
                if (!toolbarTop) accent()
            }
            if (toolbarTop) loadLine()
        }
    }
}

/** The pane's address field: lock, host (or the whole address), reader and blocked counter; tap = the palette for this pane. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PaneAddress(
    tab: Tab,
    fg: Color,
    focused: Boolean,
    fullAddress: Boolean,
    calls: PaneCalls,
    blockedCount: (Tab) -> Int,
    modifier: Modifier,
) {
    val shown = when {
        tab.showsLocalDocument -> tab.localName.orEmpty()
        UrlUtils.isAboutBlankUrl(tab.url) -> ""
        else -> UrlUtils.displayUrl(tab.url)
    }
    val searchLabel = stringResource(R.string.address_hint)
    Row(
        modifier.heightIn(min = 36.dp).border(if (focused) 2.dp else 1.dp, fg, com.voluene.monobrowser.ui.theme.MonoShape.medium)
            .mouseButtons(onSecondary = calls.onAddressLongPress)
            .combinedClickable(
                onClickLabel = searchLabel,
                onLongClickLabel = stringResource(R.string.address_copy),
                onLongClick = calls.onAddressLongPress,
                onClick = calls.onOpenPalette,
            ).pointerHoverIcon(PointerIcon.Text).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val display = AddressDisplay.of(tab.url).let { if (tab.certBypassed && it.secure == true) it.copy(secure = false) else it }
        if (display.secure != null) {
            val siteLabel = stringResource(if (display.secure) R.string.site_secure else R.string.site_not_secure)
            Box(
                Modifier.padding(end = 4.dp).size(28.dp)
                    .clickable(onClickLabel = stringResource(R.string.site_info), onClick = calls.onSiteInfo)
                    .semantics { contentDescription = siteLabel },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (display.secure) Icons.Filled.Lock else Icons.Filled.Warning, contentDescription = null,
                    tint = fg.copy(alpha = if (display.secure) 0.8f else 1f), modifier = Modifier.size(15.dp),
                )
            }
        }
        if (tab.certBypassed) {
            Text(
                stringResource(R.string.site_not_secure_short), color = fg, fontSize = cappedSp(12f), lineHeight = cappedLineHeight(12f),
                fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.padding(end = 6.dp),
            )
        }
        val text = if (display.secure != null && !fullAddress) display.host else shown.ifEmpty { searchLabel }
        Text(
            text,
            color = fg.copy(alpha = if (shown.isEmpty() && display.secure == null) 0.5f else 1f),
            fontSize = cappedSp(14f), lineHeight = cappedLineHeight(14f),
            fontWeight = if (display.secure != null && !fullAddress) FontWeight.Medium else null,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        if (tab.readerAvailable && !tab.isLoading) {
            val readerLabel = stringResource(R.string.menu_reader)
            Box(
                Modifier.padding(start = 4.dp).size(28.dp).clickable(onClickLabel = readerLabel, onClick = calls.onReader)
                    .semantics { contentDescription = readerLabel },
                contentAlignment = Alignment.Center,
            ) { Icon(MenuIcons.Article, contentDescription = null, tint = fg, modifier = Modifier.size(17.dp)) }
        }
        BlockedBadge(tab, fg, blockedCount)
    }
}

/** The pane's side as the tab switcher's badge letter ("L" / "R"; "P" for prawy in Polish). */
@Composable
internal fun splitBadge(side: SplitSide): String =
    stringResource(if (side == SplitSide.LEFT) R.string.split_left_badge else R.string.split_right_badge)
