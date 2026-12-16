package com.voluene.monobrowser.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PalettesTest {
    private val coloured = listOf(AppPalette.BLUE, AppPalette.GREEN, AppPalette.PURPLE, AppPalette.ORANGE, AppPalette.ROSE)

    private fun resolve(palette: AppPalette, dark: Boolean, themeId: String = Themes.DEFAULT_ID) =
        Themes.resolve(themeId, if (dark) ThemeMode.DARK else ThemeMode.LIGHT, systemDark = false, palette = palette)

    @Test fun dynamicNeedsAndroid12() {
        assertEquals(AppPalette.BLUE, Palettes.effective(AppPalette.DYNAMIC, 30))
        assertEquals(AppPalette.DYNAMIC, Palettes.effective(AppPalette.DYNAMIC, 31))
        assertEquals(AppPalette.ROSE, Palettes.effective(AppPalette.ROSE, 26))
        assertFalse(AppPalette.DYNAMIC in Palettes.available(30))
        assertEquals(AppPalette.entries.toList(), Palettes.available(31))
    }

    @Test fun theDefaultFollowsTheLook() {
        assertEquals(AppPalette.MONO, Palettes.defaultFor(UiStyle.MONO, 36))
        assertEquals(AppPalette.DYNAMIC, Palettes.defaultFor(UiStyle.MATERIAL, 31))
        assertEquals(AppPalette.BLUE, Palettes.defaultFor(UiStyle.MATERIAL, 30))
    }

    @Test fun pickingAPaletteSticksAndSelectsTheDefaultTheme() {
        val s = Palettes.choose(AppSettings(themeId = "nord"), AppPalette.GREEN)
        assertEquals(AppPalette.GREEN, s.appPalette)
        assertTrue(s.appPaletteChosen)
        assertEquals(Themes.DEFAULT_ID, s.themeId)
    }

    @Test fun monoIsTheOriginalBlackAndWhite() {
        val light = resolve(AppPalette.MONO, dark = false)
        assertEquals("#ffffff", light.background)
        assertEquals("#000000", light.primary)
        assertEquals("#000000", resolve(AppPalette.MONO, dark = true).background)
        assertNull(Palettes.preset(AppPalette.MONO, false))
    }

    @Test fun everyColouredPaletteIsReadableInBothModes() {
        for (palette in coloured) for (dark in listOf(false, true)) {
            val t = resolve(palette, dark)
            assertEquals(dark, t.dark)
            assertEquals(palette.name, dark, Themes.luminance(t.background) < Themes.luminance(t.onBackground))
            assertTrue("$palette $dark text", Themes.contrastRatio(t.background, t.onBackground) >= 12.0)
            assertTrue("$palette $dark muted", Themes.contrastRatio(t.surfaceVariant, t.onSurfaceVariant) >= 4.5)
            assertTrue("$palette $dark accent", Themes.contrastRatio(t.primary, t.onPrimary) >= 4.5)
            assertTrue("$palette $dark accent on page", Themes.contrastRatio(t.primary, t.background) >= 4.5)
            assertTrue("$palette $dark outline", Themes.contrastRatio(t.outline, t.background) >= 3.0)
        }
    }

    @Test fun dynamicTakesTheSystemColoursOrFallsBackToBlue() {
        val wallpaper = resolve(AppPalette.ROSE, dark = false)
        val given = Themes.resolve(Themes.DEFAULT_ID, ThemeMode.LIGHT, false, null, AppPalette.DYNAMIC) { wallpaper }
        assertEquals(wallpaper, given)
        assertEquals(resolve(AppPalette.BLUE, dark = true), resolve(AppPalette.DYNAMIC, dark = true))
    }

    @Test fun readyMadeAndCustomThemesKeepTheirColours() {
        assertEquals(resolve(AppPalette.MONO, false, "nord"), resolve(AppPalette.ROSE, false, "nord"))
        val custom = CustomThemes.fromTokens(Themes.tokens("dracula", ThemeMode.LIGHT, false))
        assertFalse(Themes.usesPalette(CustomThemes.ID, custom))
        assertFalse(Themes.usesPalette("nord", null))
        assertTrue(Themes.usesPalette(Themes.DEFAULT_ID, custom))
    }

    @Test fun theEditorStartsFromThePalette() {
        val tokens = Themes.tokens(Themes.DEFAULT_ID, ThemeMode.LIGHT, false, palette = AppPalette.GREEN)
        assertEquals(resolve(AppPalette.GREEN, dark = false).primary, tokens.accent)
        assertNotEquals(tokens, Themes.tokens(Themes.DEFAULT_ID, ThemeMode.LIGHT, false))
    }

    @Test fun thePaletteIsSavedAndOldSettingsStayMonochrome() {
        val s = AppSettings(appPalette = AppPalette.ORANGE, appPaletteChosen = true)
        assertEquals(s, SettingsCodec.decode(SettingsCodec.encode(s)))
        val old = SettingsCodec.decode("""{"uiStyle":"MATERIAL"}""")!!
        assertEquals(AppPalette.MONO, old.appPalette)
        assertFalse(old.appPaletteChosen)
        assertEquals(AppPalette.MONO, SettingsCodec.decode("""{"appPalette":"TEAL"}""")!!.appPalette)
    }
}
