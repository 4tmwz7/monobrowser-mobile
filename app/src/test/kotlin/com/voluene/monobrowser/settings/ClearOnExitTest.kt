package com.voluene.monobrowser.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClearOnExitTest {
    @Test fun offByDefault() {
        assertFalse(ClearOnExit.enabled(AppSettings().clearOnExit))
        assertFalse(ClearOnExit.plan(emptyList()).any)
    }

    @Test fun toggleKeepsCanonicalOrderAndDropsUnknownNames() {
        var stored = ClearOnExit.toggle(emptyList(), ExitData.TABS)
        stored = ClearOnExit.toggle(stored, ExitData.HISTORY)
        assertEquals(listOf("HISTORY", "TABS"), stored)
        stored = ClearOnExit.toggle(stored, ExitData.TABS)
        assertEquals(listOf("HISTORY"), stored)
        assertEquals(setOf(ExitData.COOKIES), ClearOnExit.parse(listOf("COOKIES", "FUTURE_THING", "COOKIES")))
    }

    @Test fun planMapsTheSelection() {
        val plan = ClearOnExit.plan(listOf("COOKIES", "SITE_STORAGE"))
        assertEquals(ClearOnExit.Plan(history = false, cookies = true, cache = false, siteStorage = true, tabs = false), plan)
        assertTrue(plan.any)
        assertTrue(ClearOnExit.plan(listOf("TABS")).tabs)
    }

    @Test fun settingsSanitizeTheStoredSelection() {
        val s = SettingsCodec.decode("""{"clearOnExit":["TABS","nope","HISTORY"],"httpsOnly":true}""")!!
        assertEquals(listOf("HISTORY", "TABS"), s.clearOnExit)
        assertTrue(s.httpsOnly)
        // Older settings files have neither field.
        val old = SettingsCodec.decode("""{"version":1}""")!!
        assertEquals(emptyList<String>(), old.clearOnExit)
        assertFalse(old.httpsOnly)
    }

    @Test fun clearingTabsOfflineKeepsWorkspaces() {
        val work = com.voluene.monobrowser.data.Workspace("w1", "Work", "*")
        val before = com.voluene.monobrowser.data.SessionData(
            tabs = listOf(com.voluene.monobrowser.data.PersistedTab(id = 4, url = "https://a.example/", title = "A", workspaceId = "w1")),
            activeTabId = 4, nextTabId = 9,
            workspaces = listOf(com.voluene.monobrowser.data.WorkspaceOps.main(), work),
            currentWorkspaceId = "w1", activeTabIdByWorkspace = mapOf("w1" to 4L),
        )
        val after = ClearOnExit.withoutTabs(before)
        assertTrue(after.tabs.isEmpty())
        assertTrue(after.recentlyClosed.isEmpty())
        assertEquals(listOf(com.voluene.monobrowser.data.WorkspaceOps.MAIN_ID, "w1"), after.workspaces.map { it.id })
        assertEquals(com.voluene.monobrowser.data.WorkspaceOps.MAIN_ID, after.currentWorkspaceId)
        assertEquals(0L, after.activeTabId)
        assertEquals(9L, after.nextTabId)
        assertTrue(after.activeTabIdByWorkspace.isEmpty())
        // Nothing known: the default session.
        assertEquals(com.voluene.monobrowser.data.SessionData(), ClearOnExit.withoutTabs(null))
    }

    @Test fun backExitsOnlyFromTheOnlyTab() {
        assertTrue(ClearOnExit.backExits(tabCount = 1, canGoBack = false, hasBackTarget = false))
        assertFalse(ClearOnExit.backExits(tabCount = 3, canGoBack = false, hasBackTarget = false))
        assertFalse(ClearOnExit.backExits(tabCount = 1, canGoBack = true, hasBackTarget = false))
        assertFalse(ClearOnExit.backExits(tabCount = 2, canGoBack = false, hasBackTarget = true))
    }
}
