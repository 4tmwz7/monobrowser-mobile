package com.voluene.monobrowser.ui.palette

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenTabMatchTest {
    private val tabs = listOf(
        PaletteTab(1, "Pogoda w Łodzi", "https://pogoda.example/lodz", isPrivate = false),
        PaletteTab(2, "Rust docs", "https://doc.rust-lang.org/book", isPrivate = false),
        PaletteTab(3, "Secret rust", "https://secret.example/rust", isPrivate = true),
        PaletteTab(4, "", "about:blank", isPrivate = false),
        PaletteTab(5, "News", "https://www.news.example/", isPrivate = false, workspace = "Work"),
    )

    private fun ids(query: String, current: Long = 0, private: Boolean = false) =
        PaletteEngine.matchOpenTabs(query, tabs, current, private).map { it.id }

    @Test fun titleOrAddressContainsTheText() {
        assertEquals(listOf(1L), ids("lodz"))
        assertEquals(listOf(1L), ids("W ŁODZI"))
        assertEquals(listOf(2L), ids("rust-lang.org/bo"))
        assertEquals(listOf(5L), ids("news.ex"))
        assertEquals(listOf(5L), ids("https://www.news"))
        assertTrue(ids("łódź rust").isEmpty()) // the text as typed, not separate words
    }

    @Test fun schemeWorkspaceAndBlankTabsDoNotMatch() {
        assertTrue(ids("http").isEmpty())
        assertTrue(ids("work").isEmpty())
        assertTrue(ids("about").isEmpty())
        assertTrue(ids("").isEmpty())
        assertTrue(ids("   ").isEmpty())
    }

    @Test fun privateTabsOnlyWhenTypingInAPrivateTab() {
        assertEquals(listOf(2L), ids("rust"))
        assertEquals(listOf(2L, 3L), ids("rust", private = true))
    }

    @Test fun neverTheCurrentTab() {
        assertTrue(ids("lodz", current = 1).isEmpty())
    }

    @Test fun atMostThreeBestFirst() {
        val many = (1L..6L).map { PaletteTab(it, if (it == 6L) "example first" else "Page $it", "https://a$it.test/example", isPrivate = false) }
        val hits = PaletteEngine.matchOpenTabs("example", many, 0, false).map { it.id }
        assertEquals(listOf(6L, 1L, 2L), hits)
    }

    @Test fun theyFollowTheFirstRowInTheAddressBar() {
        val switch = PaletteEngine.matchOpenTabs("rust", tabs, 0, false)
        val link = PaletteLink("Rust book", "https://doc.rust-lang.org/book")
        val results = PaletteEngine.addressBar("rust", tabs, listOf(link), emptyList(), emptyList(), switchTabs = switch)
        assertEquals(PaletteResult.Go("rust", isSearch = true), results[0])
        assertEquals(PaletteResult.OpenTab(switch[0]), results[1])
        assertEquals(2, results.size) // the bookmark of the same page is not listed twice
    }
}
