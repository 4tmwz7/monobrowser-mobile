package com.voluene.monobrowser.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PageColorTest {
    @Test
    fun parsesOpaqueColours() {
        assertEquals(0xFF111111.toInt(), PageColor.parse("\"rgb(17, 17, 17)\""))
        assertEquals(0xFFFFFFFF.toInt(), PageColor.parse("rgb(255,255,255)"))
        assertEquals(0xFF102030.toInt(), PageColor.parse("\"rgba(16, 32, 48, 1)\""))
    }

    @Test
    fun transparentOrMissingColoursGiveNull() {
        assertNull(PageColor.parse(null))
        assertNull(PageColor.parse("null"))
        assertNull(PageColor.parse("\"\""))
        assertNull(PageColor.parse("\"rgba(0, 0, 0, 0)\""))
        assertNull(PageColor.parse("\"rgba(10, 10, 10, 0.5)\""))
        assertNull(PageColor.parse("\"rgb(300, 0, 0)\""))
        assertNull(PageColor.parse("\"red\""))
    }

    @Test
    fun stripColourOfAPage() {
        val black = 0xFF000000.toInt()
        assertEquals(0xFFEEEEEE.toInt(), PageColor.strip("\"rgb(238, 238, 238)\"", black, darkening = false))
        assertEquals(0xFF336699.toInt(), PageColor.strip("\"#336699\"", black, darkening = false))
        // Nothing declared: what the WebView itself paints.
        assertEquals(black, PageColor.strip("\"\"", black, darkening = false))
        assertEquals(0xFF121212.toInt(), PageColor.strip("\"\"", black, darkening = true))
        // Not read (no script): unknown.
        assertNull(PageColor.strip("null", black, darkening = false))
        assertEquals(0xFF282828.toInt(), PageColor.strip("\"rgb(238, 238, 238)\"", black, darkening = true))
    }

    /** The expected values are pixels read from the WebView with algorithmic darkening on. */
    @Test
    fun darkenedLikeTheWebView() {
        fun near(expected: Long, argb: Long) {
            val actual = PageColor.darkened(argb.toInt())
            for (shift in listOf(16, 8, 0)) {
                val difference = (actual shr shift and 0xFF) - (expected.toInt() shr shift and 0xFF)
                assertTrue("%08x gave %08x".format(argb, actual), kotlin.math.abs(difference) <= 3)
            }
        }
        near(0xFF121212, 0xFFFFFFFF)
        near(0xFF282828, 0xFFEEEEEE)
        near(0xFF4C3300, 0xFFFFD54F)
        near(0xFFCCCCCC, 0xFFCCCCCC)
        near(0xFF99CCFF, 0xFF99CCFF)
    }
}
