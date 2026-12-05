package com.voluene.monobrowser.browser

import com.voluene.monobrowser.adblock.HostUtils

/**
 * HTTPS-Only mode (pure rules, unit-tested). A main-frame `http://` navigation is upgraded to `https://` unless the host
 * is local (localhost, a private / link-local address, `.local`, the emulator's host), the URL names a port other than
 * 80 (a service on a custom port rarely speaks TLS on the same port), or the user chose "Continue on HTTP" for the host
 * (or a parent of it that is not a public suffix) in this session. A failed upgraded load (connection / TLS protocol
 * error, a redirect back to http) shows an interstitial instead of silently falling back; a certificate error shows the
 * certificate warning, never an offer to continue on http.
 */
object HttpsOnly {
    private val HTTP = Regex("""^http://([^/?#]*)(.*)$""", RegexOption.IGNORE_CASE)

    /** The https URL to load instead of [url], or null when [url] stays as it is. */
    fun upgrade(url: String, exceptions: Set<String>): String? {
        val m = HTTP.find(url.trim()) ?: return null
        val authority = m.groupValues[1]
        val rest = m.groupValues[2]
        val hostPort = authority.substringAfterLast('@')
        val host = HostUtils.hostOfUrl(url) ?: return null
        val port = if (hostPort.startsWith("[")) hostPort.substringAfter("]", "").removePrefix(":") else hostPort.substringAfter(':', "")
        if (port.isNotEmpty() && port != "80") return null
        if (isLocal(host)) return null
        if (isExcepted(host, exceptions)) return null
        val upgradedAuthority = if (port == "80") authority.dropLast(3) else authority
        return "https://$upgradedAuthority$rest"
    }

    /**
     * Multi-label public suffixes (no PSL dependency): an exception for one of these, or for a single-label TLD, never
     * widens to its subdomains, and `www.` is never stripped when only such a suffix would be left. Not exhaustive on
     * purpose: the common registries and the big shared-hosting suffixes where every subdomain is a different owner.
     */
    internal val PUBLIC_SUFFIXES: Set<String> = setOf(
        // Country second-level registries.
        "co.uk", "org.uk", "ac.uk", "gov.uk", "ltd.uk", "plc.uk", "me.uk", "net.uk", "nhs.uk", "sch.uk",
        "com.pl", "net.pl", "org.pl", "edu.pl", "gov.pl", "info.pl", "biz.pl", "waw.pl",
        "com.au", "net.au", "org.au", "edu.au", "gov.au", "co.jp", "ne.jp", "or.jp", "ac.jp", "go.jp",
        "co.nz", "org.nz", "net.nz", "com.br", "net.br", "org.br", "gov.br", "co.in", "net.in", "org.in", "gov.in",
        "co.za", "org.za", "gov.za", "com.cn", "net.cn", "org.cn", "gov.cn", "com.tw", "com.hk", "com.sg", "com.mx",
        "com.ar", "com.tr", "co.kr", "or.kr", "com.ua", "co.il", "co.id", "com.my", "com.ph", "com.vn", "co.th",
        "com.es", "com.co", "com.ru", "co.at", "or.at", "gv.at",
        // Shared hosting: every subdomain belongs to someone else.
        "github.io", "gitlab.io", "appspot.com", "herokuapp.com", "vercel.app", "netlify.app", "pages.dev",
        "workers.dev", "blogspot.com", "web.app", "firebaseapp.com", "azurewebsites.net", "cloudfront.net",
        "amazonaws.com", "glitch.me", "repl.co", "surge.sh", "now.sh", "fly.dev", "onrender.com", "wordpress.com",
        "tumblr.com", "neocities.org", "codeberg.page", "ngrok.io", "ngrok-free.app", "duckdns.org", "no-ip.org",
    )

    /** True for a single-label host (a TLD) or a listed multi-label public suffix. */
    fun isPublicSuffix(host: String): Boolean {
        val h = host.lowercase().removeSuffix(".")
        return !h.contains('.') || h in PUBLIC_SUFFIXES
    }

    /**
     * Session exceptions are kept per host with "www." dropped, except when dropping it would leave a bare TLD or a
     * public suffix (`www.com`, `www.co.uk` stay as they are).
     */
    fun exceptionKey(urlOrHost: String): String? {
        val raw = (HostUtils.hostOfUrl(urlOrHost) ?: urlOrHost).trim().lowercase().removeSuffix(".")
        if (raw.isEmpty()) return null
        if (raw.startsWith("www.") && isPublicSuffix(raw.removePrefix("www."))) return raw
        return HostUtils.normalizeHost(raw) ?: HostUtils.hostOfUrl(urlOrHost)
    }

    /** Whether an exception for [key] also covers its subdomains (never for a TLD, a public suffix or an IP). */
    fun widens(key: String): Boolean {
        if (key.startsWith("[") || key.contains(':')) return false
        val labels = key.split('.')
        if (labels.size < 2) return false
        if (labels.all { l -> l.isNotEmpty() && l.all(Char::isDigit) }) return false
        if (labels.size >= 3) return true
        return key !in PUBLIC_SUFFIXES
    }

    /**
     * An exception covers the host and, unless it is a public suffix (see [widens]), its subdomains: a site without
     * https rarely has it on a subdomain, and some (neverssl.com) hop to random subdomains by script, which would
     * otherwise ask again at once.
     */
    fun isExcepted(host: String, exceptions: Set<String>): Boolean {
        if (exceptions.isEmpty()) return false
        val key = exceptionKey(host) ?: host.lowercase()
        return key in exceptions || exceptions.any { widens(it) && key.endsWith(".$it") }
    }

    /** True for an `http://` URL of the same site as the upgraded [httpsUrl]: a server that sends https back to http. */
    fun isDowngradeOf(target: String, httpsUrl: String): Boolean {
        if (!target.startsWith("http://", ignoreCase = true)) return false
        val a = exceptionKey(target) ?: return false
        return a == exceptionKey(httpsUrl)
    }

    /** Hosts that never get upgraded: loopback, private and link-local ranges, mDNS names, single-label intranet names. */
    fun isLocal(host: String): Boolean {
        val h = host.lowercase().removeSuffix(".").removePrefix("[").removeSuffix("]")
        if (h == "localhost" || h.endsWith(".localhost") || h.endsWith(".local") || h.endsWith(".internal") || h.endsWith(".lan")) return true
        if (!h.contains('.') && !h.contains(':')) return true // "router", "nas"
        if (h == "::1" || h.startsWith("fe80:") || h.startsWith("fc") || h.startsWith("fd")) return h.contains(':')
        val parts = h.split('.')
        if (parts.size == 4 && parts.all { p -> p.isNotEmpty() && p.length <= 3 && p.all(Char::isDigit) }) {
            val (a, b) = parts[0].toInt() to parts[1].toInt()
            return a == 127 || a == 10 || (a == 192 && b == 168) || (a == 172 && b in 16..31) || (a == 169 && b == 254) || a == 0
        }
        return false
    }
}
