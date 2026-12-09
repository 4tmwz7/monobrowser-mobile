package com.voluene.monobrowser.highlights

import com.voluene.monobrowser.util.TrackingParams
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * One highlighted passage of a page. [quote], [prefix] and [suffix] are a W3C-style TextQuoteSelector: the quoted text
 * (whitespace collapsed to single spaces) and a little text before / after it, which is how the passage is found again
 * when the page is visited later (see [HighlightScript]). [note] is the user's own text (may be empty).
 */
@Serializable
data class Highlight(
    val id: String,
    val quote: String,
    val prefix: String = "",
    val suffix: String = "",
    val note: String = "",
    val createdAt: Long = 0,
)

/** All highlights of one page ([key] = [HighlightUrl.key]); [url] is the page address for links (no fragment, no trackers). */
@Serializable
data class PageHighlights(
    val key: String,
    val url: String,
    val title: String = "",
    /** The Markdown note this page is mirrored into (a hint: the note is verified by its marker, see [HighlightMarkdown]). */
    val noteId: String = "",
    val highlights: List<Highlight> = emptyList(),
    val updatedAt: Long = 0,
)

/** `highlights.json`: the highlights of every page. */
@Serializable
data class HighlightData(
    val version: Int = 1,
    val pages: List<PageHighlights> = emptyList(),
)

/** The page address as the key highlights are stored under, and the cleaned address used for links. Pure. */
object HighlightUrl {
    private val PARTS = Regex("^https?://([^/?#]*)([^?#]*)(\\?[^#]*)?", RegexOption.IGNORE_CASE)
    private const val MAX_KEY = 2048

    /** Address without the fragment and without tracking parameters (what a note links to). */
    fun clean(url: String): String = TrackingParams.clean(url.trim()).substringBefore('#')

    /**
     * The identity of a page: host (+ non-default port), path without a trailing slash and the query, without scheme
     * (http / https are the same page), userinfo, fragment and tracking parameters. Null for anything but http(s).
     */
    fun key(url: String): String? {
        val cleaned = clean(url)
        val match = PARTS.find(cleaned) ?: return null
        val https = cleaned.startsWith("https", ignoreCase = true)
        val authority = match.groupValues[1].substringAfterLast('@').lowercase()
            .removeSuffix(if (https) ":443" else ":80")
        if (authority.isEmpty() || authority.startsWith(":")) return null
        val path = match.groupValues[2].trimEnd('/').ifEmpty { "/" }
        val query = match.groupValues[3].takeIf { it.length > 1 }.orEmpty()
        return (authority + path + query).takeIf { it.length <= MAX_KEY }
    }
}

object HighlightIds {
    private val VALID = Regex("^[A-Za-z0-9_-]{1,40}$")

    fun isValid(id: String) = VALID.matches(id)

    fun newId(now: Long = System.currentTimeMillis(), random: Long = kotlin.random.Random.nextLong(0, 1_679_616)): String =
        "h" + now.toString(36) + random.toString(36)
}

/** Limits and edits of [HighlightData] (immutable in, immutable out; unit-tested). */
object HighlightOps {
    const val MAX_PAGES = 1000
    const val MAX_PER_PAGE = 100
    const val MAX_QUOTE = 2000
    const val MAX_CONTEXT = 64
    const val MAX_NOTE = 5000
    const val MAX_TITLE = 300

    enum class AddResult { ADDED, DUPLICATE, FULL }

    fun page(data: HighlightData, key: String): PageHighlights? = data.pages.firstOrNull { it.key == key }

    fun collapse(text: String): String = text.replace(Regex("\\s+"), " ").trim()

    private fun sameSpot(a: Highlight, b: Highlight) = a.quote == b.quote && a.prefix == b.prefix && a.suffix == b.suffix

    /** Adds [highlight] to the page [key] (created when new; with MAX_PAGES pages the least recently changed page is dropped). */
    fun add(data: HighlightData, key: String, url: String, title: String, highlight: Highlight, now: Long): Pair<HighlightData, AddResult> {
        val existing = page(data, key)
        if (existing != null) {
            if (existing.highlights.any { it.id == highlight.id || sameSpot(it, highlight) }) return data to AddResult.DUPLICATE
            if (existing.highlights.size >= MAX_PER_PAGE) return data to AddResult.FULL
        }
        val updated = (existing ?: PageHighlights(key, url)).let {
            it.copy(
                url = url, title = collapse(title).take(MAX_TITLE).ifEmpty { it.title },
                highlights = it.highlights + highlight, updatedAt = now,
            )
        }
        val others = data.pages.filter { it.key != key }
        val room = if (existing == null && others.size >= MAX_PAGES) others.sortedByDescending { it.updatedAt }.take(MAX_PAGES - 1) else others
        return data.copy(pages = listOf(updated) + room) to AddResult.ADDED
    }

    private fun change(data: HighlightData, key: String, transform: (PageHighlights) -> PageHighlights): HighlightData {
        if (page(data, key) == null) return data
        return data.copy(pages = data.pages.map { if (it.key == key) transform(it) else it }.filter { it.highlights.isNotEmpty() })
    }

    fun remove(data: HighlightData, key: String, id: String): HighlightData =
        change(data, key) { page -> page.copy(highlights = page.highlights.filterNot { it.id == id }) }

    fun setNote(data: HighlightData, key: String, id: String, note: String, now: Long): HighlightData =
        change(data, key) { page ->
            page.copy(highlights = page.highlights.map { if (it.id == id) it.copy(note = note.trim().take(MAX_NOTE)) else it }, updatedAt = now)
        }

    fun setNoteId(data: HighlightData, key: String, noteId: String): HighlightData =
        if (page(data, key)?.noteId == noteId) data else change(data, key) { it.copy(noteId = noteId) }

    /** Backup import: [replace] takes [theirs]; otherwise every page and highlight we do not have (by id or by spot) is added. */
    fun merge(ours: HighlightData, theirs: HighlightData, replace: Boolean): HighlightData {
        if (replace) return sanitize(theirs)
        var result = ours
        for (their in theirs.pages) {
            val mine = page(result, their.key)
            if (mine == null) {
                if (result.pages.size < MAX_PAGES) result = result.copy(pages = result.pages + their)
                continue
            }
            val extra = their.highlights.filter { t -> mine.highlights.none { it.id == t.id || sameSpot(it, t) } }
                .take((MAX_PER_PAGE - mine.highlights.size).coerceAtLeast(0))
            if (extra.isEmpty()) continue
            result = result.copy(
                pages = result.pages.map {
                    if (it.key == their.key) mine.copy(highlights = mine.highlights + extra, updatedAt = maxOf(mine.updatedAt, their.updatedAt)) else it
                },
            )
        }
        return sanitize(result)
    }

    /** Drops what cannot be valid (a key that is not its URL's key, bad ids, empty quotes) and enforces every limit. */
    fun sanitize(data: HighlightData): HighlightData {
        val seenKeys = HashSet<String>()
        val pages = data.pages.mapNotNull { page ->
            val url = HighlightUrl.clean(page.url)
            if (HighlightUrl.key(url) != page.key || !seenKeys.add(page.key)) return@mapNotNull null
            val seenIds = HashSet<String>()
            val highlights = page.highlights.mapNotNull { h ->
                val quote = collapse(h.quote)
                if (!HighlightIds.isValid(h.id) || quote.isEmpty() || quote.length > MAX_QUOTE || !seenIds.add(h.id)) return@mapNotNull null
                h.copy(
                    quote = quote, prefix = h.prefix.take(MAX_CONTEXT).replace(Regex("\\s+"), " "), suffix = h.suffix.take(MAX_CONTEXT).replace(Regex("\\s+"), " "),
                    note = h.note.trim().take(MAX_NOTE),
                )
            }.take(MAX_PER_PAGE)
            if (highlights.isEmpty()) null
            else page.copy(url = url, title = collapse(page.title).take(MAX_TITLE), noteId = page.noteId.takeIf(::validNoteId).orEmpty(), highlights = highlights)
        }.sortedByDescending { it.updatedAt }.take(MAX_PAGES)
        return data.copy(version = 1, pages = pages)
    }

    private fun validNoteId(id: String) = Regex("^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$").matches(id)
}

/** `highlights.json` text <-> [HighlightData] (a file that is not valid reads as null; what it holds is sanitized). */
object HighlightCodec {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; coerceInputValues = true }

    fun encode(data: HighlightData): String = json.encodeToString(HighlightData.serializer(), data)

    fun decode(text: String): HighlightData? =
        runCatching { json.decodeFromString(HighlightData.serializer(), text) }.getOrNull()?.let(HighlightOps::sanitize)
}
