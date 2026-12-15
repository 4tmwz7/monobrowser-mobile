package com.voluene.monobrowser.settings

import com.voluene.monobrowser.settings.MenuTileSize.NORMAL
import com.voluene.monobrowser.settings.MenuTileSize.SMALL
import com.voluene.monobrowser.settings.MenuTileSize.WIDE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MenuPackingTest {
    private fun sizes(n: Int, size: MenuTileSize = NORMAL) = List(n) { size }
    private fun rowSpans(rows: List<PackedRow>) = rows.map { r -> r.cells.map { it.span } }

    @Test fun normalTilesFillRowsLeftToRight() {
        val rows = MenuPacking.pack(sizes(6), 4)
        assertEquals(listOf(listOf(1, 1, 1, 1), listOf(1, 1)), rowSpans(rows))
        assertEquals(listOf(0, 1, 2, 3), rows[0].cells.map { it.column })
        assertEquals(listOf(4, 5), rows[1].cells.map { it.index })
        assertTrue(rows.none { it.compact })
    }

    @Test fun wideTakesTwoColumnsAndAMisfitStartsTheNextRow() {
        val rows = MenuPacking.pack(listOf(NORMAL, NORMAL, NORMAL, WIDE, NORMAL), 4)
        assertEquals(listOf(listOf(1, 1, 1), listOf(2, 1)), rowSpans(rows))
        assertEquals(3, rows[1].cells[0].index)
        assertEquals(0, rows[1].cells[0].column)
        assertEquals(1, rows[1].cells[1].row)
    }

    @Test fun wideOnASingleColumnGridIsOneColumn() {
        assertEquals(1, MenuPacking.span(WIDE, 1))
        assertEquals(listOf(listOf(1), listOf(1)), rowSpans(MenuPacking.pack(listOf(WIDE, NORMAL), 1)))
    }

    @Test fun aRunOfSmallTilesSharesCompactRows() {
        val rows = MenuPacking.pack(sizes(6, SMALL), 4)
        assertEquals(2, rows.size)
        assertTrue(rows.all { it.compact })
        assertEquals(2, MenuPacking.heightUnits(rows))
    }

    @Test fun aSmallTileNextToANormalOneStaysInATallRow() {
        val rows = MenuPacking.pack(listOf(SMALL, SMALL, NORMAL, NORMAL, SMALL), 4)
        assertEquals(2, rows.size)
        assertFalse(rows[0].compact)
        assertTrue(rows[1].compact)
        assertEquals(3, MenuPacking.heightUnits(rows))
    }

    @Test fun orderIsNeverChanged() {
        val s = listOf(WIDE, NORMAL, WIDE, WIDE, SMALL, NORMAL, WIDE)
        val flat = MenuPacking.pack(s, 3).flatMap { it.cells }.map { it.index }
        assertEquals(s.indices.toList(), flat)
    }

    @Test fun emptyListHasNoRows() {
        assertTrue(MenuPacking.pack(emptyList(), 4).isEmpty())
        assertEquals(MenuSplit(0, false), MenuPacking.split(emptyList(), 4))
    }

    @Test fun defaultSizesKeepTheOriginalTwoRowsAndMore() {
        for (columns in 4..6) {
            // 2 * columns tiles fit without "More".
            assertEquals(MenuSplit(2 * columns, false), MenuPacking.split(sizes(2 * columns), columns))
            // One more: 2 * columns - 1 tiles and "More".
            assertEquals(MenuSplit(2 * columns - 1, true), MenuPacking.split(sizes(2 * columns + 1), columns))
            assertEquals(MenuSplit(2 * columns - 1, true), MenuPacking.split(sizes(24), columns))
        }
    }

    @Test fun wideTilesUseUpTheBudget() {
        // 4 columns: [W W][N] / [W W][N] fills the two rows; no further tile fits next to "More".
        val s = listOf(WIDE, WIDE, NORMAL, NORMAL, WIDE, NORMAL, NORMAL, NORMAL)
        val split = MenuPacking.split(s, 4)
        assertTrue(split.folds)
        val head = s.take(split.head) + NORMAL
        assertTrue(MenuPacking.heightUnits(MenuPacking.pack(head, 4)) <= MenuPacking.HEAD_BUDGET_UNITS)
        // Longest: one more tile would not fit.
        assertTrue(MenuPacking.heightUnits(MenuPacking.pack(s.take(split.head + 1) + NORMAL, 4)) > MenuPacking.HEAD_BUDGET_UNITS)
    }

    @Test fun smallTilesLetMoreTilesInFront() {
        val withSmall = MenuPacking.split(sizes(20, SMALL), 4)
        val normal = MenuPacking.split(sizes(20), 4)
        assertTrue(withSmall.head > normal.head)
        assertTrue(withSmall.folds)
    }

    @Test fun pinnedTileIsAlwaysInFrontOfMore() {
        val s = sizes(20, WIDE)
        val plain = MenuPacking.split(s, 4)
        assertTrue(plain.head < 12)
        val pinned = MenuPacking.split(s, 4, pinnedIndex = 12)
        assertEquals(MenuSplit(13, true), pinned)
        // Pinned tile is the last one: nothing to fold.
        assertEquals(MenuSplit(20, false), MenuPacking.split(s, 4, pinnedIndex = 19))
    }

    @Test fun headIsAtLeastOneTile() {
        assertEquals(MenuSplit(1, true), MenuPacking.split(sizes(20, WIDE), 1))
    }
}
