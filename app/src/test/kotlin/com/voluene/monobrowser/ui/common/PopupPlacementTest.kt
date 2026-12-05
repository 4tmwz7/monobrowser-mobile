package com.voluene.monobrowser.ui.common

import org.junit.Assert.assertEquals
import org.junit.Test

class PopupPlacementTest {
    @Test fun menuAtThePointer() {
        assertEquals(PopupOrigin(100, 200), PopupPlacement.atPoint(100, 200, 200, 300, 1920, 1080, 8))
    }

    @Test fun menuFlipsAtTheRightAndBottomEdges() {
        assertEquals(PopupOrigin(1800 - 200, 200), PopupPlacement.atPoint(1800, 200, 200, 300, 1920, 1080, 8))
        assertEquals(PopupOrigin(100, 900 - 300), PopupPlacement.atPoint(100, 900, 200, 300, 1920, 1080, 8))
    }

    @Test fun menuNeverLeavesTheWindow() {
        // Taller than the window: pinned to the top margin.
        assertEquals(PopupOrigin(8, 8), PopupPlacement.atPoint(5, 5, 200, 2000, 1920, 1080, 8))
        // A point past the edge still lands inside.
        assertEquals(PopupOrigin(1920 - 8 - 200, 1080 - 8 - 300), PopupPlacement.atPoint(5000, 5000, 200, 300, 1920, 1080, 8))
    }

    @Test fun belowAnElement() {
        assertEquals(PopupOrigin(300, 44), PopupPlacement.below(300, 8, 40, 200, 100, 1920, 1080, 8, 4))
    }

    @Test fun aboveWhenThereIsNoRoomBelow() {
        assertEquals(PopupOrigin(300, 1000 - 4 - 100), PopupPlacement.below(300, 1000, 1040, 200, 100, 1920, 1080, 8, 4))
    }

    @Test fun belowStaysInsideAtTheRightEdge() {
        assertEquals(PopupOrigin(1920 - 8 - 200, 44), PopupPlacement.below(1900, 8, 40, 200, 100, 1920, 1080, 8, 4))
    }

    @Test fun besideAnElement() {
        assertEquals(PopupOrigin(244, 100), PopupPlacement.beside(0, 100, 240, 200, 50, 1920, 1080, 8, 4))
        assertEquals(PopupOrigin(1700 - 4 - 200, 100), PopupPlacement.beside(1700, 100, 1800, 200, 50, 1920, 1080, 8, 4))
    }
}
