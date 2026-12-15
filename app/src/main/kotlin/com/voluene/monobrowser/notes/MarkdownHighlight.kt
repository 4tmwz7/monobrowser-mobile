package com.voluene.monobrowser.notes

/** One styled range of the note text, `[start, end)`. [level] is the heading level for [Kind.HEADING] (1..6). */
data class HlSpan(val start: Int, val end: Int, val kind: Kind, val level: Int = 0) {
    enum class Kind {
        /** Markdown punctuation (`**`, `#`, `- `, backticks, link brackets/URL): dimmed, never hidden. */
        MARKER,
        BOLD,
        ITALIC,
        /** Inline code or a line of a fenced block (monospace). */
        CODE,
        /** The text of `[text](url)` and bare URLs. */
        LINK,
        /** Whole heading line (bigger, bold). */
        HEADING,
        /** Whole quote line. */
        QUOTE,
        TAG,
        /** The text of a checked task (struck through, dimmed). */
        DONE,
    }
}

/**
 * Finds the spans the live editor styles (bold, italic, headings, code, links, tags, quotes, checked tasks). Markers
 * keep their characters, only their colour changes, so the caret and the selection behave exactly as in plain text.
 * Works line by line with small regexes and is linear in the text length (notes up to ~50 kB take a few milliseconds).
 */
object MarkdownHighlight {
    private val FENCE = Regex("^\\s*```")
    private val HEADING = Regex("^(#{1,6})([ \t]+)")
    private val CLOSING_HASHES = Regex("[ \t]+#+[ \t]*$")
    private val QUOTE = Regex("^([ \t]*>[ \t]?)")
    private val LIST = Regex("^([ \t]*(?:[-*+]|\\d+[.)])[ \t]+)(\\[[ xX]\\][ \t]+)?")
    private val RULE = Regex("^\\s*([-*_])(\\s*\\1){2,}\\s*$")
    private val CODE_SPAN = Regex("(`+)([^`\\n]+?)\\1")
    private val LINK = Regex("\\[([^\\]\\n]+)\\]\\(([^)\\s]+)\\)")
    private val BARE_URL = Regex("https?://[^\\s<>\"'`]+")
    private val URL_TRAIL = Regex("[.,;:)\\]]+$")
    // Same shapes as MarkdownLite, so what is styled while typing is what the preview renders.
    private val BOLD = Regex("\\*\\*([^*\\n]+)\\*\\*")
    private val ITALIC = Regex("(^|[^*\\w])\\*([^*\\n]+)\\*(?![*\\w])")
    private val TAG = Regex("(?:^|(?<=[\\s(\\[{,;]))#([\\p{L}\\p{N}][\\p{L}\\p{N}_/-]{0,49})")

    fun spans(text: String): List<HlSpan> {
        val out = ArrayList<HlSpan>()
        var fenced = false
        var lineStart = 0
        while (lineStart <= text.length) {
            var lineEnd = text.indexOf('\n', lineStart)
            if (lineEnd < 0) lineEnd = text.length
            val line = text.substring(lineStart, lineEnd)
            if (FENCE.containsMatchIn(line)) {
                out.add(HlSpan(lineStart, lineEnd, HlSpan.Kind.CODE))
                out.add(HlSpan(lineStart, lineEnd, HlSpan.Kind.MARKER))
                fenced = !fenced
            } else if (fenced) {
                if (line.isNotEmpty()) out.add(HlSpan(lineStart, lineEnd, HlSpan.Kind.CODE))
            } else if (line.isNotEmpty()) {
                line(line, lineStart, out)
            }
            lineStart = lineEnd + 1
        }
        return out
    }

    private fun line(line: String, base: Int, out: MutableList<HlSpan>) {
        var contentStart = 0
        val heading = HEADING.find(line)
        if (heading != null) {
            out.add(HlSpan(base, base + line.length, HlSpan.Kind.HEADING, heading.groupValues[1].length))
            out.add(HlSpan(base, base + heading.value.length, HlSpan.Kind.MARKER))
            contentStart = heading.value.length
            // A closing `##` is a marker too.
            val trailing = CLOSING_HASHES.find(line, contentStart)
            if (trailing != null) out.add(HlSpan(base + trailing.range.first, base + line.length, HlSpan.Kind.MARKER))
        } else if (RULE.matches(line)) {
            out.add(HlSpan(base, base + line.length, HlSpan.Kind.MARKER))
            return
        } else {
            val quote = QUOTE.find(line)
            if (quote != null) {
                out.add(HlSpan(base, base + line.length, HlSpan.Kind.QUOTE))
                out.add(HlSpan(base, base + quote.value.length, HlSpan.Kind.MARKER))
                contentStart = quote.value.length
            } else {
                val list = LIST.find(line)
                if (list != null) {
                    out.add(HlSpan(base, base + list.groupValues[1].length, HlSpan.Kind.MARKER))
                    val box = list.groupValues[2]
                    if (box.isNotEmpty()) {
                        val boxStart = list.groupValues[1].length
                        out.add(HlSpan(base + boxStart, base + boxStart + box.length, HlSpan.Kind.MARKER))
                        if (box[1] != ' ') out.add(HlSpan(base + list.value.length, base + line.length, HlSpan.Kind.DONE))
                    }
                    contentStart = list.value.length
                }
            }
        }
        inline(line, contentStart, base, out)
    }

    /** Inline spans of [line] from [from] on: code first (its content is literal), then links, URLs, bold, italic, tags. */
    private fun inline(line: String, from: Int, base: Int, out: MutableList<HlSpan>) {
        if (from >= line.length) return
        // Work on a copy where code spans are blanked out, so `**` inside code is not bold. The line's prefix is blanked
        // too and the copy searched from its start: a regex that looks at the character before (italic) would otherwise
        // miss a match right at [from].
        val masked = StringBuilder(line)
        for (i in 0 until from) masked.setCharAt(i, ' ')
        for (m in CODE_SPAN.findAll(line, from)) {
            val ticks = m.groupValues[1].length
            out.add(HlSpan(base + m.range.first, base + m.range.last + 1, HlSpan.Kind.CODE))
            out.add(HlSpan(base + m.range.first, base + m.range.first + ticks, HlSpan.Kind.MARKER))
            out.add(HlSpan(base + m.range.last + 1 - ticks, base + m.range.last + 1, HlSpan.Kind.MARKER))
            for (i in m.range) masked.setCharAt(i, ' ')
        }
        var text = masked.toString()
        for (m in LINK.findAll(text)) {
            val labelStart = m.range.first + 1
            val labelEnd = labelStart + m.groupValues[1].length
            out.add(HlSpan(base + m.range.first, base + labelStart, HlSpan.Kind.MARKER))
            out.add(HlSpan(base + labelStart, base + labelEnd, HlSpan.Kind.LINK))
            out.add(HlSpan(base + labelEnd, base + m.range.last + 1, HlSpan.Kind.MARKER)) // ](url)
        }
        // The rest of the line (not inside a link's brackets/URL) may hold bare URLs, bold, italic and tags. Link
        // parts are blanked so the URL inside `(…)` is not styled a second time.
        val chars = StringBuilder(text)
        for (m in LINK.findAll(text)) for (i in m.range) chars.setCharAt(i, ' ')
        text = chars.toString()
        for (m in BARE_URL.findAll(text)) {
            val trail = URL_TRAIL.find(m.value)?.value?.length ?: 0
            out.add(HlSpan(base + m.range.first, base + m.range.last + 1 - trail, HlSpan.Kind.LINK))
        }
        for (m in BOLD.findAll(text)) {
            val len = 2
            out.add(HlSpan(base + m.range.first + len, base + m.range.last + 1 - len, HlSpan.Kind.BOLD))
            out.add(HlSpan(base + m.range.first, base + m.range.first + len, HlSpan.Kind.MARKER))
            out.add(HlSpan(base + m.range.last + 1 - len, base + m.range.last + 1, HlSpan.Kind.MARKER))
        }
        for (m in ITALIC.findAll(text)) {
            val prefixLen = m.groupValues[1].length
            val content = m.groupValues[2]
            val open = m.range.first + prefixLen
            out.add(HlSpan(base + open + 1, base + open + 1 + content.length, HlSpan.Kind.ITALIC))
            out.add(HlSpan(base + open, base + open + 1, HlSpan.Kind.MARKER))
            out.add(HlSpan(base + open + 1 + content.length, base + open + 2 + content.length, HlSpan.Kind.MARKER))
        }
        for (m in TAG.findAll(text)) {
            val g = m.groups[1]!!
            out.add(HlSpan(base + m.range.first, base + g.range.last + 1, HlSpan.Kind.TAG))
        }
    }
}
