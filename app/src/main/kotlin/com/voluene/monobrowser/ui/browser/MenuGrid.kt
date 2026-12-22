package com.voluene.monobrowser.ui.browser

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.voluene.monobrowser.R
import com.voluene.monobrowser.settings.AppSettings
import com.voluene.monobrowser.settings.MenuDragInsert
import com.voluene.monobrowser.settings.MenuEditing
import com.voluene.monobrowser.settings.MenuId
import com.voluene.monobrowser.settings.MenuPacking
import com.voluene.monobrowser.settings.MenuTileSize
import com.voluene.monobrowser.settings.PackedRow
import com.voluene.monobrowser.settings.PlacedTile
import com.voluene.monobrowser.ui.common.ModalScope
import com.voluene.monobrowser.ui.common.MonoButton
import com.voluene.monobrowser.ui.common.Motion
import com.voluene.monobrowser.ui.common.Scrim
import com.voluene.monobrowser.ui.common.SheetAnchor
import com.voluene.monobrowser.ui.common.WindowClass
import com.voluene.monobrowser.ui.common.cappedLineHeight
import com.voluene.monobrowser.ui.common.cappedSp
import com.voluene.monobrowser.ui.common.cutoutPadding
import com.voluene.monobrowser.ui.common.maxWidth
import com.voluene.monobrowser.ui.common.rememberScreenAwareShape
import com.voluene.monobrowser.ui.common.rememberWindowClass
import com.voluene.monobrowser.ui.theme.LocalUiTokens
import com.voluene.monobrowser.ui.theme.MonoShape
import com.voluene.monobrowser.ui.theme.ShapeSize
import com.voluene.monobrowser.ui.theme.accent
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Row heights of the grid: a tile row is at least this tall (grows with the system font), a compact row of SMALL tiles this tall. */
private const val TILE_ROW_DP = 80
private const val COMPACT_ROW_DP = 48
/** Touch target of the editor's hide badge: 32 dp ends before the 24 dp icon of a phone-sized (>= 90 dp) tile. */
private const val EYE_TARGET_DP = 32
/** Side margin of the editor's grids: its tiles and corner badges would otherwise touch the screen's edges. */
private const val EDIT_GRID_INSET_DP = 8

/**
 * Main menu: a bottom sheet with an info row and a grid of tiles ([columns] per row; sizes and the "More" cut-off come
 * from [MenuPacking]), sized to its content so it fits a phone screen without scrolling; it only scrolls (last resort)
 * on very small screens. Holding a tile (or the pencil) switches to the in-place editor ([MenuEditor]); every change
 * is saved at once through [onUpdateSettings] (the same fields as Settings -> Menu).
 *
 * [tiles] lists every entry that exists right now in the stored order, the hidden ones flagged ([MenuTile.hidden]).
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
    /** Zoom row under the info row (wide windows, web pages); the menu stays open while it is used. */
    zoom: MenuZoom? = null,
    /** A dropdown at the end of the bar: the distance (dp) from the window's edge to the bar row's edge. */
    endInsetDp: Int = 0,
    /** Saves a change of the menu layout (the editor's edits are pure functions of the settings, see [MenuEditing]). */
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit = {},
) {
    val scheme = MaterialTheme.colorScheme
    val tokens = LocalUiTokens.current
    val haptic = LocalHapticFeedback.current
    // The sheet's bottom corners follow the screen's rounded corners.
    val corners = rememberScreenAwareShape(size = ShapeSize.Container)
    val shown = remember(tiles) { tiles.filter { !it.hidden } }
    val hiddenTiles = remember(tiles) { tiles.filter { it.hidden } }
    var editing by remember { mutableStateOf(false) }
    Scrim(onDismiss) {
        val modal = this
        Column(
            Modifier.sheetAnchor(anchor, endInsetDp).cutoutPadding().maxWidth(if (anchor.atTop) minOf(window.sheetMaxWidthDp, TOP_SHEET_MAX_DP) else window.sheetMaxWidthDp)
                .then(corners.modifier).sheetMotion(anchor.atTop)
                .then(if (tokens.elevation > 0.dp) Modifier.shadow(tokens.elevation, corners.shape) else Modifier)
                .clip(corners.shape).background(tokens.surface(scheme), corners.shape)
                .then(if (tokens.dividers) Modifier.border(1.dp, scheme.outline, corners.shape) else Modifier)
                .clickable(enabled = false) {}.then(if (anchor.atTop) Modifier else Modifier.navigationBarsPadding()),
        ) {
            Column(Modifier.animateContentSize(spring(dampingRatio = 0.85f, stiffness = 500f))) {
                if (editing) {
                    MenuEditor(shown, hiddenTiles, columns, onUpdateSettings, onDone = { editing = false })
                } else {
                    val edit = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); editing = true }
                    MenuBrowse(shown, infos, onDismiss, modal, columns, zoom, onEdit = edit)
                }
            }
        }
    }
}

/** The normal menu: info rows, the zoom row and the tiles, folded behind "More" when they do not fit in two rows. */
@Composable
private fun MenuBrowse(
    shown: List<MenuTile>,
    infos: List<MenuInfo>,
    onDismiss: () -> Unit,
    modal: ModalScope,
    columns: Int,
    zoom: MenuZoom?,
    onEdit: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val editButton: @Composable () -> Unit = { EditPencil(onEdit) }
    infos.forEachIndexed { index, info ->
        InfoRow(info, onDismiss, trailing = if (index == 0) editButton else null)
        Rule(scheme.outline)
    }
    if (infos.isEmpty()) {
        // No info row to carry the pencil: a slim row of its own.
        Row(Modifier.fillMaxWidth().padding(end = 4.dp), horizontalArrangement = Arrangement.End) { editButton() }
        Rule(scheme.outline)
    }
    if (zoom != null) {
        ZoomRow(zoom)
        Rule(scheme.outline)
    }
    // The most used tiles (two normal rows' worth); "More" unfolds the rest below them (and folds it away again).
    val pinned = shown.indexOfFirst { it.id?.mandatory == true }.takeIf { it >= 0 }
    val split = remember(shown, columns) { MenuPacking.split(shown.map { it.size }, columns, pinned) }
    var expanded by remember { mutableStateOf(false) }
    val turn by animateFloatAsState(if (expanded) 180f else 0f, Motion.settleSpring, label = "more")
    val moreTile = MenuTile(if (expanded) R.string.menu_less else R.string.menu_more, Icons.Filled.KeyboardArrowDown, keepOpen = true) { expanded = !expanded }
    val head = if (split.folds) shown.take(split.head) + moreTile else shown
    val rest = if (split.folds) shown.drop(split.head) else emptyList()
    Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState())) {
        TileGrid(head, columns, onDismiss, modal, iconTurn = { if (it === moreTile) turn else 0f }, onLongPress = onEdit)
        // A fold that disappears while it is open (the entries changed) takes its rule with it.
        AnimatedVisibility(
            visible = expanded && split.folds,
            enter = expandVertically(spring(dampingRatio = 0.9f, stiffness = 420f), expandFrom = Alignment.Top) + fadeIn(Motion.enterTween(220)),
            exit = shrinkVertically(Motion.exitTween(220), shrinkTowards = Alignment.Top) + fadeOut(Motion.exitTween(150)),
        ) {
            Column {
                Rule(scheme.outlineVariant)
                TileGrid(rest, columns, onDismiss, null, iconTurn = { 0f }, onLongPress = onEdit)
            }
        }
    }
}

@Composable
private fun EditPencil(onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val label = stringResource(R.string.menu_edit)
    Box(
        Modifier.size(40.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = label, onClick = onClick).pointerHoverIcon(PointerIcon.Hand),
        contentAlignment = Alignment.Center,
    ) { Icon(Icons.Filled.Edit, contentDescription = label, tint = scheme.onBackground.copy(alpha = 0.7f), modifier = Modifier.size(18.dp)) }
}

/** The counter takes the space the action leaves; the action sits at the right edge, at most half the row. */
@Composable
private fun InfoRow(info: MenuInfo, onDismiss: () -> Unit, trailing: (@Composable () -> Unit)?) {
    val scheme = MaterialTheme.colorScheme
    val tokens = LocalUiTokens.current
    // Large fonts on a narrow phone: the action wraps to two lines instead of squeezing the counter to nothing.
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val half = maxWidth / 2
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = if (trailing != null) 4.dp else 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                info.text, color = scheme.onBackground.copy(alpha = 0.7f), fontSize = cappedSp(13f), lineHeight = cappedLineHeight(13f),
                modifier = Modifier.weight(1f).padding(end = 8.dp),
            )
            if (info.toggleLabel != null) {
                Text(
                    info.toggleLabel, color = scheme.onBackground.copy(alpha = if (info.toggleEnabled) 1f else 0.35f),
                    fontSize = cappedSp(13f), lineHeight = cappedLineHeight(13f), textAlign = TextAlign.Center,
                    modifier = Modifier.widthIn(max = half)
                        .then(if (tokens.dividers) Modifier.border(1.dp, scheme.outline, MonoShape.medium) else Modifier.clip(MonoShape.medium).background(tokens.secondaryFill(scheme), MonoShape.medium))
                        .clickable(enabled = info.toggleEnabled) { onDismiss(); info.onToggle() }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
            trailing?.invoke()
        }
    }
}

/** A hairline in MONO; MATERIAL has none (the tiles' fills separate things). */
@Composable
private fun Rule(color: Color) {
    if (LocalUiTokens.current.dividers) Box(Modifier.fillMaxWidth().height(1.dp).background(color))
}

// ---------------------------------------------------------------------------------------------------------------
// Grid layout
// ---------------------------------------------------------------------------------------------------------------

/**
 * Places the cells of [rows] (see [MenuPacking]) on [columns] equal columns; a row is as tall as its tallest cell
 * (at least [TILE_ROW_DP], or [COMPACT_ROW_DP] for a compact row). One flat parent (instead of a Row per row) so a cell
 * keeps its state - and can animate - when a drag moves it to another row. [lines]: hairlines between the rows and columns (MONO).
 */
@Composable
private fun PackedGrid(
    rows: List<PackedRow>,
    columns: Int,
    lines: Color?,
    modifier: Modifier = Modifier,
    /** false: a row of SMALL tiles is as tall as any other (the editor needs room for its buttons). */
    compactRows: Boolean = true,
    keyOf: (Int) -> Any,
    cell: @Composable (PlacedTile) -> Unit,
) {
    val cols = columns.coerceAtLeast(1)
    val cells = rows.flatMap { it.cells }
    val horizontal = if (lines != null) (rows.size - 1).coerceAtLeast(0) else 0
    // Vertical hairlines of each row: only on the column borders no (wide) cell of that row reaches across.
    val splits = remember(rows, cols, lines != null) {
        if (lines == null) rows.map { emptyList<Int>() }
        else rows.map { row -> (1 until cols).filter { c -> row.cells.none { it.column < c && it.column + it.span > c } } }
    }
    val vertical = splits.sumOf { it.size }
    Layout(
        content = {
            cells.forEach { p -> key(keyOf(p.index)) { cell(p) } }
            if (lines != null) repeat(horizontal + vertical) { Box(Modifier.background(lines)) }
        },
        modifier = modifier.fillMaxWidth(),
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        fun x(column: Int) = width * column / cols
        val tops = IntArray(rows.size + 1)
        var next = 0
        val heights = IntArray(rows.size)
        rows.forEachIndexed { r, row ->
            var h = (if (row.compact && compactRows) COMPACT_ROW_DP else TILE_ROW_DP).dp.roundToPx()
            row.cells.forEach { c -> h = maxOf(h, measurables[next++].minIntrinsicHeight(x(c.column + c.span) - x(c.column))) }
            heights[r] = h
        }
        // The editor's rows are all as tall as the tallest one, so a drag can tell where any slot is (see MenuDragInsert).
        if (!compactRows) heights.fill(heights.maxOrNull() ?: 0)
        rows.indices.forEach { r -> tops[r + 1] = tops[r] + heights[r] }
        val line = 1.dp.roundToPx().coerceAtLeast(1)
        val placeables = ArrayList<Triple<androidx.compose.ui.layout.Placeable, Int, Int>>(measurables.size)
        next = 0
        rows.forEachIndexed { r, row ->
            row.cells.forEach { c ->
                val w = x(c.column + c.span) - x(c.column)
                placeables += Triple(measurables[next++].measure(androidx.compose.ui.unit.Constraints.fixed(w, heights[r])), x(c.column), tops[r])
            }
        }
        if (lines != null) {
            for (r in 1 until rows.size) placeables += Triple(measurables[next++].measure(androidx.compose.ui.unit.Constraints.fixed(width, line)), 0, tops[r])
            rows.forEachIndexed { r, _ ->
                for (c in splits[r]) placeables += Triple(measurables[next++].measure(androidx.compose.ui.unit.Constraints.fixed(line, heights[r])), x(c), tops[r])
            }
        }
        layout(width, constraints.constrainHeight(tops[rows.size])) { placeables.forEach { (p, px, py) -> p.place(px, py) } }
    }
}

/** The look of a tile's content for its [size]: SMALL = the icon alone, NORMAL = icon above the label, WIDE = icon beside it. */
@Composable
private fun TileFace(
    tile: MenuTile, size: MenuTileSize, color: Color, turn: Float = 0f, modifier: Modifier = Modifier,
    /** false: the caller's tile carries the spoken label (an edit tile), so this face is silent. */
    describe: Boolean = true,
) {
    val label = stringResource(tile.label)
    val icon = Modifier.size(24.dp).graphicsLayer { rotationZ = turn }
    val face = if (describe) modifier else modifier.clearAndSetSemantics {}
    when (size) {
        MenuTileSize.SMALL -> Box(face.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(tile.icon, contentDescription = if (describe) label else null, tint = color, modifier = icon)
        }
        MenuTileSize.WIDE -> Row(
            face.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
        ) {
            Icon(tile.icon, contentDescription = null, tint = color, modifier = icon)
            Text(
                label, color = color, fontSize = cappedSp(13f), maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = cappedSp(16f),
                modifier = Modifier.weight(1f, fill = false).padding(start = 10.dp),
            )
        }
        MenuTileSize.NORMAL -> Column(
            face.fillMaxSize().padding(horizontal = 4.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            Icon(tile.icon, contentDescription = null, tint = color, modifier = icon)
            Text(
                label, color = color, fontSize = cappedSp(11f), textAlign = TextAlign.Center,
                maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = cappedSp(14f), modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

/** Fill of a MATERIAL tile: a faint tone of the text colour on the sheet. */
@Composable
private fun tileFill(): Color {
    val scheme = MaterialTheme.colorScheme
    return lerp(LocalUiTokens.current.surface(scheme), scheme.onBackground, 0.08f)
}

/** The tiles of the normal menu: rows of the packed grid; [modal] staggers them in when the sheet opens. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TileGrid(tiles: List<MenuTile>, columns: Int, onDismiss: () -> Unit, modal: ModalScope?, iconTurn: (MenuTile) -> Float, onLongPress: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val tokens = LocalUiTokens.current
    val rows = remember(tiles, columns) { MenuPacking.pack(tiles.map { it.size }, columns) }
    val fill = tileFill()
    val shape = if (tokens.isMaterial) MonoShape.medium else RectangleShape
    val editLabel = stringResource(R.string.menu_edit)
    PackedGrid(rows, columns, lines = if (tokens.dividers) scheme.outlineVariant else null, keyOf = { tiles[it].id ?: "extra-$it" }) { p ->
        val tile = tiles[p.index]
        val activeFill = accent.fill
        val base = if (tile.active) accent.on else scheme.onBackground
        val color = base.copy(alpha = if (tile.enabled) 1f else 0.35f)
        val stagger = if (modal != null) with(modal) { Modifier.stagger(p.row * 2 + p.column / 2) } else Modifier
        Box(
            Modifier.then(stagger).padding(if (tokens.isMaterial) 3.dp else 0.dp).clip(shape)
                .background(if (tile.active) activeFill else if (tokens.isMaterial) fill else Color.Transparent, shape)
                // A disabled tile is dead: no tap and no long press (the pencil opens the editor).
                .combinedClickable(
                    enabled = tile.enabled,
                    onLongClickLabel = if (tile.id != null) editLabel else null,
                    onClick = { if (!tile.keepOpen) onDismiss(); tile.onClick() },
                    onLongClick = if (tile.id != null) onLongPress else null,
                )
                .semantics { if (!tile.enabled) disabled() }
                .pointerHoverIcon(PointerIcon.Hand),
        ) { TileFace(tile, tile.size, color, iconTurn(tile)) }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// In-place editor
// ---------------------------------------------------------------------------------------------------------------

/** What the drag of one tile needs to know (shared by the tiles of the editor). */
@Stable
private class MenuDrag {
    var id by mutableStateOf<MenuId?>(null)
    var accum by mutableStateOf(Offset.Zero)
    /** Where the dragged tile was laid out (window pixels) when the drag began / is now. */
    var startRoot = Offset.Zero
    var live by mutableStateOf(Offset.Zero)
    /** Laid-out rectangles (window pixels) of all tiles: the dragged one's size and the height of a row. */
    val rects = HashMap<MenuId, Rect>()
    /** The grid of shown tiles: left edge, width, and top edge with the scroll at zero (window pixels). */
    var gridLeft = 0f
    var gridWidth = 0f
    var gridContentTop = 0f
    /** A long press has started a drag since the last touch went down: the tap that ends it must not also act. */
    var pressHeld = false

    /** How far the dragged tile is drawn from where it is laid out: the finger's travel minus the layout's own move. */
    fun translation(): Offset = startRoot + accum - live
}

/**
 * The in-place editor: the same grid with every tile in edit state. Hold a tile and drag to reorder (the others make
 * room and the change is saved when the finger lifts), tap to change the size (normal -> wide -> small), the eye hides
 * the entry (Settings cannot be hidden); hidden entries wait below and a tap brings one back at the end of the menu.
 * MATERIAL: tiles wobble gently; MONO: a dashed outline instead.
 */
@Composable
private fun MenuEditor(
    shown: List<MenuTile>,
    hiddenTiles: List<MenuTile>,
    columns: Int,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
    onDone: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val tokens = LocalUiTokens.current
    val haptic = LocalHapticFeedback.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    val byId = remember(shown) { shown.mapNotNull { t -> t.id?.let { it to t } }.toMap() }
    val shownIds = remember(shown) { shown.mapNotNull { it.id } }
    // The order on screen while a drag is running (and until the saved settings catch up).
    var dragOrder by remember { mutableStateOf<List<MenuId>?>(null) }
    // A stale drag order (an entry hidden or gone meanwhile) is repaired: unknown ids dropped, new ones appended.
    val order = dragOrder?.let { d -> d.filter { it in byId } + shownIds.filter { it !in d } } ?: shownIds
    val drag = remember { MenuDrag() }
    val scrollState = rememberScrollState()
    var viewport by remember { mutableStateOf(Rect.Zero) }
    // While a tile is dragged the scroll area and the grid keep the size they had when the drag started: a reorder that
    // changes the number of rows would otherwise resize the (content-sized) sheet and move the grid under a resting
    // finger, which flips the order back and forth (and could clamp the scroll position).
    var viewportPx by remember { mutableIntStateOf(0) }
    var gridPx by remember { mutableIntStateOf(0) }
    var frozen by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    if (drag.id != null && frozen == null && viewportPx > 0) frozen = viewportPx to gridPx
    if (drag.id == null && frozen != null) frozen = null

    LaunchedEffect(shownIds, dragOrder, drag.id) { if (drag.id == null && dragOrder?.let { it == shownIds || it.toSet() != shownIds.toSet() } == true) dragOrder = null }

    // One wobble for all tiles (a tile uses its sign by position, so neighbours rock against each other).
    val wobble = if (tokens.isMaterial) {
        rememberInfiniteTransition(label = "wobble").animateFloat(
            -1.1f, 1.1f, infiniteRepeatable(tween(150, easing = LinearEasing), RepeatMode.Reverse), label = "wobble",
        )
    } else null

    // While a tile is held: scroll when it nears the top / bottom edge and move it to the slot nearest to it.
    val latestById by rememberUpdatedState(byId)
    val latestShownIds by rememberUpdatedState(shownIds)
    val latestColumns by rememberUpdatedState(columns)
    LaunchedEffect(drag.id) {
        val dragged = drag.id ?: return@LaunchedEffect
        val edge = with(density) { 56.dp.toPx() }
        val maxSpeed = with(density) { 840.dp.toPx() } // px per second, whatever the refresh rate
        // Difference of the two distances: 16 dp = 8 dp past the half-way point between two slots.
        val hysteresis = with(density) { 16.dp.toPx() }
        var last = withFrameNanos { it }
        while (isActive) {
            val now = withFrameNanos { it }
            val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, 0.05f)
            last = now
            val own = drag.rects[dragged] ?: continue
            val center = drag.startRoot + drag.accum + Offset(own.width / 2, own.height / 2)
            if (viewport.height > 0f) {
                val above = viewport.top + edge - center.y
                val below = center.y - (viewport.bottom - edge)
                if (above > 0f) scrollState.scrollBy(-maxSpeed * dt * (above / edge).coerceAtMost(1f))
                else if (below > 0f) scrollState.scrollBy(maxSpeed * dt * (below / edge).coerceAtMost(1f))
            }
            val stored = dragOrder ?: continue
            val current = stored.filter { it in latestById } + latestShownIds.filter { it !in stored }
            val rowHeight = current.maxOfOrNull { drag.rects[it]?.height ?: 0f } ?: continue
            if (drag.gridWidth <= 0f || rowHeight <= 0f) continue
            val next = MenuDragInsert.reordered(
                current, dragged, { latestById[it]?.size ?: MenuTileSize.NORMAL }, latestColumns, drag.gridWidth, rowHeight,
                x = center.x - drag.gridLeft,
                // The finger rests while the list scrolls: the same window point is further down the grid.
                y = MenuDragInsert.toGrid(center.y, drag.gridContentTop, scrollState.value.toFloat()),
                hysteresis = hysteresis,
            )
            if (next == current) continue
            dragOrder = next
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    fun commit() {
        val final = dragOrder
        if (final != null && final != shownIds) onUpdate { MenuEditing.reorder(it, final) }
    }

    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(R.string.menu_edit), color = scheme.onBackground, fontSize = 16.sp, fontWeight = FontWeight.Medium,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        MonoButton(stringResource(R.string.menu_edit_done), onDone, inverted = true, horizontalPadding = 18.dp)
    }
    Column(
        Modifier.heightIn(max = 560.dp)
            .then(frozen?.let { (h, _) -> Modifier.height(with(density) { h.toDp() }) } ?: Modifier)
            .onGloballyPositioned {
                viewport = Rect(it.positionInRoot(), Size(it.size.width.toFloat(), it.size.height.toFloat()))
                viewportPx = it.size.height
            }
            .verticalScroll(scrollState),
    ) {
        Text(
            stringResource(R.string.menu_edit_hint), color = scheme.onBackground.copy(alpha = 0.65f), fontSize = cappedSp(13f),
            lineHeight = cappedLineHeight(13f), modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        )
        val rows = remember(order, byId, columns) { MenuPacking.pack(order.map { byId[it]?.size ?: MenuTileSize.NORMAL }, columns) }
        val gridBounds = Modifier
            .padding(horizontal = EDIT_GRID_INSET_DP.dp)
            .then(frozen?.let { (_, g) -> Modifier.heightIn(min = with(density) { g.toDp() }) } ?: Modifier)
            .onGloballyPositioned { c ->
            if (frozen == null) gridPx = c.size.height
            val pos = c.positionInRoot()
            drag.gridLeft = pos.x
            drag.gridWidth = c.size.width.toFloat()
            drag.gridContentTop = pos.y + scrollState.value
        }
        PackedGrid(rows, columns, lines = null, modifier = gridBounds, compactRows = false, keyOf = { order[it] }) { p ->
            val id = order[p.index]
            val tile = byId[id] ?: return@PackedGrid
            EditTile(
                tile, id, drag, order.indexOf(id), order.size, wobble,
                onResize = { onUpdate { MenuEditing.cycleSize(it, id) } },
                onHide = { onUpdate { MenuEditing.hide(it, id) } },
                onMoveBy = { delta ->
                    val from = order.indexOf(id)
                    val to = (from + delta).coerceIn(0, order.lastIndex)
                    if (from != to) {
                        val moved = order.toMutableList().apply { add(to, removeAt(from)) }
                        dragOrder = moved
                        onUpdate { MenuEditing.reorder(it, moved) }
                    }
                },
                onDragStart = { dragOrder = order; haptic.performHapticFeedback(HapticFeedbackType.LongPress) },
                onDragEnd = { commit() },
            )
        }
        Text(
            stringResource(R.string.menu_edit_hidden), color = scheme.onBackground.copy(alpha = 0.7f), fontSize = cappedSp(13f), fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp),
        )
        if (hiddenTiles.isEmpty()) {
            Text(
                stringResource(R.string.menu_edit_hidden_empty), color = scheme.onBackground.copy(alpha = 0.5f), fontSize = cappedSp(12f),
                lineHeight = cappedLineHeight(12f), modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        } else {
            val hiddenRows = remember(hiddenTiles, columns) { MenuPacking.pack(hiddenTiles.map { MenuTileSize.NORMAL }, columns) }
            PackedGrid(hiddenRows, columns, lines = null, modifier = Modifier.padding(horizontal = EDIT_GRID_INSET_DP.dp), compactRows = false, keyOf = { hiddenTiles[it].id ?: it }) { p ->
                val tile = hiddenTiles[p.index]
                HiddenTile(tile, onRestore = { tile.id?.let { id -> onUpdate { s -> MenuEditing.restore(s, id, order) } } })
            }
        }
        Box(Modifier.padding(16.dp)) {
            MonoButton(stringResource(R.string.editor_restore_defaults), { dragOrder = null; onUpdate { MenuEditing.reset(it) } }, Modifier.fillMaxWidth())
        }
    }
}

/** A tile in edit state: tap = next size, hold + drag = move, the eye = hide. */
@Composable
private fun EditTile(
    tile: MenuTile,
    id: MenuId,
    drag: MenuDrag,
    position: Int,
    count: Int,
    wobble: State<Float>?,
    onResize: () -> Unit,
    onHide: () -> Unit,
    onMoveBy: (Int) -> Unit,
    onDragStart: () -> Unit,
    onDragEnd: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val tokens = LocalUiTokens.current
    val dragging = drag.id == id
    val scope = rememberCoroutineScope()
    val release = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    val shape = if (tokens.isMaterial) MonoShape.medium else RectangleShape
    val fill = tileFill()
    val sizeName = stringResource(
        when (tile.size) { MenuTileSize.SMALL -> R.string.menu_tile_size_small; MenuTileSize.NORMAL -> R.string.menu_tile_size_normal; MenuTileSize.WIDE -> R.string.menu_tile_size_wide },
    )
    val label = stringResource(tile.label)
    val resizeLabel = stringResource(R.string.menu_edit_resize)
    val hideLabel = stringResource(R.string.menu_edit_hide)
    val hideTileLabel = stringResource(R.string.menu_edit_hide_tile, label)
    val earlierLabel = stringResource(R.string.menu_edit_move_earlier)
    val laterLabel = stringResource(R.string.menu_edit_move_later)
    val dashColor = scheme.onBackground.copy(alpha = 0.55f)
    val startDrag by rememberUpdatedState(onDragStart)
    val endDrag by rememberUpdatedState(onDragEnd)
    val resize by rememberUpdatedState(onResize)
    val hide by rememberUpdatedState(onHide)
    // Whatever ends a drag (let go, cancelled, or the tile leaving the composition): the tile lands, the state is clean.
    fun finishDrag() {
        if (drag.id != id) return
        val t = drag.translation()
        scope.launch(start = CoroutineStart.UNDISPATCHED) { release.snapTo(t); release.animateTo(Offset.Zero, spring(0.8f, 500f)) }
        drag.id = null
        endDrag()
    }
    // An entry that disappears in the middle of its drag (a context tile such as Picture in picture) must not leave the drag running.
    DisposableEffect(id) { onDispose { if (drag.id == id) drag.id = null } }
    Box(
        Modifier
            .onGloballyPositioned { c ->
                val pos = c.positionInRoot()
                drag.rects[id] = Rect(pos, Size(c.size.width.toFloat(), c.size.height.toFloat()))
                if (drag.id == id) drag.live = pos
            }
            .animatePlacement(enabled = !dragging)
            .zIndex(if (dragging || release.isRunning) 1f else 0f)
            // A new touch: forget that the last one was a hold (the hold's own release must not count as a tap).
            .pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial); drag.pressHeld = false } }
            .pointerInput(id) {
                detectDragGesturesAfterLongPress(
                    onDragStart = {
                        drag.pressHeld = true
                        drag.startRoot = drag.rects[id]?.topLeft ?: Offset.Zero
                        drag.live = drag.startRoot
                        drag.accum = Offset.Zero
                        drag.id = id
                        startDrag()
                    },
                    onDrag = { change, amount -> change.consume(); drag.accum += amount },
                    onDragEnd = { finishDrag() },
                    onDragCancel = { finishDrag() },
                )
            }
            .graphicsLayer {
                val t = if (dragging) drag.translation() else release.value
                translationX = t.x
                translationY = t.y
                if (dragging) {
                    scaleX = 1.06f; scaleY = 1.06f
                    shadowElevation = 12.dp.toPx()
                    this.shape = shape
                    clip = false
                } else {
                    rotationZ = (wobble?.value ?: 0f) * (if (position % 2 == 0) 1f else -1f)
                }
            },
        propagateMinConstraints = true,
    ) {
        // The tile itself, inset in its cell; the eye sits over the cell's corner, outside the tile's own edges.
        Box(
            Modifier
                .padding(if (tokens.isMaterial) 3.dp else 2.dp)
                .clip(shape).background(if (tokens.isMaterial) fill else scheme.background, shape)
                .then(
                    if (tokens.isMaterial) Modifier else Modifier.drawBehind {
                        drawRect(dashColor, style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 5.dp.toPx()))))
                    },
                )
                // The release of a hold-and-drag that did not move is no tap (the click runs before the drag ends).
                .clickable(role = Role.Button, onClickLabel = resizeLabel, onClick = { if (!drag.pressHeld) resize() })
                .pointerHoverIcon(PointerIcon.Hand)
                .semantics {
                    contentDescription = label
                    stateDescription = sizeName
                    customActions = buildList {
                        add(CustomAccessibilityAction(resizeLabel) { onResize(); true })
                        if (!id.mandatory) add(CustomAccessibilityAction(hideLabel) { onHide(); true })
                        if (position > 0) add(CustomAccessibilityAction(earlierLabel) { onMoveBy(-1); true })
                        if (position < count - 1) add(CustomAccessibilityAction(laterLabel) { onMoveBy(1); true })
                    }
                },
        ) {
            TileFace(tile, tile.size, scheme.onBackground.copy(alpha = if (tile.enabled) 1f else 0.5f), describe = false)
        }
        if (!id.mandatory) {
            // The eye: a small badge in the very corner. Its target stays clear of the tile's centre and icon, so a tap
            // there always resizes; it is below 48 dp, hence also "Hide" among the tile's accessibility actions.
            Box(Modifier.wrapContentSize(Alignment.TopEnd)) {
                Box(
                    Modifier.size(EYE_TARGET_DP.dp)
                        .clickable(role = Role.Button, onClickLabel = hideLabel, onClick = { if (!drag.pressHeld) hide() })
                        .semantics { contentDescription = hideTileLabel },
                    contentAlignment = Alignment.TopEnd,
                ) {
                    Box(
                        Modifier.size(20.dp).clip(CircleShape).background(scheme.background).border(1.dp, scheme.onBackground.copy(alpha = 0.4f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(MenuEditIcons.Eye, contentDescription = null, tint = scheme.onBackground, modifier = Modifier.size(13.dp))
                    }
                }
            }
        }
    }
}

/** A hidden entry: dimmed, with a plus; a tap shows it again. */
@Composable
private fun HiddenTile(tile: MenuTile, onRestore: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val tokens = LocalUiTokens.current
    val shape = if (tokens.isMaterial) MonoShape.medium else RectangleShape
    val showLabel = stringResource(R.string.menu_edit_show)
    val label = stringResource(tile.label)
    Box(
        Modifier.padding(if (tokens.isMaterial) 3.dp else 2.dp).clip(shape)
            .background(if (tokens.isMaterial) tileFill() else scheme.background, shape)
            .then(if (tokens.isMaterial) Modifier else Modifier.border(1.dp, scheme.outlineVariant, shape))
            .clickable(role = Role.Button, onClickLabel = showLabel, onClick = onRestore).pointerHoverIcon(PointerIcon.Hand)
            .semantics { contentDescription = label },
    ) {
        TileFace(tile, MenuTileSize.NORMAL, scheme.onBackground.copy(alpha = 0.5f), describe = false)
        Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(18.dp).clip(CircleShape).background(accent.fill), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Add, contentDescription = null, tint = accent.on, modifier = Modifier.size(14.dp))
        }
    }
}

/**
 * Glides a tile to its new place when the layout moves it (a neighbour was dragged past it) instead of jumping. Not
 * while [enabled] is false (the tile being dragged follows the finger). Must come before any graphicsLayer.
 */
private fun Modifier.animatePlacement(enabled: Boolean): Modifier = composed {
    var target by remember { mutableStateOf<IntOffset?>(null) }
    val anim = remember { Animatable(IntOffset.Zero, IntOffset.VectorConverter) }
    // The first placement is the starting point, not something to fly in from the corner.
    var ready by remember { mutableStateOf(false) }
    LaunchedEffect(target, enabled) {
        val t = target ?: return@LaunchedEffect
        if (!ready || !enabled) anim.snapTo(t) else anim.animateTo(t, spring(dampingRatio = 0.8f, stiffness = 420f))
        ready = true
    }
    this.onPlaced { c -> target = c.positionInParent().round() }.offset {
        val t = target
        if (t != null && ready && enabled) anim.value - t else IntOffset.Zero
    }
}

/** Two small icons (material-icons-extended is not a dependency). */
private object MenuEditIcons {
    val Eye: ImageVector by lazy {
        ImageVector.Builder("Eye", 24.dp, 24.dp, 24f, 24f).apply {
            addPath(
                androidx.compose.ui.graphics.vector.PathParser().parsePathString(
                    "M12,4.5C7,4.5 2.73,7.61 1,12c1.73,4.39 6,7.5 11,7.5s9.27,-3.11 11,-7.5c-1.73,-4.39 -6,-7.5 -11,-7.5zM12,17c-2.76,0 -5,-2.24 -5,-5s2.24,-5 5,-5 5,2.24 5,5 -2.24,5 -5,5zM12,9c-1.66,0 -3,1.34 -3,3s1.34,3 3,3 3,-1.34 3,-3 -1.34,-3 -3,-3z",
                ).toNodes(),
                fill = SolidColor(Color.Black),
            )
        }.build()
    }
}

/** A dropdown at the top bar is narrower than a bottom sheet. */
private const val TOP_SHEET_MAX_DP = 480
