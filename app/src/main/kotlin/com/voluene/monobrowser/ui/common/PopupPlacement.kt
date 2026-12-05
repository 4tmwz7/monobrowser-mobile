package com.voluene.monobrowser.ui.common

/** Top-left corner of a popup, in window pixels. */
data class PopupOrigin(val x: Int, val y: Int)

/**
 * Where a small popup (pointer menu, tooltip) goes. Pure integer geometry in window pixels, so every case (near an edge,
 * larger than the window) is unit-tested; the composables only hand it the sizes.
 */
object PopupPlacement {
    /**
     * A menu opened at a point ([x], [y]), e.g. a right click: its corner at the pointer, flipped to the other side of the
     * pointer when it would leave the window, and kept [margin] px inside it either way.
     */
    fun atPoint(x: Int, y: Int, width: Int, height: Int, windowWidth: Int, windowHeight: Int, margin: Int): PopupOrigin =
        PopupOrigin(
            fit(if (x + width <= windowWidth - margin) x else x - width, width, windowWidth, margin),
            fit(if (y + height <= windowHeight - margin) y else y - height, height, windowHeight, margin),
        )

    /**
     * A popup hanging below an element (its bounds [left], [top], [right], [bottom]) with its left edge on the element's;
     * above the element when there is no room below. Kept inside the window.
     */
    fun below(
        left: Int, top: Int, bottom: Int, width: Int, height: Int, windowWidth: Int, windowHeight: Int, margin: Int, gap: Int,
    ): PopupOrigin {
        val under = bottom + gap
        val y = if (under + height <= windowHeight - margin) under else top - gap - height
        return PopupOrigin(fit(left, width, windowWidth, margin), fit(y, height, windowHeight, margin))
    }

    /** A popup to the right of an element (a tab of the side list), its top on the element's; to the left when there is no room. */
    fun beside(
        left: Int, top: Int, right: Int, width: Int, height: Int, windowWidth: Int, windowHeight: Int, margin: Int, gap: Int,
    ): PopupOrigin {
        val after = right + gap
        val x = if (after + width <= windowWidth - margin) after else left - gap - width
        return PopupOrigin(fit(x, width, windowWidth, margin), fit(top, height, windowHeight, margin))
    }

    /** [start] moved so that [size] fits between [margin] and [limit] - [margin]; wider than the window: the start edge wins. */
    private fun fit(start: Int, size: Int, limit: Int, margin: Int): Int =
        start.coerceAtMost(limit - margin - size).coerceAtLeast(margin)
}
