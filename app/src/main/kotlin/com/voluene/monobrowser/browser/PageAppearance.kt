package com.voluene.monobrowser.browser

import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import com.voluene.monobrowser.adblock.HostUtils
import com.voluene.monobrowser.settings.PageThemes
import com.voluene.monobrowser.settings.SiteTheme
import com.voluene.monobrowser.settings.SiteThemes

/**
 * How pages look and identify themselves, independent of the browser UI: the page colour scheme (every WebView is made on
 * a [PageThemeContext] whose theme decides `prefers-color-scheme`; the global mode, the "darken pages" switch and the
 * per-site themes decide it), and the desktop-site mode (user agent, Client Hints, viewport).
 */
internal class PageAppearance(private val core: TabCore, private val siteThemes: SiteThemes) {
    /** The themed context each live WebView was created with (see [PageThemeContext]); removed on destroy. */
    private val pageContexts = HashMap<WebView, PageThemeContext>()
    @Volatile private var systemDark: Boolean = core.app.resources.configuration.uiMode and
        android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES

    fun register(webView: WebView, context: PageThemeContext) {
        pageContexts[webView] = context
    }

    fun forgetWebView(webView: WebView) {
        pageContexts.remove(webView)
    }

    fun forgetAll() = pageContexts.clear()

    /** System night mode changed (pushed by the UI): restyle pages that follow the system. */
    fun setSystemDark(dark: Boolean) {
        if (systemDark == dark) return
        systemDark = dark
        reapplyAll()
    }

    fun isPageDark(isPrivate: Boolean, url: String?): Boolean {
        val override = siteThemes.lookup(HostUtils.hostOfUrl(url), forPrivate = isPrivate)
        return PageThemes.isDark(core.settings.pageThemeMode, systemDark, override)
    }

    /** Applies [dark] to one WebView: theme of its context, colour shown before the first paint, algorithmic darkening. */
    fun applyPageTheme(webView: WebView, context: PageThemeContext, dark: Boolean, force: Boolean = false) {
        val changed = context.dark != dark
        context.dark = dark
        webView.setBackgroundColor(if (dark) PAGE_BACKGROUND_DARK else PAGE_BACKGROUND_LIGHT)
        // The darkening flag can change without [dark] changing (the "darken pages" setting), so keep it in sync always.
        if (WebViewSupport.has(WebViewFeature.ALGORITHMIC_DARKENING)) {
            val darken = dark && core.settings.darkenPages
            // Guarded: some WebView versions report the feature but throw UnsupportedOperationException.
            runCatching {
                if (WebSettingsCompat.isAlgorithmicDarkeningAllowed(webView.settings) != darken) {
                    WebSettingsCompat.setAlgorithmicDarkeningAllowed(webView.settings, darken)
                }
            }
        }
        if (!changed && !force) return
        // Changing a setting makes WebView recompute its preferences, which re-reads the theme of [context]. The
        // darkening flag alone does not always change, so flip a harmless one back and forth as well.
        webView.settings.apply {
            mediaPlaybackRequiresUserGesture = !mediaPlaybackRequiresUserGesture
            mediaPlaybackRequiresUserGesture = !mediaPlaybackRequiresUserGesture
        }
    }

    /**
     * The look of the page at [url] for a WebView that belongs to no tab (the saved-copy viewer): the same colour scheme,
     * background and darkening as the live page of a normal tab. Call again when settings or the system theme change.
     */
    fun applyStandaloneTheme(webView: WebView, context: PageThemeContext, url: String) {
        applyPageTheme(webView, context, isPageDark(isPrivate = false, url = url))
    }

    /** Re-evaluates the page theme of one tab for the page it shows (or is about to show, [url]). */
    fun applyPageTheme(tabId: Long, url: String? = null) {
        val webView = core.webViews[tabId] ?: return
        val context = pageContexts[webView] ?: return
        val tab = core.tab(tabId) ?: return
        applyPageTheme(webView, context, isPageDark(tab.isPrivate, url ?: core.errorUrls[tabId] ?: tab.url))
    }

    fun reapplyAll() {
        core.webViews.keys.toList().forEach { applyPageTheme(it) }
    }

    /** Menu / palette: sets (or with null clears) the page theme of the tab's site; private tabs only change memory. */
    fun setSiteTheme(tabId: Long, theme: SiteTheme?) {
        val tab = core.tab(tabId) ?: return
        val host = HostUtils.hostOfUrl(core.errorUrls[tabId] ?: tab.url) ?: return
        siteThemes.set(host, theme, forPrivate = tab.isPrivate)
    }

    /** The WebView's own (mobile) user agent; never read from a WebView that may already be in desktop mode. */
    private val mobileUserAgent: String by lazy { WebSettings.getDefaultUserAgent(core.app) }

    /** Client Hints (Sec-CH-UA-Mobile/Platform, navigator.userAgentData) of a WebView that is not in desktop mode. */
    private var defaultUaMetadata: androidx.webkit.UserAgentMetadata? = null

    private fun applyUserAgentMetadata(webView: WebView, desktop: Boolean) {
        if (!WebViewSupport.has(WebViewFeature.USER_AGENT_METADATA)) return
        runCatching {
            val settings = webView.settings
            val base = defaultUaMetadata ?: WebSettingsCompat.getUserAgentMetadata(settings).also {
                // The first call is always on a WebView that is not yet in desktop mode (fresh, or toggled on).
                defaultUaMetadata = it
            }
            if (desktop) {
                WebSettingsCompat.setUserAgentMetadata(
                    settings,
                    androidx.webkit.UserAgentMetadata.Builder(base)
                        .setMobile(false)
                        .setPlatform("Linux")
                        .setPlatformVersion("6.5.0")
                        .setArchitecture("x86")
                        .setBitness(64)
                        .setModel("")
                        .setWow64(false)
                        .build(),
                )
            } else {
                WebSettingsCompat.setUserAgentMetadata(settings, base)
            }
        }
    }

    fun applyDesktopMode(webView: WebView, desktop: Boolean) {
        val settings = webView.settings
        val mobile = mobileUserAgent
        settings.userAgentString = if (desktop) DesktopMode.userAgent(mobile) else null // null = WebView default
        applyUserAgentMetadata(webView, desktop)
        // Desktop pages are laid out at their full width and zoomed out to fit, like a desktop browser.
        settings.useWideViewPort = desktop
        settings.loadWithOverviewMode = desktop
    }

    companion object {
        const val PAGE_BACKGROUND_LIGHT = 0xFFFFFFFF.toInt()
        const val PAGE_BACKGROUND_DARK = 0xFF000000.toInt()
    }
}
