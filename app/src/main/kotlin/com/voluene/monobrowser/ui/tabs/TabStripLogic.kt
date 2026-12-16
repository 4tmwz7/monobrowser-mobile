package com.voluene.monobrowser.ui.tabs

import com.voluene.monobrowser.browser.SplitPair
import com.voluene.monobrowser.browser.Tab
import com.voluene.monobrowser.settings.TabBarMode

/** Where the tab bar of wide windows is drawn (the setting, resolved for the current window). */
enum class StripPlacement { NONE, TOP, SIDE }

/** Widths of the tabs of the strip: [slot] for every tab, [active] for the active one (wider when the strip is crowded). */
data class StripWidths(val slot: Float, val active: Float)

/** A tab (or any row) of a lazy list as the reorder code sees it: its key and where it lies along the list's main axis. */
data class StripSlot(val key: Any, val offset: Float, val size: Float)

/** How a tab of the strip is marked in a split view. */
enum class StripMark { NONE, FOCUSED_PANE, OTHER_PANE }

/**
 * Pure rules of the tab bar of wide windows (the strip across the top and the list at the side): when it is shown,
 * how wide a tab is, what a tab shows at that width, where a drag lands and how it scrolls. The composables only draw
 * what this decides, so all of it is unit-tested.
 */
object TabStripLogic {
    /** The bar is for windows at least this wide and tall (never a phone, not even a phone held sideways). */
    const val MIN_WINDOW_WIDTH_DP = 840
    const val MIN_WINDOW_HEIGHT_DP = 480

    const val STRIP_HEIGHT_DP = 36
    const val SIDE_WIDTH_DP = 240
    const val RAIL_WIDTH_DP = 56

    const val TAB_MAX_DP = 220f
    const val TAB_MIN_DP = 48f
    /** The active tab never gets narrower than this (it keeps its close button). */
    const val ACTIVE_MIN_DP = 104f
    const val PINNED_DP = 36f
    const val GAP_DP = 2f

    /** A tab narrower than this is icon-only. */
    const val TITLE_MIN_DP = 84f
    /** A tab narrower than this shows no close button (unless it is the active one; middle click closes any). */
    const val CLOSE_MIN_DP = 72f

    /** Auto-scroll of a drag at the edge of the bar. */
    const val EDGE_DP = 48f
    const val EDGE_SPEED_DP_PER_S = 700f

    /** Mouse wheel: how far one notch scrolls the strip. */
    const val WHEEL_STEP_DP = 56f

    fun fits(widthDp: Int, heightDp: Int): Boolean = widthDp >= MIN_WINDOW_WIDTH_DP && heightDp >= MIN_WINDOW_HEIGHT_DP

    /** The bar for this window: nothing when the setting is off, the window is too small or it is a picture-in-picture window. */
    fun placement(mode: TabBarMode, widthDp: Int, heightDp: Int, pip: Boolean): StripPlacement = when {
        pip || !fits(widthDp, heightDp) -> StripPlacement.NONE
        mode == TabBarMode.TOP -> StripPlacement.TOP
        mode == TabBarMode.SIDE -> StripPlacement.SIDE
        else -> StripPlacement.NONE
    }

    /** Width of the side list: the full list or the icon rail. */
    fun sideWidthDp(collapsed: Boolean): Int = if (collapsed) RAIL_WIDTH_DP else SIDE_WIDTH_DP

    /** Window size left for the page (and a split view) once the bar took its part. */
    fun contentWidthDp(windowWidthDp: Int, placement: StripPlacement, collapsed: Boolean): Int =
        if (placement == StripPlacement.SIDE) windowWidthDp - sideWidthDp(collapsed) else windowWidthDp

    fun contentHeightDp(windowHeightDp: Int, placement: StripPlacement): Int =
        if (placement == StripPlacement.TOP) windowHeightDp - STRIP_HEIGHT_DP else windowHeightDp

    /**
     * Widths like Chrome: tabs share [availableDp] (the room left of the "+" button, without the pinned tabs) up to
     * [TAB_MAX_DP] each and shrink down to [TAB_MIN_DP]; the active one keeps at least [ACTIVE_MIN_DP]. A strip that
     * still does not fit scrolls.
     */
    fun widths(normalCount: Int, activeIsNormal: Boolean, availableDp: Float): StripWidths {
        if (normalCount <= 0) return StripWidths(TAB_MAX_DP, TAB_MAX_DP)
        val gaps = GAP_DP * (normalCount - 1)
        val base = ((availableDp - gaps) / normalCount).coerceIn(TAB_MIN_DP, TAB_MAX_DP)
        if (!activeIsNormal || base >= ACTIVE_MIN_DP) return StripWidths(base, base)
        if (normalCount == 1) return StripWidths(ACTIVE_MIN_DP, ACTIVE_MIN_DP)
        val others = ((availableDp - gaps - ACTIVE_MIN_DP) / (normalCount - 1)).coerceIn(TAB_MIN_DP, TAB_MAX_DP)
        return StripWidths(others, ACTIVE_MIN_DP)
    }

    /** The width of [tab] in the strip. */
    fun tabWidth(tab: Tab, active: Boolean, widths: StripWidths): Float = when {
        tab.pinned -> PINNED_DP
        active -> widths.active
        else -> widths.slot
    }

    fun showsTitle(widthDp: Float, pinned: Boolean): Boolean = !pinned && widthDp >= TITLE_MIN_DP

    /** The close button: never on a pinned tab (closing it asks first, through the menu or a middle click). */
    fun showsClose(widthDp: Float, pinned: Boolean, active: Boolean, hovered: Boolean): Boolean = when {
        pinned -> false
        active -> widthDp >= TITLE_MIN_DP
        else -> hovered && widthDp >= CLOSE_MIN_DP
    }

    /** The speaker button needs room next to the title; narrower tabs show only the icon. */
    fun showsAudio(widthDp: Float, soundOrMuted: Boolean): Boolean = soundOrMuted && widthDp >= TITLE_MIN_DP

    /** Index to scroll to so that [index] is fully on screen, or null when it already is. */
    fun revealIndex(index: Int, firstFullyVisible: Int, lastFullyVisible: Int): Int? = when {
        index < 0 -> null
        firstFullyVisible < 0 || lastFullyVisible < firstFullyVisible -> index
        index < firstFullyVisible -> index
        index > lastFullyVisible -> index
        else -> null
    }

    /** The tab whose slot holds [position] (main axis), other than [except]; null over a gap or past the ends. */
    fun slotAt(slots: List<StripSlot>, position: Float, except: Any?): Any? =
        slots.firstOrNull { it.key != except && position >= it.offset && position < it.offset + it.size }?.key

    /**
     * Auto-scroll speed (px/s) of a drag at [position] in a viewport of [viewport] px: negative near the start,
     * positive near the end, faster the closer to the edge; 0 elsewhere.
     */
    fun edgeScroll(position: Float, viewport: Float, edge: Float, maxSpeed: Float): Float = when {
        viewport <= 0f || edge <= 0f -> 0f
        position < edge -> -maxSpeed * (1f - (position / edge).coerceIn(0f, 1f))
        position > viewport - edge -> maxSpeed * (1f - ((viewport - position) / edge).coerceIn(0f, 1f))
        else -> 0f
    }

    /**
     * What the mouse wheel does to the strip: one vertical or horizontal notch scrolls [WHEEL_STEP_DP] along the strip.
     * The delta is a notch count (a touchpad sends fractions), cut to [MAX_WHEEL_NOTCHES] so a source that reports
     * larger units still moves the strip by a few tabs, not to its end.
     */
    fun wheelScroll(deltaX: Float, deltaY: Float, stepPx: Float): Float {
        val notch = if (deltaX != 0f && deltaY == 0f) deltaX else if (deltaY != 0f) deltaY else 0f
        return notch.coerceIn(-MAX_WHEEL_NOTCHES, MAX_WHEEL_NOTCHES) * stepPx
    }

    const val MAX_WHEEL_NOTCHES = 3f

    /** How [tabId] is marked while a split view is shown: the focused pane's tab is the active one, the other pane's is underlined. */
    fun mark(tabId: Long, activeId: Long, split: SplitPair?): StripMark = when {
        split == null || tabId !in split -> StripMark.NONE
        tabId == activeId -> StripMark.FOCUSED_PANE
        else -> StripMark.OTHER_PANE
    }

    /** Tab title for a tooltip / the row: the page title, else the address, else [untitled]. */
    fun label(title: String, shortUrl: String, untitled: String): String = title.ifBlank { shortUrl.ifBlank { untitled } }

    /** The tab's full address for the tooltip (empty for a blank tab). */
    fun tooltipUrl(tab: Tab): String = tab.pageUrl.takeIf { it.isNotBlank() && !com.voluene.monobrowser.util.UrlUtils.isAboutBlankUrl(it) }.orEmpty()
}
