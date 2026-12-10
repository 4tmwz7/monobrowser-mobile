package com.voluene.monobrowser.ai

import com.voluene.monobrowser.reader.BlockKind
import com.voluene.monobrowser.reader.ReaderArticle

/** The text of a page as the AI works on it. */
data class PageText(
    val title: String,
    val url: String,
    val text: String,
    /** The page's own language (`<html lang>`), empty when unknown. */
    val language: String = "",
) {
    val isBlank: Boolean get() = text.isBlank()
}

/** Pure text handling for page summaries: page text, rough token estimates and cutting to the model's context. */
object AiText {
    /** The article reader view found, or the page's visible text (see `ReadingController.extractPageText`), as plain text. */
    fun fromArticle(article: ReaderArticle): PageText {
        val lines = article.blocks.mapNotNull { block ->
            val text = clean(block.text).takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            when (block.kind) {
                BlockKind.LIST_ITEM -> "- $text"
                BlockKind.QUOTE -> "> $text"
                else -> text
            }
        }
        return PageText(clean(article.title), article.url, lines.joinToString("\n\n"), article.language)
    }

    /** An answer as paragraphs to read aloud: list markers and Markdown emphasis are not spoken. */
    fun speakable(answer: String): List<String> = answer.lines()
        .map { it.trim().replace(Regex("^([-*•]|\\d+[.)])\\s+"), "").replace("**", "").replace("__", "").trim() }
        .filter { it.isNotEmpty() }

    /** Collapses runs of spaces / non-breaking spaces and drops control characters; keeps line breaks (at most one blank line). */
    fun clean(text: String): String {
        val noControls = text.filter { it == '\n' || it == '\t' || !it.isISOControl() }
        return noControls.replace(' ', ' ').replace(Regex("[ \t]+"), " ")
            .lines().joinToString("\n") { it.trim() }.replace(Regex("\n{3,}"), "\n\n").trim()
    }

    /**
     * Rough token count of [text]. Gemma-style tokenizers need about a token per 3-4 letters of Latin text (Polish with its
     * accents is on the dear side) and about one per Han / Kana / Hangul character; counted a little high on purpose.
     */
    fun estimateTokens(text: String): Int {
        var cjk = 0
        var other = 0
        for (ch in text) if (isCjk(ch)) cjk++ else other++
        return cjk + Math.ceil(other / CHARS_PER_TOKEN.toDouble()).toInt()
    }

    private fun isCjk(ch: Char): Boolean = ch in '぀'..'ヿ' || ch in '㐀'..'䶿' || ch in '一'..'鿿' || ch in '가'..'힯'

    /** Characters of (Latin) text that go into one token, as assumed when sizing a prompt (a little low = safe). */
    const val CHARS_PER_TOKEN = 3.0f

    /** The text cut to at most [maxChars] characters at a paragraph, else sentence, else word boundary. */
    fun head(text: String, maxChars: Int): Cut {
        if (text.length <= maxChars) return Cut(text, false)
        if (maxChars <= 0) return Cut("", text.isNotEmpty())
        val window = text.substring(0, maxChars)
        val floor = maxChars / 2
        val end = listOf(window.lastIndexOf("\n\n"), window.lastIndexOf(". ").let { if (it >= 0) it + 1 else it }, window.lastIndexOf(' '))
            .firstOrNull { it >= floor } ?: maxChars
        return Cut(window.substring(0, end).trimEnd(), true)
    }

    data class Cut(val text: String, val truncated: Boolean)
}
