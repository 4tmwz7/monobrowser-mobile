package com.voluene.monobrowser.ui.common

import org.junit.Assert.assertEquals
import org.junit.Test

class PointerMenuKeysTest {
    private val rows = listOf(true, false, true, true)

    @Test fun firstEnabledRow() {
        assertEquals(0, PointerMenuKeys.first(rows))
        assertEquals(1, PointerMenuKeys.first(listOf(false, true)))
        assertEquals(-1, PointerMenuKeys.first(listOf(false)))
    }

    @Test fun arrowsSkipDisabledRowsAndWrap() {
        assertEquals(2, PointerMenuKeys.move(0, 1, rows))
        assertEquals(3, PointerMenuKeys.move(2, 1, rows))
        assertEquals(0, PointerMenuKeys.move(3, 1, rows))
        assertEquals(3, PointerMenuKeys.move(0, -1, rows))
        assertEquals(0, PointerMenuKeys.move(2, -1, rows))
    }

    @Test fun homeAndEnd() {
        assertEquals(0, PointerMenuKeys.move(-1, 1, rows))
        assertEquals(3, PointerMenuKeys.move(0, -1, rows))
    }

    @Test fun nothingToSelect() {
        assertEquals(-1, PointerMenuKeys.move(0, 1, listOf(false, false)))
        assertEquals(-1, PointerMenuKeys.move(0, 1, emptyList()))
    }
}
