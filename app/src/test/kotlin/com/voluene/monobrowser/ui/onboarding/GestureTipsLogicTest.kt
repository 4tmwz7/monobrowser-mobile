package com.voluene.monobrowser.ui.onboarding

import com.voluene.monobrowser.settings.BarGesture
import com.voluene.monobrowser.settings.GestureAction
import com.voluene.monobrowser.settings.GestureBindings
import com.voluene.monobrowser.settings.GesturePreset
import org.junit.Assert.assertEquals
import org.junit.Test

class GestureTipsLogicTest {
    @Test fun theNewSetIsDescribedRightLeftUp() {
        val tips = GestureTipsLogic.barTips(GestureBindings.preset(GesturePreset.NEW), barAtTop = false)
        assertEquals(
            listOf(
                BarGestureTip(TipDirection.RIGHT, GestureAction.TAB_SIDEBAR),
                BarGestureTip(TipDirection.LEFT, GestureAction.PREVIOUS_USED_TAB),
                BarGestureTip(TipDirection.UP, GestureAction.NEW_TAB),
            ),
            tips,
        )
    }

    @Test fun theClassicSetIsDescribed() {
        val tips = GestureTipsLogic.barTips(GestureBindings.preset(GesturePreset.CLASSIC), barAtTop = false)
        assertEquals(
            listOf(GestureAction.NEIGHBOUR_TABS, GestureAction.NEIGHBOUR_TABS, GestureAction.TAB_GRID),
            tips.map { it.action },
        )
    }

    @Test fun theVerticalSwipeIsMirroredWithABarOnTop() {
        val tips = GestureTipsLogic.barTips(GestureBindings.preset(GesturePreset.NEW), barAtTop = true)
        assertEquals(TipDirection.DOWN, tips.last().direction)
        assertEquals(TipDirection.RIGHT, tips.first().direction)
    }

    @Test fun unassignedSwipesAreLeftOut() {
        val map = mapOf(
            BarGesture.SWIPE_RIGHT to GestureAction.NONE,
            BarGesture.SWIPE_LEFT to GestureAction.BACK,
            BarGesture.SWIPE_UP to GestureAction.NONE,
        )
        assertEquals(listOf(BarGestureTip(TipDirection.LEFT, GestureAction.BACK)), GestureTipsLogic.barTips(map, false))
    }

    @Test fun aMissingSwipeIsLeftOut() {
        assertEquals(emptyList<BarGestureTip>(), GestureTipsLogic.barTips(emptyMap(), false))
    }
}
