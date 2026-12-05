package com.voluene.monobrowser.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MouseButtonsTest {
    @Test fun rightAndMiddleButtonsAreRecognised() {
        assertEquals(MouseButton.SECONDARY, classifyMouseButtons(primary = false, secondary = true, tertiary = false))
        assertEquals(MouseButton.MIDDLE, classifyMouseButtons(primary = false, secondary = false, tertiary = true))
    }

    @Test fun leftClickAndChordsAreLeftAlone() {
        assertNull(classifyMouseButtons(primary = true, secondary = false, tertiary = false))
        assertNull(classifyMouseButtons(primary = true, secondary = true, tertiary = false))
        assertNull(classifyMouseButtons(primary = false, secondary = true, tertiary = true))
        assertNull(classifyMouseButtons(primary = false, secondary = false, tertiary = false))
    }
}
