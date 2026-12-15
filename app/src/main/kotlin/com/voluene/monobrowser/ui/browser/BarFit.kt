package com.voluene.monobrowser.ui.browser

import com.voluene.monobrowser.settings.BarItem

/**
 * What of the address bar fits a narrow row, so the address keeps at least [MIN_ADDRESS_DP] of text. All sizes are dp.
 * Pure, unit-tested.
 *
 * The buttons depend only on the row's width and the chosen elements, never on the page, so they do not jump while a
 * page loads. The icons inside the field take what is left over.
 */
object BarFit {
    /** The least width of the URL text. */
    const val MIN_ADDRESS_DP = 96f

    /** An icon button of the bar. */
    const val BUTTON_DP = 38f

    /** The tab counter on the docked bar (32 dp box, 6 dp either side). */
    const val COUNTER_DP = 44f

    /** Padding inside the address field, each side. */
    const val FIELD_PADDING_DP = 6f

    /** The field's outer padding when it is the first / last element of the row. */
    const val FIELD_EDGE_DP = 8f

    /** Lock / warning icon with its gap. */
    const val LOCK_DP = 26f

    /** The reader button inside the field. */
    const val READER_DP = 28f

    /** The blocked counter: gap + shield + gap, then each digit. */
    const val BADGE_ICON_DP = 15f
    const val BADGE_DIGIT_DP = 7f

    fun badgeDp(count: Int): Float = if (count <= 0) 0f else BADGE_ICON_DP + BADGE_DIGIT_DP * count.toString().length

    /** Dropped first, while the address and the reader button do not fit. */
    private val NAVIGATION = listOf(BarItem.FORWARD, BarItem.BACK)

    /** Dropped after the reader button's room is given up. The menu and the tab counter always stay. */
    private val OPTIONAL = listOf(BarItem.SHARE, BarItem.BOOKMARKS, BarItem.BOOKMARK, BarItem.NEW_TAB, BarItem.RELOAD)

    /** The width of the address field in a row of [rowDp] with [items]. */
    fun fieldDp(rowDp: Float, items: List<BarItem>): Float {
        var width = rowDp
        items.forEach { item ->
            width -= when (item) {
                BarItem.ADDRESS -> 0f
                BarItem.TABS -> COUNTER_DP
                else -> BUTTON_DP
            }
        }
        if (items.firstOrNull() == BarItem.ADDRESS) width -= FIELD_EDGE_DP
        if (items.lastOrNull() == BarItem.ADDRESS) width -= FIELD_EDGE_DP
        return width.coerceAtLeast(0f)
    }

    /** The elements of [items] shown in a row of [rowDp], in their order. */
    fun items(rowDp: Float, items: List<BarItem>): List<BarItem> {
        val bare = 2 * FIELD_PADDING_DP + LOCK_DP + MIN_ADDRESS_DP
        var shown = items
        fun dropWhileShort(order: List<BarItem>, needed: Float) {
            order.forEach { if (fieldDp(rowDp, shown) < needed) shown = shown - it }
        }
        dropWhileShort(NAVIGATION, bare + READER_DP)
        dropWhileShort(OPTIONAL, bare)
        return shown
    }

    /**
     * The room (dp) left in a field of [fieldDp] for the extras, after the address has its minimum: first the "Not
     * secure" words ([warningDp], 0 = none), then the reader button, then the blocked counter.
     */
    data class Extras(val warning: Boolean, val reader: Boolean, val badgeRoomDp: Float)

    fun extras(fieldDp: Float, lock: Boolean, warningDp: Float, reader: Boolean): Extras {
        var room = fieldDp - 2 * FIELD_PADDING_DP - (if (lock) LOCK_DP else 0f) - MIN_ADDRESS_DP
        val warning = warningDp > 0f && room >= warningDp
        if (warning) room -= warningDp
        val showReader = reader && room >= READER_DP
        if (showReader) room -= READER_DP
        return Extras(warning, showReader, room.coerceAtLeast(0f))
    }
}
