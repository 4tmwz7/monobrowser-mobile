package com.voluene.monobrowser.browser

/**
 * Order of the tab list with pinned tabs (pure, unit-tested). Invariant: in every workspace the pinned tabs come
 * before the others; otherwise the order is the user's (drag to reorder). The list mixes workspaces, so the invariant
 * is kept by a stable partition of the whole list (pinned first), which never changes the order inside a group.
 */
object TabOrder {
    /** Pinned tabs first (stable): the order within pinned and within unpinned tabs stays as it is. */
    fun <T> normalize(tabs: List<T>, pinned: (T) -> Boolean): List<T> {
        if (tabs.none(pinned) || tabs.all(pinned)) return tabs
        val (p, rest) = tabs.partition(pinned)
        // Already in order: keep the same list (no copy, no state change).
        if (tabs.subList(0, p.size).all(pinned)) return tabs
        return p + rest
    }

    fun normalize(tabs: List<Tab>): List<Tab> = normalize(tabs) { it.pinned }

    /** Pins or unpins a tab and moves it to the end of the pinned group of the list (or to the start of the others). */
    fun setPinned(tabs: List<Tab>, id: Long, pinned: Boolean): List<Tab> {
        val tab = tabs.firstOrNull { it.id == id } ?: return tabs
        if (tab.pinned == pinned) return tabs
        val others = tabs.filterNot { it.id == id }
        val lastPinned = others.indexOfLast { it.pinned }
        val updated = tab.copy(pinned = pinned)
        // Pinning: right after the last pinned tab. Unpinning: first of the unpinned tabs (the same place on screen).
        val at = lastPinned + 1
        return others.toMutableList().apply { add(at, updated) }
    }

    /**
     * Puts the tabs of [workspaceId] that are named in [ordered] into that order (co-browsing mirrors the peer's order).
     * They only trade places among themselves: every other tab, in this workspace or another, keeps its place. Ids that
     * are not tabs of the workspace are skipped. Pinned tabs stay first (the list is normalized afterwards).
     */
    fun arrange(tabs: List<Tab>, workspaceId: String, ordered: List<Long>): List<Tab> {
        val byId = tabs.filter { it.workspaceId == workspaceId }.associateBy { it.id }
        val wanted = ordered.distinct().mapNotNull { byId[it] }
        if (wanted.size < 2) return tabs
        val wantedIds = wanted.map { it.id }.toSet()
        val slots = tabs.indices.filter { tabs[it].id in wantedIds }
        val result = tabs.toMutableList()
        slots.forEachIndexed { n, slot -> result[slot] = wanted[n] }
        return if (result == tabs) tabs else normalize(result)
    }

    /**
     * Drag to reorder inside a workspace: [id] takes the place of [targetId] (the tab under the finger). A tab never
     * crosses the border between pinned and unpinned tabs; a different workspace or an unknown id changes nothing.
     */
    fun move(tabs: List<Tab>, id: Long, targetId: Long): List<Tab> {
        if (id == targetId) return tabs
        val from = tabs.indexOfFirst { it.id == id }
        val to = tabs.indexOfFirst { it.id == targetId }
        if (from < 0 || to < 0) return tabs
        val moving = tabs[from]
        val target = tabs[to]
        if (moving.workspaceId != target.workspaceId || moving.pinned != target.pinned) return tabs
        return tabs.toMutableList().apply {
            removeAt(from)
            add(to, moving)
        }
    }
}
