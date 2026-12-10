package com.voluene.monobrowser.browser

import com.voluene.monobrowser.settings.AppSettings
import com.voluene.monobrowser.settings.MenuId
import com.voluene.monobrowser.settings.MenuLayout
import com.voluene.monobrowser.settings.SettingsCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiMenuTest {
    @Test fun pageMenuOffersTheAiEntryOnlyOnWebPagesWhereItIsAvailable() {
        val with = PageMenuLogic.pageActions(isWeb = true, isPrivate = false, ai = true)
        assertTrue(PageMenuAction.AI_SUMMARIZE in with)
        assertTrue(with.indexOf(PageMenuAction.AI_SUMMARIZE) > with.indexOf(PageMenuAction.READ_ALOUD))
        assertFalse(PageMenuAction.AI_SUMMARIZE in PageMenuLogic.pageActions(isWeb = true, isPrivate = false))
        assertFalse(PageMenuAction.AI_SUMMARIZE in PageMenuLogic.pageActions(isWeb = false, isPrivate = false, ai = true))
        // On-device, so private tabs may use it.
        assertTrue(PageMenuAction.AI_SUMMARIZE in PageMenuLogic.pageActions(isWeb = true, isPrivate = true, ai = true))
    }

    @Test fun aiTileIsInTheDefaultMenuAndAnOldStoredOrderGetsItAtTheEnd() {
        val visible = MenuLayout.visible(emptyList(), emptyList())
        assertTrue(MenuId.AI_SUMMARIZE in visible)
        val old = MenuLayout.order(MenuId.entries.filter { it != MenuId.AI_SUMMARIZE }.map { it.name })
        assertEquals(MenuId.AI_SUMMARIZE, old.last())
        assertFalse(MenuId.AI_SUMMARIZE.mandatory)
        // Removed entries from older settings files are silently ignored.
        val migrated = MenuLayout.order(listOf("AI_ASK", "AI_AGENT", MenuId.SETTINGS.name))
        assertEquals(MenuId.SETTINGS, migrated.first())
    }

    @Test fun aiIsOnByDefaultAndTheSwitchSurvivesTheCodec() {
        assertTrue(AppSettings().aiEnabled)
        assertTrue(SettingsCodec.decode("{}")!!.aiEnabled)
        val off = SettingsCodec.decode(SettingsCodec.encode(AppSettings(aiEnabled = false)))!!
        assertFalse(off.aiEnabled)
    }
}
