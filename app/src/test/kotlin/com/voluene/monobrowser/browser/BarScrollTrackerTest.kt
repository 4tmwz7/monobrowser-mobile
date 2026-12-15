package com.voluene.monobrowser.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BarScrollTrackerTest {
    private val t = BarScrollTracker(thresholdDp = 20f, settleMs = 300)

    @Test fun hidesAfterEnoughDownwardScroll() {
        assertNull(t.onScroll(8, 100, hidden = false, now = 1000))
        assertNull(t.onScroll(8, 108, hidden = false, now = 1010))
        assertEquals(true, t.onScroll(8, 116, hidden = false, now = 1020))
    }

    @Test fun showsAfterUpwardScroll() {
        assertEquals(true, t.onScroll(30, 300, hidden = false, now = 0))
        assertEquals(false, t.onScroll(-25, 275, hidden = true, now = 1000))
    }

    @Test fun eventsRightAfterAToggleAreIgnored() {
        assertEquals(true, t.onScroll(30, 300, hidden = false, now = 1000))
        // layout change caused by the resize fires scroll events in the opposite direction
        assertNull(t.onScroll(-40, 260, hidden = true, now = 1100))
        assertEquals(false, t.onScroll(-40, 220, hidden = true, now = 1400))
    }

    @Test fun reachingTheTopAlwaysShowsTheBar() {
        assertEquals(false, t.onScroll(-5, 0, hidden = true, now = 5))
        assertNull(t.onScroll(-5, 0, hidden = false, now = 6))
    }

    @Test fun jitterDoesNotToggle() {
        var now = 1000L
        repeat(10) {
            assertNull(t.onScroll(6, 200, hidden = false, now = now++))
            assertNull(t.onScroll(-6, 194, hidden = false, now = now++))
        }
    }

    @Test fun thresholdIsInDpSoADenseScreenNeedsMorePixels() {
        val dense = BarScrollTracker(thresholdDp = 10f, settleMs = 0)
        assertNull(dense.onScroll(20, 100, hidden = false, now = 1000, density = 3f)) // 20 px = 6.7 dp
        assertEquals(true, dense.onScroll(12, 132, hidden = false, now = 1100, density = 3f)) // 32 px > 30 px
        val monitor = BarScrollTracker(thresholdDp = 10f, settleMs = 0)
        assertEquals(true, monitor.onScroll(12, 112, hidden = false, now = 1000, density = 1f)) // 12 px > 10 px
    }

    @Test fun defaultThresholdMatchesTheOldPhoneFeel() {
        // 24 px on a phone of density 2.75 is about 8.7 dp.
        assertEquals(9f, BarScrollTracker.DEFAULT_THRESHOLD_DP, 0.5f)
    }

    @Test fun reachingTheEndOfThePageShowsTheBarAtOnce() {
        // Hidden while reading down; the last bit of the page brings it back without waiting for a scroll up.
        assertEquals(true, t.onScroll(30, 300, hidden = false, now = 0))
        assertEquals(false, t.onScroll(10, 900, hidden = true, now = 10, atEnd = true))
        // Already shown: nothing to do, also right after the toggle.
        assertNull(t.onScroll(10, 910, hidden = false, now = 20, atEnd = true))
    }

    @Test fun notAtTheEndTheBarStaysHidden() {
        assertEquals(true, t.onScroll(30, 300, hidden = false, now = 0))
        assertNull(t.onScroll(10, 310, hidden = true, now = 10, atEnd = false))
    }
}
