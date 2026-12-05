package com.voluene.monobrowser.settings

import com.voluene.monobrowser.data.SessionData
import com.voluene.monobrowser.data.WorkspaceOps

/** What "Clear data on exit" removes. */
enum class ExitData { HISTORY, COOKIES, CACHE, SITE_STORAGE, TABS }

/**
 * "Clear data on exit" (pure, unit-tested). The selection is stored as names in [AppSettings.clearOnExit] (unknown
 * names from a newer version are dropped). It runs when the user leaves the app on purpose: the menu's Exit, Back on
 * the first page of the only open tab (nothing left to go back to, no other tab), or swiping the app away from Recents
 * while the process is still alive. Going to the home screen or the system killing the app in the background is not an
 * exit.
 */
object ClearOnExit {
    fun parse(stored: List<String>): Set<ExitData> = stored.mapNotNull { n -> ExitData.entries.firstOrNull { it.name == n } }.toSet()

    fun ids(selection: Set<ExitData>): List<String> = ExitData.entries.filter { it in selection }.map { it.name }

    fun toggle(stored: List<String>, item: ExitData): List<String> {
        val set = parse(stored)
        return ids(if (item in set) set - item else set + item)
    }

    fun enabled(stored: List<String>): Boolean = parse(stored).isNotEmpty()

    /** The browsing data part, in the order [com.voluene.monobrowser.browser.TabManager.clearBrowsingData] takes it. */
    data class Plan(val history: Boolean, val cookies: Boolean, val cache: Boolean, val siteStorage: Boolean, val tabs: Boolean) {
        val any: Boolean get() = history || cookies || cache || siteStorage || tabs
    }

    fun plan(stored: List<String>): Plan {
        val s = parse(stored)
        return Plan(ExitData.HISTORY in s, ExitData.COOKIES in s, ExitData.CACHE in s, ExitData.SITE_STORAGE in s, ExitData.TABS in s)
    }

    /**
     * The session after "tabs" was cleared with no browser running (Recents swipe after the UI was gone): no tabs and no
     * recently closed ones, but the workspaces stay (each gets a new tab when opened; the start opens one in the main
     * workspace, which is current). Tab ids keep counting up.
     */
    fun withoutTabs(previous: SessionData?): SessionData {
        val p = previous ?: return SessionData()
        val workspaces = p.workspaces.takeIf { list -> list.any { it.id == WorkspaceOps.MAIN_ID } }
            ?: (listOf(WorkspaceOps.main()) + p.workspaces)
        return SessionData(nextTabId = p.nextTabId, workspaces = workspaces, currentWorkspaceId = WorkspaceOps.MAIN_ID)
    }

    /** Back with no page and no opener to return to leaves the app (and clears) only when this is the only tab. */
    fun backExits(tabCount: Int, canGoBack: Boolean, hasBackTarget: Boolean): Boolean =
        tabCount == 1 && !canGoBack && !hasBackTarget
}
