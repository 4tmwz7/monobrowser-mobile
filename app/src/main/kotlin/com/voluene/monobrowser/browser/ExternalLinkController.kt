package com.voluene.monobrowser.browser

import android.net.Uri
import android.os.SystemClock
import android.webkit.WebView
import com.voluene.monobrowser.R
import kotlinx.coroutines.launch

/**
 * Links that leave the browser (`mailto:`, `intent:`, app schemes ...): launching an app or asking "Open in app?" only
 * after a user gesture or within a few seconds of a tap on the page ([UserActivation]); the decision itself is the pure
 * [ExternalLinkPolicy]. Also leaves the blank "hop" pages such links redirect through.
 */
internal class ExternalLinkController(
    private val core: TabCore,
    private val commands: TabCommands,
    private val dialogs: DialogController,
) {
    /** Per-tab user-activation windows (taps on the page, or the tab being opened by a user action). */
    private val activations = HashMap<Long, UserActivation>()

    /** True when the page shows no text and no media: nothing to stay for. */
    private val BLANK_PAGE_JS =
        "(function(){var b=document.body;if(!b)return true;" +
            "if((b.innerText||'').trim().length>0)return false;" +
            "return !document.querySelector('img,video,canvas,svg,iframe:not([style*=\"display:none\"]):not([style*=\"display: none\"])');})()"

    /** The page each tab showed when it was last touched: a different page by the time an app link asks is a hop page. */
    private val activationUrls = HashMap<Long, String?>()

    /** [pageUrl]: the page the action is about (the typed address); by default the page on screen. */
    fun markActivation(tabId: Long, pageUrl: String? = core.webViews[tabId]?.url) {
        activations.getOrPut(tabId) { UserActivation() }.touch(SystemClock.elapsedRealtime())
        activationUrls[tabId] = pageUrl
    }

    fun openExternalLink(tabId: Long, action: LinkAction, hasGesture: Boolean): Boolean {
        if (action == LinkAction.Load) return false
        // Only taps/redirects after a tap, or a script within a few seconds of a tap ([UserActivation]), resolve or ask
        // anything; other scripts get nothing (no dialog, no app). Whatever answers consumes that window.
        val activation = activations[tabId]
        val allowed = hasGesture || activation?.isActive(SystemClock.elapsedRealtime()) == true
        val apps = if (allowed) ExternalLauncher.resolveApps(core.app, action) else null
        val decision = ExternalLinkPolicy.decide(action, allowed, apps)
        if (decision != ExternalDecision.None) activation?.consume()
        when (decision) {
            ExternalDecision.None -> Unit
            ExternalDecision.ToastUnsupported -> core.toast(R.string.link_unsupported)
            ExternalDecision.ToastNoApp -> core.toast(R.string.link_no_app)
            ExternalDecision.OpenNow -> launchExternal(tabId, action)
            is ExternalDecision.LoadFallback -> commands.loadMain(tabId, decision.url)
            is ExternalDecision.Ask -> askOpenInApp(tabId, action, decision)
        }
        return true
    }

    private fun launchExternal(tabId: Long, action: LinkAction): Boolean =
        when (val result = ExternalLauncher.launch(core.app, action)) {
            LaunchResult.Opened -> true
            is LaunchResult.LoadFallback -> { commands.loadMain(tabId, result.url); false }
            LaunchResult.Failed -> { core.toast(R.string.link_no_app); false }
        }

    /**
     * The tap led to a page that only hops to an app (e.g. reddit.onelink.me, blank): once the question is answered it is
     * left behind - back to the page that was tapped, or, for a tab a link opened just for the hop, close it and return
     * to the tab it came from (like system Back).
     */
    private fun leaveHopPage(tabId: Long) {
        // Only a blank page is a hop: a page with its own content (an article that also offers its app) stays.
        val webView = core.webViews[tabId] ?: return
        webView.evaluateJavascript(BLANK_PAGE_JS) { blank ->
            if (blank != "true" || core.webViews[tabId] !== webView) return@evaluateJavascript
            val tab = core.tabs.value.firstOrNull { it.id == tabId } ?: return@evaluateJavascript
            if (tab.canGoBack) return@evaluateJavascript commands.goBack(tabId)
            val opener = commands.backTarget(tab) ?: return@evaluateJavascript
            commands.closeTab(tabId)
            commands.switchTo(opener)
        }
    }

    /** One "Open in app" question at a time: a new one (e.g. the next redirect) replaces the old, which just disappears. */
    private fun askOpenInApp(tabId: Long, action: LinkAction, ask: ExternalDecision.Ask) {
        dialogs.dropOpenInApp(tabId)
        val current = core.webViews[tabId]?.url
        val origin = current?.let { Uri.parse(it).host }.orEmpty()
        // The page changed since the tap: the app link comes from a page the tap only passed through.
        val hop = current != activationUrls[tabId]
        dialogs.add { id ->
            PageDialog.OpenInApp(
                id, tabId, origin, ask.appLabel, ask.choices, ExternalLinks.displayTarget(action),
                open = { dialogs.remove(id); if (launchExternal(tabId, action) && hop) leaveHopPage(tabId) },
                // The tab may be gone by now (closed, asleep): then there is no WebView to load the fallback in.
                stay = {
                    dialogs.remove(id)
                    val fallback = ask.stayUrl
                    if (fallback != null) commands.loadMain(tabId, fallback) else if (hop) leaveHopPage(tabId)
                },
                dismiss = { dialogs.remove(id) },
            )
        }
    }

    /** A tab's activation memory goes with the tab. */
    fun forget(tabId: Long) {
        activations.remove(tabId)
        activationUrls.remove(tabId)
    }
}
