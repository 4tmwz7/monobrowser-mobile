package com.voluene.monobrowser.browser

import android.webkit.WebView
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

/**
 * Fingerprint randomization: registers the [FingerprintScript] on every WebView as a document-start script whose seed is
 * that of the page's site ([FingerprintSeed]). A WebView that moves between sites (no separate identities, or sites of
 * one identity) gets its script replaced before each navigation commits: [onNavigation] is called with the target URL
 * from every place a main-frame load starts, so the document-start script a new document runs is the one for its site.
 * Pages of a user-listed exception, and anything that is not http(s), get no script at all. Main thread only.
 */
internal class FingerprintController(
    private val core: TabCore,
    private val secretFile: File,
    private val identity: () -> IdentityResolver,
    /** The per-site switches of private tabs (in memory only); they win over the saved exceptions there. */
    private val privateOverrides: com.voluene.monobrowser.adblock.PrivateSiteOverrides,
) {
    private class Registration(val key: String, val handler: ScriptHandler)

    private val registrations = java.util.IdentityHashMap<WebView, Registration>()
    @Volatile private var loadedSecret: ByteArray? = null
    private val secret: ByteArray
        get() = loadedSecret ?: FingerprintSecret.load(secretFile).also { loadedSecret = it }

    init {
        core.scope.launch(Dispatchers.IO) {
            if (loadedSecret == null) loadedSecret = FingerprintSecret.load(secretFile)
        }
    }

    /** The WebView can run the script before the page's own (without this the feature is unavailable). */
    val supported: Boolean get() = WebViewSupport.has(WebViewFeature.DOCUMENT_START_SCRIPT)

    /** The setting, as it applies: an unset choice follows site isolation. */
    val enabled: Boolean
        get() {
            val s = core.settings
            return (s.fingerprintRandomization ?: s.siteIsolation) && supported
        }

    /** The page [url] gets noise: the feature is on, it is a web page and its site is not an exception. */
    fun appliesTo(url: String?, isPrivate: Boolean = false): Boolean {
        if (!enabled) return false
        val site = SiteKey.ofUrl(url) ?: return false
        if (isPrivate) privateOverrides.fingerprintFor(site)?.let { return it }
        return site !in core.settings.fingerprintExceptions
    }

    /** The key the seed of [url] is derived from: the site's identity (sites that share a login share their noise too). */
    private fun seedSite(url: String): String? {
        val site = SiteKey.ofUrl(url) ?: return null
        return if (core.settings.siteIsolation) identity().identityOf(site) else site
    }

    /** Brings [webView]'s script in line with the page it is about to load (or shows). */
    fun sync(webView: WebView, isPrivate: Boolean, url: String?) {
        val want = if (appliesTo(url, isPrivate)) seedSite(url.orEmpty())?.let { (if (isPrivate) "p|" else "n|") + it } else null
        val current = registrations[webView]
        if (current?.key == want) return
        current?.let { runCatching { it.handler.remove() } }
        registrations.remove(webView)
        if (want == null) return
        val site = want.substring(2)
        val script = FingerprintScript.generate(FingerprintSeed.derive(secret, site, FingerprintSecret.session, isPrivate))
        runCatching { WebViewCompat.addDocumentStartJavaScript(webView, script, setOf("*")) }.getOrNull()
            ?.let { registrations[webView] = Registration(want, it) }
    }

    /** A main-frame load of [url] is about to start in tab [tabId]. */
    fun onNavigation(tabId: Long, url: String) {
        val webView = core.webViews[tabId] ?: return
        sync(webView, core.isPrivate(tabId), url)
    }

    /** The setting, the exceptions or the identity groups changed: every live WebView is brought in line with its page. */
    fun reapplyAll() {
        for ((id, webView) in core.webViews.entries.toList()) sync(webView, core.isPrivate(id), webView.url)
    }

    fun forgetWebView(webView: WebView) {
        registrations.remove(webView)
    }

    /** Whether the page [url] currently has the noise on (for the site information sheet). */
    fun isActiveFor(url: String?, isPrivate: Boolean = false): Boolean = appliesTo(url, isPrivate)
}
