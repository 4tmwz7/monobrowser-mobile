package com.voluene.monobrowser.ui.tabs

import com.voluene.monobrowser.R
import com.voluene.monobrowser.settings.TabSidebarStyle

/** The numbers of the tab sidebar's views. Pure. */
object TabSidebarLayout {
    fun columns(style: TabSidebarStyle): Int = if (style == TabSidebarStyle.GRID) 2 else 1

    /**
     * The item the list opens at, so that the active tab (at [activeIndex]; -1 = not there) is on screen with something
     * of what comes before it: a row of the grid, one large card, two thumbnail rows.
     */
    fun initialIndex(style: TabSidebarStyle, activeIndex: Int): Int {
        val before = if (style == TabSidebarStyle.LARGE) 1 else 2
        return (activeIndex - before).coerceAtLeast(0)
    }

    /** The view's entry in the header's menu. */
    fun menuLabel(style: TabSidebarStyle): Int = when (style) {
        TabSidebarStyle.GRID -> R.string.tabprev_view_grid
        TabSidebarStyle.LARGE -> R.string.tabprev_view_large
        TabSidebarStyle.ROWS -> R.string.tabprev_view_rows
    }
}
