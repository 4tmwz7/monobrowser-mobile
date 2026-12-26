package com.voluene.monobrowser.browser

import android.graphics.Bitmap
import android.net.http.SslError
import android.os.SystemClock
import android.webkit.GeolocationPermissions
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.net.Uri
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.voluene.monobrowser.adblock.AdBlocker
import com.voluene.monobrowser.adblock.BlockDecision
import com.voluene.monobrowser.adblock.ResourceType
import com.voluene.monobrowser.util.Network
import com.voluene.monobrowser.adblock.CosmeticScript
import com.voluene.monobrowser.adblock.ResourceTypes

/** State callbacks from a tab's WebView; implemented by [TabManager]. */
interface TabEvents {
    /** A main-frame navigation to [url] is about to start (before it loads): the page theme of its site must already apply. */
    fun onNavigationRequest(tabId: Long, url: String)
    fun onPageStarted(tabId: Long, url: String)
    fun onPageFinished(tabId: Long, url: String)
    fun onNavState(tabId: Long, url: String?, canGoBack: Boolean, canGoForward: Boolean)
    fun onTitle(tabId: Long, title: String)
    fun onProgress(tabId: Long, progress: Int)
    fun onBlocked(tabId: Long)
    fun onScrolled(tabId: Long, dy: Int, scrollY: Int)
    fun onFindResult(tabId: Long, activeOrdinal: Int, matches: Int)
    /** The page's icon (favicon) arrived; [url] is the page that reported it. The bitmap belongs to the WebView: copy it. */
    fun onIcon(tabId: Long, url: String?, icon: Bitmap)
    /** The page's first content became visible (the WebView has something to show besides a blank view). */
    fun onPageCommitVisible(tabId: Long) {}
    /**
     * The page scale changed from [oldScale] to [scale] ([userZoom]: during or right after a pinch, else the page's own
     * layout / our zoom).
     */
    fun onScaleChanged(tabId: Long, oldScale: Float, scale: Float, userZoom: Boolean) {}
    /**
     * The main frame committed [url] into the history (every navigation, including back / forward from the back-forward
     * cache, which reports no page start): state that belonged to another page must go.
     */
    fun onHistoryUpdated(tabId: Long, url: String) {}
    /** [view]'s main frame shows [url] now (its page started, or its history entry was committed). */
    fun onPageCommitted(tabId: Long, view: WebView, url: String) {}
}

class MonoWebViewClient(
    private val tabId: Long,
    private val adBlocker: AdBlocker,
    private val events: TabEvents,
    private val ui: TabUi,
    /** Counts what the blocker stops; null for private tabs (nothing from them is persisted). */
    private val blockStats: com.voluene.monobrowser.adblock.BlockStats? = null,
    /** A private tab has its own in-memory per-site ad blocking switches. */
    private val isPrivate: Boolean = false,
) : WebViewClient() {
    /** shouldInterceptRequest runs off the main thread, where WebView.getUrl() must not be called. */
    @Volatile private var sourceUrl: String? = null

    /** The page being loaded, from its request until [onPageStarted] (which reaches the main thread later than the page's first requests). */
    @Volatile private var pendingPage: PendingPage? = null

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val url = request.url.toString()
        if (ErrorPageHtml.isAppLink(url)) {
            // The buttons of the app's own pages (error, certificate, HTTPS-Only); only a tap in the main frame counts.
            if (request.isForMainFrame) ui.onAppLink(tabId, url, request.hasGesture())
            return true
        }
        val action = ExternalLinks.classify(url)
        // Ctrl + left click on a link: a background tab (a script's redirect or a form post is not that click).
        if (request.isForMainFrame && action == LinkAction.Load && request.hasGesture() && !request.isRedirect &&
            request.method.equals("GET", true) && (view as? MonoWebView)?.consumeCtrlClick() == true &&
            ui.openLinkInBackground(tabId, url)
        ) return true
        // Separate identities: a page of another site is loaded by a WebView on that site's profile.
        if (request.isForMainFrame && action == LinkAction.Load && ui.interceptCrossSite(tabId, url, request.method, request.requestHeaders.orEmpty())) return true
        // HTTPS-Only: an http:// page (a link, a redirect) is loaded over https instead, or the warning page is shown.
        if (request.isForMainFrame && action == LinkAction.Load && ui.upgradeNavigation(tabId, url, request.isRedirect)) return true
        // Desktop site remembered per site: the user agent must change before the request goes out.
        if (request.isForMainFrame && action == LinkAction.Load && ui.switchSiteDesktop(tabId, url, request.method, request.requestHeaders.orEmpty())) return true
        if (request.isForMainFrame && action == LinkAction.Load) events.onNavigationRequest(tabId, url)
        if (action == LinkAction.Load) {
            // Only taps on links (not redirects, not form posts): drop click trackers from the address.
            return request.isForMainFrame && request.hasGesture() && !request.isRedirect && request.method.equals("GET", true) &&
                ui.cleanNavigation(tabId, url)
        }
        // Frames inside a page never get to start apps.
        if (!request.isForMainFrame) return true
        // A redirect is not a gesture by itself (a script could load an http URL that 302s to an app): redirects after a tap
        // are covered by the tab's user activation window instead.
        return ui.openExternalLink(tabId, action, request.hasGesture())
    }

    /**
     * The renderer died (out of memory on a small phone, or a crash). The default answer (false) makes the platform
     * kill the whole app, which looks exactly like a crash at launch; true = handled: the manager drops this WebView
     * and the tab offers a reload.
     */
    override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
        ui.onRendererGone(tabId, runCatching { detail.didCrash() }.getOrDefault(true))
        return true
    }

    /**
     * URLs blocked or redirected in the current page load (cleared when the next page starts, or when history reports
     * another site: back / forward from the cache starts no page): a repeat counts once and skips the engine.
     */
    private val blockedUrls = com.voluene.monobrowser.adblock.BlockedUrlSet()
    private var blockedHost: String? = null

    private fun clearBlocked() {
        blockedUrls.clear()
    }

    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        if (request.isForMainFrame) {
            pendingPage = PendingPage(request.url.toString(), SystemClock.elapsedRealtime())
            return null
        }
        val pageUrl = pendingPage?.sourceFor(request.requestHeaders.orEmpty(), SystemClock.elapsedRealtime()) ?: sourceUrl
        if (!adBlocker.isActiveFor(pageUrl, isPrivate)) return null
        val url = request.url.toString()
        val type = ResourceTypes.guess(false, request.url.path, request.requestHeaders.orEmpty())
        // Already blocked/redirected in this load (a script retrying in a loop): answered again without the JNI call
        // into the engine, and not counted again.
        blockedUrls.get(url, type)?.let { cached ->
            return if (cached is BlockDecision.Redirect) BlockResponses.redirect(cached) else BlockResponses.blocked()
        }
        val decision = adBlocker.decideActive(url, pageUrl, type)
        if (decision is BlockDecision.Allow) return null
        if (blockedUrls.record(url, type, decision)) {
            blockStats?.record(type)
            events.onBlocked(tabId)
        }
        return if (decision is BlockDecision.Redirect) BlockResponses.redirect(decision) else BlockResponses.blocked()
    }

    override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
        sourceUrl = url
        pendingPage = null
        clearBlocked()
        blockedHost = com.voluene.monobrowser.adblock.HostUtils.hostOfUrl(url)
        injectCosmetic(view, url, scriptlets = true) // adblock: cosmetic + scriptlets
        events.onPageCommitted(tabId, view, url)
        events.onPageStarted(tabId, url)
        events.onNavState(tabId, url, view.canGoBack(), view.canGoForward())
    }

    // adblock: cosmetic (fallback when the document-start script is unavailable; otherwise a no-op)
    override fun onPageCommitVisible(view: WebView, url: String) {
        injectCosmetic(view, url, scriptlets = false)
        events.onPageCommitVisible(tabId)
    }

    // adblock: cosmetic + scriptlets (scriptlets only once per page: at its start)
    private fun injectCosmetic(view: WebView, url: String, scriptlets: Boolean) {
        if (adBlocker.cosmeticAtDocumentStart) return
        if (scriptlets) adBlocker.injectedScript(url, isPrivate)?.let { view.evaluateJavascript(CosmeticScript.wrapScriptlets(it), null) }
        adBlocker.cosmeticCss(url, isPrivate)?.let { view.evaluateJavascript(CosmeticScript.inject(it), null) }
    }

    override fun onPageFinished(view: WebView, url: String) {
        events.onPageFinished(tabId, url)
        events.onNavState(tabId, url, view.canGoBack(), view.canGoForward())
    }

    override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
        sourceUrl = url
        // Another site (a cached page restored by back / forward reports no page start): its blocks start from zero.
        // The same site (a reload, an in-page route change) keeps the set.
        val host = com.voluene.monobrowser.adblock.HostUtils.hostOfUrl(url)
        if (host != blockedHost) {
            clearBlocked()
            blockedHost = host
        }
        events.onPageCommitted(tabId, view, url)
        events.onNavigationRequest(tabId, url) // history navigations (back/forward, bfcache) may not report a page start
        events.onHistoryUpdated(tabId, url)
        events.onNavState(tabId, url, view.canGoBack(), view.canGoForward())
    }

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
        if (!request.isForMainFrame) return
        // Navigations replaced by a download or an external app are reported as aborted; not an error.
        if (error.description?.contains("ERR_ABORTED") == true) return
        val kind = ErrorKind.fromWebViewCode(error.errorCode, Network.isOnline(view.context))
        ui.onLoadError(tabId, request.url.toString(), kind)
    }

    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
        if (request.isForMainFrame) ui.onHttpError(tabId)
    }

    /**
     * A certificate was rejected. Never proceeds by itself: only a host + certificate the user accepted on the warning
     * page in this session ([TabUi.onCertificateError] decides). Anything else is cancelled; for the page itself the
     * warning page is shown, a broken subresource just does not load.
     */
    override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
        val fingerprint = certificateFingerprint(error.certificate)
        val problem = CertProblem.refine(
            CertProblem.from(error.primaryError) { error.hasError(it) },
            runCatching { error.certificate?.validNotBeforeDate?.time }.getOrNull(),
            runCatching { error.certificate?.validNotAfterDate?.time }.getOrNull(),
            System.currentTimeMillis(),
        )
        val mainFrame = error.url == sourceUrl || error.url == view.url
        ui.onCertificateError(tabId, error.url, problem, fingerprint, mainFrame) { proceed ->
            if (proceed) handler.proceed() else handler.cancel()
        }
    }

    override fun onScaleChanged(view: WebView, oldScale: Float, newScale: Float) {
        events.onScaleChanged(tabId, oldScale, newScale, (view as? MonoWebView)?.isUserZooming() == true)
    }
}

/**
 * A main-frame request whose page has not started yet. The first scripts and images of the new page are asked for on an IO
 * thread before the main thread hears of the page; judged by the old page's address they got its per-site switch and the
 * wrong first / third party answer. Requests of the old page may still arrive too, so only a referrer on the new page's
 * host counts. A navigation that never becomes a page (a download, an aborted load) stops counting after [MAX_AGE_MS].
 */
internal class PendingPage(private val url: String, private val atMs: Long) {
    private val host = com.voluene.monobrowser.adblock.HostUtils.hostOfUrl(url)

    /** The new page's address when the request with [headers] belongs to it, else null. */
    fun sourceFor(headers: Map<String, String>, nowMs: Long): String? {
        if (host == null || nowMs - atMs > MAX_AGE_MS) return null
        val referer = headers.entries.firstOrNull { it.key.equals("Referer", ignoreCase = true) }?.value ?: return null
        return url.takeIf { com.voluene.monobrowser.adblock.HostUtils.hostOfUrl(referer) == host }
    }

    companion object {
        const val MAX_AGE_MS = 10_000L
    }
}

/** SHA-256 (hex) of a certificate's DER bytes; null when they are not available. */
fun certificateFingerprint(certificate: android.net.http.SslCertificate?): String? =
    runCatching { certificateDer(certificate)?.let(CertExceptions::fingerprint) }.getOrNull()

private fun certificateDer(certificate: android.net.http.SslCertificate?): ByteArray? {
    certificate ?: return null
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
        certificate.x509Certificate?.encoded?.let { return it }
    }
    // Older versions keep the DER bytes only in the saved state.
    return android.net.http.SslCertificate.saveState(certificate)?.getByteArray("x509-certificate")
}

class MonoWebChromeClient(
    private val tabId: Long,
    private val events: TabEvents,
    private val ui: TabUi,
) : WebChromeClient() {
    override fun onProgressChanged(view: WebView, newProgress: Int) = events.onProgress(tabId, newProgress)

    override fun onReceivedTitle(view: WebView, title: String?) = events.onTitle(tabId, title.orEmpty())

    override fun onReceivedIcon(view: WebView, icon: Bitmap?) {
        if (icon != null) events.onIcon(tabId, view.url, icon)
    }

    /** Camera/microphone are prompted per origin; every other resource (DRM, MIDI) stays denied. */
    override fun onPermissionRequest(request: PermissionRequest) {
        val origin = SitePermissionStore.originOf(request.origin.toString())
        val mapped = request.resources.mapNotNull {
            when (it) {
                PermissionRequest.RESOURCE_VIDEO_CAPTURE -> SitePermission.CAMERA to it
                PermissionRequest.RESOURCE_AUDIO_CAPTURE -> SitePermission.MICROPHONE to it
                else -> null
            }
        }
        if (origin == null || mapped.isEmpty()) {
            request.deny()
            return
        }
        ui.requestSitePermissions(tabId, origin, mapped.map { it.first }) { granted ->
            val resources = mapped.filter { it.first in granted }.map { it.second }
            if (resources.isEmpty()) request.deny() else request.grant(resources.toTypedArray())
        }
    }

    override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
        val site = SitePermissionStore.originOf(origin)
        if (site == null) {
            callback.invoke(origin, false, false)
            return
        }
        ui.requestSitePermissions(tabId, site, listOf(SitePermission.LOCATION)) { granted ->
            callback.invoke(origin, SitePermission.LOCATION in granted, false)
        }
    }

    override fun onJsAlert(view: WebView, url: String, message: String, result: JsResult): Boolean {
        ui.showAlert(tabId, originLabel(url), message) { result.confirm() }
        return true
    }

    override fun onJsConfirm(view: WebView, url: String, message: String, result: JsResult): Boolean {
        ui.showConfirm(tabId, originLabel(url), message) { if (it) result.confirm() else result.cancel() }
        return true
    }

    override fun onJsPrompt(view: WebView, url: String, message: String, defaultValue: String?, result: JsPromptResult): Boolean {
        ui.showPrompt(tabId, originLabel(url), message, defaultValue.orEmpty()) { if (it != null) result.confirm(it) else result.cancel() }
        return true
    }

    override fun onShowFileChooser(webView: WebView, filePathCallback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
        if (!ui.chooseFiles(filePathCallback, params)) filePathCallback.onReceiveValue(null)
        return true
    }

    override fun onShowCustomView(view: android.view.View, callback: CustomViewCallback) = ui.showCustomView(tabId, view, callback)

    override fun onHideCustomView() = ui.hideCustomView()

    override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message): Boolean =
        ui.createWindow(tabId, isUserGesture, resultMsg)

    override fun onCloseWindow(window: WebView) = ui.closeWindow(tabId)

    private fun originLabel(url: String): String =
        SitePermissionStore.originOf(url)?.let(SitePermissionStore::hostOf) ?: url
}
