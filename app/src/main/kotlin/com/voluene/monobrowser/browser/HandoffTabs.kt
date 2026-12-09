package com.voluene.monobrowser.browser

import com.voluene.monobrowser.data.Workspace
import com.voluene.monobrowser.data.WorkspaceOps
import com.voluene.monobrowser.handoff.Limits
import com.voluene.monobrowser.handoff.LocalTab
import com.voluene.monobrowser.handoff.Protocol
import com.voluene.monobrowser.handoff.TabSummary

/**
 * Which tabs leave the phone, as pure rules over the tab list (unit-tested): never a private tab, never an internal page
 * or anything that is not http(s). [urlOf] is the page's own address (an error page shows the address that failed).
 */
object HandoffTabs {
    /** An http(s) page of a normal tab: may be sent, listed to a paired device and shared live. */
    fun shareable(tab: Tab, urlOf: (Tab) -> String = { it.url }): Boolean = !tab.isPrivate && Protocol.isOpenableUrl(urlOf(tab))

    /** What `tabs.get` answers: the shareable tabs of every workspace, [activeId] marked; `ws` is the workspace's display name. */
    fun summaries(
        tabs: List<Tab>,
        workspaces: List<Workspace>,
        mainLabel: String,
        activeId: Long,
        urlOf: (Tab) -> String = { it.url },
    ): List<TabSummary> = tabs.filter { shareable(it, urlOf) }.take(Limits.TABS_LISTED).map { tab ->
        val workspace = workspaces.firstOrNull { it.id == tab.workspaceId }
        TabSummary(
            tid = tab.id.toString(),
            url = urlOf(tab),
            title = Protocol.clean(tab.title, Limits.TITLE),
            ws = Protocol.clean(workspace?.let { WorkspaceOps.displayName(it, mainLabel) } ?: mainLabel, Limits.WS_NAME),
            active = tab.id == activeId,
        )
    }

    /**
     * The tabs of the shared workspace in display order that take part in a co-browsing session: shareable ones, minus
     * [ignored] (the blank tab made along with a mirror workspace). [loading] is the tab's page still loading.
     */
    fun cobrowseTabs(
        tabs: List<Tab>,
        workspaceId: String,
        ignored: Set<Long> = emptySet(),
        urlOf: (Tab) -> String = { it.url },
    ): List<LocalTab> = tabs.filter { it.workspaceId == workspaceId && it.id !in ignored && shareable(it, urlOf) }
        .map { LocalTab(it.id.toInt(), urlOf(it), it.title, it.isLoading) }

    /** A shared tab can be mapped back to a [Tab] id (ids are small increasing numbers; the session's ids are Int). */
    fun tabIdOf(local: Int): Long = local.toLong()

    /**
     * The tab to restore page state into once a handed-off tab has loaded: a tab with something to restore. Nothing is
     * run for a tab that only has a URL.
     */
    fun needsRestore(tab: com.voluene.monobrowser.handoff.HandoffTab): Boolean =
        tab.scroll != null || tab.forms.isNotEmpty() || tab.media.isNotEmpty()
}
