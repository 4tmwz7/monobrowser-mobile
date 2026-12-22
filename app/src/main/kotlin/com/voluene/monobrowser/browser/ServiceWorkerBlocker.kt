package com.voluene.monobrowser.browser

import android.webkit.ServiceWorkerClient
import android.webkit.ServiceWorkerController
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import androidx.webkit.ProfileStore
import com.voluene.monobrowser.adblock.AdBlocker
import com.voluene.monobrowser.adblock.BlockDecision
import com.voluene.monobrowser.adblock.BlockStats
import com.voluene.monobrowser.adblock.ResourceTypes
import com.voluene.monobrowser.util.UrlUtils
import java.io.ByteArrayInputStream

/** What a stopped request gets instead of the network. A fresh stream each time: a response owns its stream. */
internal object BlockResponses {
    private val EMPTY = ByteArray(0)

    /** An empty answer (204). */
    fun blocked() = WebResourceResponse("text/plain", "utf-8", 204, "Blocked", emptyMap(), ByteArrayInputStream(EMPTY))

    /** The stand-in resource of a `$redirect` rule (an empty script, a 1x1 gif, ...). */
    fun redirect(r: BlockDecision.Redirect) = WebResourceResponse(r.mimeType, r.encoding, 200, "OK", r.headers, ByteArrayInputStream(r.body))
}

/**
 * Requests made by a site's service worker: they belong to no WebView, so [MonoWebViewClient.shouldInterceptRequest] never
 * sees them and the blocker has to be asked here. There is one client per WebView profile.
 */
internal class ServiceWorkerBlocker(
    private val adBlocker: AdBlocker,
    /** Null for the private profile (nothing from it is persisted). */
    private val blockStats: BlockStats?,
    private val isPrivate: Boolean,
) : ServiceWorkerClient() {
    override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? {
        // Without a known site the user's per-site switch cannot be honoured: such a request goes through.
        val source = sourceOf(request.requestHeaders.orEmpty()) ?: return null
        if (!adBlocker.isActiveFor(source, isPrivate)) return null
        val type = ResourceTypes.guess(false, request.url.path, request.requestHeaders.orEmpty())
        val decision = adBlocker.decideActive(request.url.toString(), source, type)
        if (decision is BlockDecision.Allow) return null
        blockStats?.record(type)
        return if (decision is BlockDecision.Redirect) BlockResponses.redirect(decision) else BlockResponses.blocked()
    }

    companion object {
        /** The site a worker's request comes from: its referrer (the worker's script), else its origin. Pure. */
        fun sourceOf(headers: Map<String, String>): String? {
            fun header(name: String) = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.takeIf(UrlUtils::isHttpUrl)
            return header("Referer") ?: header("Origin")
        }

        /** Installs the blocker for a WebView profile (null = the default one); must run before its pages load. */
        fun install(profile: String?, adBlocker: AdBlocker, blockStats: BlockStats?, isPrivate: Boolean) {
            runCatching {
                val controller = if (profile == null) ServiceWorkerController.getInstance() else ProfileStore.getInstance().getProfile(profile)?.serviceWorkerController
                controller?.setServiceWorkerClient(ServiceWorkerBlocker(adBlocker, if (isPrivate) null else blockStats, isPrivate))
            }.onFailure { android.util.Log.w(BROWSER_LOG_TAG, "service workers of profile $profile are not filtered", it) }
        }
    }
}
