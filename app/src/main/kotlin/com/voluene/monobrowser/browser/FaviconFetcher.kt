package com.voluene.monobrowser.browser

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import com.voluene.monobrowser.adblock.AdBlocker
import com.voluene.monobrowser.adblock.BlockDecision
import com.voluene.monobrowser.adblock.ResourceType
import com.voluene.monobrowser.data.TopSites
import com.voluene.monobrowser.util.UrlUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Gets a sharper site icon than the one the WebView hands over (often 16 px): after a page of a normal tab has loaded,
 * reads the icons it declares ([FaviconCandidates]) and downloads the best one - https only, no cookies, size and time
 * limits, subject to the ad blocker, at most once per host per [FaviconPolicy.REFRESH_MS]. Private tabs and the Glance
 * are never looked at. Main thread only, apart from the download itself.
 */
internal class FaviconFetcher(
    private val core: TabCore,
    private val favicons: FaviconStore,
    private val adBlocker: AdBlocker,
) {
    private val io = Dispatchers.IO.limitedParallelism(2)

    fun onPageFinished(tabId: Long, url: String) {
        if (!core.settings.showFavicons || !isNormalPage(tabId, url)) return
        val host = TopSites.hostKey(url) ?: return
        val version = favicons.version.value // "clear data" meanwhile: nothing of this visit may be written
        core.scope.launch {
            if (!withContext(io) { favicons.fetchDue(host) }) return@launch
            val webView = core.webViews[tabId] ?: return@launch
            if (!isNormalPage(tabId, url)) return@launch
            val userAgent = webView.settings.userAgentString
            webView.evaluateJavascript(FaviconCandidates.SCRIPT) { raw ->
                val probe = FaviconCandidates.parse(raw) ?: return@evaluateJavascript
                // The tab may have moved on: the icons must belong to the host they are filed under.
                if (core.webViews[tabId] !== webView || TopSites.hostKey(probe.pageUrl) != host) return@evaluateJavascript
                core.scope.launch(io) { fetch(host, probe, userAgent, version) }
            }
        }
    }

    private fun isNormalPage(tabId: Long, url: String): Boolean {
        val tab = core.tab(tabId) ?: return false
        return !tab.isPrivate && tabId != core.glance.value?.id && tabId !in core.errorUrls && UrlUtils.isHttpUrl(url)
    }

    /** Blocking. The first candidate that downloads and decodes is offered to the store (which keeps the bigger one). */
    private fun fetch(host: String, probe: FaviconCandidates.Probe, userAgent: String, version: Int) {
        if (!favicons.claimFetch(host, version)) return
        for (candidate in FaviconCandidates.rank(probe.links, probe.pageUrl)) {
            val bytes = runCatching { download(candidate.url, probe.pageUrl, userAgent) }.getOrNull() ?: continue
            // Anything wrong with a file, a stack overflow or lack of memory included: the next candidate.
            val bitmap = runCatching { decode(bytes, candidate.monochrome) }.getOrNull() ?: continue
            try {
                runCatching { favicons.save(host, bitmap, version) }
            } finally {
                bitmap.recycle()
            }
            return
        }
    }

    /** Redirects are followed by hand so that every hop is https and passes the ad blocker. */
    private fun download(start: String, pageUrl: String, userAgent: String): ByteArray? {
        val deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS
        var url = start
        repeat(MAX_REDIRECTS + 1) {
            if (!FaviconCandidates.isHttps(url) || blocked(url, pageUrl)) return null
            val connection = URL(url).openConnection() as HttpURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.connectTimeout = TIMEOUT_MS
                connection.readTimeout = TIMEOUT_MS
                connection.setRequestProperty("User-Agent", userAgent)
                connection.setRequestProperty("Accept", "image/svg+xml,image/png,image/x-icon,image/webp,image/*;q=0.8")
                val code = connection.responseCode
                if (code in 300..399) {
                    url = URL(URL(url), connection.getHeaderField("Location") ?: return null).toString()
                    return@repeat
                }
                if (code != HttpURLConnection.HTTP_OK || connection.contentLength > MAX_BYTES) return null
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8 * 1024)
                connection.inputStream.use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                        if (out.size() > MAX_BYTES || SystemClock.elapsedRealtime() > deadline) return null
                    }
                }
                return out.toByteArray()
            } finally {
                connection.disconnect()
            }
        }
        return null
    }

    private fun blocked(url: String, pageUrl: String): Boolean =
        adBlocker.isActiveFor(pageUrl) && adBlocker.decideActive(url, pageUrl, ResourceType.IMAGE) != BlockDecision.Allow

    /** A raster image; what is not one may be an SVG ([SvgIcon]). */
    private fun decode(bytes: ByteArray, monochrome: Boolean): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        if (options.outWidth <= 0 || options.outHeight <= 0) return SvgIcon.render(bytes, monochrome)
        if (options.outWidth !in 1..MAX_DIMENSION || options.outHeight !in 1..MAX_DIMENSION) return null
        options.inJustDecodeBounds = false
        options.inSampleSize = FaviconPolicy.sampleSize(maxOf(options.outWidth, options.outHeight))
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    private companion object {
        const val MAX_BYTES = 256 * 1024
        const val TIMEOUT_MS = 5_000
        const val MAX_REDIRECTS = 3
        const val MAX_DIMENSION = 2048
    }
}
