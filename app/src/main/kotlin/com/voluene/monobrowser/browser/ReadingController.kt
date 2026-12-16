package com.voluene.monobrowser.browser

import com.voluene.monobrowser.R
import com.voluene.monobrowser.adblock.HostUtils
import com.voluene.monobrowser.notes.NotesRepository
import com.voluene.monobrowser.reader.Reader
import com.voluene.monobrowser.reader.ReaderArticle
import com.voluene.monobrowser.reader.ReadingList
import com.voluene.monobrowser.util.TrackingParams
import com.voluene.monobrowser.util.TranslateUrl
import com.voluene.monobrowser.util.UrlUtils
import java.util.Locale
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Reading the page differently: reader view articles, "save for offline reading", read aloud (the whole page or the
 * selection, through the process-wide player), translating a page, and "add to note" for a page or a selection.
 * [privateLocked] tells whether private tabs are locked (the player then must not start private articles).
 */
internal class ReadingController(
    private val core: TabCore,
    private val commands: TabCommands,
    private val monoApp: com.voluene.monobrowser.MonoApp,
    private val readingList: ReadingList,
    private val notes: NotesRepository,
    private val privateLocked: () -> Boolean,
) {
    /** Reads the selected text aloud (the article is the selection; a private tab's stays private). */
    fun readAloudSelection(tabId: Long, selection: String) {
        val tab = core.tab(tabId) ?: return
        val blocks = PageMenuLogic.paragraphs(selection).map { com.voluene.monobrowser.reader.ReaderBlock(com.voluene.monobrowser.reader.BlockKind.PARAGRAPH, it) }
        if (blocks.isEmpty()) return
        val article = ReaderArticle(
            title = tab.title.ifBlank { UrlUtils.shortUrlLabel(tab.url) }, site = HostUtils.hostOfUrl(tab.url).orEmpty().removePrefix("www."),
            byline = "", url = tab.url, blocks = blocks,
        )
        readAloud(tab, article, 0)
        core.showMessage(core.str(R.string.read_aloud_started), core.str(R.string.read_aloud_stop)) { monoApp.readAloud.stop() }
    }

    /** Appends the selected text, with its page, to the most recent note (never from a private tab). */
    fun addSelectionToNote(tabId: Long, selection: String): Boolean {
        val tab = core.tab(tabId) ?: return false
        val url = core.errorUrls[tabId] ?: tab.url
        if (tab.isPrivate || !UrlUtils.isHttpUrl(url)) return false
        val titleText = tab.title
        core.scope.launch {
            val id = notes.appendQuoteAsync(selection, titleText, url)
            val title = notes.titleOf(id).ifBlank { core.str(R.string.notes_untitled) }
            core.toast(R.string.notes_page_added, title)
        }
        return true
    }

    /** Extracts the active page's text; [onResult] gets null when the page is not an article (main thread). */
    fun extractArticle(tabId: Long, onResult: (ReaderArticle?) -> Unit) {
        val webView = core.webViews[tabId]
        val tab = core.tab(tabId)
        if (webView == null || tab == null || !UrlUtils.isHttpUrl(tab.url) || tabId in core.errorUrls) {
            onResult(null)
            return
        }
        webView.evaluateJavascript(Reader.SCRIPT) { raw -> onResult(Reader.parse(raw)) }
    }

    /**
     * The text of the page as an article (main thread): what reader view would show, else the page's visible text. Null
     * (also for a tab that shows no http(s) page) when there is none. Read aloud and the on-device AI both start here.
     */
    fun extractPageText(tabId: Long, onResult: (ReaderArticle?) -> Unit) {
        val webView = core.webViews[tabId]
        val tab = core.tab(tabId)
        if (webView == null || tab == null || !UrlUtils.isHttpUrl(tab.url) || tabId in core.errorUrls) return onResult(null)
        runCatching {
            webView.evaluateJavascript(Reader.SCRIPT) { raw ->
                val article = Reader.parse(raw)
                if (article != null) return@evaluateJavascript onResult(article)
                if (core.webViews[tabId] !== webView) return@evaluateJavascript onResult(null)
                webView.evaluateJavascript(Reader.TEXT_SCRIPT) { text -> onResult(Reader.parseAny(text)) }
            }
        }.onFailure { onResult(null) }
    }

    /**
     * Read aloud for any page (menu): the article reader view would show, else the page's visible text, through the
     * read-aloud player (media notification, lock screen, Now Bar). A private page's title never reaches the notification.
     */
    fun readAloudPage(tabId: Long) {
        val webView = core.webViews[tabId]
        val tab = core.tab(tabId)
        if (webView == null || tab == null || !UrlUtils.isHttpUrl(tab.url) || tabId in core.errorUrls) return core.toast(R.string.read_aloud_unavailable)
        extractPageText(tabId) { article ->
            val liveTab = core.tab(tabId) ?: return@extractPageText
            if (article == null) return@extractPageText core.toast(R.string.read_aloud_unavailable)
            readAloud(liveTab, article, 0)
            core.showMessage(core.str(R.string.read_aloud_started), core.str(R.string.read_aloud_stop)) { monoApp.readAloud.stop() }
        }
    }

    /**
     * Every read-aloud start (menu, reader view, summary): an article of a live private tab is marked private (title and
     * site never reach the media notification, lock screen, Now Bar or watch; it does not play while private tabs are
     * locked). [tab] null = a saved (offline) article, which is not private and is not tied to any tab.
     */
    fun readAloud(tab: Tab?, article: ReaderArticle, from: Int) {
        val player = monoApp.readAloud
        player.privateLocked = privateLocked()
        player.play(article, from, private = tab?.isPrivate == true, tabId = tab?.id)
    }

    /** Stops read-aloud when the tab whose page / selection / summary is being read closes; its pending save goes too. */
    fun onTabClosing(tabId: Long) {
        cancelPendingCopy(tabId)
        monoApp.readAloudIfStarted?.stopIfTab(tabId)
    }

    /** "Save for offline reading" without opening reader view. */
    fun saveForLater(tabId: Long, onShowList: () -> Unit) {
        // Private tabs never write to disk.
        if (core.tab(tabId)?.isPrivate != false) return
        extractArticle(tabId) { article ->
            if (article == null) {
                core.toast(R.string.reader_unavailable)
            } else {
                readingList.save(article)
                core.showMessage(core.str(R.string.reading_saved), core.str(R.string.message_view), onShowList)
            }
        }
    }

    /**
     * "Save for offline": writes the tab's page as a web archive and attaches it to its reading list entry ([entryUrl],
     * else the page's own), adding the entry when there is none. Never for a private tab, an error page or a file. An
     * entry removed after [since] (when the save was asked for) stays removed.
     */
    fun saveOffline(tabId: Long, entryUrl: String? = null, since: Long = readingList.removalMark(), onShowList: () -> Unit) {
        val tab = core.tab(tabId) ?: return
        if (tab.isPrivate) return
        val webView = core.webViews[tabId]
        val pageUrl = tab.url
        if (webView == null || !UrlUtils.isHttpUrl(pageUrl) || tabId in core.errorUrls) return core.toast(R.string.offline_failed)
        webView.evaluateJavascript(Reader.SCRIPT) { raw ->
            // The page moved on while it was read: what would be written is not the page that was asked for.
            if (core.webViews[tabId] !== webView || core.tab(tabId)?.url != pageUrl) return@evaluateJavascript core.toast(R.string.offline_failed)
            val article = Reader.parse(raw)
            val url = entryUrl ?: article?.url?.takeIf(UrlUtils::isHttpUrl) ?: pageUrl
            val entry = article?.copy(url = url) ?: ReaderArticle(
                title = tab.title.ifBlank { UrlUtils.shortUrlLabel(url) }, site = HostUtils.hostOfUrl(url).orEmpty().removePrefix("www."),
                byline = "", url = url, blocks = emptyList(),
            )
            val part = readingList.newCopyFile(url) ?: return@evaluateJavascript core.toast(R.string.offline_failed)
            webView.saveWebArchive(part.absolutePath, false) { written ->
                core.scope.launch {
                    if (written != null && readingList.commitCopy(entry, part, since)) {
                        core.showMessage(core.str(R.string.offline_saved), core.str(R.string.message_view), onShowList)
                    } else {
                        part.delete()
                        // The user deleted the entry meanwhile: nothing failed.
                        if (!readingList.removedSince(url, since)) core.toast(R.string.offline_failed)
                    }
                }
            }
        }
    }

    /** A tab opened to save a list entry's page: tab id -> the entry and what "View" does. */
    private class PendingCopy(val entryUrl: String, val since: Long, val onShowList: () -> Unit)
    private val pendingCopies = HashMap<Long, PendingCopy>()

    /** Saves [entryUrl]'s page from [tabId], which is loading it, once it has loaded. */
    fun saveOfflineWhenLoaded(tabId: Long, entryUrl: String, onShowList: () -> Unit) {
        pendingCopies[tabId] = PendingCopy(entryUrl, readingList.removalMark(), onShowList)
    }

    /** The user took the tab somewhere else, or the load failed: nothing is saved from it. */
    fun cancelPendingCopy(tabId: Long) {
        pendingCopies.remove(tabId)
    }

    /** The server answered the page with an error: its "not found" page must not become the saved copy. */
    fun onHttpError(tabId: Long) {
        if (pendingCopies.remove(tabId) != null) core.toast(R.string.offline_failed)
    }

    fun onPageFinished(tabId: Long, url: String) {
        val pending = pendingCopies[tabId] ?: return
        if (tabId in core.errorUrls) return cancelPendingCopy(tabId)
        if (!UrlUtils.isHttpUrl(url)) {
            // A blank page may come before the real one; anything else is where the tab ended up.
            if (!UrlUtils.isAboutBlankUrl(url)) {
                cancelPendingCopy(tabId)
                core.toast(R.string.offline_failed)
            }
            return
        }
        // A moment for late content; a redirect in between is followed by its own "finished", which starts over.
        core.mainHandler.postDelayed({
            val tab = core.tab(tabId)
            if (pendingCopies[tabId] !== pending || tab == null || tab.url != url || tab.isLoading) return@postDelayed
            pendingCopies.remove(tabId)
            // Redirected elsewhere (a login wall, "not found"): not the entry's page.
            if (!SamePage.matches(clean(url), clean(pending.entryUrl))) core.toast(R.string.offline_failed)
            else saveOffline(tabId, pending.entryUrl, pending.since, pending.onShowList)
        }, COPY_SETTLE_MS)
    }

    /** Tracking parameters may be gone from the loaded address (the "strip tracking" setting). */
    private fun clean(url: String): String = if (core.settings.stripTracking) TrackingParams.clean(url) else url

    /** Opens the page through Google Translate, into the phone's language. */
    fun translatePage(tabId: Long) {
        val tab = core.tab(tabId) ?: return
        val url = core.errorUrls[tabId] ?: tab.url
        if (!UrlUtils.isHttpUrl(url)) return
        commands.navigate(tabId, TranslateUrl.of(url, Locale.getDefault().language))
    }

    /** Asks the page whether it is an article (a few microseconds of JS); the address bar then offers reader view. */
    fun probeReader(tabId: Long, url: String) {
        if (!UrlUtils.isHttpUrl(url) || tabId in core.errorUrls) return
        val webView = core.webViews[tabId] ?: return
        runCatching {
            webView.evaluateJavascript(Reader.PROBE_SCRIPT) { result ->
                val available = result == "true"
                if (core.tab(tabId)?.let { it.url == url && it.readerAvailable != available } == true) core.update(tabId) { it.copy(readerAvailable = available) }
            }
        }
    }

    /** Appends the page (title + URL) to the most recent note; returns false for pages that must not be saved. */
    fun addPageToNote(tabId: Long): Boolean {
        val tab = core.tab(tabId) ?: return false
        val url = core.errorUrls[tabId] ?: tab.url
        if (tab.isPrivate || !UrlUtils.isHttpUrl(url)) return false
        val titleText = tab.title
        core.scope.launch {
            val id = notes.appendPageAsync(titleText, url)
            val title = notes.titleOf(id).ifBlank { core.str(R.string.notes_untitled) }
            core.toast(R.string.notes_page_added, title)
        }
        return true
    }

    private companion object {
        const val COPY_SETTLE_MS = 1_500L
    }
}
