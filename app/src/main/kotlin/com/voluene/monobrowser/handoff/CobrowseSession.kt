package com.voluene.monobrowser.handoff

data class LocalTab(val tabId: Int, val url: String, val title: String, val loading: Boolean)

/** Everything the session needs from the real browser tabs. All calls happen on one thread (the caller's). */
interface CobrowseHost {
    /** Shareable tabs of the shared workspace in display order: no private, internal or non-http(s) tabs. */
    fun localTabs(): List<LocalTab>
    fun openTab(url: String, title: String): Int?
    fun navigateTab(tabId: Int, url: String)
    fun closeTab(tabId: Int)
    /** Puts the listed tabs (all in the shared workspace) in this order. */
    fun applyOrder(tabIds: List<Int>)
    fun activeTabId(): Int?
    fun setActiveTab(tabId: Int)
    suspend fun scrollFraction(tabId: Int): Double?
    fun scrollTo(tabId: Int, fraction: Double)
}

/** Mirrors the tab list of one workspace with a peer. Twin of cobrowse-session.ts. */
class CobrowseSession(
    val sid: String,
    deviceId: String,
    private val host: CobrowseHost,
    private val send: (Message) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
    newGid: () -> String = { HandoffCrypto.randomBytes(8).toHex() },
) {
    val state = CobrowseState(deviceId, now, newGid)
    private val tabToGid = LinkedHashMap<Int, String>()
    private val gidToTab = HashMap<String, Int>()
    private val pendingNav = HashMap<String, Pair<String, Long>>()
    var followedByPeer = false
        private set
    var following = false
        private set
    private var lastSentView: Pair<String, Double>? = null
    private var lastViewFromPeer: Pair<String, Double>? = null
    var active = true
        private set

    fun stop() { active = false }

    fun startAsInviter() {
        syncLocal(initial = true)
        send(Message.CobrowseSync(sid, state.snapshot()))
    }

    fun startAsAcceptor() {
        send(Message.CobrowseSync(sid, state.snapshot()))
    }

    fun setFollowing(on: Boolean) {
        if (!active) return
        following = on
        send(Message.CobrowseFollow(sid, on))
        if (on) lastViewFromPeer?.let { applyView(it.first, it.second) }
    }

    /** Call whenever the local tab list/urls/titles/order may have changed (debounced by the caller). */
    fun onLocalChange() {
        if (active) syncLocal(initial = false)
    }

    private fun broadcast(records: List<TabRecord>) {
        if (records.isNotEmpty()) send(Message.CobrowseSync(sid, records))
    }

    private fun syncLocal(initial: Boolean) {
        val out = mutableListOf<TabRecord>()
        val current = host.localTabs()
        val currentIds = current.map { it.tabId }.toSet()
        for ((tabId, gid) in tabToGid.entries.toList()) {
            if (tabId in currentIds) continue
            unmap(tabId, gid)
            state.localClose(gid)?.let { out += it }
        }
        for (tab in current) {
            val gid = tabToGid[tab.tabId]
            if (gid == null) {
                val record = state.localOpen(tab.url, tab.title)
                map(tab.tabId, record.gid)
                out += record
                continue
            }
            if (state.get(gid) == null) continue
            val pending = pendingNav[gid]
            if (pending != null) {
                val expired = now() > pending.second
                if (tab.url == pending.first || (!tab.loading && tab.url != pending.first) || expired) pendingNav.remove(gid)
                else continue // still loading the page a peer asked for: do not report the old URL back
            }
            state.localNavigate(gid, tab.url, tab.title)?.let { out += it }
        }
        // Order: compare the sequence of tabs known on both sides.
        val localOrder = current.mapNotNull { tabToGid[it.tabId] }
        for (guard in 0..localOrder.size) {
            val known = localOrder.toSet()
            val recordOrder = state.ordered().map { it.gid }.filter { it in known }
            val index = localOrder.indices.firstOrNull { recordOrder.getOrNull(it) != localOrder[it] } ?: break
            val gid = localOrder[index]
            val full = state.ordered().map { it.gid }.filter { it != gid }
            val previous = if (index > 0) localOrder[index - 1] else null
            val target = if (previous == null) 0 else full.indexOf(previous) + 1
            out += state.localMove(gid, target)
        }
        if (!initial) broadcast(dedupe(out))
    }

    private fun map(tabId: Int, gid: String) { tabToGid[tabId] = gid; gidToTab[gid] = tabId }

    private fun unmap(tabId: Int, gid: String) {
        tabToGid.remove(tabId)
        gidToTab.remove(gid)
        pendingNav.remove(gid)
    }

    fun onMessage(message: Message) {
        if (!active) return
        when (message) {
            is Message.CobrowseSync -> applyRemote(message.tabs)
            is Message.CobrowseFollow -> followedByPeer = message.on
            is Message.CobrowseView -> {
                lastViewFromPeer = message.gid to message.fraction
                if (following) applyView(message.gid, message.fraction)
            }
            else -> Unit
        }
    }

    private fun applyRemote(records: List<TabRecord>) {
        var reorder = false
        for (change in state.applyRemote(records)) {
            when (change) {
                RemoteChange.Reorder -> reorder = true
                is RemoteChange.Open -> {
                    val tabId = host.openTab(change.record.url, change.record.title)
                    if (tabId != null) { map(tabId, change.record.gid); reorder = true }
                }
                is RemoteChange.Navigate -> {
                    val tabId = gidToTab[change.record.gid]
                    if (tabId != null) {
                        pendingNav[change.record.gid] = change.record.url to now() + PENDING_NAV_TTL_MS
                        host.navigateTab(tabId, change.record.url)
                    } else {
                        val opened = host.openTab(change.record.url, change.record.title)
                        if (opened != null) { map(opened, change.record.gid); reorder = true }
                    }
                }
                is RemoteChange.Close -> {
                    val tabId = gidToTab[change.record.gid]
                    if (tabId != null) { unmap(tabId, change.record.gid); host.closeTab(tabId) }
                }
                is RemoteChange.Retitle -> Unit
            }
        }
        if (reorder) host.applyOrder(state.ordered().mapNotNull { gidToTab[it.gid] })
        val view = lastViewFromPeer
        if (view != null && following && gidToTab.containsKey(view.first)) applyView(view.first, view.second)
    }

    private fun applyView(gid: String, fraction: Double) {
        val tabId = gidToTab[gid] ?: return
        if (host.activeTabId() != tabId) host.setActiveTab(tabId)
        host.scrollTo(tabId, fraction)
    }

    /** Leader side, called by a timer while the peer follows us: reports the active shared tab and its scroll position. */
    suspend fun pollView() {
        if (!active || !followedByPeer) return
        val tabId = host.activeTabId() ?: return
        val gid = tabToGid[tabId] ?: return
        val fraction = host.scrollFraction(tabId) ?: return
        if (!active) return
        val last = lastSentView
        if (last != null && last.first == gid && Math.abs(last.second - fraction) < 0.004) return
        lastSentView = gid to fraction
        send(Message.CobrowseView(sid, gid, fraction))
    }

    private fun dedupe(records: List<TabRecord>): List<TabRecord> {
        val latest = LinkedHashMap<String, TabRecord>()
        for (record in records) latest[record.gid] = record
        return latest.values.toList()
    }

    private companion object {
        const val PENDING_NAV_TTL_MS = 20_000L
    }
}
