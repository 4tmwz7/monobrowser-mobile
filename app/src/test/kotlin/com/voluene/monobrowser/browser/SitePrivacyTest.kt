package com.voluene.monobrowser.browser

import com.voluene.monobrowser.adblock.PrivateSiteOverrides
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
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

    /** a.test may use cookies of other sites, b.test may not. */
    private val on = HashMap<String, Boolean>()
    private val gate = CookieGate<String> { view, allowed -> on[view] = allowed }
    private fun allowed(url: String?) = SiteKey.ofUrl(url) == "a.test"
    private fun navigate(url: String) = gate.navigate("v", url, null, ::allowed)
    private fun commit(url: String) = gate.commit("v", url, allowed(url))

    @Test fun theTargetHasItsSwitchFromTheStart() {
        commit("https://b.test/")
        assertNotNull(navigate("https://www.a.test/"))
        assertEquals(true, on["v"]) // its first requests come before the commit is reported
        commit("https://www.a.test/")
        assertEquals(true, on["v"])
        assertFalse(gate.ended("v", "https://www.a.test/")) // the page is there: its end changes nothing
        assertNotNull(navigate("https://b.test/"))
        assertEquals(false, on["v"])
    }

    @Test fun aNavigationThatNeverBecomesAPageIsNoticed() {
        commit("https://b.test/")
        val first = navigate("https://a.test/nocontent")!!
        assertFalse(gate.ended("v", "https://b.test/")) // the page on screen finished loading
        assertTrue(gate.ended("v", "https://a.test/nocontent"))
        assertTrue(gate.expired("v", first))
        gate.reset("v", allowed(gate.current("v", null)))
        assertEquals(false, on["v"])
        assertFalse(gate.ended("v", "https://a.test/nocontent"))
        assertFalse(gate.expired("v", first))

        // Another one took its place: the old one's time does not count.
        val second = navigate("https://a.test/1")!!
        val third = navigate("https://a.test/1")!!
        assertFalse(gate.expired("v", second))
        assertTrue(gate.expired("v", third))
        gate.forget("v")
        assertFalse(gate.expired("v", third))
    }

    @Test fun nothingIsAwaitedWhenTheSwitchStays() {
        assertNull(navigate("https://a.test/")) // a new view, nothing on screen
        assertEquals(true, on["v"])
        commit("https://a.test/")
        assertNull(navigate("https://a.test/next"))
        commit("https://b.test/")
        assertNull(navigate("https://c.test/"))
        assertEquals(false, on["v"])
    }

    @Test fun shortcutNamesAndIds() {
        assertEquals("News", HomeShortcut.defaultLabel("  News ", "https://a.test/"))
        assertEquals("a.test", HomeShortcut.defaultLabel(" ", "https://www.a.test/x"))
        assertEquals(60, HomeShortcut.defaultLabel("x".repeat(200), "https://a.test/").length)
        assertEquals(HomeShortcut.id("https://a.test/"), HomeShortcut.id("https://a.test/"))
        assertNotEquals(HomeShortcut.id("https://a.test/"), HomeShortcut.id("https://a.test/b"))
    }
}
