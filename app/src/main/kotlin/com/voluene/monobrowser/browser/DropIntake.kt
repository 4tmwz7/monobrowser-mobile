package com.voluene.monobrowser.browser

import com.voluene.monobrowser.util.UrlUtils

/**
 * Pure rules for what a drop on the address bar, the start page or the tab bar carries: a link (text/uri-list, a link of
 * text/html) or plain text (an address or a search query). The caller hands the result to `TabManager.navigate`, which
 * turns it into a page or a search and never loads a dangerous scheme (see `UrlUtils.resolveInput`).
 */
object DropIntake {
    /** MIME types that make a drop target light up. */
    private val TYPES = setOf("text/plain", "text/uri-list", "text/html")

    /** The longest text taken from a drop (a search query, not a document). */
    const val MAX_CHARS = 2048

    fun accepts(mimeTypes: Collection<String>): Boolean = mimeTypes.any { it.lowercase().substringBefore(';').trim() in TYPES }

    private val HREF = Regex("""<a\b[^>]*?\bhref\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""", RegexOption.IGNORE_CASE)

    /** The first http(s) address of a `text/uri-list` (comment lines start with #). */
    fun firstUri(list: String): String? =
        list.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() && !it.startsWith("#") && UrlUtils.isHttpUrl(it) && it.none(Char::isWhitespace) }

    /** The first http(s) link of an HTML fragment (its `<a href>`). */
    fun firstHref(html: String): String? =
        HREF.findAll(html).map { m -> (m.groupValues[1].ifEmpty { m.groupValues[2] }.ifEmpty { m.groupValues[3] }).trim().replace("&amp;", "&") }
            .firstOrNull { UrlUtils.isHttpUrl(it) && it.none(Char::isWhitespace) }

    /**
     * What to open for a drop: a link from the uri list, else plain text that is itself an address, else a link of the
     * HTML (a dragged anchor carries its label as the plain text, which would be searched), else the plain text (a
     * single line is an address or a search, a longer text a search). Null when there is nothing usable.
     */
    fun extract(uris: List<String>, texts: List<String>, htmls: List<String>): String? {
        uris.firstNotNullOfOrNull { firstUri(it) }?.let { return it.take(MAX_CHARS) }
        val text = texts.map { it.trim() }.firstOrNull { it.isNotEmpty() }
        if (text != null && firstUri(text) != null) return text.take(MAX_CHARS)
        htmls.firstNotNullOfOrNull { firstHref(it) }?.let { return it.take(MAX_CHARS) }
        return text?.take(MAX_CHARS)
    }

    /** A dropped item with a `content:` address needs the permission the drag carries (file inputs of a page). */
    fun needsPermissions(uriSchemes: List<String?>): Boolean = uriSchemes.any { it.equals("content", ignoreCase = true) }

    /** The first http(s) link of a selection / pasted text that looks like a URL (for "Open as link"), else null. */
    fun linkIn(text: String): String? {
        val t = text.trim()
        if (t.isEmpty() || t.length > MAX_CHARS || t.any(Char::isWhitespace)) return null
        if (UrlUtils.isHttpUrl(t)) return t
        return if (UrlUtils.looksLikeHost(t) && t.contains('.')) UrlUtils.hostInputToUrl(t) else null
    }
}
