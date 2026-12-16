package com.voluene.monobrowser.ui.onboarding

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingStepsTest {
    @Test fun navigationIsClamped() {
        assertEquals(0, OnboardingSteps.prev(0))
        assertEquals(OnboardingSteps.COUNT - 1, OnboardingSteps.next(OnboardingSteps.COUNT - 1))
        assertEquals(1, OnboardingSteps.next(0))
        assertEquals(0, OnboardingSteps.clamp(-4))
        assertEquals(OnboardingSteps.COUNT - 1, OnboardingSteps.clamp(99))
    }

    @Test fun lastStep() {
        assertFalse(OnboardingSteps.isLast(0))
        assertTrue(OnboardingSteps.isLast(OnboardingSteps.COUNT - 1))
    }

    @Test fun theFlowIsLanguageLookSearchBarGesturesDefaultBrowser() {
        assertEquals(
            listOf(OnboardingStep.LANGUAGE, OnboardingStep.LOOK, OnboardingStep.COLORS, OnboardingStep.SEARCH, OnboardingStep.BAR, OnboardingStep.GESTURES, OnboardingStep.DEFAULT_BROWSER),
            OnboardingStep.entries.toList(),
        )
        assertEquals(7, OnboardingSteps.COUNT)
    }

    @Test fun stepAtIsClamped() {
        assertEquals(OnboardingStep.LANGUAGE, OnboardingSteps.stepAt(-1))
        assertEquals(OnboardingStep.LOOK, OnboardingSteps.stepAt(1))
        assertEquals(OnboardingStep.DEFAULT_BROWSER, OnboardingSteps.stepAt(100))
    }

    @Test fun directionOfTheSlide() {
        assertEquals(1, OnboardingSteps.direction(1, 2))
        assertEquals(-1, OnboardingSteps.direction(3, 2))
        assertEquals(0, OnboardingSteps.direction(2, 2))
    }
}
