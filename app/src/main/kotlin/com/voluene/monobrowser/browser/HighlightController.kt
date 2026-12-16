package com.voluene.monobrowser.browser

import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.voluene.monobrowser.R
import com.voluene.monobrowser.highlights.Highlight
import com.voluene.monobrowser.highlights.HighlightCapture
import com.voluene.monobrowser.highlights.HighlightData
import com.voluene.monobrowser.highlights.HighlightIds
import com.voluene.monobrowser.highlights.HighlightMarkdown
import com.voluene.monobrowser.highlights.HighlightMessages
import com.voluene.monobrowser.highlights.HighlightOps
import com.voluene.monobrowser.highlights.HighlightScript
import com.voluene.monobrowser.highlights.HighlightUrl
import com.voluene.monobrowser.highlights.PageHighlights
import com.voluene.monobrowser.notes.NotesRepository
import com.voluene.monobrowser.util.StateFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** What the highlights UI shows over a page (one thing at a time). */
sealed interface HighlightUi {
    val tabId: Long

    /** The menu of one highlight (tapped on the page, or picked from the list). */
    data class Menu(override val tabId: Long, val highlightId: String) : HighlightUi

    /** The note editor of one highlight. */
    data class NoteEdit(override val tabId: Long, val highlightId: String) : HighlightUi

    /** "Highlights on this page". */
    data class PageList(override val tabId: Long) : HighlightUi
}

/**
 * Highlights of pages: the "Highlight" / "Highlight + note" entries of the selection menu, drawing and re-finding them in
 * the page ([HighlightScript]), the store (`highlights.json`, [HighlightOps]) and the mirror into one Markdown note per page
 * ([HighlightMarkdown]). Private tabs keep their highlights in memory only ([privateData]): nothing of them reaches the
 * file or the notes, and they start empty (saved highlights are not shown in private tabs). Main thread only.
 */
internal class HighlightController(
    private val core: TabCore,
    private val file: StateFile<HighlightData>,
    private val notes: NotesRepository,
    private val privateLocked: () -> Boolean,
    private val visibleTabIds: () -> Set<Long>,
    /** App-wide serial IO scope (`MonoApp.persistScope`) so mirrors survive ViewModel teardown and drain on exit. */
    private val mirrorScope: CoroutineScope,
) {
    /** Saved highlights (normal tabs). */
    val data: StateFlow<HighlightData> = file.state

    private val _private = MutableStateFlow(HighlightData())

    /** Highlights made in private tabs: memory only, dropped with the last private tab. */
    val privateData: StateFlow<HighlightData> = _private.asStateFlow()

    private val _ui = MutableStateFlow<HighlightUi?>(null)
    val ui: StateFlow<HighlightUi?> = _ui.asStateFlow()

    /** The page key whose highlights the tab's current document shows (the script has them). */
    private val applied = HashMap<Long, String>()

    // --- State and edits ---

    private fun dataFor(isPrivate: Boolean): HighlightData = if (isPrivate) _private.value else file.value

    private fun set(isPrivate: Boolean, next: HighlightData) {
        if (isPrivate) _private.value = next else file.update { next }
    }

    /** The highlights of the page a tab shows (null: none, or not a page that can have any). */
    fun pageOf(tab: Tab): PageHighlights? =
        HighlightUrl.key(tab.url)?.let { HighlightOps.page(dataFor(tab.isPrivate), it) }

    private fun available(tabId: Long): Boolean {
        val tab = core.tab(tabId) ?: return false
        return core.glance.value?.id != tabId && tabId !in core.errorUrls && HighlightUrl.key(tab.url) != null &&
            !PrivateLock.redact(privateLocked(), tab.isPrivate)
    }

    // --- Wiring (per WebView) ---

    /** Adds the selection menu entries and the page's tap bridge to a WebView (not the Glance preview). */
    fun wire(tab: Tab, webView: MonoWebView) {
        if (core.glance.value?.id == tab.id) return
        val id = tab.id
        webView.selectionMenu = SelectionMenu(
            items = {
                if (!available(id)) emptyList()
                else listOf(
                    SelectionMenu.Item(
                        SelectionMenu.ID_HIGHLIGHT, core.str(R.string.highlight_action), ORDER_HIGHLIGHT,
                        showAsAction = android.view.MenuItem.SHOW_AS_ACTION_ALWAYS,
                    ) { finish ->
                        highlightSelection(id, withNote = false, onDone = finish)
                    },
                    SelectionMenu.Item(
                        SelectionMenu.ID_HIGHLIGHT_NOTE, core.str(R.string.highlight_action_note), ORDER_HIGHLIGHT_NOTE,
                    ) { finish ->
                        highlightSelection(id, withNote = true, onDone = finish)
                    },
                )
            },
            // Follow and snapshot the selection as soon as the menu appears, even on pages that had no highlights yet.
            onShown = { runCatching { webView.evaluateJavascript(HighlightScript.SCRIPT + ";window.__monoHl&&window.__monoHl.snap()", null) } },
        )
        if (!WebViewSupport.has(WebViewFeature.WEB_MESSAGE_LISTENER)) return
        runCatching {
            WebViewCompat.addWebMessageListener(webView, HighlightScript.BRIDGE, setOf("*")) { _, message, sourceOrigin, isMainFrame, _ ->
                onTap(id, webView, message.data, isMainFrame, sourceOrigin.toString())
            }
        }
    }

    /**
     * A page reported a tap on a highlight. Accepted from the top frame at the tab's own origin only, for a tab on screen, and
     * only for an id this page really has (pages post anything to the bridge); it only ever opens the highlight's menu.
     */
    private fun onTap(tabId: Long, webView: MonoWebView, message: String?, isMainFrame: Boolean, sourceOrigin: String) {
        if (core.webViews[tabId] !== webView || !isMainFrame || !PageMenuLogic.fromPageOrigin(sourceOrigin, webView.url)) return
        val tab = core.tab(tabId) ?: return
        if (tabId !in visibleTabIds() || PrivateLock.redact(privateLocked(), tab.isPrivate)) return
        val id = HighlightMessages.parseTap(message) ?: return
        if (pageOf(tab)?.highlights?.any { it.id == id } != true) return
        _ui.value = HighlightUi.Menu(tabId, id)
    }

    // --- Page lifecycle ---

    fun onPageFinished(tabId: Long, url: String) = sync(tabId, url, newDocument = true)

    /** A history entry of the same document (single-page apps) or the commit of a navigation. */
    fun onHistoryUpdated(tabId: Long, url: String) = sync(tabId, url, newDocument = false)

    /** Shows the highlights of the page at [url] (re-found from their quotes) or, after a same-document navigation, clears the old ones. */
    private fun sync(tabId: Long, url: String, newDocument: Boolean) {
        val tab = core.tab(tabId) ?: return
        if (core.glance.value?.id == tabId || tabId in core.errorUrls) return
        val webView = core.webViews[tabId] ?: return
        val key = HighlightUrl.key(url)
        val page = key?.let { HighlightOps.page(dataFor(tab.isPrivate), it) }
        val had = applied[tabId]
        if (key == null || page == null || page.highlights.isEmpty()) {
            if (had != null && !newDocument) runCatching { webView.evaluateJavascript(HighlightMessages.applyCall(emptyList()), null) }
            applied.remove(tabId)
            return
        }
        if (!newDocument && had == key) return
        applied[tabId] = key
        runCatching { webView.evaluateJavascript(HighlightScript.SCRIPT + ";" + HighlightMessages.applyCall(page.highlights), null) }
    }

    fun forgetTab(id: Long) {
        applied.remove(id)
        if (_ui.value?.tabId == id) _ui.value = null
    }

    /** The locked / left private tab's highlights UI closes. */
    fun dismissPrivate() {
        val open = _ui.value ?: return
        if (core.tab(open.tabId)?.isPrivate == true) _ui.value = null
    }

    /** The last private tab is gone: so are the highlights made in private tabs. */
    fun clearPrivate() {
        _private.value = HighlightData()
        dismissPrivate()
    }

    // --- Making a highlight ---

    /** "Highlight" / "Highlight + note": the page's current selection becomes a highlight (saved, drawn, mirrored into the note). */
    fun highlightSelection(tabId: Long, withNote: Boolean, onDone: () -> Unit = {}) {
        val tab = core.tab(tabId) ?: return onDone()
        val webView = core.webViews[tabId] ?: return onDone()
        val url = webView.url?.takeIf { it.isNotBlank() } ?: tab.url
        val key = HighlightUrl.key(url)
        if (key == null || !available(tabId)) {
            onDone()
            return core.toast(R.string.highlight_unavailable)
        }
        val id = HighlightIds.newId()
        val call = HighlightScript.SCRIPT + ";window.__monoHl?window.__monoHl.fromSelection(\"$id\"):null"
        runCatching {
            webView.evaluateJavascript(call) { raw ->
                onDone()
                // The page may have moved on while the script ran: the answer belongs to the page it was asked about.
                val now = core.tab(tabId) ?: return@evaluateJavascript
                val nowUrl = webView.url?.takeIf { it.isNotBlank() } ?: now.url
                if (core.webViews[tabId] !== webView || HighlightUrl.key(nowUrl) != key) return@evaluateJavascript
                when (val result = HighlightMessages.parseCapture(raw)) {
                    is HighlightCapture.Failed -> core.toast(failureText(result.reason))
                    is HighlightCapture.Ok -> store(now.copy(url = nowUrl), key, webView, Highlight(id, result.quote, result.prefix, result.suffix, "", System.currentTimeMillis()), withNote)
                }
            }
        }.onFailure {
            onDone()
            core.toast(R.string.highlight_unavailable)
        }
    }

    private fun failureText(reason: HighlightCapture.Reason): Int = when (reason) {
        HighlightCapture.Reason.EMPTY -> R.string.highlight_empty
        HighlightCapture.Reason.TOO_LONG -> R.string.highlight_too_long
        HighlightCapture.Reason.EDITABLE -> R.string.highlight_editable
        HighlightCapture.Reason.UNSUPPORTED -> R.string.highlight_unsupported
        HighlightCapture.Reason.UNKNOWN -> R.string.highlight_unavailable
    }

    private fun store(tab: Tab, key: String, webView: WebView, highlight: Highlight, withNote: Boolean) {
        val isPrivate = tab.isPrivate
        val title = tab.title.ifBlank { com.voluene.monobrowser.util.UrlUtils.shortUrlLabel(tab.url) }
        val (next, result) = HighlightOps.add(dataFor(isPrivate), key, HighlightUrl.clean(tab.url), title, highlight, System.currentTimeMillis())
        if (result != HighlightOps.AddResult.ADDED) {
            // The page already drew it: take it back out.
            runCatching { webView.evaluateJavascript(HighlightMessages.call("remove", highlight.id), null) }
            return if (result == HighlightOps.AddResult.DUPLICATE) core.toast(R.string.highlight_duplicate) else core.toast(R.string.highlight_full, HighlightOps.MAX_PER_PAGE)
        }
        set(isPrivate, next)
        applied[tab.id] = key
        mirror(isPrivate, key)
        if (withNote) _ui.value = HighlightUi.NoteEdit(tab.id, highlight.id)
    }

    // --- Menu actions ---

    fun openList(tabId: Long) {
        if (available(tabId)) _ui.value = HighlightUi.PageList(tabId)
    }

    fun openMenu(tabId: Long, id: String) {
        _ui.value = HighlightUi.Menu(tabId, id)
    }

    fun editNote(tabId: Long, id: String) {
        _ui.value = HighlightUi.NoteEdit(tabId, id)
    }

    fun dismiss() {
        _ui.value = null
    }

    fun remove(tabId: Long, id: String) {
        val tab = core.tab(tabId) ?: return
        val key = HighlightUrl.key(tab.url) ?: return
        val before = HighlightOps.page(dataFor(tab.isPrivate), key) ?: return
        if (before.highlights.none { it.id == id }) return
        set(tab.isPrivate, HighlightOps.remove(dataFor(tab.isPrivate), key, id))
        core.webViews[tabId]?.let { web -> runCatching { web.evaluateJavascript(HighlightMessages.call("remove", id), null) } }
        if (!tab.isPrivate) mirror(false, key, removedFrom = before)
    }

    fun setNote(tabId: Long, id: String, note: String) {
        val tab = core.tab(tabId) ?: return
        val key = HighlightUrl.key(tab.url) ?: return
        val page = HighlightOps.page(dataFor(tab.isPrivate), key) ?: return
        if (page.highlights.none { it.id == id }) return
        val trimmed = note.trim().take(HighlightOps.MAX_NOTE)
        set(tab.isPrivate, HighlightOps.setNote(dataFor(tab.isPrivate), key, id, trimmed, System.currentTimeMillis()))
        core.webViews[tabId]?.let { web -> runCatching { web.evaluateJavascript(HighlightMessages.call("mark", id, (trimmed.isNotEmpty()).toString()), null) } }
        mirror(tab.isPrivate, key)
    }

    /** Scrolls the page to a highlight and flashes it. */
    fun reveal(tabId: Long, id: String) {
        val web = core.webViews[tabId] ?: return core.toast(R.string.highlight_not_found)
        runCatching {
            web.evaluateJavascript(HighlightMessages.call("reveal", id)) { raw -> if (raw != "true") core.toast(R.string.highlight_not_found) }
        }.onFailure { core.toast(R.string.highlight_not_found) }
    }

    /** The note a (non-private) page's highlights are mirrored into, if it exists. */
    fun noteIdOf(tabId: Long): String? {
        val tab = core.tab(tabId)?.takeIf { !it.isPrivate } ?: return null
        return pageOf(tab)?.let(::findNote)
    }

    // --- The Markdown mirror (never for private tabs) ---

    /** Writes the section of the page [key] into its note, or - with [removedFrom], the page's last state - takes it out. */
    private fun mirror(isPrivate: Boolean, key: String, removedFrom: PageHighlights? = null) {
        if (isPrivate) return
        mirrorScope.launch {
            val page = HighlightOps.page(file.value, key)
            if (page == null) {
                removedFrom?.let(::unmirror)
            } else {
                val existing = findNote(page)
                if (existing == null) {
                    val created = notes.create(HighlightMarkdown.newNote(page))
                    file.update { HighlightOps.setNoteId(it, key, created) }
                } else {
                    val text = notes.read(existing)
                    val next = HighlightMarkdown.apply(text, page)
                    if (next != text) notes.save(existing, next)
                    if (page.noteId != existing) file.update { HighlightOps.setNoteId(it, key, existing) }
                }
            }
            // If the ViewModel closed while this mirror ran, NotesRepository's own debounced writer was cancelled: flush now.
            if (!core.scope.isActive) notes.flush()
        }
    }

    /** The page has no highlights left: its section goes; a note that held nothing else goes with it. */
    private fun unmirror(page: PageHighlights) {
        val id = findNote(page) ?: return
        val without = HighlightMarkdown.remove(notes.read(id), page.key)
        if (without.isBlank() || HighlightMarkdown.isScaffold(without, page.url)) notes.delete(id) else notes.save(id, without)
    }

    /** The note that holds this page's section: the remembered one if it still does, else any note with the page's marker. */
    private fun findNote(page: PageHighlights): String? {
        fun owns(id: String) = id.isNotEmpty() && HighlightMarkdown.hasSection(notes.read(id), page.key)
        if (owns(page.noteId)) return page.noteId
        val needle = HighlightMarkdown.beginSearchKey(page.key)
        return notes.notes.value.firstOrNull { it.searchKey.contains(needle) && owns(it.id) }?.id
    }

    private companion object {
        /** Chromium places Copy at 11 and Share at 14; 12 puts "Highlight" right next to Copy on the primary bar. */
        const val ORDER_HIGHLIGHT = 12
        /** Right after Web search (16): stays at the top of overflow (or on the bar on wide screens). */
        const val ORDER_HIGHLIGHT_NOTE = 17
    }
}
