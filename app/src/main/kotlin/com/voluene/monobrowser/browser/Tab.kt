package com.voluene.monobrowser.browser

import com.voluene.monobrowser.data.WorkspaceOps
import com.voluene.monobrowser.util.UrlUtils

data class Tab(
    val id: Long,
    val title: String = "",
    val url: String = "",
    val isPrivate: Boolean = false,
    /**
     * 0 while loading, 100 when done. The live percentage is in TabManager.loadProgress (it changes many times per
     * page; keeping it out of the tab list keeps the whole screen from recomposing on every step).
     */
    val progress: Int = 100,
    val blockedCount: Int = 0,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    /** Excluded from the sleeping-tab policy. */
    val neverSleep: Boolean = false,
    /** No live WebView: restored lazily when the tab is shown again. */
    val sleeping: Boolean = false,
    /** Workspace the tab belongs to (private tabs too: they live in the workspace they were opened in). */
    val workspaceId: String = WorkspaceOps.MAIN_ID,
    /** "Desktop site": desktop user agent and an overview-sized viewport. */
    val desktopMode: Boolean = false,
    /** The tab a link was opened from: back on a tab without history closes it and returns there. */
    val openerId: Long? = null,
    /** The loaded page looks like an article (reader view is offered in the address bar). */
    val readerAvailable: Boolean = false,
    /** The page's renderer process died while the tab was on screen: it waits for the user's reload. */
    val pageGone: PageGone = PageGone.NONE,
    /** Pinned: listed first in its workspace, not closed by a swipe, never put to sleep. Persisted. */
    val pinned: Boolean = false,
    /** Sound of the tab is muted (until unmuted or the tab closes; not persisted). */
    val muted: Boolean = false,
    /** The page shows although its certificate was rejected (the user chose "Proceed anyway"): the address bar says "Not secure". */
    val certBypassed: Boolean = false,
    /** File name of the [LocalDocument] the tab was opened with (never persisted). */
    val localName: String? = null,
) {
    val isLoading: Boolean get() = progress in 0..99

    /** The address to show or search by: none while the tab is on its file (the WebView's blank / data: one is noise). */
    val pageUrl: String get() = if (showsLocalDocument) "" else url

    /** The one-line stand-in for the address: the file name, else the shortened URL. */
    val shortLabel: String get() = if (showsLocalDocument) localName.orEmpty() else UrlUtils.shortUrlLabel(url)

    /** The local file itself is what the tab is on (it has no address of its own), not a page reached from it. */
    val showsLocalDocument: Boolean
        get() = localName != null && (url.isBlank() || UrlUtils.isAboutBlankUrl(url) || url.startsWith("data:"))
}

/** Why a tab's page is gone (see `TabManager.onRendererGone`). */
enum class PageGone {
    NONE,
    /** The system killed the renderer to free memory. */
    KILLED,
    /** The renderer crashed (a bad page or a WebView bug). */
    CRASHED,
}

/** Find-in-page state of the active tab (1-based [active], 0 when there is no match); [focusEpoch] grows when Ctrl+F is pressed again (the field takes focus and selects its text). */
data class FindState(val query: String = "", val active: Int = 0, val total: Int = 0, val focusEpoch: Int = 0)
