package com.voluene.monobrowser.ai

import com.voluene.monobrowser.reader.BlockKind
import com.voluene.monobrowser.reader.ReaderArticle
import com.voluene.monobrowser.reader.ReaderBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiTextTest {
    @Test fun articleBecomesPlainTextWithListMarkersAndQuotes() {
        val article = ReaderArticle(
            title = "  A  title ", site = "x.org", byline = "", url = "https://x.org/a", language = "pl",
            blocks = listOf(
                ReaderBlock(BlockKind.HEADING, "Intro"),
                ReaderBlock(BlockKind.PARAGRAPH, "First  paragraph."),
                ReaderBlock(BlockKind.LIST_ITEM, "one"),
                ReaderBlock(BlockKind.QUOTE, "wise words"),
                ReaderBlock(BlockKind.PARAGRAPH, "   "),
            ),
        )
        val page = AiText.fromArticle(article)
        assertEquals("A title", page.title)
        assertEquals("pl", page.language)
        assertEquals("Intro\n\nFirst paragraph.\n\n- one\n\n> wise words", page.text)
        assertFalse(page.isBlank)
        assertTrue(AiText.fromArticle(article.copy(blocks = emptyList())).isBlank)
    }

    @Test fun cleanCollapsesSpacesKeepsParagraphsAndDropsControlCharacters() {
        assertEquals("a b\n\nc", AiText.clean("a   b \n\n\n\n c\u0007"))
        assertEquals("", AiText.clean("  \n \t "))
    }

    @Test fun tokenEstimateIsHighForCjkAndLowerForLatin() {
        assertEquals(0, AiText.estimateTokens(""))
        assertEquals(3, AiText.estimateTokens("123456789"))
        assertEquals(5, AiText.estimateTokens("日本語です"))
        assertTrue(AiText.estimateTokens("日本語日本語日本語") > AiText.estimateTokens("abcdefghi"))
    }

    @Test fun headKeepsShortTextAndCutsAtASentenceOrWord() {
        assertEquals(AiText.Cut("short", false), AiText.head("short", 100))
        val text = "First sentence is here. Second sentence goes on and on without end"
        val cut = AiText.head(text, 40)
        assertTrue(cut.truncated)
        assertEquals("First sentence is here.", cut.text)
        val words = AiText.head("alpha beta gamma delta epsilon", 14)
        assertEquals("alpha beta", words.text)
        assertEquals(AiText.Cut("", true), AiText.head("abc", 0))
    }

    @Test fun headPrefersAParagraphBreak() {
        val text = "Para one is a decent size.\n\nPara two follows and is long enough to be cut."
        assertEquals("Para one is a decent size.", AiText.head(text, 40).text)
    }

    @Test fun speakableDropsListMarkersAndEmphasis() {
        assertEquals(listOf("First point", "Second b", "Plain"), AiText.speakable("- First point\n* **Second** __b__\n3. Plain\n\n"))
        assertEquals(listOf("A bold word", "next"), AiText.speakable("• A **bold** word\n\n2) next"))
    }
}
