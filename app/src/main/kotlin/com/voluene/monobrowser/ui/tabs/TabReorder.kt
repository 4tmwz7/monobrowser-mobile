package com.voluene.monobrowser.ui.tabs

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput

/**
 * Long-press drag to reorder the tab grid. The finger's position is kept in the grid's viewport coordinates
 * ([pointer]): the item under the finger moves to new slots while it is dragged, so its own coordinates are no use.
 * [pointer] changes on every move but is only read in a graphics layer (and by the auto-scroll loop): no recomposition
 * per step. [id] / [moved] change once per gesture.
 */
class TabDragState {
    /** The tab held after a long press (null = no gesture). */
    var id by mutableStateOf<Long?>(null)
    /** The finger moved after the long press: a reorder (otherwise the release opens the tab's menu). */
    var moved by mutableStateOf(false)
    var pointer by mutableStateOf(Offset.Zero)
    /** Where the card was grabbed, in the card's own coordinates. */
    var grab = Offset.Zero
    /** Auto-scroll speed at the grid's edges in px/s (negative = up); 0 = none. */
    var autoScroll by mutableFloatStateOf(0f)

    /** Translation of the dragged card so that it stays under the finger wherever its slot is now. */
    fun translation(grid: LazyGridState, tabId: Long): Offset {
        if (id != tabId || !moved) return Offset.Zero
        val slot = itemOffset(grid, tabId) ?: return Offset.Zero
        return pointer - grab - slot
    }

    companion object {
        fun itemOffset(grid: LazyGridState, tabId: Long): Offset? =
            grid.layoutInfo.visibleItemsInfo.firstOrNull { it.key == tabId }?.let { Offset(it.offset.x.toFloat(), it.offset.y.toFloat()) }

        /** The tab whose card is under [point] (viewport coordinates), other than [except]. */
        fun tabAt(grid: LazyGridState, point: Offset, except: Long): Long? =
            grid.layoutInfo.visibleItemsInfo.firstOrNull { info ->
                info.key != except && Rect(
                    Offset(info.offset.x.toFloat(), info.offset.y.toFloat()),
                    androidx.compose.ui.geometry.Size(info.size.width.toFloat(), info.size.height.toFloat()),
                ).contains(point)
            }?.key as? Long
    }
}

/**
 * The gesture of a tab card: a long press either opens the menu (released without moving) or starts a drag. During the
 * drag every change is consumed in the Initial pass, so neither the card's click, the swipe-to-close nor the grid's own
 * scrolling react to it. [canReorder] false (a filtered list): the long press only opens the menu.
 */
fun Modifier.tabReorderGesture(
    tabId: Long,
    grid: LazyGridState,
    state: TabDragState,
    canReorder: () -> Boolean,
    onLongPress: () -> Unit,
    onMenu: () -> Unit,
    onPointer: (Offset) -> Unit,
    onDragEnd: () -> Unit,
): Modifier = pointerInput(tabId) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val long = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
        onLongPress()
        val startSlot = TabDragState.itemOffset(grid, tabId) ?: Offset.Zero
        val start = startSlot + long.position
        state.id = tabId
        state.grab = long.position
        state.pointer = start
        state.moved = false
        var finished = false
        try {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == long.id } ?: break
                if (change.changedToUpIgnoreConsumed()) {
                    change.consume()
                    finished = true
                    break
                }
                val slot = TabDragState.itemOffset(grid, tabId)
                if (slot != null) {
                    val p = slot + change.position
                    if (!state.moved && canReorder() && (p - start).getDistance() > viewConfiguration.touchSlop) state.moved = true
                    if (state.moved) {
                        state.pointer = p
                        onPointer(p)
                    }
                }
                event.changes.forEach { it.consume() }
            }
        } finally {
            val moved = state.moved
            state.id = null
            state.moved = false
            state.autoScroll = 0f
            if (moved) onDragEnd() else if (finished) onMenu()
        }
    }
}
