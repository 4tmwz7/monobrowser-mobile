package com.voluene.monobrowser.ui.tabs

import com.voluene.monobrowser.browser.Tab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TabListTest {
    private val news = Tab(id = 1, title = "Wiadomości", url = "https://news.example/today")
    private val docs = Tab(id = 2, title = "Kotlin docs", url = "https://kotlinlang.org/docs", pinned = true)

    @Test fun theFilterAppearsWithManyTabsAndStaysWhileTyping() {
        assertFalse(TabList.showsFilter(TabList.FILTER_MIN_TABS - 1, ""))
        assertTrue(TabList.showsFilter(TabList.FILTER_MIN_TABS, ""))
        assertTrue(TabList.showsFilter(1, "a"))
    }

    @Test fun filterMatchesEveryWordInTitleOrAddress() {
        val tabs = listOf(news, docs)
        assertSame(tabs, TabList.filter(tabs, "  "))
        assertEquals(listOf(news), TabList.filter(tabs, "wiadomosci today"))
        assertEquals(listOf(docs), TabList.filter(tabs, "KOTLIN org"))
        assertEquals(emptyList<Tab>(), TabList.filter(tabs, "kotlin today"))
    }

    @Test fun closeAllLeavesPinnedTabs() {
        assertEquals(1, TabList.closableCount(listOf(news, docs)))
        assertEquals(0, TabList.closableCount(listOf(docs)))
    }

    @Test fun badgesInOrderAndARowLeavesOutWhatItDrawsAsIcons() {
        val tab = Tab(id = 3, pinned = true, isPrivate = true, desktopMode = true, neverSleep = true, sleeping = true)
        assertEquals(TabBadge.entries.toList(), TabList.badges(tab, slowed = true, blocked = 2))
        assertEquals(TabBadge.entries - TabBadge.PINNED - TabBadge.PRIVATE, TabList.rowBadges(tab, slowed = true, blocked = 2))
        assertEquals(emptyList<TabBadge>(), TabList.badges(news, slowed = false, blocked = 0))
    }
}
