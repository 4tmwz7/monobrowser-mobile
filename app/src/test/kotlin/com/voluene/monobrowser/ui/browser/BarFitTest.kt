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
    /** Docked, where the swipe replaced the tab counter. */
    private val dockedSwipe = docked - TABS

    /** The pill's row: screen - 2 x 12 lift - (48 button + 8 gap) per round button beside it. */
    private fun pillRow(screen: Float, buttons: Int = 2) = screen - 24f - 56f * buttons

    /** Every row a phone can show: (row width, items, the row's side padding). */
    private fun rows(screen: Float) = listOf(
        Triple(pillRow(screen, 2), pill, 4f), Triple(pillRow(screen, 1), pill, 4f),
        Triple(screen, docked, 0f), Triple(screen, dockedSwipe, 0f),
    )

    private fun text(fit: BarFit.Fit, extras: BarFit.Extras): Float =
        fit.fieldDp - 2 * BarFit.fieldPaddingDp(fit.compact) - BarFit.LOCK_DP - (if (extras.reader) BarFit.READER_DP else 0f)

    @Test fun wideRowKeepsEverything() {
        for ((width, items) in listOf(440f to pill, 411f to docked)) {
            val fit = BarFit.fit(width, items)
            assertEquals(items, fit.items)
            assertFalse(fit.compact)
        }
    }

    @Test fun backAndForwardAreOnTheBarAtEveryPhoneWidth() {
        for (screen in listOf(320f, 340f, 360f, 384f, 393f, 411f, 480f)) {
            for ((width, items, side) in rows(screen)) {
                val shown = BarFit.fit(width, items, side).items
                assertTrue("$screen $shown", BACK in shown && FORWARD in shown)
                assertEquals("$screen", MENU in items, MENU in shown)
                assertEquals("$screen", TABS in items, TABS in shown)
            }
        }
    }

    @Test fun reloadGoesBeforeThePaddingsShrink() {
        val fit = BarFit.fit(pillRow(360f, 1), pill, 4f)
        assertEquals(pill, fit.items)
        val narrower = BarFit.fit(pillRow(320f, 1), pill, 4f)
        assertEquals(listOf(BACK, FORWARD, ADDRESS), narrower.items)
        assertFalse(narrower.compact)
        assertEquals(4f, narrower.sideDp, 0f)
    }

    @Test fun theNarrowestPillShrinksItsPaddings() {
        val fit = BarFit.fit(pillRow(320f), pill, 4f)
        assertEquals(listOf(BACK, FORWARD, ADDRESS), fit.items)
        assertTrue(fit.compact)
        assertTrue(fit.sideDp < 4f)
    }

    @Test fun addedButtonsGoInOrder() {
        val crowded = listOf(BACK, FORWARD, ADDRESS, SHARE, BOOKMARK, RELOAD, MENU, TABS)
        assertEquals(listOf(BACK, FORWARD, ADDRESS, BOOKMARK, RELOAD, MENU, TABS), BarFit.fit(380f, crowded).items)
        assertEquals(listOf(BACK, FORWARD, ADDRESS, RELOAD, MENU, TABS), BarFit.fit(340f, crowded).items)
        // Back, forward, menu and the tab counter stay however narrow the row is.
        assertEquals(listOf(BACK, FORWARD, ADDRESS, MENU, TABS), BarFit.fit(150f, crowded).items)
    }

    @Test fun addressKeepsItsMinimumWithEverythingOn() {
        for (screen in listOf(320f, 340f, 360f, 384f, 393f, 411f, 480f)) {
            val minimum = if (screen < 360f) BarFit.NARROW_ADDRESS_DP else BarFit.MIN_ADDRESS_DP
            for ((width, items, side) in rows(screen)) {
                val fit = BarFit.fit(width, items, side)
                val extras = BarFit.extras(fit.fieldDp, lock = true, warningDp = 0f, reader = true, compact = fit.compact)
                val badge = if (BarFit.badgeDp(99) <= extras.badgeRoomDp) BarFit.badgeDp(99) else 0f
                assertTrue("$screen ${fit.items} ${text(fit, extras)}", text(fit, extras) - badge >= minimum)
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
