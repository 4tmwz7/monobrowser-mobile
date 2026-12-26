package com.voluene.monobrowser.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadHintsTest {
    @Test fun aNameIsKeptOnceForItsAddress() {
        val hints = DownloadHints()
        hints.put("blob:https://a.com/1", "../report.pdf")
        assertEquals("report.pdf", hints.take("blob:https://a.com/1"))
        assertNull(hints.take("blob:https://a.com/1"))
        hints.put("blob:https://a.com/2", " .. ")
        assertNull(hints.take("blob:https://a.com/2"))
    }

    @Test fun aLongAddressIsItsStartAndLength() {
        val url = "data:text/plain," + "a".repeat(5_000)
        val key = DownloadNameScript.key(url)
        assertEquals(url.take(512) + "#" + url.length, key)
        val hints = DownloadHints()
        hints.put(key, "a.txt")
        assertEquals("a.txt", hints.take(url))
    }

    @Test fun onlyTheLastOnes() {
        val hints = DownloadHints()
        for (i in 1..20) hints.put("blob:$i", "$i.txt")
        assertNull(hints.take("blob:4"))
        assertEquals("5.txt", hints.take("blob:5"))
        assertEquals("20.txt", hints.take("blob:20"))
    }

    @Test fun theScriptHandsOverWhatTheKeyExpects() {
        val script = DownloadNameScript.script
        assertTrue("window.${BlobDownload.BRIDGE}" in script)
        assertTrue("href.slice(0, 512) + '#' + href.length" in script)
        assertTrue("bridge.name(href" in script)
    }
}
