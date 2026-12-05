package com.voluene.monobrowser.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryBudgetTest {
    @Test fun lowRamAndSmallHeapDevicesKeepTwoLiveWebViews() {
        assertEquals(2, MemoryBudget.maxLiveWebViews(lowRamDevice = true, maxHeapMb = 512, is64Bit = true))
        assertEquals(2, MemoryBudget.maxLiveWebViews(lowRamDevice = false, maxHeapMb = 192, is64Bit = false))
    }

    @Test fun thirtyTwoBitDevicesKeepThreeOthersTheDefault() {
        assertEquals(3, MemoryBudget.maxLiveWebViews(lowRamDevice = false, maxHeapMb = 512, is64Bit = false))
        assertEquals(SleepPolicy.DEFAULT_MAX_LIVE, MemoryBudget.maxLiveWebViews(lowRamDevice = false, maxHeapMb = 512, is64Bit = true))
    }

    @Test fun previewsAreSmallerOnConstrainedDevices() {
        assertEquals(720, MemoryBudget.previewWidth(2160, constrained = false))
        assertEquals(480, MemoryBudget.previewWidth(2160, constrained = true))
        assertEquals(240, MemoryBudget.previewWidth(320, constrained = true))
        assertTrue(MemoryBudget.constrained(lowRamDevice = false, maxHeapMb = 128))
        assertFalse(MemoryBudget.constrained(lowRamDevice = false, maxHeapMb = 512))
    }

    @Test fun captureNeedsHeadroom() {
        val mb = 1L shl 20
        assertTrue(MemoryBudget.canCapture(maxHeapBytes = 256 * mb, usedHeapBytes = 100 * mb, bitmapBytes = 4 * mb))
        assertFalse(MemoryBudget.canCapture(maxHeapBytes = 128 * mb, usedHeapBytes = 100 * mb, bitmapBytes = 4 * mb))
    }

    @Test fun trimLevelsMapToActions() {
        assertEquals(MemoryBudget.Trim.DROP_PREVIEWS, MemoryBudget.trimAction(MemoryBudget.TRIM_RUNNING_MODERATE))
        assertEquals(MemoryBudget.Trim.SLEEP_BACKGROUND, MemoryBudget.trimAction(MemoryBudget.TRIM_RUNNING_LOW))
        assertEquals(MemoryBudget.Trim.SLEEP_BACKGROUND, MemoryBudget.trimAction(MemoryBudget.TRIM_RUNNING_CRITICAL))
        assertEquals(MemoryBudget.Trim.DROP_PREVIEWS, MemoryBudget.trimAction(MemoryBudget.TRIM_UI_HIDDEN))
        assertEquals(MemoryBudget.Trim.SLEEP_BACKGROUND, MemoryBudget.trimAction(MemoryBudget.TRIM_BACKGROUND))
        assertEquals(MemoryBudget.Trim.SLEEP_BACKGROUND, MemoryBudget.trimAction(80))
        assertEquals(MemoryBudget.Trim.NONE, MemoryBudget.trimAction(0))
    }
}
