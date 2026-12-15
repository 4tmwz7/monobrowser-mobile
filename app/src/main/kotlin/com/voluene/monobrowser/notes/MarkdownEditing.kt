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
        if (a == b && a >= m && text.startsWith(marker, a - m) && text.startsWith(marker, a) && isEmptyPair(text, a, marker)) {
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

    /** With `*` around the caret: an italic pair only for an odd number of stars (`*|*`, `***|***`, not the bold `**|**`). */
    private fun isEmptyPair(text: String, caret: Int, marker: String): Boolean {
        if (marker != "*") return true
        var before = 0
        while (before < caret && text[caret - 1 - before] == '*') before++
        var after = 0
        while (caret + after < text.length && text[caret + after] == '*') after++
        return minOf(before, after) % 2 == 1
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

    private val LINE_PREFIX = Regex("^([ \t]*)([-*+][ \t]+\\[[ xX]\\][ \t]+|[-*+][ \t]+|\\d+[.)][ \t]+|>[ \t]?)")

    private class Prefixed(val indent: Int, val prefixLen: Int, val kind: LineKind?)

    private fun parsePrefix(line: String): Prefixed {
        val m = LINE_PREFIX.find(line) ?: return Prefixed(line.takeWhile { it == ' ' || it == '\t' }.length, 0, null)
        val indent = m.groupValues[1].length
        val marker = m.groupValues[2]
        val kind = when {
            '[' in marker -> LineKind.TASK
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
            // A line that is already a task keeps its box (ticked or not) when the others become tasks too.
            if (!allHave && kind == LineKind.TASK && p.kind == LineKind.TASK) continue
            val replaceFrom = start + p.indent
            val replaceTo = replaceFrom + p.prefixLen
            val newPrefix = if (allHave) "" else when (kind) {
                LineKind.BULLET -> "- "
                LineKind.NUMBERED -> "${number++}. "
                LineKind.TASK -> "- [ ] "
                LineKind.QUOTE -> "> "
            }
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

    private val SCHEME = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")
    private val HOST_AND_PORT = Regex("^[A-Za-z0-9.-]+:\\d+(/|$)")

    /**
     * What the user typed in the link dialog as an address: blank stays blank; `www.x.org` and `x.org/page` get `https://`;
     * anything with a scheme (`https:`, `mailto:`, `tel:`) is kept; spaces are dropped.
     */
    fun normalizeUrl(input: String): String {
        val url = input.trim().filterNot { it.isWhitespace() }
        if (url.isEmpty()) return ""
        if (SCHEME.containsMatchIn(url) && !HOST_AND_PORT.containsMatchIn(url)) return url
        return "https://$url"
    }

    /** True for text worth offering as the address of a link (an http(s) URL on one line). */
    fun looksLikeUrl(text: String): Boolean {
        val t = text.trim()
        return t.length in 8..2_000 && t.none { it.isWhitespace() } && (t.startsWith("http://", true) || t.startsWith("https://", true))
    }

    /**
     * `#` for a tag at the caret (a space first when it would stick to a word). With a selection nothing is ever removed:
     * the `#` goes in front of its first non-blank character, and nothing happens when that cannot start a tag (it is
     * one already, punctuation, or the selection is blank).
     */
    fun insertTag(state: TextState): TextState {
        val text = state.text
        if (state.hasSelection) {
            var at = state.min
            while (at < state.max && text[at].isWhitespace()) at++
            if (at == state.max || !text[at].isLetterOrDigit() || text.getOrNull(at - 1) == '#') return state
            return applyEdits(state, listOf(Edit(at, at, "#"))).let { TextState(it.text, at + 1, state.max + 1) }
        }
        val needSpace = state.min > 0 && !text[state.min - 1].isWhitespace() && text[state.min - 1] !in "([{"
        val insert = if (needSpace) " #" else "#"
        return TextState(text.substring(0, state.min) + insert + text.substring(state.max), state.min + insert.length)
    }

    // ---- smart Enter --------------------------------------------------------------------------------------------------

    private val LIST_LINE = Regex("^([ \t]*)([-*+][ \t]+\\[[ xX]\\][ \t]+|[-*+][ \t]+|(\\d+)([.)])[ \t]+|>[ \t]?)(.*)$")

    /**
     * Whether the change from [old] to [new] (caret now at [caret]) is Enter: exactly one line break typed at the caret,
     * or the keyboard correcting the word it is composing ([composingStart]..[composingEnd] in [old], -1 = none) and
     * adding the line break in the same step. A paste is not.
     */
    fun isEnter(old: String, new: String, caret: Int, composingStart: Int = -1, composingEnd: Int = -1): Boolean {
        if (caret <= 0 || caret > new.length || new[caret - 1] != '\n') return false
        if (new.length == old.length + 1 && new.removeRange(caret - 1, caret) == old) return true
        if (composingStart < 0 || composingEnd < composingStart || composingEnd > old.length || caret - 1 < composingStart) return false
        val corrected = new.substring(composingStart, caret - 1)
        // A correction stays about as long as the composed word.
        if (corrected.length > composingEnd - composingStart + MAX_CORRECTION_GROWTH || '\n' in corrected) return false
        if ('\n' in old.substring(composingStart, composingEnd)) return false
        return new.regionMatches(0, old, 0, composingStart) && new.substring(caret) == old.substring(composingEnd)
    }

    private const val MAX_CORRECTION_GROWTH = 8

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
            '[' in marker -> "${marker[0]} [ ] "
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
