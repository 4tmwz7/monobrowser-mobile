package com.voluene.monobrowser.adblock

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BlockDecisionTest {
    private val gifUrl = "data:image/gif;base64,R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAICRAEAOw=="

    @Test fun nullAllowsAndEmptyBlocks() {
        assertSame(BlockDecision.Allow, NativeVerdict.parse(null))
        assertSame(BlockDecision.Block, NativeVerdict.parse(""))
    }

    @Test fun dataUrlBecomesARedirectWithDecodedBytes() {
        val d = NativeVerdict.parse(gifUrl) as BlockDecision.Redirect
        assertEquals("image/gif", d.mimeType)
        assertEquals(43, d.body.size)
        assertArrayEquals("GIF89a".toByteArray(), d.body.copyOf(6))
    }

    @Test fun javascriptRedirectKeepsItsText() {
        val js = "(function(){})();\n"
        val b64 = java.util.Base64.getEncoder().encodeToString(js.toByteArray())
        val d = NativeVerdict.parse("data:application/javascript;base64,$b64") as BlockDecision.Redirect
        assertEquals("application/javascript", d.mimeType)
        assertEquals(js, String(d.body))
    }

    @Test fun emptyBodyIsStillARedirect() {
        val d = NativeVerdict.parse("data:text/plain;base64,") as BlockDecision.Redirect
        assertEquals(0, d.body.size)
    }

    @Test fun malformedResourceStillBlocks() {
        assertSame(BlockDecision.Block, NativeVerdict.parse("data:image/gif;base64"))
        assertSame(BlockDecision.Block, NativeVerdict.parse("not a data url"))
    }

    @Test fun decodedRedirectIsReused() {
        assertSame(NativeVerdict.parse(gifUrl), NativeVerdict.parse(gifUrl))
    }

    @Test fun textTypesAreUtf8AndBinaryOnesHaveNoCharset() {
        fun enc(mime: String) = BlockDecision.Redirect(mime, ByteArray(0)).encoding
        assertEquals("utf-8", enc("application/javascript"))
        assertEquals("utf-8", enc("text/css"))
        assertEquals("utf-8", enc("text/html"))
        assertEquals("utf-8", enc("application/json"))
        assertNull(enc("image/gif"))
        assertNull(enc("audio/mp3"))
        assertNull(enc("video/mp4"))
    }

    @Test fun redirectIsReadableCrossOrigin() {
        val h = BlockDecision.Redirect("image/gif", ByteArray(0)).headers
        assertEquals("*", h["Access-Control-Allow-Origin"])
        assertEquals("cross-origin", h["Cross-Origin-Resource-Policy"])
    }

    @Test fun defaultDecideFollowsShouldBlock() {
        val blocking = object : AdBlocker {
            override fun shouldBlock(url: String, sourceUrl: String?, resourceType: ResourceType) = url.contains("ad")
        }
        assertSame(BlockDecision.Block, blocking.decide("https://x/ad.js", null, ResourceType.SCRIPT))
        assertSame(BlockDecision.Allow, blocking.decide("https://x/app.js", null, ResourceType.SCRIPT))
        assertSame(BlockDecision.Allow, NoOpAdBlocker.decide("https://x/ad.js", null, ResourceType.SCRIPT))
        assertNull(NoOpAdBlocker.injectedScript("https://x/"))
    }
}
