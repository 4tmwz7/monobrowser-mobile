package com.voluene.monobrowser.browser

import java.net.IDN

/**
 * Whether two http(s) addresses are the same page, as far as redirects a site makes by itself go: the scheme, `www.`, a
 * mobile host (`m.example.com`, `en.m.wikipedia.org`, see [DesktopMode]), a default port, a trailing slash and the
 * fragment may differ; the path and the query may not (a login or "not found" page of the same site is another page).
 * Pure, unit-tested.
 */
object SamePage {
    private val PARTS = Regex("^https?://(?:[^/?#]*@)?([^/?#]*)([^?#]*)(\\?[^#]*)?(?:#.*)?$", RegexOption.IGNORE_CASE)
    private val PORT = Regex(":(\\d*)$")
    private val ESCAPE = Regex("%[0-9a-fA-F]{2}")

    fun matches(first: String, second: String): Boolean = key(first).let { it != null && it == key(second) }

    private fun key(url: String): String? {
        val match = PARTS.matchEntire(url.trim()) ?: return null
        val (authority, path, query) = match.destructured
        val port = PORT.find(authority)?.groupValues?.get(1).orEmpty()
        val name = authority.replace(PORT, "").lowercase().trimEnd('.')
        val ascii = runCatching { IDN.toASCII(name, IDN.ALLOW_UNASSIGNED) }.getOrDefault(name)
        val host = (DesktopMode.desktopUrl("https://$ascii")?.removePrefix("https://") ?: ascii).removePrefix("www.")
        if (host.isEmpty()) return null
        val shownPort = if (port.isEmpty() || port == "80" || port == "443") "" else ":$port"
        return host + shownPort + "/" + encoded(path).trim('/') + encoded(query).takeIf { it != "?" }.orEmpty()
    }

    /** One spelling of the same characters: what the WebView percent-encodes is encoded, escapes are upper case. */
    private fun encoded(text: String): String {
        val out = StringBuilder()
        text.toByteArray(Charsets.UTF_8).forEach { byte ->
            val code = byte.toInt() and 0xff
            if (code in 0x21..0x7e) out.append(code.toChar()) else out.append('%').append("%02X".format(code))
        }
        return ESCAPE.replace(out) { it.value.uppercase() }
    }
}
