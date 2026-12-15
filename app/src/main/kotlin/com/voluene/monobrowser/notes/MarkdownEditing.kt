package com.voluene.monobrowser.notes

/**
 * Text plus selection ([start]..[end] in any order; equal = a caret). The editor's toolbar actions are pure functions
 * from one [TextState] to the next, so they can be unit-tested without a UI.
 */
data class TextState(val text: String, val start: Int, val end: Int = start) {
    val min: Int get() = minOf(start, end).coerceIn(0, text.length)
    val max: Int get() = maxOf(start, end).coerceIn(0, text.length)
    val hasSelection: Boolean get() = min != max
    val selected: String get() = text.substring(min, max)

    fun withCaret(offset: Int) = copy(start = offset, end = offset)
}

/** Kinds of line prefix the toolbar toggles. */
enum class LineKind { BULLET, NUMBERED, TASK, QUOTE }

/** Markdown editing operations of the notes editor (formatting toolbar, smart Enter, task toggling). */
object MarkdownEditing {
    // ---- inline wrapping ----------------------------------------------------------------------------------------------

    /**
     * Wraps the selection in [marker] (`**`, `*`, `` ` ``), or removes the markers when the selection is already wrapped
     * (inside or right around it). With a caret only, the word around it is used; at a gap, an empty pair is inserted
     * and the caret placed between the markers.
     */
    fun toggleWrap(state: TextState, marker: String): TextState {
        var s = state
        if (!s.hasSelection) {
            val word = wordAround(s.text, s.min)
            if (word != null) s = TextState(s.text, word.first, word.second)
        }
        val text = s.text
        val a = s.min
        val b = s.max
        val m = marker.length
        // Already wrapped inside the selection: **abc** -> abc
        if (b - a >= 2 * m && text.startsWith(marker, a) && text.startsWith(marker, b - m) && isExactMarkerAt(text, a, marker) && isExactMarkerAt(text, b - m, marker)) {
            val inner = text.substring(a + m, b - m)
            return TextState(text.substring(0, a) + inner + text.substring(b), a, a + inner.length)
        }
        // Wrapped right around the selection: **|abc|** -> |abc|
        if (a >= m && b + m <= text.length && text.startsWith(marker, a - m) && text.startsWith(marker, b) &&
            isExactMarkerAt(text, a - m, marker) && isExactMarkerAt(text, b, marker)
        ) {
            return TextState(text.substring(0, a - m) + text.substring(a, b) + text.substring(b + m), a - m, b - m)
        }
        // Caret alone between an empty pair: **|** -> |
        if (a == b && a >= m && text.startsWith(marker, a - m) && text.startsWith(marker, a)) {
            return TextState(text.substring(0, a - m) + text.substring(a + m), a - m)
        }
        val wrapped = text.substring(0, a) + marker + text.substring(a, b) + marker + text.substring(b)
        return TextState(wrapped, a + m, b + m)
    }

    /** A lone `*` must not be one half of a `**` pair (bold is not italic). */
    private fun isExactMarkerAt(text: String, at: Int, marker: String): Boolean {
        if (marker != "*") return true
        val before = text.getOrNull(at - 1)
        val after = text.getOrNull(at + 1)
        return before != '*' && after != '*'
    }

    private fun wordAround(text: String, offset: Int): Pair<Int, Int>? {
        fun isWord(c: Char) = c.isLetterOrDigit() || c == '_'
        var s = offset
        var e = offset
        while (s > 0 && isWord(text[s - 1])) s--
        while (e < text.length && isWord(text[e])) e++
        return if (e > s) s to e else null
    }

    // ---- headings -----------------------------------------------------------------------------------------------------

    private val HEADING_PREFIX = Regex("^(#{1,6})[ \t]+")

    /** Heading level (1..6) of the line [line], 0 when it is not a heading. */
    fun headingLevel(line: String): Int = HEADING_PREFIX.find(line)?.groupValues?.get(1)?.length ?: 0

    /** Cycles the heading level of the caret's line: none → H1 → H2 → H3 → none. */
    fun cycleHeading(state: TextState): TextState {
        val text = state.text
        val lineStart = lineStart(text, state.min)
        val lineEnd = lineEnd(text, state.min)
        val line = text.substring(lineStart, lineEnd)
        val level = headingLevel(line)
        val next = if (level in 0..2) level + 1 else 0
        val oldPrefix = HEADING_PREFIX.find(line)?.value?.length ?: 0
        val newPrefix = if (next == 0) "" else "#".repeat(next) + " "
        return applyEdits(state, listOf(Edit(lineStart, lineStart + oldPrefix, newPrefix)))
    }

    // ---- line prefixes (lists, tasks, quotes) -------------------------------------------------------------------------

    private val LINE_PREFIX = Regex("^([ \t]*)(- \\[[ xX]\\][ \t]+|[-*+][ \t]+|\\d+[.)][ \t]+|>[ \t]?)")

    private class Prefixed(val indent: Int, val prefixLen: Int, val kind: LineKind?)

    private fun parsePrefix(line: String): Prefixed {
        val m = LINE_PREFIX.find(line) ?: return Prefixed(line.takeWhile { it == ' ' || it == '\t' }.length, 0, null)
        val indent = m.groupValues[1].length
        val marker = m.groupValues[2]
        val kind = when {
            marker.startsWith("- [") -> LineKind.TASK
            marker.startsWith(">") -> LineKind.QUOTE
            marker[0].isDigit() -> LineKind.NUMBERED
            else -> LineKind.BULLET
        }
        return Prefixed(indent, m.value.length - indent, kind)
    }

    /**
     * Toggles [kind] on every line the selection touches: when all of them (blank lines aside) already have it, it is
     * removed; otherwise it is set (replacing another list kind). Numbered lines are counted from 1.
     */
    fun toggleLinePrefix(state: TextState, kind: LineKind): TextState {
        val text = state.text
        val from = lineStart(text, state.min)
        // A selection ending right after a line break does not include the next line.
        val lastOffset = if (state.hasSelection && state.max > state.min && text.getOrNull(state.max - 1) == '\n') state.max - 1 else state.max
        val to = lineEnd(text, lastOffset)
        val lines = ArrayList<Pair<Int, String>>() // start offset, content
        var pos = from
        while (pos <= to) {
            val end = lineEnd(text, pos)
            lines.add(pos to text.substring(pos, end))
            if (end >= to) break
            pos = end + 1
        }
        val multi = lines.size > 1
        val candidates = lines.filter { !multi || it.second.isNotBlank() }
        val allHave = candidates.isNotEmpty() && candidates.all { parsePrefix(it.second).kind == kind }
        val edits = ArrayList<Edit>()
        var number = 1
        for ((start, line) in candidates) {
            val p = parsePrefix(line)
            val replaceFrom = start + p.indent
            val replaceTo = replaceFrom + p.prefixLen
            val newPrefix = if (allHave) "" else when (kind) {
                LineKind.BULLET -> "- "
                LineKind.NUMBERED -> "${number++}. "
                LineKind.TASK -> "- [ ] "
                LineKind.QUOTE -> "> "
            }
            // Keep a task's checked state when it stays a task (cannot happen here) - nothing else to carry over.
            edits.add(Edit(replaceFrom, replaceTo, newPrefix))
        }
        return applyEdits(state, edits)
    }

    // ---- inserting ----------------------------------------------------------------------------------------------------

    /** Replaces the selection with `[label](url)` (the selection is the label unless [label] is given). Caret ends after it. */
    fun insertLink(state: TextState, url: String, label: String = state.selected): TextState {
        val cleanLabel = label.replace('[', '(').replace(']', ')').replace('\n', ' ').trim().ifEmpty { url }
        val link = "[$cleanLabel]($url)"
        val text = state.text.substring(0, state.min) + link + state.text.substring(state.max)
        return TextState(text, state.min + link.length)
    }

    /**
     * What the user typed in the link dialog as an address: blank stays blank; `www.x.org` and `x.org/page` get `https://`;
     * anything with a scheme (`https:`, `mailto:`, `tel:`) is kept; spaces are dropped.
     */
    fun normalizeUrl(input: String): String {
        val url = input.trim().filterNot { it.isWhitespace() }
        if (url.isEmpty()) return ""
        if (Regex("^[A-Za-z][A-Za-z0-9+.-]*:").containsMatchIn(url) && !Regex("^[A-Za-z0-9.-]+:\\d+(/|$)").containsMatchIn(url)) return url
        return "https://$url"
    }

    /** True for text worth offering as the address of a link (an http(s) URL on one line). */
    fun looksLikeUrl(text: String): Boolean {
        val t = text.trim()
        return t.length in 8..2_000 && t.none { it.isWhitespace() } && (t.startsWith("http://", true) || t.startsWith("https://", true))
    }

    /** `#` for a tag at the caret (a space first when it would stick to a word); a selected word becomes a tag. */
    fun insertTag(state: TextState): TextState {
        val text = state.text
        if (state.hasSelection) {
            val sel = state.selected
            if (sel.isNotBlank() && sel.none { it.isWhitespace() } && !sel.startsWith("#")) {
                return TextState(text.substring(0, state.min) + "#" + sel + text.substring(state.max), state.min + 1, state.max + 1)
            }
        }
        val needSpace = state.min > 0 && !text[state.min - 1].isWhitespace() && text[state.min - 1] !in "([{"
        val insert = if (needSpace) " #" else "#"
        return TextState(text.substring(0, state.min) + insert + text.substring(state.max), state.min + insert.length)
    }

    /** Inserts [piece] at the caret on a line of its own (a line break before it unless the caret is at a line start). */
    fun insertOnOwnLine(state: TextState, piece: String): TextState {
        val text = state.text
        val atLineStart = state.min == 0 || text[state.min - 1] == '\n'
        val prefix = if (atLineStart) "" else "\n"
        val insert = prefix + piece
        return TextState(text.substring(0, state.min) + insert + text.substring(state.max), state.min + insert.length)
    }

    /** `[title](url)` as one Markdown link (or the bare URL when the title is blank or the URL itself). */
    fun pageLink(title: String, url: String): String {
        val label = title.replace(Regex("\\s+"), " ").trim().replace('[', '(').replace(']', ')')
        return if (label.isEmpty() || label == url) url else "[$label]($url)"
    }

    // ---- smart Enter --------------------------------------------------------------------------------------------------

    private val LIST_LINE = Regex("^([ \t]*)(- \\[[ xX]\\][ \t]+|[-*+][ \t]+|(\\d+)([.)])[ \t]+|>[ \t]?)(.*)$")

    /**
     * [state] is the text right after a line break was typed at the caret. Continues a list: `- `, `1. ` → `2. `, `- [ ] `
     * and `> ` repeat on the new line; a line break after an empty item ends the list (the marker is removed and no new
     * line starts). Returns null when the previous line is not a list item (the line break stays as typed).
     */
    fun onNewline(state: TextState): TextState? {
        val text = state.text
        val caret = state.min
        if (state.hasSelection || caret == 0 || text[caret - 1] != '\n') return null
        val prevStart = lineStart(text, caret - 1)
        val prev = text.substring(prevStart, caret - 1)
        val m = LIST_LINE.matchEntire(prev) ?: return null
        val indent = m.groupValues[1]
        val marker = m.groupValues[2]
        val rest = m.groupValues[5]
        // Not a real item: "- " typed alone is a list marker, but "---" or "**bold**" would not match LIST_LINE here.
        if (rest.isBlank()) {
            // Empty item + Enter: end of the list. The line (and the line break) are removed.
            val newText = text.substring(0, prevStart) + text.substring(caret)
            return TextState(newText, prevStart)
        }
        // Enter right after the marker of an item with text in front of the caret is handled as a normal split.
        val next = when {
            marker.startsWith("- [") -> "- [ ] "
            marker.startsWith(">") -> "> "
            m.groupValues[3].isNotEmpty() -> "${m.groupValues[3].toLongOrNull()?.plus(1) ?: 1}${m.groupValues[4]} "
            else -> marker.takeWhile { !it.isWhitespace() } + " "
        }
        val insert = indent + next
        return TextState(text.substring(0, caret) + insert + text.substring(caret), caret + insert.length)
    }

    // ---- tasks in the preview ----------------------------------------------------------------------------------------

    private val TASK_LINE = Regex("^([ \t]*[-*+][ \t]+\\[)([ xX])(\\][ \t])")

    /** Flips the checkbox on line [lineIndex] (0-based, lines split like [MarkdownLite]); null when it is not a task. */
    fun toggleTask(text: String, lineIndex: Int): String? {
        var start = 0
        var index = 0
        // Line breaks: \r\n, \r or \n, like MarkdownLite.parse.
        while (index < lineIndex) {
            val n = nextBreak(text, start) ?: return null
            start = n.second
            index++
        }
        val end = nextBreak(text, start)?.first ?: text.length
        val line = text.substring(start, end)
        val m = TASK_LINE.find(line) ?: return null
        val box = m.groups[2]!!.range.first
        val flipped = if (line[box] == ' ') 'x' else ' '
        return text.substring(0, start + box) + flipped + text.substring(start + box + 1)
    }

    /** Position of the next line break at or after [from]: (index of the break, index after it). */
    private fun nextBreak(text: String, from: Int): Pair<Int, Int>? {
        var i = from
        while (i < text.length) {
            val c = text[i]
            if (c == '\n') return i to i + 1
            if (c == '\r') return i to if (text.getOrNull(i + 1) == '\n') i + 2 else i + 1
            i++
        }
        return null
    }

    // ---- statistics / search --------------------------------------------------------------------------------------------

    /** Number of words (runs of non-blank characters that contain a letter or digit; a ticked box `[x]` is not one). */
    fun wordCount(text: String): Int {
        var count = 0
        var start = -1
        var hasLetter = false
        for (i in 0..text.length) {
            val c = if (i < text.length) text[i] else ' '
            if (c.isWhitespace()) {
                val tickedBox = start >= 0 && i - start == 3 && text[start] == '[' && text[start + 1] in "xX" && text[start + 2] == ']'
                if (hasLetter && !tickedBox) count++
                start = -1
                hasLetter = false
            } else {
                if (start < 0) start = i
                if (c.isLetterOrDigit()) hasLetter = true
            }
        }
        return count
    }

    /** Start offsets of [query] in [text] (case-insensitive, non-overlapping); empty for a blank query. Capped for huge notes. */
    fun findAll(text: String, query: String, limit: Int = 2_000): List<Int> {
        if (query.isEmpty()) return emptyList()
        val out = ArrayList<Int>()
        var from = 0
        while (out.size < limit) {
            val at = text.indexOf(query, from, ignoreCase = true)
            if (at < 0) break
            out.add(at)
            from = at + query.length
        }
        return out
    }

    // ---- helpers --------------------------------------------------------------------------------------------------------

    fun lineStart(text: String, offset: Int): Int {
        var i = offset.coerceIn(0, text.length)
        while (i > 0 && text[i - 1] != '\n') i--
        return i
    }

    fun lineEnd(text: String, offset: Int): Int {
        var i = offset.coerceIn(0, text.length)
        while (i < text.length && text[i] != '\n') i++
        return i
    }

    /** Replacement of text[from, to) by [replacement]. */
    class Edit(val from: Int, val to: Int, val replacement: String)

    /**
     * Applies non-overlapping [edits] (ascending) and keeps the selection: offsets after an edit move with it, offsets
     * inside a replaced range go to the end of its replacement.
     */
    fun applyEdits(state: TextState, edits: List<Edit>): TextState {
        if (edits.isEmpty()) return state
        val sb = StringBuilder()
        var cursor = 0
        for (e in edits) {
            sb.append(state.text, cursor, e.from).append(e.replacement)
            cursor = e.to
        }
        sb.append(state.text, cursor, state.text.length)
        fun map(offset: Int): Int {
            var shift = 0
            for (e in edits) {
                val delta = e.replacement.length - (e.to - e.from)
                when {
                    offset >= e.to -> shift += delta
                    offset > e.from -> return e.from + shift + e.replacement.length
                    else -> return offset + shift
                }
            }
            return offset + shift
        }
        return TextState(sb.toString(), map(state.start), map(state.end))
    }
}
