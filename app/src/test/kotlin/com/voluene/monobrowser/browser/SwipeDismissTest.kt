package com.voluene.monobrowser.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipeDismissTest {
    private val density = 2.75f

    @Test fun aQuarterOfTheCardCloses() {
        val width = 600f // ~218 dp card
        assertFalse(SwipeDismiss.shouldDismiss(width * 0.2f, width, 0f, density))
        assertTrue(SwipeDismiss.shouldDismiss(width * 0.26f, width, 0f, density))
        assertTrue(SwipeDismiss.shouldDismiss(-width * 0.26f, width, 0f, density))
    }

    @Test fun thresholdIsCappedInDpOnWideAndNarrowCards() {
        // A very wide row (DeX / unfolded): never more than 160 dp.
        assertEquals(160f * density, SwipeDismiss.distanceThreshold(4000f, density), 0.01f)
        // A tiny card: at least 48 dp, so a sloppy tap-drag does not close it.
        assertEquals(48f * density, SwipeDismiss.distanceThreshold(300f, density), 0.01f)
    }

    @Test fun aFlingClosesFromAnyDistanceInTheSameDirection() {
        val width = 600f
        val fling = 800f * density
        assertTrue(SwipeDismiss.shouldDismiss(20f, width, fling, density))
        assertTrue(SwipeDismiss.shouldDismiss(-20f, width, -fling, density))
        assertFalse(SwipeDismiss.shouldDismiss(20f, width, 300f * density, density)) // slow
    }

    @Test fun aFlingBackCancelsEvenPastTheThreshold() {
        val width = 600f
        assertFalse(SwipeDismiss.shouldDismiss(width * 0.5f, width, -900f * density, density))
        assertFalse(SwipeDismiss.shouldDismiss(0f, width, 5000f, density))
    }

    @Test fun flyOutTakesTimeInProportionToWhatIsLeft() {
        val width = 600f
        assertEquals(SwipeDismiss.FULL_FLY_OUT_MS, SwipeDismiss.flyOutMs(0f, width, 0f))
        assertEquals(100, SwipeDismiss.flyOutMs(300f, width, 0f))
        // Faster finger -> shorter, never below the minimum.
        assertTrue(SwipeDismiss.flyOutMs(300f, width, 6000f) < 100)
        assertEquals(SwipeDismiss.MIN_FLY_OUT_MS, SwipeDismiss.flyOutMs(590f, width, 0f))
    }

    @Test fun messageFlingIsMeasuredInDpPerSecond() {
        // The same flick: 1500 px/s on a 3x phone is 500 dp/s, on a 1x monitor it is 1500 dp/s.
        assertTrue(SwipeDismiss.isMessageFling(1500f, density = 3f))
        assertFalse(SwipeDismiss.isMessageFling(1000f, density = 3f)) // 333 dp/s
        assertTrue(SwipeDismiss.isMessageFling(-1500f, density = 3f))
        assertTrue(SwipeDismiss.isMessageFling(500f, density = 1f)) // a gentle flick on a 1x monitor
        assertFalse(SwipeDismiss.isMessageFling(400f, density = 1f))
    }
}
