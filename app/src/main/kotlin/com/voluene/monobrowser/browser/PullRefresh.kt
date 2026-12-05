package com.voluene.monobrowser.browser

import kotlin.math.abs

/**
 * Pure maths of the pull-to-refresh gesture (the view only feeds it touch deltas and the release velocity).
 * Everything is in dp and dp/s, so the gesture feels the same at any density and refresh rate.
 */
object PullRefresh {
    /** Only a finger or a pen pulls: with a mouse a downward drag selects / drags and the wheel scrolls. */
    fun acceptsTool(isMouse: Boolean): Boolean = !isMouse

    /** Full length of the line, in dp of line growth. */
    const val THRESHOLD_DP = 96f

    /** The line grows a bit slower than the finger: a full line needs THRESHOLD_DP / RESISTANCE = 120 dp of travel. */
    const val RESISTANCE = 0.8f

    /** A quick downward flick refreshes from this progress on, without dragging the full distance. */
    const val FLING_MIN_PROGRESS = 0.6f

    /** Downward release speed (dp/s) that counts as a flick. */
    const val FLING_VELOCITY_DP = 1000f

    /** A pull starts when the page is at the top and the finger moves down, mostly vertically, past the slop. */
    fun shouldStartPull(dy: Float, dx: Float, slop: Float, atTop: Boolean): Boolean =
        atTop && dy > slop && dy > abs(dx)

    /** 0..1 progress of the indicator for a drag of [distance] pixels; [threshold] is the full length in pixels. */
    fun progress(distance: Float, threshold: Float): Float =
        if (threshold <= 0f) 0f else (distance * RESISTANCE / threshold).coerceIn(0f, 1f)

    /** Finger travel (dp) that fills the line. */
    val fullTravelDp: Float get() = THRESHOLD_DP / RESISTANCE

    /** The line is full: releasing now refreshes (the view gives a haptic tick when this becomes true). */
    fun isArmed(progress: Float): Boolean = progress >= 1f

    /**
     * The page refreshes when the finger is released with a full line, or with most of it and still moving down
     * fast ([velocityDpPerSec] positive = downwards).
     */
    fun shouldRefresh(progress: Float, velocityDpPerSec: Float = 0f): Boolean =
        isArmed(progress) || (progress >= FLING_MIN_PROGRESS && velocityDpPerSec >= FLING_VELOCITY_DP)
}
