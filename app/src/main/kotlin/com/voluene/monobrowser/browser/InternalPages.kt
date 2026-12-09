package com.voluene.monobrowser.browser

import com.voluene.monobrowser.util.UrlUtils

/**
 * Internal pages typed into the address bar as `monobrowser://<name>`. On mobile they are not web pages but
 * the app's own screens, so typing one opens that screen. Names match the desktop app where the page exists
 * there (settings, history, downloads, new-tab); the rest (bookmarks, notes, reading-list) are mobile screens.
 */
enum class InternalPage(val slug: String) {
    SETTINGS("settings"),
    HISTORY("history"),
    BOOKMARKS("bookmarks"),
    DOWNLOADS("downloads"),
    NOTES("notes"),
    READING_LIST("reading-list"),
    NEW_TAB("new-tab"),
    COST("cost");

    val address: String get() = "${InternalPages.SCHEME}$slug"
}

/** What an address starting with the internal scheme means. */
sealed interface InternalTarget {
    data class Page(val page: InternalPage) : InternalTarget
    /** A well-formed internal address nobody knows ([name] is what was typed after the scheme, may be blank). */
    data class Unknown(val name: String) : InternalTarget
}

/** Pure parsing of internal addresses (no Android types). */
object InternalPages {
    const val SCHEME = "monobrowser://"

    private val PAGES: Map<String, InternalPage> = InternalPage.entries.associateBy { it.slug }

    /**
     * [input] as an internal target, or null when it is not an internal address at all, or is the malformed
     * "monobrowser://settingshttps://example.com" with a URL glued on (that one is recovered by [UrlUtils.recoverEmbeddedUrl]).
     * Case-insensitive; a trailing slash, a query and a fragment are ignored.
     */
    fun parse(input: String): InternalTarget? {
        val trimmed = input.trim()
        if (!UrlUtils.isInternalSchemeInput(trimmed)) return null
        if (UrlUtils.recoverEmbeddedUrl(trimmed) != null) return null
        val name = trimmed.substring(SCHEME.length).substringBefore('#').substringBefore('?').trimEnd('/').lowercase()
        return PAGES[name]?.let { InternalTarget.Page(it) } ?: InternalTarget.Unknown(name)
    }

    /**
     * Pages whose address starts with what was typed ("monobrowser:", "monobrowser://se") for the palette.
     * Empty unless [typed] begins with the scheme; the bare scheme lists every page.
     */
    fun suggest(typed: String): List<InternalPage> {
        val t = typed.trim().lowercase()
        if (!t.startsWith("monobrowser:")) return emptyList()
        val rest = t.removePrefix("monobrowser:").removePrefix("/").removePrefix("/").substringBefore('#').substringBefore('?')
        return InternalPage.entries.filter { it.slug.startsWith(rest) }
    }
}
