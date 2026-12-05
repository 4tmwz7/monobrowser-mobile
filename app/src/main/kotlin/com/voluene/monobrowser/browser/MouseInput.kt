package com.voluene.monobrowser.browser

/** Turns the wheel's (possibly fractional, touchpad) scroll amounts into whole zoom steps. */
class WheelZoomAccumulator {
    private var sum = 0f

    /** Feeds one scroll event (positive = wheel up); returns the whole steps now due: positive = zoom in, negative = out. */
    fun add(scroll: Float): Int {
        if (scroll == 0f || scroll.isNaN()) return 0
        if (sum != 0f && (sum > 0f) != (scroll > 0f)) sum = 0f // a new direction starts over
        sum += scroll
        val steps = sum.toInt()
        sum -= steps
        return steps.coerceIn(-MAX_STEPS, MAX_STEPS)
    }

    fun reset() { sum = 0f }

    private companion object { const val MAX_STEPS = 3 }
}

/** Ctrl + left click on a link: a click that opens it in a background tab instead (decisions only). */
object CtrlClick {
    /** How long after the press the link navigation it caused may still be taken over. */
    const val WINDOW_MS = 1_000L

    fun isFresh(pressedAt: Long, now: Long): Boolean = pressedAt > 0L && now - pressedAt in 0 until WINDOW_MS
}
