package com.voluene.monobrowser.browser

/**
 * "Most recently used" order of the tabs (what Alt+Tab cycles through): the tab used last is first. Pure, unit-tested.
 * Only ids are kept; what a tab is (workspace, private ...) is asked through the `allowed` predicate of [previous].
 */
object TabMru {
    /** The longest history kept: older entries are of no use for "the tab I was on before". */
    const val MAX = 64

    /** [id] becomes the most recent entry (its earlier place is dropped). */
    fun touch(order: List<Long>, id: Long): List<Long> {
        if (id == 0L) return order
        if (order.firstOrNull() == id) return order
        val next = ArrayList<Long>(minOf(order.size + 1, MAX))
        next.add(id)
        for (other in order) if (other != id && next.size < MAX) next.add(other)
        return next
    }

    /** [id] is gone (the tab was closed). */
    fun remove(order: List<Long>, id: Long): List<Long> = if (id in order) order.filter { it != id } else order

    /** Entries that are not tabs any more are dropped (after a restore, a workspace deletion ...). */
    fun retain(order: List<Long>, alive: Set<Long>): List<Long> = if (order.all { it in alive }) order else order.filter { it in alive }

    /**
     * The tab "used before" [active]: the most recent entry other than [active] that [allowed] accepts (still open, in the
     * current workspace ...). Null when there is none. Because switching touches the new tab, asking again from there
     * returns to the tab just left (a toggle, like Alt+Tab).
     */
    fun previous(order: List<Long>, active: Long, allowed: (Long) -> Boolean = { true }): Long? =
        order.firstOrNull { it != active && allowed(it) }
}
