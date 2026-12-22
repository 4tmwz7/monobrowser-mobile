package com.voluene.monobrowser.browser

import android.webkit.WebView
import androidx.webkit.WebViewCompat
import com.voluene.monobrowser.settings.AppSettings
import com.voluene.monobrowser.util.StateFile
import com.voluene.monobrowser.util.UrlUtils
import java.io.File
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * Zoom per site: the text size (WebView.textZoom), the page zoom (CSS zoom of the whole layout, via a document-start
 * script) and the remembered pinch scale. Stored in `site-zoom.json`; private tabs change a copy in memory that is
 * dropped with the private session. [updateSettings] changes the default text size (a page without a site of its own).
 */
internal class ZoomController(
    private val core: TabCore,
    private val updateSettings: ((AppSettings) -> AppSettings) -> Unit,
) {
    /** Per-site zoom (`site-zoom.json`); read in the background (not needed for the first frame). */
    private val siteZoomFile = StateFile(
        File(core.app.filesDir, "site-zoom.json"), com.voluene.monobrowser.settings.SiteZoomData(),
        com.voluene.monobrowser.settings.SiteZoom::decode, com.voluene.monobrowser.settings.SiteZoom::encode, core.scope,
        writeScope = (core.app as com.voluene.monobrowser.MonoApp).sessionScope,
        loadInBackground = true,
    )
    val siteZoom: StateFlow<com.voluene.monobrowser.settings.SiteZoomData> = siteZoomFile.state
    /** Private tabs: changes stay in memory (a copy of the stored zoom made at the first change), dropped with the private session. */
    private var privateSiteZoom: com.voluene.monobrowser.settings.SiteZoomData? = null

    // --- Per-site zoom ---

    fun zoomFor(isPrivate: Boolean): com.voluene.monobrowser.settings.SiteZoomData =
        if (isPrivate) privateSiteZoom ?: siteZoomFile.value else siteZoomFile.value

    private fun editZoom(isPrivate: Boolean, change: (com.voluene.monobrowser.settings.SiteZoomData) -> com.voluene.monobrowser.settings.SiteZoomData) {
        if (isPrivate) privateSiteZoom = change(zoomFor(true)) else siteZoomFile.update(change)
    }

    /** Text size of [url]'s site for a normal or private tab (the site's own, else the default from the settings). */
    fun siteTextZoom(isPrivate: Boolean, url: String?): Int =
        com.voluene.monobrowser.settings.SiteZoom.textZoom(zoomFor(isPrivate), url, core.settings.textZoom)

    /** Text size of the page a tab shows (menu, keyboard, the text size dialog). */
    fun siteTextZoom(tabId: Long): Int {
        val tab = core.tab(tabId) ?: return core.settings.textZoom
        return siteTextZoom(tab.isPrivate, core.errorUrls[tabId] ?: tab.url)
    }

    /** True when the tab shows a web page whose site can have its own zoom (otherwise zoom changes the default). */
    fun hasSiteZoom(tabId: Long): Boolean = core.tab(tabId)?.let { com.voluene.monobrowser.settings.SiteZoom.key(core.errorUrls[tabId] ?: it.url) != null && UrlUtils.isHttpUrl(it.url) } == true

    /** Sets the text size of the tab's site (remembered for the site; private tabs: until the private session ends). */
    fun setSiteTextZoom(tabId: Long, zoom: Int) {
        val tab = core.tab(tabId) ?: return
        val url = core.errorUrls[tabId] ?: tab.url
        if (!hasSiteZoom(tabId)) return updateSettings { it.copy(textZoom = zoom) }
        editZoom(tab.isPrivate) { com.voluene.monobrowser.settings.SiteZoom.withText(it, url, zoom, core.settings.textZoom) }
        reapplyTextZoom(tab.isPrivate)
    }

    /** "Reset zoom" of the site information: text size and pinch zoom of the site go back to the defaults. */
    fun resetSiteZoom(tabId: Long) {
        val tab = core.tab(tabId) ?: return
        val url = core.errorUrls[tabId] ?: tab.url
        val pageZoomsBefore = pageZoomsOf(tab.isPrivate)
        editZoom(tab.isPrivate) { com.voluene.monobrowser.settings.SiteZoom.reset(it, url) }
        reapplyTextZoom(tab.isPrivate)
        onPageZoomsChanged(tab.isPrivate, pageZoomsBefore)
        core.webViews[tabId]?.let { webView ->
            val z = pageZoom[tabId]
            if (z != null && z.base > 0f && z.current > 0f) runCatching { webView.zoomBy((z.base / z.current).coerceIn(0.02f, 50f)) }
        }
    }

    /** Settings: forgets the zoom of every site. */
    fun resetAllSiteZoom() {
        val normalBefore = pageZoomsOf(false)
        val privateBefore = pageZoomsOf(true)
        siteZoomFile.update { com.voluene.monobrowser.settings.SiteZoomData() }
        privateSiteZoom = null
        core.webViews.keys.toList().forEach(::applyTextZoom)
        onPageZoomsChanged(false, normalBefore)
        onPageZoomsChanged(true, privateBefore)
    }

    // --- Per-site page zoom (the whole layout, like desktop Chrome; the text size above only scales text) ---

    fun pageZoomsOf(isPrivate: Boolean): Map<String, Int> = com.voluene.monobrowser.settings.SiteZoom.pageZooms(zoomFor(isPrivate))

    fun sitePageZoom(isPrivate: Boolean, url: String?): Int =
        com.voluene.monobrowser.settings.SiteZoom.pageZoom(zoomFor(isPrivate), url)

    /** Page zoom of the page a tab shows, in percent (menu, keyboard, wheel). */
    fun sitePageZoom(tabId: Long): Int {
        val tab = core.tab(tabId) ?: return com.voluene.monobrowser.settings.SiteZoom.PAGE_ZOOM_DEFAULT
        return sitePageZoom(tab.isPrivate, core.errorUrls[tabId] ?: tab.url)
    }

    /** Sets the page zoom of the tab's site (remembered for the site; private tabs: until the private session ends). 100 % = untouched pages. */
    fun setSitePageZoom(tabId: Long, percent: Int) {
        val tab = core.tab(tabId) ?: return
        if (!hasSiteZoom(tabId)) return // no site (start page, about:blank): nothing to zoom
        val url = core.errorUrls[tabId] ?: tab.url
        val before = pageZoomsOf(tab.isPrivate)
        editZoom(tab.isPrivate) { com.voluene.monobrowser.settings.SiteZoom.withPageZoom(it, url, percent) }
        onPageZoomsChanged(tab.isPrivate, before)
    }

    /** One script per WebView, for the sites that have a page zoom: it zooms their pages before the first paint. */
    private val pageZoomScripts = HashMap<WebView, Pair<String, androidx.webkit.ScriptHandler>>()

    /** Brings [webView]'s document-start zoom script in line with the sites' page zooms (nothing is added when there are none). */
    fun syncPageZoomScript(webView: WebView, isPrivate: Boolean) {
        if (!core.documentStartScripts) return
        val script = PageZoomScript.documentStart(pageZoomsOf(isPrivate))
        if (pageZoomScripts[webView]?.first == script) return
        pageZoomScripts.remove(webView)?.let { runCatching { it.second.remove() } }
        if (script == null) return
        runCatching { WebViewCompat.addDocumentStartJavaScript(webView, script, setOf("*")) }.getOrNull()?.let { pageZoomScripts[webView] = script to it }
    }

    /** After the page zooms of a store changed ([before] = how they were): scripts follow, pages on a changed site are re-zoomed live. */
    fun onPageZoomsChanged(isPrivate: Boolean, before: Map<String, Int>) {
        val default = com.voluene.monobrowser.settings.SiteZoom.PAGE_ZOOM_DEFAULT
        for ((id, webView) in core.webViews.entries.toList()) {
            val tab = core.tab(id)?.takeIf { it.isPrivate == isPrivate } ?: continue
            syncPageZoomScript(webView, isPrivate)
            val url = core.errorUrls[id] ?: tab.url
            val key = com.voluene.monobrowser.settings.SiteZoom.key(url) ?: continue
            // Only the document that really shows the site (not a redirect hop page or a navigation in flight).
            if (com.voluene.monobrowser.settings.SiteZoom.key(webView.url) != key) continue
            val was = before[key] ?: default
            val now = sitePageZoom(isPrivate, url)
            if (was != now) runCatching { webView.evaluateJavascript(PageZoomScript.apply(now), null) }
        }
    }

    /** WebViews without document-start scripts: the zoom goes in once the page is on screen (a page at 100 % is never touched). */
    fun applyPageZoomOnLoad(tabId: Long) {
        if (core.documentStartScripts) return
        val webView = core.webViews[tabId] ?: return
        val tab = core.tab(tabId) ?: return
        val percent = sitePageZoom(tab.isPrivate, core.errorUrls[tabId] ?: tab.url)
        if (percent != com.voluene.monobrowser.settings.SiteZoom.PAGE_ZOOM_DEFAULT) runCatching { webView.evaluateJavascript(PageZoomScript.apply(percent), null) }
    }

    private fun reapplyTextZoom(isPrivate: Boolean) {
        core.webViews.keys.toList().filter { core.tab(it)?.isPrivate == isPrivate }.forEach(::applyTextZoom)
    }

    /** Sets the WebView's text size for the page it shows (or is about to show, [url]). */
    fun applyTextZoom(tabId: Long, url: String? = null) {
        val webView = core.webViews[tabId] ?: return
        val tab = core.tab(tabId) ?: return
        val zoom = siteTextZoom(tab.isPrivate, url ?: core.errorUrls[tabId] ?: tab.url)
        if (webView.settings.textZoom != zoom) webView.settings.textZoom = zoom
    }

    /**
     * Pinch zoom of the page a tab shows: [base] is the page's own scale (followed until the user zooms or a remembered
     * zoom is applied), [current] the latest one. The remembered factor is applied once per page when it has loaded.
     */
    private val pageZoom = HashMap<Long, PageZoom>()
    private val zoomSaves = HashMap<Long, Runnable>()

    fun onScaleChanged(tabId: Long, oldScale: Float, scale: Float, userZoom: Boolean) {
        val z = pageZoom[tabId] ?: return
        if (!z.onScaleChanged(oldScale, scale, userZoom) || tabId in core.errorUrls) return
        // Saved once the pinch has settled (a pinch reports many steps).
        zoomSaves.remove(tabId)?.let(core.mainHandler::removeCallbacks)
        val save = Runnable {
            zoomSaves.remove(tabId)
            val tab = core.tab(tabId) ?: return@Runnable
            val now = pageZoom[tabId]?.takeIf { it === z } ?: return@Runnable
            val factor = now.factor() ?: return@Runnable
            editZoom(tab.isPrivate) { com.voluene.monobrowser.settings.SiteZoom.withScale(it, now.url, factor) }
        }
        zoomSaves[tabId] = save
        core.mainHandler.postDelayed(save, ZOOM_SAVE_DELAY_MS)
    }

    @Suppress("DEPRECATION") // WebView.getScale: the only way to read the page's scale before any change is reported
    fun applyPageScale(tabId: Long, url: String) {
        val z = pageZoom[tabId]?.takeIf { it.url == url || !it.applied } ?: return
        if (z.applied || tabId in core.errorUrls) return
        z.applied = true
        val tab = core.tab(tabId) ?: return
        val webView = core.webViews[tabId] ?: return
        // The page's own scale, also when nothing is remembered yet: the first pinch on the site is saved against it.
        z.initBase(runCatching { webView.scale }.getOrDefault(0f))
        val factor = com.voluene.monobrowser.settings.SiteZoom.lookup(zoomFor(tab.isPrivate), url)?.pageScale ?: return
        if (z.base <= 0f) return
        z.freeze()
        runCatching { webView.zoomBy(factor.coerceIn(0.02f, 50f)) }
    }

    /** A page starts loading in [tabId]: its pinch zoom tracking and text size follow [url]. */
    fun onPageStarted(tabId: Long, url: String) {
        applyTextZoom(tabId, url)
        pageZoom[tabId] = PageZoom(url)
    }

    /** Applies the sites' text sizes to every live page (the default text size changed). */
    fun applyTextZoomToAll() {
        core.webViews.keys.toList().forEach { applyTextZoom(it) }
    }

    /** What a tab's page left behind: pinch tracking and a pending save of it. */
    fun forgetTab(id: Long) {
        pageZoom.remove(id)
        zoomSaves.remove(id)?.let(core.mainHandler::removeCallbacks)
    }

    /** Only the pinch tracking (the tab sleeps or its WebView is replaced; a pending save still counts). */
    fun forgetPinch(id: Long) {
        pageZoom.remove(id)
    }

    /** A WebView is destroyed: its document-start zoom script goes with it. */
    fun forgetWebView(webView: WebView) {
        pageZoomScripts.remove(webView)
    }

    /** The private session ended: its zoom changes go. */
    fun clearPrivate() {
        privateSiteZoom = null
    }

    /** Backup import: [incoming] replaces the stored zooms or is merged under them; live pages follow. */
    fun importSiteZoom(incoming: com.voluene.monobrowser.settings.SiteZoomData, replace: Boolean) {
        val before = pageZoomsOf(false)
        siteZoomFile.update { ours -> if (replace) incoming else ours.copy(sites = incoming.sites + ours.sites) }
        onPageZoomsChanged(false, before)
    }

    /** The remembered pinch scale of [url]'s site, if any (site information sheet). */
    fun pageScaleOf(isPrivate: Boolean, url: String): Float? =
        com.voluene.monobrowser.settings.SiteZoom.lookup(zoomFor(isPrivate), url)?.pageScale

    /** The stored zoom data (backup export). */
    val stored: com.voluene.monobrowser.settings.SiteZoomData get() = siteZoomFile.value

    private companion object {
        /** A pinch is remembered for the site this long after its last step. */
        const val ZOOM_SAVE_DELAY_MS = 800L
    }
}
