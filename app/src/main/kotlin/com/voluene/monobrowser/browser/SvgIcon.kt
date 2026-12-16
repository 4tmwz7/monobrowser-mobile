package com.voluene.monobrowser.browser

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import com.caverock.androidsvg.SVG
import kotlin.math.roundToInt

/**
 * What an SVG from the web must pass before it is parsed (pure, unit-tested). Refused: compressed or non-UTF-8 input,
 * entity definitions, embedded images (a small `data:` image can decode to a huge one), and clip paths or masks in
 * numbers or places (style sheets) that could make drawing take for ever. Scripts and `foreignObject` need no check:
 * the renderer does not know them. External files and fonts are never loaded (no file resolver is registered).
 */
object SvgSafety {
    private const val MAX_CLIP_OR_MASK_USES = 32
    private val ROOT = Regex("""<(?:[\w.-]+:)?svg[\s/>]""")
    private val ENCODING = Regex("""^<\?xml[^>]*\sencoding\s*=\s*["']([^"']*)["']""")
    private val ENCODINGS = setOf("utf-8", "us-ascii", "iso-8859-1")
    private val IMAGE = Regex("""<(?:[\w.-]+:)?(?:image|feImage)[\s/>]""")
    private val STYLE = Regex("""<(?:[\w.-]+:)?style[\s>](.*?)</(?:[\w.-]+:)?style\s*>""", RegexOption.DOT_MATCHES_ALL)
    private val CLIP_OR_MASK = Regex("""clip-path|mask\s*[=:]""")

    /** The document as text, or null when it is not an SVG or one that is not safe to draw. */
    fun safeText(bytes: ByteArray): String? {
        // A zero byte: compressed or UTF-16/32, both of which would slip past the checks below.
        if (bytes.any { it == 0.toByte() } || (bytes.size > 1 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte())) return null
        val text = bytes.toString(Charsets.UTF_8).removePrefix("﻿").trimStart()
        if (!text.startsWith("<") || !ROOT.containsMatchIn(text)) return null
        val encoding = ENCODING.find(text)?.groupValues?.get(1)?.lowercase()
        if (encoding != null && encoding !in ENCODINGS) return null
        if (text.contains("<!ENTITY", ignoreCase = true) || IMAGE.containsMatchIn(text)) return null
        if (CLIP_OR_MASK.findAll(text).take(MAX_CLIP_OR_MASK_USES + 1).count() > MAX_CLIP_OR_MASK_USES) return null
        if (STYLE.findAll(text).any { CLIP_OR_MASK.containsMatchIn(it.groupValues[1]) }) return null
        return text
    }
}

/** Draws an SVG site icon into a bitmap of the stored size. Blocking; call on a background dispatcher. */
internal object SvgIcon {
    /** Every drawn element saves the canvas once: a bound on documents that multiply themselves (`use`, patterns, masks). */
    private const val MAX_ELEMENTS = 20_000

    private class BoundedCanvas(bitmap: Bitmap) : Canvas(bitmap) {
        private var saves = 0

        override fun save(): Int {
            check(++saves <= MAX_ELEMENTS) { "SVG too complex" }
            return super.save()
        }
    }

    /**
     * Null when the file is refused ([SvgSafety]), has no size to scale by or draws nothing; throws on a parse or draw
     * error. [monochrome] (a `mask-icon`, black by default) is put on a white square so dark themes show it too.
     */
    fun render(bytes: ByteArray, monochrome: Boolean): Bitmap? {
        val text = SvgSafety.safeText(bytes) ?: return null
        SVG.setInternalEntitiesEnabled(false)
        val svg = SVG.getFromString(text)
        if (svg.documentViewBox == null) {
            val width = svg.documentWidth
            val height = svg.documentHeight
            if (!(width > 0 && height > 0)) return null
            svg.setDocumentViewBox(0f, 0f, width, height)
        }
        val box = svg.documentViewBox ?: return null
        val longest = maxOf(box.width(), box.height())
        if (!(box.width() > 0 && box.height() > 0 && longest.isFinite())) return null
        val max = FaviconPolicy.MAX_SIZE
        val width = (max * box.width() / longest).roundToInt().coerceAtLeast(1)
        val height = (max * box.height() / longest).roundToInt().coerceAtLeast(1)
        svg.setDocumentWidth(width.toFloat())
        svg.setDocumentHeight(height.toFloat())
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        svg.renderToCanvas(BoundedCanvas(bitmap), RectF(0f, 0f, width.toFloat(), height.toFloat()))
        val pixels = IntArray(width * height).also { bitmap.getPixels(it, 0, width, 0, 0, width, height) }
        // Nothing visible (features the renderer lacks): better keep what there is.
        if (pixels.all { Color.alpha(it) == 0 }) {
            bitmap.recycle()
            return null
        }
        if (!monochrome) return bitmap
        val backed = Bitmap.createBitmap(max, max, Bitmap.Config.ARGB_8888)
        Canvas(backed).apply {
            drawColor(Color.WHITE)
            val inset = max / 8f
            val scale = (max - 2 * inset) / max
            drawBitmap(bitmap, null, RectF((max - width * scale) / 2, (max - height * scale) / 2, (max + width * scale) / 2, (max + height * scale) / 2), null)
        }
        bitmap.recycle()
        return backed
    }
}
