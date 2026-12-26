package com.voluene.monobrowser.browser

import android.webkit.CookieManager
import android.webkit.WebView
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.voluene.monobrowser.adblock.PrivateSiteOverrides
import com.voluene.monobrowser.util.UrlUtils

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
        if (enabled && UrlUtils.isHttpUrl(url)) headers + (HEADER to "1") else headers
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
 * The switch of each view [V] over its navigations. WebView reads it when a request is made, and the first ones of a new
 * page are made before its commit is reported, so it is set for the target when the navigation starts. One that never
 * becomes a page (204, stopped, a download) must not leave the page that stays with the target's consent: the switch
 * goes back when that navigation ends ([ended], [reset]) or takes too long ([expired]). Main thread only. Pure.
 */
internal class CookieGate<V : Any>(private val set: (V, Boolean) -> Unit) {
    /** A navigation that changed the switch and is not committed yet. */
    class Pending(val url: String)

    private val committed = HashMap<V, String>()
    private val pending = HashMap<V, Pending>()

    /** The page on screen; [shown] is the view's own address while none was reported. */
    fun current(view: V, shown: String?): String? = committed[view] ?: shown

    /** Not null when the switch now differs from what the page on screen may have. */
    fun navigate(view: V, url: String, shown: String?, allowed: (String?) -> Boolean): Pending? {
        val current = current(view, shown)
        val target = allowed(url)
        set(view, target)
        val changed = !current.isNullOrEmpty() && !UrlUtils.isAboutBlankUrl(current) && allowed(current) != target
        val next = if (changed) Pending(url) else null
        if (next != null) pending[view] = next else pending.remove(view)
        return next
    }

    /** [url] is the page of the view now. */
    fun commit(view: V, url: String, allowed: Boolean) {
        committed[view] = url
        reset(view, allowed)
    }

    /** Back to what the page on screen allows: a new view, a changed setting, a navigation that ended in a download. */
    fun reset(view: V, allowed: Boolean) {
        pending.remove(view)
        set(view, allowed)
    }

    /** The load of [url] ended: true when it is the awaited one, which was then never committed. */
    fun ended(view: V, url: String): Boolean = pending[view]?.url == url

    /** [navigation] has still not become a page. */
    fun expired(view: V, navigation: Pending): Boolean = pending[view] === navigation

    fun forget(view: V) {
        committed.remove(view)
        pending.remove(view)
    }
}

/**
 * Cookies of other sites embedded in a page (third-party cookies). A WebView refuses them; the user can allow them per
 * site ("This site"), for pages whose sign-in, chat or player needs them. The switch belongs to the WebView and follows
 * the page it shows ([CookieGate]). A private tab's choice lives in memory only ([PrivateSiteOverrides]) and wins over
 * the saved list there. Main thread only.
 */
internal class ThirdPartyCookies(private val core: TabCore, private val privateOverrides: PrivateSiteOverrides) {
    private val gate = CookieGate<WebView>(::set)

    fun allowedFor(url: String?, isPrivate: Boolean): Boolean {
        val site = SiteKey.ofUrl(url) ?: return false
        if (isPrivate) privateOverrides.cookiesFor(site)?.let { return it }
        return site in core.settings.thirdPartyCookieSites
    }

    private fun set(webView: WebView, allowed: Boolean) {
        runCatching {
            val cookies = if (WebViewSupport.has(WebViewFeature.MULTI_PROFILE)) WebViewCompat.getProfile(webView).cookieManager
            else CookieManager.getInstance()
            if (cookies.acceptThirdPartyCookies(webView) != allowed) cookies.setAcceptThirdPartyCookies(webView, allowed)
        }
    }

    /** A new WebView, about to load [url]. */
    fun sync(webView: WebView, isPrivate: Boolean, url: String?) = gate.reset(webView, allowedFor(url, isPrivate))

    fun onNavigation(tabId: Long, url: String) {
        val webView = core.webViews[tabId] ?: return
        val isPrivate = core.isPrivate(tabId)
        val pending = gate.navigate(webView, url, webView.url) { allowedFor(it, isPrivate) } ?: return
        core.mainHandler.postDelayed({ if (gate.expired(webView, pending)) back(tabId, webView) }, PENDING_MS)
    }

    fun onCommit(tabId: Long, webView: WebView, url: String) = gate.commit(webView, url, allowedFor(url, core.isPrivate(tabId)))

    /** The load of [url] is over; a stopped one (204, a click elsewhere, Stop) is reported here too. */
    fun onLoadEnded(tabId: Long, url: String) {
        val webView = core.webViews[tabId] ?: return
        if (gate.ended(webView, url)) back(tabId, webView)
    }

    /** The navigation became a download. */
    fun onDownload(tabId: Long, webView: WebView) = back(tabId, webView)

    /** The page on screen stays. */
    private fun back(tabId: Long, webView: WebView) =
        gate.reset(webView, allowedFor(gate.current(webView, webView.url), core.isPrivate(tabId)))

    fun reapplyAll() {
        for ((id, webView) in core.webViews.entries.toList()) back(id, webView)
    }

    fun forgetWebView(webView: WebView) = gate.forget(webView)

    private companion object {
        /** A page that takes longer gets the switch with its commit. */
        const val PENDING_MS = 10_000L
    }
}
