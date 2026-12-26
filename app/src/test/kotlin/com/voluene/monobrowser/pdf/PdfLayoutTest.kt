package com.voluene.monobrowser.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfLayoutTest {
    // Pages as wide as the view (1000) and 2000, 500, 2000 pixels high, 10 apart.
    private val layout = PdfLayout(listOf(PageSize(500, 1000), PageSize(600, 300), PageSize(100, 200)), 1000, 1500, 5000, 10)

    @Test fun pagesLieOneBelowTheOther() {
        assertEquals(10f, layout.top(0, 1f), 0.01f)
        assertEquals(2020f, layout.top(1, 1f), 0.01f)
        assertEquals(2530f, layout.top(2, 1f), 0.01f)
        assertEquals(4540f, layout.contentHeight(1f), 0.01f)
        assertEquals(3040f, layout.maxY(1f), 0.01f)
        assertEquals(0f, layout.maxX(1f), 0.01f)
        assertEquals(1000f, layout.maxX(2f), 0.01f)
    }

    @Test fun visibleAndCurrentPage() {
        assertEquals(0..0, layout.visible(0f, 1f))
        assertEquals(0..2, layout.visible(1100f, 1f))
        assertEquals(1..2, layout.visible(2100f, 1f))
        assertEquals(0, layout.current(0f, 1f))
        assertEquals(1, layout.current(1500f, 1f))
        assertEquals(2, layout.current(layout.maxY(1f), 1f))
        assertEquals(IntRange.EMPTY, PdfLayout(emptyList(), 100, 100, 100, 1).visible(0f, 1f))
    }

    @Test fun theLastPageCountsAsReadAtTheEnd() {
        val short = PdfLayout(listOf(PageSize(100, 200), PageSize(100, 10)), 1000, 1500, 5000, 0)
        assertEquals(1, short.current(short.maxY(1f), 1f))
    }

    @Test fun zoomKeepsThePointUnderTheFingers() {
        val y = layout.zoomed(1000f, 300f, 1f, 2f)
        assertEquals((1000f + 300f) * 2, y + 300f, 0.01f)
        // Pages narrower than the view are centred: the point keeps its place on the page.
        val wide = PdfLayout(listOf(PageSize(1, 1)), 2000, 1000, 800, 0)
        assertEquals(600f, wide.left(0f, 1f), 0.01f)
        val x = wide.zoomedX(0f, 1000f, 1f, 4f) // the middle of the page
        assertEquals(1600f, x + 1000f, 0.01f)
    }

    @Test fun anotherViewSizeShowsTheSamePlace() {
        val turned = PdfLayout(listOf(PageSize(500, 1000), PageSize(600, 300), PageSize(100, 200)), 2000, 700, 5000, 10)
        val y = turned.offsetOf(layout.shareOf(2020f, 1f), 1f)
        assertEquals(1, turned.visible(y + 10, 1f).first)
    }

    @Test fun oddPagesAndBigOnesStayBounded() {
        val odd = PdfLayout(listOf(PageSize(1, 1_000_000), PageSize(1_000_000, 0), PageSize(0, 0)), 1000, 1500, 5000, 10)
        assertEquals(50_000f, odd.height(0, 1f), 0.01f)
        assertEquals(20f, odd.height(1, 1f), 0.01f)
        val (w, h) = PdfLayout.bitmapSize(4000f, 6000f)
        assertTrue(w.toLong() * h <= 6_000_000L)
        assertEquals(4000f / 6000f, w.toFloat() / h, 0.01f)
        assertEquals(1000 to 1400, PdfLayout.bitmapSize(1000f, 1400f))
    }

    @Test fun sharpPiecesStayWithinThePixelLimit() {
        assertEquals(Piece(1000, 2000, 3f, 3f, 10f, 20f), PdfLayout.piece(1000f, 2000f, 10f, 20f, 3f, 3f))
        // A 4K screen is more than one bitmap may have: drawn smaller, the same part of the page.
        val piece = PdfLayout.piece(3840f, 2160f, 100f, 200f, 3f, 3f)
        assertTrue(piece.width.toLong() * piece.height <= 6_000_000L)
        val k = piece.width / 3840f
        assertEquals(3f * k, piece.scaleX, 0.01f)
        assertEquals(100f * k, piece.left, 0.1f)
        assertEquals(piece.height / 2160f * 200f, piece.top, 0.1f)
    }

    @Test fun knowsAPdf() {
        assertTrue(PdfLayout.isPdf("a.bin", "application/pdf; charset=binary"))
        assertTrue(PdfLayout.isPdf("Umowa.PDF", "application/octet-stream"))
        assertFalse(PdfLayout.isPdf("pdf.zip", "application/zip"))
        assertFalse(PdfLayout.isPdf(null, null))
    }
}
