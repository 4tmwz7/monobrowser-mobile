package com.voluene.monobrowser.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MouseInputTest {
    @Test fun wheelNotchIsOneStep() {
        val wheel = WheelZoomAccumulator()
        assertEquals(1, wheel.add(1f))
        assertEquals(-1, wheel.add(-1f))
    }

    @Test fun touchpadAmountsAddUpToSteps() {
        val wheel = WheelZoomAccumulator()
        assertEquals(0, wheel.add(0.4f))
        assertEquals(0, wheel.add(0.4f))
        assertEquals(1, wheel.add(0.4f)) // 1.2 -> one step, 0.2 left
        assertEquals(0, wheel.add(0.7f))
        assertEquals(1, wheel.add(0.4f)) // 0.2 + 0.7 + 0.4 = 1.3
    }

    @Test fun changingDirectionDropsTheRemainder() {
        val wheel = WheelZoomAccumulator()
        assertEquals(0, wheel.add(0.8f))
        assertEquals(0, wheel.add(-0.5f))
        assertEquals(-1, wheel.add(-0.6f))
    }

    @Test fun aFastWheelIsCapped() {
        val wheel = WheelZoomAccumulator()
        assertEquals(3, wheel.add(10f))
        assertEquals(-3, wheel.add(-10f))
    }

    @Test fun noScrollNoStep() {
        val wheel = WheelZoomAccumulator()
        assertEquals(0, wheel.add(0f))
        assertEquals(0, wheel.add(Float.NaN))
        wheel.add(0.6f)
        wheel.reset()
        assertEquals(0, wheel.add(0.6f))
    }

    @Test fun ctrlClickWindow() {
        assertTrue(CtrlClick.isFresh(pressedAt = 5_000, now = 5_400))
        assertFalse(CtrlClick.isFresh(pressedAt = 5_000, now = 6_000))
        assertFalse(CtrlClick.isFresh(pressedAt = 0, now = 100)) // never pressed
        assertFalse(CtrlClick.isFresh(pressedAt = 5_000, now = 4_000))
    }
}
