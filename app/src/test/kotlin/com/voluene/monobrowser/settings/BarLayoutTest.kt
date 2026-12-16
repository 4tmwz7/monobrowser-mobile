package com.voluene.monobrowser.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BarLayoutTest {
    @Test fun defaultIsTheOldFixedRow() {
        assertEquals(
            listOf(BarItem.BACK, BarItem.FORWARD, BarItem.ADDRESS, BarItem.RELOAD, BarItem.MENU, BarItem.TABS),
            BarLayout.sanitize(BarLayout.DEFAULT),
        )
        assertEquals(BarLayout.DEFAULT, BarLayout.parse(AppSettings().barItems))
        assertEquals(BarLayout.DEFAULT, AppSettings().barLayout)
    }

    @Test fun duplicatesAndUnknownNamesAreDropped() {
        val parsed = BarLayout.parse(listOf("BACK", "FUTURE", "BACK", "ADDRESS", "ADDRESS", "MENU", ""))
        assertEquals(listOf(BarItem.BACK, BarItem.ADDRESS, BarItem.MENU), parsed)
    }

    @Test fun addressAndMenuAreAlwaysThere() {
        assertEquals(listOf(BarItem.BACK, BarItem.FORWARD, BarItem.ADDRESS, BarItem.TABS, BarItem.MENU), BarLayout.sanitize(listOf(BarItem.BACK, BarItem.FORWARD, BarItem.TABS)))
        val empty = BarLayout.sanitize(emptyList())
        assertEquals(listOf(BarItem.ADDRESS, BarItem.MENU), empty)
        assertEquals(listOf(BarItem.ADDRESS, BarItem.MENU), BarLayout.parse(listOf("NOPE")))
        assertEquals(1, BarLayout.sanitize(listOf(BarItem.ADDRESS, BarItem.BACK, BarItem.ADDRESS, BarItem.MENU)).count { it == BarItem.ADDRESS })
    }

    @Test fun buttonCountIsLimitedAndMandatoryItemsSurvive() {
        val all = BarItem.entries.filter { it != BarItem.ADDRESS && it != BarItem.MENU } + listOf(BarItem.ADDRESS, BarItem.MENU)
        val result = BarLayout.sanitize(all)
        // The tab counter is kept on top of the limit (it can be hidden); what is drawn never passes it.
        assertEquals(BarLayout.MAX_BUTTONS, result.count { it != BarItem.ADDRESS && it != BarItem.TABS })
        assertTrue(BarItem.TABS in result)
        val drawn = BarLayout.shown(result, swipeOpensTabs = false, tabsChosen = false)
        assertEquals(BarLayout.MAX_BUTTONS, drawn.count { it != BarItem.ADDRESS })
        assertTrue(BarItem.TABS in drawn)
        assertTrue(BarItem.ADDRESS in result)
        assertTrue(BarItem.MENU in result)
        // Surplus optional items come off the end of the row.
        assertEquals(BarItem.BACK, result.first())
    }

    @Test fun removeKeepsMandatoryItems() {
        assertSame(BarLayout.DEFAULT, BarLayout.remove(BarLayout.DEFAULT, BarItem.ADDRESS))
        assertSame(BarLayout.DEFAULT, BarLayout.remove(BarLayout.DEFAULT, BarItem.MENU))
        assertFalse(BarItem.TABS in BarLayout.remove(BarLayout.DEFAULT, BarItem.TABS))
    }

    @Test fun addRespectsTheLimit() {
        val full = BarLayout.DEFAULT // 5 buttons + address
        val seven = BarLayout.add(full, BarItem.SHARE)
        assertTrue(BarItem.SHARE in seven)
        assertFalse(BarLayout.canAdd(seven))
        assertSame(seven, BarLayout.add(seven, BarItem.NEW_TAB))
        assertSame(full, BarLayout.add(full, BarItem.BACK))
        assertEquals(listOf(BarItem.NEW_TAB, BarItem.BOOKMARKS, BarItem.BOOKMARK, BarItem.SHARE), BarLayout.available(BarLayout.DEFAULT))
    }

    @Test fun moveClampsToTheRow() {
        val moved = BarLayout.move(BarLayout.DEFAULT, 0, 1)
        assertEquals(listOf(BarItem.FORWARD, BarItem.BACK, BarItem.ADDRESS, BarItem.RELOAD, BarItem.MENU, BarItem.TABS), moved)
        assertSame(BarLayout.DEFAULT, BarLayout.move(BarLayout.DEFAULT, 0, -1))
        assertSame(BarLayout.DEFAULT, BarLayout.move(BarLayout.DEFAULT, 5, 3)) // already last
        assertEquals(BarItem.TABS, BarLayout.move(BarLayout.DEFAULT, 5, -9).first())
        assertSame(BarLayout.DEFAULT, BarLayout.move(BarLayout.DEFAULT, 99, 1))
    }

    @Test fun settingsSanitizeAndOldFilesLoad() {
        val old = SettingsCodec.decode("""{"toolbarPosition":"TOP"}""")!!
        assertEquals(BarLayout.DEFAULT, old.barLayout)
        val broken = SettingsCodec.decode("""{"barItems":["SHARE","BOGUS","SHARE"]}""")!!
        assertTrue(BarItem.ADDRESS in broken.barLayout && BarItem.MENU in broken.barLayout)
        assertEquals(broken.barLayout, SettingsCodec.decode(SettingsCodec.encode(broken))!!.barLayout)
    }

    @Test fun limitKeepsNavigationAndTabsInOrder() {
        val navigation = listOf(BarItem.BACK, BarItem.FORWARD, BarItem.ADDRESS, BarItem.MENU, BarItem.TABS)
        // Default row: back, forward, the menu and the tab counter stay however few buttons fit; reload gives way.
        assertEquals(navigation, BarLayout.limit(BarLayout.DEFAULT, 2))
        assertEquals(navigation, BarLayout.limit(BarLayout.DEFAULT, 4))
        // Enough room: unchanged.
        assertSame(BarLayout.DEFAULT, BarLayout.limit(BarLayout.DEFAULT, Int.MAX_VALUE))
        // Never below the mandatory items, even for 0.
        assertEquals(listOf(BarItem.ADDRESS, BarItem.MENU), BarLayout.limit(listOf(BarItem.SHARE, BarItem.ADDRESS, BarItem.MENU), 0))
    }

    @Test fun theSwipeReplacesTheTabButtonUnlessTheUserChoseIt() {
        val without = BarLayout.DEFAULT - BarItem.TABS
        assertEquals(without, BarLayout.shown(BarLayout.DEFAULT, swipeOpensTabs = true, tabsChosen = false))
        assertSame(BarLayout.DEFAULT, BarLayout.shown(BarLayout.DEFAULT, swipeOpensTabs = true, tabsChosen = true))
        assertSame(BarLayout.DEFAULT, BarLayout.shown(BarLayout.DEFAULT, swipeOpensTabs = false, tabsChosen = false))
    }

    @Test fun thePresetDecidesAboutTheTabButton() {
        val swipe = AppSettings(gesturePreset = GesturePreset.NEW)
        assertTrue(swipe.swipeOpensTabs)
        assertFalse(BarItem.TABS in swipe.shownBarLayout)
        val classic = GestureBindings.apply(swipe, GesturePreset.CLASSIC)
        assertFalse(classic.swipeOpensTabs)
        assertTrue(BarItem.TABS in classic.shownBarLayout)
        // The saved row is untouched, and the choice survives a save.
        assertEquals(BarLayout.DEFAULT, swipe.barLayout)
        val chosen = swipe.copy(tabsButtonChosen = true)
        assertTrue(BarItem.TABS in SettingsCodec.decode(SettingsCodec.encode(chosen))!!.shownBarLayout)
    }

    @Test fun theEditorsSwitchActsOnWhatIsShown() {
        val hidden = BarLayout.Choice(BarLayout.DEFAULT, tabsChosen = false)
        // Hidden by the swipe: it reads as off, and switching it on keeps it.
        val on = BarLayout.toggle(hidden, BarItem.TABS, swipeOpensTabs = true)
        assertEquals(BarLayout.Choice(BarLayout.DEFAULT, true), on)
        val off = BarLayout.toggle(on, BarItem.TABS, swipeOpensTabs = true)
        assertEquals(BarLayout.Choice(BarLayout.DEFAULT - BarItem.TABS, false), off)
        // Another element's switch leaves the choice alone.
        assertEquals(on.tabsChosen, BarLayout.toggle(on, BarItem.RELOAD, swipeOpensTabs = true).tabsChosen)
        // With the classic gestures the switch is a plain one.
        assertEquals(off.items, BarLayout.toggle(hidden, BarItem.TABS, swipeOpensTabs = false).items)
    }

    @Test fun movingKeepsTheHiddenElementInPlace() {
        val items = listOf(BarItem.BACK, BarItem.TABS, BarItem.ADDRESS, BarItem.MENU)
        val visible = items - BarItem.TABS
        assertEquals(listOf(BarItem.ADDRESS, BarItem.TABS, BarItem.BACK, BarItem.MENU), BarLayout.moveShown(items, visible, BarItem.BACK, 1))
        assertEquals(BarLayout.move(items, 0, 1), BarLayout.moveShown(items, items, BarItem.BACK, 1))
    }

    private fun buttons(items: List<BarItem>) = items.count { it != BarItem.ADDRESS }

    @Test fun aHiddenCounterTakesNoPlaceOnTheRow() {
        var choice = BarLayout.Choice(BarLayout.DEFAULT, tabsChosen = false)
        choice = BarLayout.toggle(choice, BarItem.NEW_TAB, swipeOpensTabs = true)
        choice = BarLayout.toggle(choice, BarItem.BOOKMARKS, swipeOpensTabs = true)
        val visible = BarLayout.shown(choice.items, swipeOpensTabs = true, tabsChosen = false)
        assertEquals(BarLayout.MAX_BUTTONS, buttons(visible))
        assertTrue(BarItem.BOOKMARKS in visible)
        // Full now: neither another button nor the counter goes on.
        assertEquals(choice, BarLayout.toggle(choice, BarItem.SHARE, swipeOpensTabs = true))
        assertEquals(choice, BarLayout.toggle(choice, BarItem.TABS, swipeOpensTabs = true))
        // The row survives a save.
        val saved = AppSettings(barItems = BarLayout.ids(choice.items))
        assertEquals(choice.items, SettingsCodec.decode(SettingsCodec.encode(saved))!!.barLayout)
        // Classic gestures draw the counter, within the limit; the last added button stays saved.
        val classic = BarLayout.shown(choice.items, swipeOpensTabs = false, tabsChosen = false)
        assertEquals(BarLayout.MAX_BUTTONS, buttons(classic))
        assertTrue(BarItem.TABS in classic)
        assertFalse(BarItem.BOOKMARKS in classic)
        assertEquals(choice, BarLayout.toggle(choice, BarItem.BOOKMARKS, swipeOpensTabs = false))
    }

    @Test fun theCounterSwitchedWithClassicGesturesDoesNotStick() {
        val start = BarLayout.Choice(BarLayout.DEFAULT, tabsChosen = false)
        val off = BarLayout.toggle(start, BarItem.TABS, swipeOpensTabs = false)
        val on = BarLayout.toggle(off, BarItem.TABS, swipeOpensTabs = false)
        assertTrue(BarItem.TABS in on.items)
        assertFalse(on.tabsChosen)
        assertFalse(BarItem.TABS in BarLayout.shown(on.items, swipeOpensTabs = true, tabsChosen = on.tabsChosen))
    }
}
