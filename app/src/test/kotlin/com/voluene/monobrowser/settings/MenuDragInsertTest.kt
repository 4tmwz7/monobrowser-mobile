package com.voluene.monobrowser.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class MenuDragInsertTest {
    private val n = MenuTileSize.NORMAL
    private val w = MenuTileSize.WIDE
    private val hys = 8f
    private fun sizeOf(id: String) = if (id.startsWith("W")) w else n
    private fun reorder(order: List<String>, dragged: String, x: Float, y: Float = 40f) =
        MenuDragInsert.reordered(order, dragged, ::sizeOf, 4, 400f, 80f, x, y, hys)

    // [W0 (0..200), N1 (200..300), N2 (300..400)], 4 columns of 100, rows 80 tall.
    private val wideFirst = listOf("W0", "N1", "N2")

    @Test fun slotsFollowThePacking() {
        val others = listOf(n, n, n, n)
        fun slot(i: Int) = MenuDragInsert.slot(others, w, i, 4, 400f, 80f)
        assertEquals(GridPoint(100f, 40f), slot(0))
        assertEquals(GridPoint(300f, 40f), slot(2))
        assertEquals(GridPoint(100f, 120f), slot(3)) // does not fit after three tiles: wraps
        assertEquals(GridPoint(100f, 120f), slot(4))
    }

    @Test fun dragLeftAcrossAWideTileGoesAheadOfItOnceAndStays() {
        // The finger keeps moving left over W0 (x = 199, 183, ... 125): one change, never back.
        var order = wideFirst
        for (x in 250 downTo 147 step 4) { order = reorder(order, "N1", x.toFloat()); assertEquals("x=$x", wideFirst, order) }
        for (x in 143 downTo 0 step 4) { order = reorder(order, "N1", x.toFloat()); assertEquals("x=$x", listOf("N1", "W0", "N2"), order) }
        assertEquals(listOf("N1", "W0", "N2"), reorder(wideFirst, "N1", 125f))
    }

    @Test fun dragRightAcrossAWideTileGoesBehindItOnceAndStays() {
        val start = listOf("N0", "W1", "N2") // N0 (0..100), W1 (100..300), N2 (300..400)
        var order = start
        for (x in 50..150 step 5) { order = reorder(order, "N0", x.toFloat()); assertEquals("x=$x", start, order) }
        for (x in 155..300 step 5) { order = reorder(order, "N0", x.toFloat()); assertEquals("x=$x", listOf("W1", "N0", "N2"), order) }
        for (x in 305..400 step 5) { order = reorder(order, "N0", x.toFloat()); assertEquals("x=$x", listOf("W1", "N2", "N0"), order) }
    }

    @Test fun aTileThatIsOnlyHeldStaysPutWhateverTheLayout() {
        val layouts = listOf(
            wideFirst,
            listOf("N0", "W1", "N2"),
            listOf("N0", "N1", "N2", "W3", "N4"), // W3 wrapped, a hole in the first row
            listOf("W0", "W1", "N2", "W3", "N4", "N5"),
        )
        for (order in layouts) {
            val sizes = order.map(::sizeOf)
            order.forEachIndexed { i, id ->
                val own = MenuDragInsert.slot(sizes.filterIndexed { j, _ -> j != i }, sizes[i], i, 4, 400f, 80f)
                assertEquals("$id in $order", order, reorder(order, id, own.x, own.y))
            }
        }
    }

    @Test fun aSweepNeverReturnsToAnOrderItLeft() {
        val start = listOf("N0", "W1", "N2", "W3", "N4", "N5", "W6")
        for (id in start) for (y in listOf(40f, 100f, 120f, 200f)) for (xs in listOf((0..400 step 3).toList(), (400 downTo 0 step 3).toList())) {
            // The first point is a jump from the tile's own place to the finger; the sweep starts there.
            var order = reorder(start, id, xs.first().toFloat(), y)
            val left = mutableSetOf<List<String>>()
            for (x in xs) {
                val next = reorder(order, id, x.toFloat(), y)
                if (next != order) { left += order; assertFalse("$id at ($x, $y)", next in left); order = next }
            }
        }
    }

    @Test fun hysteresisKeepsTheOrderHalfWayBetweenTwoSlots() {
        val moved = listOf("N1", "W0", "N2")
        // N1's slots ahead of / behind W0 are centred at 50 and 250: half-way (150) whichever order it is in stays.
        for (x in listOf(147f, 150f, 153f)) {
            assertEquals(moved, reorder(moved, "N1", x))
            assertEquals(wideFirst, reorder(wideFirst, "N1", x))
        }
        assertEquals(moved, reorder(wideFirst, "N1", 140f))
        assertEquals(wideFirst, reorder(moved, "N1", 160f))
    }

    @Test fun aWideTileMovesOneSlotAtATime() {
        assertEquals(listOf("N1", "W0", "N2"), reorder(wideFirst, "W0", 200f))
        assertEquals(listOf("N1", "N2", "W0"), reorder(wideFirst, "W0", 300f))
    }

    @Test fun ofTwoIndicesSharingASlotTheOneWithoutAHoleWins() {
        val order = listOf("W4", "N0", "N1", "N2", "N3")
        assertEquals(listOf("N0", "N1", "N2", "N3", "W4"), reorder(order, "W4", 100f, 120f))
    }

    @Test fun wrapsToAnotherRow() {
        val order = listOf("N0", "N1", "N2", "N3", "W4", "N5")
        assertEquals(listOf("N0", "N1", "N2", "N3", "N5", "W4"), reorder(order, "N5", 60f, 120f))
        assertEquals(listOf("N5", "N0", "N1", "N2", "N3", "W4"), reorder(order, "N5", 20f, 40f))
    }

    @Test fun beyondTheEndsPutsTheTileFirstOrLast() {
        assertEquals(listOf("N2", "W0", "N1"), reorder(wideFirst, "N2", -50f, -30f))
        assertEquals(listOf("W0", "N2", "N1"), reorder(wideFirst, "N1", 380f, 500f))
    }

    @Test fun anAutoscrollWithAMotionlessFingerMovesTheIndex() {
        // Rows [N0..N3] [N4..N7] [N8..N11], N0 held. The finger stays at window (50, 300) while the content scrolls;
        // the grid's top edge is at window y = 240 - scroll.
        val order = (0..11).map { "N$it" }
        fun at(current: List<String>, scroll: Float) = reorder(current, "N0", 50f, MenuDragInsert.toGrid(300f, 240f, scroll))
        assertEquals(order, at(order, 0f)) // y = 60: still its own slot
        val scrolled = at(order, 120f) // y = 180: the third row
        assertEquals((1..8).map { "N$it" } + "N0" + listOf("N9", "N10", "N11"), scrolled)
        assertEquals(order, at(scrolled, 0f))
    }
}
