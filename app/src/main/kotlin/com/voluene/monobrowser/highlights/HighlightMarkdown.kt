package com.voluene.monobrowser.highlights

import com.voluene.monobrowser.notes.NoteText
import com.voluene.monobrowser.util.UrlUtils

/**
 * The Markdown note that mirrors the highlights of one page. Plain Markdown (the desktop app and sync read it as any note):
 *
 * ```
 * # Page title
 *
 * https://example.com/article
 *
 * #highlights
 *
 * <!-- monobrowser:highlights example.com/article -->
 *
 * > The highlighted passage
 *
 * The user's note on it
 *
 * <!-- /monobrowser:highlights -->
 * ```
 *
 * Ownership: only the text between the two comment markers belongs to the app and is rewritten whenever a highlight of
 * the page changes (so edits made by hand inside it are lost; a note on a highlight is edited on the highlight itself).
 * Everything else - the title, extra text above or below, other sections - is the user's and is never touched; if the
 * markers are gone the section is added again at the end. The begin marker carries the page key, so the note is found
 * again by it even when note ids change (backup merge, sync). A note that only holds the title, link and `#highlights`
 * line after the last highlight is removed is deleted with it; any other note is kept (without the section).
 */
object HighlightMarkdown {
    const val TAG = "#highlights"
    const val END = "<!-- /monobrowser:highlights -->"
    private const val BEGIN_PREFIX = "<!-- monobrowser:highlights "

    fun begin(key: String): String =
        BEGIN_PREFIX + key.replace('\n', ' ').replace('\r', ' ').replace("<", "%3C").replace(">", "%3E") + " -->"

    /** Text that must never close the section early or open a comment inside it. */
    private fun safe(text: String) = text.replace("<!--", "&lt;!--").replace("-->", "--&gt;")

    fun header(page: PageHighlights): String {
        val title = HighlightOps.collapse(page.title).ifEmpty { UrlUtils.shortUrlLabel(page.url) }
        return "# ${safe(title)}\n\n${page.url}\n\n$TAG\n"
    }

    /** The generated section: a `>` quote per highlight, its note (if any) below as a paragraph. */
    fun section(page: PageHighlights): String = buildString {
        append(begin(page.key))
        for (h in page.highlights) {
            append("\n\n")
            h.quote.lines().map { it.trim() }.filter { it.isNotEmpty() }.forEach { append("> ").append(safe(it)).append('\n') }
            setLength(length - 1)
            val note = h.note.trim()
            if (note.isNotEmpty()) append("\n\n").append(note.lines().joinToString("\n") { safe(it.trimEnd()) })
        }
        append("\n\n").append(END)
    }

    /** A new note for a page: title, link, tag and the section. */
    fun newNote(page: PageHighlights): String = header(page) + "\n" + section(page) + "\n"

    /** The range of the section of [key] in [text] (the innermost begin marker before the first end marker after it). */
    fun findSection(text: String, key: String): IntRange? {
        val begin = begin(key)
        val first = text.indexOf(begin)
        if (first < 0) return null
        val end = text.indexOf(END, first + begin.length)
        if (end < 0) return null
        val start = text.lastIndexOf(begin, end)
        return start..(end + END.length - 1)
    }

    fun hasSection(text: String, key: String) = findSection(text, key) != null

    /** [existing] with the section of [page] replaced (or appended at the end when it is not there). */
    fun apply(existing: String, page: PageHighlights): String {
        val section = section(page)
        val range = findSection(existing, page.key)
        if (range != null) return existing.substring(0, range.first) + section + existing.substring(range.last + 1)
        val base = existing.trimEnd()
        return if (base.isEmpty()) section + "\n" else base + "\n\n" + section + "\n"
    }

    /** [existing] without the section of [key], the blank lines around it tidied. */
    fun remove(existing: String, key: String): String {
        val range = findSection(existing, key) ?: return existing
        val before = existing.substring(0, range.first).trimEnd()
        val after = existing.substring(range.last + 1).trim()
        return when {
            before.isEmpty() && after.isEmpty() -> ""
            before.isEmpty() -> after + "\n"
            after.isEmpty() -> before + "\n"
            else -> before + "\n\n" + after + "\n"
        }
    }

    /** True when [text] holds nothing but what [header] writes (a title, the page link, the tag): the user added nothing. */
    fun isScaffold(text: String, pageUrl: String): Boolean {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.count { it.startsWith("# ") } > 1) return false
        return lines.all { it.startsWith("# ") || it == pageUrl || it == TAG }
    }

    /** The folded search key of a section's begin marker (what a note's `searchKey` holds for it). */
    fun beginSearchKey(key: String): String = NoteText.searchKey(begin(key))
}
