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

    @Test fun splitKeepsParagraphsTogetherAndCutsLongOnes() {
        val chunks = AiText.split("aaa\n\nbbb\n\nccc", 8)
        assertEquals(listOf("aaa\n\nbbb", "ccc"), chunks)
        val long = AiText.split("word ".repeat(100).trim(), 50)
        assertTrue(long.all { it.length <= 50 })
        assertEquals(100, long.joinToString(" ").split(" ").size)
        assertEquals(emptyList<String>(), AiText.split("  ", 10))
    }

    @Test fun selectReturnsEverythingThatFits() {
        assertEquals(AiText.Cut("tiny page", false), AiText.select("tiny page", "what?", 100))
    }

    @Test fun selectPicksTheChunksThatMatchTheQuestionInPageOrder() {
        val filler = { n: Int -> "Filler paragraph number $n talks about nothing in particular at all. ".repeat(6).trim() }
        val text = listOf(
            "Intro: this page is about gardens.",
            filler(1), filler(2),
            "Tulips need well drained soil and plenty of sun in spring.",
            filler(3), filler(4), filler(5),
            "The warranty lasts 24 months from purchase.",
            filler(6),
        ).joinToString("\n\n")
        val cut = AiText.select(text, "How long does the warranty last?", 500)
        assertTrue(cut.truncated)
        assertTrue(cut.text.length <= 500)
        assertTrue(cut.text.contains("warranty lasts 24 months"))
        assertTrue(cut.text.startsWith("Intro: this page is about gardens."))
        assertFalse(cut.text.contains("Tulips"))
    }

    @Test fun selectMatchesInflectedPolishWordsWithoutAccents() {
        val text = listOf("Wstep o ogrodzie.", "Gwarancja trwa dwadziescia cztery miesiace od zakupu produktu. ".repeat(8)) +
            List(6) { "Zupelnie inny akapit numer $it bez znaczenia dla pytania. ".repeat(8) }
        val cut = AiText.select(text.joinToString("\n\n"), "Jak długo trwa gwarancję?", 700)
        assertTrue(cut.text.contains("Gwarancja trwa"))
    }

    @Test fun stemsFoldAccentsAndDropStopWords() {
        assertEquals(setOf("gwara", "dlugo", "trwa"), AiText.stems("Jak długo trwa gwarancja?"))
        assertTrue(AiText.stems("jak").isEmpty())
        assertEquals(setOf("lodz"), AiText.stems("Łódź"))
    }

    @Test fun speakableDropsListMarkersAndEmphasis() {
        assertEquals(listOf("First point", "Second b", "Plain"), AiText.speakable("- First point\n* **Second** __b__\n3. Plain\n\n"))
        assertEquals(listOf("A bold word", "next"), AiText.speakable("• A **bold** word\n\n2) next"))
    }
}
