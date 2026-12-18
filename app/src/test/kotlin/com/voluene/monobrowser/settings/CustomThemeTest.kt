package com.voluene.monobrowser.settings

import com.voluene.monobrowser.backup.BackupCodec
import com.voluene.monobrowser.backup.BackupFile
import com.voluene.monobrowser.backup.BackupRead
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomThemeTest {
    @Test fun hexParsing() {
        assertEquals("#aabbcc", CustomThemes.normalizeHex("#AABBCC"))
        assertEquals("#aabbcc", CustomThemes.normalizeHex("  aabbcc "))
        assertEquals("#aabbcc", CustomThemes.normalizeHex("#abc"))
        assertEquals("#ffffff", CustomThemes.normalizeHex("FFF"))
        for (bad in listOf("", "#", "#12345", "#1234567", "#gggggg", "red", "#12 456", "0xaabbcc")) assertNull(bad, CustomThemes.normalizeHex(bad))
    }

    @Test fun sanitizeReplacesInvalidTokensWithTheDefaults() {
        val base = CustomTheme()
        val s = CustomThemes.sanitize(CustomTheme(bg = "#ABC", fg = "nope", accent = "#112233"))
        assertEquals("#aabbcc", s.bg)
        assertEquals(base.fg, s.fg)
        assertEquals("#112233", s.accent)
        assertEquals(s, CustomThemes.sanitize(s))
    }

    @Test fun derivedFromAPresetKeepsEveryColour() {
        val nord = Themes.find("nord")!!.tokens
        val c = CustomThemes.fromTokens(nord)
        assertEquals(nord.bg, c.bg)
        assertEquals(nord.surface2, c.surface2)
        assertEquals(nord.danger, c.danger)
        assertEquals(nord, CustomThemes.toTokens(c))
        assertTrue(CustomThemes.toTokens(c).dark)
        assertFalse(CustomThemes.toTokens(CustomThemes.fromTokens(Themes.find("solarized-light")!!.tokens)).dark)
    }

    @Test fun editChangesOneTokenOfTheCurrentTheme() {
        val current = CustomThemes.fromTokens(Themes.find("dracula")!!.tokens)
        val edited = CustomThemes.edit(current, ThemeToken.ACCENT, "#FF0000")!!
        assertEquals("#ff0000", edited.accent)
        assertEquals(current.copy(accent = "#ff0000"), edited)
        assertNull(CustomThemes.edit(current, ThemeToken.ACCENT, "#ff00"))
        for (t in ThemeToken.entries) assertEquals("#123456", CustomThemes.edit(current, t, "123456")!![t])
    }

    @Test fun tokensForDefaultPresetAndCustom() {
        val light = Themes.tokens("default", ThemeMode.LIGHT, systemDark = true)
        val dark = Themes.tokens("default", ThemeMode.SYSTEM, systemDark = true)
        assertFalse(light.dark)
        assertTrue(dark.dark)
        assertEquals(Themes.find("nord")!!.tokens, Themes.tokens("nord", ThemeMode.LIGHT, false))
        val custom = CustomTheme(bg = "#101010", fg = "#fafafa")
        assertEquals("#101010", Themes.tokens("custom", ThemeMode.LIGHT, false, custom).bg)
        // "custom" without colours falls back to the default theme.
        assertEquals(light, Themes.tokens("custom", ThemeMode.LIGHT, false, null))
    }

    @Test fun defaultThemeTokensMatchWhatItPaints() {
        for ((mode, dark) in listOf(ThemeMode.LIGHT to false, ThemeMode.DARK to true)) {
            val t = Themes.tokens("default", mode, systemDark = false)
            val r = Themes.resolve("default", mode, systemDark = false)
            assertEquals(r.background, t.bg)
            assertEquals(r.onBackground, t.fg)
            assertEquals(r.primary, t.accent)
            assertEquals(r.onPrimary, t.onAccent)
            assertEquals(r.outlineVariant, t.border)
            assertEquals(dark, t.dark)
        }
    }

    @Test fun resolveCustomUsesItsColoursAndDerivesTheScheme() {
        val c = CustomTheme(bg = "#202020", fg = "#eeeeee", accent = "#ff8800", onAccent = "#000000", danger = "#ff0000", border = "#444444", surface = "#2a2a2a", muted = "#bbbbbb")
        val r = Themes.resolve("custom", ThemeMode.LIGHT, systemDark = false, custom = c)
        assertTrue(r.dark) // from the colours, not from the light/dark setting
        assertEquals("#202020", r.background)
        assertEquals("#eeeeee", r.onBackground)
        assertEquals("#ff8800", r.primary)
        assertEquals("#444444", r.outlineVariant)
        assertEquals("#ff0000", r.error)
        assertEquals("#2a2a2a", r.surfaceVariant)
        assertEquals("#bbbbbb", r.onSurfaceVariant)
        // Not custom (or no colours): the custom colours are ignored.
        assertEquals(Themes.resolve("nord", ThemeMode.LIGHT, false), Themes.resolve("nord", ThemeMode.LIGHT, false, c))
        assertEquals(Themes.resolve("default", ThemeMode.LIGHT, false), Themes.resolve("custom", ThemeMode.LIGHT, false, null))
    }

    @Test fun contrastWarnings() {
        assertTrue(CustomThemes.warnings(CustomThemes.fromTokens(Themes.find("nord")!!.tokens)).isEmpty())
        assertTrue(CustomThemes.warnings(CustomTheme()).isEmpty())
        val bad = CustomTheme(bg = "#777777", fg = "#808080", accent = "#888888", onAccent = "#8a8a8a", muted = "#000000")
        val w = CustomThemes.warnings(bad)
        assertEquals(setOf(ContrastPair.TEXT_ON_BG, ContrastPair.TEXT_ON_ACCENT), w.map { it.pair }.toSet())
        assertTrue(w.all { it.ratio < CustomThemes.MIN_CONTRAST })
        assertTrue(w.zipWithNext().all { (a, b) -> a.ratio <= b.ratio })
    }

    @Test fun hsvRoundTrip() {
        for (hex in listOf("#000000", "#ffffff", "#ff0000", "#00ff00", "#0000ff", "#808080", "#123456", "#fabd2f", "#7aa2f7")) {
            assertEquals(hex, CustomThemes.hsvToHex(CustomThemes.hexToHsv(hex)))
        }
        val red = CustomThemes.hexToHsv("#ff0000")
        assertEquals(0f, red.h, 0.01f)
        assertEquals(1f, red.s, 0.01f)
        assertEquals(1f, red.v, 0.01f)
        assertEquals(120f, CustomThemes.hexToHsv("#00ff00").h, 0.01f)
        assertEquals(240f, CustomThemes.hexToHsv("#0000ff").h, 0.01f)
        assertEquals("#00ffff", CustomThemes.hsvToHex(Hsv(180f, 1f, 1f)))
        assertEquals("#ff0000", CustomThemes.hsvToHex(Hsv(360f, 1f, 1f))) // wraps
        assertEquals("#000000", CustomThemes.hsvToHex(Hsv(90f, 0.5f, -1f))) // clamps
    }

    @Test fun settingsStoreTheCustomThemeInTheDesktopFormat() {
        val c = CustomThemes.fromTokens(Themes.find("gruvbox-dark")!!.tokens)
        val s = AppSettings(themeId = "custom", customTheme = c)
        val text = SettingsCodec.encode(s)
        assertEquals(s, SettingsCodec.decode(text))
        // The desktop's `custom` object: the same nine keys with #rrggbb values.
        assertTrue(text.contains("\"onAccent\":\"${c.onAccent}\""))
        assertTrue(text.contains("\"surface2\":\"${c.surface2}\""))
    }

    @Test fun decodingValidatesTheCustomTheme() {
        val partial = SettingsCodec.decode("""{"themeId":"custom","customTheme":{"bg":"#ABCDEF","fg":"zzz"}}""")!!
        assertEquals("custom", partial.themeId)
        assertEquals("#abcdef", partial.customTheme!!.bg)
        assertEquals(CustomTheme().fg, partial.customTheme!!.fg) // invalid -> default
        // "custom" without colours is not a theme.
        assertEquals(Themes.DEFAULT_ID, SettingsCodec.decode("""{"themeId":"custom"}""")!!.themeId)
        // Colours are kept while another theme is selected.
        val kept = SettingsCodec.decode("""{"themeId":"nord","customTheme":{"bg":"#101010"}}""")!!
        assertEquals("nord", kept.themeId)
        assertNotNull(kept.customTheme)
        assertNotEquals(CustomTheme(), kept.customTheme)
        assertNull(SettingsCodec.decode("{}")!!.customTheme)
    }

    @Test fun customThemeAndRoundedCornersTravelInTheBackup() {
        val s = AppSettings(themeId = "custom", customTheme = CustomTheme(bg = "#102030"), cornerRounding = 70, blurStrength = 20)
        val file = BackupFile(createdAt = 1, appVersion = "x", settings = BackupCodec.exportSettings(s))
        val read = BackupCodec.read(BackupCodec.encode(file)) as BackupRead.Ok
        assertEquals("custom", read.content.settings!!.themeId)
        assertEquals("#102030", read.content.settings!!.customTheme!!.bg)
        assertEquals(70, read.content.settings!!.cornerRounding)
        assertEquals(20, read.content.settings!!.blurStrength)
    }

    @Test fun cornerRoundingDefaultsOffAndIsStored() {
        assertEquals(0, AppSettings().cornerRounding)
        assertEquals(0, SettingsCodec.decode("{}")!!.cornerRounding)
        assertEquals(35, SettingsCodec.decode(SettingsCodec.encode(AppSettings(cornerRounding = 35)))!!.cornerRounding)
        assertEquals(AppSettings.DEFAULT_BLUR_STRENGTH, SettingsCodec.decode("{}")!!.blurStrength)
    }

    @Test fun theOldRoundedCornersSwitchBecomesHalfRounding() {
        val s = SettingsCodec.decode("""{"roundedCorners":true}""")!!
        assertEquals(AppSettings.LEGACY_ROUNDED_CORNERS, s.cornerRounding)
        assertFalse(s.roundedCorners)
        // Stays put once migrated, also at 0 % chosen later.
        assertEquals(0, SettingsCodec.decode(SettingsCodec.encode(s.copy(cornerRounding = 0)))!!.cornerRounding)
    }

    @Test fun amountsAreClamped() {
        val s = SettingsCodec.decode("""{"cornerRounding":250,"blurStrength":-4}""")!!
        assertEquals(100, s.cornerRounding)
        assertEquals(0, s.blurStrength)
    }
}
