package com.voluene.monobrowser.userscripts

/**
 * URL matching of userscripts, as one regular expression per pattern so Kotlin (fallback injection) and the injected
 * JavaScript (document-start scripts run in every frame) decide the same way. Pure.
 *
 *  - `@match`: Chrome match patterns – `<all_urls>`, `scheme://host/path` with `*` scheme (http/https), `*.` host prefix
 *    (the domain and its subdomains), `*` host, `*` in the path. The query is part of the path, the fragment never matches.
 *  - `@include` / `@exclude`: Greasemonkey globs (`*` = anything, `.tld` = any top-level domain is NOT supported and
 *    matches literally) or `/regex/` (flags ignored, matched case-insensitively).
 */
object MatchPattern {
    /** Regex source for a `@match` pattern, or null when it is not valid. */
    fun matchRegex(pattern: String): String? {
        val p = pattern.trim()
        if (p == "<all_urls>") return "^(?:https?|file|ftp)://.*$"
        val schemeEnd = p.indexOf("://")
        if (schemeEnd <= 0) return null
        val scheme = p.substring(0, schemeEnd)
        val rest = p.substring(schemeEnd + 3)
        val slash = rest.indexOf('/')
        if (slash < 0) return null
        val host = rest.substring(0, slash)
        val path = rest.substring(slash)
        val schemeRe = when (scheme) {
            "*" -> "https?"
            "http", "https", "file", "ftp" -> scheme
            else -> return null
        }
        // A host never contains what ends or disguises it in a URL (query, fragment, userinfo, a backslash) or a port
        // separator: the wildcard parts stay inside the real host, the port is only ever `:digits` after it.
        if (host.any { it in HOST_FORBIDDEN || it.isWhitespace() }) return null
        val hostRe = when {
            scheme == "file" -> ""
            host == "*" -> "$HOST_CHARS+$PORT"
            host.startsWith("*.") -> {
                val base = host.substring(2)
                if (base.isEmpty() || base.contains('*') || base.contains(':')) return null
                "(?:$HOST_CHARS+\\.)?" + quote(base.lowercase()) + PORT
            }
            host.isEmpty() || host.contains('*') -> return null
            host.contains(':') -> {
                // An explicit port: `host:8080` exactly.
                val name = host.substringBefore(':')
                val port = host.substringAfter(':')
                if (name.isEmpty() || port.isEmpty() || !port.all { it.isDigit() }) return null
                quote(name.lowercase()) + ":" + port
            }
            else -> quote(host.lowercase()) + PORT
        }
        val pathRe = path.split('*').joinToString(".*") { quote(it) }
        return "^$schemeRe://$hostRe$pathRe$"
    }

    /** Regex source for an `@include` / `@exclude` value, or null when an embedded regex does not compile. */
    fun globRegex(glob: String): String? {
        val g = glob.trim()
        if (g.length >= 2 && g.startsWith("/") && g.lastIndexOf('/') > 0) {
            val body = g.substring(1, g.lastIndexOf('/'))
            return if (runCatching { Regex(body) }.isSuccess) body else null
        }
        if (g == "*") return "^.*$"
        return "^" + g.split('*').joinToString(".*") { quote(it) } + "$"
    }

    /** The URL a script sees: without the fragment. */
    fun normalize(url: String): String = url.substringBefore('#')

    /** Whether a script with [meta] runs on [url] (pure; same rules as the injected JavaScript). */
    fun applies(meta: UserscriptMeta, url: String): Boolean {
        val u = normalize(url)
        if (!u.startsWith("http://", true) && !u.startsWith("https://", true)) return false
        val include = (meta.matches.mapNotNull(::matchRegex) + meta.includes.mapNotNull(::globRegex))
        val exclude = (meta.excludeMatches.mapNotNull(::matchRegex) + meta.excludes.mapNotNull(::globRegex))
        fun hit(re: String) = runCatching { Regex(re, RegexOption.IGNORE_CASE).containsMatchIn(u) }.getOrDefault(false)
        return include.any(::hit) && exclude.none(::hit)
    }

    /** Characters a URL host (or one of its labels) may have; valid in both Java and JavaScript regexes. */
    private const val HOST_CHARS = "[^/?#@\\\\:\\s]"
    private const val PORT = "(?::\\d+)?"
    private const val HOST_FORBIDDEN = "?#@\\"

    /** Escapes regex metacharacters; the result is valid in both Java and JavaScript. */
    private fun quote(text: String): String = buildString {
        text.forEach { c -> if (c in "\\^$.|?*+()[]{}/-") append('\\'); append(c) }
    }
}
