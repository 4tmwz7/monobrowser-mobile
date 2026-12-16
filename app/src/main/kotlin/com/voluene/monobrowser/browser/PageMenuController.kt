package com.voluene.monobrowser.browser

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.voluene.monobrowser.util.UrlUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What [PageMenuController] needs from the facade. */
internal interface PageMenuHost {
    /** Opens a link in a new tab next to [sourceTabId] (see [TabManager]'s link opening). */
    fun openLink(url: String, sourceTabId: Long, background: Boolean)
    fun openGlance(url: String, sourceTabId: Long)
}

/**
 * The menus a page offers on a long press or a right click: the link / image menu ([linkMenu]) and the pointer pop-up
 * for the page or a selection ([pageMenu]), with the page-side bridge that reports right clicks. Main thread only.
 */
internal class PageMenuController(
    private val core: TabCore,
    private val privateLocked: () -> Boolean,
    private val visibleTabIds: () -> Set<Long>,
    private val host: PageMenuHost,
) {
    private val _linkMenu = MutableStateFlow<LinkMenuState?>(null)
    val linkMenu: StateFlow<LinkMenuState?> = _linkMenu.asStateFlow()

    /** The right-click menu of a page (empty area / selected text); the link and image menus are [linkMenu]. */
    private val _pageMenu = MutableStateFlow<PageMenuState?>(null)
    val pageMenu: StateFlow<PageMenuState?> = _pageMenu.asStateFlow()

    fun dismissPageMenu() { _pageMenu.value = null }
    fun dismissLinkMenu() { _linkMenu.value = null }

    /** Closes the menus of private tabs (see [TabManager.dismissPrivateScoped]). */
    fun dismissPrivate() {
        if (_linkMenu.value?.sourceIsPrivate == true) _linkMenu.value = null
        if (_pageMenu.value?.isPrivate == true) _pageMenu.value = null
    }

    /** The link / image menu replaces whatever menu of a page is open (one menu at a time). */
    fun showLinkMenu(state: LinkMenuState) {
        _pageMenu.value = null
        _linkMenu.value = state
    }

    /** The page menu replaces a link menu; it is a pop-up at the pointer, so it is never created where it cannot be drawn. */
    private fun showPageMenu(state: PageMenuState) {
        if (!pointerMenusAllowed) return
        _linkMenu.value = null
        _pageMenu.value = state
    }

    @Volatile private var pointerMenusAllowed = false

    /** The window can draw pop-up menus at the pointer (set by the screen); without it no page menu exists (and one that does goes). */
    fun setPointerMenusAllowed(allowed: Boolean) {
        val wasAllowed = pointerMenusAllowed
        pointerMenusAllowed = allowed
        if (!allowed) {
            _pageMenu.value = null
        } else if (!wasAllowed) {
            // Window became wide/DeX/unfolded: wire any existing non-glance WebViews now and inject into current pages.
            val glanceId = core.glance.value?.id
            core.webViews.forEach { (id, view) ->
                val mono = view as? MonoWebView ?: return@forEach
                if (id != glanceId && mono !in bridged) {
                    installBridgeNow(id, mono)
                    runCatching { mono.evaluateJavascript(PageMenuScript.SCRIPT, null) }
                }
            }
        }
    }

    // --- The page's right-click bridge ---

    /** WebViews whose page reports right clicks (the bridge and its script are installed): they own the link / image menus too. */
    private val bridged: MutableSet<WebView> = java.util.Collections.newSetFromMap(java.util.IdentityHashMap())

    /** When each tab's page last reported a right click (answered or not): a silent page falls back to the native hit test. */
    private val answered = HashMap<Long, Long>()

    /** The fallback of each tab's last right click that waits for the page's report. */
    private val fallbacks = HashMap<Long, Runnable>()

    /**
     * Installs the page right-click bridge when pointer menus are enabled for the window.
     * On narrow phone screens where [pointerMenusAllowed] is false, skips installing the document-start script
     * and bridge (long-press and mouse link fallback use the native hit test; [setPointerMenusAllowed] wires
     * existing WebViews lazily if the window later expands to tablet/DeX).
     */
    fun installBridge(tabId: Long, webView: MonoWebView) {
        if (!pointerMenusAllowed) return
        installBridgeNow(tabId, webView)
    }

    private fun installBridgeNow(tabId: Long, webView: MonoWebView) {
        if (webView in bridged || !WebViewSupport.has(WebViewFeature.WEB_MESSAGE_LISTENER)) return
        runCatching {
            WebViewCompat.addWebMessageListener(webView, PageMenuScript.BRIDGE, setOf("*")) { _, message, sourceOrigin, isMainFrame, _ ->
                onPageMenuMessage(tabId, webView, message.data, isMainFrame, sourceOrigin.toString())
            }
            bridged.add(webView)
            if (core.documentStartScripts) WebViewCompat.addDocumentStartJavaScript(webView, PageMenuScript.SCRIPT, setOf("*"))
        }
    }

    /** Without document-start scripts the listener script goes in once the page has loaded (it is idempotent). */
    fun injectFallback(tabId: Long) {
        if (core.documentStartScripts) return
        val webView = core.webViews[tabId] ?: return
        if (webView in bridged) runCatching { webView.evaluateJavascript(PageMenuScript.SCRIPT, null) }
    }

    fun forgetWebView(webView: WebView) {
        bridged.remove(webView)
    }

    fun forgetTab(id: Long) {
        answered.remove(id)
        fallbacks.remove(id)?.let(core.mainHandler::removeCallbacks)
    }

    /**
     * A page reported a right click. It is ours only when the report comes from the tab's own page (the main frame, at the
     * origin the tab shows: a frame of another origin - an ad - could otherwise post reports that decide what the menu
     * offers), the mouse's right button went down a moment ago (touch long presses and the keyboard's menu key also make
     * pages fire `contextmenu`: those keep their old behaviour) and the page is on screen. Pages post anything to the
     * bridge, so the report is validated and only ever opens a menu. A press is answered once: whoever takes it
     * ([MonoWebView.takeSecondaryPress]) - this report or the native fallback - owns the menu, the other finds it gone.
     */
    private fun onPageMenuMessage(tabId: Long, webView: MonoWebView, message: String?, isMainFrame: Boolean, sourceOrigin: String) {
        if (core.webViews[tabId] !== webView || webView.pickerLocked) return // the element picker owns the page
        if (!isMainFrame || !PageMenuLogic.fromPageOrigin(sourceOrigin, webView.url)) return
        answered[tabId] = SystemClock.uptimeMillis()
        val tab = core.tab(tabId) ?: return
        if (tabId !in visibleTabIds() || PrivateLock.redact(privateLocked(), tab.isPrivate)) return
        val hit = PageMenuLogic.parse(message) ?: return
        val decision = PageMenuLogic.decide(hit)
        val at = webView.takeSecondaryPress() ?: return
        when (decision) {
            PageMenuDecision.Ignore -> Unit
            is PageMenuDecision.LinkOrImage -> showLinkMenu(LinkMenuState(decision.link, tabId, tab.isPrivate, imageUrl = decision.image, at = at))
            is PageMenuDecision.Selection -> showPageMenu(PageMenuState(tabId, at.first, at.second, decision.text, tab.isPrivate))
            PageMenuDecision.Page -> showPageMenu(PageMenuState(tabId, at.first, at.second, "", tab.isPrivate))
        }
    }

    /**
     * The right button on a page whose script owns the menu: nothing here unless the page stayed silent (no report after
     * [PageMenuLogic.NATIVE_FALLBACK_MS]: the bridge or its script is not there, e.g. a page that took the document over, or a
     * frame's own link), when the hit test opens the link menu as before. A WebView without the bridge goes straight to the hit test.
     * The fallback takes the press first, so a report that comes late does not open a second menu.
     */
    fun handleMouseSecondary(tabId: Long, webView: MonoWebView) {
        if (webView !in bridged) return fallbackToHitTest(tabId, webView)
        val pressedAt = webView.secondaryPressedAt
        val wait = (PageMenuLogic.NATIVE_FALLBACK_MS - (SystemClock.uptimeMillis() - pressedAt)).coerceAtLeast(0)
        fallbacks.remove(tabId)?.let(core.mainHandler::removeCallbacks)
        val fallback = Runnable {
            fallbacks.remove(tabId)
            if ((answered[tabId] ?: 0L) < pressedAt) fallbackToHitTest(tabId, webView)
        }
        fallbacks[tabId] = fallback
        core.mainHandler.postDelayed(fallback, wait)
    }

    private fun fallbackToHitTest(tabId: Long, webView: MonoWebView) {
        val tab = core.tab(tabId) ?: return
        if (tabId !in visibleTabIds() || PrivateLock.redact(privateLocked(), tab.isPrivate)) return
        val at = webView.takeSecondaryPress() ?: return
        handleMouseLink(tabId, webView, background = false, at = at)
    }

    // --- Long press and mouse on links and pictures (the WebView's own hit test) ---

    /**
     * Long-press on a link or a picture in a page. A link runs the configured action (Glance or the link menu); a
     * picture (also one inside a link) gets the image menu, which keeps the link's actions first.
     */
    fun handleLongPress(tabId: Long, webView: WebView): Boolean {
        val hit = webView.hitTestResult
        if (hit.type == WebView.HitTestResult.IMAGE_TYPE || hit.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
            return showImageMenu(tabId, webView, hit)
        }
        if (hit.type != WebView.HitTestResult.SRC_ANCHOR_TYPE) return false
        val fallback = hit.extra.takeIf { hit.type == WebView.HitTestResult.SRC_ANCHOR_TYPE }
        // For image links `extra` is the image; the real link target comes from the focus node.
        val message = Handler(Looper.getMainLooper()) { msg ->
            onLinkLongPress(tabId, msg.data?.getString("url") ?: fallback)
            true
        }.obtainMessage()
        webView.requestFocusNodeHref(message)
        return true
    }

    /** The image menu for a picture (its link, if any, is read from the focus node). False when there is no picture. */
    private fun showImageMenu(tabId: Long, webView: WebView, hit: WebView.HitTestResult, at: Pair<Int, Int>? = null): Boolean {
        val src = hit.extra?.trim()
        if (hit.type == WebView.HitTestResult.IMAGE_TYPE) {
            // content: / file: / javascript: pictures have nothing to offer.
            if (src.isNullOrEmpty() || LinkActions.usableImage(src) == null) return false
            showLinkMenu(LinkMenuState("", tabId, core.isPrivate(tabId), imageUrl = src, at = at))
            return true
        }
        val message = Handler(Looper.getMainLooper()) { msg ->
            if (core.webViews[tabId] === webView) {
                val link = msg.data?.getString("url")?.trim().orEmpty()
                val image = LinkActions.usableImage(msg.data?.getString("src")?.trim()?.takeIf { it.isNotEmpty() } ?: src)
                if (image != null) {
                    showLinkMenu(LinkMenuState(link, tabId, core.isPrivate(tabId), imageUrl = image, at = at))
                } else if (link.isNotEmpty()) {
                    onLinkLongPress(tabId, link, at)
                }
            }
            true
        }.obtainMessage()
        webView.requestFocusNodeHref(message)
        return true
    }

    /**
     * Mouse on a link: the right button opens the link menu (desktop convention, whatever the long-press setting is),
     * the middle button opens the link in a background tab. Nothing happens off a link. A right click on a picture
     * opens the same image menu as a long-press.
     */
    fun handleMouseLink(tabId: Long, webView: WebView, background: Boolean, at: Pair<Int, Int>? = null) {
        // The tab (or Glance) may have been closed or its WebView replaced since the click.
        if (core.webViews[tabId] !== webView) return
        val hit = runCatching { webView.hitTestResult }.getOrNull() ?: return
        if (!background && (hit.type == WebView.HitTestResult.IMAGE_TYPE || hit.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE)) {
            showImageMenu(tabId, webView, hit, at)
            return
        }
        if (hit.type != WebView.HitTestResult.SRC_ANCHOR_TYPE && hit.type != WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) return
        val fallback = hit.extra.takeIf { hit.type == WebView.HitTestResult.SRC_ANCHOR_TYPE }
        val message = Handler(Looper.getMainLooper()) { msg ->
            val url = (msg.data?.getString("url") ?: fallback)?.trim()
            if (!url.isNullOrEmpty()) {
                if (background && UrlUtils.isHttpUrl(url)) host.openLink(url, tabId, background = true)
                else if (!background) showLinkMenu(LinkMenuState(url, tabId, core.isPrivate(tabId), at = at))
            }
            true
        }.obtainMessage()
        webView.requestFocusNodeHref(message)
    }

    fun onLinkLongPress(tabId: Long, url: String?, at: Pair<Int, Int>? = null) {
        val target = url?.trim()
        when (LinkActions.onLongPress(target, core.settings.linkLongPress)) {
            LongPressOutcome.GLANCE -> host.openGlance(target!!, tabId)
            LongPressOutcome.MENU -> showLinkMenu(LinkMenuState(target!!, tabId, core.isPrivate(tabId), at = at))
            LongPressOutcome.NONE -> Unit
        }
    }
}
