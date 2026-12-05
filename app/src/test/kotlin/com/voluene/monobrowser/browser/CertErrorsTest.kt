package com.voluene.monobrowser.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CertErrorsTest {
    @Test fun keyIsHostWithoutWwwAndLowercaseFingerprint() {
        assertEquals("example.com|abcd", CertExceptions.key("https://www.Example.com/path", "ABCD"))
        assertEquals("example.com|abcd", CertExceptions.key("example.com", "abcd"))
        assertNull(CertExceptions.key("example.com", ""))
    }

    @Test fun exceptionNeedsTheSameHostAndCertificate() {
        val store = CertExceptions()
        assertFalse(store.isAllowed("self-signed.example", "aa"))
        store.allow("self-signed.example", "aa")
        assertTrue(store.isAllowed("self-signed.example", "AA"))
        assertTrue(store.isAllowed("www.self-signed.example", "aa"))
        assertFalse(store.isAllowed("self-signed.example", "bb")) // another certificate asks again
        assertFalse(store.isAllowed("other.example", "aa"))
        assertFalse(store.isAllowed(null, "aa"))
        assertFalse(store.isAllowed("self-signed.example", null))
        assertTrue(store.hasHost("https://self-signed.example/x"))
        store.clear()
        assertFalse(store.isAllowed("self-signed.example", "aa"))
        assertFalse(store.hasHost("self-signed.example"))
    }

    @Test fun notSecureOnlyWhileTheAcceptedCertificateIsServed() {
        val store = CertExceptions()
        assertFalse(store.isBypassed("self-signed.example", "aa"))
        store.allow("self-signed.example", "aa")
        assertTrue(store.isBypassed("self-signed.example", "aa"))
        assertTrue(store.isBypassed("self-signed.example", null)) // unknown certificate: stays "not secure"
        assertFalse(store.isBypassed("self-signed.example", "bb")) // the host now serves a valid certificate
        assertFalse(store.isBypassed("other.example", "aa"))
        assertFalse(store.isBypassed(null, "aa"))
    }

    @Test fun fingerprintIsSha256Hex() {
        // SHA-256 of the empty input.
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", CertExceptions.fingerprint(ByteArray(0)))
    }

    @Test fun problemPicksTheMostImportantError() {
        assertEquals(CertProblem.EXPIRED, CertProblem.from(CertProblem.SSL_EXPIRED))
        assertEquals(CertProblem.NOT_YET_VALID, CertProblem.from(CertProblem.SSL_NOTYETVALID))
        assertEquals(CertProblem.UNTRUSTED, CertProblem.from(CertProblem.SSL_UNTRUSTED))
        assertEquals(CertProblem.DATE_INVALID, CertProblem.from(CertProblem.SSL_DATE_INVALID))
        assertEquals(CertProblem.INVALID, CertProblem.from(CertProblem.SSL_INVALID))
        // Several at once: a wrong host wins over an untrusted issuer, which wins over dates.
        val errors = setOf(CertProblem.SSL_EXPIRED, CertProblem.SSL_UNTRUSTED, CertProblem.SSL_IDMISMATCH)
        assertEquals(CertProblem.WRONG_HOST, CertProblem.from(CertProblem.SSL_EXPIRED) { it in errors })
        assertEquals(CertProblem.UNTRUSTED, CertProblem.from(CertProblem.SSL_EXPIRED) { it in errors - CertProblem.SSL_IDMISMATCH })
    }

    @Test fun interstitialHasBackButtonAndProceedOnlyBehindAdvanced() {
        val html = ErrorPageHtml.interstitial(
            title = "Not private", paragraphs = listOf("<b>bad</b>"), failedUrl = "https://x.example/?a=<1>",
            primaryLabel = "Go back", primaryUrl = ErrorPageHtml.BACK_URL,
            advancedLabel = "Advanced", advancedText = listOf("Careful"),
            secondaryLabel = "Proceed", secondaryUrl = ErrorPageHtml.CERT_PROCEED_URL, language = "en",
        )
        assertTrue(html.contains("href=\"${ErrorPageHtml.BACK_URL}\""))
        val details = html.indexOf("<details>")
        assertTrue(details > 0)
        assertTrue(html.indexOf(ErrorPageHtml.CERT_PROCEED_URL) > details)
        assertFalse(html.contains("<b>bad</b>"))
        assertTrue(html.contains("&lt;b&gt;bad&lt;/b&gt;"))
        assertFalse(html.contains("<script"))
        assertTrue(ErrorPageHtml.isAppLink(ErrorPageHtml.CERT_PROCEED_URL))
        assertTrue(ErrorPageHtml.isAppLink(ErrorPageHtml.HTTP_CONTINUE_URL))
        assertFalse(ErrorPageHtml.isAppLink("https://example.com/"))
    }

    @Test fun dateInvalidIsToldApartByTheCertificatesDates() {
        val now = 1_000_000L
        assertEquals(CertProblem.EXPIRED, CertProblem.refine(CertProblem.DATE_INVALID, 0, now - 1, now))
        assertEquals(CertProblem.NOT_YET_VALID, CertProblem.refine(CertProblem.DATE_INVALID, now + 1, now + 10, now))
        assertEquals(CertProblem.DATE_INVALID, CertProblem.refine(CertProblem.DATE_INVALID, null, null, now))
        // Other problems are never rewritten.
        assertEquals(CertProblem.WRONG_HOST, CertProblem.refine(CertProblem.WRONG_HOST, 0, now - 1, now))
    }
}
