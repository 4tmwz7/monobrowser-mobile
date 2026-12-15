package com.voluene.monobrowser.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class TabMruTest {
    @Test fun touchMovesToFrontWithoutDuplicates() {
        assertEquals(listOf(3L, 1L, 2L), TabMru.touch(listOf(1L, 2L, 3L), 3L))
        assertEquals(listOf(2L, 1L, 3L), TabMru.touch(listOf(1L, 2L, 3L), 2L))
        assertEquals(listOf(9L, 1L), TabMru.touch(listOf(1L), 9L))
    }

    @Test fun touchOfTheFrontKeepsTheSameList() {
        val order = listOf(1L, 2L)
        assertSame(order, TabMru.touch(order, 1L))
    }

    @Test fun zeroIsNotATab() {
        val order = listOf(1L)
        assertSame(order, TabMru.touch(order, 0L))
    }

    @Test fun historyIsBounded() {
        var order = emptyList<Long>()
        for (i in 1L..(TabMru.MAX + 20L)) order = TabMru.touch(order, i)
        assertEquals(TabMru.MAX, order.size)
        assertEquals(TabMru.MAX + 20L, order.first())
    }

    @Test fun removeDropsOnlyThatTab() {
        assertEquals(listOf(1L, 3L), TabMru.remove(listOf(1L, 2L, 3L), 2L))
        val order = listOf(1L)
        assertSame(order, TabMru.remove(order, 7L))
    }

    @Test fun retainKeepsLiveTabsInOrder() {
        assertEquals(listOf(4L, 2L), TabMru.retain(listOf(4L, 3L, 2L, 1L), setOf(2L, 4L)))
    }

    @Test fun previousSkipsTheActiveTab() {
        assertEquals(2L, TabMru.previous(listOf(1L, 2L, 3L), active = 1L))
        assertEquals(1L, TabMru.previous(listOf(1L, 2L, 3L), active = 5L))
    }

    @Test fun previousHonoursTheFilter() {
        assertEquals(3L, TabMru.previous(listOf(1L, 2L, 3L), active = 1L) { it != 2L })
        assertNull(TabMru.previous(listOf(1L, 2L), active = 1L) { false })
    }

    @Test fun noOtherTabMeansNoPrevious() {
        assertNull(TabMru.previous(listOf(1L), active = 1L))
        assertNull(TabMru.previous(emptyList(), active = 1L))
    }

    @Test fun askingAgainReturnsToTheTabJustLeft() {
        var order = listOf(1L, 2L, 3L) // 1 is active, 2 was before it
        val first = TabMru.previous(order, 1L)!!
        order = TabMru.touch(order, first)
        assertEquals(2L, first)
        assertEquals(1L, TabMru.previous(order, first))
    }
}
