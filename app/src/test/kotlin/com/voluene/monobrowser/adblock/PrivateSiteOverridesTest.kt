package com.voluene.monobrowser.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivateSiteOverridesTest {
    @Test fun startsEmpty() {
        val o = PrivateSiteOverrides()
        assertTrue(o.isEmpty)
        assertNull(o.adblockFor("example.com"))
        assertNull(o.fingerprintFor("example.com"))
    }

    @Test fun adblockOverrideAppliesToTheHostAndItsSubdomains() {
        val o = PrivateSiteOverrides()
        assertTrue(o.setAdblock("https://www.example.com/page?x=1", false))
        assertEquals(false, o.adblockFor("example.com"))
        assertEquals(false, o.adblockFor("https://news.example.com/a"))
        assertNull(o.adblockFor("other.com"))
        assertNull(o.adblockFor("notexample.com"))
    }

    @Test fun theMoreSpecificHostWins() {
        val o = PrivateSiteOverrides()
        o.setAdblock("example.com", false)
        o.setAdblock("news.example.com", true)
        assertEquals(true, o.adblockFor("news.example.com"))
        assertEquals(true, o.adblockFor("https://a.news.example.com/"))
        assertEquals(false, o.adblockFor("shop.example.com"))
    }

    @Test fun invalidHostIsRejected() {
        val o = PrivateSiteOverrides()
        assertFalse(o.setAdblock("not a host", false))
        assertFalse(o.setAdblock(null, false))
        assertTrue(o.isEmpty)
    }

    @Test fun clearAdblockForgetsTheHostAndItsParents() {
        val o = PrivateSiteOverrides()
        o.setAdblock("example.com", false)
        o.setAdblock("news.example.com", true)
        o.setAdblock("other.org", false)
        o.clearAdblock("https://news.example.com/")
        assertNull(o.adblockFor("news.example.com"))
        assertNull(o.adblockFor("example.com"))
        assertEquals(false, o.adblockFor("other.org"))
    }

    @Test fun fingerprintOverrideIsPerSite() {
        val o = PrivateSiteOverrides()
        o.setFingerprint("example.com", false)
        assertEquals(false, o.fingerprintFor("example.com"))
        assertNull(o.fingerprintFor("other.com"))
        o.setFingerprint("example.com", true)
        assertEquals(true, o.fingerprintFor("example.com"))
        o.clearFingerprint("example.com")
        assertNull(o.fingerprintFor("example.com"))
    }

    @Test fun hasAnyForSeesBothKinds() {
        val o = PrivateSiteOverrides()
        assertFalse(o.hasAnyFor("https://example.com/", "example.com"))
        o.setFingerprint("example.com", false)
        assertTrue(o.hasAnyFor("https://example.com/", "example.com"))
        o.clear()
        o.setAdblock("example.com", false)
        assertTrue(o.hasAnyFor("https://sub.example.com/", "example.com"))
        assertFalse(o.hasAnyFor("https://other.com/", "other.com"))
    }

    @Test fun clearDropsEverythingWhenThePrivateSessionEnds() {
        val o = PrivateSiteOverrides()
        o.setAdblock("example.com", false)
        o.setFingerprint("example.com", false)
        o.clear()
        assertTrue(o.isEmpty)
        assertNull(o.adblockFor("example.com"))
        assertNull(o.fingerprintFor("example.com"))
        assertTrue(o.adblock.value.isEmpty())
        assertTrue(o.fingerprint.value.isEmpty())
    }

    @Test fun lookupWorksOnAPlainMap() {
        val map = mapOf("example.com" to false)
        assertEquals(false, PrivateSiteOverrides.lookup("https://www.example.com/x", map))
        assertNull(PrivateSiteOverrides.lookup("other.com", map))
        assertNull(PrivateSiteOverrides.lookup(null, map))
    }

    @Test
    fun `a repeated question sees a switch changed in between`() {
        val overrides = PrivateSiteOverrides()
        val page = "https://news.a.com/x"
        overrides.setAdblock("a.com", false)
        assertEquals(false, overrides.adblockFor(page))
        assertEquals(false, overrides.adblockFor(page))
        overrides.setAdblock("a.com", true)
        assertEquals(true, overrides.adblockFor(page))
        overrides.clear()
        assertEquals(null, overrides.adblockFor(page))
    }
}
