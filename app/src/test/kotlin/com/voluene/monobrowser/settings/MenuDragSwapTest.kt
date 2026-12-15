package com.voluene.monobrowser.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MenuDragSwapTest {
    private fun box(l: Float, t: Float, r: Float, b: Float) = DragBox(l, t, r, b)

    // Row of [W0 (0..200), N1 (200..300), N2 (300..400)], 80 tall.
    private val wideFirst = mapOf("W0" to box(0f, 0f, 200f, 80f), "N1" to box(200f, 0f, 300f, 80f), "N2" to box(300f, 0f, 400f, 80f))
    private val order = listOf("W0", "N1", "N2")

    @Test fun noSwapWhileTheCentreIsOverTheTilesOwnBox() {
        assertNull(MenuDragSwap.target(order, "N1", 250f, 40f, wideFirst, null, 20f))
    }

    @Test fun swapsWithTheTileUnderTheCentre() {
        assertEquals("N2", MenuDragSwap.target(order, "N1", 350f, 40f, wideFirst, null, 20f))
        assertEquals("W0", MenuDragSwap.target(order, "N1", 150f, 40f, wideFirst, null, 20f))
    }

    @Test fun noSecondSwapWithoutFingerMovement() {
        // N1 was dragged onto W0 at x = 150; the layout then slid another tile under the same point.
        val after = mapOf("N1" to box(0f, 0f, 100f, 80f), "W0" to box(100f, 0f, 300f, 80f), "N2" to box(300f, 0f, 400f, 80f))
        val swapAt = DragPoint(150f, 40f)
        assertNull(MenuDragSwap.target(listOf("N1", "W0", "N2"), "N1", 150f, 40f, after, swapAt, 20f))
        assertNull(MenuDragSwap.target(listOf("N1", "W0", "N2"), "N1", 160f, 40f, after, swapAt, 20f))
    }

    @Test fun theWayBackOverAWideTileOpensOnceTheFingerMoved() {
        val after = mapOf("N1" to box(0f, 0f, 100f, 80f), "W0" to box(100f, 0f, 300f, 80f), "N2" to box(300f, 0f, 400f, 80f))
        // Finger back to the right, still over W0 (whose box now spans 100..300): swaps back.
        assertEquals("W0", MenuDragSwap.target(listOf("N1", "W0", "N2"), "N1", 250f, 40f, after, DragPoint(150f, 40f), 20f))
    }

    @Test fun cascadeFromAWrappingWideTileIsHeldBackUntilTheFingerMoves() {
        // W3 dragged right onto N4 at (250, 120); after the swap N5 slides under that point.
        val swapAt = DragPoint(250f, 120f)
        val after = mapOf("W3" to box(0f, 80f, 200f, 160f), "N5" to box(200f, 80f, 300f, 160f), "N4" to box(300f, 0f, 400f, 80f))
        assertNull(MenuDragSwap.target(listOf("N4", "W3", "N5"), "W3", 250f, 120f, after, swapAt, 20f))
        assertEquals("N5", MenuDragSwap.target(listOf("N4", "W3", "N5"), "W3", 275f, 120f, after, swapAt, 20f))
    }

    @Test fun movedPutsTheDraggedTileInTheTargetsSlot() {
        assertEquals(listOf("a", "c", "d", "b"), MenuDragSwap.moved(listOf("a", "b", "c", "d"), "b", "d"))
        assertEquals(listOf("a", "d", "b", "c"), MenuDragSwap.moved(listOf("a", "b", "c", "d"), "d", "b"))
        assertEquals(listOf("a", "b"), MenuDragSwap.moved(listOf("a", "b"), "a", "missing"))
    }
}
