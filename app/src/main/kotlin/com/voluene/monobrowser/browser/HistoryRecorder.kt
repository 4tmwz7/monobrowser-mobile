package com.voluene.monobrowser.browser

import android.graphics.Bitmap
import com.voluene.monobrowser.data.HistoryDb
import com.voluene.monobrowser.data.HistoryEntry
import com.voluene.monobrowser.data.TopSites
import com.voluene.monobrowser.util.UrlUtils
import com.voluene.monobrowser.widget.WidgetKind
import com.voluene.monobrowser.widget.WidgetUpdates
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Writes the browsing history (a visit when a page of a normal tab has loaded, its title when it arrives) and the start
 * page's site icons (only from visited normal pages, never from private tabs or the Glance preview), and reads the
 * history back for the command palette. Private tabs and the Glance leave no trace here.
 */
internal class HistoryRecorder(
    private val core: TabCore,
    val history: HistoryDb,
    val favicons: FaviconStore,
    /** Ordered lane that outlives the ViewModel: a visit never lands after the clearing that was asked for later. */
    private val lane: CoroutineScope,
) {
    private val _revision = MutableStateFlow(0)

    /** Incremented when history visits are added or cleared (lets StartPage avoid re-querying topSites on every tab switch). */
    val revision: StateFlow<Int> = _revision.asStateFlow()

    /** A page finished loading in [tabId]: normal tabs record the visit (off the main thread). */
    fun onPageFinished(tabId: Long, url: String) {
        waiting.remove(tabId)?.cancel()
        val tab = core.tab(tabId)
        if (tab != null && !tab.isPrivate && tabId != core.glance.value?.id && UrlUtils.isHttpUrl(url) && tabId !in core.errorUrls) {
            positions[tabId] = position(tabId)
            record(url, tab.title)
        }
    }

    private fun record(url: String, title: String) {
        lane.launch { if (runCatching { history.recordVisit(url, title) }.isSuccess) _revision.value++ }
    }

    /** Where in the WebView's back list the last recorded page of a tab is, and the visits that wait for their title. */
    private val positions = HashMap<Long, Int>()
    private val waiting = HashMap<Long, Job>()

    private fun position(tabId: Long): Int = core.webViews[tabId]?.copyBackForwardList()?.currentIndex ?: -1

    /**
     * The address changed inside the page (a single-page app such as a video or a forum site): no page finishes loading, so
     * the visit is recorded a moment later, with the title the page has set by then. Only a new entry in the back list
     * counts: a map or a feed that rewrites its address while scrolling is still the same page.
     */
    fun onRouteChanged(tabId: Long, url: String) {
        waiting.remove(tabId)?.cancel()
        if (core.tab(tabId)?.isPrivate != false) return
        waiting[tabId] = core.scope.launch {
            delay(ROUTE_SETTLE_MS)
            waiting.remove(tabId)
            val tab = core.tab(tabId) ?: return@launch
            // Still loading: an ordinary page, recorded when it has finished.
            if (tab.url != url || tab.progress < 100 || tabId == core.glance.value?.id || tabId in core.errorUrls || !UrlUtils.isHttpUrl(url)) return@launch
            val now = position(tabId)
            if (!isNewEntry(positions[tabId], now)) return@launch
            positions[tabId] = now
            record(url, tab.title)
        }
    }

    fun onTabClosed(tabId: Long) {
        waiting.remove(tabId)?.cancel()
        positions.remove(tabId)
    }

    /** The title of the page a normal tab shows arrived (or changed). */
    fun onTitle(tabId: Long, title: String) {
        val tab = core.tab(tabId)
        if (tab != null && !tab.isPrivate && tabId != core.glance.value?.id && UrlUtils.isHttpUrl(tab.url)) {
            val url = tab.url
            lane.launch { runCatching { history.updateTitle(url, title) } }
        }
    }

    /** The Glance became a real tab: the page it showed is a visit now (it was not recorded while it was a preview). */
    fun onGlanceAdopted(glance: Tab) {
        if (!glance.isPrivate && UrlUtils.isHttpUrl(glance.url) && glance.id !in core.errorUrls) {
            record(glance.url, glance.title)
        }
    }

    fun onIcon(tabId: Long, url: String?, icon: Bitmap) {
        // Never from private tabs or the Glance preview; the host is the key of the start page tiles.
        val tab = core.tab(tabId) ?: return
        if (tab.isPrivate || tabId == core.glance.value?.id) return
        val host = url?.let(TopSites::hostKey) ?: return
        // Worth storing? first (a page reports its icon on every load), then copy and scale off the main thread.
        val version = favicons.version.value
        core.scope.launch(Dispatchers.IO) {
            if (!favicons.wouldReplace(host, icon.width, icon.height)) return@launch
            val copy = runCatching { icon.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull() ?: return@launch
            try {
                runCatching { favicons.save(host, copy, version) }
            } finally {
                copy.recycle()
            }
        }
    }

    /** History matches for the palette (blocking IO: call from a background dispatcher). */
    fun paletteHistory(query: String): List<HistoryEntry> =
        runCatching { if (query.isBlank()) history.recent(limit = 30) else history.suggest(query, limit = 8) }.getOrDefault(emptyList())

    /** "Clear browsing data" / exit cleaning: history and the start page's icons go (main thread; the work runs on [lane]). */
    fun clear() {
        waiting.values.forEach { it.cancel() }
        waiting.clear()
        lane.launch {
            runCatching { history.clear() }
            runCatching { favicons.clear() }
            _revision.value++
            // At once: the start page tiles on the home screen must not keep what was just cleared.
            WidgetUpdates.renderNow(core.app, WidgetKind.TILES)
        }
    }

    companion object {
        private const val ROUTE_SETTLE_MS = 1_500L
        /** Chromium keeps this many entries: at the end of a full list a new page no longer moves the position. */
        private const val MAX_ENTRIES = 50

        /** Whether the page at [now] in the back list is another one than the recorded one at [recorded]. Pure. */
        fun isNewEntry(recorded: Int?, now: Int): Boolean = now >= 0 && (recorded != now || now >= MAX_ENTRIES - 1)
    }
}
