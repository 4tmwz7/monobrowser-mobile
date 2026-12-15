package com.voluene.monobrowser.elementpicker

import com.voluene.monobrowser.browser.SiteKey

/** An element the user removed on a site: the selector and the exact line in the user's own filter rules. */
data class RemovedElement(val selector: String, val line: String)

/**
 * The picker's rules in the user's own adblock rules (`user-rules.txt`): `host##selector`, one per line. Pure text
 * handling (unit-tested); reading and writing the file is up to the caller.
 *
 * The host is the page's exact host (see [ruleHost]); `www.` is not stripped: a filter for `example.com` also applies to every
 * subdomain, but stripping blindly would turn `www.pl` or `www.github.io` into a rule for a whole TLD / hosting suffix, so a
 * rule is only ever as wide as the host the user is looking at (and only that host's rules are listed for it).
 */
object ElementRules {
    private val LABEL = Regex("^[a-z0-9_]([a-z0-9_-]{0,61}[a-z0-9_])?$")

    /**
     * The host a rule for a page at [pageHost] is written for: the exact host, lowercase. Null for what cannot carry a rule:
     * IPv6, junk, single-label hosts other than `localhost` (a rule for `pl` would hide the selector on every `.pl` site)
     * and public suffixes (`github.io`, `co.uk`).
     */
    fun ruleHost(pageHost: String?): String? {
        val host = pageHost?.trim()?.lowercase()?.removeSuffix(".") ?: return null
        if (host.isEmpty() || host.length > 253) return null
        val labels = host.split('.')
        if (!labels.all { LABEL.matches(it) }) return null
        if (labels.size == 1 && host != "localhost") return null
        if (labels.size > 1 && SiteKey.isSuffix(host)) return null
        return host
    }

    /** `host##selector`, or null when the selector is not one the picker builds ([ElementSelector.isSafeSelector]) or the host cannot carry a rule. */
    fun build(pageHost: String?, selector: String): String? {
        val host = ruleHost(pageHost) ?: return null
        if (!ElementSelector.isSafeSelector(selector)) return null
        return "$host##$selector"
    }

    /** The removed elements of the page host [pageHost] (exact host): the single-host cosmetic rules written for it (by the picker or by hand). */
    fun forHost(rulesText: String, pageHost: String?): List<RemovedElement> {
        val host = ruleHost(pageHost) ?: return emptyList()
        return rulesText.lineSequence().mapNotNull { raw ->
            val line = raw.trim()
            val i = line.indexOf("##")
            if (i <= 0 || line.startsWith("!") || line.startsWith("#")) return@mapNotNull null
            val hosts = line.substring(0, i)
            val selector = line.substring(i + 2)
            if (hosts.contains(',') || selector.isBlank() || selector.startsWith("+js(") || selector.startsWith("^")) return@mapNotNull null
            val lower = hosts.lowercase()
            if (lower != host) return@mapNotNull null
            RemovedElement(selector, line)
        }.distinct().toList()
    }

    /** [rulesText] with [rule] appended (once): a trailing newline is kept, an unfinished last line is closed first. */
    fun add(rulesText: String, rule: String): String {
        if (rulesText.lineSequence().any { it.trim() == rule }) return rulesText
        val base = if (rulesText.isEmpty() || rulesText.endsWith("\n")) rulesText else rulesText + "\n"
        return "$base$rule\n"
    }

    /** [rulesText] without the lines equal to [rule]; everything else (comments, other rules, order) is untouched. */
    fun remove(rulesText: String, rule: String): String {
        if (rulesText.lineSequence().none { it.trim() == rule }) return rulesText
        val kept = rulesText.lines().filter { it.trim() != rule }
        return kept.joinToString("\n")
    }
}
