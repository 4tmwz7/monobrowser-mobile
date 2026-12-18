package com.voluene.monobrowser.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsStructureTest {
    @Test fun everyItemIsInExactlyOneCategory() {
        val all = SettingsStructure.categories.flatMap(SettingsStructure::items)
        assertEquals(all.size, all.toSet().size) // no duplicates
        assertEquals(SettingsItem.entries.toSet(), all.toSet()) // nothing missing
    }

    @Test fun everyCategoryIsListedOnceAndHasSeveralItems() {
        assertEquals(SettingsCategory.entries, SettingsStructure.categories)
        SettingsCategory.entries.forEach { c ->
            assertTrue("$c has too few items", SettingsStructure.items(c).size >= 2)
        }
    }

    @Test fun categoryOfAgreesWithItems() {
        SettingsCategory.entries.forEach { c ->
            SettingsStructure.items(c).forEach { assertEquals(c, SettingsStructure.categoryOf(it)) }
        }
    }

    @Test fun settingsSitWhereOneWouldLookForThem() {
        fun check(category: SettingsCategory, vararg items: SettingsItem) =
            items.forEach { assertEquals(it.name, category, SettingsStructure.categoryOf(it)) }
        check(SettingsCategory.GENERAL, SettingsItem.SEARCH_ENGINE, SettingsItem.START_BACKGROUND, SettingsItem.NEWTAB_PAGE)
        check(SettingsCategory.APPEARANCE, SettingsItem.UI_STYLE, SettingsItem.PALETTE, SettingsItem.ROUNDED_CORNERS, SettingsItem.BLUR)
        check(SettingsCategory.BAR_GESTURES, SettingsItem.BAR_LAYOUT, SettingsItem.MENU_LAYOUT, SettingsItem.GESTURES, SettingsItem.GESTURE_TIPS)
        check(SettingsCategory.ADBLOCK, SettingsItem.ADBLOCK, SettingsItem.ADBLOCK_CARD, SettingsItem.ADBLOCK_WIFI_ONLY, SettingsItem.RESET_STATS)
        check(SettingsCategory.PRIVACY, SettingsItem.PASSWORDS, SettingsItem.CLEAR_DATA, SettingsItem.CLEAR_ON_EXIT, SettingsItem.PRIVATE_LOCK, SettingsItem.SITE_ISOLATION)
        check(SettingsCategory.PAGES, SettingsItem.SITE_THEMES, SettingsItem.READER_FONT, SettingsItem.LINK_LONG_PRESS, SettingsItem.DATA_SAVER, SettingsItem.USERSCRIPTS)
        check(SettingsCategory.PERFORMANCE, SettingsItem.PAGE_COST, SettingsItem.THROTTLE_BACKGROUND, SettingsItem.PAGE_COST_RESET)
        check(SettingsCategory.ABOUT, SettingsItem.UPDATE_CARD, SettingsItem.ONBOARDING_AGAIN)
    }

    @Test fun theGroupsCoverEveryCategoryOnce() {
        assertEquals(SettingsGroup.entries, SettingsStructure.groups.map { it.first })
        assertEquals(SettingsCategory.entries, SettingsStructure.groups.flatMap { it.second })
    }

    @Test fun subPageItemsAreNotOnTheCategoryPage() {
        SettingsCategory.entries.forEach { c ->
            val rows = SettingsStructure.blocks(c).flatMap { it.items }
            SettingsStructure.items(c).forEach { item ->
                val parent = SettingsStructure.parentOf(item)
                if (parent == null) assertTrue("$item is not on its page", item in rows)
                else {
                    assertTrue("$item is also on the category page", item !in rows)
                    assertTrue("$parent is missing from $c", parent in rows)
                }
            }
        }
        assertEquals(SettingsItem.PRIVATE_TABS, SettingsStructure.parentOf(SettingsItem.PRIVATE_SECURE))
        assertEquals(SettingsItem.IDENTITY, SettingsStructure.parentOf(SettingsItem.IDENTITY_MAX))
    }

    @Test fun devicesHaveTheirOwnCategoryAfterSync() {
        val categories = SettingsStructure.categories
        assertEquals(categories.indexOf(SettingsCategory.SYNC) + 1, categories.indexOf(SettingsCategory.DEVICES))
        assertEquals(
            listOf(SettingsItem.DEVICES_ENABLE, SettingsItem.DEVICES_NAME, SettingsItem.DEVICES_PAIR, SettingsItem.DEVICES_LIST),
            SettingsStructure.items(SettingsCategory.DEVICES),
        )
        assertEquals(SettingsCategory.DEVICES, SettingsStructure.categoryOf(SettingsItem.DEVICES_PAIR))
    }
}
