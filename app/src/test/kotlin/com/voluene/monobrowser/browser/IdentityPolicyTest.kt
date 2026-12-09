package com.voluene.monobrowser.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IdentityPolicyTest {
    private val r = IdentityResolver()
    private fun decide(
        url: String, current: String? = null, enabled: Boolean = true, supported: Boolean = true, isPrivate: Boolean = false,
        method: String = "GET", exempt: Boolean = false,
    ) = IdentityPolicy.decide(enabled, supported, isPrivate, current, url, r, method, exempt)

    @Test fun crossSiteNavigationSwapsToTheTargetProfile() {
        val d = decide("https://example.org/", current = ProfileNames.forIdentity("example.com"))
        assertEquals(IdentityDecision.Swap(ProfileNames.forIdentity("example.org"), "example.org"), d)
    }

    @Test fun sameSiteAndSameGroupNeverSwap() {
        val cur = ProfileNames.forIdentity(r.identityOf("example.com"))
        assertEquals(IdentityDecision.Stay, decide("https://sub.example.com/x", current = cur))
        val google = ProfileNames.forIdentity(r.identityOf("google.com"))
        assertEquals(IdentityDecision.Stay, decide("https://www.youtube.com/", current = google))
        assertEquals(IdentityDecision.Stay, decide("https://mail.google.pl/", current = google))
    }

    @Test fun defaultProfileTabSwapsOnFirstWebPage() {
        assertTrue(decide("https://example.com/", current = null) is IdentityDecision.Swap)
    }

    @Test fun nothingSwapsWhenOffUnsupportedPrivateOrExempt() {
        assertEquals(IdentityDecision.Stay, decide("https://example.org/", enabled = false))
        assertEquals(IdentityDecision.Stay, decide("https://example.org/", supported = false))
        assertEquals(IdentityDecision.Stay, decide("https://example.org/", isPrivate = true))
        assertEquals(IdentityDecision.Stay, decide("https://example.org/", exempt = true))
    }

    @Test fun postRequestsAndNonWebSchemesStay() {
        assertEquals(IdentityDecision.Stay, decide("https://example.org/login", method = "POST"))
        assertTrue(decide("https://example.org/", method = "get") is IdentityDecision.Swap)
        for (u in listOf("about:blank", "data:text/html,x", "javascript:void(0)", "blob:https://a.com/1", "file:///a.html")) {
            assertEquals(u, IdentityDecision.Stay, decide(u, current = ProfileNames.forIdentity("example.com")))
        }
    }

    @Test fun profileForNewWebViews() {
        assertEquals(ProfileNames.forIdentity("example.com"), IdentityPolicy.profileFor(true, true, false, "https://www.example.com/", r))
        assertNull(IdentityPolicy.profileFor(true, true, false, "about:blank", r))
        assertNull(IdentityPolicy.profileFor(true, true, false, null, r))
        assertNull(IdentityPolicy.profileFor(false, true, false, "https://example.com/", r))
        assertNull(IdentityPolicy.profileFor(true, false, false, "https://example.com/", r))
        assertNull(IdentityPolicy.profileFor(true, true, true, "https://example.com/", r))
    }
}

class TabSegmentsTest {
    private fun seg(n: String, profile: String? = "p$n", cut: Int? = null) = TabSegments.Segment(n, profile, "https://$n.com/", n, cut)

    @Test fun startsEmpty() {
        val s = TabSegments<String>()
        assertTrue(s.isEmpty)
        assertFalse(s.canGoBack(false))
        assertFalse(s.canGoForward(false, 0))
        assertTrue(s.canGoBack(true))
        assertTrue(s.canGoForward(true, 0))
    }

    @Test fun backAndForwardWalkTheChain() {
        val s = TabSegments<String>()
        s.navigatedAway(seg("a"), webViewIndex = 2) // a -> b
        s.navigatedAway(seg("b"), webViewIndex = 0) // b -> c
        assertEquals(listOf("a", "b"), s.back.map { it.payload })
        assertTrue(s.canGoBack(false))
        val toB = s.crossBack(seg("c"))
        assertEquals("b", toB?.payload)
        assertEquals(listOf("c"), s.forward.map { it.payload })
        val toA = s.crossBack(seg("b"))
        assertEquals("a", toA?.payload)
        assertEquals(listOf("b", "c"), s.forward.map { it.payload })
        assertNull(s.crossBack(seg("a")))
        assertEquals("b", s.crossForward(seg("a"))?.payload)
        assertEquals(listOf("a"), s.back.map { it.payload })
        assertEquals("c", s.crossForward(seg("b"))?.payload)
        assertNull(s.crossForward(seg("c")))
        assertEquals(listOf("a", "b"), s.back.map { it.payload })
    }

    @Test fun skippingSeveralSegmentsKeepsThemInOrder() {
        val s = TabSegments<String>()
        s.navigatedAway(seg("a"), 0); s.navigatedAway(seg("b"), 0); s.navigatedAway(seg("c"), 0) // live: d
        assertEquals("a", s.crossBack(seg("d"), count = 3)?.payload)
        assertEquals(listOf("b", "c", "d"), s.forward.map { it.payload })
        assertEquals("c", s.peekForward(2)?.payload)
        assertEquals("d", s.crossForward(seg("a"), count = 3)?.payload)
        assertEquals(listOf("a", "b", "c"), s.back.map { it.payload })
        assertNull(s.peekBack(4))
        assertNull(s.peekBack(0))
    }

    @Test fun newNavigationDropsTheForwardSide() {
        val s = TabSegments<String>()
        s.navigatedAway(seg("a"), 0)
        s.crossBack(seg("b"))
        assertTrue(s.hasForward)
        s.navigatedAway(seg("a"), 1) // leaving a for somewhere new
        assertFalse(s.hasForward)
        assertNull(s.liveCut)
        s.crossBack(seg("x"))
        s.newNavigationInLive()
        assertFalse(s.hasForward)
    }

    @Test fun cutLimitsForwardInsideALiveWebView() {
        val s = TabSegments<String>()
        s.navigatedAway(seg("a"), webViewIndex = 1) // left a on its second entry via a new navigation
        s.crossBack(seg("b"))
        assertEquals(1, s.liveCut)
        assertTrue(s.canGoForward(true, 0)) // entries of the live WebView before the cut
        assertTrue(s.hasForward) // and the segment ahead
        assertEquals("b", s.crossForward(seg("a"))?.payload)
        assertNull(s.liveCut)
        assertFalse(s.canGoForward(false, 0)) // nothing ahead any more
    }

    @Test fun eachSideIsTrimmedAndProfilesAreListed() {
        val s = TabSegments<String>(maxPerSide = 3)
        for (i in 1..6) s.navigatedAway(seg("s$i"), 0)
        assertEquals(listOf("s4", "s5", "s6"), s.back.map { it.payload })
        assertEquals(setOf("ps4", "ps5", "ps6"), s.profiles())
        s.clear()
        assertTrue(s.isEmpty)
        assertTrue(s.profiles().isEmpty())
    }
}

class IdentityLruTest {
    private val day = IdentityLru.DAY_MS
    private fun e(name: String, daysAgo: Long, now: Long = 100 * day) = IdentityEntry(name, name, now - daysAgo * day)

    @Test fun unusedForTooLongAreDeleted() {
        val now = 100 * day
        val v = IdentityLru.victims(listOf(e("old", 40), e("new", 1)), now, maxCount = 24, keepDays = 30, inUse = emptySet())
        assertEquals(listOf("old"), v)
    }

    @Test fun overTheLimitTheLeastRecentlyUsedGoFirst() {
        val now = 100 * day
        val list = listOf(e("a", 5), e("b", 1), e("c", 3), e("d", 2))
        assertEquals(listOf("a", "c"), IdentityLru.victims(list, now, maxCount = 2, keepDays = 0, inUse = emptySet()))
    }

    @Test fun inUseProfilesAreNeverVictimsEvenOverTheLimit() {
        val now = 100 * day
        val list = listOf(e("a", 90), e("b", 1), e("c", 3))
        assertEquals(listOf("c"), IdentityLru.victims(list, now, maxCount = 2, keepDays = 30, inUse = setOf("a")))
        assertEquals(emptyList<String>(), IdentityLru.victims(list, now, maxCount = 1, keepDays = 30, inUse = setOf("a", "b", "c")))
    }

    @Test fun expiredProfilesCountTowardTheLimitOnlyOnce() {
        val now = 100 * day
        val list = listOf(e("old", 50), e("a", 1), e("b", 2), e("c", 3))
        // old expires; 3 remain, limit 3: nothing else goes
        assertEquals(listOf("old"), IdentityLru.victims(list, now, maxCount = 3, keepDays = 30, inUse = emptySet()))
    }

    @Test fun zeroMeansNoLimit() {
        val now = 100 * day
        val list = listOf(e("a", 999), e("b", 1))
        assertEquals(emptyList<String>(), IdentityLru.victims(list, now, maxCount = 0, keepDays = 0, inUse = emptySet()))
    }

    @Test fun storeRecordsTouchesWithoutWritingPerPage() {
        val d0 = IdentityData()
        val d1 = d0.touched("s_0123456789abcdef", "a.com", now = 1_000)
        assertEquals(1, d1.profiles.size)
        assertTrue(d1 === d1.touched("s_0123456789abcdef", "a.com", now = 1_000 + 60_000)) // too soon: untouched
        val d2 = d1.touched("s_0123456789abcdef", "a.com", now = 1_000 + IdentityData.TOUCH_MIN_MS + 1)
        assertEquals(1_000 + IdentityData.TOUCH_MIN_MS + 1, d2.profiles.single().last)
        assertEquals(emptyList<IdentityRecord>(), d2.without(listOf("s_0123456789abcdef")).profiles)
    }

    @Test fun storeAdoptsLostProfilesAndForgetsGoneOnes() {
        val a = ProfileNames.forIdentity("a.com")
        val b = ProfileNames.forIdentity("b.com")
        val adopted = IdentityData().adopting(listOf(a, "Default", "private"), now = 5)
        assertEquals(listOf(a), adopted.profiles.map { it.name })
        val kept = adopted.touched(b, "b.com", 6).keeping(listOf(b))
        assertEquals(listOf(b), kept.profiles.map { it.name })
    }

    @Test fun storeCodecRoundTripsAndDropsForeignNames() {
        val data = IdentityData(listOf(IdentityRecord(ProfileNames.forIdentity("a.com"), "a.com", 7), IdentityRecord("Default", "x", 1)))
        val decoded = IdentityCodec.decode(IdentityCodec.encode(data))!!
        assertEquals(listOf(ProfileNames.forIdentity("a.com")), decoded.profiles.map { it.name })
        assertNull(IdentityCodec.decode("not json"))
    }
}
