package com.voluene.monobrowser.browser

import com.voluene.monobrowser.browser.FaviconPolicy.Entry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class FaviconPolicyTest {
    @Test fun fileNameIsAPlainHostOrNothing() {
        assertEquals("example.com.png", FaviconPolicy.fileName("example.com"))
        assertEquals("news.example-site.co.uk.png", FaviconPolicy.fileName(" News.Example-Site.co.uk "))
        assertNull(FaviconPolicy.fileName(""))
        assertNull(FaviconPolicy.fileName("../etc/passwd"))
        assertNull(FaviconPolicy.fileName("a/b"))
        assertNull(FaviconPolicy.fileName("a..b"))
        assertNull(FaviconPolicy.fileName(".hidden"))
        assertNull(FaviconPolicy.fileName("exa mple.com"))
        assertNull(FaviconPolicy.fileName("a".repeat(201)))
    }

    @Test fun scaledSizeShrinksButNeverEnlarges() {
        assertEquals(16 to 16, FaviconPolicy.scaledSize(16, 16))
        assertEquals(96 to 96, FaviconPolicy.scaledSize(96, 96))
        assertEquals(96 to 96, FaviconPolicy.scaledSize(512, 512))
        assertEquals(96 to 48, FaviconPolicy.scaledSize(400, 200))
        assertEquals(1 to 96, FaviconPolicy.scaledSize(1, 960))
        assertEquals(0 to 0, FaviconPolicy.scaledSize(0, 10))
    }

    @Test fun pruneDropsTheOldestBeyondTheLimit() {
        val files = (1..5).map { Entry("f$it.png", it * 100L) }.shuffled()
        assertEquals(emptyList<String>(), FaviconPolicy.toPrune(files, 5))
        assertEquals(listOf("f1.png", "f2.png"), FaviconPolicy.toPrune(files, 3))
        assertEquals(5, FaviconPolicy.toPrune(files, 0).size)
    }

    @Test fun freshnessWindow() {
        val now = 10L * FaviconPolicy.REFRESH_MS
        assertTrue(FaviconPolicy.isFresh(now - 1000, now))
        assertFalse(FaviconPolicy.isFresh(now - FaviconPolicy.REFRESH_MS - 1, now))
        assertFalse(FaviconPolicy.isFresh(0, now))
    }

    @Test fun replaceOnlyIfLarger() {
        val now = 10L * FaviconPolicy.REFRESH_MS
        val fresh = now - 1000
        val stale = now - FaviconPolicy.REFRESH_MS - 1
        assertTrue(FaviconPolicy.shouldReplace(16, storedSize = 0, storedModified = 0, now = now))
        assertTrue(FaviconPolicy.shouldReplace(96, storedSize = 16, storedModified = fresh, now = now))
        assertFalse(FaviconPolicy.shouldReplace(16, storedSize = 96, storedModified = fresh, now = now))
        assertFalse(FaviconPolicy.shouldReplace(16, storedSize = 96, storedModified = stale, now = now))
        assertFalse(FaviconPolicy.shouldReplace(32, storedSize = 32, storedModified = fresh, now = now))
        assertTrue(FaviconPolicy.shouldReplace(32, storedSize = 32, storedModified = stale, now = now))
        assertFalse(FaviconPolicy.shouldReplace(0, storedSize = 0, storedModified = 0, now = now))
    }

    @Test fun sampleSizeNeverGoesBelowTheStoredSize() {
        assertEquals(1, FaviconPolicy.sampleSize(16))
        assertEquals(1, FaviconPolicy.sampleSize(180))
        assertEquals(2, FaviconPolicy.sampleSize(192))
        assertEquals(4, FaviconPolicy.sampleSize(512))
    }

    @Test fun aNoteOfAnOlderVersionDoesNotBlockTheFirstSharperFetch() {
        val dir = createTempDirectory("favicons").toFile()
        try {
            // Left by the version that skipped SVG: written a moment ago.
            val old = File(dir, "example.com.try").apply { writeText("") }
            val store = FaviconStore(dir)
            assertTrue(store.fetchDue("example.com"))
            assertTrue(store.claimFetch("example.com", store.version.value))
            assertFalse(store.fetchDue("example.com"))
            assertFalse(store.claimFetch("example.com", store.version.value))
            assertTrue(FaviconPolicy.isDeadMarker(old.name, old.lastModified(), System.currentTimeMillis()))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun deadMarkers() {
        val now = 10L * FaviconPolicy.REFRESH_MS
        assertTrue(FaviconPolicy.isDeadMarker("a.com.try", now, now))
        assertFalse(FaviconPolicy.isDeadMarker("a.com.try2", now - 1000, now))
        assertTrue(FaviconPolicy.isDeadMarker("a.com.try2", now - FaviconPolicy.REFRESH_MS - 1, now))
        assertFalse(FaviconPolicy.isDeadMarker("a.com.png", 0, now))
    }

    @Test fun markerNamesAndSharpness() {
        assertEquals("example.com.try2", FaviconPolicy.markerName("example.com"))
        assertNull(FaviconPolicy.markerName("a/b"))
        assertFalse(FaviconPolicy.isSharpEnough(16, 16))
        assertTrue(FaviconPolicy.isSharpEnough(32, 20))
    }
}
