package com.voluene.monobrowser.browser

import android.graphics.Bitmap
import com.voluene.monobrowser.data.HistoryDb
import com.voluene.monobrowser.data.HistoryEntry
import com.voluene.monobrowser.data.TopSites
import com.voluene.monobrowser.util.UrlUtils
import com.voluene.monobrowser.widget.WidgetKind
import com.voluene.monobrowser.widget.WidgetUpdates
import kotlinx.coroutines.Dispatchers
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
) {
    private val _revision = MutableStateFlow(0)

    /** Incremented when history visits are added or cleared (lets StartPage avoid re-querying topSites on every tab switch). */
    val revision: StateFlow<Int> = _revision.asStateFlow()

    /** A page finished loading in [tabId]: normal tabs record the visit (off the main thread). */
    fun onPageFinished(tabId: Long, url: String) {
        val tab = core.tab(tabId)
        if (tab != null && !tab.isPrivate && tabId != core.glance.value?.id && UrlUtils.isHttpUrl(url) && tabId !in core.errorUrls) {
            val title = tab.title
            core.scope.launch(Dispatchers.IO) {
                if (runCatching { history.recordVisit(url, title) }.isSuccess) _revision.value++
            }
        }
    }

    /** The title of the page a normal tab shows arrived (or changed). */
    fun onTitle(tabId: Long, title: String) {
        val tab = core.tab(tabId)
        if (tab != null && !tab.isPrivate && tabId != core.glance.value?.id && UrlUtils.isHttpUrl(tab.url)) {
            val url = tab.url
            core.scope.launch(Dispatchers.IO) { runCatching { history.updateTitle(url, title) } }
        }
    }

    /** The Glance became a real tab: the page it showed is a visit now (it was not recorded while it was a preview). */
    fun onGlanceAdopted(glance: Tab) {
        if (!glance.isPrivate && UrlUtils.isHttpUrl(glance.url) && glance.id !in core.errorUrls) {
            val url = glance.url
            val title = glance.title
            core.scope.launch(Dispatchers.IO) {
                if (runCatching { history.recordVisit(url, title) }.isSuccess) _revision.value++
            }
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

    /** "Clear browsing data" / exit cleaning: history and the start page's icons go (blocking IO). */
    fun clear() {
        runCatching { history.clear() }
        runCatching { favicons.clear() }
        _revision.value++
        // At once: the start page tiles on the home screen must not keep what was just cleared.
        WidgetUpdates.renderNow(core.app, WidgetKind.TILES)
    }

    fun close() = history.close()
}
