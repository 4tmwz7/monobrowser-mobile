package com.voluene.monobrowser.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FaviconCandidatesTest {
    private val page = "https://example.com/wiki/Page"
    private fun link(path: String, rel: String = "icon", sizes: String = "", type: String = "") =
        IconLink("https://example.com/$path", rel, sizes, type)

    private fun rank(vararg links: IconLink) = FaviconCandidates.rank(links.toList(), page).map { it.url.removePrefix("https://example.com/") }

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

    @Test fun nonHttpsIsSkipped() {
        assertEquals(
            listOf("touch.png"),
            rank(
                IconLink("http://example.com/plain.png", "icon", "192x192"),
                IconLink("data:image/png;base64,AA", "icon", "192x192"),
                IconLink("http://example.com/plain.svg", "icon"),
                link("touch.png", rel = "apple-touch-icon-precomposed"),
            ),
        )
    }

    @Test fun svgCountsAsTheBestSize() {
        // Found by name or by type, whatever size it claims; ahead of anything smaller than the stored size.
        assertEquals(listOf("v.svg", "64.png", "32.png"), rank(link("32.png", sizes = "32x32"), link("64.png", sizes = "64x64"), link("v.svg", sizes = "16x16")))
        assertEquals(listOf("v", "64.png"), rank(link("64.png", sizes = "64x64"), link("v", type = "image/svg+xml")))
        // A raster icon of the full size wins the tie; no default apple icon once there is an SVG.
        assertEquals(listOf("96.png", "v.svg"), rank(link("v.svg"), link("96.png", sizes = "96x96")))
        assertEquals(listOf("v.svg", "16.png"), rank(link("16.png", sizes = "16x16"), link("v.svg", sizes = "any")))
    }

    @Test fun fluidIconIsABigRaster() {
        // GitHub: an SVG, a 32 px PNG and the 512 px fluid icon.
        assertEquals(
            listOf("fluidicon.png", "favicon.svg", "favicon.png"),
            rank(
                link("favicon.png", rel = "alternate icon", type = "image/png"),
                link("favicon.svg", type = "image/svg+xml"),
                link("fluidicon.png", rel = "fluid-icon"),
            ),
        )
        assertEquals(512, FaviconCandidates.sizeOf(link("f.png", rel = "fluid-icon")))
    }

    @Test fun maskIconIsTheLastResort() {
        val mask = link("pin.svg", rel = "mask-icon")
        assertEquals(listOf("apple-touch-icon.png", "16.png", "pin.svg"), rank(mask, link("16.png", sizes = "16x16")))
        assertEquals(listOf("big.png", "pin.svg"), rank(mask, link("big.png", sizes = "96x96")))
        assertEquals(
            listOf(false, true),
            FaviconCandidates.rank(listOf(mask), page).map { it.monochrome },
        )
    }

    @Test fun theDefaultAppleIconOnlyWhenNothingBigIsDeclared() {
        assertEquals(listOf("apple-touch-icon.png"), rank())
        assertEquals(listOf("apple-touch-icon.png", "32.png", "16.png"), rank(link("16.png", sizes = "16x16"), link("32.png", sizes = "32x32")))
        assertEquals(listOf("big.png"), rank(link("big.png", sizes = "48x48")))
        assertEquals(listOf("https://example.com:8443/apple-touch-icon.png"), FaviconCandidates.rank(emptyList(), "https://example.com:8443/x").map { it.url })
        assertEquals(listOf("https://example.com/apple-touch-icon.png"), FaviconCandidates.rank(emptyList(), "http://example.com:8080/x").map { it.url })
    }

    @Test fun parsesTheProbeAnswer() {
        val probe = FaviconCandidates.parse("""["https://example.com/",[["https://example.com/i.png","icon","32x32",""]]]""")!!
        assertEquals("https://example.com/", probe.pageUrl)
        assertEquals(listOf(IconLink("https://example.com/i.png", "icon", "32x32", "")), probe.links)
        listOf(null, "null", "{}", "[1,2]", "garbage").forEach { assertNull(FaviconCandidates.parse(it)) }
    }
}
