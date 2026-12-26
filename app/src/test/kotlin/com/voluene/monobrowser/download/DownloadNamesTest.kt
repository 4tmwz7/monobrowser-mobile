package com.voluene.monobrowser.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [DownloadNames] with a small map in place of the system's. */
object TestNames {
    private val types = mapOf(
        "pdf" to "application/pdf", "zip" to "application/zip", "png" to "image/png", "jpg" to "image/jpeg", "html" to "text/html",
        "txt" to "text/plain", "mp3" to "audio/mpeg", "7z" to "application/x-7z-compressed", "bin" to "application/octet-stream",
        "gz" to "application/gzip",
    )
    val names = DownloadNames(extensionOfMime = { mime -> types.entries.firstOrNull { it.value == mime }?.key }, mimeOfExtension = types::get)
}

class DownloadNamesTest {
    private val names = TestNames.names
    private fun name(url: String, mime: String? = null, disposition: String? = null, hint: String? = null) =
        names.resolve(url, disposition, hint, mime).name

    @Test fun whereTheNameComesFrom() {
        val url = "https://a.com/files/from%20url.zip?x=1#y"
        assertEquals("h.pdf", name(url, disposition = "attachment; filename=h.pdf", hint = "a.txt"))
        assertEquals("a.txt", name(url, hint = "a.txt"))
        assertEquals("from url.zip", name(url))
        assertEquals("download.pdf", name("https://a.com/", "application/pdf"))
        assertEquals("download", name("blob:https://a.com/1234-5678"))
        assertTrue(names.resolve("https://a.com/", null, null, null).uncertain)
    }

    @Test fun neverAnInventedBin() {
        for (mime in listOf(null, "", "*/*", "application/octet-stream", "binary/octet-stream", "application/force-download", "application/x-download; a=b")) {
            assertEquals("file", name("https://a.com/file", mime))
        }
        assertEquals("app.zip", name("https://a.com/app.zip", "application/octet-stream"))
        assertEquals("firmware.bin", name("https://a.com/firmware.bin"))
    }

    @Test fun realExtensionsStay() {
        assertEquals("archiwum.tar.gz", name("https://a.com/archiwum.tar.gz", "application/pdf"))
        assertEquals("a.7z", name("https://a.com/a.7z"))
        assertEquals("song.mp3", name("https://a.com/song.mp3", "text/plain"))
        assertEquals("data.xyz", name("https://a.com/data.xyz", "application/pdf"))
        // The "3" of a version number is not one.
        assertEquals("app-1.2.3", name("https://a.com/app-1.2.3"))
        assertTrue(names.resolve("https://a.com/app-1.2.3", null, null, null).uncertain)
        assertEquals("app-1.2.3.zip", name("https://a.com/app-1.2.3", "application/zip"))
        assertEquals("export.php", name("https://a.com/x", "application/pdf", disposition = "attachment; filename=export.php"))
        assertEquals("notes.pdf", name("https://a.com/x", "application/pdf", hint = "notes"))
    }

    @Test fun serverScripts() {
        assertEquals("get.pdf", name("https://a.com/get.php?id=1", "application/pdf"))
        assertEquals("page.html", name("https://a.com/page.ASPX", "text/html"))
        val unknown = names.resolve("https://a.com/download.php", null, null, "application/octet-stream")
        assertEquals("download", unknown.name)
        assertTrue(unknown.uncertain)
        assertFalse(names.resolve("https://a.com/a.pdf", null, null, null).uncertain)
    }

    @Test fun theAnswerSettlesTheName() {
        fun settled(url: String, finalUrl: String = url, disposition: String? = null, mime: String? = null, hint: String? = null) =
            names.settle(names.resolve(url, null, hint, null), url, finalUrl, disposition, mime).name
        assertEquals("b.pdf", settled("https://a.com/a.zip", disposition = "attachment; filename=b.pdf"))
        assertEquals("a.zip", settled("https://a.com/a.zip", "https://cdn.com/blob/123", mime = "application/pdf"))
        assertEquals("real.zip", settled("https://a.com/latest", "https://cdn.com/real.zip"))
        // An id on a download server is no name: the first one stays, with the type's extension.
        assertEquals("report.pdf", settled("https://a.com/report", "https://cdn.com/9f8e7d", mime = "application/pdf"))
        assertEquals("mine.pdf", settled("https://a.com/x", "https://cdn.com/other.zip", mime = "application/pdf", hint = "mine"))
    }

    @Test fun bytesAtHand() {
        val pdf = "%PDF-1.4".toByteArray()
        assertEquals("saved.csv", names.forData("saved.csv", "download-1", "text/plain", pdf))
        assertEquals("saved.txt", names.forData("saved", "download-1", "text/plain", pdf))
        assertEquals("download-1.pdf", names.forData(null, "download-1", "application/octet-stream", pdf))
        assertEquals("download-1", names.forData(null, "download-1", null, byteArrayOf(1, 2)))
    }

    @Test fun typeGoesByTheName() {
        assertEquals("application/pdf", names.typeFor("a.PDF", "text/plain"))
        assertEquals("application/x-own", names.typeFor("a.own", "application/x-own"))
        assertEquals("application/octet-stream", names.typeFor("a.own", "application/pdf"))
        assertEquals("application/octet-stream", names.typeFor("a", "image/*"))
        assertNull(DownloadNames.concrete("image/*"))
        assertEquals("image/*", DownloadNames.known("image/*"))
    }

    @Test fun copies() {
        assertEquals("a (2).pdf", DownloadNames.numbered("a.pdf", 2))
        assertEquals("a (1)", DownloadNames.numbered("a", 1))
        assertEquals("Dr. Smith (1)", DownloadNames.numbered("Dr. Smith", 1))
        assertTrue(DownloadNames.isCopyOf("a (3).pdf", "a.pdf"))
        assertTrue(DownloadNames.isCopyOf("a (1).pdf", "a (1).pdf"))
        assertFalse(DownloadNames.isCopyOf("b (1).pdf", "a.pdf"))
    }
}
