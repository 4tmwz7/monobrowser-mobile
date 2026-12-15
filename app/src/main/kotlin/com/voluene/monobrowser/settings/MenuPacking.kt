package com.voluene.monobrowser.settings

/** A tile placed in the grid: [index] into the packed list, at [row] / [column], taking [span] columns. */
data class PlacedTile(val index: Int, val row: Int, val column: Int, val span: Int)

/** One row of the grid; [compact] rows hold only SMALL tiles and are half as tall as the others. */
data class PackedRow(val cells: List<PlacedTile>, val compact: Boolean)

/** How the grid is cut into the part shown at once and the part behind "More". [head] = tiles before "More". */
data class MenuSplit(val head: Int, val folds: Boolean)

/**
 * Lays the main menu's tiles out on a grid of [columns] columns. Pure, unit-tested.
 *
 * Rules (the order of the tiles is never changed, so dragging in the editor means what it shows):
 * - NORMAL and SMALL take one column, WIDE takes two (one on a one-column grid).
 * - Tiles are placed left to right; a tile that does not fit in what is left of the row starts the next one
 *   (the rest of the row stays empty - a WIDE tile is not moved ahead of the others).
 * - A row is *compact* (half height, icon only) when every tile in it is SMALL, so a run of SMALL tiles shares
 *   low rows; a SMALL tile next to a NORMAL one lives in a normal-height row (icon only, centred).
 */
object MenuPacking {
    /** Height budget of what is shown before "More", in [heightUnits]: two normal rows (the original two rows of tiles). */
    const val HEAD_BUDGET_UNITS = 4

    fun span(size: MenuTileSize, columns: Int): Int = if (size == MenuTileSize.WIDE) minOf(2, columns.coerceAtLeast(1)) else 1

    fun pack(sizes: List<MenuTileSize>, columns: Int): List<PackedRow> {
        val cols = columns.coerceAtLeast(1)
        val rows = ArrayList<PackedRow>()
        var current = ArrayList<PlacedTile>()
        var used = 0
        fun flush() {
            if (current.isNotEmpty()) {
                val compact = current.all { sizes[it.index] == MenuTileSize.SMALL }
                rows += PackedRow(current, compact)
                current = ArrayList()
                used = 0
            }
        }
        sizes.forEachIndexed { index, size ->
            val span = span(size, cols)
            if (used + span > cols) flush()
            current += PlacedTile(index, rows.size, used, span)
            used += span
        }
        flush()
        return rows
    }

    /** Height of [rows] in units: a normal row is 2, a compact row 1. */
    fun heightUnits(rows: List<PackedRow>): Int = rows.sumOf { if (it.compact) 1 else 2 }

    /**
     * Decides how many tiles come before "More". Everything fits in [HEAD_BUDGET_UNITS] -> no "More" at all.
     * Otherwise the longest prefix that still fits together with the "More" tile (a NORMAL one) is shown, but never
     * fewer than up to and including the tile at [pinnedIndex] (Settings must stay reachable) - that may exceed the budget.
     * With default sizes this is the original behaviour: `2 * columns` tiles fit, else `2 * columns - 1` and "More".
     */
    fun split(sizes: List<MenuTileSize>, columns: Int, pinnedIndex: Int? = null): MenuSplit {
        val n = sizes.size
        if (heightUnits(pack(sizes, columns)) <= HEAD_BUDGET_UNITS) return MenuSplit(n, folds = false)
        var head = 1
        for (k in n - 1 downTo 1) {
            if (heightUnits(pack(sizes.take(k) + MenuTileSize.NORMAL, columns)) <= HEAD_BUDGET_UNITS) { head = k; break }
        }
        if (pinnedIndex != null && pinnedIndex in 0 until n) head = maxOf(head, pinnedIndex + 1)
        return if (head >= n) MenuSplit(n, folds = false) else MenuSplit(head, folds = true)
    }
}
