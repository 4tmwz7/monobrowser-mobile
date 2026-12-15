package com.voluene.monobrowser.ui.browser

import com.voluene.monobrowser.settings.BarGesture
import com.voluene.monobrowser.settings.BarItem
import com.voluene.monobrowser.settings.BarStyle
import com.voluene.monobrowser.settings.GestureAction
import com.voluene.monobrowser.ui.common.NavigationMode
import kotlin.math.abs
import kotlin.math.min

/**
 * What a swipe on the address bar is, and how it is carried out: the direction of the first movement, and the way each
 * assigned [GestureAction] is run (the bar and the page follow the finger, or the action runs when the finger is lifted).
 * Pure, unit-tested.
 */
object BarGestureLogic {
    /** How a gesture behaves under the finger. */
    enum class Mode {
        /** Classic: the bar and the page slide to a neighbouring tab (previous / next / used before / new at the end). */
        SLIDE_TABS,

        /** The tab sidebar follows the finger in from the left edge. */
        SIDEBAR,

        /** The start page of a new tab rises with the finger (the real tab is made on release). */
        NEW_TAB,

        /** The tab grid follows the finger in. */
        TAB_GRID,

        /** The bar is pulled a little (rubber band); the action runs on release when pulled far enough or flicked. */
        INSTANT,

        /** Nothing is assigned: the gesture is swallowed. */
        NONE,
    }

    /**
     * The gesture of a movement of ([dx], [dy]) px past the touch slop. Sideways is right / left; vertical is
     * [BarGesture.SWIPE_UP] only towards the page (up for a bottom bar, down for a top one) - the other way is no gesture.
     */
    fun resolve(dx: Float, dy: Float, toolbarTop: Boolean): BarGesture? =
        if (BarSwipe.axis(dx, dy) == BarSwipe.Axis.HORIZONTAL) {
            if (dx > 0f) BarGesture.SWIPE_RIGHT else BarGesture.SWIPE_LEFT
        } else {
            val towardsPage = if (toolbarTop) dy > 0f else dy < 0f
            if (towardsPage) BarGesture.SWIPE_UP else null
        }

    /**
     * How [action] runs when it is bound to [gesture]. [slide] false (a split view: the page cannot slide away) turns
     * the sliding modes into plain actions.
     */
    fun mode(gesture: BarGesture, action: GestureAction, slide: Boolean = true): Mode = when (action) {
        GestureAction.NONE -> Mode.NONE
        GestureAction.NEIGHBOUR_TABS, GestureAction.PREVIOUS_USED_TAB ->
            if (gesture != BarGesture.SWIPE_UP && slide) Mode.SLIDE_TABS else Mode.INSTANT
        GestureAction.TAB_SIDEBAR -> if (gesture == BarGesture.SWIPE_RIGHT) Mode.SIDEBAR else Mode.INSTANT
        GestureAction.NEW_TAB -> if (gesture == BarGesture.SWIPE_UP) Mode.NEW_TAB else Mode.INSTANT
        GestureAction.TAB_GRID -> if (gesture == BarGesture.SWIPE_UP) Mode.TAB_GRID else Mode.INSTANT
        GestureAction.BACK, GestureAction.FORWARD, GestureAction.RELOAD, GestureAction.CLOSE_TAB -> Mode.INSTANT
    }

    /** The tab a sideways swipe slides to in [Mode.SLIDE_TABS]: the neighbour in the workspace, the one used before, or none. */
    enum class SideTarget { NONE, NEIGHBOUR, USED_BEFORE }

    /** What the swipe towards [gesture] slides to (only sideways swipes slide). */
    fun sideTarget(action: GestureAction, gesture: BarGesture): SideTarget = when {
        gesture == BarGesture.SWIPE_UP -> SideTarget.NONE
        action == GestureAction.NEIGHBOUR_TABS -> SideTarget.NEIGHBOUR
        action == GestureAction.PREVIOUS_USED_TAB -> SideTarget.USED_BEFORE
        else -> SideTarget.NONE
    }

    /**
     * A new tab opens past the last one only with the classic neighbour swipe to the left; a swipe to "the tab used
     * before" has no new tab behind it (and nothing slides in when there is none).
     */
    fun newTabAtEnd(bindings: Map<BarGesture, GestureAction>): Boolean =
        sideTarget(bindings.getValue(BarGesture.SWIPE_LEFT), BarGesture.SWIPE_LEFT) == SideTarget.NEIGHBOUR

    /** An [Mode.INSTANT] swipe runs on release past this travel (px, a third of the bar width kept between [min] and [max]). */
    fun instantDistance(width: Float, min: Float, max: Float): Float = BarSwipe.commitDistance(width, min, max)

    /** Whether an [Mode.INSTANT] swipe of [travel] px (towards its direction) and [velocity] px/s runs its action. */
    fun instantRuns(travel: Float, velocity: Float, distance: Float, flingVelocity: Float, minFlingDistance: Float): Boolean =
        travel >= distance || (velocity >= flingVelocity && travel >= minFlingDistance)

    /** Resistance of the bar under the finger of an [Mode.INSTANT] swipe: it follows at a fraction and never moves past [limit]. */
    fun instantOffset(travel: Float, limit: Float): Float = BarSwipe.rubberBand(travel, limit)
}

/** The tab sidebar's size and the decisions of its drag. Pure, unit-tested. */
object SidebarMath {
    /** Share of the window width the sidebar takes on a phone. */
    const val WIDTH_FRACTION = 0.8f

    /** The widest it gets (dp): on tablets / DeX / landscape it keeps a phone-like column. */
    const val MAX_WIDTH_DP = 360f

    /** Share of its width the finger has to open it (or leave it open while closing). */
    const val DECIDE_FRACTION = 0.35f

    fun widthDp(windowWidthDp: Float): Float = min(windowWidthDp * WIDTH_FRACTION, MAX_WIDTH_DP).coerceAtLeast(0f)

    /** 0..1 for a finger travel of [travel] px with a sidebar [width] px wide. */
    fun progress(travel: Float, width: Float): Float = if (width <= 0f) 0f else (travel / width).coerceIn(0f, 1f)

    /** How many different blur strengths the sidebar steps through: each step rebuilds a full-screen render effect. */
    const val BLUR_LEVELS = 3

    /** Blur radius (px) at [progress]: one of [BLUR_LEVELS] steps up to [maxPx], 0 when the sidebar is gone. */
    fun blurRadius(progress: Float, maxPx: Float): Float =
        kotlin.math.ceil(progress.coerceIn(0f, 1f) * BLUR_LEVELS - 0.001f).coerceAtLeast(0f) * maxPx / BLUR_LEVELS

    /** Released at [progress] with [velocity] px/s (positive = towards open): opens past [DECIDE_FRACTION] or on a flick. */
    fun shouldOpen(progress: Float, velocity: Float, flingVelocity: Float): Boolean =
        if (abs(velocity) >= flingVelocity) velocity > 0f else progress >= DECIDE_FRACTION

    /** The same, asked while the open sidebar is dragged shut ([progress] = what is still showing). */
    fun shouldStayOpen(progress: Float, velocity: Float, flingVelocity: Float): Boolean =
        if (abs(velocity) >= flingVelocity) velocity > 0f else progress > 1f - DECIDE_FRACTION
}

/** The "new tab" pull: the start page rises with the finger. Pure, unit-tested. */
object NewTabPull {
    /** Share of the screen height that commits. */
    const val COMMIT_FRACTION = 0.15f

    /** The most travel (dp) that is ever needed: a deliberate drag from the bar, not a stretch across the screen. */
    const val COMMIT_MAX_DP = 120f

    /** 0..1: how much of the start page has come in for a travel of [dy] px towards the page on a screen of [height] px. */
    fun progress(dy: Float, height: Float): Float = if (height <= 0f) 0f else (dy / height).coerceIn(0f, 1f)

    /**
     * Past [COMMIT_FRACTION] of [height] (at most [maxPx]), or a flick of [flingVelocity] px/s that moved
     * [minFlingDistance]. A flick back towards the bar cancels, however far the finger went.
     */
    fun shouldCommit(dy: Float, velocity: Float, height: Float, flingVelocity: Float, minFlingDistance: Float, maxPx: Float = Float.MAX_VALUE): Boolean {
        if (velocity <= -flingVelocity) return false
        if (velocity >= flingVelocity && dy >= minFlingDistance) return true
        return height > 0f && dy > 0f && dy >= (height * COMMIT_FRACTION).coerceAtMost(maxPx)
    }
}

/** Rules of the floating (pill) address bar. Pure, unit-tested. */
object FloatingBar {
    /** The widest the pill (with its side buttons) gets, centred (tablet, DeX, landscape). */
    const val MAX_WIDTH_DP = 480

    /** Gap between the pill and the edge of the screen / the system navigation and gesture areas. */
    const val LIFT_DP = 12

    /** Room the pill needs in the page's corner (row + lift): what overlays above the page keep clear of. */
    const val RESERVE_DP = 48 + LIFT_DP + 8

    /** AUTO floats with the navigation gestures and docks with the navigation buttons; the others are fixed. */
    fun isFloating(style: BarStyle, navigation: NavigationMode): Boolean = when (style) {
        BarStyle.FLOATING -> true
        BarStyle.DOCKED -> false
        BarStyle.AUTO -> navigation == NavigationMode.GESTURES
    }

    /** The tab counter and the menu button sit beside the pill (small round buttons); everything else is inside it. */
    fun isAside(item: BarItem): Boolean = item == BarItem.TABS || item == BarItem.MENU

    /** The elements of the bar split into the pill's own and the buttons beside it, each in the configured order. */
    fun split(items: List<BarItem>): Pair<List<BarItem>, List<BarItem>> {
        val aside = items.filter(::isAside)
        val inside = items.filterNot(::isAside)
        // Never an empty pill: a layout of only side buttons keeps them where they are.
        return if (inside.isEmpty()) items to emptyList() else inside to aside
    }
}
