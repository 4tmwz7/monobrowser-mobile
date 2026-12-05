package com.voluene.monobrowser.browser

/** When private tabs lock (Settings → Privacy → "Lock private tabs"). Pure. */
object PrivateLock {
    /**
     * The app came back to the front (or has been a picture-in-picture window for a while): lock when the setting is
     * on, some private tab (or a private Glance) is open, and the app was away (since [backgroundAtMs],
     * elapsed-realtime; 0 = never left) for at least [delaySec].
     */
    fun shouldLock(enabled: Boolean, hasPrivate: Boolean, backgroundAtMs: Long, nowMs: Long, delaySec: Int): Boolean =
        enabled && hasPrivate && backgroundAtMs > 0 && nowMs - backgroundAtMs >= delaySec * 1_000L

    /**
     * The window is protected (FLAG_SECURE: no screenshots / recordings, blank Recents thumbnail) while a private page
     * is on screen: the active tab, the Glance or the floating video window (which stays over normal tabs) - or while
     * another surface shows private tabs ([surfacePrivate], see [surfaceShowsPrivate]).
     */
    fun secureWindow(
        setting: Boolean, activePrivate: Boolean, glancePrivate: Boolean, floatingPrivate: Boolean = false,
        surfacePrivate: Boolean = false,
    ): Boolean = setting && (activePrivate || glancePrivate || floatingPrivate || surfacePrivate)

    /**
     * A surface over a normal tab shows private tabs (title, address or page preview): the tab switcher or its pull-in
     * copy listing private tabs of the workspace, the command palette while private tabs can be listed there, or the
     * page of a private neighbour sliding in during the address bar swipe, the tab bar of a wide window listing private
     * tabs of the workspace (its titles and tooltips). Every such surface counts, locked or not
     * (locked tabs are blanked there, the window stays protected anyway).
     */
    fun surfaceShowsPrivate(
        switcherOpen: Boolean, switcherListsPrivate: Boolean,
        paletteOpen: Boolean, paletteListsPrivate: Boolean,
        swipeNeighbourPrivate: Boolean,
        stripShown: Boolean = false, stripListsPrivate: Boolean = false,
    ): Boolean = (switcherOpen && switcherListsPrivate) || (paletteOpen && paletteListsPrivate) || swipeNeighbourPrivate ||
        (stripShown && stripListsPrivate)

    /** What a surface may show of [tabPrivate] tabs while [locked]: nothing of the page (no title, address, preview). */
    fun redact(locked: Boolean, tabPrivate: Boolean): Boolean = locked && tabPrivate

    /**
     * The lock pane covers the screen: private tabs are locked and something private would be visible - the active
     * tab, the Glance or the floating video window. In picture in picture the window shows the active tab (or the
     * floating one), so those decide there. The tab switcher stays reachable (it blanks private tabs itself, and a
     * private floating window is hidden while locked).
     */
    fun coversScreen(
        locked: Boolean, pictureInPicture: Boolean, tabSwitcherOpen: Boolean,
        activePrivate: Boolean, glancePrivate: Boolean, floatingPrivate: Boolean,
    ): Boolean = when {
        !locked -> false
        pictureInPicture -> activePrivate || floatingPrivate
        tabSwitcherOpen -> false
        else -> activePrivate || glancePrivate || floatingPrivate
    }

    /**
     * What the browser screen last showed, for [dismissPrivateScoped]: the active tab, whether it is private, and whether
     * private tabs are locked.
     */
    data class Scope(val activeId: Long, val activePrivate: Boolean, val locked: Boolean)

    /**
     * The UI that belongs to the active private tab (reader, palette with its typed text, site info, back / forward
     * steps, link menu, address menu, menus and sheets, find bar, a private Glance) closes at once, without its exit
     * animation: when the active tab moves away from a private tab (lock pane "Go to normal tabs", Back, a link from
     * another app, any switch) - nothing of it may stay on screen over the next tab, which may be a normal one without
     * FLAG_SECURE - and when private tabs lock while a private tab is active, so its UI does not come back after the
     * lock pane is left.
     */
    fun dismissPrivateScoped(before: Scope, now: Scope): Boolean =
        (before.activePrivate && before.activeId != now.activeId) || (now.locked && !before.locked && now.activePrivate)

    /** A private tab's video may not go into a floating window (in-app or system) while private tabs are locked. */
    fun mayFloat(locked: Boolean, tabPrivate: Boolean): Boolean = !(locked && tabPrivate)

    /**
     * When the time away began, for the lock delay: the picture-in-picture window counts as away (the activity stays
     * started there), also when it was closed just before the activity stopped ([pipEndedAtMs] within [CARRY_MS]).
     */
    fun awaySince(nowMs: Long, pipSinceMs: Long, pipCarryMs: Long, pipEndedAtMs: Long): Long = when {
        pipSinceMs > 0 -> pipSinceMs
        pipCarryMs > 0 && nowMs - pipEndedAtMs in 0..CARRY_MS -> pipCarryMs
        else -> nowMs
    }

    const val CARRY_MS = 2_000L
}
