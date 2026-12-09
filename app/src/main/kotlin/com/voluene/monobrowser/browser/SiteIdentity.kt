package com.voluene.monobrowser.browser

import com.voluene.monobrowser.adblock.HostUtils
import java.security.MessageDigest

/**
 * The "site" of a page for the separate-identity feature (pure, unit-tested): its registrable domain (eTLD+1). The
 * public-suffix knowledge is the same small list [HttpsOnly] uses (no PSL dependency) plus a rule for the country
 * registries it does not list (`co.xx`, `com.xx`, `org.xx` ... with a two-letter last label), so `shop.example.com.eg`
 * is `example.com.eg` even though `com.eg` is not listed. A shared-hosting suffix (`github.io`, `vercel.app`) is a
 * suffix itself: every `user.github.io` is its own site. IP addresses, `localhost` and other single-label hosts are
 * their own site.
 */
object SiteKey {
    private val SECOND_LEVEL_REGISTRIES = setOf("co", "com", "org", "net", "gov", "edu", "ac", "or", "ne", "go", "gv", "mil", "sch", "nom", "ltd", "plc")

    /** True for a TLD, a listed multi-label public suffix, or a `co.xx` / `com.xx` style country registry. */
    fun isSuffix(host: String): Boolean {
        val h = host.lowercase().removeSuffix(".")
        if (HttpsOnly.isPublicSuffix(h)) return true
        val labels = h.split('.')
        return labels.size == 2 && labels[1].length == 2 && labels[0] in SECOND_LEVEL_REGISTRIES
    }

    /** The registrable domain of [rawHost] (lowercase, no port); null for an empty or malformed host. */
    fun registrable(rawHost: String?): String? {
        val h = rawHost?.trim()?.lowercase()?.removeSuffix(".") ?: return null
        if (h.isEmpty() || h.length > 253) return null
        if (h.startsWith("[") || h.contains(':')) return h // IPv6 literal
        val labels = h.split('.')
        if (labels.any { it.isEmpty() }) return null
        if (labels.size == 1) return h // localhost, an intranet name
        if (labels.all { l -> l.all(Char::isDigit) }) return h // IPv4 literal
        var suffixLen = 1
        for (n in minOf(labels.size - 1, 3) downTo 2) {
            if (isSuffix(labels.takeLast(n).joinToString("."))) { suffixLen = n; break }
        }
        if (labels.size <= suffixLen) return h // the host is a suffix itself (github.io): its own site
        return labels.takeLast(suffixLen + 1).joinToString(".")
    }

    /** The site of an http(s) URL; null for every other scheme (about:, data:, file:, blob:, javascript:, ...). */
    fun ofUrl(url: String?): String? {
        if (url == null) return null
        val t = url.trimStart()
        if (!t.startsWith("http://", ignoreCase = true) && !t.startsWith("https://", ignoreCase = true)) return null
        return registrable(HostUtils.hostOfUrl(t))
    }

    /** The site a user typed (a host, a URL or "www.example.com"); null when it is not a valid host. */
    fun ofInput(input: String?): String? {
        val text = input?.trim().orEmpty()
        if (text.isEmpty()) return null
        val host = if (text.contains("://")) HostUtils.hostOfUrl(text) else HostUtils.normalizeHost(text)
        return registrable(host?.removePrefix("www."))
    }
}

/**
 * Sites that share one identity (one WebView profile). A group is a list of site keys; an entry `google.*` stands for
 * the brand under any public suffix (`google.pl`, `google.co.uk`). The first entry of a group is its canonical name
 * (shown in the UI, hashed into the profile name). The built-in groups cover the logins that span several domains;
 * the user's own groups ("Linked sites") are merged with them: groups that overlap become one.
 */
object IdentityGroups {
    /** Built-in groups: single sign-on across one company's domains. Deliberately short. */
    val BUILT_IN: List<List<String>> = listOf(
        listOf(
            "google.com", "google.*", "youtube.com", "youtu.be", "gmail.com", "googlemail.com", "googleusercontent.com", "gstatic.com",
            "ggpht.com", "googleapis.com", "blogger.com",
        ),
        listOf(
            "microsoft.com", "live.com", "office.com", "office365.com", "microsoftonline.com", "outlook.com",
            "msn.com", "bing.com", "skype.com", "sharepoint.com", "onedrive.com", "xbox.com", "azure.com", "microsoft365.com",
            "msauth.net", "msftauth.net", "windows.net", "windows.com", "visualstudio.com",
        ),
        listOf("apple.com", "icloud.com", "icloud.com.cn", "mzstatic.com", "me.com"),
        listOf("facebook.com", "fb.com", "instagram.com", "messenger.com", "whatsapp.com", "meta.com", "facebook.net", "fbcdn.net", "oculus.com"),
        listOf("amazon.com", "amazon.*", "primevideo.com", "audible.com", "twitch.tv", "a2z.com"),
        listOf("x.com", "twitter.com", "t.co", "twimg.com"),
        listOf("yahoo.com", "yahoo.*", "aol.com", "yimg.com"),
        listOf("adobe.com", "adobelogin.com", "adobe.io", "typekit.com"),
        listOf("atlassian.com", "atlassian.net", "bitbucket.org", "trello.com"),
        listOf("paypal.com", "paypal.*", "paypalobjects.com"),
        listOf("github.com", "githubassets.com", "githubusercontent.com"),
        listOf("dropbox.com", "dropboxstatic.com", "dropboxusercontent.com"),
    )

    private const val MAX_USER_GROUPS = 40
    private const val MAX_GROUP_SIZE = 20

    /** True when a group entry is a brand wildcard (`google.*`). */
    fun isWildcard(entry: String) = entry.endsWith(".*")

    /** Whether the wildcard / exact [entry] covers the site key [key]. */
    fun matches(entry: String, key: String): Boolean {
        if (!isWildcard(entry)) return entry == key
        val brand = entry.removeSuffix(".*")
        val rest = key.substringAfter('.', "")
        return key.substringBefore('.') == brand && rest.isNotEmpty() && SiteKey.isSuffix(rest)
    }

    /** User groups cleaned up: every entry a valid site key, a group has 2..20 distinct entries, at most 40 groups. */
    fun sanitizeLinks(links: List<List<String>>): List<List<String>> =
        links.mapNotNull { group ->
            group.mapNotNull { SiteKey.ofInput(it) }.distinct().take(MAX_GROUP_SIZE).takeIf { it.size >= 2 }
        }.distinct().take(MAX_USER_GROUPS)

    /** [links] with [a] and [b] linked: every user group holding either of them is merged with the other one's. */
    fun link(links: List<List<String>>, a: String, b: String): List<List<String>> {
        if (a == b) return links
        val touching = links.filter { a in it || b in it }
        val merged = (touching.flatten() + a + b).distinct().take(MAX_GROUP_SIZE)
        return sanitizeLinks(links.filterNot { it in touching } + listOf(merged))
    }

    /** [links] without the group at [index]. */
    fun unlink(links: List<List<String>>, index: Int): List<List<String>> =
        links.filterIndexed { i, _ -> i != index }

    /**
     * What a user typed into "add a group" (sites or URLs separated by commas, semicolons, spaces or new lines) as a
     * group: null unless every entry is a valid site and there are at least two different ones.
     */
    fun parseGroup(input: String): List<String>? {
        val parts = input.split(Regex("[,;\\s]+")).filter { it.isNotBlank() }
        val sites = parts.map { SiteKey.ofInput(it) ?: return null }.distinct()
        return sites.takeIf { it.size >= 2 && it.size <= MAX_GROUP_SIZE }
    }

    /** `a.com + b.com` for the list in the settings. */
    fun label(group: List<String>): String = group.joinToString(" + ")
}

/**
 * Maps a site to its identity (the canonical key of the group it belongs to, else the site itself) and an identity to
 * its WebView profile name. Built once per set of user links; [identityOf] is a map lookup after the first call.
 */
class IdentityResolver(userLinks: List<List<String>> = emptyList()) {
    private val groups: List<List<String>> = IdentityGroups.BUILT_IN + IdentityGroups.sanitizeLinks(userLinks)

    /** Union-find over [groups]: two groups are one identity when they share an entry (or one's wildcard covers the other's site). */
    private val component: IntArray = IntArray(groups.size) { it }

    private fun find(i: Int): Int {
        var r = i
        while (component[r] != r) r = component[r]
        var c = i
        while (component[c] != r) { val next = component[c]; component[c] = r; c = next }
        return r
    }

    private val canonical = HashMap<Int, String>()
    private val cache = HashMap<String, String>()

    init {
        for (i in groups.indices) for (j in i + 1 until groups.size) {
            if (overlap(groups[i], groups[j])) {
                val a = find(i); val b = find(j)
                if (a != b) component[maxOf(a, b)] = minOf(a, b) // the earlier group (built-in first) names the identity
            }
        }
        for (i in groups.indices) {
            val root = find(i)
            if (root !in canonical) canonical[root] = groups[root].first { !IdentityGroups.isWildcard(it) }
        }
    }

    private fun overlap(a: List<String>, b: List<String>): Boolean = a.any { x ->
        b.any { y -> x == y || (!IdentityGroups.isWildcard(x) && IdentityGroups.matches(y, x)) || (!IdentityGroups.isWildcard(y) && IdentityGroups.matches(x, y)) }
    }

    /** The identity of a site key (its group's canonical key, else the key). */
    fun identityOf(siteKey: String): String = cache.getOrPut(siteKey) {
        val index = groups.indexOfFirst { g -> g.any { IdentityGroups.matches(it, siteKey) } }
        if (index < 0) siteKey else canonical.getValue(find(index))
    }

    /** The identity of a page's URL; null for anything that is not an http(s) page. */
    fun identityOfUrl(url: String?): String? = SiteKey.ofUrl(url)?.let(::identityOf)

    /** Every site key of [identity] that is known by name (the canonical key first); just the key for a lone site. */
    fun membersOf(identity: String): List<String> {
        val roots = groups.indices.filter { i -> canonical[find(i)] == identity }
        if (roots.isEmpty()) return listOf(identity)
        return roots.flatMap { groups[it] }.filterNot(IdentityGroups::isWildcard).distinct()
    }

    /** The WebView profile name of a page's identity; null for a non-web URL. */
    fun profileOfUrl(url: String?): String? = identityOfUrl(url)?.let(ProfileNames::forIdentity)
}

/** Names of the WebView profiles the identity feature creates. */
object ProfileNames {
    private const val PREFIX = "s_"
    private const val HEX_LEN = 16

    /** `s_` + 16 hex digits of SHA-256 over the identity key: a valid profile name for any site (no dots, no case). */
    fun forIdentity(identity: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest("monobrowser-identity:$identity".toByteArray(Charsets.UTF_8))
        return PREFIX + digest.take(HEX_LEN / 2).joinToString("") { "%02x".format(it) }
    }

    /** True for a profile made by this feature (not the default one, not the private one). */
    fun isSiteProfile(name: String): Boolean =
        name.length == PREFIX.length + HEX_LEN && name.startsWith(PREFIX) && name.drop(PREFIX.length).all { it in '0'..'9' || it in 'a'..'f' }
}
