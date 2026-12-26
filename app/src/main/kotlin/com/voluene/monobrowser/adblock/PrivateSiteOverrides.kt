package com.voluene.monobrowser.adblock

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * What the "This site" switches of a PRIVATE tab change: ad blocking per host, fingerprint noise and other sites'
 * cookies per site, kept in
 * memory only (Firefox-like). A private tab never writes the saved per-site settings; the answer it gets instead comes
 * from here, on top of those settings, and only for private tabs. The whole store is dropped when the last private
 * tab closes ([clear]) and is never written to disk. Thread-safe (read from WebView IO threads).
 */
class PrivateSiteOverrides {
    private val _adblock = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    private val _fingerprint = MutableStateFlow<Map<String, Boolean>>(emptyMap())

    /** Normalized host -> ad blocking switched on (true) or off (false) for it and its subdomains. */
    val adblock: StateFlow<Map<String, Boolean>> = _adblock

    /** Site (registrable domain) -> fingerprint noise switched on (true) or off (false). */
    val fingerprint: StateFlow<Map<String, Boolean>> = _fingerprint

    private val _cookies = MutableStateFlow<Map<String, Boolean>>(emptyMap())

    /** The override for [hostOrUrl]: its own entry, else the one of the nearest parent domain; null when there is none. */
    fun adblockFor(hostOrUrl: String?): Boolean? {
        val overrides = _adblock.value
        if (overrides.isEmpty() || hostOrUrl == null) return null
        // Asked for every request of a page, always with the page's address: parsed once, not every time.
        lastLookup?.let { if (it.overrides === overrides && it.input == hostOrUrl) return it.result }
        return lookup(hostOrUrl, overrides).also { lastLookup = Lookup(hostOrUrl, overrides, it) }
    }

    private class Lookup(val input: String, val overrides: Map<String, Boolean>, val result: Boolean?)

    @Volatile private var lastLookup: Lookup? = null

    /** Ad blocking on / off for [hostOrUrl] (and its subdomains) in private tabs. False when it is not a valid host. */
    fun setAdblock(hostOrUrl: String?, enabled: Boolean): Boolean {
        val host = HostUtils.normalizeHost(HostUtils.hostOfUrl(hostOrUrl) ?: hostOrUrl) ?: return false
        _adblock.value = _adblock.value + (host to enabled)
        return true
    }

    /** Forgets every ad blocking override that applies to [hostOrUrl] (its own and its parents'). */
    fun clearAdblock(hostOrUrl: String?) {
        var candidate = HostUtils.normalizeHost(HostUtils.hostOfUrl(hostOrUrl) ?: hostOrUrl) ?: return
        var map = _adblock.value
        while (true) {
            map = map - candidate
            val dot = candidate.indexOf('.')
            if (dot < 0) break
            candidate = candidate.substring(dot + 1)
        }
        _adblock.value = map
    }

    fun fingerprintFor(site: String?): Boolean? = site?.let { _fingerprint.value[it] }

    fun setFingerprint(site: String, active: Boolean) {
        _fingerprint.value = _fingerprint.value + (site to active)
    }

    fun clearFingerprint(site: String?) {
        if (site != null) _fingerprint.value = _fingerprint.value - site
    }

    /** Site (registrable domain) -> cookies of other sites allowed (true) or refused (false). */
    fun cookiesFor(site: String?): Boolean? = site?.let { _cookies.value[it] }

    fun setCookies(site: String, allowed: Boolean) {
        _cookies.value = _cookies.value + (site to allowed)
    }

    fun clearCookies(site: String?) {
        if (site != null) _cookies.value = _cookies.value - site
    }

    /** True when any override exists for the host / site of a page (the "Reset all" button then has something to do). */
    fun hasAnyFor(hostOrUrl: String?, site: String?): Boolean = adblockFor(hostOrUrl) != null || fingerprintFor(site) != null || cookiesFor(site) != null

    /** The private session ended: nothing is kept. */
    fun clear() {
        _adblock.value = emptyMap()
        lastLookup = null
        _fingerprint.value = emptyMap()
        _cookies.value = emptyMap()
    }

    val isEmpty: Boolean get() = _adblock.value.isEmpty() && _fingerprint.value.isEmpty() && _cookies.value.isEmpty()

    companion object {
        /** [overrides] entry of [hostOrUrl] or its nearest parent domain (an entry for `news.a.com` beats one for `a.com`). */
        fun lookup(hostOrUrl: String?, overrides: Map<String, Boolean>): Boolean? {
            if (overrides.isEmpty() || hostOrUrl == null) return null
            var candidate = HostUtils.normalizeHost(HostUtils.hostOfUrl(hostOrUrl) ?: hostOrUrl) ?: return null
            while (true) {
                overrides[candidate]?.let { return it }
                val dot = candidate.indexOf('.')
                if (dot < 0) return null
                candidate = candidate.substring(dot + 1)
            }
        }
    }
}
