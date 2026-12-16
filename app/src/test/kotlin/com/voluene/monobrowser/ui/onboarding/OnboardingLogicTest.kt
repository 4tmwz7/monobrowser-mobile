package com.voluene.monobrowser.ui.onboarding

import com.voluene.monobrowser.settings.AppPalette
import com.voluene.monobrowser.settings.AppSettings
import com.voluene.monobrowser.settings.BarStyle
import com.voluene.monobrowser.settings.Palettes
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
    @Test fun aRepeatShowsTheFlowWithoutForgettingThatItWasDone() {
        assertTrue(OnboardingLogic.isShown(done = false, again = false))
        assertTrue(OnboardingLogic.isShown(done = true, again = true))
        assertFalse(OnboardingLogic.isShown(done = true, again = false))
    }

    @Test fun aNewInstallationStartsInMaterial() {
        assertEquals(UiStyle.MATERIAL, OnboardingLogic.seedLook(AppSettings(), 36).uiStyle)
        assertEquals(UiStyle.MATERIAL, OnboardingLogic.seedLook(AppSettings(uiStyle = UiStyle.MATERIAL), 36).uiStyle)
        assertEquals(AppPalette.DYNAMIC, OnboardingLogic.seedLook(AppSettings(), 31).appPalette)
        assertEquals(AppPalette.BLUE, OnboardingLogic.seedLook(AppSettings(), 30).appPalette)
    }

    @Test fun thePaletteFollowsTheLookUntilOneIsPicked() {
        val material = OnboardingLogic.seedLook(AppSettings(), 36)
        val mono = OnboardingLogic.withLook(material, UiStyle.MONO, 36)
        assertEquals(AppPalette.MONO, mono.appPalette)
        assertEquals(AppPalette.DYNAMIC, OnboardingLogic.withLook(mono, UiStyle.MATERIAL, 36).appPalette)

        val picked = Palettes.choose(material, AppPalette.ROSE)
        assertEquals(AppPalette.ROSE, OnboardingLogic.withLook(picked, UiStyle.MONO, 36).appPalette)
        assertEquals(AppPalette.ROSE, OnboardingLogic.withLook(picked, UiStyle.MATERIAL, 36).appPalette)
    }

    @Test fun seedingKeepsTheOtherSettings() {
        val s = AppSettings(searchEngine = SearchEngine.BRAVE, barStyle = BarStyle.DOCKED)
        val seeded = OnboardingLogic.seedLook(s, 36)
        assertEquals(s.copy(uiStyle = UiStyle.MATERIAL, appPalette = AppPalette.DYNAMIC), seeded)
    }

    @Test fun autoBarFloatsOnlyWithGestureNavigation() {
        assertTrue(OnboardingLogic.isFloating(BarStyle.AUTO, NavigationMode.GESTURES))
        assertFalse(OnboardingLogic.isFloating(BarStyle.AUTO, NavigationMode.BUTTONS))
        assertTrue(OnboardingLogic.isFloating(BarStyle.FLOATING, NavigationMode.BUTTONS))
        assertFalse(OnboardingLogic.isFloating(BarStyle.DOCKED, NavigationMode.GESTURES))
    }

    @Test fun theBarNoteFollowsTheNavigation() {
        assertEquals(BarNavNote.RAISED_ABOVE_GESTURE_LINE, OnboardingLogic.barNote(BarStyle.AUTO, NavigationMode.GESTURES, atTop = false))
        assertEquals(BarNavNote.RAISED_ABOVE_GESTURE_LINE, OnboardingLogic.barNote(BarStyle.FLOATING, NavigationMode.GESTURES, atTop = false))
        assertEquals(BarNavNote.TOUCHES_GESTURE_LINE, OnboardingLogic.barNote(BarStyle.DOCKED, NavigationMode.GESTURES, atTop = false))
        for (style in BarStyle.entries) assertEquals(BarNavNote.ABOVE_BUTTONS, OnboardingLogic.barNote(style, NavigationMode.BUTTONS, atTop = false))
    }

    @Test fun aBarOnTopSaysNothingAboutTheBottomEdge() {
        for (style in BarStyle.entries) for (nav in NavigationMode.entries) {
            assertEquals(BarNavNote.AT_TOP, OnboardingLogic.barNote(style, nav, atTop = true))
            assertEquals(GesturesNavNote.AT_TOP, OnboardingLogic.gesturesNote(style, nav, atTop = true))
        }
    }

    @Test fun theGesturesNoteFollowsTheNavigation() {
        assertEquals(GesturesNavNote.BUTTONS, OnboardingLogic.gesturesNote(BarStyle.DOCKED, NavigationMode.BUTTONS, atTop = false))
        assertEquals(GesturesNavNote.RAISED, OnboardingLogic.gesturesNote(BarStyle.AUTO, NavigationMode.GESTURES, atTop = false))
        assertEquals(GesturesNavNote.DOCKED, OnboardingLogic.gesturesNote(BarStyle.DOCKED, NavigationMode.GESTURES, atTop = false))
    }

    @Test fun theSearchPageIsBlockedOnlyWhileTheCustomRowHasNoUsableAddress() {
        val s = AppSettings()
        assertFalse(OnboardingLogic.searchBlocked(false, "", s))
        assertTrue(OnboardingLogic.searchBlocked(true, "", s))
        assertTrue(OnboardingLogic.searchBlocked(true, "https://example.org/search", s))
        assertFalse(OnboardingLogic.searchBlocked(true, "https://example.org/?q={query}", s))
    }

    @Test fun theExampleHintIsNotAnAddress() {
        assertNull(OnboardingLogic.withCustomSearch(AppSettings(), AppSettings.DEFAULT_CUSTOM_SEARCH_URL))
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
