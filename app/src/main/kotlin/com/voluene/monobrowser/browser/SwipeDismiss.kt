package com.voluene.monobrowser.browser

import kotlin.math.abs
import kotlin.math.sign

/**
 * Pure maths of "swipe a tab sideways to close it": a drag past a quarter of the card (capped in dp, so wide screens
 * do not need a long drag) or a fling in the same direction closes; the fly-out takes time in proportion to the
 * distance left, so a fast fling does not slow down at the end. All in px with the density passed in, time in ms.
 */
object SwipeDismiss {
    const val DISTANCE_FRACTION = 0.25f
    const val MIN_DISTANCE_DP = 48f
    const val MAX_DISTANCE_DP = 160f

    /** Sideways release speed (dp/s) that closes the card regardless of distance. */
    const val FLING_VELOCITY_DP = 700f

    /** Sideways release speed (dp/s) that dismisses a message bar (about what 1200 px/s was on a phone). */
    const val MESSAGE_FLING_VELOCITY_DP = 450f

    /** [velocityPxPerSec] is a fling of the message bar; the threshold is in dp, so it is the same on a phone and a monitor. */
    fun isMessageFling(velocityPxPerSec: Float, density: Float): Boolean = abs(velocityPxPerSec) > MESSAGE_FLING_VELOCITY_DP * density

    /** The fly-out over a whole card width at rest; shorter when less is left or the finger was faster. */
    const val FULL_FLY_OUT_MS = 200
    const val MIN_FLY_OUT_MS = 60

    /** Drag distance (px) at which the card is "armed" (released now, it closes). */
    fun distanceThreshold(widthPx: Float, density: Float): Float =
        (widthPx * DISTANCE_FRACTION).coerceIn(MIN_DISTANCE_DP * density, MAX_DISTANCE_DP * density)
            .coerceAtMost(widthPx.coerceAtLeast(1f))

    fun isArmed(offsetPx: Float, widthPx: Float, density: Float): Boolean =
        abs(offsetPx) >= distanceThreshold(widthPx, density)

    /**
     * Released at [offsetPx] moving at [velocityPxPerSec]: true = close. A fling against the drag direction always
     * springs back (the user changed their mind).
     */
    fun shouldDismiss(offsetPx: Float, widthPx: Float, velocityPxPerSec: Float, density: Float): Boolean {
        if (offsetPx == 0f) return false
        val against = velocityPxPerSec != 0f && sign(velocityPxPerSec) != sign(offsetPx)
        val flingSpeed = FLING_VELOCITY_DP * density
        if (against && abs(velocityPxPerSec) >= flingSpeed) return false
        if (!against && abs(velocityPxPerSec) >= flingSpeed) return true
        return isArmed(offsetPx, widthPx, density)
    }

    /** Duration (ms) of the fly-out from [offsetPx] to the card's edge. */
    fun flyOutMs(offsetPx: Float, widthPx: Float, velocityPxPerSec: Float): Int {
        val width = widthPx.coerceAtLeast(1f)
        val remaining = (width - abs(offsetPx)).coerceIn(0f, width)
        val byDistance = FULL_FLY_OUT_MS * remaining / width
        val speed = abs(velocityPxPerSec)
        val byVelocity = if (speed > 0f) remaining / speed * 1000f else Float.MAX_VALUE
        return minOf(byDistance, byVelocity).toInt().coerceIn(MIN_FLY_OUT_MS, FULL_FLY_OUT_MS)
    }
}
