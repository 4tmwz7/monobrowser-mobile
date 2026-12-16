package com.voluene.monobrowser.ui.tabs

import com.voluene.monobrowser.browser.Tab

/** What a tab is marked with, on a card of the tab switcher and on a row of the sidebar; in display order. */
enum class TabBadge { PINNED, PRIVATE, DESKTOP, NEVER_SLEEP, SLEEPING, SLOWED, BLOCKED }

/** The rules the tab switcher and the tab sidebar share. Pure, unit-tested. */
object TabList {
    /** The filter field appears from this many tabs (and stays while something is typed in it). */
    const val FILTER_MIN_TABS = 6

    fun showsFilter(tabCount: Int, query: String): Boolean = tabCount >= FILTER_MIN_TABS || query.isNotEmpty()

    /** The tabs matching [query] (see [tabMatches]), in their order. */
    fun filter(tabs: List<Tab>, query: String): List<Tab> =
        if (query.isBlank()) tabs else tabs.filter { tabMatches(it, query) }

    /** How many tabs "Close all" closes: pinned ones stay. */
    fun closableCount(tabs: List<Tab>): Int = tabs.count { !it.pinned }

    fun badges(tab: Tab, slowed: Boolean, blocked: Int): List<TabBadge> = buildList {
        if (tab.pinned) add(TabBadge.PINNED)
        if (tab.isPrivate) add(TabBadge.PRIVATE)
        if (tab.desktopMode) add(TabBadge.DESKTOP)
        if (tab.neverSleep) add(TabBadge.NEVER_SLEEP)
        if (tab.sleeping) add(TabBadge.SLEEPING)
        if (slowed) add(TabBadge.SLOWED)
        if (blocked > 0) add(TabBadge.BLOCKED)
    }

    /** A sidebar row's words: a pinned tab has its pin and a private one its lock already. */
    fun rowBadges(tab: Tab, slowed: Boolean, blocked: Int): List<TabBadge> =
        badges(tab, slowed, blocked).filter { it != TabBadge.PINNED && it != TabBadge.PRIVATE }
}
