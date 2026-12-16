package com.voluene.monobrowser.browser

import kotlin.math.cbrt
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * The colour a page paints its background with, read from the page itself: the status strip above a hidden top address
 * bar takes it, so the page seems to reach the top of the screen (like Chrome, where the strip follows the page).
 */
object PageColor {
    /** Script result: the CSS background colour of the body, else of the root element, else "" (transparent: the default). */
    const val SCRIPT = "(function(){function c(e){if(!e)return '';var v=getComputedStyle(e).backgroundColor||'';" +
        "return /^rgba?\\(/.test(v)?v:'';}return c(document.body)||c(document.documentElement);})()"

    /**
     * Script for the strip the floating bar leaves under (or over) a page: body, else root element, else
     * `<meta name=theme-color>` (normalised by a canvas to `#rrggbb`), else "". Transparent backgrounds are skipped.
     */
    const val STRIP_SCRIPT = "(function(){function c(e){if(!e)return '';var v=getComputedStyle(e).backgroundColor||'';" +
        "return /^rgba?\\(/.test(v)&&!/^rgba\\(.*,\\s*0\\)$/.test(v)?v:'';}" +
        "function t(){var m=document.querySelectorAll('meta[name=\"theme-color\"]');for(var i=0;i<m.length;i++){" +
        "if(m[i].media&&!matchMedia(m[i].media).matches)continue;var x=document.createElement('canvas').getContext('2d');" +
        "if(!x)break;x.fillStyle='rgba(0,0,0,0)';x.fillStyle=m[i].content;if(x.fillStyle.charAt(0)==='#')return x.fillStyle;}return '';}" +
        "return c(document.body)||c(document.documentElement)||t();})()"

    private val HEX = Regex("""^#([0-9a-f]{6})$""", RegexOption.IGNORE_CASE)

    /**
     * The strip's colour from an `evaluateJavascript` result for [STRIP_SCRIPT], null = unknown (the theme's is used).
     * A page that declares none shows the WebView's own [canvas] (when darkened: its white, redrawn). With [darkening] a light colour is not what is on the
     * screen: the WebView redraws it dark (see [darkened]).
     */
    fun strip(raw: String?, canvas: Int, darkening: Boolean): Int? {
        if (raw?.trim() == "\"\"") return if (darkening) DARKENED_WHITE else canvas
        val colour = parse(raw) ?: return null
        return if (darkening) darkened(colour) else colour
    }

    /**
     * What Chromium's algorithmic darkening draws for a background of this colour: only bright ones (above 205) change,
     * their CIELAB lightness becomes `110 - L`, and white gets #121212. The page's computed style does not tell this,
     * so it is repeated here (checked against the rendered pixels of the WebView).
     */
    internal fun darkened(argb: Int): Int {
        val rgb = IntArray(3) { argb shr (16 - 8 * it) and 0xFF }
        if (299 * rgb[0] + 587 * rgb[1] + 114 * rgb[2] <= 205_000) return argb
        if (rgb.all { it == 255 }) return DARKENED_WHITE
        val (r, g, b) = rgb.map { val c = it / 255.0; if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4) }
        // CIELAB with a D50 white, as Skia converts.
        fun f(t: Double) = if (t > 0.008856) cbrt(t) else 7.787 * t + 16.0 / 116
        val x = f((0.4360747 * r + 0.3850649 * g + 0.1430804 * b) / 0.96422)
        val y = f(0.2225045 * r + 0.7168786 * g + 0.0606169 * b)
        val z = f((0.0139322 * r + 0.0971045 * g + 0.7141733 * b) / 0.82521)
        val lightness = minOf(110 - (116 * y - 16), 100.0)
        val fy = (lightness + 16) / 116
        fun back(t: Double) = if (t * t * t > 0.008856) t * t * t else (t - 16.0 / 116) / 7.787
        val x2 = back(fy + (x - y)) * 0.96422
        val y2 = back(fy)
        val z2 = back(fy - (y - z)) * 0.82521
        fun channel(c: Double): Int {
            val l = c.coerceIn(0.0, 1.0)
            return ((if (l <= 0.0031308) 12.92 * l else 1.055 * l.pow(1 / 2.4) - 0.055) * 255).roundToInt()
        }
        val red = channel(3.1338561 * x2 - 1.6168667 * y2 - 0.4906146 * z2)
        val green = channel(-0.9787684 * x2 + 1.9161415 * y2 + 0.0334540 * z2)
        val blue = channel(0.0719453 * x2 - 0.2289914 * y2 + 1.4052427 * z2)
        return (0xFF shl 24) or (red shl 16) or (green shl 8) or blue
    }

    private val DARKENED_WHITE = 0xFF121212.toInt()

    private val RGB = Regex("""^rgba?\(\s*(\d{1,3})\s*,\s*(\d{1,3})\s*,\s*(\d{1,3})\s*(?:,\s*([0-9.]+)\s*)?\)$""", RegexOption.IGNORE_CASE)

    /**
     * ARGB of an `evaluateJavascript` result for [SCRIPT] (a JSON string such as `"rgb(17, 17, 17)"`), or null when the
     * page has no opaque background of its own (empty, `null`, transparent, a partly transparent colour).
     */
    fun parse(raw: String?): Int? {
        val text = raw?.trim()?.removeSurrounding("\"") ?: return null
        HEX.matchEntire(text)?.let { return (0xFF shl 24) or it.groupValues[1].toInt(16) }
        val m = RGB.matchEntire(text) ?: return null
        val (r, g, b) = (1..3).map { m.groupValues[it].toInt() }
        if (r > 255 || g > 255 || b > 255) return null
        val alpha = m.groupValues[4].takeIf { it.isNotEmpty() }?.toDoubleOrNull() ?: 1.0
        if (alpha < 1.0) return null
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}
