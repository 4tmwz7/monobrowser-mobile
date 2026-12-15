package com.voluene.monobrowser.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MenuEditingTest {
    private val base = AppSettings()

    @Test fun shownEntriesTakeTheirOwnSlotsInTurn() {
        val order = listOf(MenuId.NEW_TAB, MenuId.PICTURE_IN_PICTURE, MenuId.SHARE, MenuId.FIND, MenuId.HISTORY)
        // PiP is not on screen: it keeps slot 1 while the others are rearranged around it.
        val out = MenuEditing.applyShownOrder(order, listOf(MenuId.HISTORY, MenuId.FIND, MenuId.SHARE, MenuId.NEW_TAB))
        assertEquals(listOf(MenuId.HISTORY, MenuId.PICTURE_IN_PICTURE, MenuId.FIND, MenuId.SHARE, MenuId.NEW_TAB), out)
    }

    @Test fun reorderKeepsEveryEntryExactlyOnce() {
        val shown = MenuLayout.order(emptyList()).filter { it != MenuId.PICTURE_IN_PICTURE }.reversed()
        val s = MenuEditing.reorder(base, shown)
        val order = MenuLayout.order(s.menuOrder)
        assertEquals(MenuId.entries.size, order.size)
        assertEquals(shown, order.filter { it != MenuId.PICTURE_IN_PICTURE })
    }

    @Test fun sizeCyclesThroughAllThree() {
        var s = base
        val seen = mutableListOf<MenuTileSize>()
        repeat(4) { s = MenuEditing.cycleSize(s, MenuId.FIND); seen += MenuLayout.size(s.menuTileSizes, MenuId.FIND) }
        assertEquals(listOf(MenuTileSize.WIDE, MenuTileSize.SMALL, MenuTileSize.NORMAL, MenuTileSize.WIDE), seen)
        // Back at NORMAL the entry is dropped from the stored map.
        assertTrue(MenuEditing.cycleSize(MenuEditing.cycleSize(MenuEditing.cycleSize(base, MenuId.FIND), MenuId.FIND), MenuId.FIND).menuTileSizes.isEmpty())
    }

    @Test fun settingsCannotBeHidden() {
        assertEquals(base, MenuEditing.hide(base, MenuId.SETTINGS))
        assertTrue(MenuId.FIND in MenuLayout.hidden(MenuEditing.hide(base, MenuId.FIND).menuHidden))
    }

    @Test fun hidingKeepsTheSlotAndRestoringPutsItLast() {
        val hidden = MenuEditing.hide(base, MenuId.NEW_TAB)
        assertEquals(MenuLayout.order(emptyList()), MenuLayout.order(hidden.menuOrder))
        val shown = MenuLayout.visible(hidden.menuOrder, hidden.menuHidden)
        assertFalse(MenuId.NEW_TAB in shown)
        val back = MenuEditing.restore(hidden, MenuId.NEW_TAB, shown)
        assertTrue(MenuLayout.hidden(back.menuHidden).isEmpty())
        assertEquals(MenuId.NEW_TAB, MenuLayout.visible(back.menuOrder, back.menuHidden).last())
    }

    @Test fun restoringAVisibleEntryChangesNothing() {
        assertEquals(base, MenuEditing.restore(base, MenuId.FIND, MenuLayout.order(emptyList())))
    }

    @Test fun resetClearsOrderHiddenAndSizes() {
        val s = MenuEditing.reorder(MenuEditing.cycleSize(MenuEditing.hide(base, MenuId.FIND), MenuId.SHARE), MenuId.entries.reversed())
        val r = MenuEditing.reset(s)
        assertTrue(r.menuOrder.isEmpty() && r.menuHidden.isEmpty() && r.menuTileSizes.isEmpty())
    }
}
