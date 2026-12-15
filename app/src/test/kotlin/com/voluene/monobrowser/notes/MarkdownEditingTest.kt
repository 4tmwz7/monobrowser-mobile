package com.voluene.monobrowser.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownEditingTest {
    private fun s(text: String, a: Int, b: Int = a) = TextState(text, a, b)

    // ---- wrapping ----

    @Test fun boldWrapsTheSelectionAndKeepsItSelected() {
        assertEquals(s("a **bc** d", 4, 6), MarkdownEditing.toggleWrap(s("a bc d", 2, 4), "**"))
    }

    @Test fun boldAgainUnwrapsFromOutside() {
        assertEquals(s("a bc d", 2, 4), MarkdownEditing.toggleWrap(s("a **bc** d", 4, 6), "**"))
    }

    @Test fun boldUnwrapsWhenTheSelectionIncludesTheMarkers() {
        assertEquals(s("a bc d", 2, 4), MarkdownEditing.toggleWrap(s("a **bc** d", 2, 8), "**"))
    }

    @Test fun caretInAWordWrapsTheWholeWord() {
        assertEquals(s("say **hello** you", 6, 11), MarkdownEditing.toggleWrap(s("say hello you", 7), "**"))
    }

    @Test fun caretInAGapInsertsAnEmptyPairAndRemovesItAgain() {
        val inserted = MarkdownEditing.toggleWrap(s("a  b", 2), "*")
        assertEquals(s("a ** b", 3), inserted)
        assertEquals(s("a  b", 2), MarkdownEditing.toggleWrap(inserted, "*"))
    }

    @Test fun italicDoesNotMistakeBoldForItself() {
        // **bc** selected inside: italic wraps (bold + italic) instead of stripping one star of each pair.
        val result = MarkdownEditing.toggleWrap(s("**bc**", 2, 4), "*")
        assertEquals("***bc***", result.text)
    }

    @Test fun inlineCodeWrapsInBackticks() {
        assertEquals(s("run `ls` now", 5, 7), MarkdownEditing.toggleWrap(s("run ls now", 4, 6), "`"))
    }

    // ---- headings ----

    @Test fun headingCyclesThroughThreeLevelsAndBack() {
        var st = s("Title\nbody", 2)
        st = MarkdownEditing.cycleHeading(st); assertEquals("# Title\nbody", st.text)
        st = MarkdownEditing.cycleHeading(st); assertEquals("## Title\nbody", st.text)
        st = MarkdownEditing.cycleHeading(st); assertEquals("### Title\nbody", st.text)
        st = MarkdownEditing.cycleHeading(st); assertEquals("Title\nbody", st.text)
    }

    @Test fun headingKeepsTheCaretInTheSameWord() {
        val st = MarkdownEditing.cycleHeading(s("Title", 3))
        assertEquals(s("# Title", 5), st)
    }

    @Test fun headingActsOnTheCaretLineOnly() {
        val st = MarkdownEditing.cycleHeading(s("a\nb\nc", 2))
        assertEquals("a\n# b\nc", st.text)
    }

    @Test fun deepHeadingLevelsResetToPlain() {
        assertEquals("text", MarkdownEditing.cycleHeading(s("#### text", 6)).text)
    }

    // ---- line prefixes ----

    @Test fun bulletListIsAddedToEveryTouchedLine() {
        val st = MarkdownEditing.toggleLinePrefix(s("one\ntwo\nthree", 0, 7), LineKind.BULLET)
        assertEquals("- one\n- two\nthree", st.text)
    }

    @Test fun togglingTheSameKindRemovesIt() {
        val st = MarkdownEditing.toggleLinePrefix(s("- one\n- two", 0, 11), LineKind.BULLET)
        assertEquals("one\ntwo", st.text)
    }

    @Test fun numberedListCountsFromOne() {
        val st = MarkdownEditing.toggleLinePrefix(s("a\nb\nc", 0, 5), LineKind.NUMBERED)
        assertEquals("1. a\n2. b\n3. c", st.text)
    }

    @Test fun changingTheListKindReplacesThePrefix() {
        assertEquals("- [ ] one", MarkdownEditing.toggleLinePrefix(s("- one", 3), LineKind.TASK).text)
        assertEquals("> one", MarkdownEditing.toggleLinePrefix(s("1. one", 3), LineKind.QUOTE).text)
    }

    @Test fun blankLinesInAMultiLineSelectionAreSkipped() {
        val st = MarkdownEditing.toggleLinePrefix(s("a\n\nb", 0, 4), LineKind.BULLET)
        assertEquals("- a\n\n- b", st.text)
    }

    @Test fun anEmptyLineGetsTheMarker() {
        val st = MarkdownEditing.toggleLinePrefix(s("", 0), LineKind.TASK)
        assertEquals(s("- [ ] ", 6), st)
    }

    @Test fun indentIsKept() {
        assertEquals("  - x", MarkdownEditing.toggleLinePrefix(s("  x", 3), LineKind.BULLET).text)
    }

    @Test fun selectionEndingAtALineBreakDoesNotTouchTheNextLine() {
        val st = MarkdownEditing.toggleLinePrefix(s("a\nb", 0, 2), LineKind.BULLET)
        assertEquals("- a\nb", st.text)
    }

    // ---- links / tags / inserting ----

    @Test fun linkReplacesTheSelectionAndUsesItAsTheLabel() {
        val st = MarkdownEditing.insertLink(s("see here now", 4, 8), "https://e.org/")
        assertEquals(s("see [here](https://e.org/) now", 26), st)
    }

    @Test fun linkWithoutALabelUsesTheAddress() {
        assertEquals("[https://e.org/](https://e.org/)", MarkdownEditing.insertLink(s("", 0), "https://e.org/").text)
    }

    @Test fun linkLabelCannotBreakTheSyntax() {
        assertEquals("[a (b) c](https://e/)", MarkdownEditing.insertLink(s("", 0), "https://e/", "a [b]\nc").text)
    }

    @Test fun urlsGetAHttpsSchemeWhenMissing() {
        assertEquals("https://example.com/x", MarkdownEditing.normalizeUrl(" example.com/x "))
        assertEquals("https://www.a.org", MarkdownEditing.normalizeUrl("www.a.org"))
        assertEquals("http://a.org", MarkdownEditing.normalizeUrl("http://a.org"))
        assertEquals("mailto:me@a.org", MarkdownEditing.normalizeUrl("mailto:me@a.org"))
        assertEquals("https://localhost:8080/x", MarkdownEditing.normalizeUrl("localhost:8080/x"))
        assertEquals("", MarkdownEditing.normalizeUrl("  "))
    }

    @Test fun clipboardUrlDetection() {
        assertTrue(MarkdownEditing.looksLikeUrl("https://example.com/a?b=1"))
        assertFalse(MarkdownEditing.looksLikeUrl("hello https://example.com"))
        assertFalse(MarkdownEditing.looksLikeUrl("example.com"))
    }

    @Test fun tagIsInsertedWithASpaceWhenNeeded() {
        assertEquals(s("word #", 6), MarkdownEditing.insertTag(s("word", 4)))
        assertEquals(s("#", 1), MarkdownEditing.insertTag(s("", 0)))
        assertEquals(s("a #b c", 3, 4), MarkdownEditing.insertTag(s("a b c", 2, 3)))
    }

    @Test fun insertOnOwnLineAddsABreakOnlyMidLine() {
        assertEquals("abc\n[x](u)", MarkdownEditing.insertOnOwnLine(s("abc", 3), "[x](u)").text)
        assertEquals("[x](u)abc", MarkdownEditing.insertOnOwnLine(s("abc", 0), "[x](u)").text)
    }

    // ---- smart Enter ----

    private fun enter(before: String, caret: Int): TextState? {
        val text = before.substring(0, caret) + "\n" + before.substring(caret)
        return MarkdownEditing.onNewline(s(text, caret + 1))
    }

    @Test fun enterContinuesABulletList() {
        assertEquals(s("- one\n- ", 8), enter("- one", 5))
    }

    @Test fun enterIncrementsANumberedList() {
        assertEquals(s("1. a\n2. ", 8), enter("1. a", 4))
        assertEquals(s("9) a\n10) ", 9), enter("9) a", 4))
    }

    @Test fun enterContinuesATaskListWithAnUncheckedBox() {
        assertEquals(s("- [x] done\n- [ ] ", 17), enter("- [x] done", 10))
    }

    @Test fun enterContinuesAQuoteAndKeepsIndent() {
        assertEquals(s("> hi\n> ", 7), enter("> hi", 4))
        assertEquals(s("  - a\n  - ", 10), enter("  - a", 5))
    }

    @Test fun enterOnAnEmptyItemEndsTheList() {
        assertEquals(s("- a\n", 4), enter("- a\n- ", 6))
        assertEquals(s("", 0), enter("- ", 2))
        assertEquals(s("- [ ] x\n", 8), enter("- [ ] x\n- [ ] ", 14))
    }

    @Test fun enterInTheMiddleOfAnItemSplitsIt() {
        assertEquals(s("- ab\n- cd", 7), enter("- abcd", 4))
    }

    @Test fun enterOnPlainTextIsLeftAlone() {
        assertNull(enter("hello", 5))
        assertNull(enter("**bold**", 8))
        assertNull(enter("---", 3))
    }

    // ---- tasks ----

    @Test fun toggleTaskFlipsTheBoxOnThatLine() {
        assertEquals("- [x] a\n- [ ] b", MarkdownEditing.toggleTask("- [ ] a\n- [ ] b", 0))
        assertEquals("- [ ] a\n- [ ] b", MarkdownEditing.toggleTask("- [x] a\n- [ ] b", 0))
        assertEquals("- [ ] a\n- [x] b", MarkdownEditing.toggleTask("- [ ] a\n- [ ] b", 1))
        assertEquals("* [x] a", MarkdownEditing.toggleTask("* [ ] a", 0))
    }

    @Test fun toggleTaskCountsLinesLikeTheMarkdownParser() {
        assertEquals("a\r\n- [x] b", MarkdownEditing.toggleTask("a\r\n- [ ] b", 1))
        assertEquals("a\r- [x] b", MarkdownEditing.toggleTask("a\r- [ ] b", 1))
    }

    @Test fun toggleTaskIgnoresOtherLines() {
        assertNull(MarkdownEditing.toggleTask("- item", 0))
        assertNull(MarkdownEditing.toggleTask("- [ ] a", 3))
    }

    // ---- statistics / search ----

    @Test fun wordCount() {
        assertEquals(0, MarkdownEditing.wordCount(""))
        assertEquals(3, MarkdownEditing.wordCount("one  two\nthree"))
        assertEquals(2, MarkdownEditing.wordCount("- one\n- two"))
        assertEquals(1, MarkdownEditing.wordCount("zażółć"))
        assertEquals(2, MarkdownEditing.wordCount("- [x] milk\n- [ ] bread"))
    }

    @Test fun findAllIsCaseInsensitiveAndNonOverlapping() {
        assertEquals(listOf(0, 3), MarkdownEditing.findAll("Ab ab", "ab"))
        assertEquals(listOf(0, 2), MarkdownEditing.findAll("aaaa", "aa"))
        assertEquals(emptyList<Int>(), MarkdownEditing.findAll("abc", ""))
    }
}
