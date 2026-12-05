package com.voluene.monobrowser.ui.tabs

import com.voluene.monobrowser.browser.SplitPair
import com.voluene.monobrowser.browser.Tab
import com.voluene.monobrowser.settings.TabBarMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TabStripLogicTest {
    @Test fun neverOnPhonesOrNarrowWindows() {
        assertEquals(StripPlacement.NONE, TabStripLogic.placement(TabBarMode.TOP, 412, 915, pip = false))
        assertEquals(StripPlacement.NONE, TabStripLogic.placement(TabBarMode.TOP, 915, 412, pip = false)) // phone held sideways
        assertEquals(StripPlacement.NONE, TabStripLogic.placement(TabBarMode.SIDE, 839, 900, pip = false))
        assertEquals(StripPlacement.TOP, TabStripLogic.placement(TabBarMode.TOP, 840, 480, pip = false))
        assertEquals(StripPlacement.SIDE, TabStripLogic.placement(TabBarMode.SIDE, 1920, 1080, pip = false))
    }

    @Test fun offAndPictureInPictureShowNothing() {
        assertEquals(StripPlacement.NONE, TabStripLogic.placement(TabBarMode.OFF, 1920, 1080, pip = false))
        assertEquals(StripPlacement.NONE, TabStripLogic.placement(TabBarMode.TOP, 1920, 1080, pip = true))
    }

    @Test fun whatIsLeftForThePage() {
        assertEquals(1920 - 240, TabStripLogic.contentWidthDp(1920, StripPlacement.SIDE, collapsed = false))
        assertEquals(1920 - 56, TabStripLogic.contentWidthDp(1920, StripPlacement.SIDE, collapsed = true))
        assertEquals(1920, TabStripLogic.contentWidthDp(1920, StripPlacement.TOP, collapsed = false))
        assertEquals(1080 - 36, TabStripLogic.contentHeightDp(1080, StripPlacement.TOP))
        assertEquals(1080, TabStripLogic.contentHeightDp(1080, StripPlacement.SIDE))
    }

    @Test fun fewTabsAreAsWideAsTheyMayBe() {
        val w = TabStripLogic.widths(3, activeIsNormal = true, availableDp = 1500f)
        assertEquals(TabStripLogic.TAB_MAX_DP, w.slot, 0.01f)
        assertEquals(TabStripLogic.TAB_MAX_DP, w.active, 0.01f)
    }

    @Test fun tabsShrinkToShareTheRoom() {
        val w = TabStripLogic.widths(10, activeIsNormal = true, availableDp = 1500f)
        assertEquals((1500f - 9 * TabStripLogic.GAP_DP) / 10, w.slot, 0.01f)
    }

    @Test fun crowdedStripKeepsTheActiveTabReadableAndScrollsAtTheMinimum() {
        val w = TabStripLogic.widths(60, activeIsNormal = true, availableDp = 1000f)
        assertEquals(TabStripLogic.TAB_MIN_DP, w.slot, 0.01f)
        assertEquals(TabStripLogic.ACTIVE_MIN_DP, w.active, 0.01f)
        // Not so crowded: the others give way for the active one, which fits exactly.
        val v = TabStripLogic.widths(12, activeIsNormal = true, availableDp = 900f)
        val total = v.slot * 11 + v.active + TabStripLogic.GAP_DP * 11
        assertTrue(total <= 900.5f)
        assertEquals(TabStripLogic.ACTIVE_MIN_DP, v.active, 0.01f)
    }

    @Test fun activePinnedTabDoesNotWidenTheOthers() {
        val w = TabStripLogic.widths(40, activeIsNormal = false, availableDp = 800f)
        assertEquals(w.slot, w.active, 0.01f)
    }

    @Test fun noNormalTabs() {
        assertEquals(TabStripLogic.TAB_MAX_DP, TabStripLogic.widths(0, false, 100f).slot, 0.01f)
    }

    @Test fun widthByKind() {
        val w = StripWidths(120f, 150f)
        assertEquals(TabStripLogic.PINNED_DP, TabStripLogic.tabWidth(Tab(1, pinned = true), active = true, widths = w), 0f)
        assertEquals(150f, TabStripLogic.tabWidth(Tab(2), active = true, widths = w), 0f)
        assertEquals(120f, TabStripLogic.tabWidth(Tab(3), active = false, widths = w), 0f)
    }

    @Test fun whatATabShowsAtItsWidth() {
        assertTrue(TabStripLogic.showsTitle(200f, pinned = false))
        assertFalse(TabStripLogic.showsTitle(60f, pinned = false))
        assertFalse(TabStripLogic.showsTitle(200f, pinned = true)) // pinned: icon only
        // Close: hover on an inactive wide tab, always on the active one, never on a pinned or tiny one.
        assertTrue(TabStripLogic.showsClose(120f, pinned = false, active = false, hovered = true))
        assertFalse(TabStripLogic.showsClose(120f, pinned = false, active = false, hovered = false))
        assertTrue(TabStripLogic.showsClose(120f, pinned = false, active = true, hovered = false))
        assertFalse(TabStripLogic.showsClose(50f, pinned = false, active = false, hovered = true))
        assertFalse(TabStripLogic.showsClose(120f, pinned = true, active = true, hovered = true))
        assertTrue(TabStripLogic.showsAudio(120f, true))
        assertFalse(TabStripLogic.showsAudio(60f, true))
        assertFalse(TabStripLogic.showsAudio(120f, false))
    }

    @Test fun revealOnlyWhatIsCutOff() {
        assertNull(TabStripLogic.revealIndex(5, 3, 8))
        assertEquals(1, TabStripLogic.revealIndex(1, 3, 8))
        assertEquals(12, TabStripLogic.revealIndex(12, 3, 8))
        assertNull(TabStripLogic.revealIndex(-1, 3, 8))
        assertEquals(4, TabStripLogic.revealIndex(4, -1, -1)) // nothing laid out yet
    }

    @Test fun dragOverASlot() {
        val slots = listOf(StripSlot(1L, 0f, 100f), StripSlot(2L, 102f, 100f), StripSlot(3L, 204f, 100f))
        assertEquals(2L, TabStripLogic.slotAt(slots, 150f, except = 1L))
        assertNull(TabStripLogic.slotAt(slots, 150f, except = 2L)) // over itself
        assertNull(TabStripLogic.slotAt(slots, 101f, except = null)) // in the gap
        assertNull(TabStripLogic.slotAt(slots, 400f, except = null))
        assertEquals(3L, TabStripLogic.slotAt(slots, 204f, except = null))
    }

    @Test fun edgeScroll() {
        assertEquals(0f, TabStripLogic.edgeScroll(500f, 1000f, 50f, 700f), 0f)
        assertEquals(-700f, TabStripLogic.edgeScroll(0f, 1000f, 50f, 700f), 0.01f)
        assertEquals(-350f, TabStripLogic.edgeScroll(25f, 1000f, 50f, 700f), 0.01f)
        assertEquals(700f, TabStripLogic.edgeScroll(1000f, 1000f, 50f, 700f), 0.01f)
        assertEquals(0f, TabStripLogic.edgeScroll(10f, 0f, 50f, 700f), 0f)
    }

    @Test fun wheelScrollsAlongTheStrip() {
        assertEquals(56f, TabStripLogic.wheelScroll(0f, 1f, 56f), 0f)
        assertEquals(-112f, TabStripLogic.wheelScroll(0f, -2f, 56f), 0f)
        assertEquals(56f, TabStripLogic.wheelScroll(1f, 0f, 56f), 0f)
        assertEquals(0f, TabStripLogic.wheelScroll(0f, 0f, 56f), 0f)
        // A source that reports pixels instead of notches moves a few tabs at most.
        assertEquals(168f, TabStripLogic.wheelScroll(0f, 64f, 56f), 0f)
        assertEquals(-168f, TabStripLogic.wheelScroll(-100f, 0f, 56f), 0f)
    }

    @Test fun splitMarks() {
        val split = SplitPair(1, 2)
        assertEquals(StripMark.FOCUSED_PANE, TabStripLogic.mark(1, 1, split))
        assertEquals(StripMark.OTHER_PANE, TabStripLogic.mark(2, 1, split))
        assertEquals(StripMark.NONE, TabStripLogic.mark(3, 1, split))
        assertEquals(StripMark.NONE, TabStripLogic.mark(1, 1, null))
    }

    @Test fun labelsAndTooltips() {
        assertEquals("Title", TabStripLogic.label("Title", "a.com", "Untitled"))
        assertEquals("a.com", TabStripLogic.label("", "a.com", "Untitled"))
        assertEquals("Untitled", TabStripLogic.label("", "", "Untitled"))
        assertEquals("", TabStripLogic.tooltipUrl(Tab(1, url = "about:blank")))
        assertEquals("https://a.com/x", TabStripLogic.tooltipUrl(Tab(1, url = "https://a.com/x")))
    }

    @Test fun sideWidth() {
        assertEquals(240, TabStripLogic.sideWidthDp(false))
        assertEquals(56, TabStripLogic.sideWidthDp(true))
    }
}
