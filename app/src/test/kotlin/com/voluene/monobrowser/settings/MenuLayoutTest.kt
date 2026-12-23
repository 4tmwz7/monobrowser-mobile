package com.voluene.monobrowser.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MenuLayoutTest {
    @Test fun defaultShowsEverythingInDefaultOrder() {
        assertEquals(MenuLayout.DEFAULT_ORDER, MenuLayout.visible(emptyList(), emptyList()))
        // Every entry exactly once: a new MenuId must also be placed in DEFAULT_ORDER.
        assertEquals(MenuId.entries.toSet(), MenuLayout.DEFAULT_ORDER.toSet())
        assertEquals(MenuId.entries.size, MenuLayout.DEFAULT_ORDER.size)
    }

    @Test fun collapsedPartHoldsTheHubsAndTopPageActions() {
        val head = MenuLayout.DEFAULT_ORDER.filter { it != MenuId.PICTURE_IN_PICTURE }.take(7)
        assertEquals(
            listOf(MenuId.BOOKMARKS, MenuId.HISTORY, MenuId.DOWNLOADS, MenuId.SETTINGS, MenuId.BOOKMARK_TOGGLE, MenuId.FIND, MenuId.HIDE_BAR),
            head,
        )
        // While a video plays, the video tile takes the 7th slot and "Hide bar" folds behind "More" (Share always does).
        assertEquals(MenuId.PICTURE_IN_PICTURE, MenuLayout.DEFAULT_ORDER[6])
    }

    @Test fun theOldDefaultWrittenOutMigratesToTheNewDefault() {
        val legacy = MenuId.entries.map { it.name }
        assertEquals(emptyList<String>(), MenuLayout.sanitizeOrder(legacy))
        // An older version's stored default that lacks later entries is still "the default".
        assertEquals(emptyList<String>(), MenuLayout.sanitizeOrder(legacy.filter { it != MenuId.SAVE_OFFLINE.name && it != MenuId.REMOVE_ELEMENT.name && it != MenuId.EXIT.name && it != MenuId.HIDE_BAR.name && it != MenuId.ADD_TO_HOME.name }))
        // A real reordering is kept.
        val custom = listOf(MenuId.SHARE.name) + legacy.filter { it != MenuId.SHARE.name }
        assertEquals(custom, MenuLayout.sanitizeOrder(custom))
        assertEquals(emptyList<String>(), MenuLayout.sanitizeOrder(emptyList()))
    }

    @Test fun settingsStaysInTheFirstSevenEvenWithTheVideoTile() {
        val order = MenuLayout.visible(emptyList(), emptyList())
        assertTrue(order.take(7).contains(MenuId.SETTINGS))
        assertTrue(order.filter { it != MenuId.PICTURE_IN_PICTURE }.take(7).contains(MenuId.SETTINGS))
    }

    @Test fun unknownAndDuplicateIdsAreIgnoredAndMissingOnesAppended() {
        val order = MenuLayout.order(listOf("SHARE", "FROM_THE_FUTURE", "SHARE", "NEW_TAB"))
        assertEquals(listOf(MenuId.SHARE, MenuId.NEW_TAB), order.take(2))
        assertEquals(MenuId.entries.size, order.size)
        assertEquals(MenuId.entries.size, order.toSet().size)
        // An entry that an old stored order does not know comes last, in default order.
        val old = MenuLayout.order(MenuId.entries.filter { it != MenuId.PAGE_THEME }.map { it.name })
        assertEquals(MenuId.PAGE_THEME, old.last())
    }

    @Test fun settingsCannotBeHidden() {
        assertTrue(MenuId.SETTINGS in MenuLayout.visible(emptyList(), listOf("SETTINGS", "FIND")))
        assertFalse(MenuId.FIND in MenuLayout.visible(emptyList(), listOf("SETTINGS", "FIND")))
        assertEquals(emptyList<String>(), MenuLayout.sanitizeHidden(listOf("SETTINGS", "NOPE")))
        assertEquals(listOf("FIND"), MenuLayout.toggle(listOf("SETTINGS"), MenuId.FIND))
        assertEquals(emptyList<String>(), MenuLayout.toggle(listOf("FIND"), MenuId.FIND))
        assertEquals(emptyList<String>(), MenuLayout.toggle(emptyList(), MenuId.SETTINGS))
    }

    @Test fun moveWorksOnTheFullOrder() {
        val moved = MenuLayout.move(emptyList(), MenuId.SETTINGS, -2)
        val order = MenuLayout.order(moved)
        assertEquals(MenuLayout.DEFAULT_ORDER.indexOf(MenuId.SETTINGS) - 2, order.indexOf(MenuId.SETTINGS))
        assertEquals(MenuId.BOOKMARKS.name, MenuLayout.move(emptyList(), MenuId.BOOKMARKS, -5).first())
        assertEquals(MenuId.HISTORY.name, MenuLayout.move(emptyList(), MenuId.HISTORY, -1).first())
        assertEquals(MenuId.PAGE_THEME.name, MenuLayout.move(emptyList(), MenuId.PAGE_THEME, MenuId.entries.size).last())
    }

    @Test fun settingsCodecKeepsTheFields() {
        val s = SettingsCodec.sanitize(AppSettings(menuOrder = listOf("FIND", "BOGUS"), menuHidden = listOf("SHARE", "SETTINGS")))
        assertEquals(MenuId.FIND.name, s.menuOrder.first())
        assertEquals(listOf("SHARE"), s.menuHidden)
        assertEquals(s, SettingsCodec.decode(SettingsCodec.encode(s)))
        assertEquals(emptyList<String>(), SettingsCodec.decode("{}")!!.menuOrder)
    }
}
