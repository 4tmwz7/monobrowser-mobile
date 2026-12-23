package com.voluene.monobrowser.browser

import com.voluene.monobrowser.adblock.PrivateSiteOverrides
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SitePrivacyTest {
    @Test fun theSignalGoesWithWebPagesOnly() {
        assertEquals(mapOf("Sec-GPC" to "1"), GlobalPrivacyControl.headers(true, "https://a.test/", emptyMap()))
        assertEquals(mapOf("Referer" to "x", "Sec-GPC" to "1"), GlobalPrivacyControl.headers(true, "http://a.test/", mapOf("Referer" to "x")))
        assertEquals(emptyMap<String, String>(), GlobalPrivacyControl.headers(false, "https://a.test/", emptyMap()))
        assertEquals(emptyMap<String, String>(), GlobalPrivacyControl.headers(true, "about:blank", emptyMap()))
    }

    @Test fun privateCookieChoicesLiveInTheSession() {
        val o = PrivateSiteOverrides()
        assertNull(o.cookiesFor("a.test"))
        o.setCookies("a.test", true)
        assertEquals(true, o.cookiesFor("a.test"))
        assertTrue(o.hasAnyFor("https://www.a.test/", "a.test"))
        assertFalse(o.isEmpty)
        o.clearCookies("a.test")
        assertTrue(o.isEmpty)
        o.setCookies("a.test", false)
        o.clear()
        assertTrue(o.isEmpty)
    }

    @Test fun shortcutNamesAndIds() {
        assertEquals("News", HomeShortcut.defaultLabel("  News ", "https://a.test/"))
        assertEquals("a.test", HomeShortcut.defaultLabel(" ", "https://www.a.test/x"))
        assertEquals(60, HomeShortcut.defaultLabel("x".repeat(200), "https://a.test/").length)
        assertEquals(HomeShortcut.id("https://a.test/"), HomeShortcut.id("https://a.test/"))
        assertNotEquals(HomeShortcut.id("https://a.test/"), HomeShortcut.id("https://a.test/b"))
    }
}
