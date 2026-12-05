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

    private val density = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val threshold = PullRefresh.THRESHOLD_DP * density
    private var velocity: VelocityTracker? = null
    private var armed = false
    private val lineHeight = 3f * density
    private val paint = Paint().apply { style = Paint.Style.FILL }
    private var startX = 0f
    private var startY = 0f
    private var canStart = false
    private var pulling = false
    private var progress = 0f

    private fun content(): View? = getChildAt(0)

    /**
     * The page (not a scrollable box inside it) is being pulled down past its top. Other views: at the top is enough.
     */
    private fun pastTop(): Boolean = (content() as? MonoWebView)?.pulledPastTop ?: true

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = ev.x
                startY = ev.y
                velocity?.clear()
                track(ev)
                canStart = content()?.canScrollVertically(-1) == false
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
        pulling = false
        canStart = false
        armed = false
        progress = 0f
        velocity?.recycle()
        velocity = null
        invalidate()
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
