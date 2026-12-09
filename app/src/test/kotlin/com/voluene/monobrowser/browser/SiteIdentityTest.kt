package com.voluene.monobrowser.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class SiteIdentityTest {
    @Test fun siteKeyIsTheRegistrableDomain() {
        assertEquals("example.com", SiteKey.ofUrl("https://www.example.com/a?b=1"))
        assertEquals("example.com", SiteKey.ofUrl("https://a.b.c.example.com:8443/"))
        assertEquals("example.co.uk", SiteKey.ofUrl("https://shop.example.co.uk/"))
        assertEquals("example.com.eg", SiteKey.ofUrl("https://shop.example.com.eg/"))
        assertEquals("example.pl", SiteKey.ofUrl("http://sub.example.pl/x"))
    }

    @Test fun sharedHostingSuffixesAreSitesOfTheirOwn() {
        assertEquals("alice.github.io", SiteKey.ofUrl("https://alice.github.io/"))
        assertNotEquals(SiteKey.ofUrl("https://alice.github.io/"), SiteKey.ofUrl("https://bob.github.io/"))
    }

    @Test fun ipLocalhostAndNonWebUrlsHaveNoSurprises() {
        assertEquals("127.0.0.1", SiteKey.ofUrl("http://127.0.0.1:8080/"))
        assertEquals("localhost", SiteKey.ofUrl("http://localhost/"))
        assertNull(SiteKey.ofUrl("about:blank"))
        assertNull(SiteKey.ofUrl("data:text/html,hi"))
        assertNull(SiteKey.ofUrl("file:///sdcard/a.html"))
        assertNull(SiteKey.ofUrl("javascript:void(0)"))
        assertNull(SiteKey.ofUrl("blob:https://example.com/x"))
        assertNull(SiteKey.ofUrl(null))
    }

    @Test fun inputIsHostOrUrl() {
        assertEquals("example.com", SiteKey.ofInput("  WWW.Example.com "))
        assertEquals("example.com", SiteKey.ofInput("https://m.example.com/path"))
        assertNull(SiteKey.ofInput(""))
        assertNull(SiteKey.ofInput("not a host"))
    }

    @Test fun builtInGroupsShareOneIdentity() {
        val r = IdentityResolver()
        val google = r.identityOf("google.com")
        assertEquals(google, r.identityOf("youtube.com"))
        assertEquals(google, r.identityOf("gmail.com"))
        assertEquals(google, r.identityOf("google.pl")) // brand wildcard
        assertEquals(google, r.identityOf("google.co.uk"))
        assertNotEquals(google, r.identityOf("microsoft.com"))
        assertEquals(r.identityOf("microsoft.com"), r.identityOf("live.com"))
        assertEquals(r.identityOf("apple.com"), r.identityOf("icloud.com"))
        assertEquals("example.org", r.identityOf("example.org"))
    }

    @Test fun wildcardDoesNotMatchOtherBrandsOrSuffixOnlyKeys() {
        assertTrue(IdentityGroups.matches("google.*", "google.de"))
        assertFalse(IdentityGroups.matches("google.*", "notgoogle.de"))
        assertFalse(IdentityGroups.matches("google.*", "google.example.com"))
        assertFalse(IdentityGroups.matches("google.*", "google"))
    }

    @Test fun userLinksJoinSitesAndMergeWithBuiltIn() {
        val r = IdentityResolver(listOf(listOf("a.com", "b.com"), listOf("b.com", "c.com")))
        assertEquals(r.identityOf("a.com"), r.identityOf("c.com"))
        val joinedGoogle = IdentityResolver(listOf(listOf("youtube.com", "mysite.org")))
        assertEquals(joinedGoogle.identityOf("google.com"), joinedGoogle.identityOf("mysite.org"))
        assertEquals(setOf("a.com", "b.com", "c.com"), r.membersOf(r.identityOf("a.com")).toSet())
        assertEquals(listOf("lone.net"), r.membersOf("lone.net"))
    }

    @Test fun identityFollowsTheUrlOnlyForWebPages() {
        val r = IdentityResolver()
        assertEquals(r.identityOf("youtube.com"), r.identityOfUrl("https://www.youtube.com/watch?v=1"))
        assertNull(r.identityOfUrl("about:blank"))
        assertNull(r.profileOfUrl("data:,x"))
        assertEquals(r.profileOfUrl("https://gmail.com/"), r.profileOfUrl("https://accounts.google.com/"))
    }

    @Test fun profileNamesAreStableValidAndDistinct() {
        val a = ProfileNames.forIdentity("example.com")
        assertEquals(a, ProfileNames.forIdentity("example.com"))
        assertNotEquals(a, ProfileNames.forIdentity("example.org"))
        assertTrue(ProfileNames.isSiteProfile(a))
        assertFalse(ProfileNames.isSiteProfile("Default"))
        assertFalse(ProfileNames.isSiteProfile("private"))
        assertFalse(ProfileNames.isSiteProfile("s_xyz"))
        assertEquals(18, a.length)
    }

    @Test fun linkMergesGroupsAndSanitizeDropsJunk() {
        val one = IdentityGroups.link(emptyList(), "a.com", "b.com")
        assertEquals(listOf(listOf("a.com", "b.com")), one)
        val merged = IdentityGroups.link(one, "b.com", "c.com")
        assertEquals(listOf(listOf("a.com", "b.com", "c.com")), merged)
        assertEquals(one, IdentityGroups.link(one, "a.com", "a.com"))
        assertEquals(emptyList<List<String>>(), IdentityGroups.sanitizeLinks(listOf(listOf("a.com"), listOf("a.com", "a.com"), listOf("bad host", "x y"))))
        assertEquals(emptyList<List<String>>(), IdentityGroups.unlink(one, 0))
    }

    @Test fun parseGroupNeedsTwoValidDifferentSites() {
        assertEquals(listOf("a.com", "b.org"), IdentityGroups.parseGroup("a.com, https://www.b.org/x"))
        assertEquals(listOf("a.com", "b.org"), IdentityGroups.parseGroup("a.com b.org\nA.com"))
        assertNull(IdentityGroups.parseGroup("a.com"))
        assertNull(IdentityGroups.parseGroup("a.com, a.com"))
        assertNull(IdentityGroups.parseGroup("a.com, not a host!?/x"))
        assertNull(IdentityGroups.parseGroup(""))
    }
}
