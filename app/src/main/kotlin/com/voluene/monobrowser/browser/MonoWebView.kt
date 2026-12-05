package com.voluene.monobrowser.browser

import android.content.Context
import android.webkit.WebView

/**
 * WebView that tells pull-to-refresh when the page itself is pulled past its top. Chromium reports an overscroll
 * only for the root scroller and only for the part of a gesture nobody consumed: scrolling a list inside the page
 * up to its top (gesture latched to that list), or a page with `overscroll-behavior: none`, never reports one.
 * That is what Chrome's own pull-to-refresh is based on.
 */
class MonoWebView(context: Context) : WebView(context) {
    /** The current gesture ran into the top of the page (reset by the pull-to-refresh layout on each touch down). */
    var pulledPastTop = false

    /**
     * True while this tab plays media (or is the floating video): the app going to the background must not hide
     * the page from Chromium, which would stop the playback itself (whatever the page thinks of its visibility).
     */
    var keepPlayingInBackground: () -> Boolean = { false }

    /** A second finger is (or was, [PINCH_SETTLE_MS] ago) on the page: scale changes now are the user's zoom. */
    private var pinching = false
    private var pinchEndedAt = 0L

    fun isUserZooming(): Boolean = pinching || android.os.SystemClock.uptimeMillis() - pinchEndedAt < PINCH_SETTLE_MS

    /** The user tapped the page (finger lifted close to where it went down): starts a user-activation window. */
    var onUserTap: () -> Unit = {}
    private var downX = 0f
    private var downY = 0f

    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        // A middle click is ours (background tab). Chromium gets its down (that is what updates the hit test read by
        // the delayed handler) but the release arrives as a cancel, so it never completes a click of its own
        // (auxclick / opening the link in a new window next to ours).
        if (event.isFromSource(android.view.InputDevice.SOURCE_MOUSE)) {
            val action = event.actionMasked
            if (action == android.view.MotionEvent.ACTION_DOWN) {
                swallowMouseGesture = event.buttonState and android.view.MotionEvent.BUTTON_TERTIARY != 0
            } else if (swallowMouseGesture) {
                if (action == android.view.MotionEvent.ACTION_UP || action == android.view.MotionEvent.ACTION_CANCEL) {
                    swallowMouseGesture = false
                    val cancel = android.view.MotionEvent.obtain(event).apply { this.action = android.view.MotionEvent.ACTION_CANCEL }
                    try { super.dispatchTouchEvent(cancel) } finally { cancel.recycle() }
                }
                return true
            }
        }
        when (event.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> { downX = event.x; downY = event.y }
            android.view.MotionEvent.ACTION_POINTER_DOWN -> pinching = true
            android.view.MotionEvent.ACTION_CANCEL -> if (pinching) { pinching = false; pinchEndedAt = android.os.SystemClock.uptimeMillis() }
            android.view.MotionEvent.ACTION_UP -> {
                if (pinching) { pinching = false; pinchEndedAt = android.os.SystemClock.uptimeMillis() }
                val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
                if (kotlin.math.abs(event.x - downX) <= slop && kotlin.math.abs(event.y - downY) <= slop) onUserTap()
            }
        }
        return super.dispatchTouchEvent(event)
    }

    /**
     * Mouse (DeX, a mouse or touchpad on a tablet): the right button opens the link menu, the middle button opens the
     * link in a background tab. Both read the link under the pointer from Chromium's hit test, which Chromium updates
     * from the button's ACTION_DOWN asynchronously, so the reaction waits [HIT_TEST_DELAY_MS] (and is dropped if the
     * view is detached or destroyed meanwhile).
     */
    var onSecondaryClick: () -> Unit = {}
    var onMiddleClick: () -> Unit = {}
    private var lastMouseMenuAt = 0L
    private var swallowMouseGesture = false
    private var destroyed = false
    private val secondaryClick = Runnable { if (alive()) onSecondaryClick() }
    private val middleClick = Runnable { if (alive()) onMiddleClick() }

    private fun alive(): Boolean = !destroyed && isAttachedToWindow

    override fun dispatchGenericMotionEvent(event: android.view.MotionEvent): Boolean {
        val action = event.actionMasked
        if ((action == android.view.MotionEvent.ACTION_BUTTON_PRESS || action == android.view.MotionEvent.ACTION_BUTTON_RELEASE) &&
            event.isFromSource(android.view.InputDevice.SOURCE_MOUSE)
        ) {
            val press = action == android.view.MotionEvent.ACTION_BUTTON_PRESS
            when (event.actionButton) {
                android.view.MotionEvent.BUTTON_SECONDARY -> if (press) {
                    // Set now, not when the delayed menu opens: Chromium may turn the click into a long press at once.
                    // A right click opens a menu only, so it is not a user activation (unlike a tap).
                    lastMouseMenuAt = android.os.SystemClock.uptimeMillis()
                    removeCallbacks(secondaryClick)
                    postDelayed(secondaryClick, HIT_TEST_DELAY_MS)
                }
                android.view.MotionEvent.BUTTON_TERTIARY -> {
                    if (press) {
                        onUserTap() // opening a link is a user gesture, like a tap
                        removeCallbacks(middleClick)
                        postDelayed(middleClick, HIT_TEST_DELAY_MS)
                    }
                    return true // no autoscroll / paste: the page does not get the middle click
                }
            }
        }
        return super.dispatchGenericMotionEvent(event)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(secondaryClick)
        removeCallbacks(middleClick)
        swallowMouseGesture = false
        super.onDetachedFromWindow()
    }

    override fun destroy() {
        destroyed = true
        removeCallbacks(secondaryClick)
        removeCallbacks(middleClick)
        super.destroy()
    }

    /** Chromium may also treat the right click as a long press: one menu per click. */
    override fun performLongClick(): Boolean {
        if (android.os.SystemClock.uptimeMillis() - lastMouseMenuAt < MOUSE_MENU_DEDUPE_MS) return true
        return super.performLongClick()
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (event.action == android.view.KeyEvent.ACTION_UP && event.keyCode == android.view.KeyEvent.KEYCODE_ENTER) onUserTap()
        return super.dispatchKeyEvent(event)
    }

    /** When the user last asked to play (notification, Now Bar, lock screen): it starts before the page reports it. */
    private var playRequestedAt = 0L

    private fun keepVisible(): Boolean =
        keepPlayingInBackground() || android.os.SystemClock.elapsedRealtime() - playRequestedAt < PLAY_GRACE_MS

    /**
     * Play was pressed outside the app (e.g. after the floating window was closed): Chromium must see the page as
     * visible before playback starts, or it pauses it again right away.
     */
    fun onPlayRequested() {
        playRequestedAt = android.os.SystemClock.elapsedRealtime()
        super.onWindowVisibilityChanged(android.view.View.VISIBLE)
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        if (visibility != android.view.View.VISIBLE && keepVisible()) {
            super.onWindowVisibilityChanged(android.view.View.VISIBLE)
            return
        }
        super.onWindowVisibilityChanged(visibility)
    }

    /** Playback stopped while the app is in the background: let Chromium know the page is hidden after all. */
    fun applyRealVisibility() {
        if (!keepVisible()) super.onWindowVisibilityChanged(windowVisibility)
    }

    private companion object {
        const val PLAY_GRACE_MS = 5_000L
        const val HIT_TEST_DELAY_MS = 120L
        const val MOUSE_MENU_DEDUPE_MS = 600L
        /** A zoom animation may still report scales after the fingers are lifted. */
        const val PINCH_SETTLE_MS = 1_000L
    }

    override fun onOverScrolled(scrollX: Int, scrollY: Int, clampedX: Boolean, clampedY: Boolean) {
        super.onOverScrolled(scrollX, scrollY, clampedX, clampedY)
        if (clampedY && scrollY <= 0) pulledPastTop = true
    }
}
