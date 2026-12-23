package com.voluene.monobrowser.browser

import android.webkit.WebView
import com.voluene.monobrowser.R
import com.voluene.monobrowser.adblock.HostUtils
import com.voluene.monobrowser.util.LocaleHelper
import com.voluene.monobrowser.util.UrlUtils
import kotlinx.coroutines.flow.update

/**
 * Warnings and failures of a main-frame load: the error page, HTTPS-Only (an http address is loaded over https, a failed
 * upgrade asks the user), certificate errors (a warning page; "Proceed anyway" is remembered for this run only, per host
 * and certificate) and the buttons of those pages. It remembers which tabs show such a page ([interstitials]) so a page
 * cannot press the buttons for the user. Normal and private tabs keep their exceptions apart; nothing here is stored.
 */
internal class LoadGuard(
    private val core: TabCore,
    private val commands: TabCommands,
    private val appearance: PageAppearance,
) {
    /** HTTPS-Only "Continue on HTTP" hosts of this run (normal and private tabs apart); never on disk. */
    private val httpsExceptions = HashSet<String>()
    private val privateHttpsExceptions = HashSet<String>()
    /** Tabs whose current load was upgraded to https: the http address it replaced. */
    private val upgradedLoads = HashMap<Long, String>()
    /** Certificates the user accepted ("Proceed anyway") in this run; never on disk. */
    private val certExceptions = CertExceptions()
    private val privateCertExceptions = CertExceptions()
    /** The warning page a tab shows (certificate, HTTPS-Only): what its buttons act on. */
    private sealed interface Interstitial {
        val url: String
        data class Cert(override val url: String, val host: String, val fingerprint: String?) : Interstitial
        data class HttpsOnly(override val url: String, val httpUrl: String) : Interstitial
    }
    private val interstitials = HashMap<Long, Interstitial>()
    /** The main-frame address each tab was last asked to load (tells a page's certificate error from a subresource's). */
    private val lastMainRequest = HashMap<Long, String>()

    fun onLoadError(tabId: Long, failedUrl: String, kind: ErrorKind) {
        val webView = core.webViews[tabId] ?: return
        // From now on this page is an error page: Chromium's own error document (its title, its page-finished) that is
        // still about to be reported must not reach history or the tab title before our page replaces it.
        core.errorUrls[tabId] = failedUrl
        // An upgraded load that failed (no TLS on the site, refused, timed out): HTTPS-Only asks instead. A name that
        // does not resolve fails on http as well: that is the normal error page.
        val http = upgradedLoads[tabId]
        if (http != null && kind != ErrorKind.DNS && kind != ErrorKind.OFFLINE && HttpsOnly.exceptionKey(http) == HttpsOnly.exceptionKey(failedUrl)) {
            upgradedLoads.remove(tabId)
            // Posted: replacing the page from inside the error callback is not reliable.
            webView.post { if (core.webViews[tabId] === webView) showHttpsOnlyWarning(tabId, failedUrl, http) }
            return
        }
        val context = core.localizedContext
        val host = UrlUtils.shortUrlLabel(failedUrl).substringBefore('/')
        val title = context.getString(kind.title)
        val html = ErrorPageHtml.render(
            title = title,
            hint = context.getString(kind.hint, host),
            retryLabel = context.getString(R.string.error_retry),
            failedUrl = failedUrl,
            language = LocaleHelper.languageOf(context),
        )
        core.errorUrls[tabId] = failedUrl
        core.update(tabId) { it.copy(url = failedUrl, title = title, progress = 100) }
        // Posted: replacing the page from inside the error callback is not reliable.
        webView.post { core.webViews[tabId]?.loadDataWithBaseURL(failedUrl, html, "text/html", "utf-8", failedUrl) }
    }

    private fun httpsExceptionsFor(tabId: Long) = if (core.tab(tabId)?.isPrivate == true) privateHttpsExceptions else httpsExceptions

    private fun certStoreFor(tabId: Long) = if (core.tab(tabId)?.isPrivate == true) privateCertExceptions else certExceptions

    /** The https address to load instead of [url] for [tabId] (HTTPS-Only on, an http page, no session exception). */
    fun httpsUpgrade(tabId: Long, url: String): String? =
        if (core.settings.httpsOnly) HttpsOnly.upgrade(url, httpsExceptionsFor(tabId)) else null

    fun upgradeNavigation(tabId: Long, url: String, isRedirect: Boolean): Boolean {
        if (!core.settings.httpsOnly || !url.startsWith("http://", ignoreCase = true)) return false
        val webView = core.webViews[tabId] ?: return false
        val pending = upgradedLoads[tabId]
        // The https version sent us back to http (a site without https that redirects): no loop, ask the user.
        if (isRedirect && pending != null && HttpsOnly.isDowngradeOf(url, "https://" + pending.substringAfter("://"))) {
            upgradedLoads.remove(tabId)
            webView.post { if (core.webViews[tabId] === webView) showHttpsOnlyWarning(tabId, url, url) }
            return true
        }
        val upgraded = httpsUpgrade(tabId, url) ?: return false
        upgradedLoads[tabId] = url
        lastMainRequest[tabId] = upgraded
        appearance.applyPageTheme(tabId, upgraded)
        webView.loadUrl(upgraded, GlobalPrivacyControl.headers(core.settings.globalPrivacyControl, upgraded, emptyMap()))
        return true
    }

    private fun showHttpsOnlyWarning(tabId: Long, shownUrl: String, httpUrl: String) {
        val context = core.localizedContext
        val host = HostUtils.hostOfUrl(httpUrl).orEmpty()
        upgradedLoads.remove(tabId)
        val html = ErrorPageHtml.interstitial(
            title = context.getString(R.string.https_only_title),
            paragraphs = listOf(context.getString(R.string.https_only_text, host), context.getString(R.string.https_only_risk)),
            failedUrl = httpUrl,
            primaryLabel = context.getString(R.string.interstitial_back),
            primaryUrl = ErrorPageHtml.BACK_URL,
            advancedLabel = null, advancedText = emptyList(),
            secondaryLabel = context.getString(R.string.https_only_continue),
            secondaryUrl = ErrorPageHtml.HTTP_CONTINUE_URL,
            language = LocaleHelper.languageOf(context),
        )
        showWarningPage(tabId, httpUrl, context.getString(R.string.https_only_title), html, Interstitial.HttpsOnly(httpUrl, httpUrl))
    }

    fun onCertificateError(tabId: Long, url: String, problem: CertProblem, fingerprint: String?, mainFrame: Boolean, decide: (Boolean) -> Unit) {
        val host = HostUtils.hostOfUrl(url)
        val webView = core.webViews[tabId]
        val isMain = mainFrame || url == lastMainRequest[tabId] || (webView != null && url == webView.url)
        if (certStoreFor(tabId).isAllowed(host, fingerprint)) {
            decide(true)
            if (isMain && core.tab(tabId)?.certBypassed == false) core.update(tabId) { it.copy(certBypassed = true) }
            return
        }
        decide(false)
        if (!isMain || webView == null || host == null) return
        // Also for a page HTTPS-Only upgraded: the site does speak TLS, its certificate is what failed. Offering http
        // here would be the downgrade an attacker wants; the certificate warning is the only door (host + certificate).
        upgradedLoads.remove(tabId)
        core.errorUrls[tabId] = url // as in onLoadError: Chromium's page for the failed load stays out of history until the warning is up
        val context = core.localizedContext
        val shownHost = host.removePrefix("www.")
        val html = ErrorPageHtml.interstitial(
            title = context.getString(R.string.cert_title),
            paragraphs = listOf(context.getString(R.string.cert_text, shownHost), context.getString(problem.hint, shownHost)),
            failedUrl = url,
            primaryLabel = context.getString(R.string.interstitial_back),
            primaryUrl = ErrorPageHtml.BACK_URL,
            advancedLabel = context.getString(R.string.cert_advanced),
            advancedText = listOf(context.getString(R.string.cert_advanced_text)),
            secondaryLabel = if (fingerprint != null) context.getString(R.string.cert_proceed, shownHost) else null,
            secondaryUrl = ErrorPageHtml.CERT_PROCEED_URL.takeIf { fingerprint != null },
            language = LocaleHelper.languageOf(context),
        )
        // Posted: replacing the page from inside the error callback is not reliable.
        webView.post {
            if (core.webViews[tabId] === webView) showWarningPage(tabId, url, context.getString(R.string.cert_title), html, Interstitial.Cert(url, host, fingerprint))
        }
    }

    private fun showWarningPage(tabId: Long, url: String, title: String, html: String, interstitial: Interstitial) {
        val webView = core.webViews[tabId] ?: return
        core.errorUrls[tabId] = url
        interstitials[tabId] = interstitial
        core.update(tabId) { it.copy(url = url, title = title, progress = 100, certBypassed = interstitial is Interstitial.Cert) }
        webView.loadDataWithBaseURL(url, html, "text/html", "utf-8", url)
    }

    fun onAppLink(tabId: Long, url: String, hasGesture: Boolean) {
        if (url == ErrorPageHtml.RETRY_URL) return commands.reload(tabId)
        // Only a tap on the warning page the tab shows right now (a page cannot press these buttons for the user).
        val shown = interstitials[tabId] ?: return
        if (!hasGesture || core.errorUrls[tabId] != shown.url) return
        // And the WebView really shows that page (not one reached by back / forward since).
        val current = core.webViews[tabId]?.url
        if (current != null && current != shown.url && !current.startsWith("data:", ignoreCase = true)) return
        when (url) {
            ErrorPageHtml.BACK_URL -> commands.leaveWarningPage(tabId)
            ErrorPageHtml.CERT_PROCEED_URL -> if (shown is Interstitial.Cert && shown.fingerprint != null) {
                certStoreFor(tabId).allow(shown.host, shown.fingerprint)
                interstitials.remove(tabId)
                core.errorUrls.remove(tabId)
                commands.loadMain(tabId, shown.url)
            }
            ErrorPageHtml.HTTP_CONTINUE_URL -> if (shown is Interstitial.HttpsOnly) {
                HttpsOnly.exceptionKey(shown.httpUrl)?.let { httpsExceptionsFor(tabId).add(it) }
                interstitials.remove(tabId)
                core.errorUrls.remove(tabId)
                upgradedLoads.remove(tabId)
                commands.loadMain(tabId, shown.httpUrl)
            }
        }
    }

    /**
     * Back / forward from the back-forward cache reports no page start: a warning or error page that is no longer shown
     * loses its state here (its buttons must not work from another page), and "not secure" follows the page now shown.
     */
    fun onHistoryUpdated(tabId: Long, url: String) {
        if (url.startsWith("data:", ignoreCase = true)) return
        if (core.errorUrls[tabId].let { it != null && it != url }) core.errorUrls.remove(tabId)
        interstitials[tabId]?.let { if (it.url != url) interstitials.remove(tabId) }
        refreshCertBypassed(tabId, url)
    }

    /**
     * Not secure: the page is served with a certificate the user accepted on the warning page (a host that later shows
     * a valid certificate is secure again), or it is the certificate warning page itself.
     */
    private fun certBypassedFor(tabId: Long, url: String): Boolean {
        if (!url.startsWith("https://", ignoreCase = true)) return false
        if ((interstitials[tabId] as? Interstitial.Cert)?.url == url) return true
        val host = HostUtils.hostOfUrl(url)
        val store = certStoreFor(tabId)
        if (!store.hasHost(host)) return false
        return store.isBypassed(host, certificateFingerprint(core.webViews[tabId]?.certificate))
    }

    private fun refreshCertBypassed(tabId: Long, url: String) {
        val bypassed = certBypassedFor(tabId, url)
        if (core.tab(tabId)?.let { it.certBypassed != bypassed } == true) core.update(tabId) { it.copy(certBypassed = bypassed) }
    }

    // --- What the facade's navigation notes here ---

    /** A navigation the address bar (or a bookmark, ...) starts: returns the address to load (HTTPS-Only may have upgraded it). */
    fun beginNavigation(id: Long, resolved: String): String {
        val upgraded = httpsUpgrade(id, resolved)
        val url = upgraded ?: resolved
        if (upgraded != null) upgradedLoads[id] = resolved else upgradedLoads.remove(id)
        interstitials.remove(id)
        lastMainRequest[id] = url
        return url
    }

    /** A main-frame load the app starts (see TabManager.loadMain): returns the address to load. */
    fun beginMainLoad(id: Long, url: String): String {
        val upgraded = httpsUpgrade(id, url)
        if (upgraded != null) upgradedLoads[id] = url
        val target = upgraded ?: url
        lastMainRequest[id] = target
        return target
    }

    /** The warning page of [id] is left or reloaded: its buttons stop working. */
    fun dropInterstitial(id: Long) {
        interstitials.remove(id)
    }

    /** A tab's page state goes (tab closed, WebView replaced). */
    fun forgetTab(id: Long) {
        interstitials.remove(id)
        upgradedLoads.remove(id)
        lastMainRequest.remove(id)
    }

    /** The private session ended: its session exceptions go. */
    fun clearPrivate() {
        privateHttpsExceptions.clear()
        privateCertExceptions.clear()
    }

    /** WebView asked to navigate [tabId] to [url] (before the load starts). */
    fun onNavigationRequest(tabId: Long, url: String) {
        lastMainRequest[tabId] = url
    }

    /** A page starts loading; returns whether it is shown past a certificate warning ("Not secure"). */
    fun onPageStarted(tabId: Long, url: String): Boolean {
        interstitials[tabId]?.let { if (it.url != url) interstitials.remove(tabId) }
        // Left the upgraded site (or loaded something else): HTTPS-Only no longer watches this load.
        upgradedLoads[tabId]?.let { http -> if (HttpsOnly.exceptionKey(http) != HttpsOnly.exceptionKey(url)) upgradedLoads.remove(tabId) }
        return certBypassedFor(tabId, url)
    }

    /** A page finished loading. */
    fun onPageFinished(tabId: Long, url: String) {
        // The upgraded page loaded over https: done.
        if (tabId !in core.errorUrls && url.startsWith("https://", true)) upgradedLoads[tabId]?.let { if (HttpsOnly.exceptionKey(it) == HttpsOnly.exceptionKey(url)) upgradedLoads.remove(tabId) }
        refreshCertBypassed(tabId, url)
    }
}
