package com.voluene.monobrowser.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FaviconCandidatesTest {
    private val page = "https://example.com/wiki/Page"
    private fun link(path: String, rel: String = "icon", sizes: String = "", type: String = "") =
        IconLink("https://example.com/$path", rel, sizes, type)

    private fun rank(vararg links: IconLink) = FaviconCandidates.rank(links.toList(), page).map { it.removePrefix("https://example.com/") }

    @Test fun declaredSizeTakesTheLargestAndGuessesWithoutOne() {
        assertEquals(48, FaviconCandidates.sizeOf(link("a.ico", sizes = "16x16 32x32 48X48")))
        assertEquals(180, FaviconCandidates.sizeOf(link("a.png", rel = "apple-touch-icon")))
        assertEquals(32, FaviconCandidates.sizeOf(link("a.ico", rel = "shortcut icon")))
        assertEquals(32, FaviconCandidates.sizeOf(link("a.png", sizes = "any")))
    }

    @Test fun theSharpestStorableIconFirstAndAmongEqualsTheSmallest() {
        assertEquals(
            listOf("96.png", "touch.png", "64.png"),
            rank(link("16.png", sizes = "16x16"), link("64.png", sizes = "64x64"), link("touch.png", rel = "apple-touch-icon"), link("96.png", sizes = "96x96")),
        )
    }

    @Test fun svgAndNonHttpsAreSkipped() {
        assertEquals(
            listOf("touch.png"),
            rank(
                link("v.svg", sizes = "any"),
                link("v", type = "image/svg+xml", sizes = "512x512"),
                IconLink("http://example.com/plain.png", "icon", "192x192"),
                IconLink("data:image/png;base64,AA", "icon", "192x192"),
                link("touch.png", rel = "apple-touch-icon-precomposed"),
            ),
        )
    }

    @Test fun theDefaultAppleIconOnlyWhenNothingBigIsDeclared() {
        assertEquals(listOf("apple-touch-icon.png"), rank())
        assertEquals(listOf("apple-touch-icon.png", "32.png", "16.png"), rank(link("16.png", sizes = "16x16"), link("32.png", sizes = "32x32")))
        assertEquals(listOf("big.png"), rank(link("big.png", sizes = "48x48")))
        assertEquals(listOf("https://example.com:8443/apple-touch-icon.png"), FaviconCandidates.rank(emptyList(), "https://example.com:8443/x"))
        assertEquals(listOf("https://example.com/apple-touch-icon.png"), FaviconCandidates.rank(emptyList(), "http://example.com:8080/x"))
    }

    @Test fun parsesTheProbeAnswer() {
        val probe = FaviconCandidates.parse("""["https://example.com/",[["https://example.com/i.png","icon","32x32",""]]]""")!!
        assertEquals("https://example.com/", probe.pageUrl)
        assertEquals(listOf(IconLink("https://example.com/i.png", "icon", "32x32", "")), probe.links)
        listOf(null, "null", "{}", "[1,2]", "garbage").forEach { assertNull(FaviconCandidates.parse(it)) }
    }
}
