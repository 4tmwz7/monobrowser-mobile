package com.voluene.monobrowser.ui.tabs

import com.voluene.monobrowser.R
import com.voluene.monobrowser.settings.TabSidebarStyle

/** The numbers of the tab sidebar's views. Pure. */
object TabSidebarLayout {
    fun columns(style: TabSidebarStyle): Int = if (style == TabSidebarStyle.GRID) 2 else 1

    /** The item the list opens at: the active tab (at [activeIndex] of the shown tabs; -1 = not there). */
    fun initialIndex(activeIndex: Int): Int = activeIndex.coerceAtLeast(0)

    /**
     * How far (px) to scroll back once the active tab is laid out, so that something of what comes before it is on
     * screen too: a row of the grid, one large card, two thumbnail rows. Never so far that the tab's bottom passes
     * [contentEnd]. [itemTop] is where the tab lies now (0 = the top; lower at the end of the list, where the grid
     * cannot put it on top and that much is in view already).
     */
    fun contextScroll(style: TabSidebarStyle, itemTop: Int, itemHeight: Int, spacing: Int, contentEnd: Int): Int {
        val lines = if (style == TabSidebarStyle.ROWS) 2 else 1
        val wanted = lines * (itemHeight + spacing) - itemTop
        val room = contentEnd - itemTop - itemHeight
        return minOf(wanted, room).coerceAtLeast(0)
    }

    /** The view's entry in the header's menu. */
    fun menuLabel(style: TabSidebarStyle): Int = when (style) {
        TabSidebarStyle.GRID -> R.string.tabprev_view_grid
        TabSidebarStyle.LARGE -> R.string.tabprev_view_large
        TabSidebarStyle.ROWS -> R.string.tabprev_view_rows
    }
}
