package com.voluene.monobrowser.browser

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import java.net.URI

/** An icon a page declares: `<link rel=... href sizes type>`, [url] already absolute. */
data class IconLink(val url: String, val rel: String, val sizes: String = "", val type: String = "")

/** Which of a page's icons to download (pure, unit-tested). */
object FaviconCandidates {
    /** A declared icon at least this big is good enough for the large places (start page tiles). */
    const val GOOD_SIZE = 48
    const val MAX_TRIES = 3
    private const val APPLE_DEFAULT_SIZE = 180
    private const val UNSIZED_ICON_SIZE = 32
    private const val MAX_URL = 2048

    /**
     * Reads the page's icon links and its own address. Changes nothing and leaves no globals. Only https links of a
     * sensible length are returned (an inline `data:` icon could be huge).
     */
    const val SCRIPT = """(function(){try{
var out=[],links=document.querySelectorAll('link[rel][href]');
for(var i=0;i<links.length&&out.length<24;i++){
var l=links[i],rel=String(l.getAttribute('rel')).toLowerCase();
if(!/(^|\s)(icon|apple-touch-icon|apple-touch-icon-precomposed)(\s|$)/.test(rel))continue;
var href=String(l.href);
if(href.slice(0,6)!=='https:'||href.length>2048)continue;
out.push([href,rel,String(l.getAttribute('sizes')||''),String(l.getAttribute('type')||'')]);
}
return [String(location.href),out];
}catch(e){return null}})()"""

    class Probe(val pageUrl: String, val links: List<IconLink>)

    /** The answer of [SCRIPT] as `evaluateJavascript` hands it over; null for anything else. */
    fun parse(json: String?): Probe? = runCatching {
        val root = Json.parseToJsonElement(json!!) as JsonArray
        fun text(e: Any?): String = (e as JsonPrimitive).also { require(it.isString) }.content
        val links = (root[1] as JsonArray).mapNotNull { row ->
            val f = row as? JsonArray ?: return@mapNotNull null
            if (f.size < 4) null else IconLink(text(f[0]), text(f[1]), text(f[2]), text(f[3]))
        }
        Probe(text(root[0]), links)
    }.getOrNull()

    /**
     * The URLs to try, best first (https raster images only; SVG is skipped, Android cannot decode it). Icons of
     * [GOOD_SIZE] and more come first: the sharpest the store can hold ([FaviconPolicy.MAX_SIZE]), and among equally
     * good ones the smallest file. When none is that big, the site's `/apple-touch-icon.png` is tried before the small ones.
     */
    fun rank(links: List<IconLink>, pageUrl: String): List<String> {
        val usable = links.filter { isHttps(it.url) && it.url.length <= MAX_URL && !isSvg(it) }.map { it.url to sizeOf(it) }
        val (good, small) = usable.partition { it.second >= GOOD_SIZE }
        val ordered = good.sortedWith(compareByDescending<Pair<String, Int>> { minOf(it.second, FaviconPolicy.MAX_SIZE) }.thenBy { it.second })
            .map { it.first }
        val fallback = if (good.isEmpty()) listOfNotNull(defaultAppleIcon(pageUrl)) else emptyList()
        return (ordered + fallback + small.sortedByDescending { it.second }.map { it.first }).distinct().take(MAX_TRIES)
    }

    fun isHttps(url: String): Boolean = url.startsWith("https://", ignoreCase = true)

    /** The declared size (the largest of `sizes`, the shorter side of each); a guess from the kind when there is none. */
    fun sizeOf(link: IconLink): Int {
        val declared = link.sizes.lowercase().split(' ', '\t', '\n').mapNotNull { token ->
            val parts = token.split('x')
            if (parts.size != 2) return@mapNotNull null
            val w = parts[0].toIntOrNull() ?: return@mapNotNull null
            val h = parts[1].toIntOrNull() ?: return@mapNotNull null
            minOf(w, h)
        }.maxOrNull()
        return declared ?: if ("apple-touch-icon" in link.rel) APPLE_DEFAULT_SIZE else UNSIZED_ICON_SIZE
    }

    private fun isSvg(link: IconLink): Boolean =
        "svg" in link.type.lowercase() || link.url.substringBefore('#').substringBefore('?').endsWith(".svg", ignoreCase = true)

    private fun defaultAppleIcon(pageUrl: String): String? {
        val uri = runCatching { URI(pageUrl) }.getOrNull() ?: return null
        val host = uri.host ?: return null
        val port = if (uri.scheme.equals("https", true) && uri.port != -1) ":${uri.port}" else ""
        return "https://$host$port/apple-touch-icon.png"
    }
}
