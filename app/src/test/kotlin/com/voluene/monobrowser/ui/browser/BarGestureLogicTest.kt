package com.voluene.monobrowser.ui.browser

import com.voluene.monobrowser.settings.BarGesture
import com.voluene.monobrowser.settings.BarItem
import com.voluene.monobrowser.settings.BarStyle
import com.voluene.monobrowser.settings.GestureAction
import com.voluene.monobrowser.settings.GestureBindings
import com.voluene.monobrowser.settings.GesturePreset
import com.voluene.monobrowser.ui.browser.BarGestureLogic.Mode
import com.voluene.monobrowser.ui.browser.BarGestureLogic.SideTarget
import com.voluene.monobrowser.ui.common.NavigationMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BarGestureLogicTest {
    @Test fun sidewaysSwipesAreRightAndLeft() {
        assertEquals(BarGesture.SWIPE_RIGHT, BarGestureLogic.resolve(20f, 4f, toolbarTop = false))
        assertEquals(BarGesture.SWIPE_LEFT, BarGestureLogic.resolve(-20f, -4f, toolbarTop = true))
        // a tie is horizontal, like BarSwipe.axis
        assertEquals(BarGesture.SWIPE_RIGHT, BarGestureLogic.resolve(10f, 10f, toolbarTop = false))
    }

    @Test fun upIsTowardsThePageForAnyBarPosition() {
        assertEquals(BarGesture.SWIPE_UP, BarGestureLogic.resolve(2f, -30f, toolbarTop = false))
        assertNull(BarGestureLogic.resolve(2f, 30f, toolbarTop = false))
        assertEquals(BarGesture.SWIPE_UP, BarGestureLogic.resolve(2f, 30f, toolbarTop = true))
        assertNull(BarGestureLogic.resolve(2f, -30f, toolbarTop = true))
    }

    @Test fun newSetModes() {
        assertEquals(Mode.SIDEBAR, BarGestureLogic.mode(BarGesture.SWIPE_RIGHT, GestureAction.TAB_SIDEBAR))
        assertEquals(Mode.SLIDE_TABS, BarGestureLogic.mode(BarGesture.SWIPE_LEFT, GestureAction.PREVIOUS_USED_TAB))
        assertEquals(Mode.NEW_TAB, BarGestureLogic.mode(BarGesture.SWIPE_UP, GestureAction.NEW_TAB))
    }

    @Test fun classicSetModes() {
        assertEquals(Mode.SLIDE_TABS, BarGestureLogic.mode(BarGesture.SWIPE_RIGHT, GestureAction.NEIGHBOUR_TABS))
        assertEquals(Mode.SLIDE_TABS, BarGestureLogic.mode(BarGesture.SWIPE_LEFT, GestureAction.NEIGHBOUR_TABS))
        assertEquals(Mode.TAB_GRID, BarGestureLogic.mode(BarGesture.SWIPE_UP, GestureAction.TAB_GRID))
    }

    @Test fun interactiveActionsOnTheWrongSwipeAreInstant() {
        assertEquals(Mode.INSTANT, BarGestureLogic.mode(BarGesture.SWIPE_LEFT, GestureAction.TAB_SIDEBAR))
        assertEquals(Mode.INSTANT, BarGestureLogic.mode(BarGesture.SWIPE_RIGHT, GestureAction.NEW_TAB))
        assertEquals(Mode.INSTANT, BarGestureLogic.mode(BarGesture.SWIPE_LEFT, GestureAction.TAB_GRID))
        assertEquals(Mode.INSTANT, BarGestureLogic.mode(BarGesture.SWIPE_UP, GestureAction.PREVIOUS_USED_TAB))
    }

    @Test fun plainActionsAreInstantAndNoneIsSwallowed() {
        for (a in listOf(GestureAction.BACK, GestureAction.FORWARD, GestureAction.RELOAD, GestureAction.CLOSE_TAB)) {
            for (g in BarGesture.entries) assertEquals(Mode.INSTANT, BarGestureLogic.mode(g, a))
        }
        for (g in BarGesture.entries) assertEquals(Mode.NONE, BarGestureLogic.mode(g, GestureAction.NONE))
    }

    @Test fun aSplitViewCannotSlideItsPage() {
        assertEquals(Mode.INSTANT, BarGestureLogic.mode(BarGesture.SWIPE_LEFT, GestureAction.NEIGHBOUR_TABS, slide = false))
        assertEquals(Mode.INSTANT, BarGestureLogic.mode(BarGesture.SWIPE_RIGHT, GestureAction.PREVIOUS_USED_TAB, slide = false))
        // the overlays do not move the page: unchanged
        assertEquals(Mode.SIDEBAR, BarGestureLogic.mode(BarGesture.SWIPE_RIGHT, GestureAction.TAB_SIDEBAR, slide = false))
    }

    @Test fun everyAllowedPairHasAMode() {
        for (g in BarGesture.entries) for (a in com.voluene.monobrowser.settings.GestureBindings.allowed(g)) {
            BarGestureLogic.mode(g, a) // must not throw
        }
    }

    @Test fun sideTargets() {
        assertEquals(SideTarget.NEIGHBOUR, BarGestureLogic.sideTarget(GestureAction.NEIGHBOUR_TABS, BarGesture.SWIPE_LEFT))
        assertEquals(SideTarget.USED_BEFORE, BarGestureLogic.sideTarget(GestureAction.PREVIOUS_USED_TAB, BarGesture.SWIPE_RIGHT))
        assertEquals(SideTarget.NONE, BarGestureLogic.sideTarget(GestureAction.TAB_SIDEBAR, BarGesture.SWIPE_RIGHT))
        assertEquals(SideTarget.NONE, BarGestureLogic.sideTarget(GestureAction.NEIGHBOUR_TABS, BarGesture.SWIPE_UP))
    }

    @Test fun instantSwipeRunsOnDistanceOrFlick() {
        assertTrue(BarGestureLogic.instantRuns(120f, 0f, 100f, 1000f, 40f))
        assertFalse(BarGestureLogic.instantRuns(60f, 200f, 100f, 1000f, 40f))
        assertTrue(BarGestureLogic.instantRuns(60f, 1500f, 100f, 1000f, 40f))
        assertFalse(BarGestureLogic.instantRuns(20f, 1500f, 100f, 1000f, 40f)) // too short even for a flick
        assertFalse(BarGestureLogic.instantRuns(-80f, -1500f, 100f, 1000f, 40f)) // the wrong way
    }

    @Test fun instantOffsetIsDampedAndBounded() {
        val o = BarGestureLogic.instantOffset(500f, 60f)
        assertTrue(o in 1f..60f)
        assertEquals(0f, BarGestureLogic.instantOffset(0f, 60f), 0f)
    }

    // ---- sidebar ----

    @Test fun sidebarWidthIsEightyPercentCappedAt360() {
        assertEquals(328.8f, SidebarMath.widthDp(411f), 0.01f)
        assertEquals(360f, SidebarMath.widthDp(800f), 0f)
        assertEquals(256f, SidebarMath.widthDp(320f), 0.01f)
    }

    @Test fun sidebarProgressIsClamped() {
        assertEquals(0.5f, SidebarMath.progress(150f, 300f), 0f)
        assertEquals(1f, SidebarMath.progress(900f, 300f), 0f)
        assertEquals(0f, SidebarMath.progress(-5f, 300f), 0f)
        assertEquals(0f, SidebarMath.progress(50f, 0f), 0f)
    }

    @Test fun sidebarOpensPastAThirdOrOnAFlickRight() {
        assertTrue(SidebarMath.shouldOpen(0.4f, 0f, 1000f))
        assertFalse(SidebarMath.shouldOpen(0.2f, 100f, 1000f))
        assertTrue(SidebarMath.shouldOpen(0.1f, 1500f, 1000f))
        assertFalse(SidebarMath.shouldOpen(0.9f, -1500f, 1000f)) // flung back shut
    }

    @Test fun sidebarStaysOpenUnlessDraggedFarOrFlungShut() {
        assertTrue(SidebarMath.shouldStayOpen(0.8f, 0f, 1000f))
        assertFalse(SidebarMath.shouldStayOpen(0.4f, 0f, 1000f))
        assertFalse(SidebarMath.shouldStayOpen(0.95f, -1500f, 1000f))
        assertTrue(SidebarMath.shouldStayOpen(0.3f, 1500f, 1000f))
    }

    // ---- new tab pull ----

    @Test fun newTabCommitsPastTheThreshold() {
        // 15 % of 800 px = 120 px
        assertTrue(NewTabPull.shouldCommit(121f, 0f, 800f, 1000f, 40f))
        assertFalse(NewTabPull.shouldCommit(119f, 0f, 800f, 1000f, 40f))
    }

    /** A 1080x2424 phone at density 2.625: the drags of the bug report. */
    @Test fun newTabSlowDragCommitsAndShortOneCancels() {
        val density = 2.625f
        fun commits(travel: Float, velocity: Float) =
            NewTabPull.shouldCommit(travel, velocity, 2424f, 600f * density, 24f * density, NewTabPull.COMMIT_MAX_DP * density)
        assertTrue(commits(394f, 800f)) // 415 px in 500 ms, less the touch slop
        assertTrue(commits(394f, 0f)) // ... or held still before lifting
        assertTrue(commits(100f, 2000f)) // fast fling, moderate distance
        assertFalse(commits(65f, 200f)) // a short drag
        assertFalse(commits(20f, 3000f)) // barely moved
    }

    @Test fun newTabFlickBackCancels() {
        assertFalse(NewTabPull.shouldCommit(500f, -1800f, 800f, 1000f, 40f))
    }

    @Test fun newTabCommitsOnAFlick() {
        assertTrue(NewTabPull.shouldCommit(80f, 1800f, 800f, 1000f, 40f))
        assertFalse(NewTabPull.shouldCommit(20f, 1800f, 800f, 1000f, 40f))
        assertFalse(NewTabPull.shouldCommit(80f, -1800f, 800f, 1000f, 40f))
    }

    @Test fun newTabDistanceIsCappedOnTallWindows() {
        // 15 % of 4000 px would be 600 px; the cap keeps it at 400
        assertTrue(NewTabPull.shouldCommit(400f, 0f, 4000f, 1000f, 40f, maxPx = 400f))
        assertFalse(NewTabPull.shouldCommit(399f, 0f, 4000f, 1000f, 40f, maxPx = 400f))
    }

    @Test fun newTabProgressFollowsTheFinger() {
        assertEquals(0.25f, NewTabPull.progress(200f, 800f), 0f)
        assertEquals(1f, NewTabPull.progress(2000f, 800f), 0f)
        assertEquals(0f, NewTabPull.progress(-3f, 800f), 0f)
    }

    // ---- floating bar ----

    @Test fun autoFloatsOnlyWithGestureNavigation() {
        assertTrue(FloatingBar.isFloating(BarStyle.AUTO, NavigationMode.GESTURES))
        assertFalse(FloatingBar.isFloating(BarStyle.AUTO, NavigationMode.BUTTONS))
    }

    @Test fun fixedStylesIgnoreTheNavigationMode() {
        for (nav in NavigationMode.entries) {
            assertTrue(FloatingBar.isFloating(BarStyle.FLOATING, nav))
            assertFalse(FloatingBar.isFloating(BarStyle.DOCKED, nav))
        }
    }

    @Test fun counterAndMenuGoBesideThePill() {
        val (inside, aside) = FloatingBar.split(listOf(BarItem.BACK, BarItem.FORWARD, BarItem.ADDRESS, BarItem.RELOAD, BarItem.MENU, BarItem.TABS))
        assertEquals(listOf(BarItem.BACK, BarItem.FORWARD, BarItem.ADDRESS, BarItem.RELOAD), inside)
        assertEquals(listOf(BarItem.MENU, BarItem.TABS), aside)
    }

    @Test fun thePillIsNeverEmpty() {
        val (inside, aside) = FloatingBar.split(listOf(BarItem.TABS, BarItem.MENU))
        assertEquals(listOf(BarItem.TABS, BarItem.MENU), inside)
        assertTrue(aside.isEmpty())
    }

    @Test fun aNewTabOpensAtTheEndOnlyForTheNeighbourSwipe() {
        assertTrue(BarGestureLogic.newTabAtEnd(GestureBindings.preset(GesturePreset.CLASSIC)))
        assertFalse(BarGestureLogic.newTabAtEnd(GestureBindings.preset(GesturePreset.NEW)))
    }

    @Test fun sidebarBlurStepsThroughAFewStrengths() {
        assertEquals(0f, SidebarMath.blurRadius(0f, 60f), 0f)
        assertEquals(20f, SidebarMath.blurRadius(0.05f, 60f), 0.001f)
        assertEquals(20f, SidebarMath.blurRadius(0.33f, 60f), 0.001f)
        assertEquals(40f, SidebarMath.blurRadius(0.5f, 60f), 0.001f)
        assertEquals(60f, SidebarMath.blurRadius(1f, 60f), 0.001f)
        assertEquals(60f, SidebarMath.blurRadius(1.2f, 60f), 0.001f)
        val distinct = (0..100).map { SidebarMath.blurRadius(it / 100f, 60f) }.distinct()
        assertEquals(SidebarMath.BLUR_LEVELS + 1, distinct.size)
    }
}
