package com.voluene.monobrowser.ui.onboarding

/** Geometry of the browser miniature in the onboarding previews; vertical values are fractions of its height. Pure. */
object MiniLayout {
    /** Width / height of the miniature. */
    const val ASPECT = 0.56f

    /** Status bar strip on top. */
    const val STATUS = 0.04f

    /** System navigation area at the bottom (gesture line or buttons). */
    const val NAV = 0.045f

    const val BAR_HEIGHT = 0.085f

    /** How far a floating bar is lifted off the edge it sits on. */
    const val LIFT = 0.03f

    /** The bar's edge nearest the top of the miniature. */
    fun barTop(barAtTop: Boolean, floating: Boolean): Float =
        if (barAtTop) STATUS + (if (floating) LIFT else 0f)
        else 1f - NAV - (if (floating) LIFT else 0f) - BAR_HEIGHT

    fun barCenterY(barAtTop: Boolean, floating: Boolean): Float = barTop(barAtTop, floating) + BAR_HEIGHT / 2

    /** The page's top edge: under a docked top bar, else under the status strip (a floating bar overlaps the page). */
    fun pageTop(barAtTop: Boolean, floating: Boolean): Float =
        if (barAtTop && !floating) barTop(true, false) + BAR_HEIGHT else STATUS

    /** The page's bottom edge: above a docked bottom bar, else down to the navigation area. */
    fun pageBottom(barAtTop: Boolean, floating: Boolean): Float =
        if (!barAtTop && !floating) barTop(false, false) else 1f - NAV
}
