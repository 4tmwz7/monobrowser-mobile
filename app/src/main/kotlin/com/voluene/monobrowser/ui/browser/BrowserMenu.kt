package com.voluene.monobrowser.ui.browser

import com.voluene.monobrowser.ui.common.SheetAnchor
import com.voluene.monobrowser.ui.common.cutoutPadding
import com.voluene.monobrowser.ui.common.rememberScreenAwareShape
import com.voluene.monobrowser.ui.common.WindowClass
import com.voluene.monobrowser.ui.common.maxWidth
import com.voluene.monobrowser.ui.common.rememberWindowClass
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.draw.clip
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voluene.monobrowser.ui.common.Scrim
import com.voluene.monobrowser.ui.common.ModalScope
import com.voluene.monobrowser.ui.common.Motion
import com.voluene.monobrowser.R
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Search
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer

/**
 * One row of the bottom-sheet menu. To extend the menu (Bookmarks, Settings, ...) add an entry to the list
 * built in `BrowserScreen`; nothing else changes.
 */
data class MenuEntry(
    @param:StringRes val label: Int,
    val enabled: Boolean = true,
    val args: List<Any> = emptyList(),
    /** Plain text instead of [label] (page titles); [subtitle] is a second, fainter line. */
    val text: String? = null,
    val subtitle: String? = null,
    /** Drawn bold (the current entry of a list). */
    val current: Boolean = false,
    val onClick: () -> Unit,
)

/** Monochrome bottom sheet listing [entries]; tapping outside or an entry closes it. [header] is an info line (not clickable). */
@Composable
fun BrowserMenu(entries: List<MenuEntry>, onDismiss: () -> Unit, header: String? = null, anchor: SheetAnchor = SheetAnchor.BOTTOM) {
    val scheme = MaterialTheme.colorScheme
    // The sheet's bottom corners follow the screen's rounded corners.
    val corners = rememberScreenAwareShape(size = com.voluene.monobrowser.ui.theme.ShapeSize.Container)
    // A list menu is a narrow panel on wide windows (link menu, address menu, history steps).
    val maxWidth = minOf(rememberWindowClass().sheetMaxWidthDp, if (anchor.atTop) TOP_SHEET_MAX_DP else LIST_SHEET_MAX_DP)
    Scrim(onDismiss) {
        Column(
            Modifier.sheetAnchor(anchor).cutoutPadding().maxWidth(maxWidth)
                .then(corners.modifier).sheetMotion(anchor.atTop).clip(corners.shape).background(scheme.background, corners.shape).border(1.dp, scheme.outline, corners.shape)
                .clickable(enabled = false) {}.then(if (anchor.atTop) Modifier else Modifier.navigationBarsPadding()),
        ) {
            if (header != null) {
                Text(
                    header, color = scheme.onBackground.copy(alpha = 0.7f), fontSize = 13.sp,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                )
                Box(Modifier.fillMaxWidth().height(1.dp).background(scheme.outline))
            }
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
            entries.forEachIndexed { index, entry ->
                if (index > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(scheme.outlineVariant))
                Column(
                    Modifier.fillMaxWidth()
                        .clickable(enabled = entry.enabled) { onDismiss(); entry.onClick() }.pointerHoverIcon(PointerIcon.Hand)
                        .padding(horizontal = 20.dp, vertical = if (entry.subtitle != null) 10.dp else 16.dp),
                ) {
                    Text(
                        entry.text ?: stringResource(entry.label, *entry.args.toTypedArray()),
                        color = scheme.onBackground.copy(alpha = if (entry.enabled) 1f else 0.35f),
                        fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        fontWeight = if (entry.current) androidx.compose.ui.text.font.FontWeight.Bold else null,
                    )
                    entry.subtitle?.let {
                        Text(it, color = scheme.onBackground.copy(alpha = 0.6f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            }
        }
    }
}

/** List menus (link / address / history) never get wider than this on big windows. */
private const val LIST_SHEET_MAX_DP = 560

/** A menu hanging from the top bar is a dropdown, narrower than a bottom sheet. */
private const val TOP_SHEET_MAX_DP = 480

/** A tile of the main menu grid. */
data class MenuTile(
    @param:StringRes val label: Int,
    val icon: ImageVector,
    val enabled: Boolean = true,
    /** A toggle that is on (desktop site, bookmarked page): drawn inverted. */
    val active: Boolean = false,
    /** The menu stays open after the tap ("More"). */
    val keepOpen: Boolean = false,
    val onClick: () -> Unit,
)

/** Info row of the main menu: the blocked counter and an optional toggle button (adblock on this site). */
data class MenuInfo(val text: String, val toggleLabel: String? = null, val toggleEnabled: Boolean = true, val onToggle: () -> Unit = {})

/** The page zoom control of the menu on wide windows: [percent] now, [onStep] up / down one step, [onReset] to the default. */
class MenuZoom(val percent: Int, val onStep: (up: Boolean) -> Unit, val onReset: () -> Unit)

/**
 * Main menu: a compact bottom sheet with an info row and a grid of icon + label tiles ([columns] per row), sized to its
 * content so it fits a phone screen without scrolling; it only scrolls (last resort) on very small screens.
 */
@Composable
fun BrowserMenuGrid(
    tiles: List<MenuTile>,
    infos: List<MenuInfo>,
    onDismiss: () -> Unit,
    window: WindowClass = rememberWindowClass(),
    /** Wide windows with the toolbar at the top: a dropdown under the bar's menu button instead of a bottom sheet. */
    anchor: SheetAnchor = SheetAnchor.BOTTOM,
    // Phones: 4 columns; the unfolded Fold / tablets 5; DeX and large tablets 6 (the sheet itself is capped, so a
    // tile is ~110-140 dp wide and never a 480 dp cell). A dropdown is 480 dp wide: 4 columns.
    columns: Int = if (anchor.atTop) minOf(window.menuColumns, 4) else window.menuColumns,
    primary: Int = 2 * columns - 1,
    /** Zoom row under the info row (wide windows, web pages); the menu stays open while it is used. */
    zoom: MenuZoom? = null,
    /** A dropdown at the end of the bar: the distance (dp) from the window's edge to the bar row's edge. */
    endInsetDp: Int = 0,
) {
    val scheme = MaterialTheme.colorScheme
    // The sheet's bottom corners follow the screen's rounded corners.
    val corners = rememberScreenAwareShape(size = com.voluene.monobrowser.ui.theme.ShapeSize.Container)
    Scrim(onDismiss) {
        val modal = this
        Column(
            Modifier.sheetAnchor(anchor, endInsetDp).cutoutPadding().maxWidth(if (anchor.atTop) minOf(window.sheetMaxWidthDp, TOP_SHEET_MAX_DP) else window.sheetMaxWidthDp)
                .then(corners.modifier).sheetMotion(anchor.atTop).clip(corners.shape).background(scheme.background, corners.shape).border(1.dp, scheme.outline, corners.shape)
                .clickable(enabled = false) {}.then(if (anchor.atTop) Modifier else Modifier.navigationBarsPadding()),
        ) {
            infos.forEach { info ->
                // The counter takes the space the action leaves; the action sits at the right edge, at most half the row
                // (large fonts on a narrow phone: it wraps to two lines instead of squeezing the counter to nothing).
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val half = maxWidth / 2
                    Row(
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            info.text, color = scheme.onBackground.copy(alpha = 0.7f), fontSize = com.voluene.monobrowser.ui.common.cappedSp(13f), lineHeight = com.voluene.monobrowser.ui.common.cappedLineHeight(13f),
                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                        )
                        if (info.toggleLabel != null) {
                            Text(
                                info.toggleLabel, color = scheme.onBackground.copy(alpha = if (info.toggleEnabled) 1f else 0.35f),
                                fontSize = com.voluene.monobrowser.ui.common.cappedSp(13f), lineHeight = com.voluene.monobrowser.ui.common.cappedLineHeight(13f), textAlign = TextAlign.Center,
                                modifier = Modifier.widthIn(max = half).border(1.dp, scheme.outline, com.voluene.monobrowser.ui.theme.MonoShape.medium)
                                    .clickable(enabled = info.toggleEnabled) { onDismiss(); info.onToggle() }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(scheme.outline))
            }
            if (zoom != null) {
                ZoomRow(zoom)
                Box(Modifier.fillMaxWidth().height(1.dp).background(scheme.outline))
            }
            // Two rows of the most used tiles; "More" unfolds the rest below them (and folds it away again).
            val folds = tiles.size > primary + 1
            var expanded by remember { mutableStateOf(false) }
            val turn by animateFloatAsState(if (expanded) 180f else 0f, Motion.settleSpring, label = "more")
            val moreTile = MenuTile(if (expanded) R.string.menu_less else R.string.menu_more, Icons.Filled.KeyboardArrowDown, keepOpen = true) { expanded = !expanded }
            val head = if (folds) tiles.take(primary) + moreTile else tiles
            val rest = if (folds) tiles.drop(primary) else emptyList()
            Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState())) {
                TileRows(head, columns, onDismiss, modal, firstRow = 0, iconTurn = { if (it === moreTile) turn else 0f })
                AnimatedVisibility(
                    visible = expanded,
                    enter = expandVertically(androidx.compose.animation.core.spring(dampingRatio = 0.9f, stiffness = 420f), expandFrom = Alignment.Top) + fadeIn(Motion.enterTween(220)),
                    exit = shrinkVertically(Motion.exitTween(220), shrinkTowards = Alignment.Top) + fadeOut(Motion.exitTween(150)),
                ) {
                    Column {
                        Box(Modifier.fillMaxWidth().height(1.dp).background(scheme.outlineVariant))
                        TileRows(rest, columns, onDismiss, null, firstRow = 0, iconTurn = { 0f })
                    }
                }
            }
        }
    }
}

/** Rows of [columns] tiles with hairlines between them; [modal] staggers them in when the sheet opens. */
@Composable
private fun TileRows(tiles: List<MenuTile>, columns: Int, onDismiss: () -> Unit, modal: ModalScope?, firstRow: Int, iconTurn: (MenuTile) -> Float) {
    val scheme = MaterialTheme.colorScheme
    tiles.chunked(columns).forEachIndexed { rowIndex, row ->
        if (rowIndex > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(scheme.outlineVariant))
        // At least 80 dp; grows with a large system font instead of clipping the two-line labels.
        Row(Modifier.fillMaxWidth().heightIn(min = 80.dp).height(IntrinsicSize.Min)) {
            for (i in 0 until columns) {
                if (i > 0) Box(Modifier.fillMaxHeight().width(1.dp).background(scheme.outlineVariant))
                val tile = row.getOrNull(i)
                if (tile == null) {
                    Box(Modifier.weight(1f).fillMaxHeight())
                } else {
                    val base = if (tile.active) scheme.background else scheme.onBackground
                    val color = base.copy(alpha = if (tile.enabled) 1f else 0.35f)
                    val stagger = if (modal != null) with(modal) { Modifier.stagger((firstRow + rowIndex) * 2 + i / 2) } else Modifier
                    Column(
                        Modifier.weight(1f).fillMaxHeight().then(stagger)
                            .then(if (tile.active) Modifier.background(scheme.onBackground) else Modifier)
                            .clickable(enabled = tile.enabled) { if (!tile.keepOpen) onDismiss(); tile.onClick() }
                            .pointerHoverIcon(PointerIcon.Hand).padding(horizontal = 4.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            tile.icon, contentDescription = null, tint = color,
                            modifier = Modifier.size(24.dp).graphicsLayer { rotationZ = iconTurn(tile) },
                        )
                        Text(
                            stringResource(tile.label), color = color, fontSize = com.voluene.monobrowser.ui.common.cappedSp(11f), textAlign = TextAlign.Center,
                            maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = com.voluene.monobrowser.ui.common.cappedSp(14f), modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Page zoom: a magnifier, "-", the current value and "+". The same steps and the same per-site store as Ctrl+= / Ctrl+-
 * / Ctrl+0 and Ctrl+wheel (see [MenuZoom]); tapping the value resets. Buttons are plain clickables (keyboard
 * focusable) that do not close the menu, so they can be pressed repeatedly.
 */
@Composable
private fun ZoomRow(zoom: MenuZoom) {
    val scheme = MaterialTheme.colorScheme
    val steps = com.voluene.monobrowser.settings.SiteZoom.PAGE_ZOOM_STEPS
    val label = stringResource(R.string.menu_zoom)
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Search, contentDescription = null, tint = scheme.onBackground.copy(alpha = 0.7f), modifier = Modifier.size(20.dp))
        Text(
            label, color = scheme.onBackground.copy(alpha = 0.7f), fontSize = com.voluene.monobrowser.ui.common.cappedSp(13f),
            lineHeight = com.voluene.monobrowser.ui.common.cappedLineHeight(13f), modifier = Modifier.weight(1f).padding(start = 8.dp, end = 8.dp),
        )
        ZoomButton("\u2212", stringResource(R.string.menu_zoom_out), zoom.percent > steps.first()) { zoom.onStep(false) }
        Text(
            "${zoom.percent} %", color = scheme.onBackground, fontSize = com.voluene.monobrowser.ui.common.cappedSp(14f), textAlign = TextAlign.Center, maxLines = 1,
            modifier = Modifier.defaultMinSize(minWidth = 64.dp, minHeight = 40.dp)
                .clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = stringResource(R.string.menu_zoom_reset), onClick = zoom.onReset)
                .wrapContentHeight(Alignment.CenterVertically).padding(horizontal = 8.dp),
        )
        ZoomButton("+", stringResource(R.string.menu_zoom_in), zoom.percent < steps.last()) { zoom.onStep(true) }
    }
}

@Composable
private fun ZoomButton(symbol: String, description: String, enabled: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Box(
        Modifier.size(40.dp).border(1.dp, scheme.outline.copy(alpha = if (enabled) 1f else 0.4f), com.voluene.monobrowser.ui.theme.MonoShape.medium)
            .clickable(enabled = enabled, role = androidx.compose.ui.semantics.Role.Button, onClickLabel = description, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Text(symbol, color = scheme.onBackground.copy(alpha = if (enabled) 1f else 0.35f), fontSize = 20.sp, maxLines = 1)
    }
}
