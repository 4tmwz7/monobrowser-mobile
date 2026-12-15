package com.voluene.monobrowser.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class NoteExportTest {
    @Test fun htmlIsAStandalonePage() {
        val html = NoteExport.toHtml("# Title\n\nHello **bold** and *it* and `code`.\n\n- a\n- b\n\n1. x", "Title")
        assertTrue(html.startsWith("<!DOCTYPE html>"))
        assertTrue(html.contains("<meta charset=\"utf-8\">"))
        assertTrue(html.contains("<title>Title</title>"))
        assertTrue(html.contains("<style>"))
        assertTrue(html.contains("<h1>Title</h1>"))
        assertTrue(html.contains("<p>Hello <strong>bold</strong> and <em>it</em> and <code>code</code>.</p>"))
        assertTrue(html.contains("<ul>\n<li>a</li>\n<li>b</li>\n</ul>"))
        assertTrue(html.contains("<ol>\n<li>x</li>\n</ol>"))
    }

    @Test fun htmlEscapesEverythingTheUserTyped() {
        val html = NoteExport.toHtml("<script>alert(1)</script> & \"q\"\n\n```\n<b>x</b>\n```", "<t>&")
        assertFalse(html.contains("<script>alert"))
        assertTrue(html.contains("&lt;script&gt;alert(1)&lt;/script&gt; &amp; &quot;q&quot;"))
        assertTrue(html.contains("<pre><code>&lt;b&gt;x&lt;/b&gt;</code></pre>"))
        assertTrue(html.contains("<title>&lt;t&gt;&amp;</title>"))
    }

    @Test fun onlyHttpLinksBecomeLinks() {
        val html = NoteExport.toHtml("[a](https://e.org/?x=1&y=\"2\") [b](javascript:alert(1)) https://z.org", "")
        assertTrue(html.contains("<a href=\"https://e.org/?x=1&amp;y=&quot;2&quot;\">a</a>"))
        assertFalse(html.contains("href=\"javascript"))
        assertTrue(html.contains("<a href=\"https://z.org\">https://z.org</a>"))
    }

    @Test fun tasksKeepTheirCheckboxes() {
        val html = NoteExport.toHtml("- [x] done\n- [ ] todo\n- plain", "")
        assertTrue(html.contains("<ul class=\"tasks\">"))
        assertTrue(html.contains("<li class=\"done\"><input type=\"checkbox\" checked disabled> done</li>"))
        assertTrue(html.contains("<li><input type=\"checkbox\" disabled> todo</li>"))
        assertTrue(html.contains("<li>plain</li>"))
    }

    @Test fun quotesRulesAndComments() {
        val html = NoteExport.toHtml("> quoted\n\n---\n\n<!-- marker -->\ntext", "")
        assertTrue(html.contains("<blockquote>quoted</blockquote>"))
        assertTrue(html.contains("<hr>"))
        assertFalse(html.contains("marker"))
    }

    @Test fun plainTextDropsTheSyntaxButKeepsTheLines() {
        val text = "# Title\nSome **bold** and [link](https://e.org/).\n- [x] done\n- [ ] todo\n* star\n1. one\n> quote\n```\ncode **x**\n```\n---\n"
        assertEquals(
            "Title\nSome bold and link (https://e.org/).\n[x] done\n[ ] todo\n- star\n1. one\n> quote\ncode **x**\n----------\n",
            NoteExport.toPlainText(text),
        )
    }

    @Test fun baseNamesAreSafeEverywhere() {
        assertEquals("a b", NoteExport.baseName("a/b"))
        assertEquals("note", NoteExport.baseName(""))
        assertEquals("note", NoteExport.baseName("???"))
        assertEquals("What", NoteExport.baseName("What?:"))
        assertEquals(60, NoteExport.baseName("x".repeat(100)).length)
        assertEquals("a b", NoteExport.baseName("  a   b.. "))
    }

    @Test fun conflictingNamesGetASuffix() {
        val taken = HashSet<String>()
        assertEquals("Shopping.md", NoteExport.uniqueName("Shopping", "md", taken))
        assertEquals("Shopping (2).md", NoteExport.uniqueName("Shopping", "md", taken))
        assertEquals("shopping (3).md", NoteExport.uniqueName("shopping", "md", taken)) // case-insensitive file systems
        assertEquals("Other.md", NoteExport.uniqueName("Other", "md", taken))
    }

    @Test fun zipRoundTrip() {
        val out = ByteArrayOutputStream()
        val written = NoteExport.writeZip(
            out,
            listOf("Same" to "# Same\none ąę", "Same" to "# Same\ntwo", "" to "untitled text", "Blank" to "  \n"),
        )
        assertEquals(3, written)
        val read = NoteExport.readZip(ByteArrayInputStream(out.toByteArray()))
        assertEquals(listOf("Same", "Same (2)", "note"), read.map { it.name })
        assertEquals("# Same\none ąę", read[0].text)
    }

    @Test fun zipReadingSkipsFoldersOtherFilesAndHiddenOnes() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            fun add(name: String, text: String) { zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray()); zip.closeEntry() }
            add("dir/", "")
            add("dir/a.md", "A")
            add("../../evil.md", "B") // only the base name is ever used
            add("pic.png", "x")
            add("notes.txt", "C")
            add(".hidden.md", "D")
            add("__MACOSX/._a.md", "E")
        }
        val names = NoteExport.readZip(ByteArrayInputStream(out.toByteArray())).map { it.name to it.text }
        assertEquals(listOf("a" to "A", "evil" to "B", "notes" to "C"), names)
    }

    @Test fun tooLargeFilesAreSkipped() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("big.md")); zip.write(ByteArray(NoteExport.MAX_FILE_BYTES + 1) { 'a'.code.toByte() }); zip.closeEntry()
            zip.putNextEntry(ZipEntry("ok.md")); zip.write("ok".toByteArray()); zip.closeEntry()
        }
        assertEquals(listOf("ok"), NoteExport.readZip(ByteArrayInputStream(out.toByteArray())).map { it.name })
        assertEquals(null, NoteExport.readSingle("big.md", ByteArrayInputStream(ByteArray(NoteExport.MAX_FILE_BYTES + 1))))
    }

    @Test fun singleFilesAreDecodedLikeNotes() {
        val note = NoteExport.readSingle("/x/My note.md", ByteArrayInputStream("﻿line1\r\nline2".toByteArray()))!!
        assertEquals("My note", note.name)
        assertEquals("line1\nline2", note.text)
    }

    @Test fun binaryFilesAreNotNotes() {
        assertEquals(null, NoteExport.readSingle("photo.jpg", ByteArrayInputStream(byteArrayOf(-1, -40, 0, 16, 74))))
    }

    @Test fun importSkipsBlankAndDuplicateNotes() {
        val plan = NoteExport.planImport(
            listOf(ImportedNote("a", "# A"), ImportedNote("b", "  "), ImportedNote("c", "# Existing\n"), ImportedNote("d", "# A\n"), ImportedNote("e", "new")),
            existing = listOf("# Existing"),
        )
        assertEquals(listOf("# A", "new"), plan.texts)
        assertEquals(1, plan.skippedBlank)
        assertEquals(2, plan.skippedDuplicate)
    }
}
