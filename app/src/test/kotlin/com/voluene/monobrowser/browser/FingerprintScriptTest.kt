package com.voluene.monobrowser.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class FingerprintScriptTest {
    private val secret = ByteArray(32) { it.toByte() }

    @Test fun seedIsDeterministicAndFixedLength() {
        val a = FingerprintSeed.derive(secret, "example.com", "session1", false)
        assertEquals(a, FingerprintSeed.derive(secret, "example.com", "session1", false))
        assertEquals(32, a.length)
        assertTrue(FingerprintSeed.isValid(a))
    }

    @Test fun seedChangesWithSiteSessionSecretAndPrivacy() {
        val base = FingerprintSeed.derive(secret, "example.com", "s1", false)
        assertNotEquals(base, FingerprintSeed.derive(secret, "example.org", "s1", false))
        assertNotEquals(base, FingerprintSeed.derive(secret, "example.com", "s2", false))
        assertNotEquals(base, FingerprintSeed.derive(secret, "example.com", "s1", true))
        assertNotEquals(base, FingerprintSeed.derive(ByteArray(32) { 9 }, "example.com", "s1", false))
    }

    @Test fun seedDoesNotLeakTheInputs() {
        val seed = FingerprintSeed.derive(secret, "example.com", "sessionToken", false)
        assertFalse(seed.contains("example"))
        assertFalse(seed.contains("session"))
    }

    @Test fun emptySecretIsRejected() {
        try {
            FingerprintSeed.derive(ByteArray(0), "a.com", "s", false)
            fail("expected an exception")
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test fun seedValidation() {
        assertFalse(FingerprintSeed.isValid(""))
        assertFalse(FingerprintSeed.isValid("0123456789abcdef0123456789abcdeg"))
        assertFalse(FingerprintSeed.isValid("0123456789ABCDEF0123456789ABCDEF"))
        assertFalse(FingerprintSeed.isValid("abc"))
        assertTrue(FingerprintSeed.isValid("0123456789abcdef0123456789abcdef"))
    }

    @Test fun scriptEmbedsTheSeedAndNoPlaceholdersRemain() {
        val seed = FingerprintSeed.derive(secret, "example.com", "s", false)
        val js = FingerprintScript.generate(seed)
        assertTrue(js.contains("'$seed'"))
        assertFalse(Regex("__[A-Z_]+__").containsMatchIn(js))
        assertTrue(js.contains(FingerprintScript.WEBGL_VENDOR))
        assertTrue(js.contains(FingerprintScript.WEBGL_RENDERER))
    }

    @Test fun scriptsDifferOnlyByTheSeed() {
        val a = FingerprintScript.generate("0".repeat(32))
        val b = FingerprintScript.generate("1".repeat(32))
        assertNotEquals(a, b)
        assertEquals(a, b.replace("1".repeat(32), "0".repeat(32)))
    }

    @Test fun scriptCoversEverythingTheFeatureSaysAndKeepsNativeToString() {
        val js = FingerprintScript.generate("a".repeat(32))
        for (needle in listOf(
            "toDataURL", "getImageData", "toBlob", "readPixels", "getParameter", "getChannelData", "getFloatFrequencyData",
            "hardwareConcurrency", "deviceMemory", "screen", "nativeToString", "WeakMap",
        )) assertTrue("missing $needle", js.contains(needle))
        // runs in its own scope and never defines a global
        assertTrue(js.trimStart().startsWith("(function"))
        assertTrue(js.trimEnd().endsWith("})();") || js.trimEnd().endsWith("}());") || js.trimEnd().endsWith(")()"))
    }

    @Test fun scriptStaysSmallEnoughToInjectIntoEveryFrame() {
        assertTrue(FingerprintScript.generate("b".repeat(32)).length < 40_000)
    }

    @Test fun badSeedIsRejected() {
        try {
            FingerprintScript.generate("zz")
            fail("expected an exception")
        } catch (_: IllegalArgumentException) {
        }
    }
}
