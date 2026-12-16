package com.voluene.monobrowser.browser

import android.net.Uri
import android.webkit.ValueCallback
import android.webkit.WebChromeClient

/** UI-level requests from a tab's WebView clients; implemented by [TabManager]. */
interface TabUi {
    /** Camera/microphone/location. [onResult] receives the permissions that ended up granted. */
    fun requestSitePermissions(tabId: Long, origin: String, wanted: List<SitePermission>, onResult: (Set<SitePermission>) -> Unit)

    fun showAlert(tabId: Long, origin: String, message: String, onClose: () -> Unit)
    fun showConfirm(tabId: Long, origin: String, message: String, onResult: (Boolean) -> Unit)
    fun showPrompt(tabId: Long, origin: String, message: String, default: String, onResult: (String?) -> Unit)

    /** `<input type=file>`; returns false when no Activity is available. */
    fun chooseFiles(callback: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean

    /** Non-web link (mailto:, intent: ...). Returns true when handled (the WebView must not load it). */
    fun openExternalLink(tabId: Long, action: LinkAction, hasGesture: Boolean): Boolean

    fun startDownload(tabId: Long, url: String, userAgent: String?, contentDisposition: String?, mimeType: String?)

    /** Main-frame load failure: the manager replaces the page with an error page. */
    fun onLoadError(tabId: Long, failedUrl: String, kind: ErrorKind)

    /** The server answered the tab's main frame with an HTTP error status (the page it sent is shown). */
    fun onHttpError(tabId: Long)

    /** The error page's retry button. */
    fun retryFailedLoad(tabId: Long)

    /** A button of the app's own pages ([ErrorPageHtml.isAppLink]) was tapped (or a page tried to open one). */
    fun onAppLink(tabId: Long, url: String, hasGesture: Boolean)

    /**
     * HTTPS-Only: a main-frame http:// navigation (a link or a redirect). True when it was replaced (by its https://
     * version, or by the warning page); false = load it as it is.
     */
    fun upgradeNavigation(tabId: Long, url: String, isRedirect: Boolean): Boolean

    /**
     * A rejected certificate for [url] ([mainFrame]: the page itself, as far as the client can tell). [decide] must be
     * called once: true = proceed (only for a host + certificate the user accepted in this session).
     */
    fun onCertificateError(tabId: Long, url: String, problem: CertProblem, fingerprint: String?, mainFrame: Boolean, decide: (Boolean) -> Unit)

    /** HTML5 full screen (videos): show [view] over everything until [hideCustomView] or the user leaves it. */
    fun showCustomView(tabId: Long, view: android.view.View, callback: WebChromeClient.CustomViewCallback)
    fun hideCustomView()

    /**
     * `target=_blank` / `window.open`: a new tab whose WebView is handed back through [resultMsg].
     * Returns false (blocked) for windows a script opens without a tap.
     */
    fun createWindow(tabId: Long, isUserGesture: Boolean, resultMsg: android.os.Message): Boolean

    /** A link that was Ctrl+clicked: opens it in a background tab; false = not handled (load it normally). */
    fun openLinkInBackground(tabId: Long, url: String): Boolean = false

    /**
     * Separate identities: a main-frame navigation (a link, a redirect, a script) to [url]. True when it belongs to
     * another identity and the tab's WebView is being replaced by one on that profile (this WebView must not load it).
     */
    fun interceptCrossSite(tabId: Long, url: String, method: String, headers: Map<String, String>): Boolean = false

    /**
     * Desktop site per site: a main-frame navigation to a site whose mode differs from the tab's. True when the user
     * agent was switched and the page is loaded again with it (this navigation must not go on).
     */
    fun switchSiteDesktop(tabId: Long, url: String, method: String, headers: Map<String, String>): Boolean = false

    /** A tapped main-frame link: true when it was replaced by a cleaned URL (tracking parameters removed). */
    fun cleanNavigation(tabId: Long, url: String): Boolean

    /** `window.close()` from a page. */
    fun closeWindow(tabId: Long)

    /**
     * The tab's renderer process is gone ([didCrash] false = killed by the system for memory). The WebView is
     * unusable from now on and must be dropped; the app itself must survive (see MonoWebViewClient).
     */
    fun onRendererGone(tabId: Long, didCrash: Boolean)
}
