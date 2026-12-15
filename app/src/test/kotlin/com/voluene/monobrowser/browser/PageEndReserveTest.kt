package com.voluene.monobrowser.browser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageEndReserveTest {
    @Test fun givenAtTheEdgeAndTakenBackOnlyWellClearOfIt() {
        assertTrue(PageEndReserve.next(false, 0f))
        assertFalse(PageEndReserve.next(false, 40f))
        assertTrue(PageEndReserve.next(true, 40f))
        assertFalse(PageEndReserve.next(true, PageEndReserve.RELEASE_DP + 1f))
    }

    @Test fun resizingThePageByTheRoomDoesNotFlipTheDecision() {
        // Giving the room makes the page that much further from its end, taking it away that much nearer.
        val room = 120f
        assertTrue(PageEndReserve.RELEASE_DP > room)
        assertTrue(PageEndReserve.next(PageEndReserve.next(false, 0f), room))
        val released = PageEndReserve.next(true, PageEndReserve.RELEASE_DP + 1f)
        assertFalse(PageEndReserve.next(released, PageEndReserve.RELEASE_DP + 1f - room))
    }
}
