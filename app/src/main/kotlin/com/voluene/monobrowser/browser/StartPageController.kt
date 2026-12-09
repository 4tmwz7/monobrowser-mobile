package com.voluene.monobrowser.browser

import android.net.Uri
import com.voluene.monobrowser.R
import com.voluene.monobrowser.data.HistoryDb
import com.voluene.monobrowser.data.TopSite
import com.voluene.monobrowser.data.TopSites
import com.voluene.monobrowser.settings.AppSettings
import com.voluene.monobrowser.settings.PinnedSite
import com.voluene.monobrowser.util.UrlUtils
import kotlinx.coroutines.launch

/**
 * What the start page needs beyond the tab list: the most visited and pinned sites, "pages visited today", pinning /
 * hiding a site, and the chosen background picture (see [StartBackgroundStore]). The sites come from the history database
 * ([history]); settings changes go through [updateSettings].
 */
internal class StartPageController(
    private val core: TabCore,
    private val history: HistoryDb,
    val startBackground: StartBackgroundStore,
    private val updateSettings: ((AppSettings) -> AppSettings) -> Unit,
) {
    /** Most visited sites for the start page (blocking IO: call from a background dispatcher). */
    fun topSites(limit: Int = TopSites.DEFAULT_LIMIT): List<TopSite> {
        val since = System.currentTimeMillis() - TOP_SITES_WINDOW_MS
        val counts = runCatching { history.mostVisited(since) }.getOrDefault(emptyList())
        val pinned = core.settings.pinnedSites.mapNotNull { p -> TopSites.hostKey(p.url)?.let { TopSite(p.url, p.title, it) } }
        return TopSites.merge(pinned, TopSites.pick(counts, core.settings.hiddenTopSites.toSet(), limit))
    }

    /** Pages (distinct addresses) visited since local midnight (blocking IO: call from a background dispatcher). */
    fun pagesVisitedToday(): Int {
        val now = System.currentTimeMillis()
        return runCatching { history.distinctPagesSince(com.voluene.monobrowser.adblock.BlockDays.startOfDay(now, java.time.ZoneId.systemDefault())) }.getOrDefault(0)
    }

    /** Removes a site from the start page (it comes back only after "Restore removed sites"). */
    fun hideTopSite(host: String) = updateSettings { s ->
        s.copy(hiddenTopSites = s.hiddenTopSites + host, pinnedSites = s.pinnedSites.filter { TopSites.hostKey(it.url) != host })
    }

    fun isPinned(url: String): Boolean = core.settings.pinnedSites.any { it.url == url }

    /** Pins a page to the start page, or unpins it. */
    fun togglePin(url: String, title: String) {
        if (!UrlUtils.isHttpUrl(url)) return
        val wasPinned = isPinned(url)
        updateSettings { s ->
            s.copy(pinnedSites = if (wasPinned) s.pinnedSites.filterNot { it.url == url } else s.pinnedSites + PinnedSite(url, title))
        }
        if (!wasPinned) core.showMessage(core.str(R.string.start_pinned))
    }

    /** Copies the photo [uri] into the app as the start page background; [onDone] runs on the main thread. */
    fun setStartBackgroundFromUri(uri: android.net.Uri, onDone: (com.voluene.monobrowser.browser.BackgroundResult) -> Unit) {
        core.scope.launch { finishBackground(startBackground.importFromUri(core.app, uri), onDone) }
    }

    /** Downloads [url] (http/https, size and time limited) as the start page background. */
    fun setStartBackgroundFromUrl(url: String, onDone: (com.voluene.monobrowser.browser.BackgroundResult) -> Unit) {
        core.scope.launch { finishBackground(startBackground.importFromUrl(url), onDone) }
    }

    private fun finishBackground(result: com.voluene.monobrowser.browser.BackgroundResult, onDone: (com.voluene.monobrowser.browser.BackgroundResult) -> Unit) {
        if (result == com.voluene.monobrowser.browser.BackgroundResult.OK) updateSettings { it.copy(startBackground = System.currentTimeMillis()) }
        onDone(result)
    }

    fun removeStartBackground() {
        updateSettings { it.copy(startBackground = 0) }
        // Removal queues behind a running import (one mutex); the stamp is cleared again once the file is really gone.
        core.scope.launch {
            startBackground.remove()
            updateSettings { it.copy(startBackground = 0) }
        }
    }

    private companion object {
        const val TOP_SITES_WINDOW_MS = 90L * 24 * 60 * 60 * 1000
    }
}
