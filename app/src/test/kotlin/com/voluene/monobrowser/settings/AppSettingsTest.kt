package com.voluene.monobrowser.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppSettingsTest {
    @Test fun defaults() {
        val s = AppSettings()
        assertEquals(ToolbarPosition.AUTO, s.toolbarPosition)
        assertEquals(SearchEngine.GOOGLE, s.searchEngine)
        assertTrue(s.adblockEnabled)
        assertFalse(s.wifiOnlyListUpdates)
        assertFalse(s.onboardingDone)
        assertEquals("https://www.google.com/search?q={query}", s.searchTemplate)
        assertNull(s.newTabUrl)
    }

    @Test fun roundTrip() {
        val s = AppSettings(
            searchEngine = SearchEngine.CUSTOM, customSearchUrl = "https://search.example/?q={query}",
            startupMode = StartupMode.NEWTAB, newTabPage = NewTabPage.HOMEPAGE, homepageUrl = "https://home.example/",
            language = AppLanguage.PL, toolbarPosition = ToolbarPosition.TOP, themeId = "nord", themeMode = ThemeMode.DARK,
            adblockEnabled = false, wifiOnlyListUpdates = true, onboardingDone = true,
        )
        assertEquals(s, SettingsCodec.decode(SettingsCodec.encode(s)))
        assertEquals("https://search.example/?q={query}", s.searchTemplate)
        assertEquals("https://home.example/", s.newTabUrl)
    }

    @Test fun storedToolbarChoiceSurvivesTheNewDefault() {
        // Settings files always carry the field (encodeDefaults), so an explicit BOTTOM from before AUTO existed stays.
        assertEquals(ToolbarPosition.BOTTOM, SettingsCodec.decode("""{"toolbarPosition":"BOTTOM"}""")!!.toolbarPosition)
        assertEquals(ToolbarPosition.TOP, SettingsCodec.decode("""{"toolbarPosition":"TOP"}""")!!.toolbarPosition)
        assertEquals(ToolbarPosition.AUTO, SettingsCodec.decode("""{"onboardingDone":true}""")!!.toolbarPosition)
        val bottom = AppSettings(toolbarPosition = ToolbarPosition.BOTTOM)
        assertEquals(ToolbarPosition.BOTTOM, SettingsCodec.decode(SettingsCodec.encode(bottom))!!.toolbarPosition)
    }

    @Test fun alwaysShowBarIsOffByDefaultAndSurvivesOldFilesAndRoundTrips() {
        assertFalse(AppSettings().alwaysShowBar)
        assertFalse(SettingsCodec.decode("""{"onboardingDone":true}""")!!.alwaysShowBar) // a file from before the setting
        val on = AppSettings(alwaysShowBar = true)
        assertTrue(SettingsCodec.decode(SettingsCodec.encode(on))!!.alwaysShowBar)
    }

    @Test fun duckDuckGoTemplate() {
        assertEquals("https://duckduckgo.com/?q={query}", AppSettings(searchEngine = SearchEngine.DUCKDUCKGO).searchTemplate)
    }

    @Test fun invalidJsonIsNull_unknownValuesFallBackToDefaults() {
        assertNull(SettingsCodec.decode("{oops"))
        val s = SettingsCodec.decode("""{"toolbarPosition":"LEFT","searchEngine":"ALTAVISTA","themeId":"nope","futureKey":1,"adblockEnabled":false}""")!!
        assertEquals(ToolbarPosition.AUTO, s.toolbarPosition)
        assertEquals(SearchEngine.GOOGLE, s.searchEngine)
        assertEquals(Themes.DEFAULT_ID, s.themeId)
        assertFalse(s.adblockEnabled)
        assertEquals(SearchEngine.BING, SettingsCodec.decode("""{"searchEngine":"BING"}""")!!.searchEngine)
    }

    @Test fun customEngineNeedsValidTemplate() {
        assertTrue(SettingsCodec.isValidSearchUrl("https://a.example/s?q={query}"))
        assertFalse(SettingsCodec.isValidSearchUrl("https://a.example/s?q="))
        assertFalse(SettingsCodec.isValidSearchUrl("ftp://a.example/{query}"))
        assertFalse(SettingsCodec.isValidSearchUrl("https://a.example/ {query}"))
        // Custom engine with an invalid address degrades to Google instead of keeping a broken template.
        val s = SettingsCodec.sanitize(AppSettings(searchEngine = SearchEngine.CUSTOM, customSearchUrl = "nonsense"))
        assertEquals(SearchEngine.GOOGLE, s.searchEngine)
    }

    @Test fun homepageValidation() {
        assertTrue(SettingsCodec.isValidHomepage("https://a.example"))
        assertFalse(SettingsCodec.isValidHomepage("javascript:alert(1)"))
        val s = SettingsCodec.sanitize(AppSettings(newTabPage = NewTabPage.HOMEPAGE, homepageUrl = "x"))
        assertEquals(NewTabPage.BLANK, s.newTabPage)
        assertEquals("", s.homepageUrl)
    }

    @Test fun linkLongPressDefaultsToGlanceAndRoundTrips() {
        assertEquals(LinkLongPress.GLANCE, AppSettings().linkLongPress)
        val s = AppSettings(linkLongPress = LinkLongPress.MENU)
        assertEquals(LinkLongPress.MENU, SettingsCodec.decode(SettingsCodec.encode(s))!!.linkLongPress)
    }

    @Test fun linkLongPressMissingOrUnknownFallsBackToGlance() {
        assertEquals(LinkLongPress.GLANCE, SettingsCodec.decode("""{"adblockEnabled":false}""")!!.linkLongPress) // settings from before phase 4
        assertEquals(LinkLongPress.GLANCE, SettingsCodec.decode("""{"linkLongPress":"EXPLODE"}""")!!.linkLongPress)
    }

    @Test fun pageThemeDefaultsKeepTodaysBehaviourAndRoundTrip() {
        val d = SettingsCodec.decode("""{"themeMode":"DARK"}""")!! // settings from before the page theme existed
        assertEquals(ThemeMode.SYSTEM, d.pageThemeMode)
        assertTrue(d.darkenPages)
        assertEquals(ThemeMode.DARK, d.themeMode)
        val s = AppSettings(themeMode = ThemeMode.DARK, pageThemeMode = ThemeMode.LIGHT, darkenPages = false)
        assertEquals(s, SettingsCodec.decode(SettingsCodec.encode(s)))
        assertEquals(ThemeMode.SYSTEM, SettingsCodec.decode("""{"pageThemeMode":"SEPIA"}""")!!.pageThemeMode)
    }

    @Test
    fun migratesWebDarkModeFrom020() {
        val off = SettingsCodec.decode("""{"themeMode":"DARK","webDarkMode":"OFF"}""")!!
        assertEquals(ThemeMode.LIGHT, off.pageThemeMode); assertFalse(off.darkenPages); assertNull(off.webDarkMode)
        val auto = SettingsCodec.decode("""{"themeMode":"DARK","webDarkMode":"AUTO"}""")!!
        assertEquals(ThemeMode.DARK, auto.pageThemeMode); assertFalse(auto.darkenPages)
        val force = SettingsCodec.decode("""{"themeMode":"LIGHT","webDarkMode":"FORCE"}""")!!
        assertEquals(ThemeMode.LIGHT, force.pageThemeMode); assertTrue(force.darkenPages)
        // Already migrated / new install: untouched.
        assertEquals(ThemeMode.SYSTEM, SettingsCodec.decode("""{"themeMode":"DARK"}""")!!.pageThemeMode)
    }

    @Test fun tabBarDefaultsToTheStripAndSurvivesARoundTrip() {
        assertEquals(TabBarMode.TOP, AppSettings().tabBar)
        assertFalse(AppSettings().tabSideCollapsed)
        val s = AppSettings(tabBar = TabBarMode.SIDE, tabSideCollapsed = true)
        assertEquals(s, SettingsCodec.decode(SettingsCodec.encode(s)))
    }

    @Test fun oldSettingsAndUnknownTabBarValuesGetTheDefault() {
        assertEquals(TabBarMode.TOP, SettingsCodec.decode("""{"version":1}""")!!.tabBar)
        assertEquals(TabBarMode.TOP, SettingsCodec.decode("""{"tabBar":"NOPE"}""")!!.tabBar)
        assertEquals(TabBarMode.OFF, SettingsCodec.decode("""{"tabBar":"OFF"}""")!!.tabBar)
    }

    @Test fun identitySettingsDefaultOffAndRoundTrip() {
        val d = AppSettings()
        assertFalse(d.siteIsolation)
        assertNull(d.fingerprintRandomization)
        val s = AppSettings(
            siteIsolation = true, identityLinks = listOf(listOf("a.com", "b.org")), identityKeepDays = 7, identityMaxProfiles = 8,
            fingerprintRandomization = false, fingerprintExceptions = listOf("bank.example"),
            globalPrivacyControl = false, thirdPartyCookieSites = listOf("shop.example"),
        )
        assertEquals(s, SettingsCodec.decode(SettingsCodec.encode(s)))
    }

    @Test fun identitySettingsAreSanitized() {
        val s = SettingsCodec.sanitize(
            AppSettings(
                identityLinks = listOf(listOf("only.com"), listOf("a.com", "b.com", "not a host")),
                identityKeepDays = 5, identityMaxProfiles = 1000,
                fingerprintExceptions = listOf("WWW.Example.com", "example.com", "bad host"),
                thirdPartyCookieSites = listOf("WWW.Example.com", "example.com", "bad host"),
            ),
        )
        assertEquals(listOf(listOf("a.com", "b.com")), s.identityLinks)
        assertEquals(30, s.identityKeepDays)
        assertEquals(24, s.identityMaxProfiles)
        assertEquals(listOf("example.com"), s.fingerprintExceptions)
        assertEquals(listOf("example.com"), s.thirdPartyCookieSites)
    }
}
