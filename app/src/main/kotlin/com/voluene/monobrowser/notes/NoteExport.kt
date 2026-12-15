package com.voluene.monobrowser.notes

import com.voluene.monobrowser.util.MarkdownLite
import com.voluene.monobrowser.util.MdBlock
import com.voluene.monobrowser.util.MdSpan
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * A note file read from an import: [name] is the file name without the extension; [lossy] = it was not valid UTF-8 (nor
 * UTF-16 with a byte order mark), so some characters of [text] are replacement characters.
 */
data class ImportedNote(val name: String, val text: String, val lossy: Boolean = false)

/** Export formats of a single note. */
enum class NoteFormat(val extension: String, val mime: String) {
    MARKDOWN("md", "text/markdown"),
    TEXT("txt", "text/plain"),
    HTML("html", "text/html"),
    PDF("pdf", "application/pdf"),
}

/** Pure helpers for exporting and importing notes (unit-tested). */
object NoteExport {
    // ---- HTML ---------------------------------------------------------------------------------------------------------

    fun escapeHtml(text: String): String {
        val sb = StringBuilder(text.length + 16)
        for (c in text) {
            when (c) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&#39;")
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    private const val STYLE = """
body{font-family:-apple-system,"Segoe UI",Roboto,Helvetica,Arial,sans-serif;line-height:1.55;max-width:42rem;margin:2rem auto;padding:0 1rem;color:#111;background:#fff}
h1,h2,h3,h4,h5,h6{line-height:1.25;margin:1.4em 0 .5em}
h1{font-size:1.8rem}h2{font-size:1.45rem}h3{font-size:1.2rem}
p,ul,ol,blockquote,pre{margin:.7em 0}
blockquote{border-left:3px solid #999;margin-left:0;padding-left:1rem;color:#444;font-style:italic}
code{font-family:ui-monospace,Menlo,Consolas,monospace;background:#f0f0f0;padding:.1em .3em;border-radius:3px}
pre{background:#f0f0f0;padding:.8rem;border-radius:4px;overflow-x:auto;white-space:pre-wrap}
pre code{background:none;padding:0}
a{color:#0b57d0}
hr{border:0;border-top:1px solid #999}
ul.tasks{list-style:none;padding-left:.2rem}
ul.tasks li.done{color:#666;text-decoration:line-through}
@media (prefers-color-scheme:dark){body{color:#eee;background:#111}code,pre{background:#222}a{color:#8ab4f8}blockquote{color:#bbb}}
@media print{body{max-width:none;margin:0;color:#111;background:#fff}code,pre{background:#f0f0f0}a{color:#0b57d0}blockquote{color:#444}ul.tasks li.done{color:#666}}
"""

    /** A complete, self-contained HTML page for [markdown] (all text is escaped; only http(s) links are links). */
    fun toHtml(markdown: String, title: String): String {
        val body = StringBuilder()
        for (block in MarkdownLite.parse(markdown)) {
            when (block) {
                is MdBlock.Heading -> body.append("<h${block.level}>").append(spans(block.spans)).append("</h${block.level}>\n")
                is MdBlock.Paragraph -> body.append("<p>").append(spans(block.spans)).append("</p>\n")
                is MdBlock.Bullets -> {
                    val tasks = block.tasks.isNotEmpty()
                    body.append(if (tasks) "<ul class=\"tasks\">\n" else "<ul>\n")
                    block.items.forEachIndexed { i, item ->
                        val task = block.tasks.getOrNull(i)
                        if (task != null) {
                            body.append(if (task.checked) "<li class=\"done\"><input type=\"checkbox\" checked disabled> " else "<li><input type=\"checkbox\" disabled> ")
                        } else body.append("<li>")
                        body.append(spans(item)).append("</li>\n")
                    }
                    body.append("</ul>\n")
                }
                is MdBlock.Numbered -> {
                    body.append("<ol>\n")
                    block.items.forEach { body.append("<li>").append(spans(it)).append("</li>\n") }
                    body.append("</ol>\n")
                }
                is MdBlock.Quote -> body.append("<blockquote>").append(spans(block.spans)).append("</blockquote>\n")
                is MdBlock.Code -> body.append("<pre><code>").append(escapeHtml(block.text)).append("</code></pre>\n")
                MdBlock.Rule -> body.append("<hr>\n")
            }
        }
        val pageTitle = escapeHtml(title.ifBlank { "Note" })
        return "<!DOCTYPE html>\n<html>\n<head>\n<meta charset=\"utf-8\">\n" +
            "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">\n" +
            "<title>$pageTitle</title>\n<style>${STYLE.trimEnd()}\n</style>\n</head>\n<body>\n$body</body>\n</html>\n"
    }

    private fun spans(spans: List<MdSpan>): String {
        val sb = StringBuilder()
        for (span in spans) {
            var piece = escapeHtml(span.text)
            piece = when (span.kind) {
                MdSpan.Kind.TEXT -> piece
                MdSpan.Kind.CODE -> "<code>$piece</code>"
                MdSpan.Kind.LINK -> "<a href=\"${escapeHtml(span.url.orEmpty())}\">$piece</a>"
            }
            if (span.bold) piece = "<strong>$piece</strong>"
            if (span.italic) piece = "<em>$piece</em>"
            sb.append(piece)
        }
        return sb.toString()
    }

    // ---- plain text ---------------------------------------------------------------------------------------------------

    private val FENCE = Regex("^\\s*```")
    private val HEADING = Regex("^#{1,6}[ \t]+(.*?)[ \t]*#*[ \t]*$")
    private val COMMENT_LINE = Regex("^\\s*<!--.*-->\\s*$")
    private val CHECKED = Regex("^([ \t]*)[-*+][ \t]+\\[[xX]\\][ \t]+")
    private val UNCHECKED = Regex("^([ \t]*)[-*+][ \t]+\\[ \\][ \t]+")
    private val QUOTE = Regex("^([ \t]*)>[ \t]?")
    private val RULE = Regex("^\\s*([-*_])(\\s*\\1){2,}\\s*$")
    private val LIST_ITEM = Regex("^([ \t]*(?:[-*+]|\\d+[.)])[ \t]+)(.*)$")
    private val STAR_BULLET = Regex("^([ \t]*)[*+]")

    /** Readable text without Markdown syntax; the line structure the user typed is kept (lists, quotes, code). */
    fun toPlainText(markdown: String): String {
        val out = ArrayList<String>()
        var fenced = false
        for (raw in markdown.replace("\r\n", "\n").replace('\r', '\n').split('\n')) {
            if (FENCE.containsMatchIn(raw)) { fenced = !fenced; continue }
            if (fenced) { out.add(raw); continue }
            if (COMMENT_LINE.matches(raw)) continue
            var line = raw
            val heading = HEADING.find(line)
            if (heading != null) {
                out.add(inline(heading.groupValues[1]))
                continue
            }
            var prefix = ""
            CHECKED.find(line)?.let { prefix = it.groupValues[1] + "[x] "; line = line.substring(it.value.length) }
                ?: UNCHECKED.find(line)?.let { prefix = it.groupValues[1] + "[ ] "; line = line.substring(it.value.length) }
                ?: QUOTE.find(line)?.let { prefix = it.groupValues[1] + "> "; line = line.substring(it.value.length) }
            if (prefix.isEmpty() && line.isNotBlank() && RULE.matches(line)) {
                out.add("----------")
                continue
            }
            if (prefix.isEmpty()) {
                // Keep list markers (`- `, `1. `) and their indent; only the text after them is flattened.
                val m = LIST_ITEM.find(line)
                if (m != null) { out.add(m.groupValues[1].replace(STAR_BULLET, "$1-") + inline(m.groupValues[2])); continue }
            }
            out.add(prefix + inline(line))
        }
        return out.joinToString("\n").trimEnd('\n') + "\n"
    }

    private fun inline(text: String): String =
        MarkdownLite.parseInline(text).joinToString("") { span ->
            if (span.kind == MdSpan.Kind.LINK && span.url != null && span.text != span.url) "${span.text} (${span.url})" else span.text
        }

    // ---- file names ---------------------------------------------------------------------------------------------------

    private val SPACES = Regex("\\s+")
    private val ILLEGAL = Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]")

    /** A file name (without extension) for a note: its title, cleaned for every file system; "note" when untitled. */
    fun baseName(title: String, max: Int = 60): String {
        val cleaned = title.replace(ILLEGAL, " ").replace(SPACES, " ").trim().trim('.', ' ')
        val cut = if (cleaned.length > max) cleaned.take(max).trimEnd('.', ' ') else cleaned
        return cut.ifEmpty { "note" }
    }

    /** [base] made unique among [taken] (compared case-insensitively) with a ` (2)`, ` (3)`… suffix; the result is added to [taken]. */
    fun uniqueName(base: String, extension: String, taken: MutableSet<String>): String {
        var candidate = "$base.$extension"
        var n = 2
        while (candidate.lowercase() in taken) {
            candidate = "$base ($n).$extension"
            n++
        }
        taken.add(candidate.lowercase())
        return candidate
    }

    // ---- ZIP (reading: see [ImportReader]) --------------------------------------------------------------------------------

    /** Writes `<title>.md` files (conflicting names get a suffix) for the (title, text) pairs; returns how many were written. */
    fun writeZip(out: OutputStream, notes: List<Pair<String, String>>): Int {
        val taken = HashSet<String>()
        var count = 0
        ZipOutputStream(out).use { zip ->
            for ((title, text) in notes) {
                if (text.isBlank()) continue
                val name = uniqueName(baseName(title), "md", taken)
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
                count++
            }
        }
        return count
    }

    /** Result of [planImport]; [lossy] counts the planned notes that were not valid UTF-8 (characters were replaced). */
    data class ImportPlan(
        val texts: List<String>,
        val skippedBlank: Int,
        val skippedDuplicate: Int,
        val skippedTooLong: Int = 0,
        val lossy: Int = 0,
    )

    /**
     * Which of [imported] become notes: blank ones, ones longer than a note can be (never cut short) and ones whose text
     * is already in [existing] (or earlier in the same import) are skipped, so importing the same export twice does not
     * double the notes.
     */
    fun planImport(imported: List<ImportedNote>, existing: Collection<String>): ImportPlan {
        val seen = HashSet<String>(existing.map { it.trim() })
        val texts = ArrayList<String>()
        var blank = 0
        var dup = 0
        var tooLong = 0
        var lossy = 0
        for (note in imported) {
            val text = note.text
            if (text.length > NoteText.MAX_CHARS) { tooLong++; continue }
            if (text.isBlank()) { blank++; continue }
            if (!seen.add(text.trim())) { dup++; continue }
            texts.add(text)
            if (note.lossy) lossy++
        }
        return ImportPlan(texts, blank, dup, tooLong, lossy)
    }
}
