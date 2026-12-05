package com.voluene.monobrowser.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PageZoomTest {
    @Test fun firstPinchOnASiteWithoutEarlierScaleChangeIsSaved() {
        // The page kept the previous page's scale: no change was reported before the pinch.
        val z = PageZoom("https://example.com/")
        assertNull(z.factor())
        assertTrue(z.onScaleChanged(oldScale = 2.625f, scale = 3f, userZoom = true))
        assertEquals(2.625f, z.base, 0.0001f)
        assertTrue(z.onScaleChanged(oldScale = 3f, scale = 5.25f, userZoom = true))
        assertEquals(2f, z.factor()!!, 0.0001f)
    }

    @Test fun pageOwnScaleChangesMoveTheBaseUntilThePinch() {
        val z = PageZoom("https://example.com/")
        assertFalse(z.onScaleChanged(1f, 2f, userZoom = false))
        assertFalse(z.onScaleChanged(2f, 2.5f, userZoom = false))
        assertEquals(2.5f, z.base, 0.0001f)
        assertTrue(z.onScaleChanged(2.5f, 5f, userZoom = true))
        // After the pinch the page's own changes no longer move the base.
        assertFalse(z.onScaleChanged(5f, 4f, userZoom = false))
        assertEquals(2.5f, z.base, 0.0001f)
        assertEquals(1.6f, z.factor()!!, 0.0001f)
    }

    @Test fun baseReadWhenThePageHasLoaded() {
        val z = PageZoom("https://example.com/")
        z.initBase(2f)
        assertEquals(2f, z.base, 0.0001f)
        assertEquals(1f, z.factor()!!, 0.0001f)
        z.initBase(3f) // only while unknown
        assertEquals(2f, z.base, 0.0001f)
        assertTrue(z.onScaleChanged(0f, 3f, userZoom = true))
        assertEquals(1.5f, z.factor()!!, 0.0001f)
    }

    @Test fun nothingToSaveWithoutAnyScale() {
        val z = PageZoom("https://example.com/")
        assertFalse(z.onScaleChanged(0f, 2f, userZoom = true))
        z.freeze()
        assertTrue(z.frozen)
    }
}
