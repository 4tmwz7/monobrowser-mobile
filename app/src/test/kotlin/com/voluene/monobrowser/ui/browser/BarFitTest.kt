package com.voluene.monobrowser.ui.browser

import com.voluene.monobrowser.settings.BarItem
import com.voluene.monobrowser.settings.BarItem.ADDRESS
import com.voluene.monobrowser.settings.BarItem.BACK
import com.voluene.monobrowser.settings.BarItem.BOOKMARK
import com.voluene.monobrowser.settings.BarItem.FORWARD
import com.voluene.monobrowser.settings.BarItem.MENU
import com.voluene.monobrowser.settings.BarItem.RELOAD
import com.voluene.monobrowser.settings.BarItem.SHARE
import com.voluene.monobrowser.settings.BarItem.TABS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BarFitTest {
    private val pill = listOf(BACK, FORWARD, ADDRESS, RELOAD)
    private val docked = listOf(BACK, FORWARD, ADDRESS, RELOAD, MENU, TABS)

    /** The row inside the pill: screen - 2 x 12 lift - 2 x (48 button + 8 gap) - 2 x 4 padding. */
    private fun pillRow(screen: Float) = screen - 24f - 112f - 8f

    private fun text(field: Float, extras: BarFit.Extras): Float =
        field - 2 * BarFit.FIELD_PADDING_DP - BarFit.LOCK_DP - (if (extras.reader) BarFit.READER_DP else 0f)

    @Test fun wideRowKeepsEverything() {
        assertEquals(pill, BarFit.items(440f, pill))
        assertEquals(docked, BarFit.items(411f, docked))
    }

    @Test fun forwardGoesFirst() {
        assertEquals(listOf(BACK, ADDRESS, RELOAD), BarFit.items(pillRow(411f), pill))
        assertEquals(listOf(BACK, ADDRESS, RELOAD, MENU, TABS), BarFit.items(350f, docked))
    }

    @Test fun backGoesAfterForward() {
        assertEquals(listOf(ADDRESS, RELOAD), BarFit.items(pillRow(360f), pill))
    }

    @Test fun addedButtonsGoAfterTheNavigation() {
        val crowded = listOf(BACK, FORWARD, ADDRESS, SHARE, BOOKMARK, RELOAD, MENU, TABS)
        assertEquals(listOf(ADDRESS, BOOKMARK, RELOAD, MENU, TABS), BarFit.items(300f, crowded))
        assertEquals(listOf(ADDRESS, RELOAD, MENU, TABS), BarFit.items(280f, crowded))
        // Menu and tab counter stay however narrow the row is.
        assertEquals(listOf(ADDRESS, MENU, TABS), BarFit.items(150f, crowded))
    }

    @Test fun addressKeepsItsMinimumWithEverythingOn() {
        for (screen in listOf(360f, 384f, 393f, 411f, 480f)) {
            for (row in listOf(pillRow(screen) to pill, screen to docked)) {
                val field = BarFit.fieldDp(row.first, BarFit.items(row.first, row.second))
                val extras = BarFit.extras(field, lock = true, warningDp = 0f, reader = true)
                val badge = if (BarFit.badgeDp(99) <= extras.badgeRoomDp) BarFit.badgeDp(99) else 0f
                assertTrue("$screen", text(field, extras) - badge >= BarFit.MIN_ADDRESS_DP)
            }
        }
    }

    @Test fun extrasGoWhenTheyDoNotFit() {
        val bare = 2 * BarFit.FIELD_PADDING_DP + BarFit.LOCK_DP + BarFit.MIN_ADDRESS_DP
        assertFalse(BarFit.extras(bare + BarFit.READER_DP - 1f, lock = true, warningDp = 0f, reader = true).reader)
        val withReader = BarFit.extras(bare + BarFit.READER_DP, lock = true, warningDp = 0f, reader = true)
        assertTrue(withReader.reader)
        assertEquals(0f, withReader.badgeRoomDp, 0f)
    }

    @Test fun warningWordsComeBeforeTheReader() {
        val bare = 2 * BarFit.FIELD_PADDING_DP + BarFit.LOCK_DP + BarFit.MIN_ADDRESS_DP
        val extras = BarFit.extras(bare + 70f, lock = true, warningDp = 60f, reader = true)
        assertTrue(extras.warning)
        assertFalse(extras.reader)
    }

    @Test fun badgeWidthFollowsTheDigits() {
        assertEquals(0f, BarFit.badgeDp(0), 0f)
        assertTrue(BarFit.badgeDp(5) < BarFit.badgeDp(50))
    }

    @Test fun fieldAtTheEdgeLosesItsOuterPadding() {
        val items: List<BarItem> = listOf(ADDRESS, RELOAD)
        assertEquals(200f - 38f - 8f, BarFit.fieldDp(200f, items), 0f)
    }
}
