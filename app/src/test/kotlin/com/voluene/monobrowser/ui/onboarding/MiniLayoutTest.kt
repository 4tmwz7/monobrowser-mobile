package com.voluene.monobrowser.ui.onboarding

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MiniLayoutTest {
    @Test fun aFloatingBarIsLiftedOffTheEdge() {
        assertTrue(MiniLayout.barCenterY(false, true) < MiniLayout.barCenterY(false, false))
        assertTrue(MiniLayout.barCenterY(true, true) > MiniLayout.barCenterY(true, false))
        assertEquals(MiniLayout.LIFT, MiniLayout.barTop(true, true) - MiniLayout.barTop(true, false), 1e-6f)
    }

    @Test fun theBarStaysInsideTheMiniatureAboveTheNavigation() {
        for (top in listOf(false, true)) for (floating in listOf(false, true)) {
            val t = MiniLayout.barTop(top, floating)
            assertTrue(t >= MiniLayout.STATUS - 1e-6f)
            assertTrue(t + MiniLayout.BAR_HEIGHT <= 1f - MiniLayout.NAV + 1e-6f)
        }
    }

    @Test fun aDockedBarTakesItsSpaceFromThePageButAFloatingOneDoesNot() {
        assertEquals(MiniLayout.barTop(false, false), MiniLayout.pageBottom(false, false), 1e-6f)
        assertEquals(1f - MiniLayout.NAV, MiniLayout.pageBottom(false, true), 1e-6f)
        assertEquals(MiniLayout.barTop(true, false) + MiniLayout.BAR_HEIGHT, MiniLayout.pageTop(true, false), 1e-6f)
        assertEquals(MiniLayout.STATUS, MiniLayout.pageTop(true, true), 1e-6f)
    }
}
