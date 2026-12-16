package com.voluene.monobrowser.browser

import kotlin.math.abs

/**
 * Decides when the bottom bar hides/shows from WebView scroll deltas.
 * Hiding the bar resizes the page, which can itself produce scroll events; those are ignored for [settleMs].
 */
class BarScrollTracker(
    /** Scroll distance that toggles the bar, in dp (WebView reports physical pixels: [onScroll] gets the density). */
    private val thresholdDp: Float = DEFAULT_THRESHOLD_DP,
    private val settleMs: Long = 350,
) {
    companion object {
        /** 24 px on a ~2.7x phone, the same finger travel on a 1x monitor. */
        const val DEFAULT_THRESHOLD_DP = 9f
    }

    private var accumulated = 0
    private var lastToggle = Long.MIN_VALUE / 2

    /**
     * Returns the new "hidden" state when it changes, otherwise null. [density]: physical pixels per dp of the window now.
     * [atEnd]: the page cannot scroll further down (only passed when the bar is to come back there, like at the top).
     */
    fun onScroll(dy: Int, scrollY: Int, hidden: Boolean, now: Long, density: Float = 1f, atEnd: Boolean = false): Boolean? {
        val threshold = (thresholdDp * density).coerceAtLeast(1f)
        if (scrollY <= 0) {
            accumulated = 0
            return if (hidden) toggled(now, false) else null
        }
        if (atEnd) {
            accumulated = 0
            return if (hidden) toggled(now, false) else null
        }
        if (now - lastToggle < settleMs) return null
        // A reversal resets the accumulated distance, so jitter does not flip the bar.
        if (accumulated != 0 && (accumulated > 0) != (dy > 0)) accumulated = 0
        accumulated += dy
        return when {
            accumulated >= threshold && !hidden -> toggled(now, true)
            accumulated <= -threshold && hidden -> toggled(now, false)
            abs(accumulated) >= threshold -> { accumulated = 0; null }
            else -> null
        }
    }

    fun reset() { accumulated = 0 }

    private fun toggled(now: Long, hidden: Boolean): Boolean {
        accumulated = 0
        lastToggle = now
        return hidden
    }
}

/**
 * The floating bar lies over the page and would hide its last lines for good (with a top bar: its first lines). While
 * the page is at that edge the screen gives it the room of the pill back (the page is resized once, not per frame) and
 * the bar stays shown; the room is taken away again only well clear of the edge. Pure, unit-tested.
 */
object PageEndReserve {
    /** This close (dp) to the edge the page counts as at it (rounding of scroll positions). */
    const val AT_EDGE_DP = 2f

    /**
     * This far (dp) from the edge the room is given up. More than the room itself (pill + lift + navigation or gesture
     * area, about 116 dp at most): resizing the page changes the distance by that much and must not flip the decision back.
     */
    const val RELEASE_DP = 160f

    /**
     * [distanceDp]: how far the page can still scroll towards the edge the bar is at (0 = there, or it cannot scroll).
     * [unsettled]: a page still loading under a bar at the bottom and not scrolled yet. Its height is not final, so not
     * being able to scroll does not mean it ends here; the room would show as an empty band under the pill.
     */
    fun next(reserved: Boolean, distanceDp: Float, unsettled: Boolean = false): Boolean = when {
        unsettled -> false
        distanceDp <= AT_EDGE_DP -> true
        distanceDp > RELEASE_DP -> false
        else -> reserved
    }
}
