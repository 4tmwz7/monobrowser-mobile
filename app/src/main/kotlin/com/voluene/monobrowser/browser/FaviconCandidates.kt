package com.voluene.monobrowser.browser

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import java.net.URI

/** An icon a page declares: `<link rel=... href sizes type>`, [url] already absolute. */
data class IconLink(val url: String, val rel: String, val sizes: String = "", val type: String = "")

/** An icon to download. [monochrome] = a `mask-icon`: a one-colour shape that needs a backdrop of its own. */
data class IconCandidate(val url: String, val monochrome: Boolean = false)

/** Which of a page's icons to download (pure, unit-tested). */
object FaviconCandidates {
    /** A declared icon at least this big is good enough for the large places (start page tiles). */
    const val GOOD_SIZE = 48
    const val MAX_TRIES = 3
    private const val APPLE_DEFAULT_SIZE = 180
    private const val UNSIZED_ICON_SIZE = 32
    private const val MAX_URL = 2048
    /** `fluid-icon` carries no `sizes`; by convention it is this big. */
    private const val FLUID_SIZE = 512

    /**
     * Reads the page's icon links and its own address. Changes nothing and leaves no globals. Only https links of a
     * sensible length are returned (an inline `data:` icon could be huge).
     */
    const val SCRIPT = """(function(){try{
var out=[],links=document.querySelectorAll('link[rel][href]');
for(var i=0;i<links.length&&out.length<24;i++){
var l=links[i],rel=String(l.getAttribute('rel')).toLowerCase();
if(!/(^|\s)(icon|apple-touch-icon|apple-touch-icon-precomposed|fluid-icon|mask-icon)(\s|$)/.test(rel))continue;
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

    private class Ranked(val url: String, val size: Int, val scalable: Boolean)

    /**
     * What to try, best first (https only). Icons of [GOOD_SIZE] and more come first: the sharpest the store can hold
     * ([FaviconPolicy.MAX_SIZE]; an SVG is scalable, so it counts as that). Among equally good ones a raster file comes
     * before an SVG (it is drawn as the site made it, the SVG renderer covers only part of the format), then the smallest.
     * When none is that big, the site's `/apple-touch-icon.png` is tried before the small ones. A `mask-icon` is a bare
     * one-colour shape: the last resort.
     */
    fun rank(links: List<IconLink>, pageUrl: String): List<IconCandidate> {
        val (masks, icons) = links.filter { isHttps(it.url) && it.url.length <= MAX_URL }.partition { isRel(it, "mask-icon") }
        val usable = icons.map {
            val scalable = isSvg(it)
            Ranked(it.url, if (scalable) FaviconPolicy.MAX_SIZE else sizeOf(it), scalable)
        }
        val (good, small) = usable.partition { it.size >= GOOD_SIZE }
        val ordered = good.sortedWith(
            compareByDescending<Ranked> { minOf(it.size, FaviconPolicy.MAX_SIZE) }.thenBy { it.scalable }.thenBy { it.size },
        ).map { IconCandidate(it.url) }
        val fallback = if (good.isEmpty()) listOfNotNull(defaultAppleIcon(pageUrl)?.let { IconCandidate(it) }) else emptyList()
        val rest = small.sortedByDescending { it.size }.map { IconCandidate(it.url) } + masks.map { IconCandidate(it.url, monochrome = true) }
        return (ordered + fallback + rest).distinctBy { it.url }.take(MAX_TRIES)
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
        return declared ?: when {
            "apple-touch-icon" in link.rel -> APPLE_DEFAULT_SIZE
            isRel(link, "fluid-icon") -> FLUID_SIZE
            else -> UNSIZED_ICON_SIZE
        }
    }

    private fun isRel(link: IconLink, name: String): Boolean = link.rel.lowercase().split(' ', '\t', '\n').contains(name)

    private fun isSvg(link: IconLink): Boolean =
        "svg" in link.type.lowercase() || link.url.substringBefore('#').substringBefore('?').endsWith(".svg", ignoreCase = true)

    private fun defaultAppleIcon(pageUrl: String): String? {
        val uri = runCatching { URI(pageUrl) }.getOrNull() ?: return null
        val host = uri.host ?: return null
        val port = if (uri.scheme.equals("https", true) && uri.port != -1) ":${uri.port}" else ""
        return "https://$host$port/apple-touch-icon.png"
    }
}
