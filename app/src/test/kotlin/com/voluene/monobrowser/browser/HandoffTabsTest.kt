package com.voluene.monobrowser.browser

import com.voluene.monobrowser.data.Workspace
import com.voluene.monobrowser.data.WorkspaceOps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HandoffTabsTest {
    private val main = WorkspaceOps.MAIN_ID
    private fun tab(id: Long, url: String = "https://example.com/$id", ws: String = main, isPrivate: Boolean = false, title: String = "T$id") =
        Tab(id = id, url = url, title = title, workspaceId = ws, isPrivate = isPrivate)

    private val workspaces = listOf(Workspace(main, ""), Workspace("w2", "Research"))

    @Test fun onlyNormalHttpPagesAreShareable() {
        assertTrue(HandoffTabs.shareable(tab(1)))
        assertTrue(HandoffTabs.shareable(tab(1, url = "http://192.168.0.2:8080/x")))
        assertFalse(HandoffTabs.shareable(tab(1, isPrivate = true)))
        assertFalse(HandoffTabs.shareable(tab(1, url = "")))
        assertFalse(HandoffTabs.shareable(tab(1, url = "about:blank")))
        assertFalse(HandoffTabs.shareable(tab(1, url = "monobrowser://settings")))
        assertFalse(HandoffTabs.shareable(tab(1, url = "file:///sdcard/a.html")))
        assertFalse(HandoffTabs.shareable(tab(1, url = "javascript:alert(1)")))
    }

    @Test fun anErrorPageIsJudgedByTheAddressThatFailed() {
        val error = tab(1, url = "data:text/html,oops")
        assertFalse(HandoffTabs.shareable(error))
        assertTrue(HandoffTabs.shareable(error, urlOf = { "https://example.com/real" }))
    }

    @Test fun theTabListCoversEveryWorkspaceWithNamesAndTheActiveMark() {
        val tabs = listOf(
            tab(1), tab(2, ws = "w2"), tab(3, isPrivate = true), tab(4, url = "monobrowser://history"), tab(5, ws = "w2", title = "Five"),
        )
        val list = HandoffTabs.summaries(tabs, workspaces, "Main", activeId = 2)
        assertEquals(listOf("1", "2", "5"), list.map { it.tid })
        assertEquals(listOf("Main", "Research", "Research"), list.map { it.ws })
        assertEquals(listOf(false, true, false), list.map { it.active })
        assertEquals("Five", list.last().title)
        assertEquals("https://example.com/2", list[1].url)
    }

    @Test fun anUnknownWorkspaceFallsBackToTheMainName() {
        assertEquals("Main", HandoffTabs.summaries(listOf(tab(1, ws = "gone")), workspaces, "Main", 1).single().ws)
    }

    @Test fun theListIsCapped() {
        val many = (1L..300L).map { tab(it) }
        assertEquals(com.voluene.monobrowser.handoff.Limits.TABS_LISTED, HandoffTabs.summaries(many, workspaces, "Main", 1).size)
    }

    @Test fun aSharedWorkspaceListsItsOwnShareableTabsInOrder() {
        val tabs = listOf(
            tab(1, ws = "w2"), tab(2), tab(3, ws = "w2", isPrivate = true), tab(4, ws = "w2", url = "about:blank"),
            tab(5, ws = "w2"), tab(6, ws = "w2"),
        )
        val shared = HandoffTabs.cobrowseTabs(tabs, "w2", ignored = setOf(6L))
        assertEquals(listOf(1, 5), shared.map { it.tabId })
        assertEquals("https://example.com/5", shared.last().url)
    }
}
