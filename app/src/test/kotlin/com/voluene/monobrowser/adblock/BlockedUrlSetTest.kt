package com.voluene.monobrowser.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class BlockedUrlSetTest {
    private val script = ResourceType.SCRIPT
    private val xhr = ResourceType.XHR

    @Test fun aRepeatedUrlCountsOnce() {
        val set = BlockedUrlSet()
        assertFalse(set.contains("https://ads.example/a.json", xhr))
        assertTrue(set.add("https://ads.example/a.json", xhr))
        assertTrue(set.contains("https://ads.example/a.json", xhr))
        repeat(1000) { assertFalse(set.add("https://ads.example/a.json", xhr)) }
        assertTrue(set.add("https://ads.example/b.js", script))
    }

    @Test fun theSameUrlAsAnotherTypeIsAnotherEntry() {
        val set = BlockedUrlSet()
        assertTrue(set.add("https://ads.example/x", script))
        assertFalse(set.contains("https://ads.example/x", xhr)) // the engine's verdict may differ: ask it
        assertTrue(set.add("https://ads.example/x", xhr))
    }

    @Test fun clearStartsANewPageLoad() {
        val set = BlockedUrlSet()
        set.add("https://x.example/1", script)
        set.clear()
        assertFalse(set.contains("https://x.example/1", script))
        assertTrue(set.add("https://x.example/1", script))
    }

    @Test fun capStopsGrowthAndCounting() {
        val set = BlockedUrlSet(cap = 3)
        assertTrue(set.add("u1", script)); assertTrue(set.add("u2", script)); assertTrue(set.add("u3", script))
        assertFalse(set.add("u4", script)) // past the cap: not remembered, not counted
        assertFalse(set.contains("u4", script))
        assertTrue(set.contains("u1", script))
        set.clear()
        assertTrue(set.add("u4", script)) // the next page load has room again
    }

    @Test fun veryLongUrlsAreKeyedShortButStayDistinct() {
        val set = BlockedUrlSet()
        val a = "https://x.example/" + "a".repeat(2000) + "1"
        val b = "https://x.example/" + "a".repeat(2000) + "2"
        assertTrue(set.add(a, script))
        assertTrue(set.contains(a, script))
        assertTrue(set.add(b, script)) // same first 512 chars and length, different tail: not mistaken for a repeat
        assertFalse(set.add(a, script))
        assertTrue(set.key(a, script).length < 600)
        assertNotEquals(set.key(a, script), set.key(b, script))
    }

    @Test fun shortUrlsKeepTheirWholeText() {
        val set = BlockedUrlSet()
        val url = "https://a.example/"
        assertTrue(set.urlKey(url) === url)
        assertTrue(set.key(url, script).endsWith(url))
    }

    @Test fun concurrentThreadsCountEachUrlExactlyOnce() {
        val set = BlockedUrlSet()
        val counted = AtomicInteger()
        val pool = Executors.newFixedThreadPool(8)
        val start = CountDownLatch(1)
        val done = CountDownLatch(8)
        repeat(8) {
            pool.execute {
                start.await()
                for (i in 0 until 500) if (set.add("https://t.example/${i % 100}", script)) counted.incrementAndGet()
                done.countDown()
            }
        }
        start.countDown(); done.await(); pool.shutdown()
        assertEquals(100, counted.get())
    }

    @Test fun cachesBothBlockAndRedirectDecisions() {
        val set = BlockedUrlSet()
        assertEquals(null, set.get("https://ads.example/a.js", script))
        val redirect = BlockDecision.Redirect("application/javascript", "/*noop*/".toByteArray())
        assertTrue(set.record("https://ads.example/a.js", script, redirect))
        assertFalse(set.record("https://ads.example/a.js", script, redirect))
        assertEquals(redirect, set.get("https://ads.example/a.js", script))
        assertTrue(set.record("https://ads.example/b.js", script, BlockDecision.Block))
        assertEquals(BlockDecision.Block, set.get("https://ads.example/b.js", script))
        set.clear()
        assertEquals(null, set.get("https://ads.example/a.js", script))
    }
}
