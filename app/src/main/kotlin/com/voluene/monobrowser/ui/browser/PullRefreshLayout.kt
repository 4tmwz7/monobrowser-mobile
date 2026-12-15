package com.voluene.monobrowser.ui.browser

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import com.voluene.monobrowser.browser.MonoWebView
import com.voluene.monobrowser.browser.PullRefresh

/**
 * Pull-to-refresh for a single child (the page): while the page is at its top, dragging down grows a thin
 * rectangular line along the edge next to the toolbar ([lineAtBottom]); releasing it full calls [onRefresh].
 * No spinner, no rounded shapes; the address bar shows the load progress afterwards.
 * About 120 dp of finger travel fill the line (haptic tick when it is full); a quick downward flick releases it
 * earlier (see [PullRefresh]). Distances are in dp and the flick is a velocity, so it is the same at any refresh rate.
 */
class PullRefreshLayout(context: Context) : FrameLayout(context) {
    var onRefresh: () -> Unit = {}
    var lineAtBottom: Boolean = true
    var lineColor: Int
        get() = paint.color
        set(value) {
            if (paint.color == value) return // set on every recomposition of the host
            paint.color = value
            invalidate()
        }

    // Display metrics follow the window: the app moves between a phone screen and a DeX monitor without being recreated
    // (density is a handled configuration change), so they are read again at every touch and configuration change.
    private var density = 1f
    private var slop = 0f
    private var threshold = 0f
    private var lineHeight = 0f
    private var velocity: VelocityTracker? = null
    private var armed = false
    private val paint = Paint().apply { style = Paint.Style.FILL }
    private var startX = 0f
    private var startY = 0f
    private var canStart = false
    private var pulling = false
    private var progress = 0f

    init { refreshMetrics() }

    private fun refreshMetrics() {
        density = resources.displayMetrics.density
        slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
        threshold = PullRefresh.THRESHOLD_DP * density
        lineHeight = 3f * density
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration?) {
        super.onConfigurationChanged(newConfig)
        refreshMetrics()
        invalidate()
    }

    private fun content(): View? = getChildAt(0)

    /**
     * The page (not a scrollable box inside it) is being pulled down past its top. Other views: at the top is enough.
     */
    private fun pastTop(): Boolean = (content() as? MonoWebView)?.pulledPastTop ?: true

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                refreshMetrics()
                startX = ev.x
                startY = ev.y
                velocity?.clear()
                track(ev)
                // A mouse (DeX) never pulls to refresh: dragging with it selects or drags, and the wheel scrolls.
                canStart = PullRefresh.acceptsTool(isMouse = ev.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE) &&
                    content()?.canScrollVertically(-1) == false && (content() as? MonoWebView)?.pickerLocked != true
                (content() as? MonoWebView)?.pulledPastTop = false
                pulling = false
            }
            MotionEvent.ACTION_MOVE -> {
                track(ev)
                if (!pulling && PullRefresh.shouldStartPull(ev.y - startY, ev.x - startX, slop, canStart && pastTop())) {
                    pulling = true
                    startY = ev.y // the line starts growing from here
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> reset()
        }
        return pulling
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> if (pulling) {
                track(ev)
                progress = PullRefresh.progress(ev.y - startY, threshold)
                val nowArmed = PullRefresh.isArmed(progress)
                if (nowArmed && !armed) tick()
                armed = nowArmed
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                track(ev)
                val tracker = velocity
                tracker?.computeCurrentVelocity(1000)
                val dpPerSec = (tracker?.yVelocity ?: 0f) / density
                val refresh = pulling && PullRefresh.shouldRefresh(progress, dpPerSec)
                reset()
                if (refresh) onRefresh()
            }
            MotionEvent.ACTION_CANCEL -> reset()
        }
        return pulling
    }

    private fun reset() {
        val needsRedraw = pulling || progress > 0f
        pulling = false
        canStart = false
        armed = false
        progress = 0f
        velocity?.recycle()
        velocity = null
        if (needsRedraw) invalidate()
    }

    /** Release speed needs every move (the tracker works on event times, not frames). */
    private fun track(ev: MotionEvent) {
        (velocity ?: VelocityTracker.obtain().also { velocity = it }).addMovement(ev)
    }

    /** The line just became full: releasing now refreshes. */
    private fun tick() {
        performHapticFeedback(
            if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE else HapticFeedbackConstants.CLOCK_TICK,
        )
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (progress > 0f) {
            val width = this.width * progress
            val left = (this.width - width) / 2f // grows from the centre outwards
            val top = if (lineAtBottom) height - lineHeight else 0f
            canvas.drawRect(left, top, left + width, top + lineHeight, paint)
        }
    }
}
