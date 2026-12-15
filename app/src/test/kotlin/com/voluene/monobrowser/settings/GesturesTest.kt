package com.voluene.monobrowser.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GesturesTest {
    @Test fun newPresetIsTheDefaultOfTheSettings() {
        val s = AppSettings()
        assertEquals(GesturePreset.NEW, s.gesturePreset)
        assertEquals(GestureBindings.preset(GesturePreset.NEW), GestureBindings.resolve(s))
        assertEquals(GestureAction.TAB_SIDEBAR, s.gestureSwipeRight)
        assertEquals(GestureAction.PREVIOUS_USED_TAB, s.gestureSwipeLeft)
        assertEquals(GestureAction.NEW_TAB, s.gestureSwipeUp)
    }

    @Test fun presetsMatchTheDesign() {
        val new = GestureBindings.preset(GesturePreset.NEW)
        assertEquals(GestureAction.TAB_SIDEBAR, new[BarGesture.SWIPE_RIGHT])
        assertEquals(GestureAction.PREVIOUS_USED_TAB, new[BarGesture.SWIPE_LEFT])
        assertEquals(GestureAction.NEW_TAB, new[BarGesture.SWIPE_UP])
        val classic = GestureBindings.preset(GesturePreset.CLASSIC)
        assertEquals(GestureAction.NEIGHBOUR_TABS, classic[BarGesture.SWIPE_RIGHT])
        assertEquals(GestureAction.NEIGHBOUR_TABS, classic[BarGesture.SWIPE_LEFT])
        assertEquals(GestureAction.TAB_GRID, classic[BarGesture.SWIPE_UP])
        // CUSTOM has no set of its own: it starts from the defaults.
        assertEquals(new, GestureBindings.preset(GesturePreset.CUSTOM))
    }

    @Test fun everyPresetActionIsAllowedForItsGesture() {
        for (p in GesturePreset.entries) for ((g, a) in GestureBindings.preset(p)) {
            assertTrue("$p $g $a", GestureBindings.isAllowed(g, a))
        }
    }

    @Test fun neighbourTabsOnlyMakeSenseSideways() {
        assertTrue(GestureAction.NEIGHBOUR_TABS in GestureBindings.allowed(BarGesture.SWIPE_LEFT))
        assertTrue(GestureAction.NEIGHBOUR_TABS in GestureBindings.allowed(BarGesture.SWIPE_RIGHT))
        assertFalse(GestureAction.NEIGHBOUR_TABS in GestureBindings.allowed(BarGesture.SWIPE_UP))
        for (g in BarGesture.entries) {
            val list = GestureBindings.allowed(g)
            assertTrue(GestureAction.NONE in list)
            assertEquals(list.size, list.toSet().size)
        }
    }

    @Test fun detectPresetRecognisesTheSetsAndEverythingElseIsCustom() {
        assertEquals(GesturePreset.NEW, GestureBindings.detectPreset(GestureBindings.preset(GesturePreset.NEW)))
        assertEquals(GesturePreset.CLASSIC, GestureBindings.detectPreset(GestureBindings.preset(GesturePreset.CLASSIC)))
        val tweaked = GestureBindings.preset(GesturePreset.NEW) + (BarGesture.SWIPE_UP to GestureAction.TAB_GRID)
        assertEquals(GesturePreset.CUSTOM, GestureBindings.detectPreset(tweaked))
        assertEquals(GesturePreset.CUSTOM, GestureBindings.detectPreset(emptyMap()))
    }

    @Test fun resolveReadsTheThreeFieldsAndRepairsADisallowedAction() {
        val s = AppSettings(
            gesturePreset = GesturePreset.CUSTOM, gestureSwipeRight = GestureAction.RELOAD,
            gestureSwipeLeft = GestureAction.BACK, gestureSwipeUp = GestureAction.NEIGHBOUR_TABS,
        )
        val map = GestureBindings.resolve(s)
        assertEquals(GestureAction.RELOAD, map[BarGesture.SWIPE_RIGHT])
        assertEquals(GestureAction.BACK, map[BarGesture.SWIPE_LEFT])
        assertEquals(GestureAction.NEW_TAB, map[BarGesture.SWIPE_UP]) // not allowed upwards -> the default
    }

    @Test fun sanitizeRepairsAndKeepsThePresetHonest() {
        val broken = SettingsCodec.sanitize(AppSettings(gestureSwipeUp = GestureAction.NEIGHBOUR_TABS))
        assertEquals(GestureAction.NEW_TAB, broken.gestureSwipeUp)
        assertEquals(GesturePreset.NEW, broken.gesturePreset)
        // A preset name that no longer matches the actions is CUSTOM.
        val drift = SettingsCodec.sanitize(AppSettings(gesturePreset = GesturePreset.CLASSIC))
        assertEquals(GesturePreset.CUSTOM, drift.gesturePreset)
        assertEquals(GestureAction.TAB_SIDEBAR, drift.gestureSwipeRight)
        // CUSTOM stays CUSTOM even if it equals a set (the user is mid-editing).
        assertEquals(GesturePreset.CUSTOM, SettingsCodec.sanitize(AppSettings(gesturePreset = GesturePreset.CUSTOM)).gesturePreset)
    }

    @Test fun applyAndAssign() {
        val classic = GestureBindings.apply(AppSettings(), GesturePreset.CLASSIC)
        assertEquals(GesturePreset.CLASSIC, classic.gesturePreset)
        assertEquals(GestureBindings.preset(GesturePreset.CLASSIC), GestureBindings.resolve(classic))
        assertEquals(classic, SettingsCodec.sanitize(classic))
        val edited = GestureBindings.assign(classic, BarGesture.SWIPE_UP, GestureAction.NEW_TAB)
        assertEquals(GesturePreset.CUSTOM, edited.gesturePreset)
        assertEquals(GestureAction.NEW_TAB, edited.gestureSwipeUp)
        assertEquals(GestureAction.NEIGHBOUR_TABS, edited.gestureSwipeLeft)
        // A disallowed assignment is replaced by the default.
        assertEquals(GestureAction.NEW_TAB, GestureBindings.assign(classic, BarGesture.SWIPE_UP, GestureAction.NEIGHBOUR_TABS).gestureSwipeUp)
        // Choosing CUSTOM keeps what is there.
        val custom = GestureBindings.apply(edited, GesturePreset.CUSTOM)
        assertEquals(edited, custom)
    }

    @Test fun codecDefaultsUnknownAndRoundTrips() {
        val old = SettingsCodec.decode("""{"searchEngine":"GOOGLE"}""")!!
        assertEquals(GesturePreset.NEW, old.gesturePreset)
        assertEquals(GestureAction.TAB_SIDEBAR, old.gestureSwipeRight)
        val unknown = SettingsCodec.decode("""{"gestureSwipeRight":"TELEPORT","gesturePreset":"FUTURE","gestureSwipeUp":"TAB_GRID"}""")!!
        assertEquals(GestureAction.TAB_SIDEBAR, unknown.gestureSwipeRight)
        assertEquals(GestureAction.TAB_GRID, unknown.gestureSwipeUp)
        assertEquals(GesturePreset.CUSTOM, unknown.gesturePreset) // NEW (unknown -> default) no longer matches TAB_GRID
        val custom = GestureBindings.assign(AppSettings(), BarGesture.SWIPE_LEFT, GestureAction.CLOSE_TAB)
        assertEquals(custom, SettingsCodec.decode(SettingsCodec.encode(custom)))
    }
}
