package com.voluene.monobrowser.browser

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.webkit.ProfileStore
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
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
import android.os.Handler
import android.os.Looper
import com.voluene.monobrowser.data.Workspace
import com.voluene.monobrowser.data.WorkspaceOps
import com.voluene.monobrowser.notes.NotesRepository
import com.voluene.monobrowser.notes.NotesStore
import com.voluene.monobrowser.settings.AppSettings
import com.voluene.monobrowser.settings.PageThemes
import com.voluene.monobrowser.settings.SettingsCodec
import com.voluene.monobrowser.settings.SiteTheme
import com.voluene.monobrowser.settings.SiteThemes
import com.voluene.monobrowser.settings.StartupMode
import com.voluene.monobrowser.settings.PinnedSite
import com.voluene.monobrowser.ui.browser.showsStartPage
import com.voluene.monobrowser.util.StateFile
import kotlinx.coroutines.flow.receiveAsFlow
import android.webkit.WebStorage
import android.webkit.WebViewDatabase
import java.io.File
import com.voluene.monobrowser.data.ClosedTab
import com.voluene.monobrowser.data.PersistedSplit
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
import com.voluene.monobrowser.download.BlobDownload
import com.voluene.monobrowser.download.DownloadRepository
import android.webkit.JavascriptInterface
import java.util.UUID
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.voluene.monobrowser.adblock.Adblock
import com.voluene.monobrowser.util.UrlUtils
import com.voluene.monobrowser.util.TranslateUrl
import com.voluene.monobrowser.util.TrackingParams
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/** The WebView profile of private tabs (deleted when the private session ends). */
const val PRIVATE_PROFILE_NAME = "private"

/**
 * Tab list + live WebViews. At most [SleepPolicy.DEFAULT_MAX_LIVE] WebViews exist at once: the least recently
 * used inactive tabs are saved to disk and destroyed ("sleeping") and rebuilt when shown again.
 * Normal tabs are persisted (`session.json` + a WebView state blob per tab); private tabs never touch disk.
 */
class TabManager(app: Application) : AndroidViewModel(app), TabEvents, TabUi, com.voluene.monobrowser.media.WebMediaControl {
    /** User preferences (`settings.json`). */
    private val settingsFile = StateFile(
        File(app.filesDir, "settings.json"), AppSettings(), SettingsCodec::decode, SettingsCodec::encode, viewModelScope,
    )
    val settings: StateFlow<AppSettings> = settingsFile.state

    /** Bookmarks and folders (`bookmarks.json`). */
    private val bookmarkFile = StateFile(
        File(app.filesDir, "bookmarks.json"), BookmarkData(), BookmarkCodec::decode, BookmarkCodec::encode, viewModelScope,
        loadInBackground = true, // can be large after an import; the first frame does not need it
    )
    val bookmarks: StateFlow<BookmarkData> = bookmarkFile.state

    /** Reader-view articles saved for offline reading (`reading/<id>.json`). */
    val readingList = ReadingList(File(app.filesDir, "reading"), viewModelScope)

    /** Markdown notes (`notes/<id>.md`). */
    val notes = NotesRepository(NotesStore(File(app.filesDir, "notes")), viewModelScope, loadInBackground = true)

    // adblock: adblock-rust engine (falls back to allow-all until ready)
    val adBlocker: RustAdBlocker = Adblock.get(app, settingsFile.value.wifiOnlyListUpdates, settingsFile.value.adblockEnabled, settingsFile.value.customFilterLists)

    /** Per-site page theme overrides (`adblock/site-themes.json`, next to the adblock exceptions). */
    val siteThemes = SiteThemes(File(File(app.filesDir, "adblock"), "site-themes.json"))

    val history = HistoryDb(app)

    /** Blocked-request counters of normal tabs (process-wide, `block-stats.json`): today and total. */
    val blockStats: com.voluene.monobrowser.adblock.BlockStats get() = monoApp.blockStats

    /** "Reset statistics" in Settings. */
    fun resetBlockStats() {
        monoApp.blockStats.reset()
        toast(R.string.settings_reset_stats_done) // the message bar would sit under the opaque Settings screen
    }

    /** Per-site zoom (`site-zoom.json`); read in the background (not needed for the first frame). */
    private val siteZoomFile = StateFile(
        File(app.filesDir, "site-zoom.json"), com.voluene.monobrowser.settings.SiteZoomData(),
        com.voluene.monobrowser.settings.SiteZoom::decode, com.voluene.monobrowser.settings.SiteZoom::encode, viewModelScope,
        loadInBackground = true,
    )
    val siteZoom: StateFlow<com.voluene.monobrowser.settings.SiteZoomData> = siteZoomFile.state
    /** Private tabs: changes stay in memory (a copy of the stored zoom made at the first change), dropped with the private session. */
    private var privateSiteZoom: com.voluene.monobrowser.settings.SiteZoomData? = null

    /** HTTPS-Only "Continue on HTTP" hosts of this run (normal and private tabs apart); never on disk. */
    private val httpsExceptions = HashSet<String>()
    private val privateHttpsExceptions = HashSet<String>()
    /** Tabs whose current load was upgraded to https: the http address it replaced. */
    private val upgradedLoads = HashMap<Long, String>()
    /** Certificates the user accepted ("Proceed anyway") in this run; never on disk. */
    private val certExceptions = CertExceptions()
    private val privateCertExceptions = CertExceptions()
    /** The warning page a tab shows (certificate, HTTPS-Only): what its buttons act on. */
    private sealed interface Interstitial {
        val url: String
        data class Cert(override val url: String, val host: String, val fingerprint: String?) : Interstitial
        data class HttpsOnly(override val url: String, val httpUrl: String) : Interstitial
    }
    private val interstitials = HashMap<Long, Interstitial>()
    /** The main-frame address each tab was last asked to load (tells a page's certificate error from a subresource's). */
    private val lastMainRequest = HashMap<Long, String>()

    private val _audible = MutableStateFlow<Set<Long>>(emptySet())
    /** Tabs whose page plays sound right now (the tab switcher's speaker icon); separate from the tab list (changes often). */
    val audibleTabs: StateFlow<Set<Long>> = _audible.asStateFlow()
    /** The start page's own copy of the chosen background image. */
    val startBackground = com.voluene.monobrowser.browser.StartBackgroundStore(File(app.filesDir, com.voluene.monobrowser.settings.StartBackground.FILE_NAME), File(app.cacheDir, "background-import"))
    /** Site icons for the start page tiles (`files/favicons`; never filled from private tabs). */
    val favicons = com.voluene.monobrowser.browser.FaviconStore(File(app.filesDir, "favicons"))
    val downloads = DownloadRepository(app)
    /** Process-wide self-updater (see [com.voluene.monobrowser.update.UpdateManager]). */
    val updater = (app as com.voluene.monobrowser.MonoApp).updater
    private val sessionStore = SessionStore(app.filesDir)
    private val monoApp = app as com.voluene.monobrowser.MonoApp
    /** The app-wide background lane for tab state blobs (ordered, outlives this ViewModel): writes, reads, prune. */
    private val persist = monoApp.persistScope
    /** The app-wide lane for `session.json` only: it never waits behind tab state blobs. */
    private val sessionLane = monoApp.sessionScope

    // Memory budget of this device (old 32-bit / low-RAM phones get fewer live WebViews and smaller previews).
    private val lowRamDevice = (app.getSystemService(android.content.Context.ACTIVITY_SERVICE) as? android.app.ActivityManager)?.isLowRamDevice == true
    private val maxHeapMb = Runtime.getRuntime().maxMemory() shr 20
    private val maxLive = MemoryBudget.maxLiveWebViews(lowRamDevice, maxHeapMb, android.os.Process.is64Bit())
    private val memoryConstrained = MemoryBudget.constrained(lowRamDevice, maxHeapMb)

    /** The Activity currently on screen (file chooser, runtime permissions); null while there is none. */
    var host: ActivityHost? = null

    private var nextId = 1L
    private val webViews = HashMap<Long, WebView>()
    /** The themed context each live WebView was created with (see [PageThemeContext]); removed on destroy. */
    private val pageContexts = HashMap<WebView, PageThemeContext>()
    @Volatile private var systemDark: Boolean = app.resources.configuration.uiMode and
        android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES
    private val lastUsed = HashMap<Long, Long>()
    /** Background tabs created for a window.open transport: their WebView is not put to sleep before the first load ends. */
    private val loadingTransports = HashSet<Long>()
    /** Tabs currently showing an error page -> the URL that failed. */
    private val errorUrls = HashMap<Long, String>()
    private var lastNormalActive = 0L
    private var nextDialogId = 1L
    /** Normal-tab permission decisions survive restarts (`site_permissions.json`); private ones never touch disk. */
    private val sitePermissionFile = StateFile(
        File(app.filesDir, "site_permissions.json"), emptyMap<String, Boolean>(),
        { text -> runCatching { kotlinx.serialization.json.Json.decodeFromString<Map<String, Boolean>>(text) }.getOrNull() },
        { map -> kotlinx.serialization.json.Json.encodeToString(map) },
        viewModelScope,
    )
    private val sitePermissions = SitePermissionStore(sitePermissionFile.value) { map -> sitePermissionFile.update { map } }
    private val privateSitePermissions = SitePermissionStore()
    private val barScroll = BarScrollTracker()

    private val _tabs = MutableStateFlow<List<Tab>>(emptyList())
    val tabs: StateFlow<List<Tab>> = _tabs.asStateFlow()

    private val _activeTabId = MutableStateFlow(0L)
    val activeTabId: StateFlow<Long> = _activeTabId.asStateFlow()

    private val _workspaces = MutableStateFlow(listOf(WorkspaceOps.main()))
    val workspaces: StateFlow<List<Workspace>> = _workspaces.asStateFlow()

    /** Always the workspace of the active tab. */
    private val _currentWorkspaceId = MutableStateFlow(WorkspaceOps.MAIN_ID)
    val currentWorkspaceId: StateFlow<String> = _currentWorkspaceId.asStateFlow()

    /** Last active tab per workspace (restored when switching back to it). */
    private val activeByWorkspace = HashMap<String, Long>()

    // --- Split view: two tabs side by side (wide windows) ---

    /**
     * The split of every workspace (its remembered pair). Invariant: when the current workspace has one, the active tab
     * is one of its two tabs (the focused pane) - so every command that acts on the active tab acts on the focused pane.
     * Private splits live here only (never written, see [snapshot]).
     */
    private val splitByWorkspace = HashMap<String, SplitPair>()
    private val _split = MutableStateFlow<SplitPair?>(null)

    /** The split of the current workspace (null = none). Shown only while the window allows it ([splitAllowed]). */
    val split: StateFlow<SplitPair?> = _split.asStateFlow()

    private val _splitAllowed = MutableStateFlow(false)

    /**
     * The window can draw two panes (wide enough, no picture in picture) - whether or not a split exists right now, so
     * [visibleTabIds] is right while a split opens or a workspace with one comes on screen. Without it only the focused
     * pane is on screen and the other tab is treated as hidden (paused, may sleep). Set by the screen.
     */
    val splitAllowed: StateFlow<Boolean> = _splitAllowed.asStateFlow()

    /** The tabs on screen: the active one and, while a split is shown, the other pane's (never put to sleep or paused). */
    val visibleTabIds: Set<Long> get() = SplitOps.visibleIds(_activeTabId.value, _split.value, _splitAllowed.value)

    /** The quick link preview (bottom sheet); its WebView lives in [webViews] under the same id, but not in [_tabs]. */
    private val _glance = MutableStateFlow<Tab?>(null)
    val glance: StateFlow<Tab?> = _glance.asStateFlow()

    /** Private tabs are locked (biometrics / screen lock needed, see [PrivateLock]); the lock pane covers a private tab. */
    private val _privateLocked = MutableStateFlow(false)
    val privateLocked: StateFlow<Boolean> = _privateLocked.asStateFlow()

    /** The tab in the floating video window over the browser (see [floating]). Before [privateOnScreen], which reads it. */
    private val _floating = MutableStateFlow<Long?>(null)

    /**
     * A surface of the browser screen shows private tabs over a normal tab (tab switcher, palette, swipe preview; see
     * [PrivateLock.surfaceShowsPrivate]). Set by the screen; feeds [privateOnScreen].
     */
    private val _privateSurface = MutableStateFlow(false)

    fun setPrivateSurface(shown: Boolean) { _privateSurface.value = shown }

    /** The window must be FLAG_SECURE (a private page or private tabs are on screen and the setting is on). */
    val privateOnScreen: StateFlow<Boolean> = kotlinx.coroutines.flow.combine(
        _tabs, _activeTabId, kotlinx.coroutines.flow.combine(_glance, _floating, ::Pair),
        kotlinx.coroutines.flow.combine(_privateSurface, settingsFile.state, ::Pair),
        kotlinx.coroutines.flow.combine(_split, _splitAllowed, ::Pair),
    ) { tabs, active, (glance, floating), (surface, s), (split, splitAllowed) ->
        // Either pane of a shown split being private protects the whole window (FLAG_SECURE is per window).
        val visible = SplitOps.visibleIds(active, split, splitAllowed)
        PrivateLock.secureWindow(
            s.privateSecure, tabs.any { it.id in visible && it.isPrivate }, glance?.isPrivate == true,
            floatingPrivate = floating != null && tabs.any { it.id == floating && it.isPrivate },
            surfacePrivate = surface,
        )
    }.distinctUntilChanged().stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, false)

    /**
     * The lock pane is on screen (set by the browser screen): keys never reach the page below it (MainActivity swallows
     * them, Back leaves the pane).
     */
    @Volatile var lockPaneShown = false
        private set

    fun onLockPaneShown(shown: Boolean) {
        lockPaneShown = shown
        // A private page that had the keyboard focus must not keep receiving typed text under the pane.
        if (shown) privateIdsOnScreen().forEach { id -> webViews[id]?.let { runCatching { it.clearFocus() } } }
    }

    /** A full-screen overlay or video is over the pages (set by the browser screen): no page takes a drop meanwhile. */
    @Volatile private var pagesCovered = false

    fun setPagesCovered(covered: Boolean) { pagesCovered = covered }

    /**
     * Whether a drag may land on the page of [tabId] ([MonoWebView.acceptsDrops]): the page is on screen and nothing
     * covers it - not the start page of its tab, an overlay, the lock pane - so a drop meant for the cover (the start
     * page's own drop target, the tab bar) never reaches a hidden page, and nothing is granted to it.
     */
    private fun pageAcceptsDrop(tabId: Long): Boolean {
        if (pagesCovered || lockPaneShown) return false
        val tab = tab(tabId) ?: return false
        if (tabId == _glance.value?.id) return true
        return tabId in visibleTabIds && !tab.showsStartPage()
    }

    private fun privateIdsOnScreen(): List<Long> =
        (visibleTabIds + listOfNotNull(_glance.value?.id, _floating.value)).filter { tab(it)?.isPrivate == true }

    /** Android 8-9 reported a screen lock but gave no screen to confirm it: the pane explains and offers the settings. */
    private val _privateLockNoCredential = MutableStateFlow(false)
    val privateLockNoCredential: StateFlow<Boolean> = _privateLockNoCredential.asStateFlow()

    fun onNoScreenLockConfirm() { _privateLockNoCredential.value = true }

    /** Elapsed-realtime when the app last went to the background (0 = in front / never). */
    private var backgroundSince = 0L

    /** A system unlock prompt is up: the app "leaving" for it (Android 8-9 confirm screen) must not lock again. */
    private var authenticating = false

    /** Asks for biometrics / the screen lock and unlocks private tabs on success. */
    fun unlockPrivate() {
        if (!_privateLocked.value || authenticating) return
        val host = host ?: return
        authenticating = true
        host.authenticate(getApplication<Application>().getString(R.string.private_lock_prompt)) { ok ->
            authenticating = false
            if (ok) {
                _privateLocked.value = false
                _privateLockNoCredential.value = false
                monoApp.readAloudIfStarted?.privateLocked = false
            }
        }
    }

    /** The Activity went away with a prompt up: no answer will come, a new prompt must be possible. */
    fun onAuthenticationAbandoned() {
        authenticating = false
    }

    /** Locks private tabs now; private videos on screen (floating window, picture in picture) stop playing. */
    private fun lockPrivate() {
        if (_privateLocked.value) return
        _privateLocked.value = true
        // A private article being read aloud stops too (and cannot be resumed from the lock screen meanwhile).
        monoApp.readAloudIfStarted?.let { player ->
            player.privateLocked = true
            if (player.state.value.private) player.pause()
        }
        _floating.value?.let { id -> if (tab(id)?.isPrivate == true) pause(id) }
        webMedia.state.value?.let { m -> if (tab(m.tabId)?.isPrivate == true) pause(m.tabId) }
    }

    /** The private session ended (last private tab and Glance closed): nothing left to lock. */
    private fun privateSessionEnded() {
        _privateLocked.value = false
        _privateLockNoCredential.value = false
        monoApp.readAloudIfStarted?.privateLocked = false
    }

    /** Since when the app is a picture-in-picture window (0 = it is not); the lock delay runs meanwhile. */
    private var pipSince = 0L
    private var pipCarry = 0L
    private var pipEndedAt = 0L
    private var pipLockJob: kotlinx.coroutines.Job? = null

    private fun lockIfDue(since: Long) {
        val s = settingsFile.value
        val hasPrivate = _tabs.value.any { it.isPrivate } || _glance.value?.isPrivate == true
        if (PrivateLock.shouldLock(s.privateLock, hasPrivate, since, SystemClock.elapsedRealtime(), s.privateLockDelaySec)) lockPrivate()
    }

    /**
     * Picture in picture keeps the activity started (no onStop), so the lock delay is timed here: the window counts as
     * time away, and private tabs lock while it is still up.
     */
    private fun pipLockClock(active: Boolean) {
        pipLockJob?.cancel()
        pipLockJob = null
        val now = SystemClock.elapsedRealtime()
        if (active) {
            if (authenticating) return
            pipSince = now
            val s = settingsFile.value
            if (!s.privateLock) return
            val since = pipSince
            pipLockJob = viewModelScope.launch {
                delay(s.privateLockDelaySec * 1_000L)
                lockIfDue(since)
            }
        } else if (pipSince > 0) {
            lockIfDue(pipSince)
            pipCarry = pipSince
            pipEndedAt = now
            pipSince = 0L
        }
    }

    /** The user leaves the lock pane for normal tabs: the last active normal tab of the workspace, else a new tab. */
    fun leaveLockedPrivate() {
        // A split with a private pane ends (the lock would keep covering the window): its normal tab stays, alone.
        val inSplit = _split.value?.let { pair -> listOf(pair.leftId, pair.rightId).mapNotNull { tab(it) } }.orEmpty()
        if (inSplit.any { it.isPrivate }) setSplit(_currentWorkspaceId.value, null)
        val normal = inSplit.firstOrNull { !it.isPrivate }
            ?: WorkspaceTabs.inWorkspace(_tabs.value, _currentWorkspaceId.value).lastOrNull { !it.isPrivate }
            ?: _tabs.value.lastOrNull { !it.isPrivate }
        // A private video floating over normal tabs goes too (it would keep the lock on screen).
        _floating.value?.let { id -> if (tab(id)?.isPrivate == true) closeFloating() }
        // The normal tab may belong to another workspace whose split has a private pane: it would bring the lock back.
        normal?.let { n ->
            val pair = splitByWorkspace[n.workspaceId]
            if (pair != null && listOf(pair.leftId, pair.rightId).any { tab(it)?.isPrivate == true }) setSplit(n.workspaceId, null)
        }
        if (normal != null) activate(normal.id) else newTab()
    }

    /**
     * The private tab's UI kept here closes (the screen applies [PrivateLock.dismissPrivateScoped] and closes its own
     * part): a private link menu, a private Glance, the find bar of the private tab that was left or locked.
     */
    fun dismissPrivateScoped() {
        if (_linkMenu.value?.sourceIsPrivate == true) _linkMenu.value = null
        if (_pageMenu.value?.isPrivate == true) _pageMenu.value = null
        if (_glance.value?.isPrivate == true) closeGlance()
        if (tab(_activeTabId.value)?.isPrivate == true) closeFind()
    }

    private val _linkMenu = MutableStateFlow<LinkMenuState?>(null)
    val linkMenu: StateFlow<LinkMenuState?> = _linkMenu.asStateFlow()

    /** The right-click menu of a page (empty area / selected text); the link and image menus are [linkMenu]. */
    private val _pageMenu = MutableStateFlow<PageMenuState?>(null)
    val pageMenu: StateFlow<PageMenuState?> = _pageMenu.asStateFlow()
    fun dismissPageMenu() { _pageMenu.value = null }

    private val _recentlyClosed = MutableStateFlow<List<ClosedTab>>(emptyList())
    val recentlyClosed: StateFlow<List<ClosedTab>> = _recentlyClosed.asStateFlow()

    private val _dialogs = MutableStateFlow<List<PageDialog>>(emptyList())
    val dialogs: StateFlow<List<PageDialog>> = _dialogs.asStateFlow()

    private val _find = MutableStateFlow<FindState?>(null)
    val find: StateFlow<FindState?> = _find.asStateFlow()

    /** Small page previews for the tab grid (memory only, newest [MAX_THUMBNAILS] tabs). */
    private val _thumbnails = MutableStateFlow<Map<Long, ImageBitmap>>(emptyMap())
    val thumbnails: StateFlow<Map<Long, ImageBitmap>> = _thumbnails.asStateFlow()

    /** Sharper previews for the page swipe (memory only, newest [MAX_PAGE_PREVIEWS] recently active tabs). */
    private val _previews = MutableStateFlow<Map<Long, ImageBitmap>>(emptyMap())
    val previews: StateFlow<Map<Long, ImageBitmap>> = _previews.asStateFlow()

    /**
     * Tab whose previews the running bar swipe keeps alive (the neighbour sliding in); null when no swipe runs.
     * Set by the UI while the swipe's page layer shows the neighbour: a capture of the departing page inserts
     * into the preview maps and must not evict the preview being drawn. Main thread only.
     */
    var protectedPreviewId: Long? = null

    /**
     * Copies the tab's page as it is on screen (GPU copy, nothing redrawn on the main thread) and then runs [then]
     * (always, also when there was nothing to copy). Only a page that is actually visible can be copied; while a
     * full-screen overlay covers it, the copy is skipped. One GPU copy serves both previews: the sharper one for
     * the page swipe, and the tab grid's small one scaled down from it.
     */
    fun captureThumbnail(id: Long, then: () -> Unit = {}) {
        val webView = webViews[id]
        val tab = _tabs.value.firstOrNull { it.id == id }
        val activityHost = host
        // Never from an HDR window (or right after it left HDR): the copy would be washed out (HdrPolicy).
        if (HdrPolicy.skipScreenCopy(hdrWindow, SystemClock.elapsedRealtime(), hdrOffAt)) return then()
        if (webView == null || tab == null || activityHost == null || overlayOpen || !webView.isShown ||
            webView.width <= 0 || webView.height <= 0 || !UrlUtils.isHttpUrl(tab.url)
        ) return then()
        // Several triggers fire for one gesture (bar touch, then the switch): a preview this fresh is reused.
        val now = SystemClock.elapsedRealtime()
        if (now - (capturedAt[id] ?: Long.MIN_VALUE / 2) < CAPTURE_FRESH_MS && _previews.value.containsKey(id)) return then()
        // The sharper preview drives the size (the swipe draws it at the page's size); the grid copy is scaled down.
        val width = previewWidth
        val height = (webView.height * width.toFloat() / webView.width).toInt().coerceIn(1, width * 2)
        // The top part of the page (the bitmap is shorter than the view when the view is very tall).
        val visibleHeight = (height * webView.width.toFloat() / width).toInt().coerceAtMost(webView.height)
        // RGB_565 straight from the GPU copy (half the memory, no second full-size bitmap); ARGB only where the
        // device's PixelCopy refused 565 once.
        val config = if (pixelCopy565) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
        val runtime = Runtime.getRuntime()
        val bytes = width.toLong() * height * (if (config == Bitmap.Config.RGB_565) 2 else 4)
        if (!MemoryBudget.canCapture(runtime.maxMemory(), runtime.totalMemory() - runtime.freeMemory(), bytes)) return then()
        val bitmap = runCatching { Bitmap.createBitmap(width, height, config) }.getOrNull() ?: return then()
        val location = IntArray(2).also(webView::getLocationInWindow)
        val source = android.graphics.Rect(location[0], location[1], location[0] + webView.width, location[1] + visibleHeight)
        activityHost.copyFromScreen(source, bitmap) { ok ->
            then()
            if (!ok) {
                if (config == Bitmap.Config.RGB_565) pixelCopy565 = false
                bitmap.recycle()
                return@copyFromScreen
            }
            capturedAt[id] = now
            viewModelScope.launch {
                val sharp = if (bitmap.config == Bitmap.Config.RGB_565) bitmap else withContext(Dispatchers.Default) {
                    runCatching { bitmap.copy(Bitmap.Config.RGB_565, false).also { bitmap.recycle() } }.getOrDefault(bitmap)
                }
                val small = withContext(Dispatchers.Default) { runCatching { gridPreview(sharp) }.getOrDefault(sharp) }
                storeThumbnail(id, small)
                storePreview(id, sharp)
            }
        }
    }

    /** The tab grid's small preview, scaled down from a sharper capture (same geometry the old copies had). */
    private fun gridPreview(sharp: Bitmap): Bitmap {
        val width = THUMBNAIL_WIDTH
        val height = (sharp.height * width.toFloat() / sharp.width).toInt().coerceIn(1, (THUMBNAIL_WIDTH * 1.6f).toInt())
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565)
        Canvas(out).drawBitmap(
            sharp,
            android.graphics.Rect(0, 0, sharp.width, (height.toFloat() / width * sharp.width).toInt().coerceAtMost(sharp.height)),
            android.graphics.RectF(0f, 0f, width.toFloat(), height.toFloat()),
            null,
        )
        return out
    }

    /** Width of the sharper swipe preview: about half the screen, drawn at the page's width in the gesture. */
    private val previewWidth: Int
        get() = MemoryBudget.previewWidth(getApplication<Application>().resources.displayMetrics.widthPixels, memoryConstrained)

    /** When each tab's preview was last copied (elapsedRealtime), for [CAPTURE_FRESH_MS]. */
    private val capturedAt = HashMap<Long, Long>()
    /** PixelCopy into RGB_565 works on this device (it is tried first; one refusal switches to ARGB_8888). */
    private var pixelCopy565 = true

    /** Set by the UI: a full-screen overlay covers the page, so it cannot be copied from the screen. */
    @Volatile var overlayOpen: Boolean = false

    private fun storeThumbnail(id: Long, bitmap: Bitmap) {
        if (_tabs.value.none { it.id == id }) return
        _thumbnails.update { old ->
            // Re-inserting moves the tab to the end: the oldest previews are dropped first (never the swipe's neighbour).
            val next = LinkedHashMap(old)
            next.remove(id)
            next[id] = bitmap.asImageBitmap()
            while (next.size > MAX_THUMBNAILS) {
                val eldest = next.keys.firstOrNull { it != protectedPreviewId } ?: break
                next.remove(eldest)
            }
            next
        }
    }

    /** Like [storeThumbnail] for the sharper swipe previews (hard limit [MAX_PAGE_PREVIEWS]). */
    private fun storePreview(id: Long, bitmap: Bitmap) {
        if (_tabs.value.none { it.id == id }) return
        _previews.update { old ->
            val next = LinkedHashMap(old)
            next.remove(id)
            next[id] = bitmap.asImageBitmap()
            while (next.size > MAX_PAGE_PREVIEWS) {
                val eldest = next.keys.firstOrNull { it != protectedPreviewId } ?: break
                next.remove(eldest)
            }
            next
        }
    }

    /** Keeps a tab's sharper preview among the newest: the swipe previews follow the recently active tabs. */
    private fun touchPreview(id: Long) {
        val bitmap = _previews.value[id] ?: return
        _previews.update { old ->
            val value = old[id] ?: return@update old
            LinkedHashMap(old).apply { remove(id); put(id, value) }
        }
    }

    // --- In-app messages (a bar above the toolbar with an optional action; replaces toasts where an action helps) ---

    data class UiMessage(val id: Long, val text: String, val actionLabel: String? = null, val action: (() -> Unit)? = null)

    private var nextMessageId = 1L
    private val _message = MutableStateFlow<UiMessage?>(null)
    val message: StateFlow<UiMessage?> = _message.asStateFlow()

    fun showMessage(text: String, actionLabel: String? = null, action: (() -> Unit)? = null) {
        _message.value = UiMessage(nextMessageId++, text, actionLabel, action)
    }

    fun dismissMessage(id: Long) {
        _message.update { if (it?.id == id) null else it }
    }

    private fun str(@StringRes res: Int, vararg args: Any) = getApplication<Application>().getString(res, *args)

    /** Finished downloads started by this app: "Downloaded x · Open". */
    private val downloadReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context, intent: android.content.Intent) {
            val id = intent.getLongExtra(android.app.DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
            if (id < 0) return
            viewModelScope.launch {
                val item = withContext(Dispatchers.IO) { runCatching { downloads.items().firstOrNull { it.id == id } }.getOrNull() } ?: return@launch
                when (item.status) {
                    com.voluene.monobrowser.download.DownloadStatus.DONE -> showMessage(str(R.string.download_complete, item.title), str(R.string.message_open)) {
                        val open = downloads.openIntent(id)
                        if (open == null || runCatching { getApplication<Application>().startActivity(open) }.isFailure) toast(R.string.download_failed)
                    }
                    com.voluene.monobrowser.download.DownloadStatus.FAILED -> showMessage(str(R.string.download_failed))
                    else -> Unit
                }
            }
        }
    }

    /** The window is in HDR colour mode (set by the Activity, main thread); see [HdrPolicy]. */
    var hdrWindow = false
        set(value) {
            if (field && !value) hdrOffAt = SystemClock.elapsedRealtime()
            field = value
        }
    private var hdrOffAt = Long.MIN_VALUE / 2

    /**
     * Hardware keyboard shortcuts (DeX, keyboard covers): the screen registers what they do while it is shown;
     * returns true when the shortcut was used. Main thread only.
     */
    var shortcutHandler: ((Shortcut) -> Boolean)? = null

    /** The page element shown full screen (a video), with the WebView's callback to leave it. */
    class FullScreen(val tabId: Long, val view: android.view.View, val callback: WebChromeClient.CustomViewCallback)

    // Declared before init: opening the first tab already touches it.
    // Declared before init (which opens the first tab and reads them). (_floating: further up, privateOnScreen reads it.)
    /** The copy opened under the floating window (closed again on expand when it was not used for anything else). */
    private var floatingCopy: Long? = null
    private val _pictureInPicture = MutableStateFlow(false)
    private val _fullScreen = MutableStateFlow<FullScreen?>(null)
    val fullScreen: StateFlow<FullScreen?> = _fullScreen.asStateFlow()

    private val _barHidden = MutableStateFlow(false)
    val barHidden: StateFlow<Boolean> = _barHidden.asStateFlow()

    /** Asks the UI to open the command palette (a blank new tab was opened or reused). */
    // A channel, not a SharedFlow: a request made before the UI collects (the app started from the widget) waits.
    private val _paletteRequests = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
    val paletteRequests: kotlinx.coroutines.flow.Flow<Unit> = _paletteRequests.receiveAsFlow()

    private var persistJob: Job? = null

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val before = settingsFile.value
        settingsFile.update { SettingsCodec.sanitize(transform(it)) }
        val s = settingsFile.value
        adBlocker.enabled = s.adblockEnabled
        adBlocker.wifiOnlyUpdates = s.wifiOnlyListUpdates
        if (s.customFilterLists != before.customFilterLists) adBlocker.setCustomLists(s.customFilterLists)
        if (s.alwaysShowBar && !before.alwaysShowBar) showBar() // back on screen now, not at the next scroll up
        if (s.textZoom != before.textZoom) webViews.keys.toList().forEach(::applyTextZoom)
    }

    /** Media playing in pages, shared with WebMediaService (notification, Now Bar, lock screen, watch). */
    private val webMedia = (app as com.voluene.monobrowser.MonoApp).webMedia

    // --- Startup: the first frame comes before any WebView (declared before init, which opens the first tab) ---

    private val _webViewsReady = MutableStateFlow(false)
    /**
     * False until the first frame is on screen ([onFirstFrame]). Creating the first WebView boots Chromium (100-400 ms
     * on old phones), so until then tabs have no WebView and navigations wait in [deferredLoads].
     */
    val webViewsReady: StateFlow<Boolean> = _webViewsReady.asStateFlow()

    /** URLs asked for before WebViews could be created; loaded when the tab's WebView is made. */
    private val deferredLoads = HashMap<Long, String>()

    /**
     * Tab states captured and flattened on the main thread whose blob is still being written by [persist]; a tab woken
     * meanwhile restores from here instead of the (older or missing) file. Bytes, not the Bundle: a Bundle is not
     * thread-safe, so the writer and a restore never share one (each restore unflattens its own copy).
     */
    private val pendingStates = java.util.concurrent.ConcurrentHashMap<Long, ByteArray>()

    /**
     * Woken tabs whose saved state is still being read on [persist] (their WebView, to tell a superseded read). Their
     * state on disk stays the one to keep: such a tab is not saved again until the restore has happened.
     */
    private val restoring = HashMap<Long, WebView>()

    /** Tabs whose saved state must not be restored (their renderer died after it was written): they load their URL. */
    private val staleStates = HashSet<Long>()

    /**
     * Safe start (the last launches never got going): no saved WebView state is restored by this manager. The app
     * clears the flag once the launch has settled, so a manager created later in the process starts normally.
     */
    private val restoreDisabled = monoApp.safeStart

    private val _webViewProblem = MutableStateFlow<WebViewProblem?>(null)
    /**
     * Non-null when the system WebView could not be created (missing, disabled, updating): the technical detail for the
     * fallback screen. Pages cannot be shown until [retryWebView] succeeds.
     */
    val webViewProblem: StateFlow<WebViewProblem?> = _webViewProblem.asStateFlow()

    /** Registered with the app for the Recents watcher; kept so [onCleared] unregisters exactly this instance. */
    private val exitCleaner: () -> Boolean = { clearOnExit() }

    init {
        webMedia.control = this
        monoApp.exitCleaner = exitCleaner
        ContextCompat.registerReceiver(
            app, downloadReceiver, android.content.IntentFilter(android.app.DownloadManager.ACTION_DOWNLOAD_COMPLETE),
            ContextCompat.RECEIVER_EXPORTED, // sent by the system's download provider
        )
        // Page theme inputs changed (global mode, darken switch, per-site overrides): restyle every live page.
        viewModelScope.launch {
            kotlinx.coroutines.flow.combine(settingsFile.state, siteThemes.state, siteThemes.privateState) { _, _, _ -> }
                .collect { reapplyPageThemes() }
        }
        // Userscripts or their private-tab switch changed (also: loaded from disk): re-register on every live WebView.
        viewModelScope.launch {
            kotlinx.coroutines.flow.combine(monoApp.userscripts.scripts, settingsFile.state.map { it.userscriptsInPrivate }) { _, _ -> }
                .drop(1).collect { reapplyUserscripts() }
        }
        // Reopened in the same process (Back closed the Activity): the newest session may still be on its way to disk.
        val saved = monoApp.latestSession ?: sessionStore.load()
        // The safe-start tab and message once per process, not again for every manager before the launch settles.
        val announceSafeStart = restoreDisabled && !monoApp.safeStartAnnounced
        if (announceSafeStart) monoApp.safeStartAnnounced = true
        if (saved != null) {
            _workspaces.value = saved.workspaces
            _currentWorkspaceId.value = saved.currentWorkspaceId
        }
        if (saved != null && saved.tabs.isNotEmpty() && settingsFile.value.startupMode == StartupMode.NEWTAB) {
            // "On startup: new tab": the previous tabs stay reachable through "Reopen closed tab".
            nextId = saved.nextTabId
            val previous = saved.tabs.filter { it.url.isNotBlank() }.map { ClosedTab(it.url, it.title) }.reversed()
            _recentlyClosed.value = (previous + saved.recentlyClosed).take(SessionCodec.MAX_RECENTLY_CLOSED)
            persist.launch { sessionStore.pruneTabStates(emptySet()) }
            newTab()
        } else if (saved != null && saved.tabs.isNotEmpty()) {
            nextId = saved.nextTabId
            _tabs.value = saved.tabs.map {
                Tab(
                    id = it.id, title = it.title, url = it.url, neverSleep = it.neverSleep, sleeping = true,
                    workspaceId = it.workspaceId, desktopMode = it.desktopMode, pinned = it.pinned,
                )
            }
            _recentlyClosed.value = saved.recentlyClosed
            activeByWorkspace.putAll(saved.activeTabIdByWorkspace)
            // Splits come back only with the tabs they were made of (a safe start / an empty workspace opens a fresh tab instead).
            if (!announceSafeStart && saved.activeTabId != 0L) {
                splitByWorkspace.putAll(
                    SplitOps.sanitize(
                        saved.splitByWorkspace.filterValues { it.leftTabId != it.rightTabId }
                            .mapValues { (_, p) -> SplitPair(p.leftTabId, p.rightTabId, p.ratio) },
                        _tabs.value.map { SplitTab(it.id, it.workspaceId, it.isPrivate) },
                        saved.workspaces.map { it.id }.toSet(),
                    ),
                )
            }
            val keep = saved.tabs.map { it.id }.toSet()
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
        if (announceSafeStart) showMessage(str(R.string.safe_start_message))
        // The last run ended with a crash: offer the report once (it stays in Settings -> About). Not while the safe
        // start message is up: the report stays unseen and is offered at the next launch.
        if (!announceSafeStart) viewModelScope.launch {
            val unseen = withContext(Dispatchers.IO) { com.voluene.monobrowser.util.CrashRecorder.takeUnseen(app) }
            if (unseen) showMessage(str(R.string.crash_last_message), str(R.string.crash_report_action)) { shareCrashReport() }
        }
    }

    /**
     * The first frame is on screen: from now on WebViews may be created. Called by the Activity once per process (a
     * second call does nothing); the active tab gets its WebView right away.
     */
    fun onFirstFrame() {
        if (_webViewsReady.value) return
        _webViewsReady.value = true
        resumeVisible()
        enforceSleepPolicy()
    }

    /** The user asked to try the system WebView again (fallback screen). */
    fun retryWebView() {
        _webViewProblem.value = null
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
    ): Long {
        // First private tab of a private session on a WebView without profiles: say that data is shared.
        if (isPrivate && !privateProfilesSupported && _tabs.value.none { it.isPrivate } && _glance.value?.isPrivate != true) {
            _privateWarning.value = true
        }
        val workspace = workspaceId.takeIf { id -> _workspaces.value.any { it.id == id } } ?: WorkspaceOps.MAIN_ID
        val target = if (blank) null else url ?: settingsFile.value.newTabUrl
        if (background) {
            val lazy = !isPrivate && target != null
            val tab = Tab(id = nextId++, isPrivate = isPrivate, workspaceId = workspace, url = if (lazy) target.orEmpty() else "", sleeping = lazy)
            _tabs.update { it + tab }
            if (isPrivate && target != null) navigate(tab.id, target)
            schedulePersist()
            return tab.id
        }
        val tab = Tab(id = nextId++, isPrivate = isPrivate, workspaceId = workspace, openerId = openerId)
        _tabs.update { it + tab }
        activate(tab.id)
        if (target != null) navigate(tab.id, target)
        return tab.id
    }

    /**
     * User-initiated "new tab" (menu, tab switcher, palette): switches to an existing empty new tab of the same
     * kind instead of creating another one ([NewTabPolicy]). Returns the tab that is now active.
     */
    /** [focusAddress]: null = the setting (only for a blank new tab); true = always straight to typing (widget). */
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
        if (id == _floating.value) { expandFloating(); return }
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

    fun closeTab(id: Long) {
        val closing = _tabs.value.firstOrNull { it.id == id } ?: return
        // A tab of a split closes: the split ends and the other tab stays, alone (and in front when this one was).
        val splitSurvivor = splitByWorkspace[closing.workspaceId]?.takeIf { id in it }?.let { SplitOps.survivor(it, id) }
        if (splitSurvivor != null) setSplit(closing.workspaceId, null)
        val neighbour = splitSurvivor?.takeIf { s -> _tabs.value.any { it.id == s } } ?: WorkspaceTabs.neighbourAfterClose(_tabs.value, id)
        lastClosed = null
        if (!closing.isPrivate && closing.url.isNotBlank() && SessionCodec.isRestorableUrl(closing.url) &&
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
        if (_fullScreen.value?.tabId == id) exitFullScreen()
        if (_floating.value == id) _floating.value = null
        if (floatingCopy == id) floatingCopy = null
        _thumbnails.update { it - id }
        _previews.update { it - id }
        _loadProgress.update { it - id }
        webMedia.clear(id)
        pendingBlocked.remove(id)
        _blocked.update { it - id }
        capturedAt.remove(id)
        pendingStates.remove(id)
        staleStates.remove(id)
        deferredLoads.remove(id)
        restoring.remove(id)
        webViews.remove(id)?.let { destroy(it, closing.isPrivate) }
        lastUsed.remove(id)
        loadingTransports.remove(id)
        staleTransports.remove(id)
        activations.remove(id)
        pageMenuAnswered.remove(id)
        secondaryFallbacks.remove(id)?.let(mainHandler::removeCallbacks)
        activationUrls.remove(id)
        errorUrls.remove(id)
        forgetPageState(id)
        _audible.update { it - id }
        persist.launch { sessionStore.deleteTabState(id) }
        val remaining = _tabs.value.filterNot { it.id == id }
        _tabs.value = remaining
        if (activeByWorkspace[closing.workspaceId] == id) activeByWorkspace.remove(closing.workspaceId)
        if (closing.isPrivate && remaining.none { it.isPrivate } && _glance.value?.isPrivate != true) {
            // Private data goes with the last private tab; its previews are memory-only, keyed by tab id, and any
            // entry whose tab is gone is dropped here as well.
            val ids = _tabs.value.map { it.id }.toHashSet()
            _previews.update { it.filterKeys(ids::contains) }
            clearPrivateData()
            privateSitePermissions.clear()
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
            getApplication<Application>().resources.getQuantityString(R.plurals.tabs_opened_background, web.size, web.size),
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
    fun setMuted(id: Long, muted: Boolean) {
        update(id) { it.copy(muted = muted) }
        webViews[id]?.let { applyMute(id, it, muted) }
    }

    /**
     * WebViewCompat.setAudioMuted where the WebView supports it (the whole tab, whatever the page does); otherwise
     * every media element of the page is muted by the media script (see WebMediaHub.SCRIPT, `__monoMute`), applied
     * again to each new page ([onPageCommitVisible], [onPageFinished]).
     */
    private fun applyMute(tabId: Long, webView: WebView, muted: Boolean) {
        if (WebViewSupport.has(WebViewFeature.MUTE_AUDIO)) {
            val done = runCatching { WebViewCompat.setAudioMuted(webView, muted) }.isSuccess
            if (done) return
        }
        syncMuteScript(tabId, webView, muted)
        if (muted || webView.url != null) {
            runCatching { webView.evaluateJavascript(com.voluene.monobrowser.media.WebMediaHub.muteCall(muted), null) }
        }
    }

    /**
     * Fallback mute with document-start scripts: every new page of a muted tab is muted from its start (after the media
     * script, which is added first), not only once it has loaded.
     */
    private val muteScripts = HashMap<Long, Pair<WebView, androidx.webkit.ScriptHandler>>()

    private fun syncMuteScript(tabId: Long, webView: WebView, muted: Boolean) {
        val current = muteScripts[tabId]
        if (current != null && (!muted || current.first !== webView)) {
            muteScripts.remove(tabId)
            if (current.first === webView) runCatching { current.second.remove() }
        }
        if (!muted || muteScripts[tabId] != null || !WebViewSupport.has(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        runCatching {
            WebViewCompat.addDocumentStartJavaScript(webView, com.voluene.monobrowser.media.WebMediaHub.muteCall(true), setOf("*"))
        }.getOrNull()?.let { muteScripts[tabId] = webView to it }
    }

    /** Without document-start scripts the media script is put in by hand (it ignores a second run), then the mute. */
    private fun reapplyFallbackMute(tabId: Long) {
        if (tab(tabId)?.muted != true || nativeMute) return
        val webView = webViews[tabId] ?: return
        if (!WebViewSupport.has(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            runCatching { webView.evaluateJavascript(com.voluene.monobrowser.media.WebMediaHub.SCRIPT, null) }
        }
        applyMute(tabId, webView, true)
    }

    private val nativeMute: Boolean get() = WebViewSupport.has(WebViewFeature.MUTE_AUDIO)

    /** Drops what a tab's page left behind (zoom tracking, warning pages, HTTPS-Only state). */
    private fun forgetPageState(id: Long) {
        pageZoom.remove(id)
        zoomSaves.remove(id)?.let(mainHandler::removeCallbacks)
        muteScripts.remove(id)
        interstitials.remove(id)
        upgradedLoads.remove(id)
        lastMainRequest.remove(id)
    }

    private fun activate(id: Long) {
        // The floating video window owns this tab's WebView: it can fill a pane (or the window) only after coming back.
        if (id == _floating.value) { expandFloating(); return }
        val tab = _tabs.value.firstOrNull { it.id == id } ?: return
        val previous = _activeTabId.value
        withVisibilitySync {
            // A workspace with a split: a tab that is not in it takes the focused pane's place (the other pane stays);
            // one that is in it only takes the focus.
            val pair = splitByWorkspace[tab.workspaceId]
            var stillShown = false
            if (pair != null) {
                val focused = previous.takeIf { it in pair } ?: activeByWorkspace[tab.workspaceId]
                val next = SplitOps.replaceFocused(pair, focused, id)
                if (next != pair) splitByWorkspace[tab.workspaceId] = next
                stillShown = _splitAllowed.value && tab.workspaceId == _currentWorkspaceId.value && previous in next
            }
            if (previous != id) {
                closeFind()
                exitFullScreen()
                // The tab being left, as it looks now (skipped under an overlay, and while the swipe has slid the page away:
                // the swipe refreshed the thumbnail when the gesture began; and while it stays on screen in the other pane).
                if (!leaveCaptureSuppressed && !stillShown) captureThumbnail(previous)
            }
            _activeTabId.value = id
            _currentWorkspaceId.value = tab.workspaceId
            _split.value = splitByWorkspace[tab.workspaceId]
            activeByWorkspace[tab.workspaceId] = id
        }
        // The sharper swipe preview follows the recently active tabs (it is captured when a tab is left).
        touchPreview(id)
        val now = SystemClock.elapsedRealtime()
        visibleTabIds.forEach { lastUsed[it] = now }
        lastUsed[id] = now
        if (!tab.isPrivate) lastNormalActive = id
        resumeVisible()
        enforceSleepPolicy()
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
        _fullScreen.value?.let { if (it.tabId !in after) exitFullScreen() }
        (before - after).forEach { id -> webViews[id]?.let(::pauseIfSilent) }
        (after - before).forEach { id -> ensureLive(id)?.onResume() }
    }

    /** Every tab on screen has its WebView, running (the active tab and, in a shown split, the other pane). */
    private fun resumeVisible() {
        visibleTabIds.forEach { ensureLive(it)?.onResume() }
    }

    // --- Split view API ---

    /**
     * The window can (or can no longer) draw two panes: a split's other tab is then on screen (or hidden). It comes on
     * screen like the focused one did: it counts as just used (so a sleeping policy pass keeps it) and the live-tab limit is applied.
     */
    fun setSplitAllowed(allowed: Boolean) {
        if (_splitAllowed.value == allowed) return
        withVisibilitySync { _splitAllowed.value = allowed }
        if (allowed) {
            val now = SystemClock.elapsedRealtime()
            visibleTabIds.forEach { lastUsed[it] = now }
            enforceSleepPolicy()
        }
        if (_split.value != null) showBar()
    }

    /** Sets (or, with null, removes) the remembered split of [workspaceId]; the current workspace's is shown at once. */
    private fun setSplit(workspaceId: String, pair: SplitPair?) {
        if (splitByWorkspace[workspaceId] == pair) return
        withVisibilitySync {
            if (pair == null) splitByWorkspace.remove(workspaceId) else splitByWorkspace[workspaceId] = pair
            if (workspaceId == _currentWorkspaceId.value) _split.value = pair
        }
        if (workspaceId == _currentWorkspaceId.value) showBar()
        schedulePersist()
    }

    /**
     * Starts a split of the active tab (kept on the left, focused when the split already exists) with [otherTabId], else
     * with the most recently used other tab of the workspace, else with a new blank tab (the palette opens for it).
     * Where a split already is, the other pane takes the tab. The new pane is focused.
     */
    fun openSplit(otherTabId: Long? = null): Boolean {
        // The floating video window owns that tab's WebView: asked for as a pane, it comes back to the browser first.
        if (otherTabId != null && otherTabId == _floating.value) expandFloating()
        val active = tab(_activeTabId.value)?.takeIf { a -> _tabs.value.any { it.id == a.id } } ?: return false
        val workspace = active.workspaceId
        val own = WorkspaceTabs.inWorkspace(_tabs.value, workspace)
        val current = splitByWorkspace[workspace]
        var blank = false
        val floating = _floating.value
        val partner = otherTabId?.takeIf { id -> id != active.id && id != floating && own.any { it.id == id } }
            ?: SplitOps.pickPartner(own.map { it.id }, active.id, lastUsed, excluded = setOfNotNull(floating))
            ?: newTab(isPrivate = active.isPrivate, background = true, workspaceId = workspace, blank = true).also { blank = true }
        val pair = if (current != null && active.id in current) SplitOps.replaceOther(current, active.id, partner)
            else SplitOps.open(active.id, partner) ?: return false
        if (current != null && pair != current) announceSuspendedReplace()
        showSplit(workspace, pair, focus = partner)
        if (blank) _paletteRequests.trySend(Unit)
        return true
    }

    /** Opens [url] in a new tab in the pane beside [sourceTabId] (the split starts when there is none); the new pane is focused. */
    fun openLinkInSplit(url: String, sourceTabId: Long) {
        if (sourceTabId == _floating.value) expandFloating() // the floating window's page cannot fill a pane while it floats
        val anchor = tab(sourceTabId)?.takeIf { a -> _tabs.value.any { it.id == a.id } } ?: tab(_activeTabId.value) ?: return
        val isPrivate = LinkActions.opensPrivate(anchor.isPrivate, false)
        val id = newTab(isPrivate = isPrivate, url = url, background = true, workspaceId = anchor.workspaceId)
        markActivation(id)
        val current = splitByWorkspace[anchor.workspaceId]
        val pair = if (current != null && anchor.id in current) SplitOps.replaceOther(current, anchor.id, id)
            else SplitOps.open(anchor.id, id) ?: return
        if (current != null && current != pair && anchor.id in current) announceSuspendedReplace()
        showSplit(anchor.workspaceId, pair, focus = id)
    }

    /** A pane of a split that is not on screen (the window is too narrow) was replaced: say so, nothing shows it. */
    private fun announceSuspendedReplace() {
        if (!_splitAllowed.value) showMessage(str(R.string.split_pane_replaced))
    }

    /** Puts [pair] in [workspace] and focuses [focus] (one of its tabs): the pane that was replaced is paused. */
    private fun showSplit(workspace: String, pair: SplitPair, focus: Long) {
        withVisibilitySync {
            splitByWorkspace[workspace] = pair
            if (workspace == _currentWorkspaceId.value) _split.value = pair
            activate(focus)
        }
    }

    /** Ends the split of the current workspace: both tabs stay open, the focused one fills the window. */
    fun closeSplit() {
        setSplit(_currentWorkspaceId.value, null)
    }

    /** Ctrl+\: ends the split of the current workspace, or starts one (see [openSplit]). */
    fun toggleSplit() {
        if (_split.value != null) closeSplit() else openSplit()
    }

    /** The pane's "x": the pane goes (its tab stays open in the list) and the other tab fills the window, focused. */
    fun closePane(tabId: Long) {
        val workspace = tab(tabId)?.workspaceId ?: return
        val survivor = splitByWorkspace[workspace]?.takeIf { tabId in it }?.let { SplitOps.survivor(it, tabId) } ?: return
        setSplit(workspace, null)
        activate(survivor)
    }

    fun swapSplit() {
        val workspace = _currentWorkspaceId.value
        splitByWorkspace[workspace]?.let { setSplit(workspace, SplitOps.swap(it)) }
    }

    /** The divider was released: the left pane's share of the width (kept per workspace, saved with the session). */
    fun setSplitRatio(ratio: Float) {
        val workspace = _currentWorkspaceId.value
        val pair = splitByWorkspace[workspace] ?: return
        val next = pair.withRatio(ratio)
        if (next == pair) return
        splitByWorkspace[workspace] = next
        _split.value = next
        schedulePersist()
    }

    /** F6 / Ctrl+Shift+\: the focus goes to the other pane (its page gets the keyboard). */
    fun focusOtherPane() {
        val pair = _split.value ?: return
        val from = _activeTabId.value
        val to = pair.other(from) ?: return
        activate(to)
        moveWebFocus(from, to, addressOnStartPage = true)
    }

    /**
     * A tap / click on a pane's own controls (its bar) gives that pane the focus: like F6, the keyboard goes to its page
     * (a page that is already focused keeps it; controls that open a field of their own take the focus from it later).
     */
    fun focusPane(id: Long) {
        val from = _activeTabId.value
        if (id == from) return
        switchTo(id)
        if (_activeTabId.value == id) moveWebFocus(from, id)
    }

    /**
     * Android View focus from [from]'s page to [to]'s (both on screen). A start page has no page to type into: the
     * keyboard (F6) goes to its address instead ([addressOnStartPage]: the palette opens), a click only leaves the old page.
     */
    private fun moveWebFocus(from: Long, to: Long, addressOnStartPage: Boolean = false) {
        val visible = visibleTabIds
        if (from !in visible || to !in visible) return
        webViews[from]?.let { runCatching { it.clearFocus() } }
        if (tab(to)?.showsStartPage() == true) {
            if (addressOnStartPage) _paletteRequests.trySend(Unit)
        } else {
            webViews[to]?.let { runCatching { it.requestFocus() } }
        }
    }

    // --- Navigation ---

    /** Input from the address bar (URL or search query). */
    /** [url] without tracking parameters when the setting is on. */
    fun cleanUrl(url: String): String = if (settingsFile.value.stripTracking) TrackingParams.clean(url) else url

    fun navigate(id: Long, input: String) {
        val resolved = UrlUtils.resolveInput(input, settingsFile.value.searchTemplate)?.let(::cleanUrl) ?: return
        val upgraded = httpsUpgrade(id, resolved)
        val url = upgraded ?: resolved
        if (upgraded != null) upgradedLoads[id] = resolved else upgradedLoads.remove(id)
        interstitials.remove(id)
        lastMainRequest[id] = url
        errorUrls.remove(id)
        if (tab(id)?.pageGone.let { it != null && it != PageGone.NONE }) {
            // The page's renderer died: any navigation gets a new WebView for the new URL (nothing to restore).
            update(id) { it.copy(pageGone = PageGone.NONE) }
            staleStates.add(id)
        }
        restoring.remove(id) // a navigation wins over a saved state still being read
        if (!_webViewsReady.value && webViews[id] == null) {
            // Before the first frame (app start, a link from another app): loaded when the tab gets its WebView.
            deferredLoads[id] = url
            update(id) { it.copy(url = url) }
            markActivation(id, url)
            return
        }
        val webView = ensureLive(id, restore = false)
        applyPageTheme(id, url) // before the load: the new page must start with the right colour scheme
        markActivation(id, url) // typed by the user: a short link that redirects to an app may ask
        webView?.loadUrl(url)
    }

    /** Shared or selected text from another app: a URL is opened, anything else is searched, in a new tab. */
    fun openExternalInput(input: String) {
        val url = UrlUtils.resolveInput(input, settingsFile.value.searchTemplate)?.let(::cleanUrl) ?: return
        if (UrlUtils.isHttpUrl(url)) newTab(url = url)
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
        val range = if (forward) (current + 1 until list.size) else (current - 1 downTo 0)
        return range.take(limit).mapNotNull { i ->
            val item = list.getItemAtIndex(i) ?: return@mapNotNull null
            val url = errorUrls[id]?.takeIf { i == current } ?: item.url
            if (url.startsWith("data:")) null else HistoryStep(i - current, item.title.orEmpty(), url)
        }
    }

    fun goBackOrForward(id: Long, steps: Int) {
        val webView = webViews[id] ?: return
        if (!webView.canGoBackOrForward(steps)) return
        val history = webView.copyBackForwardList()
        history.getItemAtIndex(history.currentIndex + steps)?.url?.let { applyPageTheme(id, it) }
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
        closeKeepingSplit(id, opener)
        switchTo(opener)
    }
    fun goForward(id: Long) = goHistory(id, 1)

    /**
     * Closes a tab that was opened from [opener]. When it sits in a split, the opener takes its pane (the split stays)
     * instead of the split ending, which is what closing a tab does otherwise.
     */
    private fun closeKeepingSplit(id: Long, opener: Long?) {
        val closing = tab(id)
        val pair = closing?.let { splitByWorkspace[it.workspaceId] }?.takeIf { id in it }
        if (closing != null && pair != null && opener != null && opener != _floating.value &&
            _tabs.value.any { it.id == opener && it.workspaceId == closing.workspaceId }
        ) {
            // The opener takes the closing tab's own pane (it may be the unfocused one), then closing it leaves the split alone.
            withVisibilitySync {
                setSplitQuietly(closing.workspaceId, SplitOps.replacePane(pair, id, opener))
                if (_activeTabId.value == id) activate(opener)
            }
        }
        closeTab(id)
    }

    /** Stores [pair] as [workspaceId]'s split (shown at once in the current workspace) without the bar / persist follow-ups. */
    private fun setSplitQuietly(workspaceId: String, pair: SplitPair) {
        splitByWorkspace[workspaceId] = pair
        if (workspaceId == _currentWorkspaceId.value) _split.value = pair
    }


    /** Back / forward: the page theme of the target site is applied before the history entry is shown. */
    private fun goHistory(id: Long, delta: Int) {
        val webView = webViews[id] ?: return
        val history = webView.copyBackForwardList()
        history.getItemAtIndex(history.currentIndex + delta)?.url?.let { applyPageTheme(id, it) }
        if (delta < 0) webView.goBack() else webView.goForward()
    }
    fun stop(id: Long) { webViews[id]?.stopLoading() }

    fun reload(id: Long) {
        val gone = tab(id)
        if (gone != null && gone.pageGone != PageGone.NONE) {
            // The page's renderer died: a new WebView loads the page again (no saved state, it may be older).
            update(id) { it.copy(pageGone = PageGone.NONE) }
            staleStates.add(id)
            ensureLive(id)?.onResume()
            return
        }
        val webView = webViews[id] ?: return
        // An error or warning page: its address again, through HTTPS-Only (a warning page names the http address).
        val failed = errorUrls.remove(id)
        if (failed != null) {
            interstitials.remove(id)
            loadMain(id, webView, failed)
            return
        }
        // An http page (HTTPS-Only turned on since it loaded): reloaded over https, never silently over http.
        val current = webView.url
        if (current != null && httpsUpgrade(id, current) != null) loadMain(id, webView, current) else webView.reload()
    }

    override fun retryFailedLoad(tabId: Long) = reload(tabId)

    // --- Full screen video ---


    override fun showCustomView(tabId: Long, view: android.view.View, callback: WebChromeClient.CustomViewCallback) {
        // Only a tab on screen (either pane of a split) may go full screen (over the whole window); a second request replaces the first.
        if (tabId !in visibleTabIds) return callback.onCustomViewHidden()
        _fullScreen.value?.callback?.onCustomViewHidden()
        _fullScreen.value = FullScreen(tabId, view, callback)
    }

    override fun hideCustomView() {
        _fullScreen.value = null
    }

    /** The user left full screen (back, or switching tabs): tell the page. */
    fun exitFullScreen() {
        val current = _fullScreen.value ?: return
        _fullScreen.value = null
        runCatching { current.callback.onCustomViewHidden() }
    }

    // --- New windows (target=_blank, window.open) ---

    /** `window.close()`: only a tab that a page opened (it has an opener) may close itself. */
    override fun closeWindow(tabId: Long) {
        val tab = _tabs.value.firstOrNull { it.id == tabId } ?: return
        if (tab.openerId == null) return
        val opener = backTarget(tab.copy(canGoBack = false))
        // A pane that is not the focused one closes without taking the focus away from the other.
        val keepFocus = _activeTabId.value != tabId && splitByWorkspace[tab.workspaceId]?.contains(tabId) == true
        closeKeepingSplit(tabId, opener)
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
        val id = newTab(
            isPrivate = source.isPrivate, workspaceId = source.workspaceId, blank = true, openerId = opener, background = background,
        )
        // A background tab has no WebView yet, and the transport needs one now.
        val webView = webViews[id] ?: ensureLive(id) ?: run { if (background) closeTab(id); return false }
        markActivation(id) // opened by a tap: its first redirects may start an app
        (resultMsg.obj as? WebView.WebViewTransport)?.webView = webView
        resultMsg.sendToTarget()
        if (background) {
            update(id) { it.copy(openerId = opener) }
            lastUsed[id] = SystemClock.elapsedRealtime() // not the first to go to sleep while the page loads in it
            loadingTransports += id // and never at all before the first load ends (maxLive 2 with a full split would pick it)
            enforceSleepPolicy()
            showMessage(str(R.string.link_opened_background), str(R.string.message_switch)) { switchTo(id) }
        }
        return true
    }

    /** The WebView of a tab (rebuilt from saved state when the tab was sleeping). */
    fun webViewFor(id: Long): WebView? = webViews[id] ?: ensureLive(id)

    // --- WebView lifecycle / sleeping ---

    private fun ensureLive(id: Long, restore: Boolean = true): WebView? {
        webViews[id]?.let { return it }
        // Not before the first frame, not while the system WebView is broken, not for a page whose renderer died.
        if (!_webViewsReady.value || _webViewProblem.value != null) return null
        val tab = _tabs.value.firstOrNull { it.id == id } ?: return null
        if (tab.pageGone != PageGone.NONE) return null
        val webView = createWebView(tab) ?: return null
        webViews[id] = webView
        update(id) { it.copy(sleeping = false) }
        val deferred = deferredLoads.remove(id)
        val stale = staleStates.remove(id)
        if (deferred != null) {
            loadMain(id, webView, deferred)
        } else if (restore && !tab.isPrivate) {
            val fresh = if (stale || restoreDisabled) null else pendingStates[id]
            when {
                stale || restoreDisabled -> loadTabUrl(id, webView)
                // Captured moments ago and still being written: restore from memory right away.
                fresh != null -> if (restoreFrom(id, webView, fresh)) onRestored(id, webView) else loadTabUrl(id, webView)
                // Only a tab that was asleep can have a state on disk; a new (blank / window.open) tab loads itself.
                tab.sleeping && tab.url.isNotBlank() -> restoreFromDisk(id, webView)
                else -> loadTabUrl(id, webView)
            }
        } else if (restore && stale && tab.url.isNotBlank()) {
            // A private tab whose renderer died (nothing saved to restore): load the page again.
            loadMain(id, webView, tab.url)
        }
        return webView
    }

    /** A woken tab without a state to restore loads its URL. */
    private fun loadTabUrl(id: Long, webView: WebView) {
        val saved = tab(id)?.url?.takeIf { it.isNotBlank() } ?: return
        loadMain(id, webView, saved)
    }

    /**
     * Every main-frame load the app starts goes through here (WebView.loadUrl skips shouldOverrideUrlLoading, so
     * nothing else would upgrade it): HTTPS-Only upgrades an http address, the request is remembered, and the page
     * theme of the target applies before it starts.
     */
    private fun loadMain(id: Long, webView: WebView, url: String) {
        val upgraded = httpsUpgrade(id, url)
        if (upgraded != null) upgradedLoads[id] = url
        val target = upgraded ?: url
        lastMainRequest[id] = target
        applyPageTheme(id, target)
        webView.loadUrl(target)
    }

    /** [loadMain] in the tab's WebView; false when the tab has none. */
    private fun loadMain(id: Long, url: String): Boolean {
        val webView = webViews[id] ?: return false
        loadMain(id, webView, url)
        return true
    }

    private fun onRestored(id: Long, webView: WebView) =
        onNavState(id, webView.url, webView.canGoBack(), webView.canGoForward())

    /**
     * Restores a sleeping tab's back/forward list from a flattened state (main thread: a fresh Bundle per restore). A
     * blob the installed WebView rejects (written by another provider version, cut short by a kill) is deleted and the
     * tab loads its URL instead: one bad blob must not make every launch crash on the same tab.
     */
    private fun restoreFrom(id: Long, webView: WebView, bytes: ByteArray): Boolean {
        val bundle = WebViewState.toBundle(bytes)
        if (bundle != null && WebViewState.restore(webView, bundle)) return true
        android.util.Log.w(TAG, "discarding saved state of tab $id (rejected by the WebView)")
        pendingStates.remove(id, bytes)
        persist.launch { sessionStore.deleteTabState(id) }
        return false
    }

    /**
     * The state file is read on the blob lane (after any write still queued there, so it is never older than what was
     * saved), then restored on the main thread; the tab shows as loading meanwhile. A navigation, sleep, close or
     * renderer death in between supersedes the read.
     */
    private fun restoreFromDisk(id: Long, webView: WebView) {
        restoring[id] = webView
        update(id) { it.copy(progress = 0) }
        viewModelScope.launch {
            val bytes = persist.async { sessionStore.readTabState(id) }.await()
            if (restoring[id] !== webView || webViews[id] !== webView) return@launch
            restoring.remove(id)
            update(id) { it.copy(progress = 100) } // the WebView's own callbacks report the load from here on
            if (bytes != null && restoreFrom(id, webView, bytes)) onRestored(id, webView) else loadTabUrl(id, webView)
        }
    }

    private fun sleep(id: Long) {
        val webView = webViews.remove(id) ?: return
        webMedia.clear(id)
        _audible.update { it - id }
        pageZoom.remove(id)
        val tab = _tabs.value.firstOrNull { it.id == id }
        if (tab != null && !tab.isPrivate) saveTabState(id, webView)
        restoring.remove(id)
        cancelDialogsOf(id)
        destroy(webView, wasPrivate = false)
        update(id) { it.copy(sleeping = true, progress = 100) }
    }

    private fun enforceSleepPolicy() {
        val visible = visibleTabIds
        val live = webViews.keys.mapNotNull { id ->
            val tab = _tabs.value.firstOrNull { it.id == id } ?: return@mapNotNull null
            LiveTab(id, lastUsed[id] ?: 0L, id in visible, protected = tab.neverSleep || tab.pinned || tab.isPrivate || id == _floating.value || id in loadingTransports)
        }
        SleepPolicy.pickVictims(live, maxLive).forEach(::sleep)
    }

    /**
     * `WebView.saveState` and flattening it run on the main thread (a WebView call, then a memory copy; the Bundle is
     * never handed to another thread), the file write (no fsync, it is a cache) on the blob lane: a tab switch never
     * waits for storage.
     */
    private fun saveTabState(id: Long, webView: WebView) {
        if (restoring[id] === webView) return // its saved state has not even been applied yet: keep it
        val bytes = WebViewState.capture(webView)
        staleStates.remove(id)
        if (bytes == null) {
            // Nothing could be saved: an older blob must not come back with an older page.
            pendingStates.remove(id)
            persist.launch { sessionStore.deleteTabState(id) }
            return
        }
        pendingStates[id] = bytes
        persist.launch {
            sessionStore.writeTabState(id, bytes)
            pendingStates.remove(id, bytes)
        }
    }

    /**
     * A tab's renderer process died ([MonoWebViewClient.onRenderProcessGone]). Its WebView is unusable: it is dropped
     * here (the app must survive). A tab on screen shows "page closed, reload"; others just sleep and load their URL
     * when shown again. Nothing is recreated automatically, so a renderer that keeps dying cannot loop.
     */
    override fun onRendererGone(tabId: Long, didCrash: Boolean) {
        val webView = webViews.remove(tabId) ?: return
        android.util.Log.w(TAG, "renderer of tab $tabId gone (crash=$didCrash)")
        val inPictureInPicture = _pictureInPicture.value && (_floating.value == tabId || webMedia.state.value?.tabId == tabId)
        webMedia.clear(tabId)
        cancelDialogsOf(tabId)
        if (_fullScreen.value?.tabId == tabId) _fullScreen.value = null
        if (_floating.value == tabId) {
            _floating.value = null
            floatingCopy = null // the copy below stays an ordinary tab
        }
        if (floatingCopy == tabId) floatingCopy = null
        if (inPictureInPicture) _pictureInPicture.value = false // nothing left to show in the floating window
        _loadProgress.update { it - tabId }
        _audible.update { it - tabId }
        pageZoom.remove(tabId)
        pendingBlocked.remove(tabId)
        _blocked.update { it - tabId }
        pendingStates.remove(tabId)
        restoring.remove(tabId)
        forgetWebView(webView)
        (webView.parent as? ViewGroup)?.removeView(webView)
        runCatching { webView.destroy() }
        if (_glance.value?.id == tabId) {
            closeGlance()
            return
        }
        // Whatever state was saved for it is older than the page it showed.
        staleStates.add(tabId)
        persist.launch { sessionStore.deleteTabState(tabId) }
        val shown = tabId in visibleTabIds
        val gone = if (didCrash) PageGone.CRASHED else PageGone.KILLED
        // No history any more: system Back must not be swallowed by a page that cannot go back (it closes / leaves).
        update(tabId) {
            it.copy(sleeping = true, progress = 100, canGoBack = false, canGoForward = false, pageGone = if (shown) gone else PageGone.NONE)
        }
    }

    // --- The display the WebViews are drawn on (phone screen, Samsung DeX monitor) ---

    /** A display and its density: what a page's device scale (devicePixelRatio) follows. */
    private data class DisplayScale(val displayId: Int, val densityDpi: Int)

    private var webViewDisplay: android.view.Display? = null
    /** The activity whose window shows the pages: its window manager is what a page WebView reports the window size from (see [PageThemeContext]). */
    private var windowOwner: java.lang.ref.WeakReference<android.app.Activity>? = null
    private var webViewScale: DisplayScale? = null
    private val _webViewGeneration = MutableStateFlow(0)
    /** Bumped when WebViews were replaced in place (the screen then re-attaches them; a sleeping tab's wake-up needs no signal). */
    val webViewGeneration: StateFlow<Int> = _webViewGeneration.asStateFlow()

    /**
     * Context a WebView is created with. Chromium takes the device scale (devicePixelRatio) from the display of that
     * context; the application context belongs to the phone's own screen, so on a DeX monitor (160 dpi next to the
     * phone's 420) pages would be drawn at the phone's scale, ~2.6x too large. Hence a context of the display the
     * activity is on (not the Activity itself, which the WebViews outlive).
     */
    private fun webViewBaseContext(): Context {
        val app = getApplication<Application>()
        val display = webViewDisplay ?: return app
        return runCatching { app.createDisplayContext(display) }.getOrDefault(app)
    }

    /**
     * The activity reports the display it is on (create, resume, configuration change). When the display or its density
     * changed since the WebViews were created (phone <-> DeX, display size setting), they are rebuilt: a WebView keeps
     * the scale it was created with. A plain window resize changes neither, so it never gets here.
     */
    fun onDisplayChanged(display: android.view.Display?, window: android.app.Activity? = null) {
        if (window != null) windowOwner = java.lang.ref.WeakReference(window)
        if (display == null) return
        val metrics = android.util.DisplayMetrics()
        @Suppress("DEPRECATION")
        runCatching { display.getRealMetrics(metrics) }.onFailure { return }
        val scale = DisplayScale(display.displayId, metrics.densityDpi)
        webViewDisplay = display
        if (scale == webViewScale) return
        webViewScale = scale
        if (webViews.isNotEmpty()) rebuildWebViews()
    }

    /**
     * Replaces every live WebView with one created for the current display, keeping each page's history: tabs that are
     * on screen (and private or floating ones, which cannot sleep) are rebuilt at once from their state kept in memory
     * (nothing private touches the disk); other tabs go to sleep and wake up with the new scale. A Glance (a throwaway
     * preview) is closed.
     */
    private fun rebuildWebViews() {
        _glance.value?.let { closeGlance() }
        // A page element that is full screen: the page leaves it while its WebView is still alive (the layer would
        // otherwise keep showing the custom view of a WebView that is destroyed below).
        if (_fullScreen.value != null) exitFullScreen()
        for (id in webViews.keys.toList()) {
            // A WebView just handed to a window.open transport must stay as it is until that page has loaded (then it is rebuilt).
            if (id in loadingTransports) { staleTransports += id; continue }
            rebuildWebView(id)
        }
        _webViewGeneration.update { it + 1 }
    }

    /** Transports that were skipped by a rebuild (see [rebuildWebViews]): they are rebuilt once their first load has ended. */
    private val staleTransports = HashSet<Long>()

    /** A window.open transport finished its first load: if a display change skipped it meanwhile, it gets the new scale now. */
    private fun rebuildStaleTransport(id: Long) {
        if (!staleTransports.remove(id)) return
        // Not from inside the page client's callback: the old WebView is destroyed.
        mainHandler.post {
            if (webViews[id] == null || id in loadingTransports) return@post
            rebuildWebView(id)
            _webViewGeneration.update { it + 1 }
        }
    }

    /** One tab's WebView for the current display: slept when it is not on screen, else rebuilt from its state (see [rebuildWebViews]). */
    private fun rebuildWebView(id: Long) {
        val tab = tab(id) ?: return
        val old = webViews[id] ?: return
        if (id !in visibleTabIds && !tab.isPrivate && id != _floating.value) { sleep(id); return }
        val bytes = WebViewState.capture(old)
        webViews.remove(id)
        webMedia.clear(id)
        _audible.update { it - id }
        pageZoom.remove(id)
        restoring.remove(id)
        cancelDialogsOf(id)
        destroy(old, tab.isPrivate)
        if (!tab.isPrivate) {
            // Normal tab: the same as a sleep and a wake (the state also goes to disk, like at any sleep).
            if (bytes != null) { pendingStates[id] = bytes; persist.launch { sessionStore.writeTabState(id, bytes); pendingStates.remove(id, bytes) } }
            else { pendingStates.remove(id); persist.launch { sessionStore.deleteTabState(id) } }
            staleStates.remove(id)
        }
        val fresh = ensureLive(id, restore = false) ?: return
        val restored = bytes != null && restoreFrom(id, fresh, bytes)
        if (restored) onRestored(id, fresh) else loadTabUrl(id, fresh)
    }

    /**
     * A new WebView for [tab], or null when the system WebView cannot be created (missing, disabled, being updated):
     * [webViewProblem] then explains it on screen instead of the app crashing at every launch.
     */
    private fun createWebView(tab: Tab): WebView? {
        val pageContext = PageThemeContext(webViewBaseContext()) { windowOwner?.get()?.takeUnless { it.isDestroyed } }
        val webView = try {
            pageContext.dark = isPageDark(tab.isPrivate, tab.url)
            MonoWebView(pageContext)
        } catch (t: Throwable) {
            android.util.Log.e(TAG, "WebView unavailable", t)
            _webViewProblem.value = WebViewProblem(
                missing = WebViewSupport.providerMissing(t),
                detail = listOfNotNull(WebViewSupport.providerDescription(), t.toString()).joinToString("\n"),
            )
            return null
        }
        return try {
            configureWebView(tab, webView, pageContext)
            webView
        } catch (t: Throwable) {
            android.util.Log.e(TAG, "WebView setup failed", t)
            forgetWebView(webView)
            runCatching { webView.destroy() }
            // The WebView itself was created: the provider is there, this is a failure to retry, not a missing app.
            _webViewProblem.value = WebViewProblem(
                missing = false, detail = listOfNotNull(WebViewSupport.providerDescription(), t.toString()).joinToString("\n"),
            )
            null
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView(tab: Tab, webView: MonoWebView, pageContext: PageThemeContext) {
        // Application context: the WebView outlives the Activity (config changes are handled manually).
        // Dialogs, file choosers and permission requests are routed through [TabUi] / [host] instead.
        // The page theme (prefers-color-scheme) comes from the theme of this context, not from the browser UI.
        pageContexts[webView] = pageContext
        webView.onUserTap = { markActivation(tab.id) }
        webView.keepPlayingInBackground = {
            webMedia.state.value?.let { it.tabId == tab.id && it.playing } == true || _floating.value == tab.id
        }
        // Profile must be set before any other WebView call.
        if (tab.isPrivate && privateProfilesSupported) {
            ProfileStore.getInstance().getOrCreateProfile(PRIVATE_PROFILE)
            WebViewCompat.setProfile(webView, PRIVATE_PROFILE)
        }
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            setGeolocationEnabled(true) // every request still goes through the per-origin prompt
            // target=_blank and window.open become new tabs (see createWindow); scripts cannot open windows on their own.
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            textZoom = siteTextZoom(tab.isPrivate, tab.url)
            // Pinch-to-zoom without the old on-screen +/- buttons.
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            if (tab.isPrivate && !privateProfilesSupported) {
                // Fallback: no separate profile. TODO: real isolation; cookies/storage are shared with normal tabs.
                cacheMode = WebSettings.LOAD_NO_CACHE
            }
        }
        if (tab.desktopMode) applyDesktopMode(webView, true)
        applyPageTheme(webView, pageContext, pageContext.dark, force = true)
        // Renderers of tabs that are not on screen get a lower priority (the system may reclaim them first).
        webView.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, true)
        webView.webViewClient = MonoWebViewClient(tab.id, adBlocker, this, this, if (tab.isPrivate) null else monoApp.blockStats)
        adBlocker.attach(webView) // adblock: cosmetic
        webView.webChromeClient = MonoWebChromeClient(tab.id, this, this)
        webView.addJavascriptInterface(BlobBridge(tab.id), BlobDownload.BRIDGE)
        webView.addJavascriptInterface(MediaBridge(tab.id), com.voluene.monobrowser.media.WebMediaHub.BRIDGE)
        if (WebViewSupport.has(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            runCatching { WebViewCompat.addDocumentStartJavaScript(webView, com.voluene.monobrowser.media.WebMediaHub.SCRIPT, setOf("*")) }
        }
        syncPageZoomScript(webView, tab.isPrivate)
        webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            startDownload(tab.id, url, userAgent, contentDisposition, mimeType)
        }
        webView.setFindListener { ordinal, matches, _ -> onFindResult(tab.id, ordinal, matches) }
        webView.setOnLongClickListener { handleLongPress(tab.id, webView) }
        webView.onSecondaryClick = { handleMouseSecondary(tab.id, webView) }
        webView.onDropPermissions = { host?.requestDropPermissions(it) }
        webView.acceptsDrops = { pageAcceptsDrop(tab.id) }
        // The page's real context menu (links, pictures, text, the page); the Glance preview keeps the native hit test.
        if (_glance.value?.id != tab.id) installPageMenuBridge(tab.id, webView)
        webView.onMiddleClick = { handleMouseLink(tab.id, webView, background = true) }
        // A touch or click in a pane of a split focuses it (the active tab is always the focused pane's).
        webView.onTouchDown = { if (tab.id != _activeTabId.value && tab.id in visibleTabIds) activate(tab.id) }
        webView.onWheelZoom = { up ->
            // Same step table and per-site store as Ctrl+= / Ctrl+- (a page being shown, not a tab in the background).
            if (tab.id in visibleTabIds) setSitePageZoom(tab.id, com.voluene.monobrowser.ui.browser.pageZoomStep(sitePageZoom(tab.id), up))
        }
        webView.setOnScrollChangeListener { _, _, scrollY, _, oldScrollY -> onScrolled(tab.id, scrollY - oldScrollY, scrollY) }
        if (tab.muted) applyMute(tab.id, webView, true)
        applyUserscripts(tab.isPrivate, webView)
    }

    // --- Right-click menu of the page ---

    /** WebViews whose page reports right clicks (the bridge and its script are installed): they own the link / image menus too. */
    private val pageMenuBridged: MutableSet<WebView> = java.util.Collections.newSetFromMap(java.util.IdentityHashMap())

    /** When each tab's page last reported a right click (answered or not): a silent page falls back to the native hit test. */
    private val pageMenuAnswered = HashMap<Long, Long>()

    private fun installPageMenuBridge(tabId: Long, webView: MonoWebView) {
        if (!WebViewSupport.has(WebViewFeature.WEB_MESSAGE_LISTENER)) return
        runCatching {
            WebViewCompat.addWebMessageListener(webView, PageMenuScript.BRIDGE, setOf("*")) { _, message, sourceOrigin, isMainFrame, _ ->
                onPageMenuMessage(tabId, webView, message.data, isMainFrame, sourceOrigin.toString())
            }
            pageMenuBridged.add(webView)
            if (documentStartScripts) WebViewCompat.addDocumentStartJavaScript(webView, PageMenuScript.SCRIPT, setOf("*"))
        }
    }

    /** Without document-start scripts the listener script goes in once the page has loaded (it is idempotent). */
    private fun injectPageMenuFallback(tabId: Long) {
        if (documentStartScripts) return
        val webView = webViews[tabId] ?: return
        if (webView in pageMenuBridged) runCatching { webView.evaluateJavascript(PageMenuScript.SCRIPT, null) }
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
        if (webViews[tabId] !== webView) return
        if (!isMainFrame || !PageMenuLogic.fromPageOrigin(sourceOrigin, webView.url)) return
        pageMenuAnswered[tabId] = SystemClock.uptimeMillis()
        val tab = tab(tabId) ?: return
        if (tabId !in visibleTabIds || PrivateLock.redact(_privateLocked.value, tab.isPrivate)) return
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

    /** The link / image menu replaces whatever menu of a page is open (one menu at a time). */
    private fun showLinkMenu(state: LinkMenuState) {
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
        pointerMenusAllowed = allowed
        if (!allowed) _pageMenu.value = null
    }

    /** The fallback of each tab's last right click that waits for the page's report. */
    private val secondaryFallbacks = HashMap<Long, Runnable>()

    /**
     * The right button on a page whose script owns the menu: nothing here unless the page stayed silent (no report after
     * [PageMenuLogic.NATIVE_FALLBACK_MS]: the bridge or its script is not there, e.g. a page that took the document over, or a
     * frame's own link), when the hit test opens the link menu as before. A WebView without the bridge goes straight to the hit test.
     * The fallback takes the press first, so a report that comes late does not open a second menu.
     */
    private fun handleMouseSecondary(tabId: Long, webView: MonoWebView) {
        if (webView !in pageMenuBridged) return fallbackToHitTest(tabId, webView)
        val pressedAt = webView.secondaryPressedAt
        val wait = (PageMenuLogic.NATIVE_FALLBACK_MS - (SystemClock.uptimeMillis() - pressedAt)).coerceAtLeast(0)
        secondaryFallbacks.remove(tabId)?.let(mainHandler::removeCallbacks)
        val fallback = Runnable {
            secondaryFallbacks.remove(tabId)
            if ((pageMenuAnswered[tabId] ?: 0L) < pressedAt) fallbackToHitTest(tabId, webView)
        }
        secondaryFallbacks[tabId] = fallback
        mainHandler.postDelayed(fallback, wait)
    }

    private fun fallbackToHitTest(tabId: Long, webView: MonoWebView) {
        val tab = tab(tabId) ?: return
        if (tabId !in visibleTabIds || PrivateLock.redact(_privateLocked.value, tab.isPrivate)) return
        val at = webView.takeSecondaryPress() ?: return
        handleMouseLink(tabId, webView, background = false, at = at)
    }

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

    /** Reads the selected text aloud (the article is the selection; a private tab's stays private). */
    fun readAloudSelection(tabId: Long, selection: String) {
        val tab = tab(tabId) ?: return
        val blocks = PageMenuLogic.paragraphs(selection).map { com.voluene.monobrowser.reader.ReaderBlock(com.voluene.monobrowser.reader.BlockKind.PARAGRAPH, it) }
        if (blocks.isEmpty()) return
        val article = ReaderArticle(
            title = tab.title.ifBlank { UrlUtils.shortUrlLabel(tab.url) }, site = HostUtils.hostOfUrl(tab.url).orEmpty().removePrefix("www."),
            byline = "", url = tab.url, blocks = blocks,
        )
        readAloud(tab, article, 0)
        showMessage(str(R.string.read_aloud_started), str(R.string.read_aloud_stop)) { monoApp.readAloud.stop() }
    }

    /** Appends the selected text, with its page, to the most recent note (never from a private tab). */
    fun addSelectionToNote(tabId: Long, selection: String): Boolean {
        val tab = tab(tabId) ?: return false
        val url = errorUrls[tabId] ?: tab.url
        if (tab.isPrivate || !UrlUtils.isHttpUrl(url)) return false
        val id = notes.appendQuote(selection, tab.title, url)
        val title = notes.titleOf(id).ifBlank { getApplication<Application>().getString(R.string.notes_untitled) }
        toast(R.string.notes_page_added, title)
        return true
    }

    // --- Userscripts ---

    val userscripts = monoApp.userscripts

    /** Document-start registrations of userscripts per WebView (removed and re-added when the scripts change). */
    private val userscriptHandlers = java.util.IdentityHashMap<WebView, List<androidx.webkit.ScriptHandler>>()

    private fun userscriptsAllowed(isPrivate: Boolean) = !isPrivate || settingsFile.value.userscriptsInPrivate

    /** (Re)registers the enabled userscripts on [webView]; they apply from its next page on. */
    private fun applyUserscripts(isPrivate: Boolean, webView: WebView) {
        userscriptHandlers.remove(webView)?.forEach { runCatching { it.remove() } }
        if (!WebViewSupport.has(WebViewFeature.DOCUMENT_START_SCRIPT) || !userscriptsAllowed(isPrivate)) return
        val handlers = userscripts.enabled().mapNotNull { (script, source) ->
            runCatching {
                WebViewCompat.addDocumentStartJavaScript(webView, com.voluene.monobrowser.userscripts.UserscriptInjector.wrap(script, source), setOf("*"))
            }.getOrNull()
        }
        if (handlers.isNotEmpty()) userscriptHandlers[webView] = handlers
    }

    /**
     * Without document-start scripts: every enabled script whose patterns match runs once the page has loaded (each
     * script's wrapper still waits for its `@run-at`, and runs at most once per document).
     */
    private fun runFallbackUserscripts(tabId: Long, url: String) {
        if (WebViewSupport.has(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        val isPrivate = tab(tabId)?.isPrivate ?: (_glance.value?.takeIf { it.id == tabId }?.isPrivate == true)
        if (!userscriptsAllowed(isPrivate) || tabId in errorUrls) return
        val webView = webViews[tabId] ?: return
        userscripts.enabled().filter { (s, _) -> com.voluene.monobrowser.userscripts.MatchPattern.applies(s.meta, url) }.forEach { (s, source) ->
            runCatching { webView.evaluateJavascript(com.voluene.monobrowser.userscripts.UserscriptInjector.wrap(s, source), null) }
        }
    }

    private fun reapplyUserscripts() {
        webViews.forEach { (id, webView) ->
            val isPrivate = tab(id)?.isPrivate ?: (_glance.value?.takeIf { it.id == id }?.isPrivate == true)
            applyUserscripts(isPrivate, webView)
        }
    }

    /** Adds a script from text (pasted or read from a file); false when it is not a userscript. */
    fun addUserscript(source: String): Boolean {
        val added = userscripts.add(source) != null
        toast(if (added) R.string.userscript_added else R.string.userscript_invalid)
        return added
    }

    /** Reads a `.user.js` picked with the system file picker (off the main thread), then adds it. */
    fun addUserscriptFrom(uri: Uri) {
        val app = getApplication<Application>()
        viewModelScope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    app.contentResolver.openInputStream(uri)?.use { input ->
                        val bytes = input.readNBytesCompat(com.voluene.monobrowser.userscripts.UserscriptParser.MAX_SOURCE_CHARS * 2 + 1)
                        if (bytes.size > com.voluene.monobrowser.userscripts.UserscriptParser.MAX_SOURCE_CHARS * 2) null else String(bytes, Charsets.UTF_8)
                    }
                }.getOrNull()
            }
            if (text == null) toast(R.string.userscript_invalid) else addUserscript(text)
        }
    }

    fun setUserscriptEnabled(id: String, enabled: Boolean) = userscripts.setEnabled(id, enabled)

    /** Saves the user's own adblock rules (off the main thread) and rebuilds the engine with them. */
    fun saveUserRules(text: String) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { adBlocker.writeUserRules(text) }
            toast(if (ok) R.string.adblock_rules_saved else R.string.adblock_rules_failed)
        }
    }

    fun removeUserscript(id: String) = userscripts.remove(id)

    /** The WebView's own (mobile) user agent; never read from a WebView that may already be in desktop mode. */
    private val mobileUserAgent: String by lazy { WebSettings.getDefaultUserAgent(getApplication()) }

    /** Client Hints (Sec-CH-UA-Mobile/Platform, navigator.userAgentData) of a WebView that is not in desktop mode. */
    private var defaultUaMetadata: androidx.webkit.UserAgentMetadata? = null

    private fun applyUserAgentMetadata(webView: WebView, desktop: Boolean) {
        if (!WebViewSupport.has(WebViewFeature.USER_AGENT_METADATA)) return
        runCatching {
            val settings = webView.settings
            val base = defaultUaMetadata ?: WebSettingsCompat.getUserAgentMetadata(settings).also {
                // The first call is always on a WebView that is not yet in desktop mode (fresh, or toggled on).
                defaultUaMetadata = it
            }
            if (desktop) {
                WebSettingsCompat.setUserAgentMetadata(
                    settings,
                    androidx.webkit.UserAgentMetadata.Builder(base)
                        .setMobile(false)
                        .setPlatform("Linux")
                        .setPlatformVersion("6.5.0")
                        .setArchitecture("x86")
                        .setBitness(64)
                        .setModel("")
                        .setWow64(false)
                        .build(),
                )
            } else {
                WebSettingsCompat.setUserAgentMetadata(settings, base)
            }
        }
    }

    private fun applyDesktopMode(webView: WebView, desktop: Boolean) {
        val settings = webView.settings
        val mobile = mobileUserAgent
        settings.userAgentString = if (desktop) DesktopMode.userAgent(mobile) else null // null = WebView default
        applyUserAgentMetadata(webView, desktop)
        // Desktop pages are laid out at their full width and zoomed out to fit, like a desktop browser.
        settings.useWideViewPort = desktop
        settings.loadWithOverviewMode = desktop
    }

    /** "Desktop site" on/off for a tab; the page is reloaded with the new user agent. */
    fun toggleDesktopMode(id: Long) {
        val tab = _tabs.value.firstOrNull { it.id == id } ?: return
        val desktop = !tab.desktopMode
        update(id) { it.copy(desktopMode = desktop) }
        webViews[id]?.let { webView ->
            applyDesktopMode(webView, desktop)
            // A mobile host (m.youtube.com) is replaced by its desktop host; turning it off just reloads (sites redirect back).
            val mobileUrl = webView.url?.takeIf { desktop }?.let { DesktopMode.desktopUrl(it) }
            if (mobileUrl != null) loadMain(id, webView, mobileUrl) else reload(id)
        }
        schedulePersist()
        toast(if (desktop) R.string.desktop_mode_on else R.string.desktop_mode_off)
    }

    private val privateProfilesSupported: Boolean
        get() = WebViewSupport.has(WebViewFeature.MULTI_PROFILE)

    private fun destroy(webView: WebView, wasPrivate: Boolean) {
        if (wasPrivate && !privateProfilesSupported) {
            webView.clearCache(true)
            webView.clearHistory()
            webView.clearFormData()
        }
        forgetWebView(webView)
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.destroy()
    }

    /** Drops what the manager keeps per WebView (each holds the view alive): when it is destroyed, or its renderer died. */
    private fun forgetWebView(webView: WebView) {
        pageContexts.remove(webView)
        pageMenuBridged.remove(webView)
        pageZoomScripts.remove(webView)
        userscriptHandlers.remove(webView)
    }

    /** Called after the last private tab is closed. */
    private fun clearPrivateData() {
        privateSessionEnded()
        siteThemes.clearPrivate()
        privateSiteZoom = null
        privateHttpsExceptions.clear()
        privateCertExceptions.clear()
        if (privateProfilesSupported) {
            // Deleting a profile requires that no WebView uses it (all private WebViews are destroyed by now).
            runCatching { ProfileStore.getInstance().deleteProfile(PRIVATE_PROFILE) }
        }
        else if (settingsFile.value.privateClearShared) {
            // No separate profile: private tabs shared the cookie jar and storage with normal tabs. The user chose to
            // delete ALL of it when the private session ends (signs out of sites in normal tabs as well).
            clearSharedWebData()
        }
    }

    /** All cookies and site storage of the shared (default) WebView profile. */
    private fun clearSharedWebData() {
        // Exit ends the process once this has flushed (MonoApp.endAfterExit waits for it).
        val done = kotlinx.coroutines.CompletableDeferred<Unit>()
        monoApp.exitWaits.removeAll { it.isCompleted }
        monoApp.exitWaits += done
        runCatching {
            CookieManager.getInstance().removeAllCookies {
                runCatching { CookieManager.getInstance().flush() }
                done.complete(Unit)
            }
        }.onFailure { done.complete(Unit) }
        runCatching { WebStorage.getInstance().deleteAllData() }
    }

    /** Opening a private tab on a WebView without profiles: the user is told once per private session (see [privateWarning]). */
    private val _privateWarning = MutableStateFlow(false)
    val privateWarning: StateFlow<Boolean> = _privateWarning.asStateFlow()

    fun dismissPrivateWarning() { _privateWarning.value = false }

    /** Private tabs share cookies/storage with normal tabs (old WebView without MULTI_PROFILE). */
    val privateTabsShareData: Boolean get() = !privateProfilesSupported

    override fun onCleared() {
        cleared = true
        if (com.voluene.monobrowser.BuildConfig.DEBUG) android.util.Log.d("MonoExit", "TabManager.onCleared")
        runCatching { getApplication<Application>().unregisterReceiver(downloadReceiver) }
        if (webMedia.control === this) webMedia.control = null
        if (monoApp.exitCleaner === exitCleaner) monoApp.exitCleaner = null
        flush()
        val privateIds = _tabs.value.filter { it.isPrivate }.map { it.id }.toSet() + listOfNotNull(_glance.value?.takeIf { it.isPrivate }?.id)
        val hadPrivate = privateIds.isNotEmpty()
        // Like closing a tab: detached from its parent first, then destroyed (a still-parented WebView left Chromium's
        // memory callbacks half torn down; the process crashed in WebView's onTrimMemory ~1 s after Exit).
        val live = webViews.toList()
        webViews.clear()
        live.forEach { (id, webView) -> runCatching { destroy(webView, id in privateIds) } }
        pageContexts.clear()
        // Private tabs are never kept: their cookies and storage go with them.
        if (hadPrivate && privateProfilesSupported) runCatching { ProfileStore.getInstance().deleteProfile(PRIVATE_PROFILE) }
        if (hadPrivate && !privateProfilesSupported && settingsFile.value.privateClearShared) clearSharedWebData()
        history.close()
    }

    // --- Full backup (Settings → Sync and backup) ---

    private val _backupBusy = MutableStateFlow(false)
    val backupBusy: StateFlow<Boolean> = _backupBusy.asStateFlow()

    /**
     * Writes a full backup to [uri] (picked with the system "create document" dialog): settings, workspaces and tabs
     * (no WebView state), bookmarks, notes, site exceptions / themes / zoom, userscripts, adblock rules and lists, and
     * the history when [includeHistory]. Private tabs and private-only state are never included. Snapshots are taken
     * on the main thread, the reading and writing happens on IO.
     */
    fun exportBackup(uri: Uri, includeHistory: Boolean) {
        if (_backupBusy.value) return
        _backupBusy.value = true
        val app = getApplication<Application>()
        val version = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull().orEmpty()
        val settings = settingsFile.value
        val session = snapshot()
        val bookmarks = bookmarkFile.value
        val zoom = siteZoomFile.value
        val themes = siteThemes.state.value.mapValues { it.value.key }
        val exceptions = adBlocker.exceptions.list()
        val scripts = userscripts.export().map { (s, source) -> com.voluene.monobrowser.backup.BackupUserscript(source, s.enabled) }
        val notesRepo = notes
        val blocker = adBlocker
        // Process-lived: leaving the screen (or the Activity going away) does not cut the file off half-written.
        monoApp.backupScope.launch {
            var tooLarge = false
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val visits = if (includeHistory) {
                        // Its own connection: the manager's closes with it.
                        com.voluene.monobrowser.data.HistoryDb(app).use { db ->
                            db.search("", com.voluene.monobrowser.backup.BackupCodec.MAX_HISTORY)
                                .map { com.voluene.monobrowser.backup.BackupVisit(it.url, it.title, it.visitedAt) }
                        }
                    } else null
                    val file = com.voluene.monobrowser.backup.BackupFile(
                        createdAt = System.currentTimeMillis(), appVersion = version,
                        settings = com.voluene.monobrowser.backup.BackupCodec.exportSettings(settings),
                        session = com.voluene.monobrowser.backup.BackupCodec.exportSession(session),
                        bookmarks = com.voluene.monobrowser.backup.BackupCodec.exportBookmarks(bookmarks),
                        history = visits,
                        notes = notesRepo.snapshot(), // flushes pending edits first (here, on IO)
                        adblockExceptions = exceptions,
                        siteThemes = themes,
                        siteZoom = com.voluene.monobrowser.backup.BackupCodec.exportSiteZoom(zoom),
                        userscripts = scripts,
                        adblockUserRules = blocker.readUserRules(),
                    )
                    // Never a file the import would refuse: too large = nothing written, the empty document removed.
                    val bytes = com.voluene.monobrowser.backup.BackupCodec.encodeLimited(file)
                    if (bytes == null) {
                        tooLarge = true
                        runCatching { android.provider.DocumentsContract.deleteDocument(app.contentResolver, uri) }
                        error("backup too large")
                    }
                    app.contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) } ?: error("no stream")
                }.onFailure { android.util.Log.e(TAG, "backup export failed", it) }.isSuccess
            }
            _backupBusy.value = false
            when {
                ok -> toast(R.string.backup_exported)
                tooLarge -> toast(R.string.backup_too_large, (com.voluene.monobrowser.backup.BackupCodec.MAX_FILE_BYTES / (1024 * 1024)).toInt())
                else -> toast(R.string.backup_export_failed)
            }
        }
    }

    /**
     * Restores a backup from [uri]. [replace]: each section in the file replaces what is here; otherwise it is merged
     * (see [com.voluene.monobrowser.backup.BackupCodec]). Sections missing from the file are left alone. Nothing goes
     * into private state: private tabs stay as they are, private overlays are untouched. Runs on a process-lived scope;
     * the file is parsed and the stores are written on IO (one write per store).
     */
    fun importBackup(uri: Uri, replace: Boolean) {
        if (_backupBusy.value) return
        _backupBusy.value = true
        val app = getApplication<Application>()
        monoApp.backupScope.launch {
            val read = withContext(Dispatchers.IO) {
                runCatching {
                    app.contentResolver.openInputStream(uri)?.use { com.voluene.monobrowser.backup.BackupCodec.read(it) }
                }.getOrNull()
            }
            val content = (read as? com.voluene.monobrowser.backup.BackupRead.Ok)?.content
            if (content == null) {
                _backupBusy.value = false
                return@launch toast(if (read is com.voluene.monobrowser.backup.BackupRead.TooNew) R.string.backup_too_new else R.string.backup_invalid)
            }
            val ok = runCatching { applyBackup(content, replace) }
                .onFailure { android.util.Log.e(TAG, "backup import failed", it) }.isSuccess
            _backupBusy.value = false
            toast(if (ok) R.string.backup_imported else R.string.backup_import_failed)
        }
    }

    /** onCleared ran: the tabs of this manager are gone (a backup finishing later skips them). */
    @Volatile private var cleared = false

    private suspend fun applyBackup(c: com.voluene.monobrowser.backup.BackupContent, replace: Boolean) {
        val codec = com.voluene.monobrowser.backup.BackupCodec
        val app = getApplication<Application>()
        // Small state files: changed on main, written by their own background lanes.
        c.settings?.let { incoming -> updateSettings { codec.importedSettings(it, incoming) } }
        c.bookmarks?.let { incoming ->
            bookmarkFile.update { ours ->
                if (replace) incoming else com.voluene.monobrowser.data.BookmarkOps.importInto(ours, com.voluene.monobrowser.data.BookmarkOps.toPortable(incoming), System.currentTimeMillis()).data
            }
        }
        if (!cleared) c.session?.let { restoreSessionFromBackup(it, replace) }
        c.siteZoom?.let { incoming ->
            val pageZoomsBefore = pageZoomsOf(false)
            siteZoomFile.update { ours -> if (replace) incoming else ours.copy(sites = incoming.sites + ours.sites) }
            onPageZoomsChanged(false, pageZoomsBefore)
        }
        val notesRepo = notes
        val themesStore = siteThemes
        val blocker = adBlocker
        val scriptStore = userscripts
        withContext(Dispatchers.IO) {
            c.siteThemes?.let { incoming ->
                themesStore.importAll(incoming.mapNotNull { (host, key) -> com.voluene.monobrowser.settings.SiteTheme.fromKey(key)?.let { host to it } }.toMap(), replace)
            }
            c.adblockExceptions?.let { incoming -> blocker.exceptions.importAll(incoming, replace) }
            c.userscripts?.let { incoming -> scriptStore.import(incoming.map { it.enabled to it.source }, replace) }
            c.history?.let { incoming ->
                com.voluene.monobrowser.data.HistoryDb(app).use { db ->
                    if (replace) db.clear()
                    val existing = if (replace) emptySet() else db.search("", codec.MAX_HISTORY).map { it.url to it.visitedAt }.toSet()
                    db.insertVisits(codec.newVisits(existing, incoming).map { Triple(it.url, it.title, it.visitedAt) })
                }
            }
            c.notes?.let { incoming ->
                val ours = notesRepo.snapshot()
                val next = if (replace) incoming else ours + codec.mergeNotes(ours, incoming) { com.voluene.monobrowser.notes.NotesStore(File(app.filesDir, "notes")).newId() }
                notesRepo.applySynced(next.filterValues { it.isNotBlank() })
            }
            c.adblockUserRules?.let { theirs ->
                blocker.writeUserRules(if (replace) theirs else codec.mergeRules(blocker.readUserRules(), theirs))
            }
        }
    }

    /** Workspaces and tabs from a backup: tabs arrive asleep (they load when shown); private tabs here are kept. */
    private fun restoreSessionFromBackup(theirs: SessionData, replace: Boolean) {
        val ours = _tabs.value.filterNot { it.isPrivate }.map { PersistedTab(it.id, it.url, it.title, false, it.neverSleep, it.workspaceId, it.desktopMode, it.pinned) }
        // Replace: a blank tab keeps the screen while the old ones close (closing the active tab would wake its
        // neighbours). Opened before the restored tabs get their ids (from nextId on), so no id is shared.
        val keep: Long? = if (replace) newTab(workspaceId = WorkspaceOps.MAIN_ID, blank = true) else null
        val (merged, added) = com.voluene.monobrowser.backup.BackupCodec.mergeSession(_workspaces.value, ours, theirs, nextId, replace)
        val workspaces = WorkspaceOps.normalize(merged)
        val known = workspaces.map { it.id }.toSet()
        if (replace) {
            _tabs.value.filter { !it.isPrivate && it.id != keep }.map { it.id }.forEach(::closeTab)
            _workspaces.value = workspaces
            // Private tabs of a workspace that is gone move to the main one.
            _tabs.update { list -> list.map { if (it.workspaceId !in known) it.copy(workspaceId = WorkspaceOps.MAIN_ID) else it } }
            activeByWorkspace.keys.retainAll(known)
            splitByWorkspace.keys.filter { it !in known }.forEach { setSplit(it, null) }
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
            _split.value = splitByWorkspace[_currentWorkspaceId.value]
        }
        schedulePersist()
    }

    // --- Sync (a file in the user's cloud: Google Drive, OneDrive ...) ---

    private fun <T> onMain(block: () -> T): T =
        if (Looper.myLooper() == Looper.getMainLooper()) block()
        else java.util.concurrent.FutureTask(block).also { mainHandler.post(it) }.get()

    val sync = com.voluene.monobrowser.sync.SyncManager(
        app, viewModelScope,
        listOf(
            object : com.voluene.monobrowser.sync.SyncSource {
                override val name = "bookmarks"
                override suspend fun read(): Map<String, String> {
                    val (folders, bookmarks) = com.voluene.monobrowser.sync.BookmarkSync.toCollections(bookmarkFile.value)
                    return folders.mapKeys { "f\u001E" + it.key } + bookmarks.mapKeys { "b\u001E" + it.key }
                }
                override suspend fun apply(merged: Map<String, String>) {
                    val folders = merged.filterKeys { it.startsWith("f\u001E") }.mapKeys { it.key.removePrefix("f\u001E") }
                    val bookmarks = merged.filterKeys { it.startsWith("b\u001E") }.mapKeys { it.key.removePrefix("b\u001E") }
                    onMain { bookmarkFile.update { com.voluene.monobrowser.sync.BookmarkSync.fromCollections(it, folders, bookmarks, System.currentTimeMillis()) } }
                }
            },
            object : com.voluene.monobrowser.sync.SyncSource {
                override val name = "pinned"
                override suspend fun read() = settingsFile.value.pinnedSites.associate { it.url to it.title }
                override suspend fun apply(merged: Map<String, String>) = onMain {
                    updateSettings { s ->
                        val kept = s.pinnedSites.filter { it.url in merged }.map { it.copy(title = merged.getValue(it.url)) }
                        val added = merged.filterKeys { url -> kept.none { it.url == url } }.map { (url, title) -> PinnedSite(url, title) }
                        s.copy(pinnedSites = kept + added)
                    }
                }
            },
            object : com.voluene.monobrowser.sync.SyncSource {
                override val name = "reading"
                override suspend fun read() = readingList.snapshot()
                override suspend fun apply(merged: Map<String, String>) = readingList.applySynced(merged)
            },
            object : com.voluene.monobrowser.sync.SyncSource {
                override val name = "notes"
                override suspend fun read() = notes.snapshot()
                override suspend fun apply(merged: Map<String, String>) = notes.applySynced(merged)
            },
        ),
        uri = { settingsFile.value.syncUri },
    )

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

    /**
     * The system is short of memory: drop the tab previews and put every tab that is not on screen to sleep (its
     * state is saved and it wakes when shown). Tabs marked "never sleep", private tabs and tabs playing media stay.
     */
    /** `onTrimMemory`: what to give back depends on how bad it is (see [MemoryBudget.trimAction]). */
    fun onTrimMemory(level: Int) {
        when (MemoryBudget.trimAction(level)) {
            MemoryBudget.Trim.NONE -> Unit
            MemoryBudget.Trim.DROP_PREVIEWS -> {
                _previews.value = emptyMap()
                capturedAt.clear()
            }
            MemoryBudget.Trim.SLEEP_BACKGROUND -> onLowMemory()
        }
    }

    fun onLowMemory() {
        capturedAt.clear()
        _thumbnails.value = emptyMap()
        _previews.value = emptyMap()
        val visible = visibleTabIds
        webViews.keys.toList().forEach { id ->
            val tab = _tabs.value.firstOrNull { it.id == id } ?: return@forEach
            if (id in visible || id == _floating.value || tab.neverSleep || tab.pinned || tab.isPrivate) return@forEach
            val webView = webViews[id] ?: return@forEach
            isPlayingMedia(webView) { playing -> if (!playing && id !in visibleTabIds) sleep(id) }
        }
    }

    // --- Background work: pause what nobody sees, unless it is playing sound or video ---

    // Also media the page never put in the document (new Audio()), tracked by WebMediaHub.SCRIPT.
    private val mediaPlayingScript =
        "(function(){if(window.__monoMediaPlaying)return window.__monoMediaPlaying();var m=document.querySelectorAll('video,audio');for(var i=0;i<m.length;i++){if(!m[i].paused&&!m[i].ended&&!m[i].muted)return true}return false})()"

    /** [onResult] is true when the page plays audible media (a tab playing music must keep playing). */
    private fun isPlayingMedia(webView: WebView, onResult: (Boolean) -> Unit) {
        runCatching { webView.evaluateJavascript(mediaPlayingScript) { onResult(it == "true") } }.onFailure { onResult(false) }
    }

    /** A tab that left the screen stops animations and plugins (WebView.onPause) unless it plays media. */
    private fun pauseIfSilent(webView: WebView) {
        isPlayingMedia(webView) { playing ->
            val stillHidden = visibleTabIds.none { webViews[it] === webView }
            if (!playing && stillHidden && webViews.containsValue(webView)) webView.onPause()
        }
    }

    private var appVisible = true

    /**
     * The app went to the background (or came back). In the background JavaScript timers of all tabs are paused
     * (WebView.pauseTimers is process-wide) unless some tab plays media, and the visible tab is paused too.
     */
    fun onAppVisible(visible: Boolean) {
        // Pick up what other devices changed when coming back (also at launch); send what changed here when leaving.
        sync.sync(force = !visible)
        if (visible == appVisible) return
        appVisible = visible
        if (!visible) {
            if (!authenticating) backgroundSince = PrivateLock.awaySince(SystemClock.elapsedRealtime(), pipSince, pipCarry, pipEndedAt)
        } else {
            lockIfDue(backgroundSince)
            backgroundSince = 0L
        }
        // The tabs on screen: the active one and, in a shown split, the other pane.
        val shownViews = visibleTabIds.mapNotNull { webViews[it] }
        guardPlayback(!visible || _pictureInPicture.value)
        if (visible) {
            webViews.values.firstOrNull()?.resumeTimers()
            shownViews.forEach { it.onResume() }
            return
        }
        val live = webViews.values.toList()
        if (live.isEmpty()) return
        var pending = live.size
        var anyPlaying = false
        live.forEach { webView ->
            isPlayingMedia(webView) { playing ->
                anyPlaying = anyPlaying || playing
                if (--pending == 0 && !appVisible && !anyPlaying) {
                    // The answer is asynchronous: the WebView may have been closed or destroyed (Exit) meanwhile.
                    shownViews.forEach { shown -> if (webViews.values.any { it === shown }) shown.onPause() }
                    webViews.values.firstOrNull()?.pauseTimers()
                }
            }
        }
    }

    // --- Persistence ---

    private fun snapshot(): SessionData {
        val persisted = _tabs.value.filterNot { it.isPrivate }
            .map {
                PersistedTab(
                    it.id, errorUrls[it.id] ?: it.url, it.title, isPrivate = false, neverSleep = it.neverSleep,
                    workspaceId = it.workspaceId, desktopMode = it.desktopMode, pinned = it.pinned,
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
            splitByWorkspace = splitByWorkspace.mapValues { (_, p) -> PersistedSplit(p.leftId, p.rightId, p.ratio) },
        )
    }

    private fun schedulePersist() {
        persistJob?.cancel()
        persistJob = viewModelScope.launch {
            delay(PERSIST_DELAY_MS)
            saveSession(snapshot())
        }
    }

    /** Hands [data] to the session lane (and remembers it for a manager created later in this process). */
    private fun saveSession(data: SessionData) {
        monoApp.latestSession = data
        sessionLane.launch { sessionStore.save(data) }
    }

    /**
     * Saves everything now (Activity stopped / ViewModel cleared): the session and the WebView state of live tabs are
     * captured here (cheap, in memory) and written by the background writer, which outlives this ViewModel. The process
     * is not killed the moment `onStop` returns, so the main thread does not wait for storage (old phones' eMMC took
     * 0.3-1 s here with an fsync per file).
     */
    fun flush() {
        persistJob?.cancel()
        // The session first and on its own lane: it never waits behind the tab state blobs.
        saveSession(snapshot())
        _tabs.value.filter { !it.isPrivate }.forEach { tab -> webViews[tab.id]?.let { saveTabState(tab.id, it) } }
        notes.flush()
        monoApp.blockStats.flush() // queued on the persist lane (the Exit drain waits for it)
    }

    // --- Events from WebViews (main thread, except onBlocked which may come from IO threads) ---

    private fun update(id: Long, transform: (Tab) -> Tab) {
        _tabs.update { list -> list.map { if (it.id == id) transform(it) else it } }
        _glance.update { glance -> if (glance?.id == id) transform(glance) else glance }
    }

    /** A tab of the list or the glance (which has the same event plumbing but is not in the list). */
    private fun tab(id: Long): Tab? = _tabs.value.firstOrNull { it.id == id } ?: _glance.value?.takeIf { it.id == id }

    override fun onNavigationRequest(tabId: Long, url: String) {
        lastMainRequest[tabId] = url
        applyPageTheme(tabId, url)
        applyTextZoom(tabId, url)
    }

    override fun onPageStarted(tabId: Long, url: String) {
        restoring.remove(tabId) // a load that started on its own wins over a saved state still being read
        applyPageTheme(tabId, url)
        if (errorUrls[tabId] != url) errorUrls.remove(tabId)
        pendingBlocked[tabId]?.set(0) // counts of the previous page
        if (_blocked.value.containsKey(tabId)) _blocked.update { it - tabId }
        webMedia.clear(tabId) // a new page: the old one's media is gone
        if (tabId in _audible.value) _audible.update { it - tabId }
        applyTextZoom(tabId, url)
        pageZoom[tabId] = PageZoom(url)
        interstitials[tabId]?.let { if (it.url != url) interstitials.remove(tabId) }
        // Left the upgraded site (or loaded something else): HTTPS-Only no longer watches this load.
        upgradedLoads[tabId]?.let { http -> if (HttpsOnly.exceptionKey(http) != HttpsOnly.exceptionKey(url)) upgradedLoads.remove(tabId) }
        val bypassed = certBypassedFor(tabId, url)
        val keepTitle = errorUrls[tabId] == url
        _loadProgress.update { it + (tabId to 0) }
        update(tabId) {
            it.copy(url = url, title = if (keepTitle) it.title else "", blockedCount = 0, progress = 0, readerAvailable = false, certBypassed = bypassed)
        }
        if (tabId == _activeTabId.value) showBar()
    }

    override fun onPageFinished(tabId: Long, url: String) {
        update(tabId) { it.copy(url = url, progress = 100) }
        if (loadingTransports.remove(tabId)) { enforceSleepPolicy(); rebuildStaleTransport(tabId) }
        // The upgraded page loaded over https: done.
        if (tabId !in errorUrls && url.startsWith("https://", true)) upgradedLoads[tabId]?.let { if (HttpsOnly.exceptionKey(it) == HttpsOnly.exceptionKey(url)) upgradedLoads.remove(tabId) }
        // Without document-start scripts the media script goes in when the page has loaded; the mute after it.
        if (!WebViewSupport.has(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            webViews[tabId]?.let { runCatching { it.evaluateJavascript(com.voluene.monobrowser.media.WebMediaHub.SCRIPT, null) } }
        }
        reapplyFallbackMute(tabId)
        applyPageZoomOnLoad(tabId)
        runFallbackUserscripts(tabId, url)
        injectPageMenuFallback(tabId)
        applyPageScale(tabId, url)
        refreshCertBypassed(tabId, url)
        probeReader(tabId, url)
        val tab = tab(tabId)
        if (tab != null && !tab.isPrivate && tabId != _glance.value?.id && UrlUtils.isHttpUrl(url) && tabId !in errorUrls) {
            val title = tab.title
            viewModelScope.launch(Dispatchers.IO) { runCatching { history.recordVisit(url, title) } }
        }
        schedulePersist()
    }

    /**
     * Back / forward from the back-forward cache reports no page start: a warning or error page that is no longer shown
     * loses its state here (its buttons must not work from another page), and "not secure" follows the page now shown.
     */
    override fun onHistoryUpdated(tabId: Long, url: String) {
        if (url.startsWith("data:", ignoreCase = true)) return
        if (errorUrls[tabId].let { it != null && it != url }) errorUrls.remove(tabId)
        interstitials[tabId]?.let { if (it.url != url) interstitials.remove(tabId) }
        refreshCertBypassed(tabId, url)
    }

    /**
     * Not secure: the page is served with a certificate the user accepted on the warning page (a host that later shows
     * a valid certificate is secure again), or it is the certificate warning page itself.
     */
    private fun certBypassedFor(tabId: Long, url: String): Boolean {
        if (!url.startsWith("https://", ignoreCase = true)) return false
        if ((interstitials[tabId] as? Interstitial.Cert)?.url == url) return true
        val host = HostUtils.hostOfUrl(url)
        val store = certStoreFor(tabId)
        if (!store.hasHost(host)) return false
        return store.isBypassed(host, certificateFingerprint(webViews[tabId]?.certificate))
    }

    private fun refreshCertBypassed(tabId: Long, url: String) {
        val bypassed = certBypassedFor(tabId, url)
        if (tab(tabId)?.let { it.certBypassed != bypassed } == true) update(tabId) { it.copy(certBypassed = bypassed) }
    }

    override fun onNavState(tabId: Long, url: String?, canGoBack: Boolean, canGoForward: Boolean) =
        update(tabId) { it.copy(url = url ?: it.url, canGoBack = canGoBack, canGoForward = canGoForward) }

    override fun onIcon(tabId: Long, url: String?, icon: Bitmap) {
        // Never from private tabs or the Glance preview; the host is the key of the start page tiles.
        val tab = tab(tabId) ?: return
        if (tab.isPrivate || tabId == _glance.value?.id) return
        val host = url?.let(TopSites::hostKey) ?: return
        // Freshness first (a page reports its icon on every load), then copy and scale off the main thread.
        viewModelScope.launch(Dispatchers.IO) {
            if (favicons.isFresh(host)) return@launch
            val copy = runCatching { icon.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull() ?: return@launch
            try {
                runCatching { favicons.save(host, copy) }
            } finally {
                copy.recycle()
            }
        }
    }

    override fun onTitle(tabId: Long, title: String) {
        if (tabId in errorUrls) return // keep the error page title
        update(tabId) { it.copy(title = title) }
        val tab = tab(tabId)
        if (tab != null && !tab.isPrivate && tabId != _glance.value?.id && UrlUtils.isHttpUrl(tab.url)) {
            val url = tab.url
            viewModelScope.launch(Dispatchers.IO) { runCatching { history.updateTitle(url, title) } }
        }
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
        reapplyFallbackMute(tabId)
        applyPageZoomOnLoad(tabId)
    }

    override fun onProgress(tabId: Long, progress: Int) {
        _loadProgress.update { it + (tabId to progress) }
        // The tab itself only changes when it starts or stops loading.
        val loading = progress < 100
        if (tab(tabId)?.isLoading != loading) update(tabId) { it.copy(progress = if (loading) 0 else 100) }
    }

    // Blocked requests are reported from network threads, often hundreds per page: count them atomically and
    // publish the totals at most every BLOCKED_FLUSH_MS, on the main thread (no list copy per request, no races).
    private val pendingBlocked = java.util.concurrent.ConcurrentHashMap<Long, java.util.concurrent.atomic.AtomicInteger>()
    private val blockedFlushQueued = java.util.concurrent.atomic.AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())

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

    override fun onScrolled(tabId: Long, dy: Int, scrollY: Int) {
        if (tabId != _activeTabId.value || settingsFile.value.alwaysShowBar) return // always shown: no scroll work at all
        if (_split.value != null && _splitAllowed.value) return // the panes' bars are always shown
        // The window's density (the page's context is the application's and does not follow the app to another display).
        val density = webViews[tabId]?.let { (it.rootView?.context ?: it.context).resources.displayMetrics.density } ?: 1f
        barScroll.onScroll(dy, scrollY, _barHidden.value, SystemClock.uptimeMillis(), density)?.let { _barHidden.value = it }
    }

    override fun onFindResult(tabId: Long, activeOrdinal: Int, matches: Int) {
        if (tabId != _activeTabId.value) return
        _find.update { it?.copy(active = if (matches > 0) activeOrdinal + 1 else 0, total = matches) }
    }

    // --- Bottom bar visibility ---

    fun showBar() {
        barScroll.reset()
        _barHidden.value = false
    }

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
    fun paletteHistory(query: String): List<HistoryEntry> =
        runCatching { if (query.isBlank()) history.recent(limit = 8) else history.suggest(query, limit = 8) }.getOrDefault(emptyList())

    // --- Page theme (independent of the browser UI theme) ---

    /** System night mode changed (pushed by the UI): restyle pages that follow the system. */
    fun setSystemDark(dark: Boolean) {
        if (systemDark == dark) return
        systemDark = dark
        reapplyPageThemes()
    }

    private fun isPageDark(isPrivate: Boolean, url: String?): Boolean {
        val override = siteThemes.lookup(HostUtils.hostOfUrl(url), forPrivate = isPrivate)
        return PageThemes.isDark(settingsFile.value.pageThemeMode, systemDark, override)
    }

    /** Applies [dark] to one WebView: theme of its context, colour shown before the first paint, algorithmic darkening. */
    private fun applyPageTheme(webView: WebView, context: PageThemeContext, dark: Boolean, force: Boolean = false) {
        val changed = context.dark != dark
        context.dark = dark
        webView.setBackgroundColor(if (dark) PAGE_BACKGROUND_DARK else PAGE_BACKGROUND_LIGHT)
        // The darkening flag can change without [dark] changing (the "darken pages" setting), so keep it in sync always.
        if (WebViewSupport.has(WebViewFeature.ALGORITHMIC_DARKENING)) {
            val darken = dark && settingsFile.value.darkenPages
            // Guarded: some WebView versions report the feature but throw UnsupportedOperationException.
            runCatching {
                if (WebSettingsCompat.isAlgorithmicDarkeningAllowed(webView.settings) != darken) {
                    WebSettingsCompat.setAlgorithmicDarkeningAllowed(webView.settings, darken)
                }
            }
        }
        if (!changed && !force) return
        // Changing a setting makes WebView recompute its preferences, which re-reads the theme of [context]. The
        // darkening flag alone does not always change, so flip a harmless one back and forth as well.
        webView.settings.apply {
            mediaPlaybackRequiresUserGesture = !mediaPlaybackRequiresUserGesture
            mediaPlaybackRequiresUserGesture = !mediaPlaybackRequiresUserGesture
        }
    }

    /** Re-evaluates the page theme of one tab for the page it shows (or is about to show, [url]). */
    private fun applyPageTheme(tabId: Long, url: String? = null) {
        val webView = webViews[tabId] ?: return
        val context = pageContexts[webView] ?: return
        val tab = tab(tabId) ?: return
        applyPageTheme(webView, context, isPageDark(tab.isPrivate, url ?: errorUrls[tabId] ?: tab.url))
    }

    private fun reapplyPageThemes() {
        webViews.keys.toList().forEach { applyPageTheme(it) }
    }

    /** Menu / palette: sets (or with null clears) the page theme of the tab's site; private tabs only change memory. */
    fun setSiteTheme(tabId: Long, theme: SiteTheme?) {
        val tab = tab(tabId) ?: return
        val host = HostUtils.hostOfUrl(errorUrls[tabId] ?: tab.url) ?: return
        siteThemes.set(host, theme, forPrivate = tab.isPrivate)
    }

    // --- Workspaces ---

    private val mainWorkspaceLabel: String get() = getApplication<Application>().getString(R.string.workspace_main)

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
        val context = getApplication<Application>()
        val added = WorkspaceOps.add(
            _workspaces.value, name, icon, context.getString(R.string.workspace_default_name), mainWorkspaceLabel,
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
        setSplit(id, null)
        _workspaces.value = remaining
        schedulePersist()
    }

    fun moveTabToWorkspace(tabId: Long, workspaceId: String) {
        val tab = _tabs.value.firstOrNull { it.id == tabId } ?: return
        val target = _workspaces.value.firstOrNull { it.id == workspaceId } ?: return
        if (tab.workspaceId == workspaceId) return
        val source = tab.workspaceId
        // A tab of a split leaves its workspace: the split ends and the other tab stays (in front when this one was).
        val splitSurvivor = splitByWorkspace[source]?.takeIf { tabId in it }?.let { SplitOps.survivor(it, tabId) }
        if (splitSurvivor != null) setSplit(source, null)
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

    /**
     * Long-press on a link or a picture in a page. A link runs the configured action (Glance or the link menu); a
     * picture (also one inside a link) gets the image menu, which keeps the link's actions first.
     */
    private fun handleLongPress(tabId: Long, webView: WebView): Boolean {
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
            showLinkMenu(LinkMenuState("", tabId, tab(tabId)?.isPrivate == true, imageUrl = src, at = at))
            return true
        }
        val message = Handler(Looper.getMainLooper()) { msg ->
            if (webViews[tabId] === webView) {
                val link = msg.data?.getString("url")?.trim().orEmpty()
                val image = LinkActions.usableImage(msg.data?.getString("src")?.trim()?.takeIf { it.isNotEmpty() } ?: src)
                if (image != null) {
                    showLinkMenu(LinkMenuState(link, tabId, tab(tabId)?.isPrivate == true, imageUrl = image, at = at))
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
    private fun handleMouseLink(tabId: Long, webView: WebView, background: Boolean, at: Pair<Int, Int>? = null) {
        // The tab (or Glance) may have been closed or its WebView replaced since the click.
        if (webViews[tabId] !== webView) return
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
                if (background && UrlUtils.isHttpUrl(url)) openLink(url, tabId, background = true, forcePrivate = false)
                else if (!background) showLinkMenu(LinkMenuState(url, tabId, tab(tabId)?.isPrivate == true, at = at))
            }
            true
        }.obtainMessage()
        webView.requestFocusNodeHref(message)
    }

    fun onLinkLongPress(tabId: Long, url: String?, at: Pair<Int, Int>? = null) {
        val target = url?.trim()
        when (LinkActions.onLongPress(target, settingsFile.value.linkLongPress)) {
            LongPressOutcome.GLANCE -> openGlance(target!!, tabId)
            LongPressOutcome.MENU -> showLinkMenu(LinkMenuState(target!!, tabId, tab(tabId)?.isPrivate == true, at = at))
            LongPressOutcome.NONE -> Unit
        }
    }

    fun dismissLinkMenu() { _linkMenu.value = null }

    fun runLinkAction(state: LinkMenuState, action: LinkMenuAction) {
        _linkMenu.value = null
        when (action) {
            LinkMenuAction.OPEN_TAB -> openLink(state.url, state.sourceTabId, background = false, forcePrivate = false)
            LinkMenuAction.OPEN_BACKGROUND -> openLink(state.url, state.sourceTabId, background = true, forcePrivate = false)
            LinkMenuAction.OPEN_SPLIT -> openLinkInSplit(state.url, state.sourceTabId)
            LinkMenuAction.OPEN_PRIVATE -> openLink(state.url, state.sourceTabId, background = false, forcePrivate = true)
            LinkMenuAction.GLANCE -> openGlance(state.url, state.sourceTabId)
            LinkMenuAction.COPY -> copyToClipboard(state.url)
            LinkMenuAction.SHARE, LinkMenuAction.SHARE_IMAGE -> Unit // needs an Activity context: handled by the UI
            LinkMenuAction.SAVE_IMAGE -> state.imageUrl?.let { saveImage(state.sourceTabId, it) }
            LinkMenuAction.OPEN_IMAGE_TAB -> state.imageUrl?.let { openLink(it, state.sourceTabId, background = false, forcePrivate = false) }
            LinkMenuAction.OPEN_IMAGE_BACKGROUND -> state.imageUrl?.let { openLink(it, state.sourceTabId, background = true, forcePrivate = false) }
            LinkMenuAction.COPY_IMAGE -> state.imageUrl?.let(::copyToClipboard)
        }
    }

    /**
     * "Save image": a web image goes through the download pipeline (DownloadManager with the tab's cookies and referer,
     * like a link download), a `data:` image is written to Downloads directly, a `blob:` one is read from the page.
     */
    private fun saveImage(tabId: Long, src: String) {
        if (!LinkActions.isSavableImage(src)) return toast(R.string.download_failed)
        val webView = webViews[tabId]
        val mime = if (UrlUtils.isHttpUrl(src)) {
            android.webkit.MimeTypeMap.getFileExtensionFromUrl(src)?.lowercase()
                ?.let { android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) }
        } else null
        startDownload(tabId, src, webView?.settings?.userAgentString, null, mime)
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

    /** Opens the preview sheet for [url]; replaces an open one (one glance at a time). */
    fun openGlance(url: String, sourceTabId: Long) {
        if (!UrlUtils.isHttpUrl(url)) return
        val source = tab(sourceTabId) // before closing: the source may be the open glance itself
        closeGlance()
        val glance = Tab(
            id = nextId++, url = url, progress = 0, isPrivate = source?.isPrivate == true,
            workspaceId = source?.workspaceId ?: _currentWorkspaceId.value,
        )
        _glance.value = glance
        markActivation(glance.id)
        // Same profile as the source tab, adblock attached like any tab; nothing to show without a WebView.
        val webView = createWebView(glance) ?: run { _glance.value = null; return }
        webViews[glance.id] = webView
        loadMain(glance.id, webView, url)
    }

    /** The glance's WebView (null when none is open). */
    fun glanceWebView(): WebView? = _glance.value?.let { webViews[it.id] }

    fun closeGlance() {
        val glance = _glance.value ?: return
        _glance.value = null
        cancelDialogsOf(glance.id)
        webViews.remove(glance.id)?.let { destroy(it, glance.isPrivate) }
        pendingBlocked.remove(glance.id)
        _blocked.update { it - glance.id }
        errorUrls.remove(glance.id)
        activations.remove(glance.id)
        activationUrls.remove(glance.id)
        if (glance.isPrivate && _tabs.value.none { it.isPrivate }) {
            clearPrivateData()
            privateSitePermissions.clear()
        }
    }

    /** "Open in tab": the glance's WebView becomes a real tab without reloading. */
    fun expandGlance() {
        val source = _activeTabId.value
        val glance = adoptGlance() ?: return
        markActivation(glance.id) // "Open in tab" is a user action too
        update(glance.id) { it.copy(openerId = source) }
        activate(glance.id)
    }

    /** "Open in background": the same, but the current tab stays in front. */
    fun backgroundGlance() {
        val glance = adoptGlance() ?: return
        enforceSleepPolicy()
        schedulePersist()
        showMessage(str(R.string.link_opened_background), str(R.string.message_switch)) { switchTo(glance.id) }
    }

    /** Moves the glance (and its live WebView) into the tab list. */
    private fun adoptGlance(): Tab? {
        val glance = _glance.value ?: return null
        _glance.value = null
        lastUsed[glance.id] = SystemClock.elapsedRealtime()
        _tabs.update { it + glance }
        // The Glance's WebView had no right-click bridge (the preview keeps the native hit test); as a tab it gets one,
        // which reaches the pages loaded from now on (a document already shown keeps the native fallback until then).
        (webViews[glance.id] as? MonoWebView)?.let { installPageMenuBridge(glance.id, it) }
        if (!glance.isPrivate && UrlUtils.isHttpUrl(glance.url) && glance.id !in errorUrls) {
            val url = glance.url
            val title = glance.title
            viewModelScope.launch(Dispatchers.IO) { runCatching { history.recordVisit(url, title) } }
        }
        return glance
    }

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
            textZoom = siteTextZoom(tab.isPrivate, url),
            defaultTextZoom = settingsFile.value.textZoom,
            pageScale = zoomFor(tab.isPrivate).let { com.voluene.monobrowser.settings.SiteZoom.lookup(it, url)?.pageScale },
            pageZoom = sitePageZoom(tab.isPrivate, url),
            certBypassed = tab.certBypassed,
        )
    }

    fun forgetSitePermission(tabId: Long, origin: String, permission: SitePermission) = storeFor(tabId).forget(origin, permission)

    // --- Start page ---

    /** Most visited sites for the start page (blocking IO: call from a background dispatcher). */
    fun topSites(limit: Int = TopSites.DEFAULT_LIMIT): List<TopSite> {
        val since = System.currentTimeMillis() - TOP_SITES_WINDOW_MS
        val counts = runCatching { history.mostVisited(since) }.getOrDefault(emptyList())
        val pinned = settingsFile.value.pinnedSites.mapNotNull { p -> TopSites.hostKey(p.url)?.let { TopSite(p.url, p.title, it) } }
        return TopSites.merge(pinned, TopSites.pick(counts, settingsFile.value.hiddenTopSites.toSet(), limit))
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

    fun isPinned(url: String): Boolean = settingsFile.value.pinnedSites.any { it.url == url }

    /** Pins a page to the start page, or unpins it. */
    fun togglePin(url: String, title: String) {
        if (!UrlUtils.isHttpUrl(url)) return
        val wasPinned = isPinned(url)
        updateSettings { s ->
            s.copy(pinnedSites = if (wasPinned) s.pinnedSites.filterNot { it.url == url } else s.pinnedSites + PinnedSite(url, title))
        }
        if (!wasPinned) showMessage(getApplication<Application>().getString(R.string.start_pinned))
    }

    // --- Reader view ---

    /** Extracts the active page's text; [onResult] gets null when the page is not an article (main thread). */
    fun extractArticle(tabId: Long, onResult: (ReaderArticle?) -> Unit) {
        val webView = webViews[tabId]
        val tab = tab(tabId)
        if (webView == null || tab == null || !UrlUtils.isHttpUrl(tab.url) || tabId in errorUrls) {
            onResult(null)
            return
        }
        webView.evaluateJavascript(Reader.SCRIPT) { raw -> onResult(Reader.parse(raw)) }
    }

    /**
     * Read aloud for any page (menu): the article reader view would show, else the page's visible text, through the
     * read-aloud player (media notification, lock screen, Now Bar). A private page's title never reaches the notification.
     */
    fun readAloudPage(tabId: Long) {
        val webView = webViews[tabId]
        val tab = tab(tabId)
        if (webView == null || tab == null || !UrlUtils.isHttpUrl(tab.url) || tabId in errorUrls) return toast(R.string.read_aloud_unavailable)
        fun speak(article: ReaderArticle) {
            readAloud(tab, article, 0)
            showMessage(str(R.string.read_aloud_started), str(R.string.read_aloud_stop)) { monoApp.readAloud.stop() }
        }
        runCatching {
            webView.evaluateJavascript(Reader.SCRIPT) { raw ->
                val article = Reader.parse(raw)
                if (article != null) return@evaluateJavascript speak(article)
                if (webViews[tabId] !== webView) return@evaluateJavascript
                webView.evaluateJavascript(Reader.TEXT_SCRIPT) { text ->
                    Reader.parseAny(text)?.let(::speak) ?: toast(R.string.read_aloud_unavailable)
                }
            }
        }.onFailure { toast(R.string.read_aloud_unavailable) }
    }

    /**
     * Every read-aloud start (menu, reader view): an article of a live private tab is marked private (title and site
     * never reach the media notification, lock screen, Now Bar or watch; it does not play while private tabs are
     * locked). [tab] null = a saved (offline) article, which is not private.
     */
    fun readAloud(tab: Tab?, article: ReaderArticle, from: Int) {
        val player = monoApp.readAloud
        player.privateLocked = _privateLocked.value
        player.play(article, from, private = tab?.isPrivate == true)
    }

    /** "Save for offline reading" without opening reader view. */
    fun saveForLater(tabId: Long, onShowList: () -> Unit) {
        // Private tabs never write to disk.
        if (tab(tabId)?.isPrivate != false) return
        extractArticle(tabId) { article ->
            if (article == null) {
                toast(R.string.reader_unavailable)
            } else {
                readingList.save(article)
                showMessage(str(R.string.reading_saved), str(R.string.message_view), onShowList)
            }
        }
    }

    /** Opens the page through Google Translate, into the phone's language. */
    fun translatePage(tabId: Long) {
        val tab = tab(tabId) ?: return
        val url = errorUrls[tabId] ?: tab.url
        if (!UrlUtils.isHttpUrl(url)) return
        navigate(tabId, TranslateUrl.of(url, Locale.getDefault().language))
    }

    /** Asks the page whether it is an article (a few microseconds of JS); the address bar then offers reader view. */
    private fun probeReader(tabId: Long, url: String) {
        if (!UrlUtils.isHttpUrl(url) || tabId in errorUrls) return
        val webView = webViews[tabId] ?: return
        runCatching {
            webView.evaluateJavascript(Reader.PROBE_SCRIPT) { result ->
                val available = result == "true"
                if (tab(tabId)?.let { it.url == url && it.readerAvailable != available } == true) update(tabId) { it.copy(readerAvailable = available) }
            }
        }
    }

    // --- Notes ---

    /** Appends the page (title + URL) to the most recent note; returns false for pages that must not be saved. */
    fun addPageToNote(tabId: Long): Boolean {
        val tab = tab(tabId) ?: return false
        val url = errorUrls[tabId] ?: tab.url
        if (tab.isPrivate || !UrlUtils.isHttpUrl(url)) return false
        val id = notes.appendPage(tab.title, url)
        val title = notes.titleOf(id).ifBlank { getApplication<Application>().getString(R.string.notes_untitled) }
        toast(R.string.notes_page_added, title)
        return true
    }

    // --- Bookmarks ---

    fun toggleBookmark(tabId: Long) {
        val tab = tab(tabId) ?: return
        if (tab.isPrivate || !UrlUtils.isHttpUrl(tab.url)) return
        val url = errorUrls[tabId] ?: tab.url
        bookmarkFile.update {
            if (BookmarkOps.findByUrl(it, url) != null) BookmarkOps.removeByUrl(it, url)
            else BookmarkOps.addBookmark(it, url, tab.title, null, System.currentTimeMillis())
        }
    }

    // --- Start page background ---

    /** Copies the photo [uri] into the app as the start page background; [onDone] runs on the main thread. */
    fun setStartBackgroundFromUri(uri: android.net.Uri, onDone: (com.voluene.monobrowser.browser.BackgroundResult) -> Unit) {
        viewModelScope.launch { finishBackground(startBackground.importFromUri(getApplication(), uri), onDone) }
    }

    /** Downloads [url] (http/https, size and time limited) as the start page background. */
    fun setStartBackgroundFromUrl(url: String, onDone: (com.voluene.monobrowser.browser.BackgroundResult) -> Unit) {
        viewModelScope.launch { finishBackground(startBackground.importFromUrl(url), onDone) }
    }

    private fun finishBackground(result: com.voluene.monobrowser.browser.BackgroundResult, onDone: (com.voluene.monobrowser.browser.BackgroundResult) -> Unit) {
        if (result == com.voluene.monobrowser.browser.BackgroundResult.OK) updateSettings { it.copy(startBackground = System.currentTimeMillis()) }
        onDone(result)
    }

    fun removeStartBackground() {
        updateSettings { it.copy(startBackground = 0) }
        // Removal queues behind a running import (one mutex); the stamp is cleared again once the file is really gone.
        viewModelScope.launch {
            startBackground.remove()
            updateSettings { it.copy(startBackground = 0) }
        }
    }

    fun editBookmarks(transform: (BookmarkData) -> BookmarkData) = bookmarkFile.update(transform)

    fun importBookmarks(text: String): Result<ImportResult> = runCatching {
        val entries = BookmarksIo.parseImport(text)
        val result = BookmarkOps.importInto(bookmarkFile.value, entries, System.currentTimeMillis())
        bookmarkFile.update { result.data }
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
        val result = adBlocker.exceptions.toggleSite(host)
        if (result != null) reload(tabId)
        return result
    }

    // --- Settings: privacy ---

    val sitePermissionList: List<SitePermissionStore.Decision> get() = sitePermissions.decisionsList()

    fun forgetSitePermission(origin: String, permission: SitePermission) = sitePermissions.forget(origin, permission)

    fun resetSitePermissions() {
        sitePermissions.clear()
        privateSitePermissions.clear()
    }

    /** "Clear browsing data": history is wiped on a background thread, WebView data on the main thread. */
    fun clearBrowsingData(history: Boolean, cookies: Boolean, cache: Boolean, siteStorage: Boolean, silent: Boolean = false) {
        if (history) viewModelScope.launch(Dispatchers.IO) {
            runCatching { this@TabManager.history.clear() }
            runCatching { favicons.clear() }
        }
        clearWebData(cookies, cache, siteStorage)
        if (!silent) toast(R.string.settings_clear_done)
    }

    /** Cookies, cache and site storage of normal tabs (main thread; the WebView APIs work asynchronously). */
    private fun clearWebData(cookies: Boolean, cache: Boolean, siteStorage: Boolean) {
        if (cookies) {
            // Flushed once the removal is done (an explicit Exit ends the process only after that, see MonoApp.endAfterExit).
            val done = kotlinx.coroutines.CompletableDeferred<Unit>()
            monoApp.exitWaits.removeAll { it.isCompleted }
            monoApp.exitWaits += done
            runCatching {
                CookieManager.getInstance().removeAllCookies {
                    runCatching { CookieManager.getInstance().flush() }
                    done.complete(Unit)
                }
            }.onFailure { done.complete(Unit) }
        }
        if (cache) {
            val live = webViews.entries.firstOrNull { (id, _) -> tab(id)?.isPrivate == false }?.value
            if (live != null) {
                live.clearCache(true)
            } else {
                // No normal tab has a WebView right now: a throwaway one reaches the shared HTTP cache.
                WebView(getApplication()).apply { clearCache(true); destroy() }
            }
        }
        if (siteStorage) {
            WebStorage.getInstance().deleteAllData()
            WebViewDatabase.getInstance(getApplication()).clearHttpAuthUsernamePassword()
            webViews.values.forEach { it.clearFormData() }
        }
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
        val plan = com.voluene.monobrowser.settings.ClearOnExit.plan(settingsFile.value.clearOnExit)
        if (!plan.any) return false
        closeGlance()
        if (plan.history) {
            val app = getApplication<Application>()
            val icons = favicons
            monoApp.persistScope.launch {
                runCatching { HistoryDb(app).use { it.clear() } }
                runCatching { icons.clear() }
            }
        }
        clearWebData(plan.cookies, plan.cache, plan.siteStorage)
        if (plan.tabs) {
            splitByWorkspace.keys.toList().forEach { setSplit(it, null) }
            val fresh = newTab(workspaceId = WorkspaceOps.MAIN_ID, blank = true)
            _tabs.value.map { it.id }.filter { it != fresh }.forEach(::closeTab)
            lastClosed = null
            _recentlyClosed.value = emptyList()
            activeByWorkspace.clear()
            activeByWorkspace[WorkspaceOps.MAIN_ID] = fresh
            _thumbnails.value = emptyMap()
            _previews.value = emptyMap()
        } else {
            // Private tabs never outlive the app; closing the last one deletes the private profile. A blank tab takes
            // the place of an active private one (closing it would otherwise wake a neighbour or load the homepage).
            val privateIds = _tabs.value.filter { it.isPrivate }.map { it.id }
            if (privateIds.isNotEmpty()) {
                // A split with a private pane ends first, whichever pane has the focus (the normal pane stays, alone).
                val activeNow = _activeTabId.value
                val survivor = tab(activeNow)?.let { splitByWorkspace[it.workspaceId] }?.other(activeNow)?.takeIf { it !in privateIds && tab(it) != null }
                splitByWorkspace.filterValues { p -> p.leftId in privateIds || p.rightId in privateIds }.keys.forEach { setSplit(it, null) }
                if (activeNow in privateIds) {
                    if (survivor != null) activate(survivor) else newTab(workspaceId = _currentWorkspaceId.value, blank = true)
                }
                privateIds.forEach(::closeTab)
                lastClosed = null
            }
        }
        persistJob?.cancel()
        saveSession(snapshot())
        return true
    }

    // --- Page dialogs: permissions and JS alert/confirm/prompt ---

    private fun addDialog(factory: (Long) -> PageDialog) {
        val dialog = factory(nextDialogId++)
        _dialogs.update { it + dialog }
    }

    private fun removeDialog(id: Long) {
        _dialogs.update { list -> list.filterNot { it.id == id } }
        // A queued prompt for something the user has just decided is answered by that decision.
        _dialogs.value.filterIsInstance<PageDialog.Permission>()
            .filter { storeFor(it.tabId).undecided(it.origin, it.wants).isEmpty() }
            .forEach { it.resolve(false) }
    }

    private fun cancelDialogsOf(tabId: Long) {
        _dialogs.value.filter { it.tabId == tabId }.forEach { it.cancel() }
    }

    private fun storeFor(tabId: Long) = if (tab(tabId)?.isPrivate == true) privateSitePermissions else sitePermissions

    override fun showAlert(tabId: Long, origin: String, message: String, onClose: () -> Unit) =
        addDialog { id -> PageDialog.Alert(id, tabId, origin, message) { removeDialog(id); onClose() } }

    override fun showConfirm(tabId: Long, origin: String, message: String, onResult: (Boolean) -> Unit) =
        addDialog { id -> PageDialog.Confirm(id, tabId, origin, message) { removeDialog(id); onResult(it) } }

    override fun showPrompt(tabId: Long, origin: String, message: String, default: String, onResult: (String?) -> Unit) =
        addDialog { id -> PageDialog.Prompt(id, tabId, origin, message, default) { removeDialog(id); onResult(it) } }

    override fun requestSitePermissions(
        tabId: Long,
        origin: String,
        wanted: List<SitePermission>,
        onResult: (Set<SitePermission>) -> Unit,
    ) {
        val store = storeFor(tabId)
        val proceed = {
            val allowed = wanted.filter { store[origin, it] == true }
            if (allowed.isEmpty()) onResult(emptySet()) else requestRuntimePermissions(allowed, onResult)
        }
        val undecided = store.undecided(origin, wanted)
        if (undecided.isEmpty()) {
            proceed()
            return
        }
        addDialog { id ->
            PageDialog.Permission(id, tabId, origin, undecided) { allow ->
                // Only still-undecided permissions are written, so a duplicate prompt cannot overwrite a decision.
                store.set(origin, store.undecided(origin, undecided), allow)
                removeDialog(id)
                proceed()
            }
        }
    }

    private fun androidPermissions(permission: SitePermission): List<String> = when (permission) {
        SitePermission.CAMERA -> listOf(Manifest.permission.CAMERA)
        SitePermission.MICROPHONE -> listOf(Manifest.permission.RECORD_AUDIO)
        SitePermission.LOCATION -> listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    }

    private fun isGranted(permission: String) =
        ContextCompat.checkSelfPermission(getApplication(), permission) == PackageManager.PERMISSION_GRANTED

    /** The user allowed the site; now the app itself needs the Android runtime permission. */
    private fun requestRuntimePermissions(allowed: List<SitePermission>, onResult: (Set<SitePermission>) -> Unit) {
        fun finish() = onResult(allowed.filter { p -> androidPermissions(p).any(::isGranted) }.toSet())
        val missing = allowed.flatMap(::androidPermissions).distinct().filterNot(::isGranted)
        val activityHost = host
        if (missing.isEmpty() || activityHost == null) finish() else activityHost.requestPermissions(missing) { finish() }
    }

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
        val clean = cleanUrl(url)
        if (clean === url) return false
        return loadMain(tabId, clean)
    }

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
    private fun markActivation(tabId: Long, pageUrl: String? = webViews[tabId]?.url) {
        activations.getOrPut(tabId) { UserActivation() }.touch(SystemClock.elapsedRealtime())
        activationUrls[tabId] = pageUrl
    }

    override fun openExternalLink(tabId: Long, action: LinkAction, hasGesture: Boolean): Boolean {
        if (action == LinkAction.Load) return false
        // Only taps/redirects after a tap, or a script within a few seconds of a tap ([UserActivation]), resolve or ask
        // anything; other scripts get nothing (no dialog, no app). Whatever answers consumes that window.
        val activation = activations[tabId]
        val allowed = hasGesture || activation?.isActive(SystemClock.elapsedRealtime()) == true
        val apps = if (allowed) ExternalLauncher.resolveApps(getApplication(), action) else null
        val decision = ExternalLinkPolicy.decide(action, allowed, apps)
        if (decision != ExternalDecision.None) activation?.consume()
        when (decision) {
            ExternalDecision.None -> Unit
            ExternalDecision.ToastUnsupported -> toast(R.string.link_unsupported)
            ExternalDecision.ToastNoApp -> toast(R.string.link_no_app)
            ExternalDecision.OpenNow -> launchExternal(tabId, action)
            is ExternalDecision.LoadFallback -> loadMain(tabId, decision.url)
            is ExternalDecision.Ask -> askOpenInApp(tabId, action, decision)
        }
        return true
    }

    private fun launchExternal(tabId: Long, action: LinkAction): Boolean =
        when (val result = ExternalLauncher.launch(getApplication(), action)) {
            LaunchResult.Opened -> true
            is LaunchResult.LoadFallback -> { loadMain(tabId, result.url); false }
            LaunchResult.Failed -> { toast(R.string.link_no_app); false }
        }

    /**
     * The tap led to a page that only hops to an app (e.g. reddit.onelink.me, blank): once the question is answered it is
     * left behind - back to the page that was tapped, or, for a tab a link opened just for the hop, close it and return
     * to the tab it came from (like system Back).
     */
    private fun leaveHopPage(tabId: Long) {
        // Only a blank page is a hop: a page with its own content (an article that also offers its app) stays.
        val webView = webViews[tabId] ?: return
        webView.evaluateJavascript(BLANK_PAGE_JS) { blank ->
            if (blank != "true" || webViews[tabId] !== webView) return@evaluateJavascript
            val tab = _tabs.value.firstOrNull { it.id == tabId } ?: return@evaluateJavascript
            if (tab.canGoBack) return@evaluateJavascript goBack(tabId)
            val opener = backTarget(tab) ?: return@evaluateJavascript
            closeTab(tabId)
            switchTo(opener)
        }
    }

    /** One "Open in app" question at a time: a new one (e.g. the next redirect) replaces the old, which just disappears. */
    private fun askOpenInApp(tabId: Long, action: LinkAction, ask: ExternalDecision.Ask) {
        _dialogs.update { list -> list.filterNot { it is PageDialog.OpenInApp && it.tabId == tabId } }
        val current = webViews[tabId]?.url
        val origin = current?.let { Uri.parse(it).host }.orEmpty()
        // The page changed since the tap: the app link comes from a page the tap only passed through.
        val hop = current != activationUrls[tabId]
        addDialog { id ->
            PageDialog.OpenInApp(
                id, tabId, origin, ask.appLabel, ask.choices, ExternalLinks.displayTarget(action),
                open = { removeDialog(id); if (launchExternal(tabId, action) && hop) leaveHopPage(tabId) },
                // The tab may be gone by now (closed, asleep): then there is no WebView to load the fallback in.
                stay = {
                    removeDialog(id)
                    val fallback = ask.stayUrl
                    if (fallback != null) loadMain(tabId, fallback) else if (hop) leaveHopPage(tabId)
                },
                dismiss = { removeDialog(id) },
            )
        }
    }

    override fun startDownload(tabId: Long, url: String, userAgent: String?, contentDisposition: String?, mimeType: String?) {
        when {
            url.startsWith("data:", ignoreCase = true) -> withStoragePermission {
                viewModelScope.launch {
                    val name = withContext(Dispatchers.IO) { downloads.saveDataUrl(url) }
                    if (name != null) toast(R.string.download_saved, name) else toast(R.string.download_failed)
                }
            }
            url.startsWith("blob:", ignoreCase = true) -> startBlobDownload(tabId, url, contentDisposition)
            UrlUtils.isHttpUrl(url) -> withStoragePermission { withNotificationPermission {
                val referer = webViews[tabId]?.url
                runCatching {
                    downloads.enqueue(url, userAgent, contentDisposition, mimeType, cookiesFor(tabId, url), referer)
                }.onSuccess { (_, name) ->
                    toast(R.string.download_started, name)
                    com.voluene.monobrowser.download.DownloadProgressService.start(getApplication())
                }
                    .onFailure { toast(R.string.download_failed) }
            } }
            else -> toast(R.string.download_failed)
        }
    }

    /**
     * Android 13+: asks once for notifications, so the download progress (notification, Now Bar) can be shown;
     * [then] runs whatever the answer (without it the system's download notification shows the progress).
     */
    private fun withNotificationPermission(then: () -> Unit) {
        val app = getApplication<Application>()
        if (android.os.Build.VERSION.SDK_INT < 33 ||
            androidx.core.content.ContextCompat.checkSelfPermission(app, android.Manifest.permission.POST_NOTIFICATIONS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return then()
        val host = host ?: return then()
        host.requestPermissions(listOf(android.Manifest.permission.POST_NOTIFICATIONS)) { then() }
    }

    /** One-time tokens of `blob:` downloads in flight (main thread only). */
    private class PendingBlob(val tabId: Long, val name: String?)
    private val pendingBlobs = HashMap<String, PendingBlob>()

    /** Asks the page to read the blob and send it back through [BlobBridge]. */
    private fun startBlobDownload(tabId: Long, url: String, contentDisposition: String?) {
        val webView = webViews[tabId] ?: return toast(R.string.download_failed)
        val token = UUID.randomUUID().toString()
        pendingBlobs[token] = PendingBlob(tabId, BlobDownload.fileNameFromDisposition(contentDisposition))
        webView.evaluateJavascript(BlobDownload.script(url, token), null)
    }

    private fun onBlobData(tabId: Long, token: String, dataUrl: String) {
        val pending = pendingBlobs[token]?.takeIf { it.tabId == tabId } ?: return
        pendingBlobs.remove(token)
        withStoragePermission {
            viewModelScope.launch {
                val name = withContext(Dispatchers.IO) { downloads.saveDataUrl(dataUrl, pending.name) }
                if (name != null) toast(R.string.download_saved, name) else toast(R.string.download_failed)
            }
        }
    }

    private fun onBlobFailed(tabId: Long, token: String, reason: String) {
        if (pendingBlobs[token]?.tabId != tabId) return
        pendingBlobs.remove(token)
        toast(if (reason == "size") R.string.download_too_large else R.string.download_failed)
    }

    // --- Media playing in pages ---

    /** The app is a floating video window: only the video is shown. */
    val pictureInPicture: StateFlow<Boolean> = _pictureInPicture.asStateFlow()

    /** The video that a floating window would show: playing, in the current tab. */
    fun pictureInPictureVideo(requirePlaying: Boolean = true): com.voluene.monobrowser.media.WebMediaState? =
        webMedia.state.value?.takeIf {
            (it.playing || !requirePlaying) && it.isVideo && (it.tabId == _activeTabId.value || it.tabId == _floating.value) &&
                // A locked private tab never goes into the system window (also not by itself on the home gesture).
                PrivateLock.mayFloat(_privateLocked.value, tab(it.tabId)?.isPrivate == true)
        }

    /** What plays in the pages (for the floating window's play button and shape). */
    val mediaState: StateFlow<com.voluene.monobrowser.media.WebMediaState?> get() = webMedia.state

    fun togglePlayback(tabId: Long) {
        if (webMedia.state.value?.let { it.tabId == tabId && it.playing } == true) pause(tabId) else play(tabId)
    }

    /**
     * The tab shown in the floating video window over the browser (its video fills it); the browser below goes on
     * with a copy of that page that does not play by itself, so its comments and links can be read meanwhile.
     */
    val floating: StateFlow<Long?> = _floating.asStateFlow()

    /** Moves the playing video of the current tab into the floating window. False when nothing plays here. */
    fun canFloatVideo(): Boolean =
        webMedia.state.value?.let {
            it.playing && it.isVideo && it.tabId == _activeTabId.value && it.tabId != _floating.value &&
                PrivateLock.mayFloat(_privateLocked.value, tab(it.tabId)?.isPrivate == true)
        } == true

    fun floatVideo(): Boolean {
        if (!canFloatVideo()) return false
        val video = webMedia.state.value ?: return false
        val tab = tab(video.tabId) ?: return false
        if (_floating.value != null) closeFloating()
        exitFullScreen()
        // The floating window owns this tab's WebView: it cannot also fill a pane.
        splitByWorkspace[tab.workspaceId]?.takeIf { tab.id in it }?.let { setSplit(tab.workspaceId, null) }
        _floating.value = tab.id
        webViews[tab.id]?.let { web ->
            runCatching { web.evaluateJavascript("window.__monoPip && window.__monoPip(true); window.__monoGuard && window.__monoGuard(true)", null) }
        }
        val copy = newTab(isPrivate = tab.isPrivate, url = tab.url, workspaceId = tab.workspaceId, openerId = tab.id)
        // The copy shows the page; only the user starts playback there.
        webViews[copy]?.settings?.mediaPlaybackRequiresUserGesture = true
        floatingCopy = copy
        return true
    }

    /** Back to the floating tab, full size. The copy goes away when it still shows the same page. */
    fun expandFloating() {
        val id = _floating.value ?: return
        unfloat(id)
        val copy = floatingCopy
        floatingCopy = null
        val source = tab(id)
        activate(id)
        tab(copy ?: return)?.let { c -> if (source != null && c.url == source.url) closeTab(c.id) }
    }

    /** The window's close button: playback stops, the tab stays where it was. */
    fun closeFloating() {
        val id = _floating.value ?: return
        pause(id)
        unfloat(id)
        floatingCopy = null
    }

    private fun unfloat(id: Long) {
        _floating.value = null
        if (_pictureInPicture.value) return
        webViews[id]?.let { web ->
            runCatching { web.evaluateJavascript("window.__monoPip && window.__monoPip(false); window.__monoGuard && window.__monoGuard(${!appVisible})", null) }
        }
    }

    /** A tab's WebView if it is live (never wakes a sleeping tab). */
    fun liveWebView(id: Long): WebView? = webViews[id]

    /** The floating tab's WebView (for the window); null when there is none. */
    fun floatingWebView(): WebView? = _floating.value?.let { webViews[it] }

    fun enterPictureInPicture(): Boolean = host?.enterPictureInPicture() == true

    /** The window became (or stopped being) a floating video window: the video fills the page meanwhile. */
    fun onPictureInPicture(active: Boolean) {
        if (_pictureInPicture.value == active) return
        _pictureInPicture.value = active
        pipLockClock(active)
        guardPlayback(active || !appVisible)
        val tabId = webMedia.state.value?.tabId ?: _activeTabId.value
        // A page element already in full screen is shown as it is.
        if (active && _fullScreen.value != null) return
        val wholePage = settingsFile.value.pipWholePage
        if (tabId == _floating.value) {
            // The floating window shows only the video; the system window shows the whole page when so set.
            if (wholePage) webViews[tabId]?.let { runCatching { it.evaluateJavascript("window.__monoPip && window.__monoPip(${!active})", null) } }
            return
        }
        if (wholePage) return
        webViews[tabId]?.let { runCatching { it.evaluateJavascript("window.__monoPip && window.__monoPip($active)", null) } }
    }

    /** Pages may not pause their own playback while nobody can see them (background, floating window). */
    private fun guardPlayback(on: Boolean) {
        webViews.forEach { (id, web) ->
            val guard = on || id == _floating.value
            runCatching { web.evaluateJavascript("window.__monoGuard && window.__monoGuard($guard)", null) }
        }
    }

    /** The floating window was closed (swiped away): like closing a video player, playback stops. */
    fun onPictureInPictureDismissed() {
        if (_floating.value != null) { closeFloating(); return }
        webMedia.state.value?.let { pause(it.tabId) }
    }

    /** The page reports play / pause (WebMediaHub.SCRIPT); called on a WebView thread. */
    private inner class MediaBridge(private val tabId: Long) {
        @JavascriptInterface
        fun state(
            playing: Boolean, title: String, artist: String, canNext: Boolean, canPrevious: Boolean,
            artwork: String, positionMs: Double, durationMs: Double, rate: Double, videoWidth: Double, videoHeight: Double,
        ) {
            val at = SystemClock.elapsedRealtime()
            mainHandler.post {
                onWebMedia(
                    tabId, playing, title, artist, canNext, canPrevious, artwork, positionMs.toLong(), durationMs.toLong(), at, rate.toFloat(),
                    videoWidth.toInt().coerceIn(0, 16384), videoHeight.toInt().coerceIn(0, 16384),
                )
            }
        }
    }

    private fun onWebMedia(
        tabId: Long, playing: Boolean, title: String, artist: String, canNext: Boolean, canPrevious: Boolean,
        artwork: String, positionMs: Long, durationMs: Long, at: Long, rate: Float, videoWidth: Int = 0, videoHeight: Int = 0,
    ) {
        val tab = tab(tabId) ?: return
        // Speaker icon of the tab switcher: any tab that plays sound (not only the one the notification controls).
        if (playing != (tabId in _audible.value)) _audible.update { if (playing) it + tabId else it - tabId }
        val current = webMedia.state.value
        // A page that pauses does not take over the controls from another one that plays.
        if (!playing && current?.tabId != tabId) return
        webMedia.update(
            com.voluene.monobrowser.media.WebMediaState(
                tabId, playing, title.take(200).ifBlank { tab.title }, artist.take(100), canNext, canPrevious, tab.isPrivate,
                artworkUrl = artwork.take(2048).takeIf { UrlUtils.isHttpUrl(it) }.orEmpty(),
                positionMs = positionMs.coerceAtLeast(0), durationMs = durationMs.coerceAtLeast(0), updatedAt = at,
                rate = rate.takeIf { it in 0.1f..16f } ?: 1f,
                videoWidth = videoWidth, videoHeight = videoHeight,
            ),
        )
        // Stopped while the app is in the background: the page may be hidden from Chromium now (saves battery).
        if (!playing && !appVisible) (webViews[tabId] as? MonoWebView)?.applyRealVisibility()
        if (playing) {
            val app = getApplication<Application>()
            // Allowed while the app is in front (the usual case: the user pressed play); otherwise already running.
            runCatching { ContextCompat.startForegroundService(app, android.content.Intent(app, com.voluene.monobrowser.WebMediaService::class.java)) }
        }
    }

    override fun play(tabId: Long) {
        // Locked private tabs stay paused (notification / floating window buttons included).
        if (_privateLocked.value && tab(tabId)?.isPrivate == true) return
        mainHandler.post { (webViews[tabId] as? MonoWebView)?.onPlayRequested() }
        mediaCommand(tabId, "window.__monoMediaPlay && window.__monoMediaPlay()")
    }
    override fun pause(tabId: Long) = mediaCommand(tabId, "window.__monoMediaPause && window.__monoMediaPause()")
    override fun skip(tabId: Long, forward: Boolean) = mediaCommand(tabId, "window.__monoMediaSkip && window.__monoMediaSkip($forward)")
    override fun seekTo(tabId: Long, positionMs: Long) =
        mediaCommand(tabId, "window.__monoMediaSeek && window.__monoMediaSeek(${positionMs.coerceAtLeast(0)})")

    private fun mediaCommand(tabId: Long, script: String) {
        mainHandler.post {
            val webView = webViews[tabId] ?: return@post
            // Commands from the lock screen / Now Bar arrive while the app is in the background: wake the page first.
            webView.resumeTimers()
            webView.onResume()
            runCatching { webView.evaluateJavascript(script, null) }
        }
    }

    /** JavaScript side of `blob:` downloads; calls arrive on a WebView thread and are handed to the main thread. */
    private inner class BlobBridge(private val tabId: Long) {
        private val main = Handler(Looper.getMainLooper())

        @JavascriptInterface
        fun deliver(token: String, dataUrl: String, @Suppress("UNUSED_PARAMETER") mimeType: String) {
            main.post { onBlobData(tabId, token, dataUrl) }
        }

        @JavascriptInterface
        fun fail(token: String, reason: String) {
            main.post { onBlobFailed(tabId, token, reason) }
        }
    }

    /** Public Downloads needs a storage permission only before Android 10. */
    private fun withStoragePermission(action: () -> Unit) {
        val permission = Manifest.permission.WRITE_EXTERNAL_STORAGE
        val activityHost = host
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q || isGranted(permission) || activityHost == null) {
            action()
        } else {
            activityHost.requestPermissions(listOf(permission)) { if (it[permission] == true) action() else toast(R.string.download_failed) }
        }
    }

    private fun cookiesFor(tabId: Long, url: String): String? {
        val webView = webViews[tabId]
        return if (webView != null && WebViewSupport.has(WebViewFeature.MULTI_PROFILE)) {
            WebViewCompat.getProfile(webView).cookieManager.getCookie(url)
        } else {
            CookieManager.getInstance().getCookie(url)
        }
    }

    override fun onLoadError(tabId: Long, failedUrl: String, kind: ErrorKind) {
        if (loadingTransports.remove(tabId)) { enforceSleepPolicy(); rebuildStaleTransport(tabId) }
        val webView = webViews[tabId] ?: return
        // An upgraded load that failed (no TLS on the site, refused, timed out): HTTPS-Only asks instead. A name that
        // does not resolve fails on http as well: that is the normal error page.
        val http = upgradedLoads[tabId]
        if (http != null && kind != ErrorKind.DNS && kind != ErrorKind.OFFLINE && HttpsOnly.exceptionKey(http) == HttpsOnly.exceptionKey(failedUrl)) {
            upgradedLoads.remove(tabId)
            // Posted: replacing the page from inside the error callback is not reliable.
            webView.post { if (webViews[tabId] === webView) showHttpsOnlyWarning(tabId, failedUrl, http) }
            return
        }
        val context = getApplication<Application>()
        val host = UrlUtils.shortUrlLabel(failedUrl).substringBefore('/')
        val title = context.getString(kind.title)
        val html = ErrorPageHtml.render(
            title = title,
            hint = context.getString(kind.hint, host),
            retryLabel = context.getString(R.string.error_retry),
            failedUrl = failedUrl,
            language = Locale.getDefault().language,
        )
        errorUrls[tabId] = failedUrl
        update(tabId) { it.copy(url = failedUrl, title = title, progress = 100) }
        // Posted: replacing the page from inside the error callback is not reliable.
        webView.post { webViews[tabId]?.loadDataWithBaseURL(failedUrl, html, "text/html", "utf-8", failedUrl) }
    }

    // --- HTTPS-Only, certificate warnings ---

    private fun httpsExceptionsFor(tabId: Long) = if (tab(tabId)?.isPrivate == true) privateHttpsExceptions else httpsExceptions

    private fun certStoreFor(tabId: Long) = if (tab(tabId)?.isPrivate == true) privateCertExceptions else certExceptions

    /** The https address to load instead of [url] for [tabId] (HTTPS-Only on, an http page, no session exception). */
    private fun httpsUpgrade(tabId: Long, url: String): String? =
        if (settingsFile.value.httpsOnly) HttpsOnly.upgrade(url, httpsExceptionsFor(tabId)) else null

    override fun upgradeNavigation(tabId: Long, url: String, isRedirect: Boolean): Boolean {
        if (!settingsFile.value.httpsOnly || !url.startsWith("http://", ignoreCase = true)) return false
        val webView = webViews[tabId] ?: return false
        val pending = upgradedLoads[tabId]
        // The https version sent us back to http (a site without https that redirects): no loop, ask the user.
        if (isRedirect && pending != null && HttpsOnly.isDowngradeOf(url, "https://" + pending.substringAfter("://"))) {
            upgradedLoads.remove(tabId)
            webView.post { if (webViews[tabId] === webView) showHttpsOnlyWarning(tabId, url, url) }
            return true
        }
        val upgraded = httpsUpgrade(tabId, url) ?: return false
        upgradedLoads[tabId] = url
        lastMainRequest[tabId] = upgraded
        applyPageTheme(tabId, upgraded)
        webView.loadUrl(upgraded)
        return true
    }

    private fun showHttpsOnlyWarning(tabId: Long, shownUrl: String, httpUrl: String) {
        val context = getApplication<Application>()
        val host = HostUtils.hostOfUrl(httpUrl).orEmpty()
        upgradedLoads.remove(tabId)
        val html = ErrorPageHtml.interstitial(
            title = context.getString(R.string.https_only_title),
            paragraphs = listOf(context.getString(R.string.https_only_text, host), context.getString(R.string.https_only_risk)),
            failedUrl = httpUrl,
            primaryLabel = context.getString(R.string.interstitial_back),
            primaryUrl = ErrorPageHtml.BACK_URL,
            advancedLabel = null, advancedText = emptyList(),
            secondaryLabel = context.getString(R.string.https_only_continue),
            secondaryUrl = ErrorPageHtml.HTTP_CONTINUE_URL,
            language = Locale.getDefault().language,
        )
        showWarningPage(tabId, httpUrl, context.getString(R.string.https_only_title), html, Interstitial.HttpsOnly(httpUrl, httpUrl))
    }

    override fun onCertificateError(tabId: Long, url: String, problem: CertProblem, fingerprint: String?, mainFrame: Boolean, decide: (Boolean) -> Unit) {
        val host = HostUtils.hostOfUrl(url)
        val webView = webViews[tabId]
        val isMain = mainFrame || url == lastMainRequest[tabId] || (webView != null && url == webView.url)
        if (certStoreFor(tabId).isAllowed(host, fingerprint)) {
            decide(true)
            if (isMain && tab(tabId)?.certBypassed == false) update(tabId) { it.copy(certBypassed = true) }
            return
        }
        decide(false)
        if (!isMain || webView == null || host == null) return
        // Also for a page HTTPS-Only upgraded: the site does speak TLS, its certificate is what failed. Offering http
        // here would be the downgrade an attacker wants; the certificate warning is the only door (host + certificate).
        upgradedLoads.remove(tabId)
        val context = getApplication<Application>()
        val shownHost = host.removePrefix("www.")
        val html = ErrorPageHtml.interstitial(
            title = context.getString(R.string.cert_title),
            paragraphs = listOf(context.getString(R.string.cert_text, shownHost), context.getString(problem.hint, shownHost)),
            failedUrl = url,
            primaryLabel = context.getString(R.string.interstitial_back),
            primaryUrl = ErrorPageHtml.BACK_URL,
            advancedLabel = context.getString(R.string.cert_advanced),
            advancedText = listOf(context.getString(R.string.cert_advanced_text)),
            secondaryLabel = if (fingerprint != null) context.getString(R.string.cert_proceed, shownHost) else null,
            secondaryUrl = ErrorPageHtml.CERT_PROCEED_URL.takeIf { fingerprint != null },
            language = Locale.getDefault().language,
        )
        // Posted: replacing the page from inside the error callback is not reliable.
        webView.post {
            if (webViews[tabId] === webView) showWarningPage(tabId, url, context.getString(R.string.cert_title), html, Interstitial.Cert(url, host, fingerprint))
        }
    }

    private fun showWarningPage(tabId: Long, url: String, title: String, html: String, interstitial: Interstitial) {
        val webView = webViews[tabId] ?: return
        errorUrls[tabId] = url
        interstitials[tabId] = interstitial
        update(tabId) { it.copy(url = url, title = title, progress = 100, certBypassed = interstitial is Interstitial.Cert) }
        webView.loadDataWithBaseURL(url, html, "text/html", "utf-8", url)
    }

    override fun onAppLink(tabId: Long, url: String, hasGesture: Boolean) {
        if (url == ErrorPageHtml.RETRY_URL) return reload(tabId)
        // Only a tap on the warning page the tab shows right now (a page cannot press these buttons for the user).
        val shown = interstitials[tabId] ?: return
        if (!hasGesture || errorUrls[tabId] != shown.url) return
        // And the WebView really shows that page (not one reached by back / forward since).
        val current = webViews[tabId]?.url
        if (current != null && current != shown.url && !current.startsWith("data:", ignoreCase = true)) return
        when (url) {
            ErrorPageHtml.BACK_URL -> leaveWarningPage(tabId)
            ErrorPageHtml.CERT_PROCEED_URL -> if (shown is Interstitial.Cert && shown.fingerprint != null) {
                certStoreFor(tabId).allow(shown.host, shown.fingerprint)
                interstitials.remove(tabId)
                errorUrls.remove(tabId)
                loadMain(tabId, shown.url)
            }
            ErrorPageHtml.HTTP_CONTINUE_URL -> if (shown is Interstitial.HttpsOnly) {
                HttpsOnly.exceptionKey(shown.httpUrl)?.let { httpsExceptionsFor(tabId).add(it) }
                interstitials.remove(tabId)
                errorUrls.remove(tabId)
                upgradedLoads.remove(tabId)
                loadMain(tabId, shown.httpUrl)
            }
        }
    }

    /**
     * "Go back" on a warning page: the previous page; for a tab a link opened, back to the tab it came from; otherwise the
     * tab starts over empty (the start page) with a fresh WebView, so the warning does not stay in its history.
     */
    private fun leaveWarningPage(tabId: Long) {
        interstitials.remove(tabId)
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
        webViews.remove(tabId)?.let { destroy(it, tab.isPrivate) }
        forgetPageState(tabId)
        update(tabId) { it.copy(url = "", title = "", canGoBack = false, canGoForward = false, progress = 100, certBypassed = false) }
        ensureLive(tabId)?.onResume()
    }

    // --- Per-site zoom ---

    private fun zoomFor(isPrivate: Boolean): com.voluene.monobrowser.settings.SiteZoomData =
        if (isPrivate) privateSiteZoom ?: siteZoomFile.value else siteZoomFile.value

    private fun editZoom(isPrivate: Boolean, change: (com.voluene.monobrowser.settings.SiteZoomData) -> com.voluene.monobrowser.settings.SiteZoomData) {
        if (isPrivate) privateSiteZoom = change(zoomFor(true)) else siteZoomFile.update(change)
    }

    /** Text size of [url]'s site for a normal or private tab (the site's own, else the default from the settings). */
    private fun siteTextZoom(isPrivate: Boolean, url: String?): Int =
        com.voluene.monobrowser.settings.SiteZoom.textZoom(zoomFor(isPrivate), url, settingsFile.value.textZoom)

    /** Text size of the page a tab shows (menu, keyboard, the text size dialog). */
    fun siteTextZoom(tabId: Long): Int {
        val tab = tab(tabId) ?: return settingsFile.value.textZoom
        return siteTextZoom(tab.isPrivate, errorUrls[tabId] ?: tab.url)
    }

    /** True when the tab shows a web page whose site can have its own zoom (otherwise zoom changes the default). */
    fun hasSiteZoom(tabId: Long): Boolean = tab(tabId)?.let { com.voluene.monobrowser.settings.SiteZoom.key(errorUrls[tabId] ?: it.url) != null && UrlUtils.isHttpUrl(it.url) } == true

    /** Sets the text size of the tab's site (remembered for the site; private tabs: until the private session ends). */
    fun setSiteTextZoom(tabId: Long, zoom: Int) {
        val tab = tab(tabId) ?: return
        val url = errorUrls[tabId] ?: tab.url
        if (!hasSiteZoom(tabId)) return updateSettings { it.copy(textZoom = zoom) }
        editZoom(tab.isPrivate) { com.voluene.monobrowser.settings.SiteZoom.withText(it, url, zoom, settingsFile.value.textZoom) }
        reapplyTextZoom(tab.isPrivate)
    }

    /** "Reset zoom" of the site information: text size and pinch zoom of the site go back to the defaults. */
    fun resetSiteZoom(tabId: Long) {
        val tab = tab(tabId) ?: return
        val url = errorUrls[tabId] ?: tab.url
        val pageZoomsBefore = pageZoomsOf(tab.isPrivate)
        editZoom(tab.isPrivate) { com.voluene.monobrowser.settings.SiteZoom.reset(it, url) }
        reapplyTextZoom(tab.isPrivate)
        onPageZoomsChanged(tab.isPrivate, pageZoomsBefore)
        webViews[tabId]?.let { webView ->
            val z = pageZoom[tabId]
            if (z != null && z.base > 0f && z.current > 0f) runCatching { webView.zoomBy((z.base / z.current).coerceIn(0.02f, 50f)) }
        }
    }

    /** Settings: forgets the zoom of every site. */
    fun resetAllSiteZoom() {
        val normalBefore = pageZoomsOf(false)
        val privateBefore = pageZoomsOf(true)
        siteZoomFile.update { com.voluene.monobrowser.settings.SiteZoomData() }
        privateSiteZoom = null
        webViews.keys.toList().forEach(::applyTextZoom)
        onPageZoomsChanged(false, normalBefore)
        onPageZoomsChanged(true, privateBefore)
    }

    // --- Per-site page zoom (the whole layout, like desktop Chrome; the text size above only scales text) ---

    private fun pageZoomsOf(isPrivate: Boolean): Map<String, Int> = com.voluene.monobrowser.settings.SiteZoom.pageZooms(zoomFor(isPrivate))

    private fun sitePageZoom(isPrivate: Boolean, url: String?): Int =
        com.voluene.monobrowser.settings.SiteZoom.pageZoom(zoomFor(isPrivate), url)

    /** Page zoom of the page a tab shows, in percent (menu, keyboard, wheel). */
    fun sitePageZoom(tabId: Long): Int {
        val tab = tab(tabId) ?: return com.voluene.monobrowser.settings.SiteZoom.PAGE_ZOOM_DEFAULT
        return sitePageZoom(tab.isPrivate, errorUrls[tabId] ?: tab.url)
    }

    /** Sets the page zoom of the tab's site (remembered for the site; private tabs: until the private session ends). 100 % = untouched pages. */
    fun setSitePageZoom(tabId: Long, percent: Int) {
        val tab = tab(tabId) ?: return
        if (!hasSiteZoom(tabId)) return // no site (start page, about:blank): nothing to zoom
        val url = errorUrls[tabId] ?: tab.url
        val before = pageZoomsOf(tab.isPrivate)
        editZoom(tab.isPrivate) { com.voluene.monobrowser.settings.SiteZoom.withPageZoom(it, url, percent) }
        onPageZoomsChanged(tab.isPrivate, before)
    }

    /** One script per WebView, for the sites that have a page zoom: it zooms their pages before the first paint. */
    private val pageZoomScripts = HashMap<WebView, Pair<String, androidx.webkit.ScriptHandler>>()

    private val documentStartScripts: Boolean get() = WebViewSupport.has(WebViewFeature.DOCUMENT_START_SCRIPT)

    /** Brings [webView]'s document-start zoom script in line with the sites' page zooms (nothing is added when there are none). */
    private fun syncPageZoomScript(webView: WebView, isPrivate: Boolean) {
        if (!documentStartScripts) return
        val script = PageZoomScript.documentStart(pageZoomsOf(isPrivate))
        if (pageZoomScripts[webView]?.first == script) return
        pageZoomScripts.remove(webView)?.let { runCatching { it.second.remove() } }
        if (script == null) return
        runCatching { WebViewCompat.addDocumentStartJavaScript(webView, script, setOf("*")) }.getOrNull()?.let { pageZoomScripts[webView] = script to it }
    }

    /** After the page zooms of a store changed ([before] = how they were): scripts follow, pages on a changed site are re-zoomed live. */
    private fun onPageZoomsChanged(isPrivate: Boolean, before: Map<String, Int>) {
        val default = com.voluene.monobrowser.settings.SiteZoom.PAGE_ZOOM_DEFAULT
        for ((id, webView) in webViews.entries.toList()) {
            val tab = tab(id)?.takeIf { it.isPrivate == isPrivate } ?: continue
            syncPageZoomScript(webView, isPrivate)
            val url = errorUrls[id] ?: tab.url
            val key = com.voluene.monobrowser.settings.SiteZoom.key(url) ?: continue
            // Only the document that really shows the site (not a redirect hop page or a navigation in flight).
            if (com.voluene.monobrowser.settings.SiteZoom.key(webView.url) != key) continue
            val was = before[key] ?: default
            val now = sitePageZoom(isPrivate, url)
            if (was != now) runCatching { webView.evaluateJavascript(PageZoomScript.apply(now), null) }
        }
    }

    /** WebViews without document-start scripts: the zoom goes in once the page is on screen (a page at 100 % is never touched). */
    private fun applyPageZoomOnLoad(tabId: Long) {
        if (documentStartScripts) return
        val webView = webViews[tabId] ?: return
        val tab = tab(tabId) ?: return
        val percent = sitePageZoom(tab.isPrivate, errorUrls[tabId] ?: tab.url)
        if (percent != com.voluene.monobrowser.settings.SiteZoom.PAGE_ZOOM_DEFAULT) runCatching { webView.evaluateJavascript(PageZoomScript.apply(percent), null) }
    }

    private fun reapplyTextZoom(isPrivate: Boolean) {
        webViews.keys.toList().filter { tab(it)?.isPrivate == isPrivate }.forEach(::applyTextZoom)
    }

    /** Sets the WebView's text size for the page it shows (or is about to show, [url]). */
    private fun applyTextZoom(tabId: Long, url: String? = null) {
        val webView = webViews[tabId] ?: return
        val tab = tab(tabId) ?: return
        val zoom = siteTextZoom(tab.isPrivate, url ?: errorUrls[tabId] ?: tab.url)
        if (webView.settings.textZoom != zoom) webView.settings.textZoom = zoom
    }

    /**
     * Pinch zoom of the page a tab shows: [base] is the page's own scale (followed until the user zooms or a remembered
     * zoom is applied), [current] the latest one. The remembered factor is applied once per page when it has loaded.
     */
    private val pageZoom = HashMap<Long, PageZoom>()
    private val zoomSaves = HashMap<Long, Runnable>()

    override fun onScaleChanged(tabId: Long, oldScale: Float, scale: Float, userZoom: Boolean) {
        val z = pageZoom[tabId] ?: return
        if (!z.onScaleChanged(oldScale, scale, userZoom) || tabId in errorUrls) return
        // Saved once the pinch has settled (a pinch reports many steps).
        zoomSaves.remove(tabId)?.let(mainHandler::removeCallbacks)
        val save = Runnable {
            zoomSaves.remove(tabId)
            val tab = tab(tabId) ?: return@Runnable
            val now = pageZoom[tabId]?.takeIf { it === z } ?: return@Runnable
            val factor = now.factor() ?: return@Runnable
            editZoom(tab.isPrivate) { com.voluene.monobrowser.settings.SiteZoom.withScale(it, now.url, factor) }
        }
        zoomSaves[tabId] = save
        mainHandler.postDelayed(save, ZOOM_SAVE_DELAY_MS)
    }

    @Suppress("DEPRECATION") // WebView.getScale: the only way to read the page's scale before any change is reported
    private fun applyPageScale(tabId: Long, url: String) {
        val z = pageZoom[tabId]?.takeIf { it.url == url || !it.applied } ?: return
        if (z.applied || tabId in errorUrls) return
        z.applied = true
        val tab = tab(tabId) ?: return
        val webView = webViews[tabId] ?: return
        // The page's own scale, also when nothing is remembered yet: the first pinch on the site is saved against it.
        z.initBase(runCatching { webView.scale }.getOrDefault(0f))
        val factor = com.voluene.monobrowser.settings.SiteZoom.lookup(zoomFor(tab.isPrivate), url)?.pageScale ?: return
        if (z.base <= 0f) return
        z.freeze()
        runCatching { webView.zoomBy(factor.coerceIn(0.02f, 50f)) }
    }

    /** Reads at most [limit] bytes (InputStream.readNBytes needs API 33). */
    private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (out.size() < limit) {
            val n = read(buffer, 0, minOf(buffer.size, limit - out.size()))
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    private fun toast(@StringRes res: Int, vararg args: Any) =
        Toast.makeText(getApplication(), getApplication<Application>().getString(res, *args), Toast.LENGTH_SHORT).show()

    private companion object {
        const val TAG = "MonoBrowser"
        /** A page preview younger than this is reused instead of copied again. */
        const val CAPTURE_FRESH_MS = 500L
        const val PRIVATE_PROFILE = PRIVATE_PROFILE_NAME
        const val PERSIST_DELAY_MS = 1_000L
        const val TOP_SITES_WINDOW_MS = 90L * 24 * 60 * 60 * 1000
        const val THUMBNAIL_WIDTH = 300
        const val BLOCKED_FLUSH_MS = 250L
        /** A pinch is remembered for the site this long after its last step. */
        const val ZOOM_SAVE_DELAY_MS = 800L
        const val MAX_THUMBNAILS = 30
        /** Hard limit of the sharper page-swipe previews (memory only). */
        const val MAX_PAGE_PREVIEWS = 3
        const val PAGE_BACKGROUND_LIGHT = 0xFFFFFFFF.toInt()
        const val PAGE_BACKGROUND_DARK = 0xFF000000.toInt()
    }
}
