package com.voluene.monobrowser.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
