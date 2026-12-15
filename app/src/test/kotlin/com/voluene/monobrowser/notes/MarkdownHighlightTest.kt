package com.voluene.monobrowser.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownHighlightTest {
    private fun kinds(text: String, kind: HlSpan.Kind) =
        MarkdownHighlight.spans(text).filter { it.kind == kind }.map { text.substring(it.start, it.end) }

    @Test fun boldItalicAndTheirMarks() {
        val text = "a **bold** and *it* x"
        assertEquals(listOf("bold"), kinds(text, HlSpan.Kind.BOLD))
        assertEquals(listOf("it"), kinds(text, HlSpan.Kind.ITALIC))
        assertEquals(listOf("**", "**", "*", "*"), kinds(text, HlSpan.Kind.MARKER))
    }

    @Test fun headingStylesTheWholeLineAndDimsTheHashes() {
        val text = "## Title\nbody"
        val spans = MarkdownHighlight.spans(text)
        assertEquals(HlSpan(0, 8, HlSpan.Kind.HEADING, 2), spans.first { it.kind == HlSpan.Kind.HEADING })
        assertEquals("## ", text.substring(0, spans.first { it.kind == HlSpan.Kind.MARKER }.end))
    }

    @Test fun hashWithoutASpaceIsATagNotAHeading() {
        val text = "#work today"
        assertTrue(MarkdownHighlight.spans(text).none { it.kind == HlSpan.Kind.HEADING })
        assertEquals(listOf("#work"), kinds(text, HlSpan.Kind.TAG))
    }

    @Test fun codeIsLiteral() {
        val text = "use `**x**` here"
        assertEquals(listOf("`**x**`"), kinds(text, HlSpan.Kind.CODE))
        assertTrue(kinds(text, HlSpan.Kind.BOLD).isEmpty())
    }

    @Test fun fencedBlocksAreCodeWithoutInlineStyling() {
        val text = "```\n**x** #a\n```\nafter **b**"
        assertEquals(3, kinds(text, HlSpan.Kind.CODE).size)
        assertEquals(listOf("b"), kinds(text, HlSpan.Kind.BOLD))
        assertTrue(kinds(text, HlSpan.Kind.TAG).isEmpty())
    }

    @Test fun linksStyleTheLabelAndDimTheRest() {
        val text = "see [site](https://e.org/x) ok"
        assertEquals(listOf("site"), kinds(text, HlSpan.Kind.LINK))
        assertEquals(listOf("[", "](https://e.org/x)"), kinds(text, HlSpan.Kind.MARKER))
    }

    @Test fun bareUrlsAreLinksWithoutTrailingPunctuation() {
        assertEquals(listOf("https://a.org/b"), kinds("go https://a.org/b.", HlSpan.Kind.LINK))
    }

    @Test fun checkedTasksAreMarkedDone() {
        val text = "- [x] done\n- [ ] todo"
        assertEquals(listOf("done"), kinds(text, HlSpan.Kind.DONE))
    }

    @Test fun quotesAreStyled() {
        assertEquals(listOf("> hi"), kinds("> hi", HlSpan.Kind.QUOTE))
    }

    @Test fun tagsNeedASeparatorBeforeTheHash() {
        assertEquals(listOf("#a", "#b/c"), kinds("#a x #b/c page#no", HlSpan.Kind.TAG))
    }

    @Test fun italicRightAfterALinePrefix() {
        for (text in listOf("# *it*", "- *it*", "- [ ] *it*", "> *it*", "1. *it*")) {
            assertEquals(text, listOf("it"), kinds(text, HlSpan.Kind.ITALIC))
        }
        assertTrue(kinds("* item", HlSpan.Kind.ITALIC).isEmpty())
    }

    @Test fun spansStayInsideTheText() {
        val text = "# h\n- [ ] **a** *b* `c` [d](http://e) #f\n> q\n---\n```\nz"
        MarkdownHighlight.spans(text).forEach { assertTrue("$it", it.start in 0..it.end && it.end <= text.length) }
    }

    @Test fun aLargeNoteIsStyledQuickly() {
        val line = "- [ ] item **bold** *it* `code` [l](https://e.org/x) #tag some words to fill the line up\n"
        val text = line.repeat(50_000 / line.length)
        val start = System.nanoTime()
        val spans = MarkdownHighlight.spans(text)
        val ms = (System.nanoTime() - start) / 1_000_000
        assertTrue(spans.size > 100)
        assertTrue("took $ms ms", ms < 1_000) // generous: CI machines vary; on a laptop it is a few ms
    }
}
