package com.voluene.monobrowser.pdf

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.GestureDetector
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.OverScroller
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pages one below the other: drag and fling, pinch, double tap (and mouse wheel, Ctrl + wheel, keyboard). Every page near
 * the screen has a picture at normal size; while zoomed in, the visible part is drawn again sharply once it rests.
 */
@SuppressLint("ViewConstructor")
class PdfView(context: Context) : View(context) {
    /** The page being read and the number of pages. */
    var onPage: (page: Int, count: Int) -> Unit = { _, _ -> }

    /** Room at the bottom that is covered by the system's navigation bar. */
    var bottomInset = 0
        set(value) { if (field != value) { field = value; relayout() } }

    /** The hairline between two pages (white pages on a white background would run into each other). */
    var lineColor = Color.LTGRAY
        set(value) { if (field != value) { field = value; invalidate() } }

    private var pages: PdfPages? = null
    private var layout: PdfLayout? = null
    private var scale = 1f
    private var x = 0f
    private var y = 0f
    private var reported = -1

    /** The page asked for with [goTo], named until the reader scrolls (-1: the page in the middle of the screen). */
    private var named = -1

    private val density = resources.displayMetrics.density
    private val picture = Paint(Paint.FILTER_BITMAP_FLAG)
    private val paper = Paint().apply { color = Color.WHITE }
    private val line = Paint()
    private val rect = RectF()

    /** Whole pages at normal size, only those near the screen (see [wanted]). */
    private val pictures = HashMap<Int, Bitmap>()

    /** Pages that cannot be drawn: left white, not asked for again. */
    private val failed = HashSet<Int>()

    /** A sharp piece of a page: [area] in pixels of the page at [scale]. */
    private class Detail(val page: Int, val scale: Float, val area: RectF, val bitmap: Bitmap)
    private var details: List<Detail> = emptyList()

    private var scope: CoroutineScope? = null
    private var drawing: Job? = null
    private var sharpening: Job? = null

    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    /** A document with the same pages (the same one, opened again) keeps the zoom, the place and the pictures. */
    fun show(pages: PdfPages) {
        val same = this.pages?.sizes == pages.sizes
        this.pages = pages
        failed.clear()
        if (!same) {
            pictures.clear()
            details = emptyList()
            scale = 1f
            x = 0f
            y = 0f
            named = -1
            reported = -1
        }
        relayout()
    }

    fun goTo(page: Int) {
        val layout = layout ?: return
        scroller.forceFinished(true)
        named = page.coerceIn(0, layout.count - 1)
        moveTo(x, layout.top(named, scale) - GAP_DP * density * scale, scrolled = false)
    }

    private fun relayout() {
        val pages = pages ?: return
        if (width == 0 || height == 0) return
        val old = layout
        val share = old?.shareOf(y, scale) ?: 0f
        val sideways = old?.let { if (it.maxX(scale) > 0) x / it.maxX(scale) else 0f } ?: 0f
        val next = PdfLayout(pages.sizes, width, (height - bottomInset).coerceAtLeast(1), (MAX_PAGE_DP * density).roundToInt(), (GAP_DP * density).roundToInt())
        if (old != null && old.baseWidth != next.baseWidth) pictures.clear()
        layout = next
        details = emptyList()
        moveTo(sideways * next.maxX(scale), next.offsetOf(share, scale), scrolled = false)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = relayout()

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        scope = MainScope()
        post { requestFocus() } // keys scroll the pages, not the buttons above
        refresh()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        scope?.cancel()
        scope = null
        drawing = null
        sharpening = null
    }

    private fun moveTo(toX: Float, toY: Float, scrolled: Boolean = true) {
        val layout = layout ?: return
        x = toX.coerceIn(0f, layout.maxX(scale))
        val nextY = toY.coerceIn(0f, layout.maxY(scale))
        if (scrolled && nextY != y) named = -1
        y = nextY
        val page = if (named >= 0) named else layout.current(y, scale)
        if (page != reported) {
            reported = page
            onPage(page, layout.count)
        }
        refresh()
        invalidate()
    }

    private fun zoomTo(to: Float, focusX: Float, focusY: Float) {
        val layout = layout ?: return
        val from = scale
        val next = to.coerceIn(1f, PdfLayout.MAX_SCALE)
        if (next == from) return
        scale = next
        moveTo(layout.zoomedX(x, focusX, from, next), layout.zoomed(y, focusY, from, next))
    }

    // --- Pictures ---

    /** Draws what is missing around the screen, always the most wanted page next (a fast fling leaves no queue behind). */
    private fun refresh() {
        val scope = scope ?: return
        if (drawing?.isActive != true) drawing = scope.launch {
            while (true) {
                val pages = pages ?: break
                val layout = layout ?: break
                val page = wanted(layout) ?: break
                val (w, h) = PdfLayout.bitmapSize(layout.baseWidth.toFloat(), layout.height(page, 1f))
                val size = pages.sizes[page]
                val bitmap = pages.render(page, w, h, w.toFloat() / size.width.coerceAtLeast(1), h.toFloat() / size.height.coerceAtLeast(1))
                if (this@PdfView.pages !== pages || this@PdfView.layout?.baseWidth != layout.baseWidth) continue
                if (bitmap == null) failed += page else pictures[page] = bitmap
                invalidate()
            }
        }
        sharpening?.cancel()
        sharpening = if (scale > SHARP_FROM) scope.launch { delay(REST_MS); sharpen() } else null
        if (scale <= SHARP_FROM) details = emptyList() // the pages' own pictures are sharp at this size
    }

    private fun wanted(layout: PdfLayout): Int? {
        val visible = layout.visible(y, scale)
        pictures.keys.retainAll { it in visible.first - KEEP..visible.last + KEEP }
        fun missing(page: Int) = page in 0 until layout.count && page !in failed && pictures[page] == null
        return visible.firstOrNull(::missing) ?: (visible.last + 1).takeIf(::missing) ?: (visible.first - 1).takeIf(::missing)
    }

    private suspend fun sharpen() {
        val pages = pages ?: return
        val layout = layout ?: return
        val at = scale
        val made = ArrayList<Detail>()
        for (page in layout.visible(y, at)) {
            if (page in failed) continue
            val left = layout.left(x, at)
            val top = layout.top(page, at) - y
            val area = RectF(
                max(0f, -left), max(0f, -top),
                min(layout.contentWidth(at), width - left), min(layout.height(page, at), height - top),
            )
            if (area.width() < 1 || area.height() < 1) continue
            val size = pages.sizes[page]
            val piece = PdfLayout.piece(
                area.width(), area.height(), area.left, area.top,
                layout.contentWidth(at) / size.width.coerceAtLeast(1), layout.height(page, at) / size.height.coerceAtLeast(1),
            )
            val bitmap = pages.render(page, piece.width, piece.height, piece.scaleX, piece.scaleY, piece.left, piece.top) ?: continue
            made += Detail(page, at, area, bitmap)
        }
        details = made
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val layout = layout ?: return
        val left = layout.left(x, scale)
        for (page in layout.visible(y, scale)) {
            val top = layout.top(page, scale) - y
            rect.set(left, top, left + layout.contentWidth(scale), top + layout.height(page, scale))
            canvas.drawRect(rect, paper)
            if (page > 0) {
                line.color = lineColor
                val middle = top - GAP_DP * density * scale / 2
                canvas.drawRect(left, middle, rect.right, middle + density, line)
            }
            pictures[page]?.let { canvas.drawBitmap(it, null, rect, picture) }
            for (detail in details) {
                if (detail.page != page) continue
                // Also right while a pinch goes on: the piece grows and shrinks with its page.
                val k = scale / detail.scale
                rect.set(left + detail.area.left * k, top + detail.area.top * k, left + detail.area.right * k, top + detail.area.bottom * k)
                canvas.drawBitmap(detail.bitmap, null, rect, picture)
            }
        }
    }

    // --- Input ---

    private val scroller = OverScroller(context)

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean {
            scroller.forceFinished(true)
            return true
        }
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            moveTo(x + distanceX, y + distanceY)
            return true
        }
        override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            val layout = layout ?: return false
            if (pinch.isInProgress) return false
            scroller.fling(
                x.toInt(), y.toInt(), -velocityX.toInt(), -velocityY.toInt(), 0, layout.maxX(scale).toInt(), 0, layout.maxY(scale).toInt(),
            )
            postInvalidateOnAnimation()
            return true
        }
        override fun onDoubleTap(e: MotionEvent): Boolean {
            zoomTo(if (scale > SHARP_FROM) 1f else DOUBLE_TAP_SCALE, e.x, e.y)
            return true
        }
        override fun onSingleTapUp(e: MotionEvent): Boolean = performClick()
    })

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            zoomTo(scale * detector.scaleFactor, detector.focusX, detector.focusY)
            return true
        }
    }).apply { isQuickScaleEnabled = false } // double tap zooms

    @SuppressLint("ClickableViewAccessibility") // onSingleTapUp calls performClick
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN && !isFocused) requestFocus()
        pinch.onTouchEvent(event)
        gestures.onTouchEvent(event)
        return true
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            moveTo(scroller.currX.toFloat(), scroller.currY.toFloat())
            postInvalidateOnAnimation()
        }
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.action != MotionEvent.ACTION_SCROLL || !event.isFromSource(InputDevice.SOURCE_CLASS_POINTER)) return super.onGenericMotionEvent(event)
        val v = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
        val h = event.getAxisValue(MotionEvent.AXIS_HSCROLL)
        val config = ViewConfiguration.get(context)
        when {
            event.metaState and KeyEvent.META_CTRL_ON != 0 -> zoomTo(scale * (1f + 0.15f * v), event.x, event.y)
            event.metaState and KeyEvent.META_SHIFT_ON != 0 -> moveTo(x - v * config.scaledHorizontalScrollFactor, y)
            else -> moveTo(x + h * config.scaledHorizontalScrollFactor, y - v * config.scaledVerticalScrollFactor)
        }
        return true
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val layout = layout ?: return super.onKeyDown(keyCode, event)
        val line = 48 * density
        val screen = layout.viewHeight * 0.9f
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_DOWN -> moveTo(x, y + line)
            KeyEvent.KEYCODE_DPAD_UP -> moveTo(x, y - line)
            KeyEvent.KEYCODE_DPAD_RIGHT -> moveTo(x + line, y)
            KeyEvent.KEYCODE_DPAD_LEFT -> moveTo(x - line, y)
            KeyEvent.KEYCODE_PAGE_DOWN -> moveTo(x, y + screen)
            KeyEvent.KEYCODE_PAGE_UP -> moveTo(x, y - screen)
            KeyEvent.KEYCODE_SPACE -> moveTo(x, if (event.isShiftPressed) y - screen else y + screen)
            KeyEvent.KEYCODE_MOVE_HOME -> moveTo(x, 0f)
            KeyEvent.KEYCODE_MOVE_END -> moveTo(x, layout.maxY(scale))
            KeyEvent.KEYCODE_PLUS, KeyEvent.KEYCODE_EQUALS, KeyEvent.KEYCODE_NUMPAD_ADD -> zoomTo(scale * 1.25f, width / 2f, height / 2f)
            KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_NUMPAD_SUBTRACT -> zoomTo(scale / 1.25f, width / 2f, height / 2f)
            else -> return super.onKeyDown(keyCode, event)
        }
        return true
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        val layout = layout ?: return
        info.isScrollable = layout.maxY(scale) > 0
        if (y < layout.maxY(scale)) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        if (y > 0) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
    }

    override fun performAccessibilityAction(action: Int, arguments: android.os.Bundle?): Boolean {
        val screen = (layout?.viewHeight ?: 0) * 0.9f
        when (action) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> moveTo(x, y + screen)
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> moveTo(x, y - screen)
            else -> return super.performAccessibilityAction(action, arguments)
        }
        return true
    }

    private companion object {
        const val GAP_DP = 8
        /** Wider windows (tablets, DeX) show the pages in the middle at this width; zoom makes them wider. */
        const val MAX_PAGE_DP = 840
        const val DOUBLE_TAP_SCALE = 2.5f
        /** Zoomed in enough to draw the visible part again. */
        const val SHARP_FROM = 1.05f
        const val REST_MS = 120L
        /** Pages before and after the screen that keep their picture. */
        const val KEEP = 2
    }
}
