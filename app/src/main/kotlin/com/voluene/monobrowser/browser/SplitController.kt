package com.voluene.monobrowser.browser

import com.voluene.monobrowser.R
import com.voluene.monobrowser.data.PersistedSplit
import com.voluene.monobrowser.ui.browser.showsStartPage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What [SplitController] needs from the facade: the operations that move the active tab or open tabs. */
internal interface SplitHost {
    /** The tab in the floating video window, if any (it owns its WebView, so it cannot fill a pane). */
    val floatingTabId: Long?

    /** Runs a change of the active tab / split / visibility and then pauses and wakes the WebViews that need it. */
    fun sync(change: () -> Unit)
    fun activate(id: Long)
    fun showBar()
    fun schedulePersist()

    /** A new background tab with no URL at all (a split's blank pane). */
    fun newBlankTab(isPrivate: Boolean, workspaceId: String): Long

    /** A new background tab for [url] opened by a user gesture (it may leave for an app). */
    fun newLinkTab(url: String, isPrivate: Boolean, workspaceId: String): Long
    fun expandFloating()

    /** The tabs on screen count as just used and the live-tab limit is applied. */
    fun keepVisibleAlive()

    /** Asks the screen to open the command palette (a blank pane needs an address). */
    fun requestPalette()
}

/**
 * Split view: two tabs side by side (wide windows). Owns the remembered split of every workspace and whether the window
 * can show two panes. Invariant: when the current workspace has a split, the active tab is one of its two tabs (the
 * focused pane), so every command that acts on the active tab acts on the focused pane. Private splits live here only
 * (never written, see [persisted]). Main thread only.
 */
internal class SplitController(
    private val core: TabCore,
    private val commands: TabCommands,
    private val host: SplitHost,
) {
    private val byWorkspace = HashMap<String, SplitPair>()
    private val _split = MutableStateFlow<SplitPair?>(null)

    /** The split of the current workspace (null = none). Shown only while the window allows it ([allowed]). */
    val split: StateFlow<SplitPair?> = _split.asStateFlow()

    private val _allowed = MutableStateFlow(false)

    /**
     * The window can draw two panes (wide enough, no picture in picture) - whether or not a split exists right now, so
     * [visibleTabIds] is right while a split opens or a workspace with one comes on screen. Without it only the focused
     * pane is on screen and the other tab is treated as hidden (paused, may sleep). Set by the screen.
     */
    val allowed: StateFlow<Boolean> = _allowed.asStateFlow()

    /** The tabs on screen: the active one and, while a split is shown, the other pane's (never put to sleep or paused). */
    val visibleTabIds: Set<Long> get() = SplitOps.visibleIds(core.activeTabId.value, _split.value, _allowed.value)

    /** The remembered split of [workspaceId], shown or not. */
    fun pairOf(workspaceId: String): SplitPair? = byWorkspace[workspaceId]

    /** The tab that fills the window when [tabId] leaves the split of [workspaceId] (null: it is in no split). */
    fun survivorOf(workspaceId: String, tabId: Long): Long? =
        byWorkspace[workspaceId]?.takeIf { tabId in it }?.let { SplitOps.survivor(it, tabId) }

    fun contains(workspaceId: String, tabId: Long): Boolean = byWorkspace[workspaceId]?.contains(tabId) == true

    /** Shows the split of [workspaceId] as the current one (the current workspace changed). */
    fun publish(workspaceId: String) {
        _split.value = byWorkspace[workspaceId]
    }

    /**
     * Activating [tab] ([previous] was active, [fallbackFocus] is the workspace's last active tab): in a workspace with a
     * split, a tab that is not in it takes the focused pane's place (the other pane stays), one that is in it only takes
     * the focus. Returns whether [previous] stays on screen afterwards. Call inside [SplitHost.sync].
     */
    fun onActivate(tab: Tab, previous: Long, fallbackFocus: Long?): Boolean {
        val pair = byWorkspace[tab.workspaceId] ?: return false
        val focused = previous.takeIf { it in pair } ?: fallbackFocus
        val next = SplitOps.replaceFocused(pair, focused, tab.id)
        if (next != pair) byWorkspace[tab.workspaceId] = next
        return _allowed.value && tab.workspaceId == core.currentWorkspaceId.value && previous in next
    }

    /**
     * The window can (or can no longer) draw two panes: a split's other tab is then on screen (or hidden). It comes on
     * screen like the focused one did: it counts as just used (so a sleeping policy pass keeps it) and the live-tab limit is applied.
     */
    fun setAllowed(allowed: Boolean) {
        if (_allowed.value == allowed) return
        host.sync { _allowed.value = allowed }
        if (allowed) host.keepVisibleAlive()
        if (_split.value != null) host.showBar()
    }

    /** Sets (or, with null, removes) the remembered split of [workspaceId]; the current workspace's is shown at once. */
    fun set(workspaceId: String, pair: SplitPair?) {
        if (byWorkspace[workspaceId] == pair) return
        host.sync {
            if (pair == null) byWorkspace.remove(workspaceId) else byWorkspace[workspaceId] = pair
            if (workspaceId == core.currentWorkspaceId.value) _split.value = pair
        }
        if (workspaceId == core.currentWorkspaceId.value) host.showBar()
        host.schedulePersist()
    }

    /** [set] to none. */
    fun end(workspaceId: String) = set(workspaceId, null)

    /** Ends every split (the tabs stay). */
    fun endAll() = byWorkspace.keys.toList().forEach { end(it) }

    /** Ends the splits of workspaces that are not in [known] (they were removed). */
    fun endUnknownWorkspaces(known: Set<String>) = byWorkspace.keys.filter { it !in known }.forEach { end(it) }

    /** Ends every split that has one of [tabIds] as a pane. */
    fun endWithTabs(tabIds: Set<Long>) =
        byWorkspace.filterValues { p -> p.leftId in tabIds || p.rightId in tabIds }.keys.forEach { end(it) }

    /** Stores [pair] as [workspaceId]'s split (shown at once in the current workspace) without the bar / persist follow-ups. */
    private fun setQuietly(workspaceId: String, pair: SplitPair) {
        byWorkspace[workspaceId] = pair
        if (workspaceId == core.currentWorkspaceId.value) _split.value = pair
    }

    /** Splits that came back with the saved session (already sanitized against the tabs). */
    fun restore(saved: Map<String, SplitPair>) {
        byWorkspace.putAll(saved)
    }

    /** The splits to write with the session: normal tabs only, [SessionCodec.sanitize] drops what does not fit. */
    fun persisted(): Map<String, PersistedSplit> =
        byWorkspace.mapValues { (_, p) -> PersistedSplit(p.leftId, p.rightId, p.ratio) }

    // --- Split view API ---

    /**
     * Starts a split of the active tab (kept on the left, focused when the split already exists) with [otherTabId], else
     * with the most recently used other tab of the workspace, else with a new blank tab (the palette opens for it).
     * Where a split already is, the other pane takes the tab. The new pane is focused.
     */
    fun open(otherTabId: Long?, lastUsed: Map<Long, Long>): Boolean {
        // The floating video window owns that tab's WebView: asked for as a pane, it comes back to the browser first.
        if (otherTabId != null && otherTabId == host.floatingTabId) host.expandFloating()
        val tabs = core.tabs.value
        val active = core.tab(core.activeTabId.value)?.takeIf { a -> tabs.any { it.id == a.id } } ?: return false
        val workspace = active.workspaceId
        val own = WorkspaceTabs.inWorkspace(tabs, workspace)
        val current = byWorkspace[workspace]
        var blank = false
        val floating = host.floatingTabId
        val partner = otherTabId?.takeIf { id -> id != active.id && id != floating && own.any { it.id == id } }
            ?: SplitOps.pickPartner(own.map { it.id }, active.id, lastUsed, excluded = setOfNotNull(floating))
            ?: host.newBlankTab(active.isPrivate, workspace).also { blank = true }
        val pair = if (current != null && active.id in current) SplitOps.replaceOther(current, active.id, partner)
            else SplitOps.open(active.id, partner) ?: return false
        if (current != null && pair != current) announceSuspendedReplace()
        show(workspace, pair, focus = partner)
        if (blank) host.requestPalette()
        return true
    }

    /** Opens [url] in a new tab in the pane beside [sourceTabId] (the split starts when there is none); the new pane is focused. */
    fun openLink(url: String, sourceTabId: Long) {
        if (sourceTabId == host.floatingTabId) host.expandFloating() // the floating window's page cannot fill a pane while it floats
        val tabs = core.tabs.value
        val anchor = core.tab(sourceTabId)?.takeIf { a -> tabs.any { it.id == a.id } } ?: core.tab(core.activeTabId.value) ?: return
        val isPrivate = LinkActions.opensPrivate(anchor.isPrivate, false)
        val id = host.newLinkTab(url, isPrivate, anchor.workspaceId)
        val current = byWorkspace[anchor.workspaceId]
        val pair = if (current != null && anchor.id in current) SplitOps.replaceOther(current, anchor.id, id)
            else SplitOps.open(anchor.id, id) ?: return
        if (current != null && current != pair && anchor.id in current) announceSuspendedReplace()
        show(anchor.workspaceId, pair, focus = id)
    }

    /** A pane of a split that is not on screen (the window is too narrow) was replaced: say so, nothing shows it. */
    private fun announceSuspendedReplace() {
        if (!_allowed.value) core.showMessage(core.str(R.string.split_pane_replaced))
    }

    /** Puts [pair] in [workspace] and focuses [focus] (one of its tabs): the pane that was replaced is paused. */
    private fun show(workspace: String, pair: SplitPair, focus: Long) {
        host.sync {
            byWorkspace[workspace] = pair
            if (workspace == core.currentWorkspaceId.value) _split.value = pair
            host.activate(focus)
        }
    }

    /** Ends the split of the current workspace: both tabs stay open, the focused one fills the window. */
    fun close() {
        end(core.currentWorkspaceId.value)
    }

    /** Ctrl+\: ends the split of the current workspace, or starts one (see [open]). */
    fun toggle(lastUsed: Map<Long, Long>) {
        if (_split.value != null) close() else open(null, lastUsed)
    }

    /** The pane's "x": the pane goes (its tab stays open in the list) and the other tab fills the window, focused. */
    fun closePane(tabId: Long) {
        val workspace = core.tab(tabId)?.workspaceId ?: return
        val survivor = survivorOf(workspace, tabId) ?: return
        end(workspace)
        host.activate(survivor)
    }

    fun swap() {
        val workspace = core.currentWorkspaceId.value
        byWorkspace[workspace]?.let { set(workspace, SplitOps.swap(it)) }
    }

    /** The divider was released: the left pane's share of the width (kept per workspace, saved with the session). */
    fun setRatio(ratio: Float) {
        val workspace = core.currentWorkspaceId.value
        val pair = byWorkspace[workspace] ?: return
        val next = pair.withRatio(ratio)
        if (next == pair) return
        byWorkspace[workspace] = next
        _split.value = next
        host.schedulePersist()
    }

    /** F6 / Ctrl+Shift+\: the focus goes to the other pane (its page gets the keyboard). */
    fun focusOther() {
        val pair = _split.value ?: return
        val from = core.activeTabId.value
        val to = pair.other(from) ?: return
        host.activate(to)
        moveWebFocus(from, to, addressOnStartPage = true)
    }

    /**
     * A tap / click on a pane's own controls (its bar) gives that pane the focus: like F6, the keyboard goes to its page
     * (a page that is already focused keeps it; controls that open a field of their own take the focus from it later).
     */
    fun focusPane(id: Long) {
        val from = core.activeTabId.value
        if (id == from) return
        commands.switchTo(id)
        if (core.activeTabId.value == id) moveWebFocus(from, id)
    }

    /**
     * Android View focus from [from]'s page to [to]'s (both on screen). A start page has no page to type into: the
     * keyboard (F6) goes to its address instead ([addressOnStartPage]: the palette opens), a click only leaves the old page.
     */
    private fun moveWebFocus(from: Long, to: Long, addressOnStartPage: Boolean = false) {
        val visible = visibleTabIds
        if (from !in visible || to !in visible) return
        core.webViews[from]?.let { runCatching { it.clearFocus() } }
        if (core.tab(to)?.showsStartPage() == true) {
            if (addressOnStartPage) host.requestPalette()
        } else {
            core.webViews[to]?.let { runCatching { it.requestFocus() } }
        }
    }

    /**
     * Closes a tab that was opened from [opener]. When it sits in a split, the opener takes its pane (the split stays)
     * instead of the split ending, which is what closing a tab does otherwise.
     */
    fun closeKeepingSplit(id: Long, opener: Long?) {
        val closing = core.tab(id)
        val pair = closing?.let { byWorkspace[it.workspaceId] }?.takeIf { id in it }
        if (closing != null && pair != null && opener != null && opener != host.floatingTabId &&
            core.tabs.value.any { it.id == opener && it.workspaceId == closing.workspaceId }
        ) {
            // The opener takes the closing tab's own pane (it may be the unfocused one), then closing it leaves the split alone.
            host.sync {
                setQuietly(closing.workspaceId, SplitOps.replacePane(pair, id, opener))
                if (core.activeTabId.value == id) host.activate(opener)
            }
        }
        commands.closeTab(id)
    }
}
