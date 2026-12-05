package com.voluene.monobrowser.browser

/**
 * How much the browser may keep in memory on this device (pure; the inputs come from ActivityManager / Runtime).
 * Old 32-bit phones with 1-2 GB RAM kill a process with five live WebViews and full-size bitmaps; there the budget
 * is smaller, everywhere else nothing changes.
 */
object MemoryBudget {
    /** Java heap limit (MB) under which the device is treated like a low-RAM one. */
    const val SMALL_HEAP_MB = 256

    /** Live WebViews allowed at once (the rest sleep; see [SleepPolicy]). */
    fun maxLiveWebViews(lowRamDevice: Boolean, maxHeapMb: Long, is64Bit: Boolean): Int = when {
        lowRamDevice || maxHeapMb < SMALL_HEAP_MB -> 2
        !is64Bit -> 3
        else -> SleepPolicy.DEFAULT_MAX_LIVE
    }

    /** True when previews should be small and only be taken when there is room (see [previewWidth], [canCapture]). */
    fun constrained(lowRamDevice: Boolean, maxHeapMb: Long): Boolean = lowRamDevice || maxHeapMb < SMALL_HEAP_MB

    /** Width (px) of the sharper page-swipe preview: about half the screen, smaller on constrained devices. */
    fun previewWidth(screenWidthPx: Int, constrained: Boolean): Int =
        (screenWidthPx / 2).coerceIn(MIN_PREVIEW_PX, if (constrained) MAX_PREVIEW_PX_CONSTRAINED else MAX_PREVIEW_PX)

    /** A page capture is skipped when the Java heap has less than this much room left. */
    const val CAPTURE_HEADROOM_BYTES = 32L shl 20

    fun canCapture(maxHeapBytes: Long, usedHeapBytes: Long, bitmapBytes: Long): Boolean =
        maxHeapBytes - usedHeapBytes - bitmapBytes >= CAPTURE_HEADROOM_BYTES

    /** What to give back for an `onTrimMemory` level (ComponentCallbacks2 values, copied so this stays pure). */
    enum class Trim { NONE, DROP_PREVIEWS, SLEEP_BACKGROUND }

    fun trimAction(level: Int): Trim = when {
        // In the background: BACKGROUND (40), MODERATE (60), COMPLETE (80) - the process is on the kill list.
        level >= TRIM_BACKGROUND -> Trim.SLEEP_BACKGROUND
        // UI hidden (20): previews are cheap to recreate and nobody sees them now.
        level >= TRIM_UI_HIDDEN -> Trim.DROP_PREVIEWS
        // While visible: LOW (10) and CRITICAL (15) free WebViews, MODERATE (5) only the previews.
        level >= TRIM_RUNNING_LOW -> Trim.SLEEP_BACKGROUND
        level >= TRIM_RUNNING_MODERATE -> Trim.DROP_PREVIEWS
        else -> Trim.NONE
    }

    const val MIN_PREVIEW_PX = 240
    const val MAX_PREVIEW_PX = 720
    const val MAX_PREVIEW_PX_CONSTRAINED = 480

    // android.content.ComponentCallbacks2 constants (stable platform values).
    const val TRIM_RUNNING_MODERATE = 5
    const val TRIM_RUNNING_LOW = 10
    const val TRIM_RUNNING_CRITICAL = 15
    const val TRIM_UI_HIDDEN = 20
    const val TRIM_BACKGROUND = 40
}
