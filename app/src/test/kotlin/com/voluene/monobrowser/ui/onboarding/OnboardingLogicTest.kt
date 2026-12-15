package com.voluene.monobrowser.ui.onboarding

import com.voluene.monobrowser.settings.AppSettings
import com.voluene.monobrowser.settings.BarStyle
import com.voluene.monobrowser.settings.SearchEngine
import com.voluene.monobrowser.settings.UiStyle
import com.voluene.monobrowser.ui.common.NavigationMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingLogicTest {
    @Test fun aNewInstallationStartsInMaterial() {
        assertEquals(UiStyle.MATERIAL, OnboardingLogic.seedLook(AppSettings()).uiStyle)
        assertEquals(UiStyle.MATERIAL, OnboardingLogic.seedLook(AppSettings(uiStyle = UiStyle.MATERIAL)).uiStyle)
    }

    @Test fun seedingKeepsTheOtherSettings() {
        val s = AppSettings(searchEngine = SearchEngine.BRAVE, barStyle = BarStyle.DOCKED)
        val seeded = OnboardingLogic.seedLook(s)
        assertEquals(s.copy(uiStyle = UiStyle.MATERIAL), seeded)
    }

    @Test fun autoBarFloatsOnlyWithGestureNavigation() {
        assertTrue(OnboardingLogic.isFloating(BarStyle.AUTO, NavigationMode.GESTURES))
        assertFalse(OnboardingLogic.isFloating(BarStyle.AUTO, NavigationMode.BUTTONS))
        assertTrue(OnboardingLogic.isFloating(BarStyle.FLOATING, NavigationMode.BUTTONS))
        assertFalse(OnboardingLogic.isFloating(BarStyle.DOCKED, NavigationMode.GESTURES))
    }

    @Test fun theBarNoteFollowsTheNavigation() {
        assertEquals(BarNavNote.RAISED_ABOVE_GESTURE_LINE, OnboardingLogic.barNote(BarStyle.AUTO, NavigationMode.GESTURES))
        assertEquals(BarNavNote.RAISED_ABOVE_GESTURE_LINE, OnboardingLogic.barNote(BarStyle.FLOATING, NavigationMode.GESTURES))
        assertEquals(BarNavNote.TOUCHES_GESTURE_LINE, OnboardingLogic.barNote(BarStyle.DOCKED, NavigationMode.GESTURES))
        for (style in BarStyle.entries) assertEquals(BarNavNote.ABOVE_BUTTONS, OnboardingLogic.barNote(style, NavigationMode.BUTTONS))
    }

    @Test fun everyEngineButCustomIsListed() {
        assertEquals(SearchEngine.entries.size - 1, OnboardingLogic.ENGINES.size)
        assertFalse(SearchEngine.CUSTOM in OnboardingLogic.ENGINES)
        assertTrue(SearchEngine.BRAVE in OnboardingLogic.ENGINES && SearchEngine.STARTPAGE in OnboardingLogic.ENGINES)
    }

    @Test fun aValidCustomAddressSwitchesToTheCustomEngine() {
        val s = AppSettings()
        val applied = OnboardingLogic.withCustomSearch(s, "  https://search.example.org/?q={query} ")
        assertNotNull(applied)
        assertEquals(SearchEngine.CUSTOM, applied!!.searchEngine)
        assertEquals("https://search.example.org/?q={query}", applied.customSearchUrl)
    }

    @Test fun anInvalidCustomAddressChangesNothing() {
        val s = AppSettings()
        assertNull(OnboardingLogic.withCustomSearch(s, ""))
        assertNull(OnboardingLogic.withCustomSearch(s, "https://example.org/search"))
        assertNull(OnboardingLogic.withCustomSearch(s, "ftp://example.org/?q={query}"))
        assertNull(OnboardingLogic.withCustomSearch(s, "https://example.org/?q={query} x"))
    }

    @Test fun theCustomFieldStartsFromTheStoredAddressOnlyWhenInUse() {
        assertEquals("", OnboardingLogic.customFieldInitial(AppSettings()))
        val custom = AppSettings(searchEngine = SearchEngine.CUSTOM, customSearchUrl = "https://a.example/?q={query}")
        assertEquals("https://a.example/?q={query}", OnboardingLogic.customFieldInitial(custom))
    }
}
