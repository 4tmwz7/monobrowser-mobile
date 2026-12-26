package com.voluene.monobrowser.browser

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.webkit.WebViewFeature
import com.voluene.monobrowser.R
import com.voluene.monobrowser.adblock.HostUtils
import com.voluene.monobrowser.adblock.RustAdBlocker
import com.voluene.monobrowser.data.BookmarkCodec
import com.voluene.monobrowser.data.BookmarkData
import com.voluene.monobrowser.data.BookmarkOps
import com.voluene.monobrowser.data.BookmarksIo
import com.voluene.monobrowser.data.ImportResult
import android.content.ClipData
import android.content.ClipboardManager
import com.voluene.monobrowser.data.Workspace
import com.voluene.monobrowser.data.WorkspaceOps
import com.voluene.monobrowser.notes.NotesRepository
import com.voluene.monobrowser.notes.NotesStore
import com.voluene.monobrowser.settings.AppSettings
import com.voluene.monobrowser.settings.SettingsCodec
import com.voluene.monobrowser.settings.SiteTheme
import com.voluene.monobrowser.settings.SiteThemes
import com.voluene.monobrowser.settings.StartupMode
import com.voluene.monobrowser.util.StateFile
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.receiveAsFlow
import java.io.File
import com.voluene.monobrowser.data.ArchivedTab
import com.voluene.monobrowser.data.ClosedTab
import com.voluene.monobrowser.data.HistoryDb
import com.voluene.monobrowser.data.HistoryEntry
import com.voluene.monobrowser.data.TopSite
import com.voluene.monobrowser.data.TopSites
import com.voluene.monobrowser.reader.Reader
import com.voluene.monobrowser.reader.ReaderArticle
import com.voluene.monobrowser.reader.ReadingList
import com.voluene.monobrowser.data.PersistedTab
import com.voluene.monobrowser.data.SessionCodec
import com.voluene.monobrowser.data.SessionData
import com.voluene.monobrowser.data.SessionStore
import com.voluene.monobrowser.download.DownloadRepository
import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import com.voluene.monobrowser.adblock.Adblock
import com.voluene.monobrowser.util.UrlUtils
import com.voluene.monobrowser.util.TrackingParams
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The WebView profile of private tabs (deleted when the private session ends). */
const val PRIVATE_PROFILE_NAME = "private"

/**
 * Tab list + live WebViews. At most [SleepPolicy.DEFAULT_MAX_LIVE] WebViews exist at once: the least recently
 * used inactive tabs are saved to disk and destroyed ("sleeping") and rebuilt when shown again.
 * Normal tabs are persisted (`session.json` + a WebView state blob per tab); private tabs never touch disk.
 */
class TabManager(app: Application) : AndroidViewModel(app), TabEvents, TabUi, com.voluene.monobrowser.media.WebMediaControl {
    private val monoApp = app as com.voluene.monobrowser.MonoApp

    /** User preferences (`settings.json`); reuses pre-33 LocaleHelper or 33+ startup IO preload to avoid main-thread disk IO. */
    private val settingsFile = StateFile(
        File(app.filesDir, "settings.json"), AppSettings(), SettingsCodec::decode, SettingsCodec::encode, viewModelScope,
        preloaded = com.voluene.monobrowser.util.LocaleHelper.consumePreloadedSettings() ?: monoApp.consumePreloadedSettings(),
        writeScope = monoApp.sessionScope,
    )
    val settings: StateFlow<AppSettings> = settingsFile.state

    /** State shared with the collaborators (tab list, live WebViews, messages); the aliases below keep this file short. */
    private val core = TabCore(app, viewModelScope, settingsFile)
    private val _tabs get() = core.tabs
    private val _activeTabId get() = core.activeTabId
    private val _glance get() = core.glance
    private val _workspaces get() = core.workspaces
    private val _currentWorkspaceId get() = core.currentWorkspaceId
    private val webViews get() = core.webViews
    private val errorUrls get() = core.errorUrls
    private val mainHandler get() = core.mainHandler

    /** What the collaborators call back on this facade. */
    private val commands = object : TabCommands {
        override fun navigate(id: Long, input: String) = this@TabManager.navigate(id, input)
        override fun loadMain(id: Long, url: String) = this@TabManager.loadMain(id, url)
        override fun loadMain(id: Long, webView: WebView, url: String, headers: Map<String, String>) = this@TabManager.loadMain(id, webView, url, headers)
        override fun reload(id: Long) = this@TabManager.reload(id)
        override fun goBack(id: Long) = this@TabManager.goBack(id)
        override fun closeTab(id: Long) = this@TabManager.closeTab(id)
        override fun switchTo(id: Long) = this@TabManager.switchTo(id)
        override fun backTarget(tab: Tab): Long? = this@TabManager.backTarget(tab)
        override fun leaveWarningPage(id: Long) = this@TabManager.leaveWarningPage(id)
    }

    /** Bookmarks and folders (`bookmarks.json`). */
    private val bookmarkFile = StateFile(
        File(app.filesDir, "bookmarks.json"), BookmarkData(), BookmarkCodec::decode, BookmarkCodec::encode, viewModelScope,
        loadInBackground = true, // can be large after an import; the first frame does not need it
        writeScope = monoApp.sessionScope,
    )
    val bookmarks: StateFlow<BookmarkData> = bookmarkFile.state

    /** Reader-view articles saved for offline reading (`reading/<id>.json`). */
    val readingList = ReadingList(File(app.filesDir, "reading"), viewModelScope)

    /** Markdown notes (`notes/<id>.md`). */
    val notes = NotesRepository(NotesStore(File(app.filesDir, "notes")), viewModelScope, loadInBackground = true)

    // adblock: adblock-rust engine (falls back to allow-all until ready)
    val adBlocker: RustAdBlocker = Adblock.get(app, settingsFile.value.wifiOnlyListUpdates, settingsFile.value.adblockEnabled, settingsFile.value.customFilterLists)

    /** Per-site page theme overrides (`adblock/site-themes.json`, next to the adblock exceptions). */
    val siteThemes = SiteThemes(File(File(app.filesDir, "adblock"), "site-themes.json"), scope = monoApp.persistScope, loadInBackground = true)

    /** Page colour scheme and desktop-site mode (see [PageAppearance]). */
    private val appearance = PageAppearance(core, siteThemes)

    /** HTTPS-Only, certificate warnings, error pages (see [LoadGuard]). */
    private val loadGuard = LoadGuard(core, commands, appearance)

    val history: HistoryDb = monoApp.historyDb

    /** Blocked-request counters of normal tabs (process-wide, `block-stats.json`): today and total. */
    val blockStats: com.voluene.monobrowser.adblock.BlockStats get() = monoApp.blockStats

    /** "Reset statistics" in Settings. */
    fun resetBlockStats() {
        monoApp.blockStats.reset()
        toast(R.string.settings_reset_stats_done) // the message bar would sit under the opaque Settings screen
    }


    /** Per-site zoom (`site-zoom.json`, text size and page zoom; see [ZoomController]). */
    private val zoomControl = ZoomController(core) { transform -> updateSettings(transform) }
    val siteZoom: StateFlow<com.voluene.monobrowser.settings.SiteZoomData> = zoomControl.siteZoom


    /** Tabs whose page plays sound right now (the tab switcher's speaker icon); separate from the tab list (changes often). */
    val audibleTabs: StateFlow<Set<Long>> get() = media.audible
    /** The start page's own copy of the chosen background image. */
    val startBackground = com.voluene.monobrowser.browser.StartBackgroundStore(File(app.filesDir, com.voluene.monobrowser.settings.StartBackground.FILE_NAME), File(app.cacheDir, "background-import"))
    /** Site icons for the start page tiles (`files/favicons`; never filled from private tabs). */
    val favicons = com.voluene.monobrowser.browser.FaviconStore(File(app.filesDir, "favicons"))
    /** Browsing history and the start page's site icons (see [HistoryRecorder]). */
    private val historyRecorder = HistoryRecorder(core, history, favicons, monoApp.persistScope)
    /** Sharper site icons than the WebView reports (see [FaviconFetcher]). */
    private val faviconFetcher by lazy { FaviconFetcher(core, favicons, adBlocker) }
    val historyRevision: StateFlow<Int> get() = historyRecorder.revision
    private val startPage = StartPageController(core, history, startBackground) { transform -> updateSettings(transform) }
    val downloads = DownloadRepository(app)
    private val downloadControl = DownloadController(core, downloads)
    /** Process-wide self-updater (see [com.voluene.monobrowser.update.UpdateManager]); lazy so frame 1 never initializes it. */
    val updater get() = monoApp.updater
    private val sessionStore = SessionStore(app.filesDir)
    /** The app-wide background lane for tab state blobs (ordered, outlives this ViewModel): writes, reads, prune. */
    private val persist = monoApp.persistScope

    // Memory budget of this device (old 32-bit / low-RAM phones get fewer live WebViews and smaller previews).
    private val lowRamDevice = (app.getSystemService(android.content.Context.ACTIVITY_SERVICE) as? android.app.ActivityManager)?.isLowRamDevice == true
    private val maxHeapMb = Runtime.getRuntime().maxMemory() shr 20
    private val maxLive = MemoryBudget.maxLiveWebViews(lowRamDevice, maxHeapMb, android.os.Process.is64Bit())
    private val memoryConstrained = MemoryBudget.constrained(lowRamDevice, maxHeapMb)

    /** Page previews of the tab grid and the page swipe (see [PreviewCache]). */
    private val previewCache = PreviewCache(core, memoryConstrained, persist)
    val thumbnails: StateFlow<Map<Long, ImageBitmap>> get() = previewCache.thumbnails
    val previews: StateFlow<Map<Long, ImageBitmap>> get() = previewCache.previews

    /**
     * Tab whose previews the running bar swipe keeps alive (the neighbour sliding in); null when no swipe runs.
     * Set by the UI while the swipe's page layer shows the neighbour. Main thread only.
     */
    var protectedPreviewId: Long? by previewCache::protectedPreviewId

    /** Set by the UI: a full-screen overlay covers the page, so it cannot be copied from the screen. */
    var overlayOpen: Boolean by previewCache::overlayOpen

    /** Copies the tab's page as it is on screen and then runs [then] (see [PreviewCache.capture]). */
    fun captureThumbnail(id: Long, then: () -> Unit = {}) =
        previewCache.capture(id, privateFloating = media.floating.value?.let(core::isPrivate) == true, then = then)

    /** The Activity currently on screen (file chooser, runtime permissions); null while there is none. */
    var host: ActivityHost? by core::host

    private var nextId = 1L
    private var lastNormalActive = 0L

    /** Tabs in the order they were used, the latest first (see [TabMru]); "the tab used before" is read from it. */
    private val _usedOrder = MutableStateFlow<List<Long>>(emptyList())
    val usedOrder: StateFlow<List<Long>> = _usedOrder.asStateFlow()

    /** The tab of the current workspace used before the active one (like Alt+Tab), or null when there is none. */
    fun previousUsedTab(): Tab? {
        val workspace = _currentWorkspaceId.value
        val id = TabMru.previous(_usedOrder.value, _activeTabId.value) { candidate ->
            _tabs.value.any { it.id == candidate && it.workspaceId == workspace }
        } ?: return null
        return _tabs.value.firstOrNull { it.id == id }
    }

    /** Switches to [previousUsedTab]; asking again comes back (the switch touches the new tab). False when there is nothing to switch to. */
    fun switchToPreviousUsed(): Boolean {
        val target = previousUsedTab() ?: return false
        switchTo(target.id)
        return true
    }
    private val barScroll = BarScrollTracker()

    /** The bar floats over the page (it takes no room), at the top edge when [floatingBarAtTop]. Set by the screen. */
    @Volatile var floatingBar = false
    @Volatile var floatingBarAtTop = false

    private val _pageReserve = MutableStateFlow(false)
    /** The page is at the edge the floating bar lies on: it gets the pill's room back (see [PageEndReserve]). */
    val pageReserve: StateFlow<Boolean> = _pageReserve.asStateFlow()
    /** The decision per tab, so switching tabs does not resize the page twice. */
    private val reservedTabs = HashMap<Long, Boolean>()

    private val _stripColors = MutableStateFlow<Map<Long, Int>>(emptyMap())
    /** Page background (ARGB) per tab, painted in that room; absent = unknown. Memory only (see [PageColor.strip]). */
    val stripColors: StateFlow<Map<Long, Int>> = _stripColors.asStateFlow()

    /** Reads the colour of the tab's page for the strip beside the floating bar. */
    fun samplePageStrip(tabId: Long = _activeTabId.value) {
        if (!floatingBar) return
        val webView = webViews[tabId] ?: return
        val tab = tab(tabId) ?: return
        val dark = appearance.isPageDark(tab.isPrivate, errorUrls[tabId] ?: tab.url)
        val darkening = pageDarkened(tabId)
        val canvas = if (dark) PageAppearance.PAGE_BACKGROUND_DARK else PageAppearance.PAGE_BACKGROUND_LIGHT
        runCatching {
            webView.evaluateJavascript(PageColor.STRIP_SCRIPT) { raw ->
                if (webViews[tabId] !== webView) return@evaluateJavascript
                val colour = PageColor.strip(raw, canvas, darkening)
                _stripColors.update { if (colour == null) it - tabId else it + (tabId to colour) }
            }
        }
    }

    val tabs: StateFlow<List<Tab>> = core.tabs.asStateFlow()
    val activeTabId: StateFlow<Long> = core.activeTabId.asStateFlow()
    val workspaces: StateFlow<List<Workspace>> = core.workspaces.asStateFlow()
    val currentWorkspaceId: StateFlow<String> = core.currentWorkspaceId.asStateFlow()

    /** Last active tab per workspace (restored when switching back to it). */
    private val activeByWorkspace = HashMap<String, Long>()

    // --- Media, floating video window, picture in picture, full screen (see MediaController) ---

    private val media: MediaController = MediaController(
        core, commands, monoApp, { privateSession.locked.value },
        object : MediaHost {
            override val visibleTabIds: Set<Long> get() = this@TabManager.visibleTabIds
            override fun activate(id: Long) { this@TabManager.activate(id) }
            override fun openCopyOf(tab: Tab): Long = newTab(isPrivate = tab.isPrivate, url = tab.url, workspaceId = tab.workspaceId, openerId = tab.id)
            override fun endSplitOf(tab: Tab) {
                if (splitControl.contains(tab.workspaceId, tab.id)) splitControl.end(tab.workspaceId)
            }
            override fun onPictureInPictureChanged(active: Boolean) { privateSession.pipClock(active) }
        },
    )

    // --- Split view (see SplitController): two tabs side by side (wide windows) ---

    private val splitControl: SplitController = SplitController(core, commands, object : SplitHost {
        override val floatingTabId: Long? get() = media.floating.value
        override fun sync(change: () -> Unit) = withVisibilitySync(change)
        override fun activate(id: Long) { this@TabManager.activate(id) }
        override fun showBar() = this@TabManager.showBar()
        override fun schedulePersist() = this@TabManager.schedulePersist()
        override fun newBlankTab(isPrivate: Boolean, workspaceId: String): Long =
            newTab(isPrivate = isPrivate, background = true, workspaceId = workspaceId, blank = true)
        override fun newLinkTab(url: String, isPrivate: Boolean, workspaceId: String): Long =
            newTab(isPrivate = isPrivate, url = url, background = true, workspaceId = workspaceId).also { markActivation(it) }
        override fun expandFloating() = this@TabManager.expandFloating()
        override fun keepVisibleAlive() {
            val now = SystemClock.elapsedRealtime()
            visibleTabIds.forEach { pool.lastUsed[it] = now }
            pool.enforceSleepPolicy()
        }
        override fun requestPalette() { _paletteRequests.trySend(Unit) }
    })

    /** The split of the current workspace (null = none). Shown only while the window allows it ([splitAllowed]). */
    val split: StateFlow<SplitPair?> get() = splitControl.split

    /** The window can draw two panes (see [SplitController.allowed]). Set by the screen. */
    val splitAllowed: StateFlow<Boolean> get() = splitControl.allowed

    /** The tabs on screen: the active one and, while a split is shown, the other pane's (never put to sleep or paused). */
    val visibleTabIds: Set<Long> get() = splitControl.visibleTabIds

    /** The quick link preview (bottom sheet); its WebView lives in [webViews] under the same id, but not in [_tabs]. */
    val glance: StateFlow<Tab?> = core.glance.asStateFlow()

    // --- Private lock and window protection (see PrivateSession) ---

    private val privateSession: PrivateSession = PrivateSession(
        core, monoApp,
        object : PrivateHost {
            override val visibleTabIds: Set<Long> get() = this@TabManager.visibleTabIds
            override val floatingTabId: Long? get() = media.floating.value
            override val mediaTabId: Long? get() = media.state.value?.tabId
            override fun pauseMedia(tabId: Long) = media.pause(tabId)
        },
        settingsFile.state, media.floating, splitControl.split, splitControl.allowed,
    )

    /** Private tabs are locked (biometrics / screen lock needed, see [PrivateLock]); the lock pane covers a private tab. */
    val privateLocked: StateFlow<Boolean> get() = privateSession.locked

    fun setPrivateSurface(shown: Boolean) = privateSession.setSurface(shown)

    /** The window must be FLAG_SECURE (a private page or private tabs are on screen and the setting is on). */
    val privateOnScreen: StateFlow<Boolean> get() = privateSession.secureWindow

    /** The lock pane is on screen (set by the browser screen): keys never reach the page below it. */
    val lockPaneShown: Boolean get() = privateSession.lockPaneShown

    fun onLockPaneShown(shown: Boolean) = privateSession.onLockPaneShown(shown)

    /** A full-screen overlay or video is over the pages (set by the browser screen): no page takes a drop meanwhile. */
    fun setPagesCovered(covered: Boolean) = privateSession.setPagesCovered(covered)

    /** Android 8-9 reported a screen lock but gave no screen to confirm it: the pane explains and offers the settings. */
    val privateLockNoCredential: StateFlow<Boolean> get() = privateSession.noCredential

    fun onNoScreenLockConfirm() = privateSession.onNoScreenLockConfirm()

    /** Asks for biometrics / the screen lock and unlocks private tabs on success. */
    fun unlockPrivate() = privateSession.unlock()

    /** The Activity went away with a prompt up: no answer will come, a new prompt must be possible. */
    fun onAuthenticationAbandoned() = privateSession.onAuthenticationAbandoned()

    /** The user leaves the lock pane for normal tabs: the last active normal tab of the workspace, else a new tab. */
    fun leaveLockedPrivate() {
        // A split with a private pane ends (the lock would keep covering the window): its normal tab stays, alone.
        val inSplit = split.value?.let { pair -> listOf(pair.leftId, pair.rightId).mapNotNull { tab(it) } }.orEmpty()
        if (inSplit.any { it.isPrivate }) splitControl.close()
        val normal = inSplit.firstOrNull { !it.isPrivate }
            ?: WorkspaceTabs.inWorkspace(_tabs.value, _currentWorkspaceId.value).lastOrNull { !it.isPrivate }
            ?: _tabs.value.lastOrNull { !it.isPrivate }
        // A private video floating over normal tabs goes too (it would keep the lock on screen).
        media.floating.value?.let { id -> if (tab(id)?.isPrivate == true) closeFloating() }
        // The normal tab may belong to another workspace whose split has a private pane: it would bring the lock back.
        normal?.let { n ->
            val pair = splitControl.pairOf(n.workspaceId)
            if (pair != null && listOf(pair.leftId, pair.rightId).any { tab(it)?.isPrivate == true }) splitControl.end(n.workspaceId)
        }
        if (normal != null) activate(normal.id) else newTab()
    }

    /**
     * The private tab's UI kept here closes (the screen applies [PrivateLock.dismissPrivateScoped] and closes its own
     * part): a private link menu, a private Glance, the find bar of the private tab that was left or locked.
     */
    fun dismissPrivateScoped() {
        pageMenus.dismissPrivate()
        highlightControl.dismissPrivate()
        ai.dismissPrivate()
        if (_glance.value?.isPrivate == true) closeGlance()
        if (tab(_activeTabId.value)?.isPrivate == true) closeFind()
    }

    // --- Highlights -> notes (see HighlightController) ---

    /** Highlights of pages (`highlights.json`; private tabs' highlights are memory-only inside the controller). */
    private val highlightFile = StateFile(
        File(app.filesDir, "highlights.json"), com.voluene.monobrowser.highlights.HighlightData(),
        com.voluene.monobrowser.highlights.HighlightCodec::decode, com.voluene.monobrowser.highlights.HighlightCodec::encode, viewModelScope,
        loadInBackground = true, writeScope = monoApp.sessionScope,
    )
    private val highlightControl = HighlightController(core, highlightFile, notes, { privateSession.locked.value }, { visibleTabIds }, monoApp.persistScope)
    val highlightUi: StateFlow<HighlightUi?> = highlightControl.ui
    val highlights: StateFlow<com.voluene.monobrowser.highlights.HighlightData> = highlightControl.data
    val privateHighlights: StateFlow<com.voluene.monobrowser.highlights.HighlightData> = highlightControl.privateData

    // --- Remove element (see ElementPickerController) ---

    private val elementPicker = ElementPickerController(core, adBlocker)
    val elementPickerUi: StateFlow<ElementPickerUi?> = elementPicker.ui

    /** Changes whenever a removed-element rule is added or taken back (site information reloads its list). */
    val removedElementsVersion: StateFlow<Int> = elementPicker.rulesVersion

    /** The WebView can run the picker (a message listener and document-start scripts). */
    val elementPickerSupported: Boolean get() = elementPicker.supported
    fun startElementPicker(tabId: Long) = elementPicker.start(tabId)
    fun cancelElementPicker() = elementPicker.cancel()
    fun elementPickerWider() = elementPicker.wider()
    fun elementPickerNarrower() = elementPicker.narrower()
    fun elementPickerPreview() = elementPicker.togglePreview()
    fun elementPickerRemove() = elementPicker.remove()

    /** The elements the user removed on the site of [pageHost] (their rules in "My rules"). */
    suspend fun removedElements(pageHost: String?): List<com.voluene.monobrowser.elementpicker.RemovedElement> = elementPicker.removedFor(pageHost)

    fun restoreElement(tabId: Long, element: com.voluene.monobrowser.elementpicker.RemovedElement) = elementPicker.restore(tabId, element)

    fun highlightSelection(tabId: Long, withNote: Boolean = false) = highlightControl.highlightSelection(tabId, withNote)
    fun openHighlightList(tabId: Long) = highlightControl.openList(tabId)
    fun openHighlightMenu(tabId: Long, id: String) = highlightControl.openMenu(tabId, id)
    fun editHighlightNote(tabId: Long, id: String) = highlightControl.editNote(tabId, id)
    fun setHighlightNote(tabId: Long, id: String, note: String) = highlightControl.setNote(tabId, id, note)
    fun removeHighlight(tabId: Long, id: String) = highlightControl.remove(tabId, id)
    fun revealHighlight(tabId: Long, id: String) = highlightControl.reveal(tabId, id)
    fun dismissHighlightUi() = highlightControl.dismiss()

    /** The note the highlights of a (non-private) tab's page are mirrored into, if there is one. */
    fun highlightNoteId(tabId: Long): String? = highlightControl.noteIdOf(tabId)

    // --- Link, image and page menus (see PageMenuController) ---

    private val pageMenus: PageMenuController = PageMenuController(
        core, { privateSession.locked.value }, { visibleTabIds },
        object : PageMenuHost {
            override fun openLink(url: String, sourceTabId: Long, background: Boolean) =
                this@TabManager.openLink(url, sourceTabId, background, forcePrivate = false)
            override fun openGlance(url: String, sourceTabId: Long) = this@TabManager.openGlance(url, sourceTabId)
        },
    )
    val linkMenu: StateFlow<LinkMenuState?> get() = pageMenus.linkMenu

    /** The right-click menu of a page (empty area / selected text); the link and image menus are [linkMenu]. */
    val pageMenu: StateFlow<PageMenuState?> get() = pageMenus.pageMenu
    fun dismissPageMenu() = pageMenus.dismissPageMenu()
    fun dismissLinkMenu() = pageMenus.dismissLinkMenu()
    fun onLinkLongPress(tabId: Long, url: String?, at: Pair<Int, Int>? = null) = pageMenus.onLinkLongPress(tabId, url, at)

    /** The window can draw pop-up menus at the pointer (set by the screen); without it no page menu exists. */
    fun setPointerMenusAllowed(allowed: Boolean) = pageMenus.setPointerMenusAllowed(allowed)

    private val _recentlyClosed = MutableStateFlow<List<ClosedTab>>(emptyList())
    val recentlyClosed: StateFlow<List<ClosedTab>> = _recentlyClosed.asStateFlow()

    // --- Archive of inactive tabs (see TabArchive; stored in session.json with the tabs) ---

    private val _archivedTabs = MutableStateFlow<List<ArchivedTab>>(emptyList())
    val archivedTabs: StateFlow<List<ArchivedTab>> = _archivedTabs.asStateFlow()

    /** When each tab was last on screen (wall clock); a tab without an entry counts from now. */
    private val lastActiveAt = HashMap<Long, Long>()

    private fun touchTabs(ids: Collection<Long>, now: Long = System.currentTimeMillis()) {
        ids.forEach { lastActiveAt[it] = now }
    }

    /**
     * Moves the tabs that were not opened for longer than the setting says into the archive (when the app comes back to
     * the front; at start the saved tabs are sorted out before they are even listed).
     */
    private fun archiveInactiveTabs() {
        val days = settingsFile.value.archiveTabsAfterDays
        if (days <= 0) return
        val now = System.currentTimeMillis()
        val candidates = _tabs.value.filterNot { it.showsLocalDocument }.map {
            TabArchive.Candidate(it.id, errorUrls[it.id] ?: it.url, it.isPrivate, it.pinned || it.neverSleep, lastActiveAt.getOrPut(it.id) { now })
        }
        // Playing (also a paused floating video), and the tabs of a workspace shared live with another device.
        val shared = handoff.state.value.session?.workspaceId
        val busy = _tabs.value.filter { media.keepsPlaying(it.id) || it.id in media.audible.value || it.workspaceId == shared }.map { it.id }.toSet()
        val ids = TabArchive.select(candidates, now, days, visibleTabIds + _activeTabId.value, busy)
        touchTabs(busy, now)
        if (ids.isEmpty()) return
        val byId = _tabs.value.associateBy { it.id }
        val entries = ids.sortedByDescending { lastActiveAt[it] ?: 0L }.mapNotNull { id ->
            val tab = byId[id] ?: return@mapNotNull null
            ArchivedTab(errorUrls[id] ?: tab.url, tab.title, now)
        }
        _archivedTabs.update { TabArchive.add(it, entries) }
        ids.forEach { removeTab(it, remember = false) }
    }

    /** An archived page opens again in a new tab at the end of the current workspace and leaves the archive. */
    fun restoreArchivedTab(entry: ArchivedTab) {
        if (entry !in _archivedTabs.value) return
        _archivedTabs.update { it - entry }
        val id = newTab(url = entry.url)
        update(id) { if (it.title.isBlank()) it.copy(title = entry.title) else it }
        schedulePersist()
    }

    fun deleteArchivedTab(entry: ArchivedTab) {
        _archivedTabs.update { it - entry }
        schedulePersist()
    }

    fun deleteArchivedTabs() {
        _archivedTabs.value = emptyList()
        schedulePersist()
    }

    private val dialogControl = DialogController(core)
    private val externalLinks = ExternalLinkController(core, commands, dialogControl)
    private val userscriptControl = UserscriptController(core, monoApp.userscripts)
    val dialogs: StateFlow<List<PageDialog>> = dialogControl.dialogs

    private val _find = MutableStateFlow<FindState?>(null)
    val find: StateFlow<FindState?> = _find.asStateFlow()

    // --- In-app messages (a bar above the toolbar with an optional action; replaces toasts where an action helps) ---

    data class UiMessage(val id: Long, val text: String, val actionLabel: String? = null, val action: (() -> Unit)? = null)

    val message: StateFlow<UiMessage?> = core.message.asStateFlow()

    fun showMessage(text: String, actionLabel: String? = null, action: (() -> Unit)? = null) =
        core.showMessage(text, actionLabel, action)

    fun dismissMessage(id: Long) = core.dismissMessage(id)

    private val localizedContext: Context get() = core.localizedContext

    private fun str(@StringRes res: Int, vararg args: Any) = core.str(res, *args)

    /** The window is in HDR colour mode (set by the Activity, main thread); see [HdrPolicy]. */
    var hdrWindow: Boolean by previewCache::hdrWindow

    /**
     * Hardware keyboard shortcuts (DeX, keyboard covers): the screen registers what they do while it is shown;
     * returns true when the shortcut was used. Main thread only.
     */
    var shortcutHandler: ((Shortcut) -> Boolean)? = null

    /** The page element shown full screen (a video), with the WebView's callback to leave it. */
    class FullScreen(val tabId: Long, val view: android.view.View, val callback: WebChromeClient.CustomViewCallback)

    /** The site each tab is on or heading to, for the per-site "desktop site" (see [SiteDesktop]). */
    private val desktopSiteOfTab = HashMap<Long, String>()

    // Declared before init: opening the first tab already touches it.
    val fullScreen: StateFlow<FullScreen?> get() = media.fullScreen

    private val _barHidden = MutableStateFlow(false)
    val barHidden: StateFlow<Boolean> = _barHidden.asStateFlow()

    /**
     * The user hid the bar from the menu ("Hide bar", when it covers something on the page): scrolling does not bring it
     * back and "Always show the bar" gives way. It comes back with the handle at the screen's edge, the message's
     * "Show", or by itself with the next page or another tab ([showBar]).
     */
    private val _barHiddenByUser = MutableStateFlow(false)
    val barHiddenByUser: StateFlow<Boolean> = _barHiddenByUser.asStateFlow()

    private val _pageBackdrop = MutableStateFlow<Int?>(null)
    /** Background colour (ARGB) of the active page, read when the address bar hides; null = unknown (see [PageColor]). */
    val pageBackdrop: StateFlow<Int?> = _pageBackdrop.asStateFlow()

    private fun sampleBackdrop(tabId: Long) {
        val webView = webViews[tabId] ?: return
        val darkening = pageDarkened(tabId)
        runCatching {
            webView.evaluateJavascript(PageColor.SCRIPT) { raw ->
                if (!_barHidden.value || tabId != _activeTabId.value) return@evaluateJavascript
                // A darkened page reports its light CSS colour, but is drawn dark: the strip (and the status bar's icons
                // over it) must follow what is on the screen, not the stylesheet.
                _pageBackdrop.value = PageColor.parse(raw)?.let { if (darkening) PageColor.darkened(it) else it }
            }
        }
    }

    /** The WebView redraws [tabId]'s page dark (algorithmic darkening), so the page's own CSS colours are not what shows. */
    private fun pageDarkened(tabId: Long): Boolean {
        val tab = tab(tabId) ?: return false
        return appearance.isPageDark(tab.isPrivate, errorUrls[tabId] ?: tab.url) && settingsFile.value.darkenPages &&
            WebViewSupport.has(WebViewFeature.ALGORITHMIC_DARKENING)
    }

    /** Asks the UI to open the command palette (a blank new tab was opened or reused). */
    // A channel, not a SharedFlow: a request made before the UI collects (the app started from the widget) waits.
    private val _paletteRequests = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
    val paletteRequests: kotlinx.coroutines.flow.Flow<Unit> = _paletteRequests.receiveAsFlow()

    /** monobrowser://<page> typed in the address bar: the screen to show (the UI owns the overlay state). */
    private val _internalPageRequests = kotlinx.coroutines.channels.Channel<InternalPage>(kotlinx.coroutines.channels.Channel.BUFFERED)
    val internalPageRequests: kotlinx.coroutines.flow.Flow<InternalPage> = _internalPageRequests.receiveAsFlow()

    /** Home screen widgets ask the browser screen to show a note, an article or a list (buffered until it collects). */
    private val _openRequests = kotlinx.coroutines.channels.Channel<IncomingRequest>(kotlinx.coroutines.channels.Channel.BUFFERED)
    val openRequests: kotlinx.coroutines.flow.Flow<IncomingRequest> = _openRequests.receiveAsFlow()
    fun requestOpen(request: IncomingRequest) { _openRequests.trySend(request) }

    private val sessionPersistence = SessionPersistence(core, monoApp, sessionStore) { snapshot() }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val before = settingsFile.value
        settingsFile.update { SettingsCodec.sanitize(transform(it)) }
        val s = settingsFile.value
        adBlocker.enabled = s.adblockEnabled
        adBlocker.wifiOnlyUpdates = s.wifiOnlyListUpdates
        if (s.customFilterLists != before.customFilterLists) adBlocker.setCustomLists(s.customFilterLists)
        if (s.alwaysShowBar && !before.alwaysShowBar) showBar() // back on screen now, not at the next scroll up
        if (s.textZoom != before.textZoom) zoomControl.applyTextZoomToAll()
        if (s.siteIsolation != before.siteIsolation || s.identityLinks != before.identityLinks) identity.onConfigChanged()
        if (s.siteIsolation != before.siteIsolation || s.identityLinks != before.identityLinks ||
            s.fingerprintRandomization != before.fingerprintRandomization || s.fingerprintExceptions != before.fingerprintExceptions
        ) fingerprint.reapplyAll()
        if (s.thirdPartyCookieSites != before.thirdPartyCookieSites) thirdPartyCookies.reapplyAll()
        if (s.globalPrivacyControl != before.globalPrivacyControl) gpc.reapplyAll()
        if (s.identityKeepDays != before.identityKeepDays || s.identityMaxProfiles != before.identityMaxProfiles) identity.prune()
        if (s.pageCostEnabled != before.pageCostEnabled) pageCost.onEnabledChanged()
        if (s.dataSaver != before.dataSaver) dataSaver.refresh()
    }

    /** Media playing in pages, shared with WebMediaService (notification, Now Bar, lock screen, watch). */
    private val webMedia = (app as com.voluene.monobrowser.MonoApp).webMedia

    // --- What each tab costs, slowing down greedy background tabs (see PageCostController) ---

    private val pageCost = PageCostController(core, monoApp.siteCost, object : PageCostHost {
        override val visibleTabIds: Set<Long> get() = this@TabManager.visibleTabIds
        override val floatingTabId: Long? get() = media.floating.value
        override val audibleTabs: Set<Long> get() = media.audible.value
        override val appVisible: Boolean get() = media.appVisible
        override fun keepsPlaying(id: Long): Boolean = media.keepsPlaying(id)
    })

    /** Costs of the tabs now (estimates; see `cost/`). */
    fun costSnapshot(): com.voluene.monobrowser.cost.CostSnapshot = pageCost.snapshot()

    /** The most expensive sites of the last [spanDays] days (normal tabs only). */
    fun costSites(spanDays: Int, limit: Int): List<com.voluene.monobrowser.cost.SiteTotal> = pageCost.topSites(spanDays, limit)

    /** The cost of a tab's page and of its site today (Site information sheet). */
    fun costPanel(tabId: Long): com.voluene.monobrowser.cost.SiteCostPanel = pageCost.panel(tabId)

    /** What Android counts for the whole app (real numbers, not per tab). */
    fun costAppTotals(): com.voluene.monobrowser.cost.AppTotals = pageCost.appTotals()

    /** "Reset page cost data" in Settings: the per-site numbers and the tabs' totals. */
    fun resetPageCost() {
        pageCost.reset()
        toast(R.string.cost_reset_done)
    }

    // Reader view, read aloud, saving pages (see ReadingController). Declared before init: navigating calls it.
    private val reading = ReadingController(core, commands, monoApp, readingList, notes) { privateSession.locked.value }

    /** No images and no self-starting video while saving data (see DataSaverController). Declared before init, like the pool. */
    private val dataSaver = DataSaverController(core, commands)
    val dataSaverActive: StateFlow<Boolean> get() = dataSaver.active
    /** Tab id -> the site "Load images" was used on. */
    val dataSaverAllowed: StateFlow<Map<Long, String>> get() = dataSaver.allowed
    fun loadImages(tabId: Long) = dataSaver.loadImages(tabId)

    // --- WebViews (see WebViewPool) ---

    private val pool = WebViewPool(core, commands, webViewHooks(), this, this, monoApp, sessionStore, appearance, adBlocker, maxLive)

    private val privacy = PrivacyController(core, monoApp, pool, privateSession, historyRecorder, siteThemes, zoomControl, loadGuard)

    // --- Separate identity per site and fingerprint randomization (see IdentityController, FingerprintController) ---

    private val identity: IdentityController = IdentityController(
        core, pool, commands, IdentityStore(File(app.filesDir, "identities.json"), viewModelScope, monoApp.sessionScope),
        object : IdentityHost {
            override val visibleTabIds: Set<Long> get() = this@TabManager.visibleTabIds
            override fun prepareLoad(tabId: Long, url: String) {
                appearance.applyPageTheme(tabId, url)
                syncSitePrivacy(tabId, url)
            }
            override fun reopenGlance(url: String, sourceTabId: Long) = this@TabManager.openGlance(url, sourceTabId)
            override fun closeGlance() = this@TabManager.closeGlance()
            override fun schedulePersist() = this@TabManager.schedulePersist()
            override fun updateSettings(transform: (AppSettings) -> AppSettings) = this@TabManager.updateSettings(transform)
        },
    )

    private val fingerprint = FingerprintController(core, File(app.filesDir, "fingerprint.key"), { identity.resolver }, adBlocker.privateOverrides)

    /** Per-site cookies of embedded sites and the "do not sell or share" signal (see SitePrivacy.kt). */
    private val thirdPartyCookies = ThirdPartyCookies(core, adBlocker.privateOverrides)
    private val gpc = GpcController(core)

    /** The quick link preview (see GlanceController). */
    private val glanceControl: GlanceController = GlanceController(
        core, commands, pool, externalLinks, dialogControl, historyRecorder,
        object : GlanceHost {
            override fun nextTabId(): Long = nextId++
            override fun activate(id: Long) { this@TabManager.activate(id) }
            override fun schedulePersist() = this@TabManager.schedulePersist()
            override fun forgetBlocked(id: Long) { pendingBlocked.remove(id); _blocked.update { it - id }; identity.forgetTab(id) }
            override fun onPrivateSessionEnded() = privateSessionEnded()
            override fun onGlanceClosing(id: Long) = reading.onTabClosing(id)
        },
    )

    // --- Handoff and live co-browsing with paired devices (see HandoffController; the protocol is in HandoffService) ---

    /** Paired devices: the settings, pairing, connections and the requests of the UI (process-wide, lives in MonoApp). */
    val handoff: com.voluene.monobrowser.handoff.HandoffService = monoApp.handoff

    private val handoffControl = HandoffController(core, commands, handoff, object : HandoffTabsHost {
        override fun openTab(url: String, workspaceId: String?, background: Boolean): Long =
            newTab(url = url, background = background, workspaceId = workspaceId ?: _currentWorkspaceId.value)
        override fun closeTab(id: Long) = this@TabManager.closeTab(id)
        override fun switchTo(id: Long) = this@TabManager.switchTo(id)
        override fun arrange(workspaceId: String, ordered: List<Long>) {
            _tabs.update { TabOrder.arrange(it, workspaceId, ordered) }
            schedulePersist()
        }
        override fun createWorkspace(name: String): Workspace? = this@TabManager.createWorkspace(name)
    })

    /** Set while the user is asked whether to send form values along with a tab. */
    val handoffFormPrompt: StateFlow<FormPrompt?> get() = handoffControl.formPrompt

    /** Sends the page of [tabId] to a paired device (asks about form values first when there are some). Never for private tabs. */
    fun handoffSendTab(tabId: Long, deviceId: String, deviceName: String) = handoffControl.sendTab(tabId, deviceId, deviceName)

    /** The answer to [handoffFormPrompt]: true = with the values, false = without, null = do not send. */
    fun handoffAnswerForms(withForms: Boolean?) = handoffControl.answerFormPrompt(withForms)

    /** Opens a page received from a paired device in a new tab and restores its state (scroll, forms, media). */
    fun handoffOpen(tab: com.voluene.monobrowser.handoff.HandoffTab): Boolean = handoffControl.openHandedOff(tab)

    /** False until the first frame is on screen ([onFirstFrame]): until then tabs have no WebView. */
    val webViewsReady: StateFlow<Boolean> get() = pool.webViewsReady

    /** Non-null when the system WebView could not be created (missing, disabled, updating): the fallback screen's detail. */
    val webViewProblem: StateFlow<WebViewProblem?> get() = pool.webViewProblem

    /** Bumped when WebViews were replaced in place (the screen then re-attaches them; a sleeping tab's wake-up needs no signal). */
    val webViewGeneration: StateFlow<Int> get() = pool.webViewGeneration

    /** Registered with the app for the Recents watcher; kept so [onCleared] unregisters exactly this instance. */
    private val exitCleaner: () -> Boolean = { clearOnExit() }

    /** Before an update starts: the notification permission, so "updated, tap to open" can be shown afterwards (see UpdatedReceiver). */
    private val updateGate: (() -> Unit) -> Unit = { next -> downloadControl.withNotificationPermission(next) }

    /** Deferred until `onFirstFrame()` when a private tab opens before Chromium WebView provider is loaded. */
    private var pendingPrivateWarning = false

    /**
     * The first frame is on screen: from now on WebViews may be created. Called by the Activity once per process (a
     * second call does nothing); the active tab gets its WebView right away.
     */
    fun onFirstFrame() {
        if (!pool.onFirstFrame()) return
        downloadControl.resumeInterrupted()
        com.voluene.monobrowser.widget.WidgetUpdates.attach(monoApp, viewModelScope, readingList.items, notes.notes, settingsFile.state, historyRecorder.revision)
        if (com.voluene.monobrowser.BuildConfig.UPDATE_CHECKS) updater.notificationGate = updateGate
        if (pendingPrivateWarning) {
            pendingPrivateWarning = false
            if (!pool.hasPrivateProfile) _privateWarning.value = true
        }
        resumeVisible()
        pool.enforceSleepPolicy()
    }

    /** The user asked to try the system WebView again (fallback screen). */
    fun retryWebView() {
        pool.retryWebView()
        resumeVisible()
    }

    /** The last crash report, if any (blocking file read: call from a background dispatcher). */
    fun crashReport(): String? = com.voluene.monobrowser.util.CrashRecorder.lastReport(getApplication())

    /** Shares the last crash report as text (the user picks the app: mail, messenger, notes, copy). */
    fun shareCrashReport() {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val report = withContext(Dispatchers.IO) { crashReport() } ?: return@launch
            val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                .putExtra(android.content.Intent.EXTRA_SUBJECT, str(R.string.crash_report_subject))
                .putExtra(android.content.Intent.EXTRA_TEXT, report)
            val chooser = android.content.Intent.createChooser(send, str(R.string.crash_report_action))
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { app.startActivity(chooser) }
        }
    }

    fun deleteCrashReport() {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) { com.voluene.monobrowser.util.CrashRecorder.deleteReport(app) }
    }

    // --- Tab list ---

    /**
     * Opens a tab in [workspaceId] (default: the current one). With [background] the tab is added without being
     * shown: a normal one stays asleep and loads [url] when first shown; a private one (which never sleeps) loads now.
     */
    fun newTab(
        isPrivate: Boolean = false,
        url: String? = null,
        background: Boolean = false,
        workspaceId: String = _currentWorkspaceId.value,
        openerId: Long? = null,
        /** No URL at all, not even the homepage (a window a page is about to load into). */
        blank: Boolean = false,
        /** A window a page opened: (the opener's tab id, true for a plain link) - its WebView is made on the opener's profile. */
        profileFrom: Pair<Long, Boolean>? = null,
        /** A file to show instead of a page (with [blank]; see [LocalDocument]). */
        localDocument: LocalDocument? = null,
    ): Long {
        // First private tab of a private session on a WebView without profiles: say that data is shared.
        // Avoid calling WebViewFeature.isFeatureSupported before first frame (it loads Chromium synchronously).
        if (isPrivate && _tabs.value.none { it.isPrivate } && _glance.value?.isPrivate != true) {
            if (!pool.webViewsReady.value) pendingPrivateWarning = true
            else if (!pool.hasPrivateProfile) _privateWarning.value = true
        }
        val workspace = workspaceId.takeIf { id -> _workspaces.value.any { it.id == id } } ?: WorkspaceOps.MAIN_ID
        val target = if (blank) null else url ?: settingsFile.value.newTabUrl
        if (background) {
            val lazy = !isPrivate && target != null
            val tab = Tab(
                id = nextId++, isPrivate = isPrivate, workspaceId = workspace, url = if (lazy) target.orEmpty() else "", sleeping = lazy,
                desktopMode = lazy && SiteDesktop.key(target) in settingsFile.value.desktopSites,
            )
            _tabs.update { it + tab }
            profileFrom?.let { (opener, link) -> identity.inheritProfile(tab.id, opener, link) }
            if (isPrivate && target != null) navigate(tab.id, target)
            schedulePersist()
            return tab.id
        }
        val tab = Tab(
            id = nextId++, isPrivate = isPrivate, workspaceId = workspace, openerId = openerId,
            title = localDocument?.name.orEmpty(), localName = localDocument?.name,
        )
        // Before activate: the WebView it makes draws the file.
        localDocument?.let { pool.localDocuments[tab.id] = it }
        _tabs.update { it + tab }
        profileFrom?.let { (opener, link) -> identity.inheritProfile(tab.id, opener, link) }
        // Its WebView (made right away by activate) is made on the profile of the page it is about to load.
        // Before first frame, profileFor(tab) will derive it from tab.url once WebViews become ready.
        if (target != null && profileFrom == null && !isPrivate && pool.webViewsReady.value) identity.prepare(tab.id, target)
        activate(tab.id)
        if (target != null) navigate(tab.id, target)
        return tab.id
    }

    /**
     * User-initiated "new tab" (menu, tab switcher, palette): switches to an existing empty new tab of the same
     * kind instead of creating another one ([NewTabPolicy]). Returns the tab that is now active.
     * [focusAddress]: null = the setting (only for a blank new tab); true = always straight to typing (widget).
     */
    fun openNewTab(isPrivate: Boolean = false, focusAddress: Boolean? = null): Long {
        // De-duplication is per workspace: an empty tab of another workspace is not reused.
        val reusable = NewTabPolicy.findReusable(
            WorkspaceTabs.inWorkspace(_tabs.value, _currentWorkspaceId.value), _activeTabId.value, isPrivate, settingsFile.value.newTabUrl,
        )
        val id = if (reusable != null) {
            if (reusable.id != _activeTabId.value) activate(reusable.id) else showBar()
            reusable.id
        } else {
            newTab(isPrivate)
        }
        val focus = focusAddress ?: (settingsFile.value.newTabFocusAddress && settingsFile.value.newTabUrl == null)
        if (focus) _paletteRequests.trySend(Unit)
        return id
    }

    fun switchTo(id: Long) {
        if (id == media.floating.value) { expandFloating(); return }
        if (_tabs.value.any { it.id == id }) activate(id)
    }

    /** Set while a swipe switches tabs: the page is then slid off screen, so the tab being left must not be copied from it. */
    private var leaveCaptureSuppressed = false

    /** Runs [block] (a tab switch caused by the page swipe) without refreshing the thumbnail of the tab being left. */
    fun <T> withoutLeaveCapture(block: () -> T): T {
        val before = leaveCaptureSuppressed
        leaveCaptureSuppressed = true
        try {
            return block()
        } finally {
            leaveCaptureSuppressed = before
        }
    }

    /** Swipe on the address bar: -1 = previous tab, +1 = next tab (within the current workspace). */
    fun switchRelative(delta: Int) {
        WorkspaceTabs.relative(_tabs.value, _activeTabId.value, delta)?.let(::activate)
    }

    fun closeTab(id: Long) = removeTab(id, remember = true)

    /** [remember]: into "recently closed" (and "undo"); not for a tab that goes into the archive. */
    private fun removeTab(id: Long, remember: Boolean) {
        val closing = _tabs.value.firstOrNull { it.id == id } ?: return
        // A tab of a split closes: the split ends and the other tab stays, alone (and in front when this one was).
        val splitSurvivor = splitControl.survivorOf(closing.workspaceId, id)
        if (splitSurvivor != null) splitControl.end(closing.workspaceId)
        val neighbour = splitSurvivor?.takeIf { s -> _tabs.value.any { it.id == s } } ?: WorkspaceTabs.neighbourAfterClose(_tabs.value, id)
        lastClosed = null
        if (remember && !closing.isPrivate && closing.url.isNotBlank() && SessionCodec.isRestorableUrl(closing.url) &&
            !UrlUtils.isAboutBlankUrl(closing.url)
        ) {
            val failed = errorUrls[id] ?: closing.url
            val entry = ClosedTab(failed, closing.title)
            _recentlyClosed.update { (listOf(entry) + it).take(SessionCodec.MAX_RECENTLY_CLOSED) }
            lastClosed = LastClosed(
                entry, _tabs.value.indexOfFirst { it.id == id }, closing.workspaceId,
                wasActive = _activeTabId.value == id, desktopMode = closing.desktopMode,
            )
        }
        cancelDialogsOf(id)
        media.onTabClosing(id)
        reading.onTabClosing(id)
        historyRecorder.onTabClosed(id)
        previewCache.remove(id)
        _loadProgress.update { it - id }
        pendingBlocked.remove(id)
        _blocked.update { it - id }
        pool.forgetTab(id)
        identity.forgetTab(id)
        webViews.remove(id)?.let { pool.destroy(it, closing.isPrivate) }
        externalLinks.forget(id)
        pageMenus.forgetTab(id)
        errorUrls.remove(id)
        forgetPageState(id)
        persist.launch { sessionStore.deleteTabState(id) }
        val remaining = _tabs.value.filterNot { it.id == id }
        _tabs.value = remaining
        _usedOrder.update { TabMru.remove(it, id) }
        reservedTabs.remove(id)
        lastActiveAt.remove(id)
        if (activeByWorkspace[closing.workspaceId] == id) activeByWorkspace.remove(closing.workspaceId)
        if (closing.isPrivate && remaining.none { it.isPrivate } && _glance.value?.isPrivate != true) {
            // Private data goes with the last private tab; its previews are memory-only, keyed by tab id, and any
            // entry whose tab is gone is dropped here as well.
            val ids = _tabs.value.map { it.id }.toHashSet()
            previewCache.keepPreviewsOf(ids)
            privateSessionEnded()
            dialogControl.clearPrivate()
        }
        if (_activeTabId.value == id) {
            // Stay in the workspace of the closed tab; an emptied workspace gets a fresh tab.
            if (neighbour == null) newTab(workspaceId = closing.workspaceId) else activate(neighbour)
        } else {
            schedulePersist()
        }
    }

    /** The tab closed last (for "Undo" in the tab switcher): it comes back at the same place. */
    private data class LastClosed(val tab: ClosedTab, val index: Int, val workspaceId: String, val wasActive: Boolean, val desktopMode: Boolean)
    private var lastClosed: LastClosed? = null

    /** Undoes the last [closeTab] (normal tabs with a page only). Returns false when there is nothing to undo. */
    fun undoCloseTab(): Boolean {
        val last = lastClosed ?: return false
        lastClosed = null
        _recentlyClosed.update { list -> if (list.firstOrNull() == last.tab) list.drop(1) else list }
        val workspace = last.workspaceId.takeIf { id -> _workspaces.value.any { it.id == id } } ?: WorkspaceOps.MAIN_ID
        val tab = Tab(
            id = nextId++, url = last.tab.url, title = last.tab.title, workspaceId = workspace, sleeping = true,
            desktopMode = last.desktopMode,
        )
        _tabs.update { list -> TabOrder.normalize(list.toMutableList().apply { add(last.index.coerceIn(0, size), tab) }) }
        if (last.wasActive) activate(tab.id) else schedulePersist()
        return true
    }

    /**
     * Closes every tab of a workspace except the pinned ones; a workspace left without tabs gets one fresh blank tab.
     * [includePinned]: pinned tabs too ("Clear data on exit").
     */
    fun closeAllTabs(workspaceId: String = _currentWorkspaceId.value, includePinned: Boolean = false) {
        val own = WorkspaceTabs.inWorkspace(_tabs.value, workspaceId)
        val ids = own.filter { includePinned || !it.pinned }.map { it.id }
        if (ids.isEmpty()) return
        if (ids.size < own.size) {
            // Pinned tabs stay: the active one of them (or the first) is shown, no new tab is needed.
            if (_activeTabId.value in ids) activate(own.first { it.id !in ids }.id)
            ids.forEach(::closeTab)
            lastClosed = null
            return
        }
        // A fresh tab first: closing the active tab would otherwise wake every neighbour in turn.
        if (_activeTabId.value in ids || _currentWorkspaceId.value == workspaceId) newTab(workspaceId = workspaceId)
        ids.forEach(::closeTab)
        lastClosed = null
    }

    /** "Open all in tabs" (a bookmark folder): background tabs in the current workspace, asleep until shown. */
    fun openInBackground(urls: List<String>) {
        val web = urls.filter(UrlUtils::isHttpUrl)
        if (web.isEmpty()) return
        val first = web.map { url -> newTab(url = url, background = true) }.first()
        showMessage(
            localizedContext.resources.getQuantityString(R.plurals.tabs_opened_background, web.size, web.size),
            str(R.string.message_switch),
        ) { switchTo(first) }
    }

    /** Re-opens the most recently closed normal tab. Returns false when there is none. */
    fun reopenClosedTab(): Boolean {
        lastClosed = null
        val closed = _recentlyClosed.value.firstOrNull() ?: return false
        _recentlyClosed.update { it.drop(1) }
        val id = newTab(url = closed.url)
        update(id) { it.copy(title = closed.title) }
        return true
    }

    /** A row of the start page's "Recently closed": loads it into [tabId] and drops it from the stack. */
    fun reopenClosedIn(tabId: Long, closed: ClosedTab) {
        _recentlyClosed.update { list -> list.filterIndexed { i, c -> !(c == closed && i == list.indexOf(closed)) } }
        navigate(tabId, closed.url)
        schedulePersist()
    }

    fun setNeverSleep(id: Long, value: Boolean) {
        update(id) { it.copy(neverSleep = value) }
        schedulePersist()
    }

    // --- Pinned tabs and order ---

    /** Pins / unpins a tab: pinned tabs come first in their workspace and are never put to sleep. */
    fun setPinned(id: Long, pinned: Boolean) {
        _tabs.update { TabOrder.setPinned(it, id, pinned) }
        schedulePersist()
    }

    /** Drag to reorder in the tab switcher: [id] takes the place of [targetId] (same workspace, same pinned group). */
    fun moveTab(id: Long, targetId: Long): Boolean {
        val before = _tabs.value
        val after = TabOrder.move(before, id, targetId)
        if (after === before) return false
        _tabs.value = after
        schedulePersist()
        return true
    }

    // --- Sound ---

    /** Mutes / unmutes a tab (kept while the page changes, until unmuted or closed; not saved). */
    fun setMuted(id: Long, muted: Boolean) = media.setMuted(id, muted)

    /** The last private tab is gone: private state (site themes, zoom, highlights, the profile) goes with it. */
    private fun privateSessionEnded() {
        adBlocker.privateOverrides.clear() // the "This site" switches of private tabs live in memory for the session only
        privacy.onPrivateSessionEnded()
        downloads.endPrivateSession()
        highlightControl.clearPrivate()
        userscriptControl.clearPrivate()
    }

    /** Drops what a tab's page left behind (zoom tracking, warning pages, HTTPS-Only state). */
    private fun forgetPageState(id: Long) {
        reading.cancelPendingCopy(id)
        highlightControl.forgetTab(id)
        elementPicker.forgetTab(id)
        zoomControl.forgetTab(id)
        media.forgetMute(id)
        desktopSiteOfTab.remove(id)
        loadGuard.forgetTab(id)
        pageCost.forgetTab(id)
        handoffControl.forgetTab(id)
        _stripColors.update { it - id }
    }

    private fun activate(id: Long) {
        // The floating video window owns this tab's WebView: it can fill a pane (or the window) only after coming back.
        if (id == media.floating.value) { expandFloating(); return }
        val tab = _tabs.value.firstOrNull { it.id == id } ?: return
        val previous = _activeTabId.value
        // What is about to leave the screen (both panes of a split) was in use until now.
        touchTabs(visibleTabIds + previous)
        withVisibilitySync {
            // A workspace with a split: a tab that is not in it takes the focused pane's place (the other pane stays);
            // one that is in it only takes the focus.
            val stillShown = splitControl.onActivate(tab, previous, activeByWorkspace[tab.workspaceId])
            if (previous != id) {
                closeFind()
                exitFullScreen()
                // The tab being left, as it looks now (skipped under an overlay, and while the swipe has slid the page away:
                // the swipe refreshed the thumbnail when the gesture began; and while it stays on screen in the other pane).
                if (!leaveCaptureSuppressed && !stillShown) captureThumbnail(previous)
            }
            _activeTabId.value = id
            _currentWorkspaceId.value = tab.workspaceId
            touchTabs(listOf(id))
            _usedOrder.update { TabMru.touch(it, id) }
            // A tab not looked at yet: a page starts at its top, so a bar at the top gets the room at once.
            _pageReserve.value = reservedTabs[id] ?: floatingBarAtTop
            splitControl.publish(tab.workspaceId)
            activeByWorkspace[tab.workspaceId] = id
        }
        // The sharper swipe preview follows the recently active tabs (it is captured when a tab is left).
        previewCache.touch(id)
        val now = SystemClock.elapsedRealtime()
        visibleTabIds.forEach { pool.lastUsed[it] = now }
        pool.lastUsed[id] = now
        if (!tab.isPrivate) lastNormalActive = id
        resumeVisible()
        pool.enforceSleepPolicy()
        pageCost.onVisibilityChanged()
        showBar()
        schedulePersist()
    }

    /**
     * Runs [change] (which moves the active tab, the split or its visibility) and then looks after the WebViews: the
     * tabs that left the screen are paused (unless they play), the ones that came on screen are woken and resumed.
     */
    private fun withVisibilitySync(change: () -> Unit) {
        val before = visibleTabIds
        change()
        val after = visibleTabIds
        // A full-screen video of a tab that left the screen (its pane went away) cannot stay over the window.
        media.exitFullScreenUnless(after)
        (before - after).forEach { id -> webViews[id]?.let(media::pauseIfSilent) }
        (after - before).forEach { id -> pool.ensureLive(id)?.onResume() }
    }

    /** Every tab on screen has its WebView, running (the active tab and, in a shown split, the other pane). */
    private fun resumeVisible() {
        visibleTabIds.forEach { pool.ensureLive(it)?.onResume() }
    }

    // --- Split view API ---

    fun setSplitAllowed(allowed: Boolean) = splitControl.setAllowed(allowed)

    /** See [SplitController.open]. */
    fun openSplit(otherTabId: Long? = null): Boolean = splitControl.open(otherTabId, pool.lastUsed)

    /** See [SplitController.openLink]. */
    fun openLinkInSplit(url: String, sourceTabId: Long) = splitControl.openLink(url, sourceTabId)

    fun closeSplit() = splitControl.close()

    /** Ctrl+\: ends the split of the current workspace, or starts one. */
    fun toggleSplit() = splitControl.toggle(pool.lastUsed)

    fun closePane(tabId: Long) = splitControl.closePane(tabId)
    fun swapSplit() = splitControl.swap()
    fun setSplitRatio(ratio: Float) = splitControl.setRatio(ratio)

    /** F6 / Ctrl+Shift+\: the focus goes to the other pane (its page gets the keyboard). */
    fun focusOtherPane() = splitControl.focusOther()

    /** A tap / click on a pane's own controls gives that pane the focus. */
    fun focusPane(id: Long) = splitControl.focusPane(id)

    // --- Navigation ---

    /** [url] without tracking parameters when the setting is on. */
    fun cleanUrl(url: String): String = if (settingsFile.value.stripTracking) TrackingParams.clean(url) else url

    /** Input from the address bar (URL or search query). */
    fun navigate(id: Long, input: String) {
        when (val internal = InternalPages.parse(input)) {
            is InternalTarget.Page -> { _internalPageRequests.trySend(internal.page); return }
            is InternalTarget.Unknown -> {
                showMessage(str(R.string.internal_page_unknown, InternalPages.SCHEME + internal.name))
                return
            }
            null -> Unit
        }
        val resolved = UrlUtils.resolveInput(input, settingsFile.value.searchTemplate)?.let(::cleanUrl) ?: return
        // Before the WebView is made or loads: the site may be one that opens as "desktop site".
        val url = loadGuard.beginNavigation(id, forSiteDesktop(id, resolved))
        reading.cancelPendingCopy(id)
        errorUrls.remove(id)
        identity.onNewNavigation(id)
        if (tab(id)?.pageGone.let { it != null && it != PageGone.NONE }) {
            // The page's renderer died: any navigation gets a new WebView for the new URL (nothing to restore).
            update(id) { it.copy(pageGone = PageGone.NONE) }
            pool.staleStates.add(id)
        }
        pool.restoring.remove(id) // a navigation wins over a saved state still being read
        if (!pool.webViewsReady.value && webViews[id] == null) {
            // Before the first frame (app start, a link from another app): loaded when the tab gets its WebView.
            pool.deferredLoads[id] = url
            update(id) { it.copy(url = url) }
            markActivation(id, url)
            return
        }
        identity.prepare(id, url) // a WebView made now is made on the profile of the page it will load
        val webView = pool.ensureLive(id, restore = false)
        appearance.applyPageTheme(id, url) // before the load: the new page must start with the right colour scheme
        dataSaver.apply(id, url)
        markActivation(id, url) // typed by the user: a short link that redirects to an app may ask
        // Another identity: the tab gets a WebView on that profile, which loads the page.
        if (webView != null && identity.takeOver(id, webView, url)) return
        syncSitePrivacy(id, url)
        webView?.let { gpc.load(it, url) }
    }

    /** Shared or selected text from another app: a URL is opened, anything else is searched, in a new tab. */
    fun openExternalInput(input: String) {
        val url = UrlUtils.resolveInput(input, settingsFile.value.searchTemplate)?.let(::cleanUrl) ?: return
        if (UrlUtils.isHttpUrl(url)) newTab(url = url)
    }

    private var localDocumentJob: Job? = null

    /** A `content://` file from another app, in a new tab once it has been read (a newer request replaces this one). */
    fun openLocalDocument(uri: Uri, mimeType: String?) {
        localDocumentJob?.cancel()
        localDocumentJob = core.scope.launch {
            when (val result = LocalDocumentReader.read(core.app.contentResolver, uri, mimeType)) {
                is LocalDocumentResult.Loaded -> newTab(blank = true, localDocument = result.document)
                LocalDocumentResult.TooLarge -> toast(R.string.u3_file_too_large)
                LocalDocumentResult.Denied -> toast(R.string.u3_file_denied)
                LocalDocumentResult.Unsupported -> toast(R.string.u3_file_unsupported)
                LocalDocumentResult.Failed -> toast(R.string.u3_file_failed)
            }
        }
    }

    /** Text or a link dropped on the tab bar's empty part or its "+": opens in a new tab (text that is not an address is searched). */
    fun openDropped(input: String) {
        // Text that resolves to nothing (monobrowser://..., a scheme that is never loaded) opens no empty tab.
        if (UrlUtils.resolveInput(input, settingsFile.value.searchTemplate) == null) return
        val id = newTab(blank = true)
        navigate(id, input)
    }

    fun goBack(id: Long) = goHistory(id, -1)

    /** One entry of a tab's back / forward list; [steps] is what goBackOrForward needs (negative = back). */
    data class HistoryStep(val steps: Int, val title: String, val url: String)

    /** The tab's pages behind (forward = false, nearest first) or ahead of the current one, at most [limit]. */
    fun navigationHistory(id: Long, forward: Boolean, limit: Int = 15): List<HistoryStep> {
        val list = webViews[id]?.copyBackForwardList() ?: return emptyList()
        val current = list.currentIndex
        // Forward stops at the cut of a segment that was left by a new navigation (what is behind it is stale).
        val last = (identity.liveCut(id) ?: (list.size - 1)).coerceAtMost(list.size - 1)
        val range = if (forward) (current + 1..last) else (current - 1 downTo 0)
        val own = range.take(limit).mapNotNull { i ->
            val item = list.getItemAtIndex(i) ?: return@mapNotNull null
            val url = errorUrls[id]?.takeIf { i == current } ?: item.url
            if (url.startsWith("data:")) null else HistoryStep(i - current, item.title.orEmpty(), url)
        }
        // Then one entry per stored segment (the page it was left on), numbered after the WebView's own entries.
        val ownCount = range.count()
        val sign = if (forward) 1 else -1
        val segments = identity.segmentsFor(id, forward).mapIndexedNotNull { k, seg ->
            if (seg.url.isBlank() || seg.url.startsWith("data:")) null else HistoryStep(sign * (ownCount + 1 + k), seg.title, seg.url)
        }
        return (own + segments).take(limit)
    }

    fun goBackOrForward(id: Long, steps: Int) {
        val webView = webViews[id] ?: return
        reading.cancelPendingCopy(id)
        val history = webView.copyBackForwardList()
        // Beyond the WebView's own list (and its cut): a stored segment of another identity.
        val ownAhead = ((identity.liveCut(id) ?: (history.size - 1)).coerceAtMost(history.size - 1) - history.currentIndex).coerceAtLeast(0)
        val own = if (steps < 0) history.currentIndex else ownAhead
        if (kotlin.math.abs(steps) > own) { identity.crossBeyond(id, steps, own); return }
        if (!webView.canGoBackOrForward(steps)) return
        val target = history.getItemAtIndex(history.currentIndex + steps)?.url
        if (target != null && identity.interceptHistoryStep(id, webView, target)) return
        target?.let { prepareLoad(id, it) }
        webView.goBackOrForward(steps)
    }

    /** The tab back returns to when [tab] has no history of its own (its opener, if still open), else null. */
    fun backTarget(tab: Tab): Long? =
        tab.openerId?.takeIf { opener -> !tab.canGoBack && opener != tab.id && _tabs.value.any { it.id == opener } }

    /** System back: page history first, then "close this link tab and return to the tab it came from". */
    fun back(id: Long) {
        val tab = _tabs.value.firstOrNull { it.id == id } ?: return
        if (tab.canGoBack) return goBack(id)
        val opener = backTarget(tab) ?: return
        splitControl.closeKeepingSplit(id, opener)
        switchTo(opener)
    }
    fun goForward(id: Long) = goHistory(id, 1)

    /** Back / forward: the page theme of the target site is applied before the history entry is shown. */
    private fun goHistory(id: Long, delta: Int) {
        val webView = webViews[id] ?: return
        reading.cancelPendingCopy(id)
        val history = webView.copyBackForwardList()
        val cut = identity.liveCut(id)
        val ownStep = if (delta < 0) webView.canGoBack() else webView.canGoForward() && (cut == null || history.currentIndex < cut)
        if (!ownStep) {
            // The WebView's own list ends here: the page before / after belongs to another identity's WebView.
            if (delta < 0) identity.goBack(id) else identity.goForward(id)
            return
        }
        val target = history.getItemAtIndex(history.currentIndex + delta)?.url
        if (target != null && identity.interceptHistoryStep(id, webView, target)) return
        target?.let { prepareLoad(id, it) }
        if (delta < 0) webView.goBack() else webView.goForward()
    }

    /**
     * Sets the tab's "desktop site" mode for the site of [url], which it is about to load. True when the mode changed
     * (the live WebView, if any, has the new user agent already).
     */
    private fun syncSiteDesktop(id: Long, url: String): Boolean {
        val tab = tab(id) ?: return false
        val to = SiteDesktop.key(url) ?: return false
        val from = desktopSiteOfTab[id] ?: SiteDesktop.key(tab.url)
        desktopSiteOfTab[id] = to
        val desktop = SiteDesktop.onSiteChange(from, to, settingsFile.value.desktopSites) ?: return false
        if (desktop == tab.desktopMode) return false
        update(id) { it.copy(desktopMode = desktop) }
        webViews[id]?.let { appearance.applyDesktopMode(it, desktop) }
        schedulePersist()
        return true
    }

    /** [syncSiteDesktop], and the address to load: a mobile host is replaced when the site switched to desktop. */
    private fun forSiteDesktop(id: Long, url: String): String {
        if (!syncSiteDesktop(id, url) || tab(id)?.desktopMode != true) return url
        return DesktopMode.desktopUrl(url) ?: url
    }

    override fun switchSiteDesktop(tabId: Long, url: String, method: String, headers: Map<String, String>): Boolean {
        // A window a page is opening keeps its navigation (replacing it would cut it off from its opener).
        if (!method.equals("GET", true) || tabId in pool.loadingTransports) return false
        val webView = webViews[tabId] ?: return false
        if (!syncSiteDesktop(tabId, url)) return false
        val target = cleanUrl(if (tab(tabId)?.desktopMode == true) DesktopMode.desktopUrl(url) ?: url else url)
        val referer = headers.entries.firstOrNull { it.key.equals("Referer", ignoreCase = true) }?.let { mapOf("Referer" to it.value) }.orEmpty()
        loadMain(tabId, webView, target, referer)
        return true
    }

    /** What a main-frame load of [url] needs first: the page theme of its site and its fingerprint script. */
    private fun prepareLoad(id: Long, url: String) {
        syncSiteDesktop(id, url)
        appearance.applyPageTheme(id, url)
        dataSaver.apply(id, url)
        syncSitePrivacy(id, url)
    }

    /** What must fit the site of [url] before its document exists: the fingerprint script and other sites' cookies. */
    private fun syncSitePrivacy(id: Long, url: String) {
        fingerprint.onNavigation(id, url)
        thirdPartyCookies.onNavigation(id, url)
    }
    fun stop(id: Long) { webViews[id]?.stopLoading() }

    fun reload(id: Long) {
        val gone = tab(id)
        if (gone != null && gone.pageGone != PageGone.NONE) {
            // The page's renderer died: a new WebView loads the page again (no saved state, it may be older).
            update(id) { it.copy(pageGone = PageGone.NONE) }
            pool.staleStates.add(id)
            pool.ensureLive(id)?.onResume()
            return
        }
        val webView = webViews[id] ?: return
        if (LocalDocumentContent.reloadsDocument(tab(id)?.showsLocalDocument == true, errorUrls[id], webView.url)) {
            // Back on the file after a failed link: that error is not what is reloaded.
            if (errorUrls.remove(id) != null) loadGuard.dropInterstitial(id)
            // A released document (the tab had moved on) is still in the WebView's history.
            if (!pool.showLocalDocument(id, webView)) webView.reload()
            return
        }
        // An error or warning page: its address again, through HTTPS-Only (a warning page names the http address).
        val failed = errorUrls.remove(id)
        if (failed != null) {
            loadGuard.dropInterstitial(id)
            loadMain(id, webView, failed)
            return
        }
        // An http page (HTTPS-Only turned on since it loaded): reloaded over https, never silently over http.
        val current = webView.url
        if (current != null && loadGuard.httpsUpgrade(id, current) != null) loadMain(id, webView, current) else webView.reload()
    }

    override fun retryFailedLoad(tabId: Long) = reload(tabId)

    /**
     * Every main-frame load the app starts goes through here (WebView.loadUrl skips shouldOverrideUrlLoading, so
     * nothing else would upgrade it): HTTPS-Only upgrades an http address, the request is remembered, and the page
     * theme of the target applies before it starts.
     */
    private fun loadMain(id: Long, webView: WebView, url: String, headers: Map<String, String> = emptyMap()) {
        val target = loadGuard.beginMainLoad(id, url)
        syncSiteDesktop(id, target) // before a profile swap too: the new WebView is made with the tab's mode
        // Another identity: the tab gets a WebView on that profile, which loads the page.
        if (identity.takeOver(id, webView, target, headers = headers, fromCallback = false)) return
        prepareLoad(id, target)
        gpc.load(webView, target, headers)
    }

    /** [loadMain] in the tab's WebView; false when the tab has none. */
    private fun loadMain(id: Long, url: String): Boolean {
        val webView = webViews[id] ?: return false
        loadMain(id, webView, url)
        return true
    }

    // --- Full screen video ---


    override fun showCustomView(tabId: Long, view: android.view.View, callback: WebChromeClient.CustomViewCallback) =
        media.showCustomView(tabId, view, callback)

    override fun hideCustomView() = media.hideCustomView()

    /** The user left full screen (back, or switching tabs): tell the page. */
    fun exitFullScreen() = media.exitFullScreen()

    // --- New windows (target=_blank, window.open) ---

    /** `window.close()`: only a tab that a page opened (it has an opener) may close itself. */
    override fun closeWindow(tabId: Long) {
        val tab = _tabs.value.firstOrNull { it.id == tabId } ?: return
        if (tab.openerId == null) return
        val opener = backTarget(tab.copy(canGoBack = false))
        // A pane that is not the focused one closes without taking the focus away from the other.
        val keepFocus = _activeTabId.value != tabId && splitControl.contains(tab.workspaceId, tabId)
        splitControl.closeKeepingSplit(tabId, opener)
        if (!keepFocus) opener?.let(::switchTo)
    }

    override fun createWindow(tabId: Long, isUserGesture: Boolean, resultMsg: android.os.Message): Boolean {
        val source = tab(tabId) ?: return false
        if (!isUserGesture) {
            showMessage(str(R.string.popup_blocked))
            return false
        }
        // Ctrl + click on a target=_blank link: the window opens in the background (see MonoWebViewClient for plain links).
        val background = (webViews[tabId] as? MonoWebView)?.consumeCtrlClick() == true
        val opener = tabId.takeIf { _tabs.value.any { t -> t.id == it } }
        // A tap on a plain link (target=_blank) may go to another identity at once; a script's window keeps the opener's
        // profile until its first page has loaded (window.opener and postMessage only work inside one profile).
        val hit = webViews[tabId]?.hitTestResult?.type
        val plainLink = hit == WebView.HitTestResult.SRC_ANCHOR_TYPE || hit == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE
        val id = newTab(
            isPrivate = source.isPrivate, workspaceId = source.workspaceId, blank = true, openerId = opener, background = background,
            profileFrom = if (source.isPrivate) null else tabId to plainLink,
        )
        // A background tab has no WebView yet, and the transport needs one now.
        val webView = webViews[id] ?: pool.ensureLive(id) ?: run { if (background) closeTab(id); return false }
        markActivation(id) // opened by a tap: its first redirects may start an app
        (resultMsg.obj as? WebView.WebViewTransport)?.webView = webView
        resultMsg.sendToTarget()
        if (background) {
            update(id) { it.copy(openerId = opener) }
            pool.lastUsed[id] = SystemClock.elapsedRealtime() // not the first to go to sleep while the page loads in it
            pool.loadingTransports += id // and never at all before the first load ends (maxLive 2 with a full split would pick it)
            pool.enforceSleepPolicy()
            showMessage(str(R.string.link_opened_background), str(R.string.message_switch)) { switchTo(id) }
        }
        return true
    }

    /**
     * A tab's renderer process died ([MonoWebViewClient.onRenderProcessGone]). Its WebView is unusable: it is dropped
     * here (the app must survive). A tab on screen shows "page closed, reload"; others just sleep and load their URL
     * when shown again. Nothing is recreated automatically, so a renderer that keeps dying cannot loop.
     */
    override fun onRendererGone(tabId: Long, didCrash: Boolean) {
        val webView = webViews.remove(tabId) ?: return
        android.util.Log.w(TAG, "renderer of tab $tabId gone (crash=$didCrash)")
        elementPicker.forgetTab(tabId)
        media.onRendererGone(tabId)
        cancelDialogsOf(tabId)
        _loadProgress.update { it - tabId }
        zoomControl.forgetPinch(tabId)
        pendingBlocked.remove(tabId)
        _blocked.update { it - tabId }
        pool.discardDead(tabId, webView)
        if (_glance.value?.id == tabId) {
            closeGlance()
            return
        }
        // Whatever state was saved for it is older than the page it showed.
        pool.markStale(tabId)
        val shown = tabId in visibleTabIds
        val gone = if (didCrash) PageGone.CRASHED else PageGone.KILLED
        // No history any more: system Back must not be swallowed by a page that cannot go back (it closes / leaves).
        update(tabId) {
            it.copy(sleeping = true, progress = 100, canGoBack = false, canGoForward = false, pageGone = if (shown) gone else PageGone.NONE)
        }
    }

    // --- The display the WebViews are drawn on (phone screen, Samsung DeX monitor; see WebViewPool) ---

    /**
     * The activity reports the display it is on (create, resume, configuration change). When the display or its density
     * changed since the WebViews were created (phone <-> DeX, display size setting), they are rebuilt.
     */
    fun onDisplayChanged(display: android.view.Display?, window: android.app.Activity? = null) = pool.onDisplayChanged(display, window)

    /** Releases the destroyed Activity reference from live WebView contexts (prevents leaks across recreations). */
    fun onActivityDestroyed(activity: android.app.Activity) = pool.detachActivity(activity)

    /** The WebView of a tab (rebuilt from saved state when the tab was sleeping). */
    fun webViewFor(id: Long): WebView? = pool.webViewFor(id)

    /** The features attached to every WebView the pool makes (and released again when it goes). */
    private fun webViewHooks() = object : WebViewHooks {
        override val visibleTabIds: Set<Long> get() = this@TabManager.visibleTabIds
        override val floatingTabId: Long? get() = media.floating.value

        override fun wire(tab: Tab, webView: MonoWebView, pageContext: PageThemeContext) = wireWebView(tab, webView)

        override fun releasing(id: Long) {
            elementPicker.forgetTab(id) // the WebView goes (sleep, rebuilt for a new window / profile): the page script goes with it
            media.clearTab(id)
            zoomControl.forgetPinch(id)
            cancelDialogsOf(id)
            pageCost.onReleasing(id)
        }

        override fun forgetWebView(webView: WebView) {
            fingerprint.forgetWebView(webView)
            gpc.forgetWebView(webView)
            thirdPartyCookies.forgetWebView(webView)
            pageMenus.forgetWebView(webView)
            zoomControl.forgetWebView(webView)
            userscriptControl.forgetWebView(webView)
            media.forgetWebView(webView)
            pageCost.forgetWebView(webView)
            dataSaver.forgetWebView(webView)
        }

        override fun closeGlance() = this@TabManager.closeGlance()
        override fun exitFullScreen() = media.exitFullScreen()
    }

    /**
     * Attaches the features to a WebView the pool has just made (base settings, profile and clients are the pool's):
     * bridges, listeners, document-start scripts, mute, userscripts. New per-WebView features are wired here.
     */
    private fun wireWebView(tab: Tab, webView: MonoWebView) {
        webView.onUserTap = { markActivation(tab.id) }
        webView.keepPlayingInBackground = { media.keepsPlaying(tab.id) }
        webView.settings.textZoom = zoomControl.siteTextZoom(tab.isPrivate, tab.url)
        dataSaver.apply(tab.id, webView, tab.url)
        downloadControl.wire(tab.id, webView)
        media.wire(tab.id, webView)
        pageCost.wire(tab.id, webView)
        zoomControl.syncPageZoomScript(webView, tab.isPrivate)
        webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            thirdPartyCookies.onDownload(tab.id, webView) // no page came of it: the one on screen keeps its own switch
            startDownload(tab.id, url, userAgent, contentDisposition, mimeType)
        }
        webView.setFindListener { ordinal, matches, _ -> onFindResult(tab.id, ordinal, matches) }
        webView.setOnLongClickListener { webView.pickerLocked || pageMenus.handleLongPress(tab.id, webView) }
        webView.onSecondaryClick = { if (!webView.pickerLocked) pageMenus.handleMouseSecondary(tab.id, webView) }
        webView.onDropPermissions = { host?.requestDropPermissions(it) }
        webView.acceptsDrops = { privateSession.pageAcceptsDrop(tab.id) }
        // The picker's document-start script goes in before the page menu's: its listeners are the first on the page.
        elementPicker.wire(tab, webView)
        // The page's real context menu (links, pictures, text, the page). The Glance gets it here too, before its first load:
        // adding a message listener / document-start script to a WebView that already shows a page (as adopting the Glance
        // into a tab used to) crashes the WebView natively on some devices (SIGSEGV in libwebviewchromium). While the Glance
        // is a preview its reports are ignored (not a visible tab), so it behaves as before.
        pageMenus.installBridge(tab.id, webView)
        webView.onMiddleClick = { if (!webView.pickerLocked) pageMenus.handleMouseLink(tab.id, webView, background = true) }
        // A touch or click in a pane of a split focuses it (the active tab is always the focused pane's).
        webView.onTouchDown = { if (tab.id != _activeTabId.value && tab.id in visibleTabIds) activate(tab.id) }
        webView.onWheelZoom = { up ->
            // Same step table and per-site store as Ctrl+= / Ctrl+- (a page being shown, not a tab in the background).
            if (tab.id in visibleTabIds) setSitePageZoom(tab.id, com.voluene.monobrowser.ui.browser.pageZoomStep(sitePageZoom(tab.id), up))
        }
        webView.setOnScrollChangeListener { _, _, scrollY, _, oldScrollY -> onScrolled(tab.id, scrollY - oldScrollY, scrollY) }
        highlightControl.wire(tab, webView)
        if (tab.muted) media.applyMute(tab.id, webView, true)
        userscriptControl.wire(tab.isPrivate, webView)
        fingerprint.sync(webView, tab.isPrivate, tab.url)
        thirdPartyCookies.sync(webView, tab.isPrivate, tab.url)
        gpc.sync(webView)
    }

    // --- Page menu actions ---

    /** "Copy" of the selection or any text (no address cleaning). */
    fun copyText(text: String) {
        val clipboard = getApplication<Application>().getSystemService(ClipboardManager::class.java)
        clipboard?.setPrimaryClip(ClipData.newPlainText(null, text))
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) toast(R.string.page_menu_copied)
    }

    /** "Search for": the selection in the default engine, in a new tab (private when the tab is). */
    fun searchInNewTab(tabId: Long, query: String) {
        val text = PageMenuLogic.searchQuery(query)
        if (text.isEmpty()) return
        openLink(UrlUtils.buildSearchUrl(text, settingsFile.value.searchTemplate).let(::cleanUrl), tabId, background = false, forcePrivate = false)
    }

    /** "Open as link": a selection that looks like an address, in a new tab. */
    fun openSelectionLink(tabId: Long, selection: String) {
        val url = DropIntake.linkIn(selection)?.let(::cleanUrl) ?: return
        if (UrlUtils.isHttpUrl(url)) openLink(url, tabId, background = false, forcePrivate = false)
    }

    fun selectAllInPage(tabId: Long) {
        webViews[tabId]?.let { w ->
            runCatching {
                w.evaluateJavascript(
                    "(function(){try{var s=getSelection(),r=document.createRange();r.selectNodeContents(document.body||document.documentElement);s.removeAllRanges();s.addRange(r)}catch(e){}})()", null,
                )
            }
        }
    }

    // --- Userscripts (see UserscriptController) ---

    val userscripts get() = userscriptControl.userscripts

    /** Adds a script from text (pasted or read from a file); false when it is not a userscript. */
    fun addUserscript(source: String): Boolean = userscriptControl.addUserscript(source)

    /** Reads a `.user.js` picked with the system file picker (off the main thread), then adds it. */
    fun addUserscriptFrom(uri: Uri) = userscriptControl.addUserscriptFrom(uri)

    fun setUserscriptEnabled(id: String, enabled: Boolean) = userscriptControl.setUserscriptEnabled(id, enabled)

    fun removeUserscript(id: String) = userscriptControl.removeUserscript(id)

    /** Saves the user's own adblock rules (off the main thread) and rebuilds the engine with them. */
    fun saveUserRules(text: String) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { adBlocker.writeUserRules(text) }
            toast(if (ok) R.string.adblock_rules_saved else R.string.adblock_rules_failed)
        }
    }

    /** "Desktop site" on/off for a tab; the page is reloaded with the new user agent. */
    fun toggleDesktopMode(id: Long) {
        val tab = _tabs.value.firstOrNull { it.id == id } ?: return
        val desktop = !tab.desktopMode
        update(id) { it.copy(desktopMode = desktop) }
        webViews[id]?.let { webView ->
            appearance.applyDesktopMode(webView, desktop)
            // A mobile host (m.youtube.com) is replaced by its desktop host; turning it off just reloads (sites redirect back).
            val mobileUrl = webView.url?.takeIf { desktop }?.let { DesktopMode.desktopUrl(it) }
            if (mobileUrl != null) loadMain(id, webView, mobileUrl) else reload(id)
        }
        schedulePersist()
        toast(if (desktop) R.string.desktop_mode_on else R.string.desktop_mode_off)
    }

    /** Opening a private tab on a WebView without profiles: the user is told once per private session (see [privateWarning]). */
    private val _privateWarning = MutableStateFlow(false)
    val privateWarning: StateFlow<Boolean> = _privateWarning.asStateFlow()

    fun dismissPrivateWarning() { _privateWarning.value = false }

    /** Private tabs share cookies/storage with normal tabs (old WebView without MULTI_PROFILE). */
    val privateTabsShareData: Boolean get() = pool.privateTabsShareData

    override fun onCleared() {
        ai.shutdown()
        pageCost.close()
        dataSaver.close()
        identity.close()
        backup.close()
        if (com.voluene.monobrowser.BuildConfig.DEBUG) android.util.Log.d("MonoExit", "TabManager.onCleared")
        downloadControl.close()
        if (webMedia.control === this) webMedia.control = null
        if (monoApp.exitCleaner === exitCleaner) monoApp.exitCleaner = null
        monoApp.updaterIfStarted?.let { if (it.notificationGate === updateGate) it.notificationGate = null }
        handoff.detach(handoffControl)
        handoffControl.shutdown()
        flush()
        val privateIds = _tabs.value.filter { it.isPrivate }.map { it.id }.toSet() + listOfNotNull(_glance.value?.takeIf { it.isPrivate }?.id)
        val hadPrivate = privateIds.isNotEmpty()
        // Like closing a tab: detached from its parent first, then destroyed (a still-parented WebView left Chromium's
        // memory callbacks half torn down; the process crashed in WebView's onTrimMemory ~1 s after Exit).
        pool.destroyAll(privateIds)
        // Private tabs are never kept: their cookies and storage go with them.
        if (hadPrivate) downloads.endPrivateSession()
        if (hadPrivate) pool.deletePrivateProfile()
        if (hadPrivate && !pool.hasPrivateProfile && settingsFile.value.privateClearShared) privacy.clearSharedWebData()
    }

    /** Workspaces and tabs from a backup: tabs arrive asleep (they load when shown); private tabs here are kept. */
    private fun restoreSessionFromBackup(theirs: SessionData, replace: Boolean) {
        val ours = _tabs.value.filterNot { it.isPrivate }.map { PersistedTab(it.id, it.url, it.title, false, it.neverSleep, it.workspaceId, it.desktopMode, it.pinned) }
        // Replace: a blank tab keeps the screen while the old ones close (closing the active tab would wake its
        // neighbours). Opened before the restored tabs get their ids (from nextId on), so no id is shared.
        val keep: Long? = if (replace) newTab(workspaceId = WorkspaceOps.MAIN_ID, blank = true) else null
        val (merged, added) = com.voluene.monobrowser.backup.BackupCodec.mergeSession(_workspaces.value, ours, theirs, nextId, replace)
        val workspaces = WorkspaceOps.normalize(merged)
        _archivedTabs.value = TabArchive.merge(_archivedTabs.value, theirs.archived, replace)
        val known = workspaces.map { it.id }.toSet()
        if (replace) {
            _tabs.value.filter { !it.isPrivate && it.id != keep }.map { it.id }.forEach(::closeTab)
            _workspaces.value = workspaces
            // Private tabs of a workspace that is gone move to the main one.
            _tabs.update { list -> list.map { if (it.workspaceId !in known) it.copy(workspaceId = WorkspaceOps.MAIN_ID) else it } }
            activeByWorkspace.keys.retainAll(known)
            splitControl.endUnknownWorkspaces(known)
        } else {
            _workspaces.value = workspaces
        }
        if (added.isNotEmpty()) {
            nextId = maxOf(nextId, added.maxOf { it.id } + 1)
            _tabs.update { list ->
                TabOrder.normalize(list + added.map {
                    Tab(id = it.id, title = it.title, url = it.url, neverSleep = it.neverSleep, sleeping = true, workspaceId = it.workspaceId, desktopMode = it.desktopMode, pinned = it.pinned)
                }) { it.pinned }
            }
            // Replace: the restored main workspace's first tab takes over from the blank placeholder.
            if (keep != null) {
                val first = added.firstOrNull { it.workspaceId == WorkspaceOps.MAIN_ID } ?: added.first()
                activate(first.id)
                closeTab(keep)
            }
        }
        if (replace) {
            // A clean slate: the replaced tabs are not offered back as "recently closed".
            lastClosed = null
            _recentlyClosed.value = emptyList()
        }
        // The current workspace must be one that exists (the replaced list may not have it).
        if (_currentWorkspaceId.value !in known) {
            _currentWorkspaceId.value = tab(_activeTabId.value)?.workspaceId?.takeIf { it in known } ?: WorkspaceOps.MAIN_ID
            splitControl.publish(_currentWorkspaceId.value)
        }
        schedulePersist()
    }

    private val backup = BackupController(
        core, monoApp, bookmarkFile, zoomControl, siteThemes, adBlocker, userscripts, notes, highlightFile,
        updateSettings = { transform -> updateSettings(transform) },
        snapshot = { snapshot() },
        restoreSessionFromBackup = { theirs, replace -> restoreSessionFromBackup(theirs, replace) },
    )
    val backupBusy: StateFlow<Boolean> = backup.backupBusy

    /** Writes a full backup to [uri] (see [BackupController.exportBackup]). */
    fun exportBackup(uri: Uri, includeHistory: Boolean) = backup.exportBackup(uri, includeHistory)

    /** Restores a backup from [uri]: merged into what is here, or replacing it (see [BackupController.importBackup]). */
    fun importBackup(uri: Uri, replace: Boolean) = backup.importBackup(uri, replace)

    /** Sync through a file in the user's cloud (see [createSyncManager]). */
    val sync = createSyncManager(core, bookmarkFile, readingList, notes) { transform -> updateSettings(transform) }

    /** The user picked (or created) the sync file. */
    fun useSyncFile(picked: Uri) {
        if (!sync.adopt(picked)) return toast(R.string.sync_error_access)
        updateSettings { it.copy(syncUri = picked.toString()) }
        sync.sync(force = true)
    }

    fun stopSync() {
        sync.release(settingsFile.value.syncUri)
        updateSettings { it.copy(syncUri = "") }
    }

    // --- Memory pressure ---

    /** `onTrimMemory`: what to give back depends on how bad it is (see [MemoryBudget.trimAction]). */
    fun onTrimMemory(level: Int) {
        when (MemoryBudget.trimAction(level)) {
            MemoryBudget.Trim.NONE -> Unit
            MemoryBudget.Trim.DROP_PREVIEWS -> {
                previewCache.dropPreviews()
                com.voluene.monobrowser.media.Artwork.clearCache()
                startBackground.trimMemory()
            }
            MemoryBudget.Trim.SLEEP_BACKGROUND -> onLowMemory()
        }
    }

    /**
     * The system is short of memory: drop the tab previews and put every tab that is not on screen to sleep (its
     * state is saved and it wakes when shown). Tabs marked "never sleep", private tabs and tabs playing media stay.
     */
    fun onLowMemory() {
        previewCache.clear()
        com.voluene.monobrowser.media.Artwork.clearCache()
        startBackground.trimMemory()
        val visible = visibleTabIds
        webViews.keys.toList().forEach { id ->
            val tab = _tabs.value.firstOrNull { it.id == id } ?: return@forEach
            if (id in visible || id == media.floating.value || tab.neverSleep || tab.pinned || tab.isPrivate) return@forEach
            val webView = webViews[id] ?: return@forEach
            media.isPlaying(webView) { playing -> if (!playing && id !in visibleTabIds) pool.sleep(id) }
        }
    }

    // --- Background work: pause what nobody sees, unless it is playing sound or video ---

    /**
     * The app went to the background (or came back). In the background JavaScript timers of all tabs are paused
     * (WebView.pauseTimers is process-wide) unless some tab plays media, and the visible tab is paused too.
     */
    fun onAppVisible(visible: Boolean) {
        // Pick up what other devices changed when coming back (rate-limited); push on leave only when local data changed.
        sync.onAppVisible(visible)
        handoff.onAppVisible(visible)
        if (visible == media.appVisible) return
        privateSession.onAppVisible(visible)
        media.onAppVisible(visible)
        pageCost.onAppVisible(visible)
        // The tabs on screen were in use until the app was left; coming back, the others may be due for the archive.
        touchTabs(visibleTabIds)
        if (visible) archiveInactiveTabs()
    }

    // --- Persistence ---

    private fun snapshot(): SessionData {
        val persisted = _tabs.value.filterNot { it.isPrivate || it.showsLocalDocument }
            .map {
                PersistedTab(
                    it.id, errorUrls[it.id] ?: it.url, it.title, isPrivate = false, neverSleep = it.neverSleep,
                    workspaceId = it.workspaceId, desktopMode = it.desktopMode, pinned = it.pinned,
                    lastActiveAt = lastActiveAt.getOrPut(it.id) { System.currentTimeMillis() },
                )
            }
        // A private tab is not saved: fall back to the last normal tab of the same workspace, then to any normal one.
        val active = listOf(_activeTabId.value, activeByWorkspace[_currentWorkspaceId.value] ?: 0L, lastNormalActive)
            .firstOrNull { id -> persisted.any { it.id == id } } ?: 0L
        return SessionData(
            tabs = persisted,
            activeTabId = active,
            nextTabId = nextId,
            recentlyClosed = _recentlyClosed.value,
            workspaces = _workspaces.value,
            currentWorkspaceId = _currentWorkspaceId.value,
            activeTabIdByWorkspace = activeByWorkspace.filter { (_, tabId) -> persisted.any { it.id == tabId } },
            // Normal tabs only; SessionCodec.sanitize drops an entry whose tabs are gone, private or in another workspace.
            splitByWorkspace = splitControl.persisted(),
            usedOrder = TabMru.retain(_usedOrder.value, persisted.map { it.id }.toSet()),
            archived = _archivedTabs.value,
        )
    }

    private fun schedulePersist() = sessionPersistence.schedule()

    /**
     * Saves everything now (Activity stopped / ViewModel cleared): the session and the WebView state of live tabs are
     * captured here (cheap, in memory) and written by the background writer, which outlives this ViewModel. The process
     * is not killed the moment `onStop` returns, so the main thread does not wait for storage (old phones' eMMC took
     * 0.3-1 s here with an fsync per file).
     */
    fun flush() {
        // The session first and on its own lane: it never waits behind the tab state blobs.
        sessionPersistence.saveNow()
        _tabs.value.filter { !it.isPrivate }.forEach { tab -> webViews[tab.id]?.let { pool.saveTabStateIfDirty(tab.id, it) } }
        previewCache.flush()
        notes.flushAsync(persist) // queued on the persist lane (never blocks main thread with fsync; Exit drain waits for it)
        monoApp.blockStats.flush() // queued on the persist lane (the Exit drain waits for it)
        monoApp.siteCost.flush()
    }

    // --- Events from WebViews (main thread, except onBlocked which may come from IO threads) ---

    private fun update(id: Long, transform: (Tab) -> Tab) = core.update(id, transform)

    /** A tab of the list or the glance (which has the same event plumbing but is not in the list). */
    private fun tab(id: Long): Tab? = core.tab(id)

    override fun onNavigationRequest(tabId: Long, url: String) {
        loadGuard.onNavigationRequest(tabId, url)
        syncSitePrivacy(tabId, url) // before the page commits: its document-start script is the one for its site
        appearance.applyPageTheme(tabId, url)
        dataSaver.apply(tabId, url)
        zoomControl.applyTextZoom(tabId, url)
    }

    override fun onPageStarted(tabId: Long, url: String) {
        pool.restoring.remove(tabId) // a load that started on its own wins over a saved state still being read
        pool.markStateDirty(tabId)
        elementPicker.onPageStarted(tabId) // a new document (also a reload of the same URL): what was picked is gone
        appearance.applyPageTheme(tabId, url)
        dataSaver.apply(tabId, url)
        if (errorUrls[tabId] != url) errorUrls.remove(tabId)
        pendingBlocked[tabId]?.set(0) // counts of the previous page
        if (_blocked.value.containsKey(tabId)) _blocked.update { it - tabId }
        media.clearTab(tabId) // a new page: the old one's media is gone
        zoomControl.onPageStarted(tabId, url)
        dropPageEndReserve(tabId) // a new document: it starts at its top, however far down the old one was
        _stripColors.update { it - tabId }
        val bypassed = loadGuard.onPageStarted(tabId, url)
        val keepTitle = errorUrls[tabId] == url
        _loadProgress.update { it + (tabId to 0) }
        update(tabId) {
            val next = it.copy(url = url, title = if (keepTitle) it.title else "", blockedCount = 0, progress = 0, readerAvailable = false, certBypassed = bypassed)
            // A file without a <title> keeps its name.
            if (next.showsLocalDocument) next.copy(title = next.localName.orEmpty()) else next
        }
        if (tabId == _activeTabId.value) showBar()
    }

    override fun onPageCommitted(tabId: Long, view: WebView, url: String) = thirdPartyCookies.onCommit(tabId, view, url)

    override fun onPageFinished(tabId: Long, url: String) {
        thirdPartyCookies.onLoadEnded(tabId, url)
        pool.markStateDirty(tabId)
        update(tabId) { it.copy(url = url, progress = 100) }
        identity.onPageFinished(tabId, url)
        if (pool.loadingTransports.remove(tabId)) { pool.enforceSleepPolicy(); pool.rebuildStaleTransport(tabId) }
        // Without document-start scripts the media script goes in when the page has loaded; the mute after it.
        if (!WebViewSupport.has(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            webViews[tabId]?.let { runCatching { it.evaluateJavascript(com.voluene.monobrowser.media.WebMediaHub.SCRIPT, null) } }
        }
        media.reapplyFallbackMute(tabId)
        zoomControl.applyPageZoomOnLoad(tabId)
        userscriptControl.runFallbackUserscripts(tabId, url)
        pageMenus.injectFallback(tabId)
        pageCost.injectFallback(tabId)
        zoomControl.applyPageScale(tabId, url)
        loadGuard.onPageFinished(tabId, url)
        reading.probeReader(tabId, url)
        reading.onPageFinished(tabId, url)
        highlightControl.onPageFinished(tabId, url)
        elementPicker.onNavigated(tabId, url)
        historyRecorder.onPageFinished(tabId, url)
        if (!dataSaver.active.value) faviconFetcher.onPageFinished(tabId, url) // the sharper icon is an extra download
        handoffControl.onPageFinished(tabId)
        samplePageStrip(tabId)
        releaseLocalDocument(tabId, url)
        schedulePersist()
    }

    /**
     * The tab moved on from its file to a web page: the held text (up to 10 MB and more) goes. Back within the live
     * WebView still shows the file from its own history.
     */
    private fun releaseLocalDocument(tabId: Long, url: String) {
        if (!UrlUtils.isHttpUrl(url) || tabId !in pool.localDocuments) return
        // Posted behind the error page of a failed load (also posted): a link that went nowhere keeps the file.
        webViews[tabId]?.post {
            if (tabId !in errorUrls && UrlUtils.isHttpUrl(tab(tabId)?.url.orEmpty())) pool.localDocuments.remove(tabId)
        }
    }

    override fun onHistoryUpdated(tabId: Long, url: String) {
        pool.markStateDirty(tabId)
        loadGuard.onHistoryUpdated(tabId, url)
        highlightControl.onHistoryUpdated(tabId, url)
        elementPicker.onNavigated(tabId, url)
        historyRecorder.onRouteChanged(tabId, url)
        // A single-page app swapped its view: once it has drawn, if the strip is on screen now.
        if (tabId == _activeTabId.value && _pageReserve.value) mainHandler.postDelayed({ samplePageStrip(tabId) }, STRIP_SPA_DELAY_MS)
    }

    override fun onNavState(tabId: Long, url: String?, canGoBack: Boolean, canGoForward: Boolean) {
        // The pages of other identities (other WebViews) count: back / forward may cross to one of them.
        val (back, forward) = identity.navFlags(tabId, canGoBack, canGoForward)
        update(tabId) { it.copy(url = url ?: it.url, canGoBack = back, canGoForward = forward) }
    }

    override fun interceptCrossSite(tabId: Long, url: String, method: String, headers: Map<String, String>): Boolean {
        val webView = webViews[tabId] ?: return false
        val referer = headers.entries.firstOrNull { it.key.equals("Referer", ignoreCase = true) }?.let { mapOf("Referer" to it.value) }.orEmpty()
        if (identity.takeOver(tabId, webView, url, method, referer)) return true
        // A link or a script moved on in this WebView (not a history step): pages stored ahead of it are gone.
        identity.onNewNavigation(tabId, typed = false)
        return false
    }

    override fun onIcon(tabId: Long, url: String?, icon: Bitmap) = historyRecorder.onIcon(tabId, url, icon)

    override fun onTitle(tabId: Long, title: String) {
        if (tabId in errorUrls) return // keep the error page title
        // Without a <title> the WebView reports the blank address as one: the file keeps its name.
        if (tab(tabId)?.showsLocalDocument == true && (title.isBlank() || UrlUtils.isAboutBlankUrl(title) || title.startsWith("data:"))) return
        update(tabId) { it.copy(title = title) }
        historyRecorder.onTitle(tabId, title)
        schedulePersist()
    }

    private val _loadProgress = MutableStateFlow<Map<Long, Int>>(emptyMap())
    /** Live load percentage per tab (read by the progress lines only, in their draw phase). */
    val loadProgress: StateFlow<Map<Long, Int>> = _loadProgress.asStateFlow()

    private val _pageVisible = MutableSharedFlow<Long>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** Tab ids whose page just showed its first content (a page swipe keeps the neighbour's preview until then). */
    val pageVisible: SharedFlow<Long> = _pageVisible.asSharedFlow()

    override fun onPageCommitVisible(tabId: Long) {
        _pageVisible.tryEmit(tabId)
        media.reapplyFallbackMute(tabId)
        zoomControl.applyPageZoomOnLoad(tabId)
    }

    override fun onProgress(tabId: Long, progress: Int) {
        _loadProgress.update { it + (tabId to progress) }
        // The tab itself only changes when it starts or stops loading.
        val loading = progress < 100
        if (tab(tabId)?.isLoading != loading) {
            update(tabId) { it.copy(progress = if (loading) 0 else 100) }
            // A load from the start page or from a short page: the room given to what was there is not the new page's.
            if (loading && tabId == _activeTabId.value && !floatingBarAtTop) refreshPageReserve()
        }
    }

    // Blocked requests are reported from network threads, often hundreds per page: count them atomically and
    // publish the totals at most every BLOCKED_FLUSH_MS, on the main thread (no list copy per request, no races).
    private val pendingBlocked = java.util.concurrent.ConcurrentHashMap<Long, java.util.concurrent.atomic.AtomicInteger>()
    private val blockedFlushQueued = java.util.concurrent.atomic.AtomicBoolean(false)
    override fun onBlocked(tabId: Long) {
        pendingBlocked.getOrPut(tabId) { java.util.concurrent.atomic.AtomicInteger() }.incrementAndGet()
        if (blockedFlushQueued.compareAndSet(false, true)) mainHandler.postDelayed(::flushBlocked, BLOCKED_FLUSH_MS)
    }

    private fun flushBlocked() {
        blockedFlushQueued.set(false)
        val added = HashMap<Long, Int>()
        pendingBlocked.forEach { (id, counter) -> counter.getAndSet(0).takeIf { it > 0 }?.let { added[id] = it } }
        if (added.isEmpty()) return
        _blocked.update { old -> HashMap(old).apply { added.forEach { (id, n) -> this[id] = (this[id] ?: 0) + n } } }
    }

    // Kept out of the tab list (like the load progress): a flush 4x/s while a page loads must not recompose the whole
    // screen, only the small badges that read it.
    private val _blocked = MutableStateFlow<Map<Long, Int>>(emptyMap())
    /** Requests blocked on the page each tab shows. */
    val blockedCounts: StateFlow<Map<Long, Int>> = _blocked.asStateFlow()

    private fun updatePageReserve(webView: WebView?, density: Float): Boolean {
        // A page not laid out yet has no size to judge by.
        val page = (webView as? MonoWebView)?.takeIf { it.height > 0 } ?: return _pageReserve.value
        val distance = if (floatingBarAtTop) page.scrollY.coerceAtLeast(0) else page.distanceToEnd()
        val unsettled = !floatingBarAtTop && page.scrollY <= 0 && tab(_activeTabId.value)?.isLoading == true
        val next = PageEndReserve.next(_pageReserve.value, distance / density, unsettled)
        if (next && !_pageReserve.value) samplePageStrip() // the strip appears: the page may have changed its colour
        _pageReserve.value = next
        reservedTabs[_activeTabId.value] = next
        return next
    }

    /** Takes back the room at the page's end (bottom bar only: with a bar at the top a new page starts at that edge). */
    private fun dropPageEndReserve(tabId: Long) {
        if (floatingBarAtTop) return
        reservedTabs.remove(tabId)
        if (tabId == _activeTabId.value) _pageReserve.value = false
    }

    /** Looks at the active page again (it loaded, another tab came up): a page too short to scroll never reports a scroll. */
    fun refreshPageReserve() {
        if (!floatingBar || _barHiddenByUser.value) return
        val webView = webViews[_activeTabId.value] ?: return
        if (updatePageReserve(webView, pageDensity(webView))) {
            showBar()
            samplePageStrip()
        }
    }

    /** The window's density (the page's context is the application's and does not follow the app to another display). */
    private fun pageDensity(webView: WebView?): Float =
        webView?.let { (it.rootView?.context ?: it.context).resources.displayMetrics.density } ?: 1f

    override fun onScrolled(tabId: Long, dy: Int, scrollY: Int) {
        if (dy != 0) pool.markStateDirty(tabId)
        if (tabId != _activeTabId.value) return
        val floating = floatingBar
        if (!floating && settingsFile.value.alwaysShowBar && !_barHiddenByUser.value) return // always shown: no scroll work at all
        val webView = webViews[tabId]
        val density = pageDensity(webView)
        // The reserve keeps following the page while the bar is hidden on purpose, so it is right when the bar comes back.
        val reserved = floating && updatePageReserve(webView, density)
        if (_barHiddenByUser.value) return // hidden on purpose: scrolling does not bring it back
        if (settingsFile.value.alwaysShowBar) return
        // The docked panes' bars are always shown; the floating pill over both hides like over one page.
        if (!floating && split.value != null && splitAllowed.value) return
        barScroll.onScroll(dy, scrollY, _barHidden.value, SystemClock.uptimeMillis(), density, atEnd = reserved)?.let {
            _barHidden.value = it
            if (it) sampleBackdrop(tabId) else _pageBackdrop.value = null
        }
    }

    override fun onFindResult(tabId: Long, activeOrdinal: Int, matches: Int) {
        if (tabId != _activeTabId.value) return
        _find.update { it?.copy(active = if (matches > 0) activeOrdinal + 1 else 0, total = matches) }
    }

    // --- Bottom bar visibility ---

    fun showBar() {
        barHiddenMessage?.let(::dismissMessage) // its "Show" has nothing left to do
        barHiddenMessage = null
        barScroll.reset()
        _barHiddenByUser.value = false
        _barHidden.value = false
        _pageBackdrop.value = null
    }

    /** "Hide bar" (menu, palette): slides the bar away until [showBar] (see [barHiddenByUser]). */
    fun hideBarTemporarily() {
        if (_barHiddenByUser.value) return
        _barHiddenByUser.value = true
        _barHidden.value = true
        sampleBackdrop(_activeTabId.value)
        showMessage(str(R.string.bar_hidden_message), str(R.string.bar_show)) { showBar() }
        barHiddenMessage = message.value?.id
    }

    /** The "Bar hidden" message, taken away when the bar comes back some other way. */
    private var barHiddenMessage: Long? = null

    // --- Find in page ---

    /** Opens the find bar; when it is already open the query and matches stay and the field is focused again (Ctrl+F twice). */
    fun openFind() {
        showBar()
        _find.update { current -> current?.copy(focusEpoch = current.focusEpoch + 1) ?: FindState() }
    }

    fun findQuery(query: String) {
        val webView = webViews[_activeTabId.value]
        _find.update { FindState(query = query, focusEpoch = it?.focusEpoch ?: 0) }
        if (query.isEmpty()) webView?.clearMatches() else webView?.findAllAsync(query)
    }

    fun findNext(forward: Boolean) { webViews[_activeTabId.value]?.findNext(forward) }

    fun closeFind() {
        if (_find.value == null) return
        webViews[_activeTabId.value]?.clearMatches()
        _find.value = null
    }

    // --- Command palette data ---

    /** History matches for the palette (blocking IO: call from a background dispatcher). */
    fun paletteHistory(query: String): List<HistoryEntry> = historyRecorder.paletteHistory(query)

    // --- Per-site zoom (see ZoomController) ---

    /** Text size of the page a tab shows (menu, keyboard, the text size dialog). */
    fun siteTextZoom(tabId: Long): Int = zoomControl.siteTextZoom(tabId)

    /** True when the tab shows a web page whose site can have its own zoom (otherwise zoom changes the default). */
    fun hasSiteZoom(tabId: Long): Boolean = zoomControl.hasSiteZoom(tabId)

    /** Sets the text size of the tab's site (remembered for the site; private tabs: until the private session ends). */
    fun setSiteTextZoom(tabId: Long, zoom: Int) = zoomControl.setSiteTextZoom(tabId, zoom)

    /** "Reset zoom" of the site information: text size and pinch zoom of the site go back to the defaults. */
    fun resetSiteZoom(tabId: Long) = zoomControl.resetSiteZoom(tabId)

    /** Settings: forgets the zoom of every site. */
    fun resetAllSiteZoom() = zoomControl.resetAllSiteZoom()

    /** Page zoom of the page a tab shows, in percent (menu, keyboard, wheel). */
    fun sitePageZoom(tabId: Long): Int = zoomControl.sitePageZoom(tabId)

    /** Sets the page zoom of the tab's site (100 % = untouched pages). */
    fun setSitePageZoom(tabId: Long, percent: Int) = zoomControl.setSitePageZoom(tabId, percent)

    override fun onScaleChanged(tabId: Long, oldScale: Float, scale: Float, userZoom: Boolean) {
        if (media.onScaleChanged(tabId, oldScale, scale, userZoom)) return
        zoomControl.onScaleChanged(tabId, oldScale, scale, userZoom)
    }

    // --- Start page (see StartPageController) ---

    /** Most visited sites for the start page (blocking IO: call from a background dispatcher). */
    fun topSites(limit: Int = TopSites.DEFAULT_LIMIT): List<TopSite> = startPage.topSites(limit)

    /** Pages (distinct addresses) visited since local midnight (blocking IO: call from a background dispatcher). */
    fun pagesVisitedToday(): Int = startPage.pagesVisitedToday()

    /** Removes a site from the start page (it comes back only after "Restore removed sites"). */
    fun hideTopSite(host: String) = startPage.hideTopSite(host)

    fun isPinned(url: String): Boolean = startPage.isPinned(url)

    /** Pins a page to the start page, or unpins it. */
    fun togglePin(url: String, title: String) = startPage.togglePin(url, title)

    /** Copies the photo [uri] into the app as the start page background; [onDone] runs on the main thread. */
    fun setStartBackgroundFromUri(uri: android.net.Uri, onDone: (BackgroundResult) -> Unit) = startPage.setStartBackgroundFromUri(uri, onDone)

    /** Downloads [url] (http/https, size and time limited) as the start page background. */
    fun setStartBackgroundFromUrl(url: String, onDone: (BackgroundResult) -> Unit) = startPage.setStartBackgroundFromUrl(url, onDone)

    fun removeStartBackground() = startPage.removeStartBackground()

    // --- Page theme (independent of the browser UI theme; see PageAppearance) ---

    /** System night mode changed (pushed by the UI): restyle pages that follow the system. */
    fun setSystemDark(dark: Boolean) = appearance.setSystemDark(dark)

    /** Page theme for a WebView outside the tabs (see [PageAppearance.applyStandaloneTheme]). */
    fun applyStandalonePageTheme(webView: android.webkit.WebView, context: PageThemeContext, url: String, systemDark: Boolean) {
        appearance.setSystemDark(systemDark) // the caller may be ahead of [setSystemDark]
        appearance.applyStandaloneTheme(webView, context, url)
    }

    /** Menu / palette: sets (or with null clears) the page theme of the tab's site; private tabs only change memory. */
    fun setSiteTheme(tabId: Long, theme: SiteTheme?) = appearance.setSiteTheme(tabId, theme)

    // --- Workspaces ---

    private val mainWorkspaceLabel: String get() = str(R.string.workspace_main)

    fun workspaceName(workspace: Workspace): String = WorkspaceOps.displayName(workspace, mainWorkspaceLabel)

    /** Switches to the last active tab of the workspace; an empty workspace gets a new tab. */
    fun switchWorkspace(id: String): Boolean {
        if (_workspaces.value.none { it.id == id }) return false
        if (id == _currentWorkspaceId.value) return true
        val target = WorkspaceTabs.restoreTarget(_tabs.value, id, activeByWorkspace[id])
        if (target != null) activate(target) else newTab(workspaceId = id)
        return true
    }

    /** Creates a workspace and switches to it. Null at the limit. */
    fun createWorkspace(name: String?, icon: String? = null): Workspace? {
        val added = WorkspaceOps.add(
            _workspaces.value, name, icon, str(R.string.workspace_default_name), mainWorkspaceLabel,
        )
        if (added == null) {
            toast(R.string.workspace_limit)
            return null
        }
        val (list, workspace) = added
        _workspaces.value = list
        switchWorkspace(workspace.id)
        schedulePersist()
        return workspace
    }

    fun updateWorkspace(id: String, name: String? = null, icon: String? = null) {
        // The localised default name of the main workspace is stored as "" so it follows the language.
        val stored = if (id == WorkspaceOps.MAIN_ID && name?.trim() == mainWorkspaceLabel) "" else name
        WorkspaceOps.update(_workspaces.value, id, stored, icon)?.let {
            _workspaces.value = it
            schedulePersist()
        }
    }

    fun moveWorkspace(id: String, delta: Int) {
        WorkspaceOps.move(_workspaces.value, id, delta)?.let {
            _workspaces.value = it
            schedulePersist()
        }
    }

    /** Deletes a workspace (not the main one). Its tabs are closed or join the main workspace. */
    fun deleteWorkspace(id: String, closeTabs: Boolean) {
        val remaining = WorkspaceOps.remove(_workspaces.value, id) ?: return
        if (_currentWorkspaceId.value == id) switchWorkspace(WorkspaceOps.MAIN_ID)
        if (closeTabs) {
            WorkspaceTabs.inWorkspace(_tabs.value, id).forEach { closeTab(it.id) }
        } else {
            _tabs.update { TabOrder.normalize(WorkspaceTabs.moveAll(it, id)) }
        }
        activeByWorkspace.remove(id)
        splitControl.end(id)
        _workspaces.value = remaining
        schedulePersist()
    }

    fun moveTabToWorkspace(tabId: Long, workspaceId: String) {
        val tab = _tabs.value.firstOrNull { it.id == tabId } ?: return
        val target = _workspaces.value.firstOrNull { it.id == workspaceId } ?: return
        if (tab.workspaceId == workspaceId) return
        val source = tab.workspaceId
        // A tab of a split leaves its workspace: the split ends and the other tab stays (in front when this one was).
        val splitSurvivor = splitControl.survivorOf(source, tabId)
        if (splitSurvivor != null) splitControl.end(source)
        _tabs.update { TabOrder.normalize(WorkspaceTabs.moveTab(it, tabId, workspaceId)) }
        if (activeByWorkspace[source] == tabId) activeByWorkspace.remove(source)
        if (_activeTabId.value == tabId) {
            // Stay in the source workspace: another of its tabs (or a new one) becomes active.
            val fallback = splitSurvivor ?: WorkspaceTabs.restoreTarget(_tabs.value, source, null)
            if (fallback != null) activate(fallback) else newTab(workspaceId = source)
        }
        schedulePersist()
        toast(R.string.workspace_moved, workspaceName(target))
    }

    // --- Glance (link preview) and link menu ---

    fun runLinkAction(state: LinkMenuState, action: LinkMenuAction) {
        pageMenus.dismissLinkMenu()
        when (action) {
            LinkMenuAction.OPEN_TAB -> openLink(state.url, state.sourceTabId, background = false, forcePrivate = false)
            LinkMenuAction.OPEN_BACKGROUND -> openLink(state.url, state.sourceTabId, background = true, forcePrivate = false)
            LinkMenuAction.OPEN_SPLIT -> openLinkInSplit(state.url, state.sourceTabId)
            LinkMenuAction.OPEN_PRIVATE -> openLink(state.url, state.sourceTabId, background = false, forcePrivate = true)
            LinkMenuAction.GLANCE -> openGlance(state.url, state.sourceTabId)
            LinkMenuAction.COPY -> copyToClipboard(state.url)
            LinkMenuAction.SHARE, LinkMenuAction.SHARE_IMAGE -> Unit // needs an Activity context: handled by the UI
            LinkMenuAction.SAVE_IMAGE -> state.imageUrl?.let { downloadControl.saveImage(state.sourceTabId, it) }
            LinkMenuAction.OPEN_IMAGE_TAB -> state.imageUrl?.let { openLink(it, state.sourceTabId, background = false, forcePrivate = false) }
            LinkMenuAction.OPEN_IMAGE_BACKGROUND -> state.imageUrl?.let { openLink(it, state.sourceTabId, background = true, forcePrivate = false) }
            LinkMenuAction.COPY_IMAGE -> state.imageUrl?.let(::copyToClipboard)
        }
    }

    /** New tab for a link; it lands in the workspace of the source tab and is private when the source is. */
    private fun openLink(url: String, sourceTabId: Long, background: Boolean, forcePrivate: Boolean) {
        val source = tab(sourceTabId)
        val isPrivate = LinkActions.opensPrivate(source?.isPrivate == true, forcePrivate)
        val id = newTab(
            isPrivate = isPrivate, url = url, background = background, workspaceId = source?.workspaceId ?: _currentWorkspaceId.value,
            openerId = sourceTabId.takeIf { !background && source != null && _tabs.value.any { it.id == sourceTabId } },
        )
        markActivation(id)
        if (background) showMessage(str(R.string.link_opened_background), str(R.string.message_switch)) { switchTo(id) }
    }

    /** Copies [text] and confirms with a toast. */
    fun copyToClipboard(text: String) {
        val text = cleanUrl(text)
        val clipboard = getApplication<Application>().getSystemService(ClipboardManager::class.java)
        clipboard?.setPrimaryClip(ClipData.newPlainText(null, text))
        // Android 13+ confirms copies itself.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) toast(R.string.link_copied)
    }

    // --- Glance (see GlanceController) ---

    /** Opens the preview sheet for [url]; replaces an open one (one glance at a time). */
    fun openGlance(url: String, sourceTabId: Long) = glanceControl.open(url, sourceTabId)

    /** The glance's WebView (null when none is open). */
    fun glanceWebView(): WebView? = glanceControl.webView()

    fun closeGlance() = glanceControl.close()

    /** "Open in tab": the glance's WebView becomes a real tab without reloading. */
    fun expandGlance() = glanceControl.expand()

    /** "Open in background": the same, but the current tab stays in front. */
    fun backgroundGlance() = glanceControl.background()

    // --- Site information (the lock in the address bar) ---

    /** What the site information sheet shows for a tab; null for pages that are not web pages. */
    data class SiteInfo(
        val origin: String,
        val host: String,
        val secure: Boolean,
        val certificateIssuer: String?,
        val certificateValidUntil: Long?,
        val permissions: List<SitePermissionStore.Decision>,
        /** Text size of this site (percent) and the default; the remembered pinch zoom factor, if any. */
        val textZoom: Int = 100,
        val defaultTextZoom: Int = 100,
        val pageScale: Float? = null,
        /** Page zoom of this site in percent (100 = none). */
        val pageZoom: Int = 100,
        /** The page was opened past a certificate warning ("Proceed anyway"). */
        val certBypassed: Boolean = false,
        /** The site's identity (separate identity per site is on); null when it is off or the tab is private. */
        val identity: IdentityInfo? = null,
        /** Fingerprint randomization is on in general (the sheet then offers a switch for this site) and whether it applies to this site. */
        val fingerprintAvailable: Boolean = false,
        val fingerprintActive: Boolean = false,
        /** The site is on the list the fingerprint noise leaves alone. */
        val fingerprintExcepted: Boolean = false,
        /** Pages of this site may use cookies of other sites. */
        val thirdPartyCookies: Boolean = false,
        /** A private tab: a session-only ad blocking, fingerprint or cookie switch is set for this site (cleared by "Reset all"). */
        val privateSwitches: Boolean = false,
        /** The page theme chosen for this site; null = the global setting. */
        val pageTheme: SiteTheme? = null,
        /** The site opens as "desktop site" (never for a private tab's own choice). */
        val desktopByDefault: Boolean = false,
        val isPrivate: Boolean = false,
    ) {
        val hasSiteZoom: Boolean get() = textZoom != defaultTextZoom || pageScale != null || pageZoom != 100
    }

    fun siteInfo(tabId: Long): SiteInfo? {
        val tab = tab(tabId) ?: return null
        val url = errorUrls[tabId] ?: tab.url
        val origin = SitePermissionStore.originOf(url) ?: return null
        val certificate = webViews[tabId]?.certificate?.takeIf { url.startsWith("https", ignoreCase = true) }
        return SiteInfo(
            origin = origin,
            host = SitePermissionStore.hostOf(origin).removePrefix("www."),
            secure = origin.startsWith("https://") && !tab.certBypassed,
            certificateIssuer = certificate?.issuedBy?.let { it.oName.ifBlank { it.cName } }?.ifBlank { null },
            certificateValidUntil = certificate?.validNotAfterDate?.time,
            permissions = storeFor(tabId).decisionsFor(origin),
            textZoom = zoomControl.siteTextZoom(tab.isPrivate, url),
            defaultTextZoom = settingsFile.value.textZoom,
            pageScale = zoomControl.pageScaleOf(tab.isPrivate, url),
            pageZoom = zoomControl.sitePageZoom(tab.isPrivate, url),
            certBypassed = tab.certBypassed,
            identity = identity.infoFor(tabId, url),
            fingerprintAvailable = fingerprint.enabled,
            fingerprintActive = fingerprint.isActiveFor(url, tab.isPrivate),
            fingerprintExcepted = SiteKey.ofUrl(url)?.let { it in settingsFile.value.fingerprintExceptions } == true,
            thirdPartyCookies = thirdPartyCookies.allowedFor(url, tab.isPrivate),
            privateSwitches = tab.isPrivate && adBlocker.privateOverrides.hasAnyFor(url, SiteKey.ofUrl(url)),
            pageTheme = siteThemes.lookup(HostUtils.hostOfUrl(url), forPrivate = tab.isPrivate),
            desktopByDefault = SiteDesktop.key(url)?.let { it in settingsFile.value.desktopSites } == true,
            isPrivate = tab.isPrivate,
        )
    }

    /** "Desktop site" of the site information: remembered for the site (not from a private tab) and applied to the tab. */
    fun setDesktopSite(tabId: Long, desktop: Boolean) {
        val tab = tab(tabId) ?: return
        val site = SiteDesktop.key(errorUrls[tabId] ?: tab.url) ?: return
        if (!tab.isPrivate) updateSettings { it.copy(desktopSites = SiteDesktop.with(it.desktopSites, site, desktop)) }
        desktopSiteOfTab[tabId] = site
        if (tab.desktopMode != desktop) toggleDesktopMode(tabId)
    }

    /**
     * "Reset all for this site": ad blocking on again, permissions forgotten, default zoom, page theme and desktop mode,
     * fingerprint protection and other sites' cookies as everywhere, and the [removed] elements back. Data the site stored and links between
     * sites' identities are not touched. The page reloads once, after the ad blocker has the restored elements.
     *
     * A private tab resets only what the private session keeps itself (its permissions, zoom, page theme, the tab's
     * desktop mode and the session-only ad blocking / fingerprint / cookie switches): saved exceptions and removed elements are
     * saved settings, which it leaves alone.
     */
    fun resetSite(tabId: Long, removed: List<com.voluene.monobrowser.elementpicker.RemovedElement>) {
        val tab = tab(tabId) ?: return
        val url = errorUrls[tabId] ?: tab.url
        val origin = SitePermissionStore.originOf(url) ?: return
        val host = HostUtils.hostOfUrl(url) ?: return
        // An exception may come from a parent domain (and there may be one for the host as well).
        var tries = 0
        if (tab.isPrivate) adBlocker.privateOverrides.clearAdblock(host)
        else while (adBlocker.exceptions.contains(host) && tries++ < 10) if (adBlocker.exceptions.toggleSite(host) != false) break
        val permissions = storeFor(tabId)
        permissions.decisionsFor(origin).forEach { permissions.forget(origin, it.permission) }
        zoomControl.resetSiteZoom(tabId)
        tries = 0
        while (siteThemes.lookup(host, forPrivate = tab.isPrivate) != null && tries++ < 10) siteThemes.set(host, null, forPrivate = tab.isPrivate)
        SiteKey.ofUrl(url)?.let { site ->
            if (tab.isPrivate) {
                adBlocker.privateOverrides.clearFingerprint(site)
                adBlocker.privateOverrides.clearCookies(site)
                fingerprint.reapplyAll()
                thirdPartyCookies.reapplyAll()
            } else if (site in settingsFile.value.fingerprintExceptions || site in settingsFile.value.thirdPartyCookieSites) {
                updateSettings { it.copy(fingerprintExceptions = it.fingerprintExceptions - site, thirdPartyCookieSites = it.thirdPartyCookieSites - site) }
            }
        }
        SiteDesktop.key(url)?.let { site ->
            if (!tab.isPrivate && site in settingsFile.value.desktopSites) updateSettings { it.copy(desktopSites = it.desktopSites - site) }
        }
        if (tab.desktopMode) {
            update(tabId) { it.copy(desktopMode = false) }
            webViews[tabId]?.let { appearance.applyDesktopMode(it, false) }
            schedulePersist()
        }
        elementPicker.restoreAll(tabId, removed) { restored ->
            // The rebuild takes a moment: a page the user went to meanwhile is not reloaded.
            if (tab(tabId)?.url == tab.url) reload(tabId)
            if (restored) toast(R.string.site_reset_done)
        }
    }

    fun forgetSitePermission(tabId: Long, origin: String, permission: SitePermission) = storeFor(tabId).forget(origin, permission)

    // --- Separate identity per site, fingerprint randomization (see IdentityController, FingerprintController) ---

    /** The WebView has profiles, so "separate identity per site" can be turned on (settings). */
    val identitySupported: Boolean get() = identity.supported

    /** The WebView can run document-start scripts, so fingerprint randomization can be turned on (settings). */
    val fingerprintSupported: Boolean get() = fingerprint.supported

    /** How many site profiles exist now (settings). */
    fun identityProfileCount(): Int = identity.profileCount()

    /** "Link to another site...": [input] shares the identity of the tab's site from now on. False when it is not a site. */
    fun linkIdentity(tabId: Long, input: String): Boolean = identity.link(tabId, input)

    /** "Clear this site's data": the identity of the tab's site starts empty (its tabs reload signed out). */
    fun clearIdentityData(tabId: Long) {
        if (identity.clearIdentityOf(tabId)) toast(R.string.identity_cleared)
    }

    /** "Clear all site identities" in settings. */
    fun clearAllIdentities() {
        identity.clearAll()
        toast(R.string.identity_cleared_all)
    }

    /** The fingerprint noise of the tab's site on / off (a list of sites it leaves alone); the page reloads to apply it. */
    fun setFingerprintForSite(tabId: Long, active: Boolean) {
        val tab = tab(tabId) ?: return
        val site = SiteKey.ofUrl(errorUrls[tabId] ?: tab.url) ?: return
        if (tab.isPrivate) {
            // Session only: the saved exceptions stay as they are.
            adBlocker.privateOverrides.setFingerprint(site, active)
            fingerprint.reapplyAll()
            reload(tabId)
            return
        }
        updateSettings { s ->
            s.copy(fingerprintExceptions = if (active) s.fingerprintExceptions - site else (s.fingerprintExceptions + site).distinct())
        }
        reload(tabId)
    }

    /** Cookies of other sites embedded in the pages of the tab's site: allowed or refused; the page reloads to apply it. */
    fun setThirdPartyCookiesForSite(tabId: Long, allowed: Boolean) {
        val tab = tab(tabId) ?: return
        val site = SiteKey.ofUrl(errorUrls[tabId] ?: tab.url) ?: return
        if (tab.isPrivate) {
            adBlocker.privateOverrides.setCookies(site, allowed)
            thirdPartyCookies.reapplyAll()
        } else {
            updateSettings { s ->
                s.copy(thirdPartyCookieSites = if (allowed) (s.thirdPartyCookieSites + site).distinct() else s.thirdPartyCookieSites - site)
            }
        }
        reload(tabId)
    }

    /** "Add to home screen": the launcher asks before it puts the icon there. */
    fun addToHomeScreen(url: String, label: String) {
        val app = getApplication<Application>()
        if (!HomeShortcut.supported(app)) return toast(R.string.home_shortcut_unsupported)
        viewModelScope.launch {
            val icon = withContext(Dispatchers.IO) {
                com.voluene.monobrowser.data.TopSites.hostKey(url)?.let(favicons::load)?.asAndroidBitmap()
            }
            if (!HomeShortcut.request(app, url, label, icon)) toast(R.string.home_shortcut_unsupported)
        }
    }

    // --- Reader view, read aloud, notes (see ReadingController) ---

    /** Extracts the active page's text; [onResult] gets null when the page is not an article (main thread). */
    fun extractArticle(tabId: Long, onResult: (ReaderArticle?) -> Unit) = reading.extractArticle(tabId, onResult)

    /** Read aloud for any page (menu): the article reader view would show, else the page's visible text. */
    fun readAloudPage(tabId: Long) = reading.readAloudPage(tabId)

    /** Every read-aloud start (menu, reader view); [tab] null = a saved (offline) article, which is not private. */
    fun readAloud(tab: Tab?, article: ReaderArticle, from: Int) = reading.readAloud(tab, article, from)

    /** Reads the selected text aloud (the article is the selection; a private tab's stays private). */
    fun readAloudSelection(tabId: Long, selection: String) = reading.readAloudSelection(tabId, selection)

    /** "Save for offline reading" without opening reader view. */
    fun saveForLater(tabId: Long, onShowList: () -> Unit) = reading.saveForLater(tabId, onShowList)

    /** "Save for offline": the tab's page as a web archive on its reading list entry (see [ReadingController.saveOffline]). */
    fun saveOffline(tabId: Long, onShowList: () -> Unit) = reading.saveOffline(tabId, onShowList = onShowList)

    /** The same for a list entry: its page is opened in a new tab and saved once it has loaded. */
    fun saveEntryOffline(url: String, onShowList: () -> Unit) {
        if (!UrlUtils.isHttpUrl(url)) return
        val id = newTab(url = url)
        reading.saveOfflineWhenLoaded(id, url, onShowList) // after newTab: its own navigation must not cancel this
    }

    /** Opens the page through Google Translate, into the phone's language. */
    fun translatePage(tabId: Long) = reading.translatePage(tabId)

    /** Appends the page (title + URL) to the most recent note; returns false for pages that must not be saved. */
    fun addPageToNote(tabId: Long): Boolean = reading.addPageToNote(tabId)

    /** Appends the selected text, with its page, to the most recent note (never from a private tab). */
    fun addSelectionToNote(tabId: Long, selection: String): Boolean = reading.addSelectionToNote(tabId, selection)

    // --- On-device AI: page summaries and model status (see AiController) ---

    private val ai = AiController(core, reading, notes, monoApp, privateLocked = { privateSession.locked.value })

    /** The AI sheet on screen (null = none). */
    val aiSheet: StateFlow<AiSheet?> get() = ai.sheet

    /** Whether this phone runs the on-device AI at all; entries for it are hidden until it is known to. */
    val aiSupport: StateFlow<AiSupport> get() = ai.support

    /** The model's status and download progress (settings). */
    val aiModel: StateFlow<com.voluene.monobrowser.ai.ModelState> get() = ai.tracker.state

    /** Language the AI summarizes in (the app's language, a bare code such as `pl`). */
    val aiLanguage: String get() = ai.language
    fun refreshAiSupport(force: Boolean = false) = ai.refreshSupport(force)
    fun refreshAiModel() = ai.refreshModel()
    fun downloadAiModel() = ai.downloadModel()
    fun openAi(tabId: Long) = ai.open(tabId)
    fun closeAi() = ai.close()
    fun onAiActiveTab(tabId: Long) = ai.onActiveTab(tabId)
    fun saveAiToNotes(): Boolean = ai.saveToNotes()
    fun readAiAloud() = ai.readAloud()

    // --- Bookmarks ---

    fun toggleBookmark(tabId: Long) {
        val tab = tab(tabId) ?: return
        if (tab.isPrivate || !UrlUtils.isHttpUrl(tab.url)) return
        val url = errorUrls[tabId] ?: tab.url
        var addedId: Long? = null
        bookmarkFile.update {
            if (BookmarkOps.findByUrl(it, url) != null) BookmarkOps.removeByUrl(it, url)
            else BookmarkOps.addBookmarkWithId(it, url, tab.title, null, System.currentTimeMillis()).also { added -> addedId = added.id }.data
        }
        // Only after adding (not removing): offer to file the new bookmark in a folder.
        addedId?.let { id -> showMessage(str(R.string.bookmark_added), str(R.string.bookmark_choose_folder)) { _folderPick.value = id } }
    }

    private val _folderPick = MutableStateFlow<Long?>(null)

    /** Id of the bookmark whose folder is being chosen (after "Added to bookmarks" -> "Folder"); null = no picker. */
    val folderPick: StateFlow<Long?> = _folderPick.asStateFlow()

    /** The folder picked last (process memory), listed first in the next picker; null = top level / none yet. */
    private var lastBookmarkFolder: Long? = null

    /** The folder to list first in the picker (see [BookmarkOps.folderChoicesLastFirst]). */
    val lastFolderChoice: Long? get() = lastBookmarkFolder

    fun closeFolderPick() { _folderPick.value = null }

    /** Moves the bookmark being filed into [folderId] (null = top level) and remembers the choice. */
    fun pickBookmarkFolder(folderId: Long?) {
        val id = _folderPick.value ?: return
        _folderPick.value = null
        lastBookmarkFolder = folderId
        bookmarkFile.update { BookmarkOps.moveBookmark(it, id, folderId) }
    }

    /** Creates a folder [name] and moves the bookmark being filed into it. */
    fun pickNewBookmarkFolder(name: String) {
        val id = _folderPick.value ?: return
        _folderPick.value = null
        var created: Long? = null
        bookmarkFile.update { data -> BookmarkOps.moveToNewFolder(data, id, name).also { created = it.second }.first }
        created?.let { lastBookmarkFolder = it }
    }

    fun editBookmarks(transform: (BookmarkData) -> BookmarkData) = bookmarkFile.update(transform)

    fun importBookmarks(text: String): Result<ImportResult> = runCatching {
        val entries = BookmarksIo.parseImport(text)
        val now = System.currentTimeMillis()
        lateinit var result: ImportResult
        bookmarkFile.update { current ->
            BookmarkOps.importInto(current, entries, now).also { result = it }.data
        }
        result
    }

    fun exportBookmarks(json: Boolean): String {
        val portable = BookmarkOps.toPortable(bookmarkFile.value)
        return if (json) BookmarksIo.exportJson(portable) else BookmarksIo.exportHtml(portable)
    }

    // --- Per-site adblock ---

    /** Menu toggle: disables/enables adblock for the tab's site and reloads it. Returns true when now disabled. */
    fun toggleAdblockForSite(tabId: Long): Boolean? {
        val tab = tab(tabId) ?: return null
        val host = HostUtils.hostOfUrl(errorUrls[tabId] ?: tab.url) ?: return null
        if (tab.isPrivate) {
            // Session only: the saved exception list is not touched; the override stays in memory until the last private tab closes.
            val wasOn = adBlocker.isEnabledFor(host, true)
            if (!adBlocker.privateOverrides.setAdblock(host, !wasOn)) return null
            reload(tabId)
            return wasOn
        }
        val result = adBlocker.exceptions.toggleSite(host)
        if (result != null) reload(tabId)
        return result
    }

    // --- Settings: privacy ---

    val sitePermissionList: List<SitePermissionStore.Decision> get() = dialogControl.permissionList

    fun forgetSitePermission(origin: String, permission: SitePermission) = dialogControl.forget(origin, permission)

    fun resetSitePermissions() = dialogControl.resetAll()

    /** "Clear browsing data": history is wiped on a background thread, WebView data on the main thread. */
    fun clearBrowsingData(history: Boolean, cookies: Boolean, cache: Boolean, siteStorage: Boolean, silent: Boolean = false) {
        if (history || cache) previewCache.deleteSaved() // they show the pages visited
        privacy.clearBrowsingData(history, cookies, cache, siteStorage, silent)
    }

    // --- Clear data on exit ---

    /**
     * Runs "Clear data on exit" (the user left on purpose: menu Exit, Back out of the only tab, app swiped away from
     * Recents). Nothing blocks the main thread: history is wiped on the app's persist lane with its own database
     * connection (this ViewModel is cleared right after an exit, which closes [history] and cancels its scope), cookies
     * asynchronously, tab state files on the blob lane. The private session always ends: private tabs and the Glance
     * are closed, which deletes the private profile (its cookies and storage). With "tabs" every tab (pinned too) is
     * closed without entering "Recently closed"; workspaces stay (emptied; each gets a new tab when it is opened again,
     * the main one has a blank tab now), and the empty session is handed to the session lane right away. Returns false
     * when the setting is off.
     */
    fun clearOnExit(): Boolean {
        val plan = privacy.exitPlan()
        if (!plan.any) return false
        closeGlance()
        if (plan.history) privacy.clearHistoryInBackground()
        privacy.clearWebData(plan.cookies, plan.cache, plan.siteStorage)
        if (plan.tabs) {
            splitControl.endAll()
            val fresh = newTab(workspaceId = WorkspaceOps.MAIN_ID, blank = true)
            _tabs.value.map { it.id }.filter { it != fresh }.forEach(::closeTab)
            lastClosed = null
            _recentlyClosed.value = emptyList()
            _archivedTabs.value = emptyList()
            activeByWorkspace.clear()
            activeByWorkspace[WorkspaceOps.MAIN_ID] = fresh
            previewCache.clear()
        } else {
            // Private tabs never outlive the app; closing the last one deletes the private profile. A blank tab takes
            // the place of an active private one (closing it would otherwise wake a neighbour or load the homepage).
            val privateIds = _tabs.value.filter { it.isPrivate }.map { it.id }
            if (privateIds.isNotEmpty()) {
                // A split with a private pane ends first, whichever pane has the focus (the normal pane stays, alone).
                val activeNow = _activeTabId.value
                val survivor = tab(activeNow)?.let { splitControl.pairOf(it.workspaceId) }?.other(activeNow)?.takeIf { it !in privateIds && tab(it) != null }
                splitControl.endWithTabs(privateIds.toSet())
                if (activeNow in privateIds) {
                    if (survivor != null) activate(survivor) else newTab(workspaceId = _currentWorkspaceId.value, blank = true)
                }
                privateIds.forEach(::closeTab)
                lastClosed = null
            }
        }
        // Last: a copy of a tab being left above arrives later and must not be written.
        if (plan.history || plan.cache || plan.tabs) previewCache.deleteSaved()
        sessionPersistence.saveNow()
        return true
    }

    // --- Page dialogs: permissions and JS alert/confirm/prompt (see DialogController) ---

    private fun cancelDialogsOf(tabId: Long) = dialogControl.cancelFor(tabId)

    private fun storeFor(tabId: Long) = dialogControl.storeFor(tabId)

    override fun showAlert(tabId: Long, origin: String, message: String, onClose: () -> Unit) =
        dialogControl.showAlert(tabId, origin, message, onClose)

    override fun showConfirm(tabId: Long, origin: String, message: String, onResult: (Boolean) -> Unit) =
        dialogControl.showConfirm(tabId, origin, message, onResult)

    override fun showPrompt(tabId: Long, origin: String, message: String, default: String, onResult: (String?) -> Unit) =
        dialogControl.showPrompt(tabId, origin, message, default, onResult)

    override fun requestSitePermissions(
        tabId: Long,
        origin: String,
        wanted: List<SitePermission>,
        onResult: (Set<SitePermission>) -> Unit,
    ) = dialogControl.requestSitePermissions(tabId, origin, wanted, onResult)

    // --- Error pages, HTTPS-Only, certificate warnings (see LoadGuard) ---

    override fun onLoadError(tabId: Long, failedUrl: String, kind: ErrorKind) {
        if (pool.loadingTransports.remove(tabId)) { pool.enforceSleepPolicy(); pool.rebuildStaleTransport(tabId) }
        reading.cancelPendingCopy(tabId)
        loadGuard.onLoadError(tabId, failedUrl, kind)
    }

    override fun onHttpError(tabId: Long) = reading.onHttpError(tabId)

    override fun upgradeNavigation(tabId: Long, url: String, isRedirect: Boolean): Boolean =
        loadGuard.upgradeNavigation(tabId, url, isRedirect)

    override fun onCertificateError(tabId: Long, url: String, problem: CertProblem, fingerprint: String?, mainFrame: Boolean, decide: (Boolean) -> Unit) =
        loadGuard.onCertificateError(tabId, url, problem, fingerprint, mainFrame, decide)

    override fun onAppLink(tabId: Long, url: String, hasGesture: Boolean) = loadGuard.onAppLink(tabId, url, hasGesture)

    // --- File chooser, external links, downloads, error pages ---

    override fun chooseFiles(callback: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean {
        val activityHost = host ?: return false
        activityHost.pickFiles(params) { callback.onReceiveValue(it) }
        return true
    }

    override fun openLinkInBackground(tabId: Long, url: String): Boolean {
        if (!UrlUtils.isHttpUrl(url) || tab(tabId) == null) return false
        openLink(url, tabId, background = true, forcePrivate = false)
        return true
    }

    /** A link tapped in a page: when it carries tracking parameters, load the clean URL instead. */
    override fun cleanNavigation(tabId: Long, url: String): Boolean {
        reading.cancelPendingCopy(tabId) // a tapped link: the user went elsewhere
        val clean = cleanUrl(url)
        if (clean === url) return false
        return loadMain(tabId, clean)
    }

    /** Opens the window in which a page may start an app after a user action on [tabId] (see [UserActivation]). */
    private fun markActivation(tabId: Long, pageUrl: String? = webViews[tabId]?.url) = externalLinks.markActivation(tabId, pageUrl)

    override fun openExternalLink(tabId: Long, action: LinkAction, hasGesture: Boolean): Boolean =
        externalLinks.openExternalLink(tabId, action, hasGesture)

    override fun startDownload(tabId: Long, url: String, userAgent: String?, contentDisposition: String?, mimeType: String?) =
        downloadControl.startDownload(tabId, url, userAgent, contentDisposition, mimeType)

    // --- Media playing in pages (see MediaController) ---

    /** The app is a floating video window: only the video is shown. */
    val pictureInPicture: StateFlow<Boolean> get() = media.pictureInPicture

    /** The video that a floating window would show: playing, in the current tab. */
    fun pictureInPictureVideo(requirePlaying: Boolean = true): com.voluene.monobrowser.media.WebMediaState? =
        media.pictureInPictureVideo(requirePlaying)

    /** What plays in the pages (for the floating window's play button and shape). */
    val mediaState: StateFlow<com.voluene.monobrowser.media.WebMediaState?> get() = media.state

    fun togglePlayback(tabId: Long) = media.togglePlayback(tabId)

    /** The tab shown in the floating video window over the browser (see [MediaController.floating]). */
    val floating: StateFlow<Long?> get() = media.floating

    /** Moves the playing video of the current tab into the floating window. False when nothing plays here. */
    fun canFloatVideo(): Boolean = media.canFloatVideo()
    fun floatVideo(): Boolean = media.floatVideo()

    /** Back to the floating tab, full size. */
    fun expandFloating() = media.expandFloating()

    /** The window's close button: playback stops, the tab stays where it was. */
    fun closeFloating() = media.closeFloating()

    /** A tab's WebView if it is live (never wakes a sleeping tab). */
    fun liveWebView(id: Long): WebView? = webViews[id]

    /** The floating tab's WebView (for the window); null when there is none. */
    fun floatingWebView(): WebView? = media.floatingWebView()

    fun enterPictureInPicture(): Boolean = media.enterPictureInPicture()

    /** The window became (or stopped being) a floating video window: the video fills the page meanwhile. */
    fun onPictureInPicture(active: Boolean) = media.onPictureInPicture(active)

    /** The floating window was closed (swiped away): like closing a video player, playback stops. */
    fun onPictureInPictureDismissed() = media.onPictureInPictureDismissed()

    override fun play(tabId: Long) = media.play(tabId)
    override fun pause(tabId: Long) = media.pause(tabId)
    override fun skip(tabId: Long, forward: Boolean) = media.skip(tabId, forward)
    override fun seekTo(tabId: Long, positionMs: Long) = media.seekTo(tabId, positionMs)

    /**
     * "Go back" on a warning page: the previous page; for a tab a link opened, back to the tab it came from; otherwise the
     * tab starts over empty (the start page) with a fresh WebView, so the warning does not stay in its history.
     */
    private fun leaveWarningPage(tabId: Long) {
        loadGuard.dropInterstitial(tabId)
        val webView = webViews[tabId] ?: return
        val tab = _tabs.value.firstOrNull { it.id == tabId }
        if (webView.canGoBack()) {
            errorUrls.remove(tabId)
            goBack(tabId)
            return
        }
        if (tab == null) return closeGlance()
        backTarget(tab)?.let { opener ->
            closeTab(tabId)
            switchTo(opener)
            return
        }
        errorUrls.remove(tabId)
        webViews.remove(tabId)?.let { pool.destroy(it, tab.isPrivate) }
        forgetPageState(tabId)
        update(tabId) { it.copy(url = "", title = "", canGoBack = false, canGoForward = false, progress = 100, certBypassed = false) }
        pool.ensureLive(tabId)?.onResume()
    }

    private fun toast(@StringRes res: Int, vararg args: Any) = core.toast(res, *args)

    /**
     * Restores the session and opens the first tab. Has to stay below every property of this class: Kotlin runs initializers
     * in the order they are written, so a property declared further down would still be null here (or reset afterwards).
     */
    init {
        webMedia.control = this
        monoApp.exitCleaner = exitCleaner
        handoff.host = handoffControl
        // Page theme inputs changed (global mode, darken switch, per-site overrides): restyle every live page.
        viewModelScope.launch {
            kotlinx.coroutines.flow.combine(
                settingsFile.state.map { it.pageThemeMode to it.darkenPages }.distinctUntilChanged(),
                siteThemes.state,
                siteThemes.privateState,
            ) { _, _, _ -> }.drop(1).collect { appearance.reapplyAll() }
        }
        // Userscripts or their private-tab switch changed (also: loaded from disk): re-register on every live WebView.
        viewModelScope.launch {
            kotlinx.coroutines.flow.combine(monoApp.userscripts.scripts, settingsFile.state.map { it.userscriptsInPrivate }) { _, _ -> }
                .drop(1).collect { userscriptControl.reapplyAll() }
        }
        // Reopened in the same process (Back closed the Activity): the newest session may still be on its way to disk.
        val saved = monoApp.latestSession ?: monoApp.consumePreloadedSession { sessionStore.load() }
        // The safe-start tab and message once per process, not again for every manager before the launch settles.
        val announceSafeStart = pool.restoreDisabled && !monoApp.safeStartAnnounced
        if (announceSafeStart) monoApp.safeStartAnnounced = true
        if (saved != null) {
            _workspaces.value = saved.workspaces
            _currentWorkspaceId.value = saved.currentWorkspaceId
        }
        // Tabs not opened for too long go into the archive before they are listed at all (never the active one, nor the
        // other pane of its split; private tabs are not in the file).
        val now = System.currentTimeMillis()
        val inactive: Set<Long> = if (saved == null) emptySet() else {
            val shown = saved.splitByWorkspace[saved.currentWorkspaceId]?.takeIf { saved.activeTabId == it.leftTabId || saved.activeTabId == it.rightTabId }
            val candidates = saved.tabs.map { TabArchive.Candidate(it.id, it.url, false, it.pinned || it.neverSleep, it.lastActiveAt) }
            val visible = setOfNotNull(saved.activeTabId, shown?.leftTabId, shown?.rightTabId)
            TabArchive.select(candidates, now, settingsFile.value.archiveTabsAfterDays, visible).toSet()
        }
        val kept = saved?.tabs.orEmpty().filter { it.id !in inactive }
        kept.forEach { lastActiveAt[it.id] = it.lastActiveAt.takeIf { at -> at > 0 } ?: now }
        _archivedTabs.value = TabArchive.add(
            saved?.archived.orEmpty(),
            saved?.tabs.orEmpty().filter { it.id in inactive }.sortedByDescending { it.lastActiveAt }.map { ArchivedTab(it.url, it.title, now) },
        )
        if (saved != null && saved.tabs.isNotEmpty() && settingsFile.value.startupMode == StartupMode.NEWTAB) {
            // "On startup: new tab": the previous tabs stay reachable through "Reopen closed tab".
            nextId = saved.nextTabId
            val previous = kept.filter { it.url.isNotBlank() }.map { ClosedTab(it.url, it.title) }.reversed()
            _recentlyClosed.value = (previous + saved.recentlyClosed).take(SessionCodec.MAX_RECENTLY_CLOSED)
            persist.launch { sessionStore.pruneTabStates(emptySet()) }
            newTab()
        } else if (saved != null && saved.tabs.isNotEmpty()) {
            nextId = saved.nextTabId
            _tabs.value = kept.map {
                Tab(
                    id = it.id, title = it.title, url = it.url, neverSleep = it.neverSleep, sleeping = true,
                    workspaceId = it.workspaceId, desktopMode = it.desktopMode, pinned = it.pinned,
                )
            }
            _recentlyClosed.value = saved.recentlyClosed
            _usedOrder.value = saved.usedOrder.filterNot { it in inactive }
            activeByWorkspace.putAll(saved.activeTabIdByWorkspace.filterValues { it !in inactive })
            // Splits come back only with the tabs they were made of (a safe start / an empty workspace opens a fresh tab instead).
            if (!announceSafeStart && saved.activeTabId != 0L) {
                splitControl.restore(
                    SplitOps.sanitize(
                        saved.splitByWorkspace.filterValues { it.leftTabId != it.rightTabId }
                            .mapValues { (_, p) -> SplitPair(p.leftTabId, p.rightTabId, p.ratio) },
                        _tabs.value.map { SplitTab(it.id, it.workspaceId, it.isPrivate) },
                        saved.workspaces.map { it.id }.toSet(),
                    ),
                )
            }
            val keep = kept.map { it.id }.toSet()
            persist.launch { sessionStore.pruneTabStates(keep) }
            when {
                // Safe start: the tabs stay in the list (asleep, they load their URL when tapped), a start page in front.
                announceSafeStart -> newTab()
                saved.activeTabId != 0L -> activate(saved.activeTabId)
                else -> newTab() // the current workspace has no tab
            }
        } else {
            newTab()
        }
        // Thumbnails of the restored tabs come back from disk; files of any other tab are dropped. Decided from the saved
        // session, not the tab list: a new tab may reuse the id of one whose session write never happened.
        val restored = kept.takeIf { settingsFile.value.startupMode != StartupMode.NEWTAB }.orEmpty()
        previewCache.restore(restored.map { it.id }.toSet())
        if (announceSafeStart) showMessage(str(R.string.safe_start_message))
        // A data file that could not be read was replaced by an empty one (its content is kept aside, see StateFile).
        viewModelScope.launch {
            val damaged = withContext(Dispatchers.IO) {
                listOf(settingsFile to R.string.damaged_settings, bookmarkFile to R.string.damaged_bookmarks, highlightFile to R.string.damaged_highlights)
                    .filter { (file, _) -> file.damagedNow }.map { (_, name) -> name }
            }
            if (damaged.isNotEmpty()) showMessage(str(R.string.damaged_message, damaged.joinToString(", ") { str(it) }))
        }
        // The last run ended with a crash: offer the report once (it stays in Settings -> About). Not while the safe
        // start message is up: the report stays unseen and is offered at the next launch.
        if (!announceSafeStart) viewModelScope.launch {
            val unseen = withContext(Dispatchers.IO) { com.voluene.monobrowser.util.CrashRecorder.takeUnseen(app) }
            if (unseen) showMessage(str(R.string.crash_last_message), str(R.string.crash_report_action)) { shareCrashReport() }
        }
    }

    private companion object {
        const val TAG = BROWSER_LOG_TAG
        const val STRIP_SPA_DELAY_MS = 600L
        const val BLOCKED_FLUSH_MS = 250L
    }
}
