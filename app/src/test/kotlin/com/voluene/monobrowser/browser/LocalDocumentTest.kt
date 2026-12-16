package com.voluene.monobrowser.browser

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException

class LocalDocumentTest {
    private fun read(size: Int, max: Int) = LocalDocumentContent.readCapped(ByteArrayInputStream(ByteArray(size) { it.toByte() }), max)

    @Test fun sizeCap() {
        assertArrayEquals(ByteArray(10) { it.toByte() }, read(10, 10))
        assertNull(read(11, 10))
        assertNull(read(200_000, 100_000))
        assertEquals(0, read(0, 10)!!.size)
    }

    @Test fun aSlowStreamIsGivenUp() {
        assertThrows(IOException::class.java) { LocalDocumentContent.readCapped(ByteArrayInputStream(ByteArray(1)), 10) { true } }
    }

    @Test fun types() {
        assertTrue(LocalDocumentContent.isSupported("Text/HTML; charset=utf-8"))
        assertTrue(LocalDocumentContent.isSupported("application/xhtml+xml"))
        assertFalse(LocalDocumentContent.isSupported("image/svg+xml"))
        assertFalse(LocalDocumentContent.isSupported(null))
    }

    @Test fun textIsEscaped() {
        val doc = LocalDocumentContent.build("<a>.txt", "text/plain", "</pre><script>alert(1)</script> &".toByteArray())
        assertEquals("text/html", doc.mimeType)
        assertFalse(doc.html.contains("<script"))
        assertFalse(doc.html.contains("<a>"))
        assertTrue(doc.html.contains("&lt;/pre&gt;&lt;script&gt;alert(1)&lt;/script&gt; &amp;"))
    }

    @Test fun markupIsKeptAndDecoded() {
        val html = "<meta charset=\"iso-8859-2\"><p>zażółć</p>"
        assertEquals(html, LocalDocumentContent.build("a.html", "text/html", html.toByteArray(charset("ISO-8859-2"))).html)
        assertEquals("ż", LocalDocumentContent.decode(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "ż".toByteArray(), markup = true))
        assertEquals("ż", LocalDocumentContent.decode(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "ż".toByteArray(Charsets.UTF_16LE), markup = false))
    }

    @Test fun names() {
        assertEquals("abc.html", LocalDocumentContent.cleanName("a‮b\nc.html "))
        assertEquals("", LocalDocumentContent.cleanName(null))
    }

    @Test fun aTabOnItsFileIsNotAnEmptyTab() {
        val tab = Tab(id = 1, localName = "a.html")
        assertTrue(tab.showsLocalDocument)
        assertTrue(tab.copy(url = "about:blank").showsLocalDocument)
        assertFalse(tab.copy(url = "https://a.com/").showsLocalDocument)
        assertFalse(NewTabPolicy.isEmptyNewTab(tab.copy(url = "about:blank"), null))
        assertTrue(NewTabPolicy.isEmptyNewTab(Tab(id = 2), null))
    }
}
