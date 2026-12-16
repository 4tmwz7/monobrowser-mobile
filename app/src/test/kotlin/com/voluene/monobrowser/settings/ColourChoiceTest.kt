package com.voluene.monobrowser.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ColourChoiceTest {
    private val custom = CustomTheme(bg = "#101010", fg = "#fafafa")

    @Test fun theDefaultThemeMarksItsPaletteAndFollowsLightDark() {
        val choice = ColourChoice.of(AppSettings(appPalette = AppPalette.GREEN), 36)
        assertEquals(ColourChoice.Palette(AppPalette.GREEN), choice)
        assertFalse(choice.fixesLightDark)
    }

    @Test fun wallpaperColoursFallBackBelowAndroid12() {
        assertEquals(ColourChoice.Palette(AppPalette.BLUE), ColourChoice.of(AppSettings(appPalette = AppPalette.DYNAMIC), 30))
    }

    @Test fun aReadyMadeThemeIsMarkedInsteadOfThePalette() {
        Themes.PRESETS.forEach { preset ->
            val choice = ColourChoice.of(AppSettings(themeId = preset.id, appPalette = AppPalette.ROSE), 36)
            assertEquals(ColourChoice.Ready(preset), choice)
            assertTrue(preset.id, choice.fixesLightDark)
        }
    }

    @Test fun theCustomThemeIsMarkedAndDecidesLightDarkItself() {
        val choice = ColourChoice.of(AppSettings(themeId = CustomThemes.ID, customTheme = custom), 36)
        assertEquals(ColourChoice.Custom(CustomThemes.sanitize(custom)), choice)
        assertTrue(choice.fixesLightDark)
    }

    @Test fun aThemeWithoutColoursOfItsOwnShowsThePalette() {
        listOf(AppSettings(themeId = CustomThemes.ID), AppSettings(themeId = "gone"), AppSettings(customTheme = custom))
            .forEach { assertEquals(it.themeId, ColourChoice.Palette(AppPalette.MONO), ColourChoice.of(it, 36)) }
    }
}
