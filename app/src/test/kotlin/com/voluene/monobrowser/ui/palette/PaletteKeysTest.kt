package com.voluene.monobrowser.ui.palette

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PaletteKeysTest {
    @Test fun moveWrapsAroundBothWays() {
        assertEquals(1, PaletteKeys.move(0, 1, 3))
        assertEquals(0, PaletteKeys.move(2, 1, 3))
        assertEquals(2, PaletteKeys.move(0, -1, 3))
        assertEquals(1, PaletteKeys.move(2, -1, 3))
    }

    @Test fun moveWithoutRowsStaysAtZero() {
        assertEquals(0, PaletteKeys.move(0, 1, 0))
        assertEquals(0, PaletteKeys.move(5, -1, 0))
    }

    @Test fun moveClampsAStaleSelection() {
        assertEquals(0, PaletteKeys.move(9, 1, 3)) // 9 -> last row (2) -> wraps to 0
        assertEquals(1, PaletteKeys.move(-4, 1, 3))
    }

    @Test fun moveInASingleRowStays() {
        assertEquals(0, PaletteKeys.move(0, 1, 1))
        assertEquals(0, PaletteKeys.move(0, -1, 1))
    }

    @Test fun pickedRowSurvivesAListRebuild() {
        val tab = PaletteResult.OpenTab(PaletteTab(7, "Docs", "https://docs.example", false))
        val before = listOf(PaletteResult.Go("d", true), tab)
        val after = listOf(PaletteResult.Go("d", true), PaletteResult.History(PaletteLink("h", "https://h.example")), tab)
        assertEquals(1, PaletteKeys.indexOf(before, tab))
        assertEquals(2, PaletteKeys.indexOf(after, tab))
    }

    @Test fun missingPickFallsBackToFirstRow() {
        val gone = PaletteResult.Go("old", true)
        assertEquals(0, PaletteKeys.indexOf(listOf(PaletteResult.Go("new", true)), gone))
        assertEquals(0, PaletteKeys.indexOf(emptyList(), gone))
        assertEquals(0, PaletteKeys.indexOf(listOf(PaletteResult.Go("new", true)), null))
    }

    @Test fun ctrlEnterCompletesABareWord() {
        assertEquals("https://www.example.com", PaletteKeys.bareWordUrl("example"))
        assertEquals("https://www.example.com", PaletteKeys.bareWordUrl("  Example "))
        assertEquals("https://www.my-site.com", PaletteKeys.bareWordUrl("my-site"))
        assertEquals("https://www.żółć.com", PaletteKeys.bareWordUrl("żółć"))
    }

    @Test fun ctrlEnterLeavesEverythingElseAlone() {
        assertNull(PaletteKeys.bareWordUrl(""))
        assertNull(PaletteKeys.bareWordUrl("   "))
        assertNull(PaletteKeys.bareWordUrl("example.com"))
        assertNull(PaletteKeys.bareWordUrl("two words"))
        assertNull(PaletteKeys.bareWordUrl("https://example"))
        assertNull(PaletteKeys.bareWordUrl("example/path"))
        assertNull(PaletteKeys.bareWordUrl("/newtab"))
        assertNull(PaletteKeys.bareWordUrl("8080"))
        assertNull(PaletteKeys.bareWordUrl("-x"))
    }
}
