package com.voluene.monobrowser.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpsOnlyTest {
    @Test fun httpIsUpgradedKeepingPathQueryAndFragment() {
        assertEquals("https://example.com/a/b?q=1#x", HttpsOnly.upgrade("http://example.com/a/b?q=1#x", emptySet()))
        assertEquals("https://example.com", HttpsOnly.upgrade("http://example.com", emptySet()))
        assertEquals("https://Example.com/", HttpsOnly.upgrade("HTTP://Example.com/", emptySet()))
    }

    @Test fun port80IsDroppedOtherPortsStay() {
        assertEquals("https://example.com/x", HttpsOnly.upgrade("http://example.com:80/x", emptySet()))
        assertNull(HttpsOnly.upgrade("http://example.com:8080/x", emptySet()))
    }

    @Test fun httpsAndOtherSchemesAreLeftAlone() {
        assertNull(HttpsOnly.upgrade("https://example.com/", emptySet()))
        assertNull(HttpsOnly.upgrade("ftp://example.com/", emptySet()))
        assertNull(HttpsOnly.upgrade("about:blank", emptySet()))
        assertNull(HttpsOnly.upgrade("data:text/html,hi", emptySet()))
    }

    @Test fun localHostsAreNeverUpgraded() {
        listOf(
            "http://localhost/", "http://127.0.0.1:80/", "http://10.0.2.2/", "http://192.168.1.1/", "http://172.20.3.4/",
            "http://169.254.0.1/", "http://router/", "http://printer.local/", "http://[::1]/", "http://nas.lan/",
        ).forEach { assertNull(it, HttpsOnly.upgrade(it, emptySet())) }
        // Public addresses and the 172.x outside 16-31 are.
        assertEquals("https://8.8.8.8/", HttpsOnly.upgrade("http://8.8.8.8/", emptySet()))
        assertEquals("https://172.32.0.1/", HttpsOnly.upgrade("http://172.32.0.1/", emptySet()))
        assertFalse(HttpsOnly.isLocal("fcbarcelona.com"))
    }

    @Test fun sessionExceptionIsPerHostWithoutWww() {
        val key = HttpsOnly.exceptionKey("http://www.old.example/page")!!
        assertEquals("old.example", key)
        val exceptions = setOf(key)
        assertNull(HttpsOnly.upgrade("http://old.example/x", exceptions))
        assertNull(HttpsOnly.upgrade("http://www.old.example/y", exceptions))
        // Subdomains are covered too (sites that hop to random subdomains); the parent and look-alikes are not.
        assertNull(HttpsOnly.upgrade("http://x7f3.old.example/", exceptions))
        assertEquals("https://notold.example/", HttpsOnly.upgrade("http://notold.example/", exceptions))
        assertEquals("https://example.org/", HttpsOnly.upgrade("http://example.org/", setOf("cdn.example.org")))
    }

    @Test fun downgradeRedirectIsRecognised() {
        assertTrue(HttpsOnly.isDowngradeOf("http://example.com/", "https://example.com/start"))
        assertTrue(HttpsOnly.isDowngradeOf("http://www.example.com/", "https://example.com/"))
        assertFalse(HttpsOnly.isDowngradeOf("http://other.com/", "https://example.com/"))
        assertFalse(HttpsOnly.isDowngradeOf("https://example.com/", "https://example.com/"))
    }

    @Test fun wwwIsNotStrippedDownToATldOrPublicSuffix() {
        assertEquals("www.com", HttpsOnly.exceptionKey("http://www.com/"))
        assertEquals("www.co.uk", HttpsOnly.exceptionKey("http://www.co.uk/"))
        assertEquals("www.github.io", HttpsOnly.exceptionKey("http://www.github.io/"))
        assertEquals("example.co.uk", HttpsOnly.exceptionKey("http://www.example.co.uk/"))
        // An exception for www.com covers www.com (and its own subdomains), never every .com site.
        val exceptions = setOf(HttpsOnly.exceptionKey("http://www.com/")!!)
        assertNull(HttpsOnly.upgrade("http://www.com/", exceptions))
        assertEquals("https://bank.com/", HttpsOnly.upgrade("http://bank.com/", exceptions))
        assertEquals("https://bank.co.uk/", HttpsOnly.upgrade("http://bank.co.uk/", setOf(HttpsOnly.exceptionKey("http://www.co.uk/")!!)))
    }

    @Test fun publicSuffixExceptionsAreExactHostOnly() {
        // A TLD never widens.
        assertFalse(HttpsOnly.isExcepted("bank.com", setOf("com")))
        assertFalse(HttpsOnly.isExcepted("example.pl", setOf("pl")))
        // Listed multi-label suffixes match only themselves.
        assertTrue(HttpsOnly.isExcepted("co.uk", setOf("co.uk")))
        assertFalse(HttpsOnly.isExcepted("evil.co.uk", setOf("co.uk")))
        assertTrue(HttpsOnly.isExcepted("github.io", setOf("github.io")))
        assertFalse(HttpsOnly.isExcepted("someone.github.io", setOf("github.io")))
        assertFalse(HttpsOnly.isExcepted("app.vercel.app", setOf("vercel.app")))
        assertFalse(HttpsOnly.isExcepted("shop.com.pl", setOf("com.pl")))
        // A registrable domain under a suffix widens to its own subdomains only.
        val uk = setOf(HttpsOnly.exceptionKey("http://example.co.uk/")!!)
        assertTrue(HttpsOnly.isExcepted("example.co.uk", uk))
        assertTrue(HttpsOnly.isExcepted("cdn.example.co.uk", uk))
        assertFalse(HttpsOnly.isExcepted("evil.co.uk", uk))
        assertTrue(HttpsOnly.isExcepted("someone.github.io", setOf("someone.github.io")))
        assertTrue(HttpsOnly.isExcepted("a.someone.github.io", setOf("someone.github.io")))
        assertFalse(HttpsOnly.isExcepted("other.github.io", setOf("someone.github.io")))
    }

    @Test fun ordinarySiteExceptionStillCoversRandomSubdomains() {
        val neverssl = setOf(HttpsOnly.exceptionKey("http://neverssl.com/")!!)
        assertEquals(setOf("neverssl.com"), neverssl)
        assertNull(HttpsOnly.upgrade("http://neverssl.com/", neverssl))
        assertNull(HttpsOnly.upgrade("http://www.neverssl.com/", neverssl))
        assertNull(HttpsOnly.upgrade("http://ab12cd.neverssl.com/online", neverssl))
        assertEquals("https://notneverssl.com/", HttpsOnly.upgrade("http://notneverssl.com/", neverssl))
        assertEquals("https://example.com/", HttpsOnly.upgrade("http://example.com/", neverssl))
    }

    @Test fun ipExceptionsDoNotWiden() {
        assertFalse(HttpsOnly.widens("8.8.8.8"))
        assertFalse(HttpsOnly.isExcepted("1.8.8.8.8", setOf("8.8.8.8")))
        assertTrue(HttpsOnly.isExcepted("8.8.8.8", setOf("8.8.8.8")))
    }
}
