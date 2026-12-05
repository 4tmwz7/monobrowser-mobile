package com.voluene.monobrowser.ui.common

import com.voluene.monobrowser.settings.ToolbarPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowClassTest {
    @Test fun widthBreakpoints() {
        assertEquals(WidthClass.COMPACT, WindowClass.widthClass(320))
        assertEquals(WidthClass.COMPACT, WindowClass.widthClass(599))
        assertEquals(WidthClass.MEDIUM, WindowClass.widthClass(600))
        assertEquals(WidthClass.MEDIUM, WindowClass.widthClass(839))
        assertEquals(WidthClass.EXPANDED, WindowClass.widthClass(840))
        assertEquals(WidthClass.LARGE, WindowClass.widthClass(1200))
        assertEquals(WidthClass.EXTRA_LARGE, WindowClass.widthClass(1600))
        assertEquals(WidthClass.EXTRA_LARGE, WindowClass.widthClass(2560))
    }

    @Test fun heightBreakpoints() {
        assertEquals(HeightClass.COMPACT, WindowClass.heightClass(360))
        assertEquals(HeightClass.MEDIUM, WindowClass.heightClass(480))
        assertEquals(HeightClass.EXPANDED, WindowClass.heightClass(900))
    }

    private val smallPhone = WindowClass(320, 640)
    private val phone = WindowClass(411, 891)
    private val phoneLandscape = WindowClass(891, 411)
    private val foldCover = WindowClass(344, 882)
    private val foldInner = WindowClass(690, 829)
    private val tabletLandscape = WindowClass(1280, 800)
    private val dex = WindowClass(1920, 1032)

    @Test fun phonesKeepThePhoneLayout() {
        for (w in listOf(smallPhone, phone, foldCover)) {
            assertEquals(4, w.menuColumns)
            assertEquals(2, w.tabColumns)
            assertEquals(WindowClass.UNBOUNDED, w.sheetMaxWidthDp)
            assertEquals(WindowClass.UNBOUNDED, w.contentMaxWidthDp)
            assertEquals(WindowClass.UNBOUNDED, w.barMaxWidthDp)
            assertEquals(480, w.dialogMaxWidthDp)
            assertEquals(4, w.startTileColumns)
            assertFalse(w.twoPaneSettings)
            assertEquals(0.85f, w.glanceHeightFraction, 0f)
        }
    }

    @Test fun dexNeverStretchesSurfacesAcrossTheMonitor() {
        assertEquals(WidthClass.EXTRA_LARGE, dex.width)
        assertEquals(560, dex.dialogMaxWidthDp)
        assertEquals(720, dex.sheetMaxWidthDp)
        assertEquals(960, dex.contentMaxWidthDp)
        assertEquals(1024, dex.barMaxWidthDp)
        assertEquals(6, dex.menuColumns)
        assertTrue(dex.twoPaneSettings)
        // Menu tiles stay small: the capped sheet over 6 columns is 120 dp a tile, never 480.
        assertTrue(dex.sheetMaxWidthDp / dex.menuColumns <= 140)
        // Tab cards ~170-240 dp, not 620 dp.
        val card = (dex.widthDp - 16) / dex.tabColumns
        assertTrue("card $card dp", card in 170..280)
        assertEquals(0.65f, dex.glanceHeightFraction, 0f)
    }

    @Test fun unfoldedFoldAndTablets() {
        assertEquals(WidthClass.MEDIUM, foldInner.width)
        assertEquals(5, foldInner.menuColumns)
        assertEquals(3, foldInner.tabColumns) // ~225 dp cards
        assertEquals(640, foldInner.sheetMaxWidthDp)
        assertFalse(foldInner.twoPaneSettings)
        assertEquals(WidthClass.LARGE, tabletLandscape.width)
        assertTrue(tabletLandscape.twoPaneSettings)
        assertEquals(960, tabletLandscape.barMaxWidthDp)
    }

    @Test fun shortWindowsGetLandscapeCardsAndATallGlance() {
        assertEquals(HeightClass.COMPACT, phoneLandscape.height)
        assertTrue(phoneLandscape.tabCardRatio > 1f)
        assertTrue(phoneLandscape.glanceHeightFraction > 0.85f)
        assertEquals(0.72f, phone.tabCardRatio, 0f)
    }

    @Test fun largeFontMakesGridsCoarser() {
        val big = WindowClass(320, 640, fontScale = 2f)
        assertTrue(big.largeFont)
        assertEquals(3, big.menuColumns)
        assertEquals(3, big.startTileColumns)
        assertEquals(2, big.tabColumns)
        // A wide window with a big font: fewer, wider tab cards than at 1.0.
        assertTrue(WindowClass(1920, 1032, 1.5f).tabColumns < dex.tabColumns)
        // Normal font, normal phone: unchanged.
        assertEquals(4, WindowClass(411, 891, 1.15f).menuColumns)
    }

    @Test fun tabColumnsAreBounded() {
        assertEquals(2, WindowClass(200, 400).tabColumns)
        assertEquals(8, WindowClass(4000, 2000).tabColumns)
    }

    @Test fun barButtonsGiveWayOnlyAboveTheChromeFontCap() {
        assertEquals(Int.MAX_VALUE, WindowClass(360, 800, 1.5f).barMaxButtons)
        assertEquals(2, WindowClass(360, 800, 2.0f).barMaxButtons)
        assertEquals(4, WindowClass(540, 800, 2.0f).barMaxButtons)
        assertEquals(Int.MAX_VALUE, WindowClass(700, 800, 2.0f).barMaxButtons)
    }

    @Test fun startTwoPaneNeedsAWideLandscapeWindow() {
        // DeX / monitors / tablets / unfolded Fold held sideways.
        assertTrue(WindowClass(1920, 1080).startTwoPane)
        assertTrue(WindowClass(1280, 800).startTwoPane)
        assertTrue(WindowClass(1923, 1082).startTwoPane) // 2560x1440 at 213 dpi
        assertTrue(WindowClass(841, 673).startTwoPane) // Fold inner, landscape
        assertTrue(dex.startTwoPane)
        assertTrue(tabletLandscape.startTwoPane)
        // Phones in either orientation, Fold covers and the Fold held upright.
        assertFalse(WindowClass(411, 891).startTwoPane)
        assertFalse(WindowClass(891, 411).startTwoPane) // landscape but too short
        assertFalse(WindowClass(800, 360).startTwoPane)
        assertFalse(WindowClass(673, 841).startTwoPane)
        assertFalse(WindowClass(344, 882).startTwoPane)
        // Edges: 840 wide and 480 tall count, a square or portrait window never does.
        assertTrue(WindowClass(840, 480).startTwoPane)
        assertFalse(WindowClass(839, 480).startTwoPane)
        assertFalse(WindowClass(840, 479).startTwoPane)
        assertFalse(WindowClass(900, 900).startTwoPane)
        assertFalse(WindowClass(1000, 1200).startTwoPane)
    }

    @Test fun toolbarPositionAutoFollowsTheWindow() {
        val wide = WindowClass(1920, 1080)
        val phone = WindowClass(411, 891)
        assertTrue(ToolbarPosition.AUTO.isTop(wide))
        assertFalse(ToolbarPosition.AUTO.isTop(phone))
        assertFalse(ToolbarPosition.AUTO.isTop(WindowClass(891, 411)))
        assertTrue(ToolbarPosition.TOP.isTop(phone))
        assertFalse(ToolbarPosition.BOTTOM.isTop(wide))
    }

    @Test fun menuZoomControlIsForWideWindowsOnly() {
        assertTrue(WindowClass(1920, 1032).menuZoomControl) // DeX
        assertTrue(WindowClass(1280, 800).menuZoomControl) // tablet landscape
        assertTrue(WindowClass(841, 673).menuZoomControl) // Fold inner, landscape
        assertFalse(WindowClass(411, 891).menuZoomControl)
        assertFalse(WindowClass(891, 411).menuZoomControl) // phone landscape: short
        assertFalse(WindowClass(673, 841).menuZoomControl)
        assertFalse(WindowClass(344, 882).menuZoomControl)
    }

    @Test fun toolbarMenusHangFromATopBarOnWideWindowsOnly() {
        assertTrue(WindowClass(1920, 1032).sheetsAtTop(toolbarTop = true)) // DeX
        assertTrue(WindowClass(1280, 800).sheetsAtTop(toolbarTop = true))
        assertTrue(WindowClass(841, 673).sheetsAtTop(toolbarTop = true))
        assertFalse(WindowClass(1920, 1032).sheetsAtTop(toolbarTop = false)) // bar at the bottom: sheets rise from it
        assertFalse(WindowClass(411, 891).sheetsAtTop(toolbarTop = true)) // phone
        assertFalse(WindowClass(891, 411).sheetsAtTop(toolbarTop = true)) // phone landscape: short
        assertFalse(WindowClass(690, 829).sheetsAtTop(toolbarTop = true)) // Fold inner, portrait
    }

    @Test fun splitViewNeedsAWideAndNotShortWindow() {
        assertTrue(WindowClass(1920, 1032).supportsSplit) // DeX
        assertTrue(WindowClass(1280, 800).supportsSplit) // tablet landscape
        assertTrue(WindowClass(841, 673).supportsSplit) // Fold inner, landscape
        assertTrue(WindowClass(720, 420).supportsSplit) // exactly the limits
        assertFalse(WindowClass(719, 800).supportsSplit)
        assertFalse(WindowClass(1000, 419).supportsSplit)
        assertFalse(WindowClass(891, 411).supportsSplit) // phone landscape: short
        assertFalse(WindowClass(673, 841).supportsSplit) // Fold inner, portrait
        assertFalse(WindowClass(411, 891).supportsSplit)
        assertFalse(WindowClass(344, 882).supportsSplit)
        assertTrue(WindowClass.isSplitSupported(720, 420))
    }

    @Test fun barSideInsetIsTheSpaceBesideTheCentredRow() {
        assertEquals(0, WindowClass(411, 891).barSideInsetDp) // phone: the row fills the window
        assertEquals(0, WindowClass(700, 900).barSideInsetDp)
        assertEquals(30, WindowClass(900, 600).barSideInsetDp) // expanded: 840 dp row
        assertEquals((1920 - 1024) / 2, WindowClass(1920, 1080).barSideInsetDp) // DeX
    }
}
