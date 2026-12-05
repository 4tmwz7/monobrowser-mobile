package com.voluene.monobrowser.browser

/**
 * "Desktop site": a per-tab user agent that looks like desktop Chrome on Linux, derived from the WebView's own
 * mobile user agent so the Chrome version stays current. Pure, unit-tested.
 */
object DesktopMode {
    private val PLATFORM = Regex("""\(Linux; Android[^)]*\)""")
    private val MOBILE = Regex("""\s+Mobile(?=\s|$)""")
    private val WEBVIEW_VERSION = Regex("""\s+Version/\d+(\.\d+)*""")

    const val DESKTOP_PLATFORM = "(X11; Linux x86_64)"

    /** The desktop variant of [mobileUserAgent]; unchanged when it does not look like an Android user agent. */
    fun userAgent(mobileUserAgent: String): String {
        if (!PLATFORM.containsMatchIn(mobileUserAgent)) return mobileUserAgent
        return mobileUserAgent
            .replace(PLATFORM, DESKTOP_PLATFORM)
            .replace(MOBILE, "")
            .replace(WEBVIEW_VERSION, "")
            .replace(Regex("""\s{2,}"""), " ")
            .trim()
    }

    private val URL_PARTS = Regex("""^(https?://)([^/?#@]*@)?([^/?#:]+)(.*)$""", RegexOption.IGNORE_CASE)

    /**
     * [url] with the mobile `m.` label dropped from its host (`m.youtube.com` -> `youtube.com`,
     * `en.m.wikipedia.org` -> `en.wikipedia.org`); null when the host has no such label or is not http(s).
     */
    fun desktopUrl(url: String): String? {
        val match = URL_PARTS.matchEntire(url.trim()) ?: return null
        val labels = match.groupValues[3].split('.')
        val index = labels.indexOfFirst { it.equals("m", true) }.takeIf { it in 0..1 } ?: return null
        // Keep at least a registrable name and a suffix after the label (m.com is a site, not a mobile subdomain).
        if (labels.size - index - 1 < 2) return null
        val host = (labels.take(index) + labels.drop(index + 1)).joinToString(".")
        return match.groupValues[1] + match.groupValues[2] + host + match.groupValues[4]
    }
}
