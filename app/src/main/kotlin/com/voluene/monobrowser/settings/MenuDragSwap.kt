package com.voluene.monobrowser.settings

import kotlin.math.hypot

/** An axis-aligned box (window pixels) of one tile as it is laid out. */
data class DragBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun contains(x: Float, y: Float): Boolean = x >= left && x < right && y >= top && y < bottom
}

/** A point of the dragged tile's centre (window pixels). */
data class DragPoint(val x: Float, val y: Float)

/**
 * When the tile held in the menu editor swaps places with the one under it. Pure, unit-tested.
 *
 * After a swap the layout moves tiles (a WIDE tile wraps to another row, a row changes height) and may slide another
 * tile under the motionless finger. So the next swap is only allowed once the finger has travelled at least
 * `minTravel` from where the last swap happened: no cascade of jumps without movement, and no "locked" tile either
 * (the way back over the tile just swapped with is open as soon as the finger moves).
 */
object MenuDragSwap {
    /** The tile (not [dragged]) whose box holds the dragged tile's centre ([x], [y]) and may be swapped with now, or null. */
    fun <K> target(
        order: List<K>,
        dragged: K,
        x: Float,
        y: Float,
        boxes: Map<K, DragBox>,
        lastSwapAt: DragPoint?,
        minTravel: Float,
    ): K? {
        if (lastSwapAt != null && hypot(x - lastSwapAt.x, y - lastSwapAt.y) < minTravel) return null
        if (boxes[dragged]?.contains(x, y) == true) return null
        return order.firstOrNull { it != dragged && boxes[it]?.contains(x, y) == true }
    }

    /** [order] with [dragged] taken out and put in the slot [target] had. */
    fun <K> moved(order: List<K>, dragged: K, target: K): List<K> {
        val from = order.indexOf(dragged)
        val to = order.indexOf(target)
        if (from < 0 || to < 0 || from == to) return order
        return order.toMutableList().apply { removeAt(from); add(to, dragged) }
    }
}
