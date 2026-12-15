package com.voluene.monobrowser.ui.onboarding

import com.voluene.monobrowser.settings.BarGesture
import com.voluene.monobrowser.settings.GestureAction

/** Where a swipe on the address bar goes. UP becomes DOWN when the bar is at the top (the gesture is mirrored). */
enum class TipDirection(val glyph: String) {
    RIGHT("→"), LEFT("←"), UP("↑"), DOWN("↓");
}

/** One described bar swipe: which way it goes and what it does. */
data class BarGestureTip(val direction: TipDirection, val action: GestureAction)

/** What the gesture lists (onboarding, Settings -> Gestures and shortcuts) say about the bar's swipes. Pure, unit-tested. */
object GestureTipsLogic {
    /** The swipes in the order sideways-right, sideways-left, vertical; swipes assigned nothing are left out. */
    fun barTips(map: Map<BarGesture, GestureAction>, barAtTop: Boolean): List<BarGestureTip> =
        listOf(BarGesture.SWIPE_RIGHT, BarGesture.SWIPE_LEFT, BarGesture.SWIPE_UP).mapNotNull { g ->
            val action = map[g] ?: return@mapNotNull null
            if (action == GestureAction.NONE) return@mapNotNull null
            BarGestureTip(direction(g, barAtTop), action)
        }

    fun direction(g: BarGesture, barAtTop: Boolean): TipDirection = when (g) {
        BarGesture.SWIPE_RIGHT -> TipDirection.RIGHT
        BarGesture.SWIPE_LEFT -> TipDirection.LEFT
        BarGesture.SWIPE_UP -> if (barAtTop) TipDirection.DOWN else TipDirection.UP
    }
}
