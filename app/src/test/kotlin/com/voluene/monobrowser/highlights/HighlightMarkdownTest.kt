package com.voluene.monobrowser.highlights

import com.voluene.monobrowser.notes.NoteText
import com.voluene.monobrowser.util.MarkdownLite
import com.voluene.monobrowser.util.MdBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HighlightMarkdownTest {
    private val key = "example.com/a"
    private fun page(vararg hs: Highlight, title: String = "An Article") = PageHighlights(key, "https://example.com/a", title, "", hs.toList(), 1)
    private val one = Highlight("h1", "First passage.", note = "")
    private val two = Highlight("h2", "Second passage.", note = "My thought\nover two lines")

    @Test fun newNoteHasTitleLinkTagAndSection() {
        val text = HighlightMarkdown.newNote(page(one, two))
        assertEquals(
            "# An Article\n\nhttps://example.com/a\n\n#highlights\n\n" +
                "<!-- monobrowser:highlights example.com/a -->\n\n> First passage.\n\n> Second passage.\n\nMy thought\nover two lines\n\n<!-- /monobrowser:highlights -->\n",
            text,
        )
        assertEquals("An Article", NoteText.title(text))
        assertEquals(listOf("highlights"), NoteText.tags(text))
    }

    @Test fun aBlankTitleFallsBackToTheAddress() {
        assertTrue(HighlightMarkdown.newNote(page(one, title = "  ")).startsWith("# example.com/a\n"))
    }

    @Test fun theNoteStaysPlainMarkdownForTheDesktopAndThePreview() {
        val blocks = MarkdownLite.parse(HighlightMarkdown.newNote(page(one, two)))
        assertTrue(blocks.first() is MdBlock.Heading)
        val quotes = blocks.filterIsInstance<MdBlock.Quote>()
        assertEquals(listOf("First passage.", "Second passage."), quotes.map { it.spans.joinToString("") { s -> s.text } })
        // the markers are comments: nothing of them is shown
        assertFalse(blocks.joinToString { it.toString() }.contains("monobrowser:highlights"))
        assertFalse(NoteText.preview(HighlightMarkdown.newNote(page(one, two))).contains("<!--"))
    }

    @Test fun applyReplacesOnlyTheSectionAndKeepsTheUsersText() {
        val mine = "# My own title\n\nIntro I wrote.\n\n" + HighlightMarkdown.section(page(one)) + "\n\n## After\nTail text.\n"
        val updated = HighlightMarkdown.apply(mine, page(one, two))
        assertTrue(updated.startsWith("# My own title\n\nIntro I wrote.\n\n"))
        assertTrue(updated.endsWith("\n\n## After\nTail text.\n"))
        assertTrue(updated.contains("> Second passage."))
        assertEquals(1, Regex("monobrowser:highlights example").findAll(updated).count())
        // idempotent
        assertEquals(updated, HighlightMarkdown.apply(updated, page(one, two)))
    }

    @Test fun handEditsInsideTheSectionAreRewrittenOnTheNextChange() {
        val edited = HighlightMarkdown.newNote(page(one)).replace("> First passage.", "> I changed this by hand")
        val updated = HighlightMarkdown.apply(edited, page(one, two))
        assertFalse(updated.contains("I changed this by hand"))
        assertTrue(updated.contains("> First passage."))
    }

    @Test fun missingMarkersMeanTheSectionIsAppended() {
        val updated = HighlightMarkdown.apply("# Notes\n\nsomething\n", page(one))
        assertTrue(updated.startsWith("# Notes\n\nsomething\n\n<!-- monobrowser:highlights example.com/a -->"))
        assertTrue(updated.endsWith(HighlightMarkdown.END + "\n"))
        assertEquals(HighlightMarkdown.section(page(one)) + "\n", HighlightMarkdown.apply("", page(one)))
    }

    @Test fun aStrayBeginMarkerDoesNotEatTheUsersText() {
        val begin = HighlightMarkdown.begin(key)
        val text = "intro\n$begin\nuser wrote this and forgot the end\n\n" + HighlightMarkdown.section(page(one)) + "\nafter\n"
        val updated = HighlightMarkdown.apply(text, page(one, two))
        assertTrue(updated.contains("user wrote this and forgot the end"))
        assertTrue(updated.contains("> Second passage."))
        assertTrue(updated.endsWith("\nafter\n"))
    }

    @Test fun beginWithoutEndIsNotASection() {
        assertNull(HighlightMarkdown.findSection("x\n" + HighlightMarkdown.begin(key) + "\n> q\n", key))
    }

    @Test fun otherPagesSectionsAreLeftAlone() {
        val other = PageHighlights("other.com/x", "https://other.com/x", "O", "", listOf(Highlight("o1", "Other quote")), 1)
        val both = HighlightMarkdown.apply(HighlightMarkdown.newNote(page(one)), other)
        val changed = HighlightMarkdown.apply(both, page(one, two))
        assertTrue(changed.contains("> Other quote"))
        assertTrue(HighlightMarkdown.hasSection(changed, "other.com/x"))
        val without = HighlightMarkdown.remove(changed, key)
        assertTrue(without.contains("> Other quote"))
        assertFalse(without.contains("First passage"))
        assertNotNull(HighlightMarkdown.findSection(without, "other.com/x"))
    }

    @Test fun textThatLooksLikeMarkersCannotBreakTheSection() {
        val nasty = Highlight("h1", "quote --> with <!-- comment", note = "note <!-- /monobrowser:highlights --> more")
        val text = HighlightMarkdown.newNote(page(nasty))
        assertEquals(1, Regex(Regex.escape(HighlightMarkdown.END)).findAll(text).count())
        val range = HighlightMarkdown.findSection(text, key)!!
        assertEquals(text.length - 1, range.last + 1) // the section ends where the note ends (one trailing newline)
        assertTrue(text.contains("&lt;!--"))
    }

    @Test fun keysWithAngleBracketsDoNotCloseTheMarker() {
        val begin = HighlightMarkdown.begin("example.com/a?x=<b>&y=-->")
        assertEquals(1, Regex("-->").findAll(begin).count())
    }

    @Test fun removeTidiesTheBlankLines() {
        val note = "# T\n\nbefore\n\n" + HighlightMarkdown.section(page(one)) + "\n\nafter\n"
        assertEquals("# T\n\nbefore\n\nafter\n", HighlightMarkdown.remove(note, key))
        assertEquals("# T\n\nbefore\n", HighlightMarkdown.remove("# T\n\nbefore\n\n" + HighlightMarkdown.section(page(one)) + "\n", key))
        assertEquals("", HighlightMarkdown.remove(HighlightMarkdown.section(page(one)) + "\n", key))
        assertEquals("unchanged", HighlightMarkdown.remove("unchanged", key))
    }

    @Test fun aNoteWithOnlyTheScaffoldIsRecognizedAfterTheLastHighlightGoes() {
        val p = page(one)
        val without = HighlightMarkdown.remove(HighlightMarkdown.newNote(p), key)
        assertTrue(HighlightMarkdown.isScaffold(without, p.url))
        assertFalse(HighlightMarkdown.isScaffold(without + "\nMy own thoughts\n", p.url))
        assertFalse(HighlightMarkdown.isScaffold("# One\n\n# Two\n", p.url))
        assertTrue(HighlightMarkdown.isScaffold("", p.url))
    }

    @Test fun searchKeyFindsTheNoteByItsMarker() {
        val text = HighlightMarkdown.newNote(page(one))
        assertTrue(NoteText.searchKey(text).contains(HighlightMarkdown.beginSearchKey(key)))
        assertFalse(NoteText.searchKey(text).contains(HighlightMarkdown.beginSearchKey("example.com/b")))
    }
}
