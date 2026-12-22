package com.voluene.monobrowser.notes

/** Pure helpers for note text (unit-tested). */
object NoteText {
    const val MAX_CHARS = 200_000
    private const val MAX_TITLE = 80
    const val MAX_PREVIEW = 120

    private val LEADING_MARKUP = Regex("^\\s*(#{1,6}\\s+|>\\s*|[-*+]\\s+|\\d+[.)]\\s+)+")

    /** First non-blank line without leading Markdown markers; empty for a blank note. */
    fun title(text: String): String {
        val line = text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() && !it.startsWith("```") } ?: return ""
        return line.replace(LEADING_MARKUP, "").trim().take(MAX_TITLE)
    }

    /** The first content after the title line, flattened to one line. */
    fun preview(text: String): String {
        // Stops once the preview is full (runs on every keystroke, notes can be long).
        val out = StringBuilder()
        for (line in text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.drop(1)) {
            if (COMMENT_LINE.matches(line)) continue
            if (out.isNotEmpty()) out.append(' ')
            out.append(line)
            if (out.length >= MAX_PREVIEW) break
        }
        return out.take(MAX_PREVIEW).toString()
    }

    /** Appends a link to a page as a list item, keeping the file tidy (single trailing newline). */
    fun appendPage(existing: String, pageTitle: String, url: String): String {
        val label = pageTitle.replace(Regex("\\s+"), " ").trim().replace('[', '(').replace(']', ')')
        val item = if (label.isBlank() || label == url) "- $url" else "- [$label]($url)"
        val base = existing.trimEnd('\n', ' ', '\t')
        return if (base.isEmpty()) "$item\n" else "$base\n$item\n"
    }

    /** Appends selected text as a quote with the page it came from (the page link as in [appendPage]). */
    fun appendQuote(existing: String, quote: String, pageTitle: String, url: String): String {
        val lines = quote.trim().lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return appendPage(existing, pageTitle, url)
        val label = pageTitle.replace(Regex("\\s+"), " ").trim().replace('[', '(').replace(']', ')')
        val source = if (label.isBlank() || label == url) url else "[$label]($url)"
        val block = lines.joinToString("\n") { "> $it" } + "\n> — $source"
        val base = existing.trimEnd('\n', ' ', '\t')
        return if (base.isEmpty()) "$block\n" else "$base\n\n$block\n"
    }

    /** Id of the note that keeps [text] when two devices edited the same note: the same text gives the same id everywhere. */
    fun conflictId(text: String): String = "c-" + java.security.MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray()).take(12).joinToString("") { "%02x".format(it) }

    /**
     * Whether an edit may be taken: a note does not grow past [MAX_CHARS] in the editor. A longer one (written on another
     * device) is kept whole and can be shortened, never cut silently.
     */
    fun fits(old: String, new: String): Boolean = new.length <= MAX_CHARS || new.length <= old.length

    /**
     * `#tags` in a note: `#` right after a space / line start / bracket, then a letter or digit, then letters, digits,
     * `_`, `-` or `/` (`#work`, `#books/2026`). Headings (`# Title`), `#` in URLs (`page#part`), `&#38;` and text in
     * code (fenced blocks and `inline code`) are not tags. Lower case, in order of appearance, without repeats. The
     * file stays plain Markdown, so the desktop sees the same text.
     */
    fun tags(text: String): List<String> {
        val result = LinkedHashSet<String>()
        var fenced = false
        for (line in text.lineSequence()) {
            if (line.trimStart().startsWith("```")) { fenced = !fenced; continue }
            if (fenced) continue
            val plain = INLINE_CODE.replace(line, " ")
            TAG.findAll(plain).forEach { m -> result.add(m.groupValues[1].trimEnd('/', '-').lowercase()) }
            if (result.size >= MAX_TAGS) break
        }
        return result.filter { it.isNotEmpty() }.take(MAX_TAGS)
    }

    /** Folded text for search: lower case, accents removed (ł → l), whitespace collapsed. */
    fun searchKey(text: String): String = fold(text)

    /** Every word of [query] appears in the note (title or body; case and accents ignored). Blank matches all. */
    fun matches(meta: NoteMeta, query: String): Boolean {
        val words = fold(query).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return true
        val haystack = meta.searchKey.ifEmpty { fold(meta.title + " " + meta.preview) }
        return words.all { haystack.contains(it) }
    }

    /** Notes with [tag] (null = all), then [query]; the order of [notes] is kept. */
    fun filter(notes: List<NoteMeta>, tag: String?, query: String): List<NoteMeta> =
        notes.filter { (tag == null || tag in it.tags) && matches(it, query) }

    /** Every tag of [notes] with its count, most used first (then by name). */
    fun allTags(notes: List<NoteMeta>): List<Pair<String, Int>> =
        notes.flatMap { it.tags }.groupingBy { it }.eachCount().toList().sortedWith(compareBy({ -it.second }, { it.first }))

    private fun fold(text: String): String {
        val lower = text.lowercase().replace('ł', 'l')
        val decomposed = java.text.Normalizer.normalize(lower, java.text.Normalizer.Form.NFD)
        return decomposed.replace(COMBINING, "").replace(WHITESPACE, " ").trim()
    }

    private const val MAX_TAGS = 50
    private val TAG = Regex("(?:^|(?<=[\\s(\\[{,;]))#([\\p{L}\\p{N}][\\p{L}\\p{N}_/-]{0,49})")
    private val COMMENT_LINE = Regex("^<!--.*-->$")
    private val INLINE_CODE = Regex("`[^`]*`")
    private val COMBINING = Regex("\\p{M}+")
    private val WHITESPACE = Regex("\\s+")
}
