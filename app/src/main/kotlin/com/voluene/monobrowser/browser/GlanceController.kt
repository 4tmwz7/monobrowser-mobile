package com.voluene.monobrowser.browser

import android.os.SystemClock
import com.voluene.monobrowser.R
import com.voluene.monobrowser.util.UrlUtils
import android.webkit.WebView
import kotlinx.coroutines.flow.update

/** What [GlanceController] needs from the facade. */
internal interface GlanceHost {
    /** A fresh tab id (the Glance is a [Tab] outside the list with an id of its own). */
    fun nextTabId(): Long
    fun activate(id: Long)
    fun schedulePersist()

    /** The adblock counters of a tab that is going away. */
    fun forgetBlocked(id: Long)

    /** The last private tab or Glance closed: private data goes. */
    fun onPrivateSessionEnded()

    /** The Glance is closing (not promoted into a tab): stop any read-aloud tied to it. */
    fun onGlanceClosing(id: Long)

    /** The Glance became a tab: it gets the page's right-click bridge like any tab. */
    fun installMenuBridge(tabId: Long, webView: MonoWebView)
}

/**
 * The quick link preview (bottom sheet): a [Tab] outside the list ([TabCore.glance]) with its own WebView, which "Open in
 * tab" / "Open in background" move into the list without reloading. Main thread only.
 */
internal class GlanceController(
    private val core: TabCore,
    private val commands: TabCommands,
    private val pool: WebViewPool,
    private val externalLinks: ExternalLinkController,
    private val dialogControl: DialogController,
    private val historyRecorder: HistoryRecorder,
    private val host: GlanceHost,
) {
    /** Opens the preview sheet for [url]; replaces an open one (one glance at a time). */
    fun open(url: String, sourceTabId: Long) {
        if (!UrlUtils.isHttpUrl(url)) return
        val source = core.tab(sourceTabId) // before closing: the source may be the open glance itself
        close()
        val glance = Tab(
            id = host.nextTabId(), url = url, progress = 0, isPrivate = source?.isPrivate == true,
            workspaceId = source?.workspaceId ?: core.currentWorkspaceId.value,
        )
        core.glance.value = glance
        externalLinks.markActivation(glance.id)
        // Same profile as the source tab, adblock attached like any tab; nothing to show without a WebView.
        val webView = pool.createWebView(glance) ?: run { core.glance.value = null; return }
        core.webViews[glance.id] = webView
        commands.loadMain(glance.id, webView, url)
    }

    /** The glance's WebView (null when none is open). */
    fun webView(): WebView? = core.glance.value?.let { core.webViews[it.id] }

    fun close() {
        val glance = core.glance.value ?: return
        core.glance.value = null
        dialogControl.cancelFor(glance.id)
        host.onGlanceClosing(glance.id)
        core.webViews.remove(glance.id)?.let { pool.destroy(it, glance.isPrivate) }
        host.forgetBlocked(glance.id)
        core.errorUrls.remove(glance.id)
        externalLinks.forget(glance.id)
        if (glance.isPrivate && core.tabs.value.none { it.isPrivate }) {
            host.onPrivateSessionEnded()
            dialogControl.clearPrivate()
        }
    }

    /** "Open in tab": the glance's WebView becomes a real tab without reloading. */
    fun expand() {
        val source = core.activeTabId.value
        val glance = adopt() ?: return
        externalLinks.markActivation(glance.id) // "Open in tab" is a user action too
        core.update(glance.id) { it.copy(openerId = source) }
        host.activate(glance.id)
    }

    /** "Open in background": the same, but the current tab stays in front. */
    fun background() {
        val glance = adopt() ?: return
        pool.enforceSleepPolicy()
        host.schedulePersist()
        core.showMessage(core.str(R.string.link_opened_background), core.str(R.string.message_switch)) { commands.switchTo(glance.id) }
    }

    /** Moves the glance (and its live WebView) into the tab list. */
    private fun adopt(): Tab? {
        val glance = core.glance.value ?: return null
        core.glance.value = null
        pool.lastUsed[glance.id] = SystemClock.elapsedRealtime()
        core.tabs.update { it + glance }
        // The Glance's WebView had no right-click bridge (the preview keeps the native hit test); as a tab it gets one,
        // which reaches the pages loaded from now on (a document already shown keeps the native fallback until then).
        (core.webViews[glance.id] as? MonoWebView)?.let { host.installMenuBridge(glance.id, it) }
        historyRecorder.onGlanceAdopted(glance)
        return glance
    }
}
