package com.voluene.monobrowser.adblock

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Host helpers shared by the exception list and the blocker. Port of desktop `adblock-exceptions.ts`. */
object HostUtils {
    private val HOST_LABEL = Regex("^[a-z0-9_]([a-z0-9_-]{0,61}[a-z0-9_])?$")
    private val SCHEME = Regex("^[a-z][a-z0-9+.-]*://")

    /** Lowercase host of an absolute URL without port / userinfo; null when there is none. */
    fun hostOfUrl(url: String?): String? {
        if (url.isNullOrEmpty()) return null
        val lower = url.trim().lowercase()
        val m = SCHEME.find(lower) ?: return null
        val rest = lower.substring(m.range.last + 1)
        val authority = rest.takeWhile { it != '/' && it != '?' && it != '#' }.substringAfterLast('@')
        val host = if (authority.startsWith("[")) authority.substringBefore(']') + "]" else authority.substringBefore(':')
        return host.ifEmpty { null }
    }

    /** Normalizes a hostname or URL to a lowercase host without a leading "www."; null when invalid. */
    fun normalizeHost(input: String?): String? {
        var value = input?.trim()?.lowercase() ?: return null
        if (value.isEmpty() || value.length > 300) return null
        if (SCHEME.containsMatchIn(value)) {
            value = hostOfUrl(value) ?: return null
        } else if (value.any { it == '/' || it == '?' || it == '#' || it == '@' || it.isWhitespace() }) {
            return null
        }
        value = value.removeSuffix(".").removePrefix("www.")
        if (value.isEmpty() || value.length > 253 || value.contains(':')) return null
        if (!value.split('.').all { HOST_LABEL.matches(it) }) return null
        return value
    }

    /** True when [host] equals an allowlisted site or is one of its subdomains. */
    fun isHostExcepted(host: String?, exceptions: Set<String>): Boolean {
        if (exceptions.isEmpty()) return false
        var candidate = normalizeHost(host) ?: return false
        while (true) {
            if (candidate in exceptions) return true
            val dot = candidate.indexOf('.')
            if (dot < 0) return false
            candidate = candidate.substring(dot + 1)
        }
    }
}

/**
 * Per-site adblock allowlist (host -> adblock disabled on that site and its subdomains).
 * Persisted as `{"hosts":["a.com","b.org"]}` (same shape as desktop). Thread-safe.
 * [file] may be null for a purely in-memory store (tests).
 */
class AdblockExceptions(
    private val file: File?,
    private val scope: CoroutineScope? = null,
    loadInBackground: Boolean = false,
) {
    private val initial: Set<String> = if (file != null && (!loadInBackground || scope == null)) readFile(file) else emptySet()
    @Volatile private var hosts: Set<String> = initial
    private val lock = Any()
    private var mutated = false
    private val lookupCache = ConcurrentHashMap<String, Boolean>()
    private val _hostsFlow = kotlinx.coroutines.flow.MutableStateFlow(initial.toList().sorted())

    init {
        if (file != null && loadInBackground && scope != null) {
            scope.launch {
                val disk = readFile(file)
                if (disk.isEmpty()) return@launch
                synchronized(lock) {
                    if (mutated) return@synchronized
                    hosts = disk
                    lookupCache.clear()
                    _hostsFlow.value = disk.sorted()
                }
            }
        }
    }

    /** Observable sorted list (settings screen, menu toggle label). */
    val hostsFlow: kotlinx.coroutines.flow.StateFlow<List<String>> = _hostsFlow

    fun list(): List<String> = hosts.sorted()

    /** True when adblock is disabled for [hostOrUrl] (exact host or subdomain of an excepted site). */
    fun contains(hostOrUrl: String?): Boolean {
        val set = hosts
        if (set.isEmpty() || hostOrUrl == null) return false
        lookupCache[hostOrUrl]?.let { return it }
        val result = HostUtils.isHostExcepted(HostUtils.hostOfUrl(hostOrUrl) ?: hostOrUrl, set)
        if (lookupCache.size >= MAX_LOOKUP_CACHE) lookupCache.clear()
        lookupCache[hostOrUrl] = result
        return result
    }

    /** Returns false when [hostOrUrl] is not a valid host. */
    fun add(hostOrUrl: String): Boolean {
        val host = HostUtils.normalizeHost(hostOrUrl) ?: return false
        synchronized(lock) {
            mutated = true
            hosts = hosts + host
            saveLocked()
        }
        return true
    }

    /** Returns false when [hostOrUrl] is not a valid host. */
    fun remove(hostOrUrl: String): Boolean {
        val host = HostUtils.normalizeHost(hostOrUrl) ?: return false
        synchronized(lock) {
            mutated = true
            hosts = hosts - host
            saveLocked()
        }
        return true
    }

    /**
     * A backup import: [incoming] replaces the list ([replace]) or is added to it. One file write; callable off the
     * main thread.
     */
    fun importAll(incoming: Collection<String>, replace: Boolean) {
        val valid = incoming.mapNotNull { HostUtils.normalizeHost(it) }.toSet()
        synchronized(lock) {
            mutated = true
            hosts = if (replace) valid else hosts + valid
            saveLocked()
        }
    }

    /** Flips the exception; returns true when the host is excepted afterwards, null when invalid. */
    fun toggle(hostOrUrl: String): Boolean? {
        val host = HostUtils.normalizeHost(hostOrUrl) ?: return null
        synchronized(lock) {
            mutated = true
            val nowExcepted = host !in hosts
            hosts = if (nowExcepted) hosts + host else hosts - host
            saveLocked()
            return nowExcepted
        }
    }

    /**
     * Menu toggle for the page being viewed: when the site is already excepted (directly or through a parent
     * domain such as `example.com` for `news.example.com`) the matching entry is removed, otherwise the host is
     * added. Returns true when adblock is disabled for the site afterwards, null for an invalid host.
     */
    fun toggleSite(hostOrUrl: String): Boolean? {
        val host = HostUtils.normalizeHost(HostUtils.hostOfUrl(hostOrUrl) ?: hostOrUrl) ?: return null
        synchronized(lock) {
            mutated = true
            var candidate: String? = host
            var matching: String? = null
            while (candidate != null) {
                if (candidate in hosts) { matching = candidate; break }
                val dot = candidate.indexOf('.')
                candidate = if (dot < 0) null else candidate.substring(dot + 1)
            }
            hosts = if (matching != null) hosts - matching else hosts + host
            saveLocked()
            return matching == null
        }
    }

    private fun saveLocked() {
        val snapshot = hosts
        lookupCache.clear()
        _hostsFlow.value = snapshot.sorted()
        val f = file ?: return
        val text = serialize(snapshot)
        if (scope != null) {
            scope.launch { writeFile(f, text) }
        } else {
            writeFile(f, text)
        }
    }

    private fun writeFile(f: File, text: String) {
        try {
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(f)) {
                f.writeText(text)
                tmp.delete()
            }
        } catch (_: Exception) {
            // Best effort: the in-memory list stays authoritative for this process.
        }
    }

    companion object {
        private const val MAX_LOOKUP_CACHE = 256
        fun serialize(hosts: Collection<String>): String =
            hosts.sorted().joinToString(",", prefix = "{\"hosts\":[", postfix = "]}") { "\"$it\"" }

        /** Lenient parse of `{"hosts":[...]}` or a bare `[...]`: sorted, de-duplicated, validated. */
        fun parse(json: String): Set<String> {
            val body = json.substringAfter('[', "").substringBeforeLast(']', "")
            return Regex("\"([^\"\\\\]*)\"").findAll(body)
                .mapNotNull { HostUtils.normalizeHost(it.groupValues[1]) }
                .toSortedSet()
        }

        private fun readFile(file: File): Set<String> =
            try {
                if (file.exists()) parse(file.readText()) else emptySet()
            } catch (_: Exception) {
                emptySet()
            }
    }
}
