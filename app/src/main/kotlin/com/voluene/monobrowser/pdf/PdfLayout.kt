package com.voluene.monobrowser.pdf

import kotlin.math.roundToInt

/** Size of a page in points. */
data class PageSize(val width: Int, val height: Int)

/** A sharp piece of a page as it is asked for: a bitmap, the page's pixels per point and where the piece starts. */
data class Piece(val width: Int, val height: Int, val scaleX: Float, val scaleY: Float, val left: Float, val top: Float)

/**
 * Where the pages are: one below the other, each as wide as [baseWidth] at scale 1, in a view of [viewWidth] x
 * [viewHeight] pixels. Offsets are pixels of the scaled content. Pure, unit-tested.
 */
class PdfLayout(private val pages: List<PageSize>, val viewWidth: Int, val viewHeight: Int, maxBaseWidth: Int, private val gap: Int) {
    val baseWidth: Int = minOf(viewWidth, maxBaseWidth).coerceAtLeast(1)
    private val tops = FloatArray(pages.size + 1)

    init {
        var y = gap.toFloat()
        pages.forEachIndexed { i, page ->
            tops[i] = y
            y += heightOf(page) + gap
        }
        tops[pages.size] = y
    }

    // A page that claims to be absurdly long or flat must not break the layout.
    private fun heightOf(page: PageSize): Float =
        (baseWidth.toFloat() * page.height.coerceAtLeast(1) / page.width.coerceAtLeast(1)).coerceIn(baseWidth / 50f, baseWidth * 50f)

    val count: Int get() = pages.size
    fun top(page: Int, scale: Float): Float = tops[page] * scale
    fun height(page: Int, scale: Float): Float = heightOf(pages[page]) * scale
    fun contentWidth(scale: Float): Float = baseWidth * scale
    fun contentHeight(scale: Float): Float = tops[pages.size] * scale

    fun maxX(scale: Float): Float = (contentWidth(scale) - viewWidth).coerceAtLeast(0f)
    fun maxY(scale: Float): Float = (contentHeight(scale) - viewHeight).coerceAtLeast(0f)

    /** Left edge of the pages on screen: centred while they are narrower than the view. */
    fun left(x: Float, scale: Float): Float = if (contentWidth(scale) < viewWidth) (viewWidth - contentWidth(scale)) / 2 else -x

    /** Pages at least partly on screen. */
    fun visible(y: Float, scale: Float): IntRange {
        if (pages.isEmpty()) return IntRange.EMPTY
        val first = pageAt(y / scale)
        var last = first
        while (last + 1 < pages.size && top(last + 1, scale) < y + viewHeight) last++
        return first..last
    }

    /** The page the reader is on: the one in the middle of the screen, the last one at the very end. */
    fun current(y: Float, scale: Float): Int = when {
        pages.isEmpty() -> 0
        maxY(scale) > 0 && y >= maxY(scale) - 1 -> pages.size - 1
        else -> pageAt((y + viewHeight / 2f) / scale)
    }

    private fun pageAt(at: Float): Int {
        var low = 0
        var high = pages.size - 1
        while (low < high) {
            val mid = (low + high + 1) / 2
            if (tops[mid] <= at) low = mid else high = mid - 1
        }
        return low
    }

    /** The offset that keeps the content under [focus] (view pixels) in place when the scale changes. */
    fun zoomed(offset: Float, focus: Float, from: Float, to: Float): Float = (offset + focus) * to / from - focus

    /** The same for x, where narrow pages are centred. */
    fun zoomedX(x: Float, focus: Float, from: Float, to: Float): Float = (focus - left(x, from)) * to / from - focus

    /** Offset in a layout for another view size that shows the same place at the top ([share] from [shareOf]). */
    fun offsetOf(share: Float, scale: Float): Float = (share * contentHeight(scale)).coerceIn(0f, maxY(scale))
    fun shareOf(y: Float, scale: Float): Float = if (contentHeight(scale) > 0) y / contentHeight(scale) else 0f

    companion object {
        const val MAX_SCALE = 6f
        private const val MAX_PIXELS = 6_000_000L

        /** Bitmap size for a page [width] x [height] pixels large on screen, bounded in memory. */
        fun bitmapSize(width: Float, height: Float): Pair<Int, Int> {
            val w = width.coerceAtLeast(1f)
            val h = height.coerceAtLeast(1f)
            val shrink = kotlin.math.sqrt(MAX_PIXELS / (w.toDouble() * h)).coerceAtMost(1.0)
            return (w * shrink).toInt().coerceIn(1, 8192) to (h * shrink).toInt().coerceIn(1, 8192)
        }

        /**
         * The piece of [width] x [height] pixels at ([left], [top]) of a page drawn at [scaleX] x [scaleY]; a larger one
         * than [bitmapSize] allows is drawn smaller (and stretched on screen).
         */
        fun piece(width: Float, height: Float, left: Float, top: Float, scaleX: Float, scaleY: Float): Piece {
            val w = width.roundToInt().coerceAtLeast(1)
            val h = height.roundToInt().coerceAtLeast(1)
            if (w.toLong() * h <= MAX_PIXELS && w <= 8192 && h <= 8192) return Piece(w, h, scaleX, scaleY, left, top)
            val (smallW, smallH) = bitmapSize(width, height)
            val kx = smallW / width
            val ky = smallH / height
            return Piece(smallW, smallH, scaleX * kx, scaleY * ky, left * kx, top * ky)
        }

        fun isPdf(name: String?, mimeType: String?): Boolean =
            mimeType?.substringBefore(';')?.trim().equals("application/pdf", ignoreCase = true) || name?.trim()?.endsWith(".pdf", ignoreCase = true) == true
    }
}
