package com.voluene.monobrowser.browser

/**
 * Pinch zoom of the page a tab shows (pure, unit-tested; TabManager feeds it the WebView's scale changes). [base] is the
 * page's own scale (followed until the user zooms or a remembered zoom is applied), [current] the latest one. The
 * remembered factor is applied once per page when it has loaded ([applied]).
 */
class PageZoom(val url: String) {
    var base = 0f
        private set
    var current = 0f
        private set
    var frozen = false
        private set
    var applied = false

    /**
     * A scale change from [oldScale] to [scale]. Returns true when it is a user's pinch that can be remembered (the base
     * is known). A page whose own scale never changed reports nothing before the first pinch: then the scale the pinch
     * started from ([oldScale]) is the page's own.
     */
    fun onScaleChanged(oldScale: Float, scale: Float, userZoom: Boolean): Boolean {
        if (base <= 0f && oldScale > 0f) base = oldScale
        current = scale
        if (!userZoom) {
            if (!frozen && scale > 0f) base = scale
            return false
        }
        frozen = true
        return base > 0f
    }

    /** The page's scale read directly (when it has loaded), used only while no change has told it yet. */
    fun initBase(scale: Float) {
        if (base <= 0f && scale > 0f) base = scale
        if (current <= 0f && scale > 0f) current = scale
    }

    /** A remembered zoom is being applied: later changes are no longer the page's own scale. */
    fun freeze() {
        frozen = true
    }

    /** The zoom to remember (current scale relative to the page's own), null while unknown. */
    fun factor(): Float? = if (base > 0f && current > 0f) current / base else null
}
