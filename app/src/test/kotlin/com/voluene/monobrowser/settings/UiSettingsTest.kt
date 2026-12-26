package com.voluene.monobrowser.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UiSettingsTest {
    @Test fun oldSettingsWithoutTheNewFieldsReadAsMonoAndAuto() {
        val s = SettingsCodec.decode("""{"roundedCorners":true,"toolbarPosition":"TOP"}""")!!
        assertEquals(UiStyle.MONO, s.uiStyle)
        assertEquals(BarStyle.AUTO, s.barStyle)
        assertEquals(emptyMap<String, MenuTileSize>(), s.menuTileSizes)
        assertEquals(AppSettings.LEGACY_ROUNDED_CORNERS, s.cornerRounding)
        assertEquals(UiStyle.MONO, AppSettings().uiStyle)
        assertEquals(BarStyle.AUTO, AppSettings().barStyle)
    }

    @Test fun unknownEnumValuesFallBackToTheDefaults() {
        val s = SettingsCodec.decode("""{"uiStyle":"NEON","barStyle":"HOVERING"}""")!!
        assertEquals(UiStyle.MONO, s.uiStyle)
        assertEquals(BarStyle.AUTO, s.barStyle)
    }

    @Test fun styleAndBarStyleRoundTrip() {
        val s = AppSettings(uiStyle = UiStyle.MATERIAL, barStyle = BarStyle.FLOATING)
        val back = SettingsCodec.decode(SettingsCodec.encode(s))!!
        assertEquals(UiStyle.MATERIAL, back.uiStyle)
        assertEquals(BarStyle.FLOATING, back.barStyle)
    }

    @Test fun tileSizesAreSanitizedAndCanonical() {
        val s = SettingsCodec.sanitize(
            AppSettings(menuTileSizes = mapOf("SHARE" to MenuTileSize.WIDE, "BOGUS" to MenuTileSize.SMALL, "FIND" to MenuTileSize.NORMAL, "NEW_TAB" to MenuTileSize.SMALL)),
        )
        // Unknown ids and NORMAL (= no entry) are dropped; the rest is in menu order.
        assertEquals(mapOf("NEW_TAB" to MenuTileSize.SMALL, "SHARE" to MenuTileSize.WIDE), s.menuTileSizes)
        assertEquals(listOf("NEW_TAB", "SHARE"), s.menuTileSizes.keys.toList())
        assertEquals(s, SettingsCodec.decode(SettingsCodec.encode(s)))
    }

    @Test fun anUnknownTileSizeInTheFileDoesNotLoseTheSettings() {
        val s = SettingsCodec.decode("""{"menuTileSizes":{"SHARE":"HUGE","FIND":"WIDE"},"searchEngine":"BING"}""")
        assertNotNull(s)
        assertEquals(SearchEngine.BING, s!!.searchEngine)
        assertEquals(mapOf("FIND" to MenuTileSize.WIDE), s.menuTileSizes)
    }

    @Test fun menuLayoutSize() {
        val stored = mapOf("SHARE" to MenuTileSize.WIDE, "FIND" to MenuTileSize.SMALL)
        assertEquals(MenuTileSize.WIDE, MenuLayout.size(stored, MenuId.SHARE))
        assertEquals(MenuTileSize.SMALL, MenuLayout.size(stored, MenuId.FIND))
        assertEquals(MenuTileSize.NORMAL, MenuLayout.size(stored, MenuId.NEW_TAB))
        assertEquals(MenuTileSize.NORMAL, MenuLayout.size(emptyMap(), MenuId.SETTINGS))
        // withSize: NORMAL clears the entry.
        assertEquals(mapOf("SHARE" to MenuTileSize.WIDE), MenuLayout.withSize(stored, MenuId.FIND, MenuTileSize.NORMAL))
        assertEquals(MenuTileSize.SMALL, MenuLayout.size(MenuLayout.withSize(emptyMap(), MenuId.EXIT, MenuTileSize.SMALL), MenuId.EXIT))
    }

    @Test fun removeElementIsLastAndAnOldStoredOrderAppendsIt() {
        assertEquals(MenuId.ADD_TO_HOME, MenuId.entries.last())
        // A stored order from before "Hide bar" gets it appended (folded behind "More"), nothing else moves.
        val beforeHideBar = MenuId.entries.filter { it != MenuId.HIDE_BAR && it != MenuId.ADD_TO_HOME }.map { it.name }
        assertEquals(
            listOf(MenuId.HIDE_BAR, MenuId.ADD_TO_HOME),
            MenuLayout.order(listOf(MenuId.SHARE.name) + beforeHideBar.filter { it != MenuId.SHARE.name }).takeLast(2),
        )
        assertEquals(emptyList<String>(), MenuLayout.sanitizeOrder(beforeHideBar))
        val old = MenuLayout.order(MenuId.entries.filter { it != MenuId.REMOVE_ELEMENT }.map { it.name })
        assertEquals(MenuId.REMOVE_ELEMENT, old.last())
        assertEquals(MenuId.entries.size, old.size)
        assertTrue(MenuId.REMOVE_ELEMENT in MenuLayout.visible(emptyList(), emptyList()))
    }

    @Test fun theNewFieldsTravelInABackup() {
        val s = AppSettings(
            uiStyle = UiStyle.MATERIAL, barStyle = BarStyle.DOCKED, gestureSwipeLeft = GestureAction.BACK,
            gesturePreset = GesturePreset.CUSTOM, menuTileSizes = mapOf("SHARE" to MenuTileSize.WIDE),
        )
        val file = com.voluene.monobrowser.backup.BackupFile(settings = com.voluene.monobrowser.backup.BackupCodec.exportSettings(s))
        val read = com.voluene.monobrowser.backup.BackupCodec.read(com.voluene.monobrowser.backup.BackupCodec.encode(file)) as com.voluene.monobrowser.backup.BackupRead.Ok
        assertEquals(s, read.content.settings)
    }
}
