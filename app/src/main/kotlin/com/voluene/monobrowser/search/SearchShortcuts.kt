package com.voluene.monobrowser.search

import com.voluene.monobrowser.util.UrlUtils
import kotlinx.serialization.Serializable

/**
 * A search shortcut of the address bar: typing `keyword query` (or `!keyword query`) searches [url], where `%s` is the
 * encoded query and `{lang}` the app's language. [name] is what the suggestion calls it (blank = the site's host).
 */
@Serializable
data class SearchShortcut(val keyword: String = "", val url: String = "", val name: String = "") {
    val label: String
        get() = name.ifBlank { UrlUtils.shortUrlLabel(url).substringBefore('/').substringBefore('?').removePrefix("{lang}.") }
}

/** What a typed text means when it is a shortcut: search [query] at [shortcut], which is the address [url]. */
data class ShortcutMatch(val shortcut: SearchShortcut, val query: String, val url: String)

/** Parsing, resolving and editing of the search shortcuts. Pure, unit-tested. */
object SearchShortcuts {
    const val PLACEHOLDER = "%s"
    private const val LANGUAGE = "{lang}"
    const val MAX = 50
    const val MAX_NAME = 40
    private const val MAX_URL = 2048

    val DEFAULTS: List<SearchShortcut> = listOf(
        SearchShortcut("w", "https://{lang}.wikipedia.org/w/index.php?search=%s", "Wikipedia"),
        SearchShortcut("yt", "https://www.youtube.com/results?search_query=%s", "YouTube"),
        SearchShortcut("g", "https://www.google.com/search?q=%s", "Google"),
        SearchShortcut("ddg", "https://duckduckgo.com/?q=%s", "DuckDuckGo"),
        SearchShortcut("gh", "https://github.com/search?q=%s&type=repositories", "GitHub"),
        SearchShortcut("maps", "https://www.openstreetmap.org/search?query=%s", "OpenStreetMap"),
        SearchShortcut("a", "https://allegro.pl/listing?string=%s", "Allegro"),
        SearchShortcut("tr", "https://translate.google.com/?sl=auto&tl={lang}&text=%s&op=translate", "Google Translate"),
    )

    /** No dots, colons or slashes: a keyword can never look like a host or an address. */
    private val KEYWORD = Regex("""^[\p{L}\p{N}_-]{1,20}$""")
    private val INPUT = Regex("""^!?(\S+)\s+(.+)$""", RegexOption.DOT_MATCHES_ALL)
    private val LANGUAGE_CODE = Regex("""^[a-z]{2,3}$""")

    /** The shortcuts in use: the stored list, or the built-in ones while the user has not changed them. */
    fun effective(stored: List<SearchShortcut>?): List<SearchShortcut> = stored ?: DEFAULTS

    /** What the settings store: null for the built-in list, so it keeps following later versions. */
    fun stored(list: List<SearchShortcut>): List<SearchShortcut>? = list.takeIf { it != DEFAULTS }

    fun normalizeKeyword(keyword: String): String = keyword.trim().removePrefix("!").lowercase()

    fun isValidKeyword(keyword: String): Boolean = KEYWORD.matches(normalizeKeyword(keyword))

    /** An http(s) address with `%s` and without spaces. */
    fun isValidTemplate(url: String): Boolean {
        val v = url.trim()
        return v.length <= MAX_URL && v.contains(PLACEHOLDER) && UrlUtils.isHttpUrl(v) && v.none { it.isWhitespace() }
    }

    /** Valid entries only, one per keyword. */
    fun sanitize(list: List<SearchShortcut>): List<SearchShortcut> = list
        .map { SearchShortcut(normalizeKeyword(it.keyword), it.url.trim(), it.name.trim().take(MAX_NAME)) }
        .filter { isValidKeyword(it.keyword) && isValidTemplate(it.url) }
        .distinctBy { it.keyword }
        .take(MAX)

    /** Wikipedia's (and Translate's) code of a Java language code. */
    fun languageCode(language: String): String {
        val code = when (val l = language.lowercase()) {
            "iw" -> "he"
            "in" -> "id"
            "ji" -> "yi"
            "nb" -> "no"
            else -> l
        }
        return if (LANGUAGE_CODE.matches(code)) code else "en"
    }

    /** The language goes in first, so nothing typed can be taken for a placeholder. */
    fun buildUrl(template: String, query: String, language: String): String =
        template.replace(LANGUAGE, languageCode(language)).replace(PLACEHOLDER, UrlUtils.encodeUriComponent(query))

    /**
     * The shortcut search [input] stands for, or null: not `keyword query`, unknown keyword, no query, or an address
     * (`w.pl`, `https://…`), which is never taken for a shortcut.
     */
    fun match(input: String, shortcuts: List<SearchShortcut>, language: String): ShortcutMatch? {
        val trimmed = input.trim()
        if (UrlUtils.isHttpUrl(trimmed) || UrlUtils.looksLikeHost(trimmed) || UrlUtils.isInternalSchemeInput(trimmed)) return null
        val parts = INPUT.matchEntire(trimmed) ?: return null
        val keyword = parts.groupValues[1].lowercase()
        val query = parts.groupValues[2].trim()
        if (query.isEmpty()) return null
        val shortcut = shortcuts.firstOrNull { it.keyword == keyword } ?: return null
        return ShortcutMatch(shortcut, query, buildUrl(shortcut.url, query, language))
    }

    /** [list] with [edited] in the place of the entry [previous] (a new one goes to the end). */
    fun save(list: List<SearchShortcut>, previous: String?, edited: SearchShortcut): List<SearchShortcut> {
        val index = list.indexOfFirst { it.keyword == previous }
        val next = if (index < 0) list + edited else list.toMutableList().apply { set(index, edited) }
        return sanitize(next)
    }

    fun remove(list: List<SearchShortcut>, keyword: String): List<SearchShortcut> = list.filter { it.keyword != keyword }

    /** Another entry than [previous] already answers to [keyword]. */
    fun isTaken(list: List<SearchShortcut>, keyword: String, previous: String?): Boolean =
        normalizeKeyword(keyword).let { k -> k != previous && list.any { it.keyword == k } }
}
