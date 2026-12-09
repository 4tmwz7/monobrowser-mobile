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

/** Pure text handling for the AI features: page text, rough token estimates, cutting and choosing what goes into a prompt. */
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

    /** [text] in pieces of at most [maxChars] characters: whole paragraphs where possible, longer ones cut at sentences / words. */
    fun split(text: String, maxChars: Int): List<String> {
        if (text.isBlank()) return emptyList()
        require(maxChars > 0) { "maxChars" }
        val chunks = ArrayList<String>()
        val current = StringBuilder()
        fun flush() {
            if (current.isNotEmpty()) chunks.add(current.toString().trim())
            current.clear()
        }
        for (paragraph in text.split(Regex("\n\\s*\n")).map { it.trim() }.filter { it.isNotEmpty() }) {
            var rest = paragraph
            while (rest.length > maxChars) {
                val cut = head(rest, maxChars)
                flush()
                chunks.add(cut.text.ifEmpty { rest.take(maxChars) })
                rest = rest.substring(cut.text.length.coerceAtLeast(1)).trimStart()
            }
            val extra = (if (current.isEmpty()) 0 else 2) + rest.length
            if (current.length + extra > maxChars) flush()
            if (current.isNotEmpty()) current.append("\n\n")
            current.append(rest)
        }
        flush()
        return chunks.filter { it.isNotEmpty() }
    }

    /**
     * What of [text] to show the model when only [maxChars] fit and [question] is asked: everything when it fits, else the
     * chunks that share the most words with the question (plus the beginning of the page, which says what it is about),
     * in page order, parts left out marked with an ellipsis line.
     */
    fun select(text: String, question: String, maxChars: Int): Cut {
        if (text.length <= maxChars) return Cut(text, false)
        val chunkSize = (maxChars / 4).coerceIn(300, 1500).coerceAtMost(maxChars)
        val chunks = split(text, chunkSize)
        val stems = stems(question)
        val scored = chunks.mapIndexed { index, chunk ->
            val own = stems(chunk)
            val hits = stems.count { it in own }
            Triple(index, chunk, hits * 10 + (if (index == 0) 5 else 0))
        }
        val chosen = HashSet<Int>()
        var used = 10 // the leading / trailing ellipsis lines
        val gap = "\n[…]\n".length
        for ((index, chunk, score) in scored.sortedWith(compareByDescending<Triple<Int, String, Int>> { it.third }.thenBy { it.first })) {
            if (score == 0 && chosen.isNotEmpty()) break
            val cost = chunk.length + gap
            if (used + cost > maxChars) continue
            chosen.add(index)
            used += cost
        }
        if (chosen.isEmpty()) return head(text, maxChars)
        val out = StringBuilder()
        var previous = -1
        for ((index, chunk, _) in scored) {
            if (index !in chosen) continue
            if (out.isNotEmpty()) out.append(if (index == previous + 1) "\n\n" else "\n[…]\n")
            else if (index > 0) out.append("[…]\n")
            out.append(chunk)
            previous = index
        }
        if (previous < chunks.lastIndex) out.append("\n[…]")
        return Cut(out.toString(), true)
    }

    /** The question's words reduced to a crude stem (first 5 letters, no accents) so that inflected Polish forms still match. */
    internal fun stems(text: String): Set<String> =
        Regex("[\\p{L}\\p{N}]{3,}").findAll(fold(text)).map { it.value.take(5) }.filter { it !in STOP_WORDS }.toSet()

    private fun fold(text: String): String = java.text.Normalizer.normalize(text.lowercase(), java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "").replace('ł', 'l')

    private val STOP_WORDS = setOf(
        "the", "and", "for", "what", "which", "who", "how", "why", "when", "where", "that", "this", "with", "about", "from",
        "are", "was", "does", "this", "jest", "czy", "jak", "ktory", "ktora", "ktore", "dlacz", "kiedy", "gdzie", "oraz", "tego",
        "tej", "tym", "ten", "ta", "to", "sie", "czym", "kto", "ile",
    )
}
