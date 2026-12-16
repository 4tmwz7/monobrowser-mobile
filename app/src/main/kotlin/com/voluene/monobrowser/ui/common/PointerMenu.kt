package com.voluene.monobrowser.ui.common

import com.voluene.monobrowser.ui.theme.MonoShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.voluene.monobrowser.ui.browser.MenuEntry
import com.voluene.monobrowser.ui.theme.accent

/** Pure logic of the pointer menu's keyboard navigation. */
object PointerMenuKeys {
    /** The row [delta] steps from [selected], skipping disabled rows and wrapping around; -1 when nothing can be selected. */
    fun move(selected: Int, delta: Int, enabled: List<Boolean>): Int {
        if (enabled.none { it }) return -1
        var index = selected.coerceIn(-1, enabled.lastIndex)
        repeat(enabled.size) {
            index = ((index + delta) % enabled.size + enabled.size) % enabled.size
            if (enabled[index]) return index
        }
        return -1
    }

    /** The row selected when the menu opens: the first enabled one. */
    fun first(enabled: List<Boolean>): Int = enabled.indexOfFirst { it }
}

/** Where a [PointerMenu] opens (window pixels): at a point (a right click) or under an element (a tab of the strip). */
sealed interface PointerAnchor {
    data class Point(val x: Int, val y: Int) : PointerAnchor
    data class Below(val left: Int, val top: Int, val bottom: Int) : PointerAnchor
}

/**
 * A compact context menu at the pointer (DeX, tablets with a mouse): monochrome and rectangular, keyboard navigable
 * (arrows, Home / End, Enter, Escape) with the row under the mouse highlighted too. Closes on a click outside; an entry
 * closes it and then runs. The entries are the same [MenuEntry] the bottom sheets take.
 */
@Composable
fun PointerMenu(entries: List<MenuEntry>, anchor: PointerAnchor, onDismiss: () -> Unit, header: String? = null) {
    val scheme = MaterialTheme.colorScheme
    val density = androidx.compose.ui.platform.LocalDensity.current
    val margin = with(density) { 8.dp.roundToPx() }
    // The highlight is keyed by which rows are enabled, not by the list: callers rebuild their entries (new click lambdas,
    // equal rows) on every recomposition, which must not send the selection back to the first row.
    val enabled = entries.map { it.enabled }
    var selected by remember(enabled) { mutableIntStateOf(PointerMenuKeys.first(enabled)) }
    val focus = remember { FocusRequester() }
    val dismiss by rememberUpdatedState(onDismiss)
    val provider = remember(anchor, margin) {
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
                val origin = when (anchor) {
                    is PointerAnchor.Point -> PopupPlacement.atPoint(anchor.x, anchor.y, popupContentSize.width, popupContentSize.height, windowSize.width, windowSize.height, margin)
                    is PointerAnchor.Below -> PopupPlacement.below(anchor.left, anchor.top, anchor.bottom, popupContentSize.width, popupContentSize.height, windowSize.width, windowSize.height, margin, 0)
                }
                return IntOffset(origin.x, origin.y)
            }
        }
    }
    fun run(index: Int) {
        val entry = entries.getOrNull(index)?.takeIf { it.enabled } ?: return
        dismiss()
        entry.onClick()
    }
    Popup(popupPositionProvider = provider, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
        Column(
            Modifier.width(IntrinsicSize.Max).widthIn(min = 200.dp, max = 340.dp)
                .clip(MonoShape.small).background(scheme.background).border(1.dp, scheme.onBackground, MonoShape.small)
                .focusRequester(focus).focusable()
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent event.key in HANDLED_KEYS
                    when (event.key) {
                        Key.DirectionDown -> { selected = PointerMenuKeys.move(selected, 1, enabled); true }
                        Key.DirectionUp -> { selected = PointerMenuKeys.move(selected, -1, enabled); true }
                        Key.MoveHome -> { selected = PointerMenuKeys.move(-1, 1, enabled); true }
                        Key.MoveEnd -> { selected = PointerMenuKeys.move(0, -1, enabled); true }
                        Key.Enter, Key.NumPadEnter, Key.Spacebar -> { run(selected); true }
                        Key.Escape -> { dismiss(); true }
                        else -> false
                    }
                },
        ) {
            if (header != null) {
                Text(
                    header, color = scheme.onBackground.copy(alpha = 0.6f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                )
                Box(Modifier.fillMaxWidth().padding(bottom = 0.dp).heightIn(min = 1.dp).background(scheme.outlineVariant))
            }
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                entries.forEachIndexed { index, entry ->
                    val source = remember { MutableInteractionSource() }
                    val hovered by source.collectIsHoveredAsState()
                    LaunchedEffect(hovered) { if (hovered && entry.enabled) selected = index }
                    val on = index == selected && entry.enabled
                    val fg = if (on) accent.on else scheme.onBackground.copy(alpha = if (entry.enabled) 1f else 0.35f)
                    Column(
                        Modifier.fillMaxWidth().background(if (on) accent.fill else scheme.background)
                            .hoverable(source).clickable(enabled = entry.enabled) { run(index) }.handCursor(entry.enabled)
                            .padding(horizontal = 12.dp, vertical = if (entry.subtitle != null) 6.dp else 8.dp),
                    ) {
                        Text(
                            entry.text ?: stringResource(entry.label, *entry.args.toTypedArray()), color = fg, fontSize = 14.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (entry.current) FontWeight.Bold else null,
                        )
                        entry.subtitle?.let { Text(it, color = fg.copy(alpha = 0.7f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                }
            }
        }
    }
}

private val HANDLED_KEYS = setOf(Key.DirectionDown, Key.DirectionUp, Key.MoveHome, Key.MoveEnd, Key.Enter, Key.NumPadEnter, Key.Spacebar, Key.Escape)
