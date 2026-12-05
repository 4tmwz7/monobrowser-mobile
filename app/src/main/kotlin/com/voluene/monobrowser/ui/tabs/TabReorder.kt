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
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import com.voluene.monobrowser.ui.common.isExtraMouseButtonPress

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
    fun translation(grid: LazyGridState, tabId: Long): Offset = translation(itemOffset(grid, tabId), tabId)

    /** The same for any layout: [slot] is where the dragged tab's own slot lies now (null = not on screen). */
    fun translation(slot: Offset?, tabId: Long): Offset {
        if (id != tabId || !moved) return Offset.Zero
        return pointer - grab - (slot ?: return Offset.Zero)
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
 * [androidx.compose.foundation.gestures.detectHorizontalDragGestures] for touch and pen only: a mouse press never starts
 * it (a mouse drags a tab card to reorder it, see [tabReorderGesture]), and neither does a press already taken by a
 * right / middle click.
 */
suspend fun PointerInputScope.detectTouchHorizontalDrag(
    onDragStart: (Offset) -> Unit = {},
    onDragEnd: () -> Unit = {},
    onDragCancel: () -> Unit = {},
    onHorizontalDrag: (change: PointerInputChange, dragAmount: Float) -> Unit,
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        if (down.type == PointerType.Mouse) return@awaitEachGesture
        var overSlop = 0f
        val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, over ->
            change.consume()
            overSlop = over
        } ?: return@awaitEachGesture
        onDragStart(drag.position)
        onHorizontalDrag(drag, overSlop)
        if (horizontalDrag(drag.id) { onHorizontalDrag(it, it.positionChange().x); it.consume() }) onDragEnd() else onDragCancel()
    }
}

/** A mouse button went down on a card: waits until the pointer has moved past the touch slop (a drag) or is released. */
private suspend fun AwaitPointerEventScope.awaitMouseDrag(down: PointerInputChange): PointerInputChange? {
    while (true) {
        val event = awaitPointerEvent()
        val change = event.changes.firstOrNull { it.id == down.id } ?: return null
        if (change.isConsumed || change.changedToUpIgnoreConsumed()) return null
        if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) return change
    }
}

/**
 * The gesture of a tab card: a long press either opens the menu (released without moving) or starts a drag; with a
 * mouse the left button drags at once (no long press, no menu on release; right click has its own menu). During the
 * drag every change is consumed in the Initial pass, so neither the card's click, the swipe-to-close nor the grid's own
 * scrolling react to it. [canReorder] false (a filtered list): the long press only opens the menu. [slotOf] is where
 * a tab's slot lies in the list's viewport (a grid, or the tab strip's row / column): the pointer is tracked there.
 */
fun Modifier.tabReorderGesture(
    tabId: Long,
    slotOf: (Long) -> Offset?,
    state: TabDragState,
    canReorder: () -> Boolean,
    onLongPress: () -> Unit,
    onMenu: () -> Unit,
    onPointer: (Offset) -> Unit,
    onDragEnd: () -> Unit,
): Modifier = pointerInput(tabId) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        if (isExtraMouseButtonPress(down)) return@awaitEachGesture // a right / middle click (the card's mouseButtons)
        val mouse = down.type == PointerType.Mouse
        val long = (if (mouse) awaitMouseDrag(down) else awaitLongPressOrCancellation(down.id)) ?: return@awaitEachGesture
        if (!mouse) onLongPress()
        val grab = if (mouse) down.position else long.position
        val startSlot = slotOf(tabId) ?: Offset.Zero
        val start = startSlot + grab
        state.id = tabId
        state.grab = grab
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
                val slot = slotOf(tabId)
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
            if (moved) onDragEnd() else if (finished && !mouse) onMenu()
        }
    }
}
