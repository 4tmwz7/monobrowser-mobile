package com.voluene.monobrowser.settings

import com.voluene.monobrowser.adblock.HostUtils
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.abs

/**
 * Zoom remembered for one site: text size in percent (the text size dialog), the page zoom in percent (menu, Ctrl+/-,
 * Ctrl+wheel: the whole layout re-flowed, like desktop Chrome) and the page scale the user pinched to, as a factor of
 * the page's own initial scale (so the same factor fits any screen width and desktop mode). Null = the default
 * (the global text size; 100 % page zoom, which has no global setting).
 */
@Serializable
data class SiteZoomEntry(val textZoom: Int? = null, val pageScale: Float? = null, val pageZoom: Int? = null) {
    val isEmpty: Boolean get() = textZoom == null && pageScale == null && pageZoom == null
}

/** Stored as `site-zoom.json`: `{"sites":{"example.com":{"textZoom":130}}}`. */
@Serializable
data class SiteZoomData(val sites: Map<String, SiteZoomEntry> = emptyMap())

/** Pure per-host zoom rules (unit-tested); TabManager keeps the state (a file for normal tabs, memory for private ones). */
object SiteZoom {
    const val MAX_SITES = 500
    val TEXT_RANGE = 50..300
    /** Page zoom (menu, Ctrl+= / Ctrl+-, Ctrl+wheel): the steps of desktop Chrome's zoom (minus the extremes). */
    val PAGE_ZOOM_STEPS = listOf(50, 67, 75, 80, 90, 100, 110, 125, 150, 175, 200)
    val PAGE_ZOOM_RANGE = 25..300
    const val PAGE_ZOOM_DEFAULT = 100
    const val MIN_SCALE = 0.25f
    const val MAX_SCALE = 5f
    /** A pinch that ends this close to the page's own scale counts as "back to normal". */
    const val SCALE_EPSILON = 0.05f

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    /** The key of a page's site: its host without "www." (subdomains are separate sites, like Chrome's zoom). */
    fun key(urlOrHost: String?): String? = HostUtils.normalizeHost(urlOrHost)

    fun lookup(data: SiteZoomData, urlOrHost: String?): SiteZoomEntry? = key(urlOrHost)?.let { data.sites[it] }

    /** Text size for a page: the site's own, else [default]. */
    fun textZoom(data: SiteZoomData, urlOrHost: String?, default: Int): Int = lookup(data, urlOrHost)?.textZoom ?: default

    /** Page zoom of a page's site in percent (100 = none). */
    fun pageZoom(data: SiteZoomData, urlOrHost: String?): Int = lookup(data, urlOrHost)?.pageZoom ?: PAGE_ZOOM_DEFAULT

    /** Stores the page zoom [percent] for the site; 100 % removes it (the page is left untouched). */
    fun withPageZoom(data: SiteZoomData, urlOrHost: String?, percent: Int): SiteZoomData {
        val key = key(urlOrHost) ?: return data
        val value = percent.coerceIn(PAGE_ZOOM_RANGE.first, PAGE_ZOOM_RANGE.last).takeIf { it != PAGE_ZOOM_DEFAULT }
        return put(data, key) { it.copy(pageZoom = value) }
    }

    /** Sites with a page zoom other than 100 %, as host to percent (oldest first). */
    fun pageZooms(data: SiteZoomData): Map<String, Int> =
        data.sites.mapNotNull { (host, entry) -> entry.pageZoom?.takeIf { it != PAGE_ZOOM_DEFAULT }?.let { host to it } }.toMap()

    /**
     * Stores [textZoom] for the site; the global default ([default]) itself removes the site's text size (so changing
     * the default later still applies there).
     */
    fun withText(data: SiteZoomData, urlOrHost: String?, textZoom: Int, default: Int): SiteZoomData {
        val key = key(urlOrHost) ?: return data
        val value = textZoom.coerceIn(TEXT_RANGE.first, TEXT_RANGE.last).takeIf { it != default }
        return put(data, key) { it.copy(textZoom = value) }
    }

    /** Stores a pinch result ([factor] of the page's initial scale); ~1 removes it. */
    fun withScale(data: SiteZoomData, urlOrHost: String?, factor: Float): SiteZoomData {
        val key = key(urlOrHost) ?: return data
        if (factor.isNaN() || factor.isInfinite()) return data
        val value = factor.coerceIn(MIN_SCALE, MAX_SCALE).takeIf { abs(it - 1f) >= SCALE_EPSILON }
        return put(data, key) { it.copy(pageScale = value) }
    }

    fun reset(data: SiteZoomData, urlOrHost: String?): SiteZoomData {
        val key = key(urlOrHost) ?: return data
        return if (key in data.sites) data.copy(sites = data.sites - key) else data
    }

    private fun put(data: SiteZoomData, key: String, change: (SiteZoomEntry) -> SiteZoomEntry): SiteZoomData {
        val entry = change(data.sites[key] ?: SiteZoomEntry())
        val sites = if (entry.isEmpty) data.sites - key else (data.sites - key) + (key to entry)
        // Oldest entries go first when there are too many (map order = insertion order, updated sites move to the end).
        return SiteZoomData(sites.entries.toList().takeLast(MAX_SITES).associate { it.key to it.value })
    }

    fun sanitize(data: SiteZoomData): SiteZoomData = SiteZoomData(
        data.sites.mapNotNull { (host, entry) ->
            val key = key(host) ?: return@mapNotNull null
            val clean = SiteZoomEntry(
                textZoom = entry.textZoom?.coerceIn(TEXT_RANGE.first, TEXT_RANGE.last),
                pageScale = entry.pageScale?.takeIf { !it.isNaN() && !it.isInfinite() }?.coerceIn(MIN_SCALE, MAX_SCALE),
                pageZoom = entry.pageZoom?.coerceIn(PAGE_ZOOM_RANGE.first, PAGE_ZOOM_RANGE.last)?.takeIf { it != PAGE_ZOOM_DEFAULT },
            )
            if (clean.isEmpty) null else key to clean
        }.takeLast(MAX_SITES).toMap(),
    )

    fun decode(text: String): SiteZoomData? = runCatching { sanitize(json.decodeFromString(SiteZoomData.serializer(), text)) }.getOrNull()

    fun encode(data: SiteZoomData): String = json.encodeToString(SiteZoomData.serializer(), sanitize(data))
}
