package com.voluene.monobrowser.ui.onboarding

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.voluene.monobrowser.ui.common.NavigationMode
import com.voluene.monobrowser.ui.theme.accent

/** How the miniature is drawn. [material] / [rounded] are the style (MONO: square, outlined; MATERIAL: soft, filled). */
data class MiniSpec(
    val material: Boolean,
    val rounded: Boolean,
    val barAtTop: Boolean,
    val floating: Boolean,
    val nav: NavigationMode,
    /** The bar has the tab counter (not where a swipe opens the tabs). */
    val counter: Boolean = true,
)

private class MiniColors(val bg: Color, val fg: Color, val accent: Color)

/** Page contents of the miniature: a start page, an article, a fresh new tab. */
private enum class Page { START, ARTICLE, FRESH }

/**
 * A tiny drawing of the browser (page, address bar, system navigation) in the look [spec] describes, independent of the
 * style the app currently uses, so two of them can be compared side by side. With a [frame] it plays one step of the
 * gesture demo (sidebar sliding in, new tab rising, ...) with a finger dot on the bar.
 */
@Composable
fun BrowserMiniature(spec: MiniSpec, modifier: Modifier = Modifier, frame: (() -> DemoFrame?)? = null) {
    val scheme = MaterialTheme.colorScheme
    val colors = MiniColors(scheme.background, scheme.onBackground, accent.fill)
    val outer = if (spec.material || spec.rounded) RoundedCornerShape(14.dp) else RectangleShape
    Canvas(
        modifier.aspectRatio(MiniLayout.ASPECT).clip(outer)
            .border(1.dp, colors.fg.copy(alpha = 0.35f), outer)
            .clearAndSetSemantics {},
    ) {
        drawMini(spec, colors, frame?.invoke())
    }
}

private fun DrawScope.drawMini(spec: MiniSpec, c: MiniColors, f: DemoFrame?) {
    val w = size.width
    val h = size.height
    if (f == null) {
        drawPage(spec, c, Page.START)
        return
    }
    val e = f.effectProgress
    val dir = if (spec.barAtTop) -1f else 1f
    when (f.effect) {
        DemoEffect.SIDEBAR -> {
            drawPage(spec, c, Page.START)
            drawRect(Color.Black.copy(alpha = 0.35f * e))
            val sw = w * 0.8f
            translate(left = -sw * (1f - e)) { drawSidebar(spec, c, sw) }
        }
        DemoEffect.NEW_TAB -> {
            drawPage(spec, c, Page.ARTICLE)
            drawRect(Color.Black.copy(alpha = 0.18f * e))
            // The fresh start page rises from the edge the bar is at, together with its own bar.
            translate(top = h * dir * (1f - e)) { drawPage(spec, c, Page.FRESH) }
        }
        DemoEffect.PREVIOUS_TAB -> {
            drawPage(spec, c, Page.START)
            drawFade(e) { drawPage(spec, c, Page.ARTICLE) }
        }
        DemoEffect.NEIGHBOUR -> {
            val sign = if (f.direction == TipDirection.RIGHT) 1f else -1f
            // Swiping right brings the previous tab in from the left, swiping left the next one from the right.
            translate(left = sign * w * e) { drawPage(spec, c, Page.START) }
            translate(left = sign * w * (e - 1f)) { drawPage(spec, c, Page.ARTICLE) }
        }
        DemoEffect.TAB_GRID -> {
            drawPage(spec, c, Page.START)
            drawGrid(spec, c, e)
        }
    }
    if (f.fingerAlpha > 0.01f) {
        val centre = Offset(f.fingerX * w, f.fingerY * h)
        val r = w * 0.055f
        drawCircle(c.fg.copy(alpha = 0.22f * f.fingerAlpha), r * 1.7f, centre)
        drawCircle(c.fg.copy(alpha = 0.8f * f.fingerAlpha), r, centre)
        drawCircle(c.bg.copy(alpha = 0.9f * f.fingerAlpha), r * 0.35f, centre)
    }
}

private fun DrawScope.drawFade(alpha: Float, block: DrawScope.() -> Unit) {
    // A cheap crossfade: the incoming page is painted in a layer of the given alpha.
    val paintAlpha = alpha.coerceIn(0f, 1f)
    drawContext.canvas.saveLayer(androidx.compose.ui.geometry.Rect(Offset.Zero, size), androidx.compose.ui.graphics.Paint().apply { this.alpha = paintAlpha })
    block()
    drawContext.canvas.restore()
}

private fun DrawScope.radius(spec: MiniSpec, fraction: Float): CornerRadius {
    if (!spec.material && !spec.rounded) return CornerRadius.Zero
    val r = size.width * fraction
    return CornerRadius(r, r)
}

/** A filled rectangle (MATERIAL) or an outlined one (MONO) in the colour of the text: tiles, cards. */
private fun DrawScope.drawBox(spec: MiniSpec, c: MiniColors, topLeft: Offset, boxSize: Size, corner: Float = 0.03f, strong: Boolean = false) {
    val cr = radius(spec, corner)
    if (spec.material) {
        drawRoundRect(c.fg.copy(alpha = if (strong) 0.16f else 0.1f), topLeft, boxSize, cr)
    } else {
        drawRoundRect(c.fg.copy(alpha = if (strong) 0.9f else 0.6f), topLeft, boxSize, cr, style = Stroke(1.dp.toPx()))
    }
}

private fun DrawScope.drawLine(c: MiniColors, x: Float, y: Float, width: Float, alpha: Float = 0.35f) {
    val hgt = size.height * 0.008f
    drawRoundRect(c.fg.copy(alpha = alpha), Offset(x, y), Size(width, hgt), CornerRadius(hgt / 2, hgt / 2))
}

private fun DrawScope.drawPage(spec: MiniSpec, c: MiniColors, page: Page) {
    val w = size.width
    val h = size.height
    drawRect(c.bg)
    val top = MiniLayout.pageTop(spec.barAtTop, spec.floating) * h
    val margin = w * 0.07f
    // Status strip: the clock and a few icons.
    drawLine(c, margin, h * MiniLayout.STATUS * 0.4f, w * 0.1f, 0.4f)
    drawLine(c, w - margin - w * 0.14f, h * MiniLayout.STATUS * 0.4f, w * 0.14f, 0.4f)
    val barBelow = spec.barAtTop && spec.floating
    val y0 = top + (if (barBelow) h * (MiniLayout.LIFT + MiniLayout.BAR_HEIGHT) else 0f) + h * 0.03f
    when (page) {
        Page.START -> {
            val tile = (w - margin * 2 - w * 0.04f * 3) / 4f
            for (row in 0..1) for (col in 0..3) {
                val at = Offset(margin + col * (tile + w * 0.04f), y0 + row * (tile + w * 0.05f))
                drawBox(spec, c, at, Size(tile, tile), 0.05f)
                if (row == 0 && col == 0 && c.accent != c.fg) drawRoundRect(c.accent, at, Size(tile, tile), radius(spec, 0.05f))
            }
            val cardTop = y0 + 2 * (tile + w * 0.05f) + h * 0.02f
            drawBox(spec, c, Offset(margin, cardTop), Size(w - margin * 2, h * 0.2f), 0.04f)
            drawLine(c, margin * 1.7f, cardTop + h * 0.03f, w * 0.5f, 0.5f)
            drawLine(c, margin * 1.7f, cardTop + h * 0.06f, w * 0.7f)
            drawLine(c, margin * 1.7f, cardTop + h * 0.09f, w * 0.6f)
        }
        Page.ARTICLE -> {
            drawBox(spec, c, Offset(margin, y0), Size(w - margin * 2, h * 0.18f), 0.04f, strong = true)
            drawLine(c, margin, y0 + h * 0.21f, w * 0.7f, 0.55f)
            for (i in 0..5) drawLine(c, margin, y0 + h * (0.25f + i * 0.03f), if (i % 3 == 2) w * 0.5f else w - margin * 2)
        }
        Page.FRESH -> {
            val cy = h * 0.34f
            if (spec.material) drawCircle(c.fg.copy(alpha = 0.14f), w * 0.12f, Offset(w / 2, cy))
            else drawCircle(c.fg.copy(alpha = 0.6f), w * 0.12f, Offset(w / 2, cy), style = Stroke(1.dp.toPx()))
            drawBox(spec, c, Offset(margin * 1.6f, cy + w * 0.2f), Size(w - margin * 3.2f, h * 0.045f), 0.05f)
            val tile = w * 0.14f
            for (col in 0..3) drawBox(spec, c, Offset(margin * 1.6f + col * (tile + w * 0.035f), cy + w * 0.2f + h * 0.09f), Size(tile, tile), 0.04f)
        }
    }
    drawBar(spec, c)
    drawNav(spec, c)
}

private fun DrawScope.drawBar(spec: MiniSpec, c: MiniColors) {
    val w = size.width
    val h = size.height
    val barH = h * MiniLayout.BAR_HEIGHT
    val top = MiniLayout.barTop(spec.barAtTop, spec.floating) * h
    val side = w * 0.045f
    val btn = barH
    val gap = w * 0.02f
    if (spec.floating) {
        // A pill with a counter and a menu button beside it.
        val aside = if (spec.counter) 2 else 1
        val pillW = w - side * 2 - aside * (btn + gap)
        val pillR = if (spec.material || spec.rounded) CornerRadius(barH / 2, barH / 2) else CornerRadius.Zero
        drawBarShape(spec, c, Offset(side, top), Size(pillW, barH), pillR)
        drawBarContent(c, side, top, pillW, barH, withButtons = false)
        for (i in 0 until aside) {
            val x = side + pillW + gap + i * (btn + gap)
            drawBarShape(spec, c, Offset(x, top), Size(btn, barH), pillR)
            drawLine(c, x + btn * 0.3f, top + barH / 2 - h * 0.004f, btn * 0.4f, 0.5f)
        }
    } else {
        drawBarShape(spec, c, Offset(0f, top), Size(w, barH), CornerRadius.Zero, docked = true)
        drawBarContent(c, side, top, w - side * 2, barH, withButtons = true, counter = spec.counter)
    }
}

private fun DrawScope.drawBarShape(spec: MiniSpec, c: MiniColors, topLeft: Offset, shape: Size, r: CornerRadius, docked: Boolean = false) {
    if (spec.material) {
        if (!docked) {
            // Soft shadow: two faint copies below.
            drawRoundRect(Color.Black.copy(alpha = 0.10f), topLeft + Offset(0f, shape.height * 0.18f), shape, r)
            drawRoundRect(Color.Black.copy(alpha = 0.07f), topLeft + Offset(0f, shape.height * 0.32f), shape, r)
        }
        drawRoundRect(lerp(c.bg, c.fg, if (docked) 0.1f else 0.14f), topLeft, shape, r)
    } else {
        drawRoundRect(c.bg, topLeft, shape, r)
        if (docked) {
            val y = if (topLeft.y < size.height / 2) topLeft.y + shape.height else topLeft.y
            drawRect(c.fg.copy(alpha = 0.8f), Offset(0f, y - 0.5.dp.toPx()), Size(shape.width, 1.dp.toPx()))
        } else {
            drawRoundRect(c.fg.copy(alpha = 0.9f), topLeft, shape, r, style = Stroke(1.dp.toPx()))
        }
    }
}

private fun DrawScope.drawBarContent(c: MiniColors, x: Float, top: Float, width: Float, barH: Float, withButtons: Boolean, counter: Boolean = true) {
    val cy = top + barH / 2
    val dot = barH * 0.16f
    drawCircle(c.accent.copy(alpha = if (c.accent == c.fg) 0.5f else 1f), dot, Offset(x + barH * 0.45f, cy))
    drawLine(c, x + barH * 0.85f, cy - size.height * 0.004f, width * (if (withButtons) 0.45f else 0.55f), 0.45f)
    if (withButtons) {
        val bx = x + width - barH * 1.7f
        if (counter) drawRoundRect(c.fg.copy(alpha = 0.5f), Offset(bx, cy - barH * 0.2f), Size(barH * 0.4f, barH * 0.4f), CornerRadius(barH * 0.08f), style = Stroke(1.dp.toPx()))
        drawCircle(c.fg.copy(alpha = 0.5f), dot * 0.8f, Offset(bx + barH * 1.1f, cy - barH * 0.2f))
        drawCircle(c.fg.copy(alpha = 0.5f), dot * 0.8f, Offset(bx + barH * 1.1f, cy))
        drawCircle(c.fg.copy(alpha = 0.5f), dot * 0.8f, Offset(bx + barH * 1.1f, cy + barH * 0.2f))
    }
}

/** The system navigation: the thin gesture line, or the three navigation buttons. */
private fun DrawScope.drawNav(spec: MiniSpec, c: MiniColors) {
    val w = size.width
    val h = size.height
    val cy = h * (1f - MiniLayout.NAV / 2)
    if (spec.nav == NavigationMode.GESTURES) {
        val lh = h * 0.008f
        drawRoundRect(c.fg.copy(alpha = 0.7f), Offset(w * 0.35f, cy - lh / 2), Size(w * 0.3f, lh), CornerRadius(lh / 2))
    } else {
        val r = h * 0.009f
        for (i in -1..1) drawCircle(c.fg.copy(alpha = 0.55f), r, Offset(w / 2 + i * w * 0.2f, cy), style = Stroke(1.dp.toPx()))
    }
}

private fun DrawScope.drawSidebar(spec: MiniSpec, c: MiniColors, sidebarWidth: Float) {
    val h = size.height
    val r = if (spec.material || spec.rounded) CornerRadius(size.width * 0.05f) else CornerRadius.Zero
    clipRect(0f, 0f, sidebarWidth, h) {
        drawRoundRect(c.bg, Offset(-r.x * 2, 0f), Size(sidebarWidth + r.x * 2, h), r)
        if (!spec.material) drawRect(c.fg.copy(alpha = 0.9f), Offset(sidebarWidth - 1.dp.toPx(), 0f), Size(1.dp.toPx(), h))
        val pad = sidebarWidth * 0.08f
        for (i in 0..4) {
            val y = h * (0.1f + i * 0.1f)
            val rowSize = Size(sidebarWidth - pad * 2, h * 0.075f)
            if (i == 0 || spec.material) drawBox(spec, c, Offset(pad, y), rowSize, 0.025f, strong = i == 0)
            else drawRoundRect(c.fg.copy(alpha = 0.3f), Offset(pad, y), rowSize, CornerRadius.Zero, style = Stroke(1.dp.toPx()))
            drawCircle(c.fg.copy(alpha = 0.5f), h * 0.014f, Offset(pad * 1.9f, y + rowSize.height / 2))
            drawLine(c, pad * 2.8f, y + rowSize.height / 2 - h * 0.004f, sidebarWidth * (0.35f + (i % 3) * 0.08f), 0.5f)
        }
    }
}

private fun DrawScope.drawGrid(spec: MiniSpec, c: MiniColors, progress: Float) {
    val w = size.width
    val h = size.height
    drawRect(c.bg.copy(alpha = 0.9f * progress))
    val scale = 0.7f + 0.3f * progress
    val cw = w * 0.38f * scale
    val ch = h * 0.24f * scale
    for (row in 0..1) for (col in 0..1) {
        val cx = w * (0.28f + col * 0.44f)
        val cy = h * (0.3f + row * 0.3f)
        val tl = Offset(cx - cw / 2, cy - ch / 2)
        drawRoundRect(c.bg.copy(alpha = progress), tl, Size(cw, ch), radius(spec, 0.04f))
        drawBox(spec, c, tl, Size(cw, ch), 0.04f, strong = row == 0 && col == 0)
        drawLine(c, tl.x + cw * 0.12f, tl.y + ch * 0.2f, cw * 0.5f, 0.5f * progress)
        drawLine(c, tl.x + cw * 0.12f, tl.y + ch * 0.4f, cw * 0.7f, 0.3f * progress)
    }
}
