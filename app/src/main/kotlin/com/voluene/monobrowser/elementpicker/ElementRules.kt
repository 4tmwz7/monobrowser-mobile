package com.voluene.monobrowser.elementpicker

import com.voluene.monobrowser.adblock.HostUtils

/** An element the user removed on a site: the selector and the exact line in the user's own filter rules. */
data class RemovedElement(val selector: String, val line: String)

/**
 * The picker's rules in the user's own adblock rules (`user-rules.txt`): `host##selector`, one per line. Pure text
 * handling (unit-tested); reading and writing the file is up to the caller.
 *
 * The host is the page's host without a leading `www.` (see [ruleHost]): a filter for `example.com` also applies to
 * `www.example.com` and every other subdomain, which is what removing a banner usually means; a filter for the page's
 * exact host would break as soon as the site redirects `www`. Subdomains stay separate: removing something on
 * `mail.example.com` must not touch `example.com` (no public-suffix list is needed for that).
 */
object ElementRules {
    /** The host a rule for a page at [pageHost] is written for; null for hosts that cannot carry a rule (IPv6, junk). */
    fun ruleHost(pageHost: String?): String? = HostUtils.normalizeHost(pageHost)?.takeIf { '[' !in it && ':' !in it }

    /** `host##selector`, or null when the selector is not one the picker builds ([ElementSelector.isSafeSelector]) or the host cannot carry a rule. */
    fun build(pageHost: String?, selector: String): String? {
        val host = ruleHost(pageHost) ?: return null
        if (!ElementSelector.isSafeSelector(selector)) return null
        return "$host##$selector"
    }

    /** The removed elements of the site at [pageHost]: the single-host cosmetic rules written for it (by the picker or by hand). */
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
            if (lower != host && lower != "www.$host") return@mapNotNull null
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
