package com.voluene.monobrowser.browser

/**
 * The colour a page paints its background with, read from the page itself: the status strip above a hidden top address
 * bar takes it, so the page seems to reach the top of the screen (like Chrome, where the strip follows the page).
 */
object PageColor {
    /** Script result: the CSS background colour of the body, else of the root element, else "" (transparent: the default). */
    const val SCRIPT = "(function(){function c(e){if(!e)return '';var v=getComputedStyle(e).backgroundColor||'';" +
        "return /^rgba?\\(/.test(v)?v:'';}return c(document.body)||c(document.documentElement);})()"

    private val RGB = Regex("""^rgba?\(\s*(\d{1,3})\s*,\s*(\d{1,3})\s*,\s*(\d{1,3})\s*(?:,\s*([0-9.]+)\s*)?\)$""", RegexOption.IGNORE_CASE)

    /**
     * ARGB of an `evaluateJavascript` result for [SCRIPT] (a JSON string such as `"rgb(17, 17, 17)"`), or null when the
     * page has no opaque background of its own (empty, `null`, transparent, a partly transparent colour).
     */
    fun parse(raw: String?): Int? {
        val text = raw?.trim()?.removeSurrounding("\"") ?: return null
        val m = RGB.matchEntire(text) ?: return null
        val (r, g, b) = (1..3).map { m.groupValues[it].toInt() }
        if (r > 255 || g > 255 || b > 255) return null
        val alpha = m.groupValues[4].takeIf { it.isNotEmpty() }?.toDoubleOrNull() ?: 1.0
        if (alpha < 1.0) return null
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}
