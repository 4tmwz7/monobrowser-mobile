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
    /** The menu entry this tile stands for (null: the "More" tile); the editor needs it to save changes. */
    val id: com.voluene.monobrowser.settings.MenuId? = null,
    /** Size from Settings -> Menu (see [com.voluene.monobrowser.settings.MenuTileSize]). */
    val size: com.voluene.monobrowser.settings.MenuTileSize = com.voluene.monobrowser.settings.MenuTileSize.NORMAL,
    /** Hidden by the user: not in the grid, only listed by the editor. */
    val hidden: Boolean = false,
    val onClick: () -> Unit,
)

/** Info row of the main menu: the blocked counter and an optional toggle button (adblock on this site). */
data class MenuInfo(val text: String, val toggleLabel: String? = null, val toggleEnabled: Boolean = true, val onToggle: () -> Unit = {})

/** The page zoom control of the menu on wide windows: [percent] now, [onStep] up / down one step, [onReset] to the default. */
class MenuZoom(val percent: Int, val onStep: (up: Boolean) -> Unit, val onReset: () -> Unit)

/**
 * Page zoom: a magnifier, "-", the current value and "+". The same steps and the same per-site store as Ctrl+= / Ctrl+-
 * / Ctrl+0 and Ctrl+wheel (see [MenuZoom]); tapping the value resets. Buttons are plain clickables (keyboard
 * focusable) that do not close the menu, so they can be pressed repeatedly.
 */
@Composable
internal fun ZoomRow(zoom: MenuZoom) {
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
