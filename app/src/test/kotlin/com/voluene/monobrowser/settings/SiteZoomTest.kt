package com.voluene.monobrowser.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteZoomTest {
    @Test fun textZoomIsPerHostWithoutWww() {
        val data = SiteZoom.withText(SiteZoomData(), "https://www.example.com/a", 130, default = 100)
        assertEquals(130, SiteZoom.textZoom(data, "https://example.com/b", 100))
        assertEquals(130, SiteZoom.textZoom(data, "example.com", 100))
        // Subdomains are separate sites; other sites use the default.
        assertEquals(100, SiteZoom.textZoom(data, "https://m.example.com/", 100))
        assertEquals(115, SiteZoom.textZoom(data, "https://other.org/", 115))
    }

    @Test fun theDefaultValueRemovesTheEntry() {
        var data = SiteZoom.withText(SiteZoomData(), "https://example.com/", 150, default = 100)
        data = SiteZoom.withText(data, "https://example.com/", 100, default = 100)
        assertTrue(data.sites.isEmpty())
    }

    @Test fun pinchFactorNearOneIsForgottenOthersAreClamped() {
        var data = SiteZoom.withScale(SiteZoomData(), "https://example.com/", 1.02f)
        assertTrue(data.sites.isEmpty())
        data = SiteZoom.withScale(data, "https://example.com/", 1.5f)
        assertEquals(1.5f, SiteZoom.lookup(data, "example.com")!!.pageScale!!, 0.0001f)
        data = SiteZoom.withScale(data, "https://example.com/", 50f)
        assertEquals(SiteZoom.MAX_SCALE, SiteZoom.lookup(data, "example.com")!!.pageScale!!, 0.0001f)
        data = SiteZoom.withScale(data, "https://example.com/", Float.NaN)
        assertEquals(SiteZoom.MAX_SCALE, SiteZoom.lookup(data, "example.com")!!.pageScale!!, 0.0001f)
    }

    @Test fun textAndScaleLiveTogetherAndResetDropsBoth() {
        var data = SiteZoom.withText(SiteZoomData(), "https://example.com/", 175, 100)
        data = SiteZoom.withScale(data, "https://example.com/", 2f)
        assertEquals(SiteZoomEntry(175, 2f), SiteZoom.lookup(data, "example.com"))
        data = SiteZoom.reset(data, "https://www.example.com/x")
        assertNull(SiteZoom.lookup(data, "example.com"))
    }

    @Test fun pagesWithoutAHostAreIgnored() {
        assertEquals(SiteZoomData(), SiteZoom.withText(SiteZoomData(), "about:blank", 150, 100))
        assertEquals(SiteZoomData(), SiteZoom.withText(SiteZoomData(), "", 150, 100))
    }

    @Test fun roundTripAndSanitize() {
        val data = SiteZoom.withScale(SiteZoom.withText(SiteZoomData(), "https://a.com/", 130, 100), "https://b.com/", 0.5f)
        assertEquals(data, SiteZoom.decode(SiteZoom.encode(data)))
        val dirty = SiteZoom.decode("""{"sites":{"WWW.C.com":{"textZoom":999},"bad host!":{"textZoom":120},"d.com":{}}}""")!!
        assertEquals(mapOf("c.com" to SiteZoomEntry(textZoom = 300)), dirty.sites)
        assertNull(SiteZoom.decode("not json"))
    }

    @Test fun oldestSitesGoFirstOverTheLimit() {
        var data = SiteZoomData()
        for (i in 0..SiteZoom.MAX_SITES) data = SiteZoom.withText(data, "site$i.com", 120, 100)
        assertEquals(SiteZoom.MAX_SITES, data.sites.size)
        assertNull(SiteZoom.lookup(data, "site0.com"))
        assertEquals(120, SiteZoom.textZoom(data, "site${SiteZoom.MAX_SITES}.com", 100))
    }
}
