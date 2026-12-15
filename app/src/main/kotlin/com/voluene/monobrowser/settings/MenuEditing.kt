package com.voluene.monobrowser.settings

/**
 * The edits of the in-place menu editor, as pure functions of the settings (the caller passes them to
 * `updateSettings`). The editor only sees the entries that exist right now (context-dependent ones such as
 * picture in picture may be missing), so every order change is expressed on that shown subset and merged into the
 * full stored order without moving the entries it does not show.
 */
object MenuEditing {
    /**
     * [order] with the entries of [newShown] rearranged to that sequence: they take over, in turn, the places that
     * the same entries occupied; every other entry keeps its place. Ids missing from [order] are ignored.
     */
    fun applyShownOrder(order: List<MenuId>, newShown: List<MenuId>): List<MenuId> {
        val set = newShown.toSet()
        val queue = newShown.filter { it in order }.distinct().iterator()
        return order.map { if (it in set && queue.hasNext()) queue.next() else it }
    }

    /** NORMAL -> WIDE -> SMALL -> NORMAL. */
    fun nextSize(size: MenuTileSize): MenuTileSize = when (size) {
        MenuTileSize.NORMAL -> MenuTileSize.WIDE
        MenuTileSize.WIDE -> MenuTileSize.SMALL
        MenuTileSize.SMALL -> MenuTileSize.NORMAL
    }

    fun reorder(s: AppSettings, newShown: List<MenuId>): AppSettings =
        s.copy(menuOrder = MenuLayout.ids(applyShownOrder(MenuLayout.order(s.menuOrder), newShown)))

    fun cycleSize(s: AppSettings, id: MenuId): AppSettings =
        s.copy(menuTileSizes = MenuLayout.withSize(s.menuTileSizes, id, nextSize(MenuLayout.size(s.menuTileSizes, id))))

    fun setSize(s: AppSettings, id: MenuId, size: MenuTileSize): AppSettings =
        s.copy(menuTileSizes = MenuLayout.withSize(s.menuTileSizes, id, size))

    /** Hides [id] (Settings cannot be hidden). Its place in the order is kept. */
    fun hide(s: AppSettings, id: MenuId): AppSettings =
        if (id.mandatory || id in MenuLayout.hidden(s.menuHidden)) s else s.copy(menuHidden = MenuLayout.toggle(s.menuHidden, id))

    /** Shows [id] again, as the last of the [shown] entries (the end of the grid). */
    fun restore(s: AppSettings, id: MenuId, shown: List<MenuId>): AppSettings {
        if (id !in MenuLayout.hidden(s.menuHidden)) return s
        val unhidden = s.copy(menuHidden = MenuLayout.toggle(s.menuHidden, id))
        return reorder(unhidden, shown.filter { it != id } + id)
    }

    fun reset(s: AppSettings): AppSettings = s.copy(menuOrder = emptyList(), menuHidden = emptyList(), menuTileSizes = emptyMap())
}
