package com.voluene.monobrowser.adblock

import com.voluene.monobrowser.settings.AppSettings
import com.voluene.monobrowser.settings.SettingsCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomListsTest {
    @Test fun onlyHttpsUrlsWithAHostAreAccepted() {
        assertTrue(SettingsCodec.isValidFilterListUrl("https://lists.example.com/filters.txt"))
        assertTrue(SettingsCodec.isValidFilterListUrl("  https://raw.githubusercontent.com/u/r/main/list.txt  "))
        assertFalse(SettingsCodec.isValidFilterListUrl("http://lists.example.com/f.txt"))
        assertFalse(SettingsCodec.isValidFilterListUrl("https://"))
        assertFalse(SettingsCodec.isValidFilterListUrl("https://localhost/f.txt"))
        assertFalse(SettingsCodec.isValidFilterListUrl("https://exa mple.com/f.txt"))
        assertFalse(SettingsCodec.isValidFilterListUrl("file:///sdcard/f.txt"))
        assertFalse(SettingsCodec.isValidFilterListUrl("javascript:alert(1)"))
    }

    @Test fun settingsKeepValidDistinctListsUpToTheLimit() {
        val urls = listOf("https://a.com/1", "http://bad.com/2", "https://a.com/1") + (1..30).map { "https://l$it.com/x" }
        val s = SettingsCodec.sanitize(AppSettings(customFilterLists = urls))
        assertEquals("https://a.com/1", s.customFilterLists.first())
        assertEquals(AppSettings.MAX_FILTER_LISTS, s.customFilterLists.size)
        assertFalse(s.customFilterLists.contains("http://bad.com/2"))
    }

    @Test fun customListIdsAreStablePerUrl() {
        val a = FilterLists.custom(listOf("https://a.com/x", "https://b.com/y", "https://a.com/x"))
        assertEquals(2, a.size)
        assertTrue(a.all { it.id.startsWith(FilterLists.CUSTOM_PREFIX) })
        assertEquals(a.first().id, FilterLists.custom(listOf("https://a.com/x")).single().id)
        assertNotEquals(a[0].id, a[1].id)
    }

    @Test fun cacheKeyFollowsCustomListsAndRules() {
        assertEquals("base", FilterLists.setKey(FilterLists.ALL, ""))
        val custom = FilterLists.ALL + FilterLists.custom(listOf("https://a.com/x"))
        val k1 = FilterLists.setKey(custom, "")
        val k2 = FilterLists.setKey(custom, "||ads.com^")
        val k3 = FilterLists.setKey(FilterLists.ALL, "||ads.com^")
        assertEquals(setOf(k1, k2, k3).size, 3)
        assertEquals(k2, FilterLists.setKey(custom, "||ads.com^"))
    }
}
