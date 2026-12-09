package com.voluene.monobrowser.browser

import com.voluene.monobrowser.data.PersistedTab
import com.voluene.monobrowser.data.SessionCodec
import com.voluene.monobrowser.data.SessionData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TabOrderTest {
    private fun tab(id: Long, pinned: Boolean = false, ws: String = "main") = Tab(id = id, pinned = pinned, workspaceId = ws)
    private fun ids(tabs: List<Tab>) = tabs.map { it.id }

    @Test fun normalizePutsPinnedFirstKeepingOrderWithinGroups() {
        val tabs = listOf(tab(1), tab(2, pinned = true), tab(3), tab(4, pinned = true))
        assertEquals(listOf(2L, 4L, 1L, 3L), ids(TabOrder.normalize(tabs)))
        val ordered = TabOrder.normalize(tabs)
        assertSame(ordered, TabOrder.normalize(ordered)) // already in order: unchanged instance
    }

    @Test fun pinningMovesToTheEndOfThePinnedGroupAndUnpinningToTheStartOfTheRest() {
        val tabs = listOf(tab(1, pinned = true), tab(2), tab(3), tab(4))
        val pinned = TabOrder.setPinned(tabs, 3, true)
        assertEquals(listOf(1L, 3L, 2L, 4L), ids(pinned))
        assertTrue(pinned.first { it.id == 3L }.pinned)
        val unpinned = TabOrder.setPinned(pinned, 1, false)
        assertEquals(listOf(3L, 1L, 2L, 4L), ids(unpinned))
        assertSame(unpinned, TabOrder.setPinned(unpinned, 2, false)) // no change
    }

    @Test fun moveTakesTheTargetsPlaceInBothDirections() {
        val tabs = listOf(tab(1), tab(2), tab(3), tab(4))
        assertEquals(listOf(2L, 3L, 1L, 4L), ids(TabOrder.move(tabs, 1, 3)))
        assertEquals(listOf(1L, 4L, 2L, 3L), ids(TabOrder.move(tabs, 4, 2)))
        assertSame(tabs, TabOrder.move(tabs, 2, 2))
        assertSame(tabs, TabOrder.move(tabs, 2, 99))
    }

    @Test fun moveNeverCrossesThePinnedBorderOrWorkspaces() {
        val tabs = listOf(tab(1, pinned = true), tab(2), tab(3, ws = "work"), tab(4))
        assertSame(tabs, TabOrder.move(tabs, 2, 1)) // unpinned onto pinned
        assertSame(tabs, TabOrder.move(tabs, 1, 4)) // pinned onto unpinned
        assertSame(tabs, TabOrder.move(tabs, 2, 3)) // other workspace
        // Within a workspace, across another workspace's tab in the global list.
        assertEquals(listOf(1L, 3L, 4L, 2L), ids(TabOrder.move(tabs, 2, 4)))
    }

    @Test fun sessionKeepsPinnedAndOrder() {
        val data = SessionData(
            tabs = listOf(PersistedTab(1, "https://a.com/"), PersistedTab(2, "https://b.com/", pinned = true), PersistedTab(3, "https://c.com/")),
            activeTabId = 3, nextTabId = 4,
        )
        val decoded = SessionCodec.decode(SessionCodec.encode(data))!!
        assertEquals(listOf(2L, 1L, 3L), decoded.tabs.map { it.id })
        assertTrue(decoded.tabs.first().pinned)
        assertEquals(SessionCodec.VERSION, decoded.version)
    }

    @Test fun version2SessionWithoutPinnedStillLoads() {
        val v2 = """{"version":2,"tabs":[{"id":4,"url":"https://x.com/","title":"X","workspaceId":"main"},{"id":6,"url":"https://y.com/"}],"activeTabId":6,"nextTabId":7}"""
        val decoded = SessionCodec.decode(v2)!!
        assertEquals(listOf(4L, 6L), decoded.tabs.map { it.id })
        assertTrue(decoded.tabs.none { it.pinned })
        assertEquals(6L, decoded.activeTabId)
    }

    @Test fun arrangeReordersOnlyTheNamedTabsOfOneWorkspaceAmongTheirOwnSlots() {
        val tabs = listOf(tab(1), tab(2, ws = "w"), tab(3), tab(4, ws = "w"), tab(5, ws = "w"), tab(6))
        // The mirrored workspace takes the peer's order; tabs of other workspaces keep their slots.
        assertEquals(listOf(1L, 5L, 3L, 2L, 4L, 6L), ids(TabOrder.arrange(tabs, "w", listOf(5, 2, 4))))
    }

    @Test fun arrangeSkipsUnknownIdsAndTabsOfOtherWorkspaces() {
        val tabs = listOf(tab(1), tab(2, ws = "w"), tab(3, ws = "w"))
        assertEquals(listOf(1L, 3L, 2L), ids(TabOrder.arrange(tabs, "w", listOf(99, 3, 1, 2))))
        assertSame(tabs, TabOrder.arrange(tabs, "w", listOf(3)))
        assertSame(tabs, TabOrder.arrange(tabs, "w", emptyList()))
        assertSame(tabs, TabOrder.arrange(tabs, "w", listOf(2, 3)))
    }

    @Test fun arrangeKeepsPinnedTabsFirst() {
        val tabs = listOf(tab(1, pinned = true, ws = "w"), tab(2, ws = "w"), tab(3, ws = "w"))
        val arranged = TabOrder.arrange(tabs, "w", listOf(3, 2, 1))
        assertEquals(1L, arranged.first().id)
        assertEquals(listOf(1L, 3L, 2L), ids(arranged))
    }
}
