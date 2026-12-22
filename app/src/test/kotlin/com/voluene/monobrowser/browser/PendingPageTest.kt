package com.voluene.monobrowser.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PendingPageTest {
    private val page = PendingPage("https://new.example/article?id=1", atMs = 1_000L)

    @Test
    fun `a request referred by the new page belongs to it before the page has started`() {
        assertEquals("https://new.example/article?id=1", page.sourceFor(mapOf("referer" to "https://new.example/"), 1_050L))
    }

    @Test
    fun `requests of the old page and requests without a referrer keep the old page`() {
        assertNull(page.sourceFor(mapOf("Referer" to "https://old.example/"), 1_050L))
        assertNull(page.sourceFor(emptyMap(), 1_050L))
    }

    @Test
    fun `a navigation that never became a page is forgotten`() {
        assertNull(page.sourceFor(mapOf("Referer" to "https://new.example/"), 1_000L + PendingPage.MAX_AGE_MS + 1))
    }
}
