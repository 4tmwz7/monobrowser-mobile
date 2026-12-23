package com.voluene.monobrowser.browser

import android.webkit.CookieManager
import android.webkit.WebView
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.voluene.monobrowser.adblock.PrivateSiteOverrides

/**
 * Global Privacy Control (https://globalprivacycontrol.org): tells sites not to sell or share the visitor's data.
 * Pages read `navigator.globalPrivacyControl`; servers get the `Sec-GPC: 1` header with the pages the app itself opens
 * (address bar, bookmarks, reload of an error page...). A WebView cannot add a header to the requests a page makes, or to
 * a tapped link, so there only the property speaks. Pure, unit-tested.
 */
object GlobalPrivacyControl {
    const val HEADER = "Sec-GPC"

    /** Document-start script: the property as the specification defines it (read-only, on `Navigator.prototype`). */
    const val SCRIPT = "(function(){try{Object.defineProperty(Navigator.prototype,'globalPrivacyControl'," +
        "{get:function(){return true;},configurable:true,enumerable:true});}catch(e){}})();"

    /** [headers] of a main-frame load of [url], with the signal when it is [enabled]. */
    fun headers(enabled: Boolean, url: String, headers: Map<String, String>): Map<String, String> =
        if (enabled && com.voluene.monobrowser.util.UrlUtils.isHttpUrl(url)) headers + (HEADER to "1") else headers
}

/** Registers [GlobalPrivacyControl.SCRIPT] on every WebView while the setting is on. Main thread only. */
internal class GpcController(private val core: TabCore) {
    private val registrations = java.util.IdentityHashMap<WebView, ScriptHandler>()

    fun sync(webView: WebView) {
        val on = core.settings.globalPrivacyControl && WebViewSupport.has(WebViewFeature.DOCUMENT_START_SCRIPT)
        if (on == (webView in registrations)) return
        if (!on) {
            registrations.remove(webView)?.let { runCatching { it.remove() } }
            return
        }
        runCatching { WebViewCompat.addDocumentStartJavaScript(webView, GlobalPrivacyControl.SCRIPT, setOf("*")) }.getOrNull()
            ?.let { registrations[webView] = it }
    }

    /** The setting changed; pages follow from their next load on. */
    fun reapplyAll() = core.webViews.values.toList().forEach(::sync)

    fun forgetWebView(webView: WebView) {
        registrations.remove(webView)
    }

    /** `WebView.loadUrl` with the header. */
    fun load(webView: WebView, url: String, headers: Map<String, String> = emptyMap()) {
        val all = GlobalPrivacyControl.headers(core.settings.globalPrivacyControl, url, headers)
        if (all.isEmpty()) webView.loadUrl(url) else webView.loadUrl(url, all)
    }
}

/**
 * Cookies of other sites embedded in a page (third-party cookies). A WebView refuses them; the user can allow them per
 * site ("This site"), for pages whose sign-in, chat or player needs them. The switch belongs to the WebView, so it is set
 * for the target's site before every main-frame load ([onNavigation]). A private tab's choice lives in memory only
 * ([PrivateSiteOverrides]) and wins over the saved list there. Main thread only.
 */
internal class ThirdPartyCookies(private val core: TabCore, private val privateOverrides: PrivateSiteOverrides) {
    fun allowedFor(url: String?, isPrivate: Boolean): Boolean {
        val site = SiteKey.ofUrl(url) ?: return false
        if (isPrivate) privateOverrides.cookiesFor(site)?.let { return it }
        return site in core.settings.thirdPartyCookieSites
    }

    fun sync(webView: WebView, isPrivate: Boolean, url: String?) {
        val allowed = allowedFor(url, isPrivate)
        runCatching {
            val cookies = if (WebViewSupport.has(WebViewFeature.MULTI_PROFILE)) WebViewCompat.getProfile(webView).cookieManager
            else CookieManager.getInstance()
            if (cookies.acceptThirdPartyCookies(webView) != allowed) cookies.setAcceptThirdPartyCookies(webView, allowed)
        }
    }

    fun onNavigation(tabId: Long, url: String) {
        sync(core.webViews[tabId] ?: return, core.isPrivate(tabId), url)
    }

    fun reapplyAll() {
        for ((id, webView) in core.webViews.entries.toList()) sync(webView, core.isPrivate(id), webView.url)
    }
}
