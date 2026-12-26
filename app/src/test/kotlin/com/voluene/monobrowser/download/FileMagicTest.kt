package com.voluene.monobrowser.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class FileMagicTest {
    private fun bytes(vararg parts: Any): ByteArray {
        val out = ByteArrayOutputStream()
        parts.forEach { if (it is String) out.write(it.toByteArray(Charsets.ISO_8859_1)) else out.write(it as Int) }
        return out.toByteArray()
    }

    private fun zip(vararg names: String, mimetype: String? = null): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            mimetype?.let {
                val data = it.toByteArray()
                zip.putNextEntry(ZipEntry("mimetype").apply {
                    method = ZipEntry.STORED
                    size = data.size.toLong()
                    crc = CRC32().apply { update(data) }.value
                })
                zip.write(data)
            }
            names.forEach { zip.putNextEntry(ZipEntry(it)); zip.write(1) }
        }
        return out.toByteArray()
    }

    private fun of(vararg parts: Any) = FileMagic.extension(bytes(*parts))

    @Test fun signatures() {
        assertEquals("pdf", of("%PDF-1.7"))
        assertEquals("png", of(0x89, "PNG\r\n", 0x1A, "\n"))
        assertEquals("jpg", of(0xFF, 0xD8, 0xFF, 0xE0))
        assertEquals("gif", of("GIF89a"))
        assertEquals("webp", of("RIFF1234WEBPVP8 "))
        assertEquals("wav", of("RIFF1234WAVEfmt "))
        assertEquals("avi", of("RIFF1234AVI LIST"))
        assertEquals("bmp", of("BM1234", 0, 0, 0, 0, "4567", 40, 0, 0, 0))
        assertEquals("mp3", of("ID3", 3, 0))
        assertEquals("mp3", of(0xFF, 0xFB, 0x90, 0x00))
        assertEquals("ogg", of("OggS"))
        assertEquals("flac", of("fLaC"))
        assertEquals("webm", of(0x1A, 0x45, 0xDF, 0xA3, "....webm"))
        assertEquals("mkv", of(0x1A, 0x45, 0xDF, 0xA3, "....matroska"))
        assertEquals("rar", of("Rar!", 0x1A, 0x07, 0x00))
        assertEquals("7z", of("7z", 0xBC, 0xAF, 0x27, 0x1C))
        assertEquals("gz", of(0x1F, 0x8B, 0x08))
        assertEquals("xz", of(0xFD, "7zXZ", 0))
        assertEquals("bz2", of("BZh91AY&SY"))
        assertEquals("zst", of(0x28, 0xB5, 0x2F, 0xFD))
    }

    @Test fun isoMedia() {
        fun brand(name: String, compatible: String = "") = of(0, 0, 0, 16 + compatible.length, "ftyp", name, "0000", compatible)
        assertEquals("mp4", brand("isom"))
        assertEquals("mov", brand("qt  "))
        assertEquals("m4a", brand("M4A "))
        assertEquals("3gp", brand("3gp5"))
        assertEquals("avif", brand("avif"))
        assertEquals("avif", brand("mif1", "mif1avif"))
        assertEquals("heic", brand("heic"))
        assertNull(brand("crx "))
    }

    @Test fun zipsAndWhatIsBuiltOnThem() {
        fun of(data: ByteArray) = FileMagic.extension(data)
        assertEquals("zip", of(zip("a.txt")))
        assertEquals("docx", of(zip("[Content_Types].xml", "_rels/.rels", "word/document.xml")))
        assertEquals("xlsx", of(zip("[Content_Types].xml", "xl/workbook.xml")))
        assertEquals("pptx", of(zip("[Content_Types].xml", "ppt/presentation.xml")))
        assertNull(of(zip("[Content_Types].xml")))
        assertEquals("epub", of(zip("META-INF/container.xml", mimetype = "application/epub+zip")))
        assertEquals("odt", of(zip("content.xml", mimetype = "application/vnd.oasis.opendocument.text")))
        assertEquals("ods", of(zip("content.xml", mimetype = "application/vnd.oasis.opendocument.spreadsheet")))
        assertEquals("odp", of(zip("content.xml", mimetype = "application/vnd.oasis.opendocument.presentation")))
        assertEquals("apk", of(zip("AndroidManifest.xml", "classes.dex")))
        assertEquals("jar", of(zip("META-INF/MANIFEST.MF", "a/Main.class")))
        assertNull(of(zip("META-INF/MANIFEST.MF")))
    }

    @Test fun textOnlyWhenSure() {
        assertEquals("html", of("\n <!DOCTYPE html><html>"))
        assertEquals("svg", of("<?xml version=\"1.0\"?><svg>"))
        assertEquals("svg", of("<svg xmlns=\"x\">"))
        assertEquals("xml", of("<?xml version=\"1.0\"?><rss>"))
        assertEquals("json", of("{\"a\": [1, 2]}"))
        assertNull(of("{ not json }"))
        assertNull(of("[1] a footnote"))
        assertNull(of("hello"))
        assertNull(of("BMW is a car"))
        assertNull(of(0xFF, 0xFE, 0x41, 0x00))
        assertNull(FileMagic.extension(ByteArray(0)))
    }
}
