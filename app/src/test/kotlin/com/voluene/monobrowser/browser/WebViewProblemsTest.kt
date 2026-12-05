package com.voluene.monobrowser.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebViewProblemsTest {
    @Test fun missingOnlyWhenTheProviderIsReallyAbsent() {
        assertTrue(WebViewProblems.isMissing(providerFound = false, providerEnabled = true, causes = emptyList()))
        assertTrue(WebViewProblems.isMissing(providerFound = true, providerEnabled = false, causes = emptyList()))
        assertTrue(
            WebViewProblems.isMissing(
                true, true, listOf("android.util.AndroidRuntimeException", "android.webkit.WebViewFactory\$MissingWebViewPackageException"),
            ),
        )
        // Provider installed and enabled, creation failed anyway (out of memory, an update in progress): retry.
        assertFalse(WebViewProblems.isMissing(true, true, listOf("java.lang.OutOfMemoryError")))
    }

    @Test fun causeNamesFollowTheChainAndStopOnLoops() {
        val root = IllegalStateException("root")
        val top = RuntimeException("top", root)
        assertEquals(listOf("java.lang.RuntimeException", "java.lang.IllegalStateException"), WebViewProblems.causeNames(top))
        assertEquals(emptyList<String>(), WebViewProblems.causeNames(null))
        val looping = object : RuntimeException("loop") {
            override val cause: Throwable get() = this
        }
        assertEquals(1, WebViewProblems.causeNames(looping).size)
    }
}
