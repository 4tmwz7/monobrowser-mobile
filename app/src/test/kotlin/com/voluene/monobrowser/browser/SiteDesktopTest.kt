package com.voluene.monobrowser.browser

import com.voluene.monobrowser.settings.AppSettings
import com.voluene.monobrowser.settings.SettingsCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteDesktopTest {
    @Test fun aMobileHostIsTheSameSite() {
        assertEquals("youtube.com", SiteDesktop.key("https://m.youtube.com/watch?v=1"))
        assertEquals("youtube.com", SiteDesktop.key("https://www.youtube.com/"))
        assertEquals("en.wikipedia.org", SiteDesktop.key("https://en.m.wikipedia.org/wiki/Cat"))
        assertEquals("youtube.com", SiteDesktop.key("youtube.com"))
        assertNull(SiteDesktop.key("about:blank"))
        assertNull(SiteDesktop.key("data:text/html,x"))
        assertNull(SiteDesktop.key(""))
        assertNull(SiteDesktop.key(null))
    }

    @Test fun theSitesDefaultAppliesOnArrivalOnly() {
        val remembered = listOf("a.com")
        assertEquals(true, SiteDesktop.onSiteChange(null, "a.com", remembered))
        assertEquals(true, SiteDesktop.onSiteChange("b.com", "a.com", remembered))
        // Within the site the tab's own switch holds.
        assertNull(SiteDesktop.onSiteChange("a.com", "a.com", remembered))
        // Leaving a remembered site goes back to mobile; between other sites nothing changes.
        assertEquals(false, SiteDesktop.onSiteChange("a.com", "b.com", remembered))
        assertNull(SiteDesktop.onSiteChange("b.com", "c.com", remembered))
        assertNull(SiteDesktop.onSiteChange(null, "c.com", remembered))
        assertNull(SiteDesktop.onSiteChange("a.com", null, remembered))
    }

    @Test fun rememberingAndForgetting() {
        assertEquals(listOf("b.com", "a.com"), SiteDesktop.with(listOf("a.com", "b.com"), "a.com", true))
        assertEquals(listOf("b.com"), SiteDesktop.with(listOf("a.com", "b.com"), "a.com", false))
        val full = (1..SiteDesktop.MAX_SITES).map { "s$it.com" }
        val next = SiteDesktop.with(full, "new.com", true)
        assertEquals(SiteDesktop.MAX_SITES, next.size)
        assertEquals("new.com", next.last())
        assertTrue("s1.com" !in next)
    }

    @Test fun settingsStoreCleanSiteKeys() {
        val s = SettingsCodec.sanitize(AppSettings(desktopSites = listOf("www.A.com", "a.com", "https://m.b.com/x", "nonsense host")))
        assertEquals(listOf("a.com", "b.com"), s.desktopSites)
        // Settings written before the field existed have none.
        assertEquals(emptyList<String>(), SettingsCodec.decode("{}")!!.desktopSites)
    }
}
