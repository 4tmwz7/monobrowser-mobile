package com.voluene.monobrowser.ui.common

import com.voluene.monobrowser.ui.common.NavigationModeLogic.decide
import org.junit.Assert.assertEquals
import org.junit.Test

class NavigationModeTest {
    private val gestures = NavigationMode.GESTURES
    private val buttons = NavigationMode.BUTTONS

    @Test fun noTappableBarAndGestureAreasMeansGestures() {
        assertEquals(gestures, decide(tappableBottomPx = 0, gestureLeftPx = 48, gestureRightPx = 48, settingValue = null, sdkInt = 34))
        assertEquals(gestures, decide(0, 0, 60, null, 34))
        // The insets win over a stale setting.
        assertEquals(gestures, decide(0, 48, 48, settingValue = 0, sdkInt = 34))
    }

    @Test fun aTappableBarMeansButtons() {
        assertEquals(buttons, decide(144, 0, 0, null, 34))
        // A three-button bar can still report gesture areas on the sides (back gesture off) - the bar decides.
        assertEquals(buttons, decide(144, 48, 48, settingValue = 2, sdkInt = 34))
    }

    @Test fun whenTheInsetsAreSilentTheSettingDecides() {
        assertEquals(gestures, decide(0, 0, 0, settingValue = 2, sdkInt = 34))
        assertEquals(buttons, decide(0, 0, 0, settingValue = 0, sdkInt = 34))
        assertEquals(buttons, decide(0, 0, 0, settingValue = 1, sdkInt = 34)) // two buttons
    }

    @Test fun withNoInformationItIsButtons() {
        assertEquals(buttons, decide(0, 0, 0, null, 34))
    }

    @Test fun beforeAndroid10ThereAreNoGestures() {
        assertEquals(buttons, decide(0, 48, 48, 2, sdkInt = 28))
        assertEquals(buttons, decide(0, 0, 0, 2, sdkInt = 26))
    }
}
