package com.voluene.monobrowser.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServiceWorkerBlockerTest {
    @Test fun theSourceIsTheReferrerThenTheOrigin() {
        assertEquals("https://a.example/sw.js", ServiceWorkerBlocker.sourceOf(mapOf("referer" to "https://a.example/sw.js", "Origin" to "https://b.example")))
        assertEquals("https://b.example", ServiceWorkerBlocker.sourceOf(mapOf("Origin" to "https://b.example")))
        assertNull(ServiceWorkerBlocker.sourceOf(mapOf("Origin" to "null")))
        assertNull(ServiceWorkerBlocker.sourceOf(emptyMap()))
    }

    @Test fun onlyANewEntryOfTheBackListIsAVisit() {
        assertTrue(HistoryRecorder.isNewEntry(recorded = 3, now = 4))
        assertTrue(HistoryRecorder.isNewEntry(recorded = 3, now = 2)) // back to the page before
        assertFalse(HistoryRecorder.isNewEntry(recorded = 3, now = 3)) // the page rewrote its own address
        assertTrue(HistoryRecorder.isNewEntry(recorded = 49, now = 49)) // a full list
        assertFalse(HistoryRecorder.isNewEntry(recorded = null, now = -1)) // no WebView
    }
}
