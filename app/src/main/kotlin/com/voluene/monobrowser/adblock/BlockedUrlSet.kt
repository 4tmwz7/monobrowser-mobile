package com.voluene.monobrowser.adblock

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * The (URL, resource type) pairs blocked during one page load of one tab. A page that retries a blocked request in a
 * tight loop (an ad script re-fetching its config after our empty answer; tens of thousands of identical requests were
 * seen) counts ONCE, in the page's badge and in the persistent statistics alike, and the repeats are answered without
 * asking the engine again ([contains]). The type is part of the key because the engine's verdict depends on it.
 *
 * Thread-safe (WebView calls `shouldInterceptRequest` on several IO threads; [clear] comes from the main thread when
 * a new document starts). Bounded: at most [cap] entries are remembered and counted per load; past it requests are
 * still blocked but no longer counted (a page inventing a new URL per retry cannot grow memory or the counters
 * without limit). URLs longer than [MAX_KEY] chars are keyed by their first [MAX_KEY] chars, their length and a 64-bit
 * hash of the whole URL.
 */
class BlockedUrlSet(private val cap: Int = DEFAULT_CAP) {
    /** Per-[ResourceType] maps avoid allocating a `"<ordinal>|<url>"` key string on every subresource check. */
    private val byType = Array(ResourceType.entries.size) { ConcurrentHashMap<String, BlockDecision>() }
    private val size = AtomicInteger()

    /** Cached decision for ([url], [type]) when already blocked/redirected in this page load; null when unseen. */
    fun get(url: String, type: ResourceType): BlockDecision? {
        if (size.get() == 0) return null
        val bucket = byType[type.ordinal]
        if (bucket.isEmpty()) return null
        return bucket[urlKey(url)]
    }

    /** True when [url] was already blocked as [type] in this page load (the engine need not be asked again). */
    fun contains(url: String, type: ResourceType): Boolean = get(url, type) != null

    /** Remembers [url] with [decision]: true when it is new and counted, false for a repeat or when the cap is reached. */
    fun record(url: String, type: ResourceType, decision: BlockDecision): Boolean {
        if (size.get() >= cap) return false
        if (byType[type.ordinal].putIfAbsent(urlKey(url), decision) != null) return false
        size.incrementAndGet()
        return true
    }

    /** Remembers [url] as [BlockDecision.Block]: true when it is new and counted, false for a repeat or when the cap is reached. */
    fun add(url: String, type: ResourceType): Boolean = record(url, type, BlockDecision.Block)

    /** A new document starts (or the site changed under the same one). */
    fun clear() {
        if (size.get() == 0) return
        for (bucket in byType) if (bucket.isNotEmpty()) bucket.clear()
        size.set(0)
    }

    internal fun urlKey(url: String): String =
        if (url.length <= MAX_KEY) url else url.substring(0, MAX_KEY) + '#' + url.length + '#' + hash64(url)

    internal fun key(url: String, type: ResourceType): String =
        type.ordinal.toString() + '|' + urlKey(url)

    /** FNV-1a over the UTF-16 chars, 64 bits (a different function from `String.hashCode`, so collisions need both). */
    private fun hash64(s: String): Long {
        var h = -0x340d631b7bdddcdbL // 0xcbf29ce484222325
        for (c in s) {
            h = (h xor c.code.toLong()) * 0x100000001b3L
        }
        return h
    }

    companion object {
        const val DEFAULT_CAP = 4096
        const val MAX_KEY = 512
    }
}
