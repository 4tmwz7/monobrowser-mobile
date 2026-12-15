package com.voluene.monobrowser.settings

import kotlin.math.hypot

/** A point in the packed grid's own coordinates (pixels from its top-left corner). */
data class GridPoint(val x: Float, val y: Float)

/**
 * Where the tile held in the menu editor goes: an *insertion index* among the other tiles. Pure, unit-tested.
 *
 * Every index has one landing slot: where the grid's own packing ([MenuPacking]) would put the dragged tile if it were
 * inserted there. The answer is the index whose slot centre is nearest to the dragged tile's centre. The slots do not
 * depend on where the tile sits at the moment, so a WIDE neighbour cannot make it jump back and forth under a finger
 * that keeps moving one way, and a tile that is only held (its centre on its own slot) stays where it is. Another
 * slot has to be nearer by more than `hysteresis` px, so that resting half-way between two does not flicker.
 */
object MenuDragInsert {
    /** Centre of a tile of size [dragged] inserted before `others[index]`, on a grid [gridWidth] wide with rows [rowHeight] tall. */
    fun slot(others: List<MenuTileSize>, dragged: MenuTileSize, index: Int, columns: Int, gridWidth: Float, rowHeight: Float): GridPoint {
        val cols = columns.coerceAtLeast(1)
        val at = index.coerceIn(0, others.size)
        val sizes = others.toMutableList().apply { add(at, dragged) }
        MenuPacking.pack(sizes, cols).forEachIndexed { r, row ->
            row.cells.firstOrNull { it.index == at }?.let { c ->
                return GridPoint(gridWidth * (2 * c.column + c.span) / (2f * cols), (r + 0.5f) * rowHeight)
            }
        }
        error("tile $at is not placed")
    }

    /**
     * [order] with [dragged] in the place its centre ([x], [y], in the grid's coordinates, see [toGrid]) asks for; the
     * same list when nothing changes.
     */
    fun <K> reordered(
        order: List<K>,
        dragged: K,
        sizeOf: (K) -> MenuTileSize,
        columns: Int,
        gridWidth: Float,
        rowHeight: Float,
        x: Float,
        y: Float,
        hysteresis: Float,
    ): List<K> {
        val from = order.indexOf(dragged)
        if (from < 0) return order
        val others = order.filter { it != dragged }
        val sizes = others.map(sizeOf)
        val size = sizeOf(dragged)
        val distances = FloatArray(others.size + 1) { i ->
            val c = slot(sizes, size, i, columns, gridWidth, rowHeight)
            hypot(c.x - x, c.y - y)
        }
        val nearest = distances.min()
        if (distances[from] - nearest <= hysteresis) return order
        // Two indices can share a slot (a WIDE tile wraps either way): the later one leaves no hole in the row above.
        val to = distances.indexOfLast { it == nearest }
        return others.toMutableList().apply { add(to, dragged) }
    }

    /**
     * A window coordinate in the grid's: the grid's top edge in the scrolled content is [contentTop] (window
     * coordinate with the scroll at zero) and the content has scrolled by [scroll], so a motionless finger moves
     * over the grid while it scrolls.
     */
    fun toGrid(window: Float, contentTop: Float, scroll: Float): Float = window - (contentTop - scroll)
}
