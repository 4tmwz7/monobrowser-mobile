package com.voluene.monobrowser.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SplitStateTest {
    private val pair = SplitPair(1, 2)

    // --- the pair ---

    @Test fun aTabCannotFillBothPanes() {
        try {
            SplitPair(3, 3)
            fail("a pair of one tab must not exist (a WebView has one parent)")
        } catch (_: IllegalArgumentException) {
        }
        assertNull(SplitOps.open(5, 5))
    }

    @Test fun pairQueries() {
        assertTrue(1L in pair)
        assertFalse(3L in pair)
        assertEquals(2L, pair.other(1))
        assertEquals(1L, pair.other(2))
        assertNull(pair.other(3))
        assertEquals(SplitSide.LEFT, pair.sideOf(1))
        assertEquals(SplitSide.RIGHT, pair.sideOf(2))
        assertNull(pair.sideOf(9))
        assertEquals(2L, pair.idAt(SplitSide.RIGHT))
        assertEquals(SplitSide.RIGHT, SplitSide.LEFT.opposite)
    }

    @Test fun swapKeepsTheRatioAndExchangesThePanes() {
        val swapped = SplitPair(1, 2, 0.3f).swap()
        assertEquals(SplitPair(2, 1, 0.3f), swapped)
        assertEquals(SplitPair(1, 2, 0.3f), SplitOps.swap(swapped))
    }

    @Test fun openPutsTheFocusedTabOnTheLeft() {
        assertEquals(SplitPair(4, 7, 0.5f), SplitOps.open(4, 7))
        assertEquals(SplitPair(4, 7, 0.75f), SplitOps.open(4, 7, 0.9f))
    }

    // --- ratio ---

    @Test fun ratioIsClampedToAQuarterAndThreeQuarters() {
        assertEquals(0.25f, SplitOps.clampRatio(0.1f), 0f)
        assertEquals(0.75f, SplitOps.clampRatio(0.99f), 0f)
        assertEquals(0.4f, SplitOps.clampRatio(0.4f), 0f)
        assertEquals(0.5f, SplitOps.clampRatio(Float.NaN), 0f)
        assertEquals(0.25f, pair.withRatio(-3f).ratio, 0f)
    }

    @Test fun eachPaneKeepsItsMinimumWidth() {
        // 1000 dp: a pane may not drop below 320 dp (= 0.32 of the row), which is tighter than 25 %.
        assertEquals(0.32f, SplitOps.clampRatio(0.25f, 1000f), 0.0001f)
        assertEquals(0.68f, SplitOps.clampRatio(0.75f, 1000f), 0.0001f)
        assertEquals(0.5f, SplitOps.clampRatio(0.5f, 1000f), 0f)
        // 2000 dp: the 25 % / 75 % limits are the tighter ones.
        assertEquals(0.25f, SplitOps.clampRatio(0.1f, 2000f), 0f)
        // Too narrow for two minimum panes (a suspended / odd window): only the ratio range applies.
        assertEquals(0.25f, SplitOps.clampRatio(0.1f, 600f), 0f)
        assertEquals(0.4f, SplitOps.clampRatio(0.4f, 0f), 0f)
    }

    @Test fun draggingMovesTheRatioByThePixelShare() {
        assertEquals(0.6f, SplitOps.dragRatio(0.5f, 100f, 1000f), 0.0001f)
        assertEquals(0.4f, SplitOps.dragRatio(0.5f, -100f, 1000f), 0.0001f)
        assertEquals(0.5f, SplitOps.dragRatio(0.5f, 100f, 0f), 0f)
    }

    // --- focus, replacing, closing ---

    @Test fun focusingAPaneKeepsThePair() {
        assertSame(pair, SplitOps.replaceFocused(pair, 1, 2))
        assertSame(pair, SplitOps.replaceFocused(pair, 2, 1))
    }

    @Test fun aTabOutsideTheSplitTakesTheFocusedPaneAndTheOtherStays() {
        assertEquals(SplitPair(9, 2), SplitOps.replaceFocused(pair, 1, 9))
        assertEquals(SplitPair(1, 9), SplitOps.replaceFocused(pair, 2, 9))
        // Focus unknown (nothing remembered): the left pane.
        assertEquals(SplitPair(9, 2), SplitOps.replaceFocused(pair, null, 9))
        assertEquals(SplitPair(9, 2), SplitOps.replaceFocused(pair, 77, 9))
    }

    @Test fun aLinkOpenedInSplitTakesThePaneBesideItsSource() {
        assertEquals(SplitPair(1, 9), SplitOps.replaceOther(pair, 1, 9))
        assertEquals(SplitPair(9, 2), SplitOps.replaceOther(pair, 2, 9))
        // Already there, or the source itself: nothing changes.
        assertSame(pair, SplitOps.replaceOther(pair, 1, 2))
        assertSame(pair, SplitOps.replaceOther(pair, 1, 1))
        // A source that is not in the pair starts over beside it; the share is kept.
        assertEquals(SplitPair(5, 9, 0.3f), SplitOps.replaceOther(SplitPair(1, 2, 0.3f), 5, 9))
    }

    @Test fun closingOrMovingATabEndsTheSplitAndTheOtherSurvives() {
        assertEquals(2L, SplitOps.survivor(pair, 1))
        assertEquals(1L, SplitOps.survivor(pair, 2))
        assertNull(SplitOps.survivor(pair, 3))
        assertNull(SplitOps.afterTabLeft(pair, 1))
        assertNull(SplitOps.afterTabLeft(pair, 2))
        assertSame(pair, SplitOps.afterTabLeft(pair, 3))
    }

    // --- what is on screen ---

    @Test fun visibleTabsAreBothPanesOnlyWhileTheSplitIsShown() {
        assertEquals(setOf(1L, 2L), SplitOps.visibleIds(1, pair, shown = true))
        assertEquals(setOf(1L, 2L), SplitOps.visibleIds(2, pair, shown = true))
        // Suspended (narrow window, picture in picture): the active tab only.
        assertEquals(setOf(1L), SplitOps.visibleIds(1, pair, shown = false))
        assertEquals(setOf(5L), SplitOps.visibleIds(5, null, shown = true))
        // An active tab outside the pair (should not happen): never two panes for it.
        assertEquals(setOf(9L), SplitOps.visibleIds(9, pair, shown = true))
    }

    @Test fun partnerIsTheMostRecentlyUsedOtherTab() {
        val tabs = listOf(1L, 2L, 3L, 4L)
        assertEquals(3L, SplitOps.pickPartner(tabs, 1, mapOf(2L to 10L, 3L to 50L, 4L to 20L)))
        // The active tab itself is never the partner, whatever its time.
        assertEquals(2L, SplitOps.pickPartner(tabs, 1, mapOf(1L to 999L, 2L to 10L)))
        // Nothing used yet: the nearest tab in the list (the next one first).
        assertEquals(3L, SplitOps.pickPartner(tabs, 2, emptyMap()))
        assertEquals(2L, SplitOps.pickPartner(tabs, 1, emptyMap()))
        assertEquals(3L, SplitOps.pickPartner(tabs, 4, emptyMap()))
        assertNull(SplitOps.pickPartner(listOf(1L), 1, emptyMap()))
        assertNull(SplitOps.pickPartner(emptyList(), 1, emptyMap()))
    }

    @Test fun partnerNeverIsAnExcludedTab() {
        val tabs = listOf(1L, 2L, 3L)
        // The floating video's tab is the most recently used, but its WebView belongs to the floating window.
        assertEquals(3L, SplitOps.pickPartner(tabs, 1, mapOf(2L to 99L, 3L to 5L), excluded = setOf(2L)))
        assertNull(SplitOps.pickPartner(listOf(1L, 2L), 1, emptyMap(), excluded = setOf(2L)))
    }

    // --- replacePane ---

    @Test fun replacePaneTakesTheClosingPanesOwnSide() {
        // Left (1) closes while the right one (2) has the focus: the opener takes the LEFT pane, the right stays.
        assertEquals(SplitPair(7, 2), SplitOps.replacePane(pair, 1, 7))
        assertEquals(SplitPair(1, 7), SplitOps.replacePane(pair, 2, 7))
        // The ratio stays.
        assertEquals(0.4f, SplitOps.replacePane(SplitPair(1, 2, 0.4f), 2, 7).ratio, 0f)
    }

    @Test fun replacePaneNeverFillsBothPanesOrTouchesAForeignPair() {
        assertSame(pair, SplitOps.replacePane(pair, 1, 2)) // the opener is the other pane already
        assertSame(pair, SplitOps.replacePane(pair, 9, 7)) // 9 is in neither pane
        assertSame(pair, SplitOps.replacePane(pair, 1, 1))
    }

    // --- sanitize ---

    private val ws = setOf("main", "work")
    private val tabs = listOf(
        SplitTab(1, "main", false), SplitTab(2, "main", false), SplitTab(3, "work", false), SplitTab(4, "work", false),
        SplitTab(5, "main", true),
    )

    @Test fun sanitizeKeepsConsistentSplitsAndClampsTheRatio() {
        val out = SplitOps.sanitize(mapOf("main" to SplitPair(1, 2, 0.9f), "work" to SplitPair(3, 4, 0.5f)), tabs, ws)
        assertEquals(mapOf("main" to SplitPair(1, 2, 0.75f), "work" to SplitPair(3, 4, 0.5f)), out)
    }

    @Test fun sanitizeDropsBrokenSplits() {
        val out = SplitOps.sanitize(
            mapOf(
                "main" to SplitPair(1, 99), // a tab is gone
                "work" to SplitPair(3, 2), // the tab 2 is in another workspace
                "gone" to SplitPair(1, 2), // unknown workspace
            ),
            tabs, ws,
        )
        assertTrue(out.isEmpty())
    }

    @Test fun sanitizeDropsPrivateSplitsUnlessAsked() {
        val withPrivate = mapOf("main" to SplitPair(1, 5))
        assertTrue(SplitOps.sanitize(withPrivate, tabs, ws).isEmpty())
        assertEquals(withPrivate, SplitOps.sanitize(withPrivate, tabs, ws, allowPrivate = true))
    }

    @Test fun sanitizeNeverUsesATabInTwoSplits() {
        val ids = listOf(SplitTab(1, "main", false), SplitTab(2, "main", false), SplitTab(3, "work", false))
        // Tab 2 would sit in two panes of two workspaces' pairs; the second claim is dropped.
        val out = SplitOps.sanitize(linkedMapOf("main" to SplitPair(1, 2), "work" to SplitPair(3, 2)), ids, ws)
        assertEquals(setOf("main"), out.keys)
    }
}
