package com.voluene.monobrowser.ui.browser

import com.voluene.monobrowser.settings.BarItem

/**
 * What of the address bar fits a narrow row, so the address keeps at least [MIN_ADDRESS_DP] of text. All sizes are dp.
 * Pure, unit-tested.
 *
 * Back and forward are always on the bar, as are the menu and (where shown) the tab counter. When the row is short the
 * reader button and then the blocked counter go first (they only ever get what is left in the field), then the added
 * buttons and reload, and last the paddings shrink ("compact"): on the narrowest phones (320 dp) the address then
 * keeps at least [NARROW_ADDRESS_DP].
 *
 * The buttons depend only on the row's width and the chosen elements, never on the page, so they do not jump while a
 * page loads.
 */
object BarFit {
    /** The least width of the URL text. */
    const val MIN_ADDRESS_DP = 96f

    /** What it may go down to on a 320 dp window. */
    const val NARROW_ADDRESS_DP = 72f

    /** An icon button of the bar. */
    const val BUTTON_DP = 38f
    const val COMPACT_BUTTON_DP = 34f

    /** The tab counter on the docked bar (32 dp box, 6 dp either side; compact 3 dp). */
    const val COUNTER_DP = 44f
    const val COMPACT_COUNTER_DP = 38f

    /** Padding inside the address field, each side. */
    const val FIELD_PADDING_DP = 6f
    const val COMPACT_FIELD_PADDING_DP = 4f

    /** The field's outer padding when it is the first / last element of the row. */
    const val FIELD_EDGE_DP = 8f
    const val COMPACT_FIELD_EDGE_DP = 2f

    /** The most a compact row keeps of its own side padding (the floating pill's). */
    private const val COMPACT_SIDE_DP = 2f

    /** Lock / warning icon with its gap. */
    const val LOCK_DP = 26f

    /** The reader button inside the field. */
    const val READER_DP = 28f

    /** The blocked counter: gap + shield + gap, then each digit. */
    const val BADGE_ICON_DP = 15f
    const val BADGE_DIGIT_DP = 7f

    fun badgeDp(count: Int): Float = if (count <= 0) 0f else BADGE_ICON_DP + BADGE_DIGIT_DP * count.toString().length

    /** Taken off the bar while the address does not fit, in this order. */
    private val OPTIONAL = listOf(BarItem.SHARE, BarItem.BOOKMARKS, BarItem.BOOKMARK, BarItem.NEW_TAB, BarItem.RELOAD)

    fun buttonDp(compact: Boolean): Float = if (compact) COMPACT_BUTTON_DP else BUTTON_DP
    fun fieldPaddingDp(compact: Boolean): Float = if (compact) COMPACT_FIELD_PADDING_DP else FIELD_PADDING_DP
    fun fieldEdgeDp(compact: Boolean): Float = if (compact) COMPACT_FIELD_EDGE_DP else FIELD_EDGE_DP

    /** The width of the address field in a row of [rowDp] with [items]. */
    fun fieldDp(rowDp: Float, items: List<BarItem>, compact: Boolean = false): Float {
        var width = rowDp
        items.forEach { item ->
            width -= when (item) {
                BarItem.ADDRESS -> 0f
                BarItem.TABS -> if (compact) COMPACT_COUNTER_DP else COUNTER_DP
                else -> buttonDp(compact)
            }
        }
        if (items.firstOrNull() == BarItem.ADDRESS) width -= fieldEdgeDp(compact)
        if (items.lastOrNull() == BarItem.ADDRESS) width -= fieldEdgeDp(compact)
        return width.coerceAtLeast(0f)
    }

    /** A row as laid out: the elements shown, whether the paddings are shrunk, its side padding and the field's width. */
    data class Fit(val items: List<BarItem>, val compact: Boolean, val sideDp: Float, val fieldDp: Float)

    /** How [items] fit a row [widthDp] wide that pads its sides by [sideDp]. */
    fun fit(widthDp: Float, items: List<BarItem>, sideDp: Float = 0f): Fit {
        val needed = 2 * FIELD_PADDING_DP + LOCK_DP + MIN_ADDRESS_DP
        var shown = items
        OPTIONAL.forEach { if (fieldDp(widthDp - 2 * sideDp, shown) < needed) shown = shown - it }
        val compact = fieldDp(widthDp - 2 * sideDp, shown) < needed
        val side = if (compact) minOf(sideDp, COMPACT_SIDE_DP) else sideDp
        return Fit(shown, compact, side, fieldDp(widthDp - 2 * side, shown, compact))
    }

    /**
     * The room (dp) left in a field of [fieldDp] for the extras, after the address has its minimum: first the "Not
     * secure" words ([warningDp], 0 = none), then the reader button, then the blocked counter.
     */
    data class Extras(val warning: Boolean, val reader: Boolean, val badgeRoomDp: Float)

    fun extras(fieldDp: Float, lock: Boolean, warningDp: Float, reader: Boolean, compact: Boolean = false): Extras {
        var room = fieldDp - 2 * fieldPaddingDp(compact) - (if (lock) LOCK_DP else 0f) - MIN_ADDRESS_DP
        val warning = warningDp > 0f && room >= warningDp
        if (warning) room -= warningDp
        val showReader = reader && room >= READER_DP
        if (showReader) room -= READER_DP
        return Extras(warning, showReader, room.coerceAtLeast(0f))
    }
}
