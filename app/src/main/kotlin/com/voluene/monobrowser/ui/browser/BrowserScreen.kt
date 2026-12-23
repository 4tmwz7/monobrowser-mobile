package com.voluene.monobrowser.ui.browser

import android.content.Intent
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.offset
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.ui.draw.drawBehind
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.layout.only
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.voluene.monobrowser.R
import com.voluene.monobrowser.adblock.HostUtils
import com.voluene.monobrowser.adblock.PrivateSiteOverrides
import com.voluene.monobrowser.browser.LinkActions
import com.voluene.monobrowser.browser.LinkMenuAction
import com.voluene.monobrowser.browser.SplitSide
import com.voluene.monobrowser.browser.TabManager
import com.voluene.monobrowser.data.WorkspaceOps
import com.voluene.monobrowser.browser.InternalPage
import com.voluene.monobrowser.browser.InternalPages
import com.voluene.monobrowser.ui.notes.NotesScreen
import com.voluene.monobrowser.ui.update.UpdateBanner
import com.voluene.monobrowser.handoff.DevicesAction
import com.voluene.monobrowser.handoff.DevicesEntry
import com.voluene.monobrowser.handoff.HandoffMenu
import com.voluene.monobrowser.settings.SettingsTarget
import com.voluene.monobrowser.ui.handoff.CobrowseChip
import com.voluene.monobrowser.ui.handoff.ContinueSheet
import com.voluene.monobrowser.ui.handoff.DevicePick
import com.voluene.monobrowser.ui.handoff.DevicePickerDialog
import com.voluene.monobrowser.ui.handoff.HandoffLayer
import com.voluene.monobrowser.ui.handoff.devicesKeywords
import com.voluene.monobrowser.ui.handoff.devicesLabel
import com.voluene.monobrowser.ui.handoff.devicesMenuEntry
import com.voluene.monobrowser.ui.tabs.WorkspaceEditorDialog
import com.voluene.monobrowser.ui.tabs.WorkspaceUiState
import com.voluene.monobrowser.data.BookmarkOps
import com.voluene.monobrowser.settings.AppSettings
import com.voluene.monobrowser.settings.PageThemes
import com.voluene.monobrowser.settings.SiteTheme
import com.voluene.monobrowser.settings.SiteThemes
import com.voluene.monobrowser.ui.common.ChoiceDialog
import com.voluene.monobrowser.ui.bookmarks.BookmarksScreen
import com.voluene.monobrowser.ui.downloads.DownloadsScreen
import com.voluene.monobrowser.ui.history.HistoryScreen
import com.voluene.monobrowser.ui.onboarding.OnboardingLogic
import com.voluene.monobrowser.ui.onboarding.OnboardingScreen
import com.voluene.monobrowser.ui.palette.PaletteAction
import com.voluene.monobrowser.ui.palette.PaletteActionId
import com.voluene.monobrowser.ui.palette.PaletteLink
import com.voluene.monobrowser.ui.palette.PaletteResult
import com.voluene.monobrowser.ui.palette.PaletteScreen
import com.voluene.monobrowser.ui.palette.PaletteTab
import com.voluene.monobrowser.ui.settings.SettingsScreen
import com.voluene.monobrowser.settings.MenuId
import com.voluene.monobrowser.settings.DataSaver
import com.voluene.monobrowser.settings.MenuLayout
import com.voluene.monobrowser.ui.tabs.TabSwitcher
import com.voluene.monobrowser.ui.tabs.StripPlacement
import com.voluene.monobrowser.ui.common.urlDropOn
import com.voluene.monobrowser.ui.tabs.TabStripLogic
import com.voluene.monobrowser.util.UrlUtils
import android.content.ClipboardManager
import android.print.PrintAttributes
import android.print.PrintManager
import android.widget.Toast
import androidx.compose.runtime.produceState
import com.voluene.monobrowser.data.TopSite
import com.voluene.monobrowser.reader.ReaderArticle
import com.voluene.monobrowser.ui.reader.ReaderScreen
import com.voluene.monobrowser.ui.start.StartPage
import com.voluene.monobrowser.ui.start.StartHeader
import com.voluene.monobrowser.ui.start.StartQuick
import com.voluene.monobrowser.ui.start.StartStats
import com.voluene.monobrowser.adblock.BlockSnapshot
import com.voluene.monobrowser.ui.start.ownMemoryKb
import androidx.lifecycle.repeatOnLifecycle
import com.voluene.monobrowser.settings.ThemeMode
import com.voluene.monobrowser.settings.BarGesture
import com.voluene.monobrowser.settings.GestureAction
import com.voluene.monobrowser.settings.GestureBindings
import com.voluene.monobrowser.ui.common.isTop
import com.voluene.monobrowser.ui.start.StartBookmarks
import com.voluene.monobrowser.ui.start.StartIcons
import com.voluene.monobrowser.ui.start.StartBackgroundImage
import com.voluene.monobrowser.settings.StartBackground
import com.voluene.monobrowser.data.Bookmark
import com.voluene.monobrowser.data.BookmarkFolder
import com.voluene.monobrowser.search.SearchSuggestions
import com.voluene.monobrowser.ui.common.SheetAnchor
import com.voluene.monobrowser.ui.common.LocalModalScope
import com.voluene.monobrowser.ui.common.Motion
import com.voluene.monobrowser.ui.common.Presence
import com.voluene.monobrowser.ui.common.cutoutPadding
import com.voluene.monobrowser.ui.common.sideSafe
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import com.voluene.monobrowser.ui.common.PredictiveBackContainer
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import androidx.compose.ui.zIndex

private enum class Overlay { None, Tabs, Menu, History, Downloads, Settings, Bookmarks, Palette, Notes, Reader, ReadingList, SavedCopy, StartPicker, Cost, Archive;

    /** Belongs to the active tab (closes with a private tab's UI, see PrivateLock.dismissPrivateScoped); a saved (offline) article does not. */
    fun tabScoped(readerOffline: Boolean): Boolean = this == Menu || this == Palette || (this == Reader && !readerOffline)

    /** A full-screen screen: the page is not visible, so shortcuts that act on the page must not reach it. */
    val coversPage: Boolean get() = this != None && this != Menu && this != Palette
}

/**
 * Overlay transitions (Material 3 emphasized easing, springs where something lands):
 * - the tab grid zooms out of the tab counter and, when a tab is picked, the grid zooms into the page;
 * - the palette rises from the address bar, the reader slides up;
 * - other pages fade in while growing from 92 %;
 * - the menu is a sheet: its scrim and panel animate themselves (see [ModalScope]), so it is not faded as a whole.
 * Everything animates the graphics layer only (no relayout per frame), so it runs at the display's refresh rate.
 */
private fun AnimatedContentTransitionScope<Overlay>.overlayTransition(from: Overlay, to: Overlay, barTop: Boolean, intoTab: Boolean, fromPull: Boolean = false): ContentTransform {
    val counter = TransformOrigin(0.93f, if (barTop) 0.04f else 0.96f)
    val enter = when (to) {
        Overlay.None, Overlay.Menu -> EnterTransition.None
        Overlay.Tabs -> if (fromPull) EnterTransition.None else fadeIn(Motion.enterTween(200)) + scaleIn(Motion.scaleSpring, initialScale = 0.82f, transformOrigin = counter)
        Overlay.Palette -> fadeIn(Motion.enterTween(Motion.FADE_IN_MS)) +
            slideInVertically(Motion.slideSpring) { h -> if (barTop) -h / 14 else h / 14 }
        Overlay.Reader -> fadeIn(Motion.enterTween(Motion.FADE_IN_MS)) + slideInVertically(Motion.slideSpring) { it / 8 }
        else -> fadeIn(Motion.enterTween(220)) + scaleIn(Motion.scaleSpring, initialScale = 0.92f)
    }
    val exit = when (from) {
        Overlay.None, Overlay.Menu -> ExitTransition.None
        Overlay.Tabs -> if (intoTab) {
            fadeOut(Motion.exitTween(180)) + scaleOut(Motion.exitTween(240), targetScale = 1.12f)
        } else {
            fadeOut(Motion.exitTween(180)) + scaleOut(Motion.exitTween(220), targetScale = 0.86f, transformOrigin = counter)
        }
        Overlay.Palette -> fadeOut(Motion.exitTween(150)) + slideOutVertically(Motion.exitTween()) { h -> if (barTop) -h / 20 else h / 20 }
        Overlay.Reader -> fadeOut(Motion.exitTween(180)) + slideOutVertically(Motion.exitTween(240)) { it / 10 }
        else -> fadeOut(Motion.exitTween(160)) + scaleOut(Motion.exitTween(), targetScale = 0.95f)
    }
    // The overlay that is coming in is drawn on top; no size animation (every overlay fills the screen).
    return (enter togetherWith exit using null).apply { targetContentZIndex = if (to == Overlay.None) 0f else 1f }
}

private val ZERO_INSETS = WindowInsets(0, 0, 0, 0)

@Composable
fun BrowserScreen(manager: TabManager) {
    val tabs by manager.tabs.collectAsState()
    val activeId by manager.activeTabId.collectAsState()
    val recentlyClosed = manager.recentlyClosed.collectAsState()
    val dialogs = manager.dialogs.collectAsState()
    val find by manager.find.collectAsState()
    val barHidden by manager.barHidden.collectAsState()
    val barHiddenByUser by manager.barHiddenByUser.collectAsState()
    val settings by manager.settings.collectAsState()
    val bookmarks = manager.bookmarks.collectAsState()
    val exceptionHosts = manager.adBlocker.exceptions.hostsFlow.collectAsState()
    val siteThemesNormal = manager.siteThemes.state.collectAsState()
    val siteThemesPrivate = manager.siteThemes.privateState.collectAsState()
    val workspaces by manager.workspaces.collectAsState()
    val currentWorkspaceId by manager.currentWorkspaceId.collectAsState()
    val glance by manager.glance.collectAsState()
    val aiSheet by manager.aiSheet.collectAsState()
    val aiSupport by manager.aiSupport.collectAsState()
    /** The on-device AI is on and this phone can run it: its menu entries are shown (hidden otherwise). */
    val aiAvailable = settings.aiEnabled && aiSupport == com.voluene.monobrowser.browser.AiSupport.SUPPORTED
    // Not read at root (only inside swipe/tab-switcher): thumbnail captures do not recompose the whole screen.
    val thumbnails = manager.thumbnails.collectAsState()
    // Sharper previews for the page swipe (a tab grid preview is the fallback when a tab has none).
    val previews = manager.previews.collectAsState()
    val readingItems = manager.readingList.items.collectAsState()
    val message by manager.message.collectAsState()
    val fullScreen by manager.fullScreen.collectAsState()
    // Floating video window: only the page (whose video fills it) is shown, no bars, sheets or dialogs.
    val pip by manager.pictureInPicture.collectAsState()
    val floatingId by manager.floating.collectAsState()
    // The page's size on the screen, kept from before the app became a picture-in-picture window (which then
    // shows the page at this size, made small).
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val pageSizeHolder = remember { arrayOf(androidx.compose.ui.unit.DpSize(configuration.screenWidthDp.dp, configuration.screenHeightDp.dp)) }
    if (!pip) pageSizeHolder[0] = androidx.compose.ui.unit.DpSize(configuration.screenWidthDp.dp, configuration.screenHeightDp.dp)
    val pipPage = if (pip && settings.pipWholePage) pageSizeHolder[0] else null
    // Media playback updates every 4 s (position/timestamp): isolated in ParkedMediaHost / FloatingVideoHost so the screen does not recompose.
    // Not read here (only inside the progress lines' draw phase): load steps do not recompose this screen.
    val loadProgress = manager.loadProgress.collectAsState()
    // Likewise only read by the counter badges (it changes up to 4x/s while a page loads).
    val blockedCounts = manager.blockedCounts.collectAsState()
    // No WebView before the first frame (see TabManager.onFirstFrame): the page area recomposes once it may have one.
    val webViewsReady by manager.webViewsReady.collectAsState()
    // Re-reads the tab's WebView after the manager replaced them (the display's scale changed: phone <-> DeX).
    val webViewGeneration by manager.webViewGeneration.collectAsState()
    val webViewProblem by manager.webViewProblem.collectAsState()
    val linkMenu by manager.linkMenu.collectAsState()
    val pageMenu by manager.pageMenu.collectAsState()
    val audibleTabs by manager.audibleTabs.collectAsState()
    val privateLocked by manager.privateLocked.collectAsState()
    val privateLockNoCredential by manager.privateLockNoCredential.collectAsState()
    val privateWarning by manager.privateWarning.collectAsState()
    // Read here only what the frame of the screen needs, not the list: a tab in the background that reports its title or
    // progress then recomposes the surfaces that list it, not the whole screen.
    val activeTab by remember { androidx.compose.runtime.derivedStateOf { tabs.firstOrNull { it.id == activeId } } }
    val tab = activeTab ?: return
    // The sideways swipe of the address bar: the page slides with the bar, so the screen owns its state.
    val swipe = rememberBarSwipeState(tab.id)
    var overlay by remember { mutableStateOf(Overlay.None) }
    var paletteFocusEpoch by remember { mutableIntStateOf(0) }
    // The tab grid closes by zooming into the picked tab (instead of back into the counter).
    var tabPicked by remember { mutableStateOf(false) }
    var wasPull by remember { mutableStateOf(false) }
    LaunchedEffect(overlay) { if (overlay == Overlay.Tabs) { tabPicked = false; wasPull = false } }
    // The tab sidebar and the "new tab" sheet of the bar's swipes.
    val sidebar = com.voluene.monobrowser.ui.tabs.rememberSidebarState()
    val newTabPull = rememberNewTabPullState()
    LaunchedEffect(manager) {
        manager.pictureInPicture.collect {
            if (it) {
                overlay = Overlay.None
                sidebar.snapClosed()
                newTabPull.reset()
            }
        }
    }
    var notesOpenId by remember { mutableStateOf<String?>(null) }
    var notesRequest by remember { mutableIntStateOf(0) } // bumped so an open notes screen follows [notesOpenId]
    var creatingWorkspace by remember { mutableStateOf(false) }
    var readerArticle by remember { mutableStateOf<ReaderArticle?>(null) }
    /** The reader shows a saved copy (offline) rather than the current page. */
    var readerOffline by remember { mutableStateOf(false) }
    /** The list entry whose saved copy is shown. */
    var savedCopy by remember { mutableStateOf<com.voluene.monobrowser.reader.SavedArticleInfo?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var textSizeOpen by remember { mutableStateOf(false) }
    var addressMenuOpen by remember { mutableStateOf(false) }
    var siteOptions by remember { mutableStateOf<TopSite?>(null) }
    var startBookmarkOptions by remember { mutableStateOf<Bookmark?>(null) }
    var startFolderOptions by remember { mutableStateOf<BookmarkFolder?>(null) }
    /** Folder the bookmarks screen opens in (a folder tile of the start page). */
    var bookmarksFolder by remember { mutableStateOf<Long?>(null) }
    var siteInfo by remember { mutableStateOf<TabManager.SiteInfo?>(null) }
    /** "Link to another site..." / "Clear this site's data" of the site information sheet: the tab id asked about. */
    var resetSite by remember { mutableStateOf<Pair<Long, List<com.voluene.monobrowser.elementpicker.RemovedElement>>?>(null) }
    var linkIdentityTab by remember { mutableStateOf<Long?>(null) }
    var clearIdentityTab by remember { mutableStateOf<Long?>(null) }
    var historySteps by remember { mutableStateOf<List<TabManager.HistoryStep>?>(null) }
    var pageThemeDialog by remember { mutableStateOf(false) }
    /** "Add to home screen": the address and title of the page whose icon is being named. */
    var homeShortcut by remember { mutableStateOf<Pair<String, String>?>(null) }
    // Devices: handoff of tabs and live co-browsing with paired devices (state in HandoffService, dialogs in ui/handoff).
    // Read on demand inside menus/dialogs so peer discovery ticks do not recompose the whole browser screen.
    val handoffState = manager.handoff.state.collectAsState()
    var devicesMenu by remember { mutableStateOf(false) }
    var devicePick by remember { mutableStateOf<DevicePick?>(null) }
    var continueFrom by remember { mutableStateOf<Pair<String, String>?>(null) }
    /** Where Settings opens; null: the category list. */
    var settingsTarget by remember { mutableStateOf<SettingsTarget?>(null) }
    LaunchedEffect(overlay) { if (overlay != Overlay.Settings) settingsTarget = null }
    // The welcome flow asked for again in the settings. Only kept here: stored, a repeat cut short by the process being
    // killed would come back as a first run and replace the look.
    var onboardingAgain by rememberSaveable { mutableStateOf(false) }
    val onboardingShown = OnboardingLogic.isShown(settings.onboardingDone, onboardingAgain)
    // The private tab's own UI closes when the active tab leaves it or private tabs lock over it (one rule for every
    // way out, see PrivateLock.dismissPrivateScoped). Decided here, during composition, so the next tab's first frame
    // never shows it; [privateScopeEpoch] re-keys the overlay layer below, so nothing of it plays an exit animation
    // either (and the palette's typed text, kept in its composition, is gone with it).
    val privateScopeNow = com.voluene.monobrowser.browser.PrivateLock.Scope(tab.id, tab.isPrivate, privateLocked)
    var privateScopeSeen by remember { mutableStateOf(privateScopeNow) }
    var privateScopeEpoch by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    var privateLayerKey by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    if (privateScopeSeen != privateScopeNow) {
        if (com.voluene.monobrowser.browser.PrivateLock.dismissPrivateScoped(privateScopeSeen, privateScopeNow)) {
            // Only when some of it is open: a tab picked in the tab switcher keeps its zoom into the page.
            val scopedOpen = overlay.tabScoped(readerOffline) || siteInfo != null || historySteps != null || addressMenuOpen ||
                textSizeOpen || pageThemeDialog || siteOptions != null || startBookmarkOptions != null || startFolderOptions != null ||
                linkMenu?.sourceIsPrivate == true || pageMenu?.isPrivate == true || glance?.isPrivate == true
            privateScopeEpoch++
            if (scopedOpen) privateLayerKey++
            if (overlay.tabScoped(readerOffline)) overlay = Overlay.None
            if (!readerOffline) readerArticle = null
            siteInfo = null
            historySteps = null
            addressMenuOpen = false
            textSizeOpen = false
            pageThemeDialog = false
            siteOptions = null
            startBookmarkOptions = null
            startFolderOptions = null
        }
        privateScopeSeen = privateScopeNow
    }
    // What lives in TabManager (link menu, find bar, Glance) closes right after; until then it is not drawn (see below).
    androidx.compose.runtime.LaunchedEffect(privateScopeEpoch) {
        if (privateScopeEpoch == 0) return@LaunchedEffect
        manager.dismissPrivateScoped()
    }
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val window = com.voluene.monobrowser.ui.common.rememberWindowClass()
    // AUTO = top on wide landscape windows (resolved here, once, for the whole screen; follows resize / fold).
    val toolbarTop = settings.toolbarPosition.isTop(window)
    // The tab bar of wide windows (strip on top / list at the side): never in picture in picture, never on a phone. What is
    // left of the window for the page decides whether a split view / the two-pane start page still fit.
    val stripPlacement = TabStripLogic.placement(settings.tabBar, window.widthDp, window.heightDp, pip)
    val contentWidthDp = TabStripLogic.contentWidthDp(window.widthDp, stripPlacement, settings.tabSideCollapsed)
    val contentHeightDp = TabStripLogic.contentHeightDp(window.heightDp, stripPlacement)
    val splitFits = com.voluene.monobrowser.ui.common.WindowClass.isSplitSupported(contentWidthDp, contentHeightDp)
    val startFits = com.voluene.monobrowser.ui.common.WindowClass.isStartTwoPane(contentWidthDp, contentHeightDp)
    // The strip on top takes the status bar's place: the bars' own status strips (they are heights, not paddings, so
    // consuming the inset does not reach them) are empty then.
    val topInsets: WindowInsets = if (stripPlacement == StripPlacement.TOP) WindowInsets(0, 0, 0, 0) else WindowInsets.statusBars

    // Split view: two tabs side by side. It is drawn while the window is wide enough (otherwise it is suspended: only
    // the focused pane, the active tab, shows as a normal page) and not in picture in picture. The active tab is
    // always the focused pane, so nothing below needs to know which pane a command is for.
    val splitPair by manager.split.collectAsState()
    val splitTabs by remember { androidx.compose.runtime.derivedStateOf {
        splitPair?.let { p -> tabs.firstOrNull { it.id == p.leftId } to tabs.firstOrNull { it.id == p.rightId } }
    } }
    val splitLeft = splitTabs?.first
    val splitRight = splitTabs?.second
    val splitActive = splitPair != null && splitLeft != null && splitRight != null && activeId in splitPair!! && splitFits && !pip
    // The left pane's width (px) while a split is shown.
    var splitLeftPx by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    // Whether the window can draw two panes at all (not whether a split exists): the manager then knows the other pane's
    // tab is on screen as soon as a split opens or a workspace with one is entered, never a frame later.
    val splitAllowed = splitFits && !pip
    androidx.compose.runtime.SideEffect { manager.setSplitAllowed(splitAllowed) }
    // The tabs on screen (a split's two, else the active one).
    val shownIds: Set<Long> = if (splitActive) setOf(splitLeft!!.id, splitRight!!.id) else setOf(activeId)
    val visiblePrivate = if (splitActive) splitLeft!!.isPrivate || splitRight!!.isPrivate else tab.isPrivate

    // Pages that follow the system theme need to know when it changes (the browser UI theme is a separate setting).
    val systemDark = isSystemInDarkTheme()
    LaunchedEffect(systemDark) { manager.setSystemDark(systemDark) }
    // A blank new tab was opened or reused: go straight to typing.
    LaunchedEffect(manager) { manager.paletteRequests.collect { overlay = Overlay.Palette } }
    // Update checks begin once the first frame is on screen (non-blocking, release builds only).
    LaunchedEffect(manager, webViewsReady) {
        if (com.voluene.monobrowser.BuildConfig.UPDATE_CHECKS && webViewsReady) manager.updater.start(manager.settings)
    }
    // The tab grid shows the current page as it is right now.
    // Full-screen overlays hide the page: no thumbnails are copied from the screen meanwhile.
    LaunchedEffect(overlay, sidebar.visible) { manager.overlayOpen = overlay != Overlay.None || sidebar.visible }

    // System back, lowest to highest priority: page history, find bar, full-screen overlays.
    // Page history, then (a link opened in a new tab) close it and return to the source tab; otherwise back leaves
    // the app, with the system's predictive back-to-home animation.
    // "Clear data on exit": Back with nothing left to go back to in the only open tab leaves the app through Exit
    // (lowest priority: only when no other handler takes the back press). With other tabs open, or without the
    // setting, the system's own back-to-home stays (that is not an exit, nothing is cleared).
    val tabCount by remember { androidx.compose.runtime.derivedStateOf { tabs.size } }
    BackHandler(
        enabled = overlay == Overlay.None && find == null &&
            com.voluene.monobrowser.settings.ClearOnExit.backExits(tabCount, tab.canGoBack, manager.backTarget(tab) != null) &&
            com.voluene.monobrowser.settings.ClearOnExit.enabled(settings.clearOnExit),
    ) { manager.host?.exitApp() }
    BackHandler(enabled = overlay == Overlay.None && find == null && (tab.canGoBack || manager.backTarget(tab) != null)) {
        manager.back(tab.id)
    }
    BackHandler(enabled = overlay == Overlay.None && find != null) { manager.closeFind() }
    BackHandler(enabled = overlay != Overlay.None) { overlay = Overlay.None }
    BackHandler(enabled = linkMenu != null) { manager.dismissLinkMenu() }
    BackHandler(enabled = pageMenu != null) { manager.dismissPageMenu() }
    val highlightUi by manager.highlightUi.collectAsState()
    BackHandler(enabled = highlightUi != null) { manager.dismissHighlightUi() }
    // The page menu belongs to the page it was opened on, and only to wide windows (a pop-up at the pointer; the manager
    // creates none where it cannot be drawn). A right click on the other pane of a split focuses that pane first: its own
    // menu (opened for the pane that is now focused) stays, only another page's goes.
    androidx.compose.runtime.SideEffect { manager.setPointerMenusAllowed(window.pointerMenus) }
    LaunchedEffect(activeId, overlay) {
        if (overlay != Overlay.None || manager.pageMenu.value?.tabId != activeId) manager.dismissPageMenu()
    }
    BackHandler(enabled = addressMenuOpen) { addressMenuOpen = false }
    BackHandler(enabled = siteOptions != null) { siteOptions = null }
    BackHandler(enabled = startBookmarkOptions != null) { startBookmarkOptions = null }
    BackHandler(enabled = startFolderOptions != null) { startFolderOptions = null }
    BackHandler(enabled = textSizeOpen) { textSizeOpen = false }
    BackHandler(enabled = siteInfo != null) { siteInfo = null }
    BackHandler(enabled = aiSheet != null) { manager.closeAi() }
    // The AI sheet belongs to the page it was opened on; the first use of the menu (and a little after start) learns whether this phone has the on-device AI.
    LaunchedEffect(activeId) { manager.onAiActiveTab(activeId) }
    LaunchedEffect(overlay) { if (overlay == Overlay.Menu || overlay == Overlay.Palette) manager.refreshAiSupport() }
    LaunchedEffect(settings.aiEnabled) { if (settings.aiEnabled) { kotlinx.coroutines.delay(5000); manager.refreshAiSupport() } }
    BackHandler(enabled = historySteps != null) { historySteps = null }

    val isWeb = UrlUtils.isHttpUrl(tab.url)
    val siteHost = remember(tab.url) { HostUtils.hostOfUrl(tab.url) }
    val exceptionHostSet = remember { androidx.compose.runtime.derivedStateOf { exceptionHosts.value.toSet() } }
    val privateAdblock by manager.adBlocker.privateOverrides.adblock.collectAsState()
    val siteExcepted by remember(siteHost, tab.isPrivate) {
        androidx.compose.runtime.derivedStateOf {
            // A private tab's session-only switch wins over the saved exceptions.
            val sessionOverride = if (tab.isPrivate) PrivateSiteOverrides.lookup(siteHost, privateAdblock) else null
            if (sessionOverride != null) !sessionOverride
            else siteHost != null && HostUtils.isHostExcepted(siteHost, exceptionHostSet.value)
        }
    }
    val siteOverride by remember(siteHost, isWeb, tab.isPrivate) {
        androidx.compose.runtime.derivedStateOf {
            if (siteHost != null && isWeb) SiteThemes.find(siteHost, if (tab.isPrivate) siteThemesPrivate.value else siteThemesNormal.value)?.second else null
        }
    }
    val globalPageDark = PageThemes.isDark(settings.pageThemeMode, systemDark, null)
    val bookmarkedUrls = remember {
        androidx.compose.runtime.derivedStateOf { bookmarks.value.bookmarks.mapTo(HashSet(bookmarks.value.bookmarks.size)) { it.url } }
    }
    val bookmarked by remember(isWeb, tab.url) {
        androidx.compose.runtime.derivedStateOf { isWeb && tab.url in bookmarkedUrls.value }
    }

    fun shareText(text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        context.startActivity(Intent.createChooser(send, context.getString(R.string.menu_share)))
    }
    fun shareLink() = shareText(manager.cleanUrl(tab.url))

    fun toast(res: Int, vararg args: Any) = Toast.makeText(context, context.getString(res, *args), Toast.LENGTH_SHORT).show()

    fun openReader(id: Long = tab.id) {
        val tabId = id
        manager.extractArticle(tabId) { article ->
            if (article == null) {
                toast(R.string.reader_unavailable)
            } else if (manager.activeTabId.value == tabId) {
                readerArticle = article
                readerOffline = false
                overlay = Overlay.Reader
            }
        }
    }

    /** A saved entry's text in reader view (works offline). */
    fun openSavedText(item: com.voluene.monobrowser.reader.SavedArticleInfo) {
        scope.launch {
            val article = withContext(Dispatchers.IO) { manager.readingList.load(item.id) }
            if (article != null) {
                readerArticle = article
                readerOffline = true
                overlay = Overlay.Reader
            }
        }
    }

    fun openLive(url: String) {
        overlay = Overlay.None
        manager.navigate(tab.id, url)
    }

    /** The saved copy when there is one, else the reader text; an entry with neither (synced from another device) loads. */
    fun openSaved(item: com.voluene.monobrowser.reader.SavedArticleInfo) {
        when {
            item.hasCopy -> { savedCopy = item; overlay = Overlay.SavedCopy }
            item.hasText -> openSavedText(item)
            else -> openLive(item.url)
        }
    }

    fun printPage() {
        val webView = manager.webViewFor(tab.id)
        val printManager = context.getSystemService(PrintManager::class.java)
        if (webView == null || printManager == null) {
            toast(R.string.print_unavailable)
            return
        }
        val name = tab.title.ifBlank { UrlUtils.shortUrlLabel(tab.url) }.ifBlank { context.getString(R.string.app_name) }
        runCatching { printManager.print(name, webView.createPrintDocumentAdapter(name), PrintAttributes.Builder().build()) }
            .onFailure { toast(R.string.print_unavailable) }
    }

    val pasteAndGo = {
        val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip
        val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
        if (text.isNotEmpty()) manager.navigate(tab.id, text)
    }

    // Workspaces: the switcher shows (and the tab count counts) only the current workspace.
    val mainLabel = stringResource(R.string.workspace_main)
    val workspaceNames = remember(workspaces, mainLabel) { workspaces.associate { it.id to WorkspaceOps.displayName(it, mainLabel) } }
    val workspaceTabs by remember { androidx.compose.runtime.derivedStateOf { tabs.filter { it.workspaceId == currentWorkspaceId } } }
    val workspaceTabCount by remember { androidx.compose.runtime.derivedStateOf { workspaceTabs.size } }
    val workspaceCounts by remember { androidx.compose.runtime.derivedStateOf { tabs.groupingBy { it.workspaceId }.eachCount() } }
    val workspaceState = remember(workspaces, currentWorkspaceId, workspaceNames, workspaceCounts) {
        WorkspaceUiState(
            workspaces = workspaces,
            currentId = currentWorkspaceId,
            names = workspaceNames,
            counts = workspaceCounts,
        )
    }

    fun openNote(id: String?) {
        notesOpenId = id
        notesRequest++
        overlay = Overlay.Notes
    }

    fun openNotes(newNote: Boolean) = openNote(if (newNote) manager.notes.draftId() else null)

    // monobrowser://<page> typed in the address bar opens the matching screen.
    val currentTabPrivate by androidx.compose.runtime.rememberUpdatedState(tab.isPrivate)
    LaunchedEffect(manager) {
        manager.internalPageRequests.collect { page ->
            when (page) {
                InternalPage.SETTINGS -> overlay = Overlay.Settings
                InternalPage.HISTORY -> overlay = Overlay.History
                InternalPage.BOOKMARKS -> overlay = Overlay.Bookmarks
                InternalPage.DOWNLOADS -> overlay = Overlay.Downloads
                InternalPage.NOTES -> openNotes(newNote = false)
                InternalPage.READING_LIST -> overlay = Overlay.ReadingList
                InternalPage.NEW_TAB -> { overlay = Overlay.None; manager.openNewTab(isPrivate = currentTabPrivate) }
                InternalPage.COST -> overlay = Overlay.Cost
            }
        }
    }

    // Home screen widgets (new note, a note, a saved article, a list): see IncomingIntent.
    LaunchedEffect(manager) {
        manager.openRequests.collect { request ->
            when (request) {
                com.voluene.monobrowser.browser.IncomingRequest.NewNote -> openNotes(newNote = true)
                is com.voluene.monobrowser.browser.IncomingRequest.OpenNote -> {
                    val exists = manager.notes.notes.value.any { it.id == request.id } ||
                        withContext(Dispatchers.IO) { manager.notes.read(request.id).isNotEmpty() }
                    openNote(request.id.takeIf { exists })
                }
                is com.voluene.monobrowser.browser.IncomingRequest.OpenArticle -> {
                    val item = withContext(Dispatchers.IO) { manager.readingList.info(request.id) }
                    if (item != null) openSaved(item) else overlay = Overlay.ReadingList
                }
                is com.voluene.monobrowser.browser.IncomingRequest.OpenScreen -> when (request.page) {
                    InternalPage.NOTES -> openNotes(newNote = false)
                    InternalPage.READING_LIST -> overlay = Overlay.ReadingList
                    InternalPage.DOWNLOADS -> overlay = Overlay.Downloads
                    else -> Unit
                }
                else -> Unit
            }
        }
    }

    /** The Devices rows for [t] (menu and palette): what HandoffMenu offers for its state, the device named when only one is reachable. */
    fun devicesEntries(t: com.voluene.monobrowser.browser.Tab): List<DevicesEntry> {
        val h = handoffState.value
        return HandoffMenu.entries(
            enabled = h.enabled, privateTab = t.isPrivate, tabShareable = UrlUtils.isHttpUrl(t.url),
            targets = HandoffMenu.targets(h.peers), sessionActive = h.session != null || h.inviteSentTo != null,
        )
    }
    fun runDevices(entry: DevicesEntry, tabId: Long) {
        val id = entry.deviceId
        val name = entry.deviceName ?: handoffState.value.peers.firstOrNull { it.id == id }?.name
        when (entry.action) {
            DevicesAction.SETTINGS -> { settingsTarget = SettingsTarget.DEVICES; overlay = Overlay.Settings }
            DevicesAction.PAIR -> { settingsTarget = SettingsTarget.PAIRING; overlay = Overlay.Settings }
            DevicesAction.STOP -> manager.handoff.stopCobrowse()
            DevicesAction.SEND -> if (id != null && name != null) manager.handoffSendTab(tabId, id, name) else devicePick = DevicePick(entry.action, tabId)
            DevicesAction.CONTINUE -> if (id != null && name != null) continueFrom = id to name else devicePick = DevicePick(entry.action, tabId)
            DevicesAction.SHARE -> if (id != null) manager.handoff.invite(id) else devicePick = DevicePick(entry.action, tabId)
        }
    }

    // Built only while the menu / palette is open (not on every progress tick of the page).
    // The first seven are the two rows always shown (with "More"); the rest unfolds below.
    val menuTiles: @Composable () -> List<MenuTile> = {
        // Every entry has a stable id; the user's order and hidden set decide what is shown (Settings -> Menu).
        // Context-dependent entries keep their conditions (picture in picture only while a video plays).
        val all: Map<MenuId, MenuTile?> = mapOf(
            MenuId.NEW_TAB to MenuTile(R.string.tab_new, Icons.Filled.Add) { manager.openNewTab() },
            MenuId.NEW_PRIVATE_TAB to MenuTile(R.string.menu_new_private_short, Icons.Filled.Lock) { manager.openNewTab(isPrivate = true) },
            MenuId.BOOKMARKS to MenuTile(R.string.menu_bookmarks, MenuIcons.Bookmark) { overlay = Overlay.Bookmarks },
            MenuId.BOOKMARK_TOGGLE to MenuTile(
                if (bookmarked) R.string.menu_bookmark_remove else R.string.menu_bookmark_add,
                if (bookmarked) Icons.Filled.Star else MenuIcons.StarOutline, enabled = isWeb && !tab.isPrivate, active = bookmarked,
            ) { manager.toggleBookmark(tab.id) },
            MenuId.HISTORY to MenuTile(R.string.menu_history, Icons.Filled.DateRange) { overlay = Overlay.History },
            MenuId.PICTURE_IN_PICTURE to if (manager.canFloatVideo()) MenuTile(R.string.menu_pip, MenuIcons.PictureInPicture) { manager.floatVideo() } else null,
            MenuId.SHARE to MenuTile(R.string.menu_share, Icons.Filled.Share, enabled = isWeb) { shareLink() },
            MenuId.SETTINGS to MenuTile(R.string.menu_settings, Icons.Filled.Settings) { overlay = Overlay.Settings },
            MenuId.FIND to MenuTile(R.string.menu_find, Icons.Filled.Search, enabled = isWeb) { manager.openFind() },
            MenuId.DOWNLOADS to MenuTile(R.string.menu_downloads, MenuIcons.Download) { overlay = Overlay.Downloads },
            MenuId.READER to MenuTile(R.string.menu_reader, MenuIcons.Article, enabled = isWeb && !tab.isLoading) { openReader() },
            MenuId.SAVE_OFFLINE to MenuTile(R.string.offline_save_short, MenuIcons.Offline, enabled = isWeb && !tab.isPrivate && !tab.isLoading) {
                manager.saveOffline(tab.id) { overlay = Overlay.ReadingList }
            },
            MenuId.ADD_TO_HOME to MenuTile(R.string.menu_add_home_short, MenuIcons.AddToHome, enabled = isWeb && !tab.isPrivate) { homeShortcut = tab.url to tab.title },
            MenuId.REOPEN_CLOSED to MenuTile(R.string.menu_reopen_short, MenuIcons.Restore, enabled = recentlyClosed.value.isNotEmpty()) { manager.reopenClosedTab() },
            MenuId.NOTES to MenuTile(R.string.menu_notes, Icons.Filled.Edit) { openNotes(newNote = false) },
            MenuId.NOTE_ADD to MenuTile(R.string.menu_note_add_short, Icons.Filled.List, enabled = isWeb && !tab.isPrivate) { manager.addPageToNote(tab.id) },
            MenuId.DESKTOP_SITE to MenuTile(R.string.menu_desktop_site, MenuIcons.Desktop, enabled = isWeb, active = tab.desktopMode) { manager.toggleDesktopMode(tab.id) },
            MenuId.PAGE_THEME to MenuTile(R.string.menu_page_theme, MenuIcons.Contrast, enabled = isWeb && siteHost != null) { pageThemeDialog = true },
            MenuId.READ_ALOUD to MenuTile(R.string.menu_read_aloud, MenuIcons.VolumeUp, enabled = isWeb && !tab.isLoading) { manager.readAloudPage(tab.id) },
            MenuId.HIGHLIGHTS to MenuTile(R.string.menu_highlights, MenuIcons.Highlight, enabled = isWeb) { manager.openHighlightList(tab.id) },
            MenuId.AI_SUMMARIZE to if (aiAvailable) MenuTile(R.string.menu_ai_summarize, MenuIcons.Sparkle, enabled = isWeb && !tab.isLoading) { manager.openAi(tab.id) } else null,
            MenuId.SPLIT_VIEW to if (splitFits) MenuTile(
                if (splitPair != null) R.string.split_close else R.string.split_view, MenuIcons.Split, active = splitPair != null,
            ) { manager.toggleSplit() } else null,
            MenuId.SWAP_PANES to if (splitActive) MenuTile(R.string.split_swap, MenuIcons.Swap) { manager.swapSplit() } else null,
            MenuId.DEVICES to MenuTile(R.string.menu_devices, MenuIcons.Desktop) { devicesMenu = true },
            // Not with a split's docked bars (one per pane, always shown); a start page always shows its bar.
            MenuId.HIDE_BAR to if (!splitActive) MenuTile(R.string.menu_hide_bar, MenuIcons.HideBar, enabled = isWeb) { manager.hideBarTemporarily() } else null,
            MenuId.REMOVE_ELEMENT to MenuTile(R.string.menu_remove_element, MenuIcons.RemoveElement, enabled = isWeb && !tab.isPrivate && manager.elementPickerSupported) { manager.startElementPicker(tab.id) },
            MenuId.EXIT to MenuTile(R.string.menu_exit, MenuIcons.Exit) { manager.host?.exitApp() },
            // Print / PDF: "/drukuj" or "/print" in the address bar.
        )
        // Every entry that exists now, in the stored order: the grid shows the visible ones, the in-place editor also the hidden.
        val hidden = MenuLayout.hidden(settings.menuHidden)
        MenuLayout.order(settings.menuOrder).mapNotNull { id ->
            all[id]?.copy(id = id, size = MenuLayout.size(settings.menuTileSizes, id), hidden = id in hidden)
        }
    }
    val dataSaverActive by manager.dataSaverActive.collectAsState()
    val dataSaverAllowed by manager.dataSaverAllowed.collectAsState()
    val menuInfo: @Composable () -> List<MenuInfo> = { buildList {
        when {
            !isWeb -> Unit
            !settings.adblockEnabled -> add(MenuInfo(stringResource(R.string.menu_adblock_header_off)))
            siteExcepted -> add(MenuInfo(stringResource(R.string.menu_adblock_header_site_off), stringResource(R.string.menu_adblock_toggle_on)) { manager.toggleAdblockForSite(tab.id) })
            else -> add(MenuInfo(stringResource(R.string.menu_adblock_header, blockedCounts.value[tab.id] ?: 0), stringResource(R.string.menu_adblock_toggle_off)) { manager.toggleAdblockForSite(tab.id) })
        }
        if (isWeb && DataSaver.blocksImages(dataSaverActive, dataSaverAllowed[tab.id], DataSaver.site(siteHost))) {
            add(MenuInfo(stringResource(R.string.datasaver_menu_info), stringResource(R.string.datasaver_load_images)) { manager.loadImages(tab.id) })
        }
    } }

    val paletteActions: @Composable () -> List<PaletteAction> = { val labelNewTab = stringResource(R.string.tab_new)
    val labelNewPrivate = stringResource(R.string.tab_new_private)
    buildList {
        add(PaletteAction(PaletteActionId.NEW_TAB, labelNewTab, "nowa karta new tab open"))
        add(PaletteAction(PaletteActionId.NEW_PRIVATE_TAB, labelNewPrivate, "prywatna incognito private nowa karta"))
        if (splitFits) {
            val keywords = "podzielony podziel dwa panele obok siebie split view side by side tile"
            if (splitPair == null) {
                add(PaletteAction(PaletteActionId.SPLIT_VIEW, stringResource(R.string.split_view), keywords))
            } else {
                if (splitActive) add(PaletteAction(PaletteActionId.SWAP_SPLIT, stringResource(R.string.split_swap), "zamien panele swap panes $keywords"))
                add(PaletteAction(PaletteActionId.CLOSE_SPLIT, stringResource(R.string.split_close), "zamknij close $keywords"))
            }
        }
        add(PaletteAction(PaletteActionId.OPEN_SETTINGS, stringResource(R.string.palette_open_settings), "ustawienia settings preferences opcje"))
        add(PaletteAction(PaletteActionId.OPEN_HISTORY, stringResource(R.string.menu_history), "historia history"))
        add(PaletteAction(PaletteActionId.OPEN_DOWNLOADS, stringResource(R.string.menu_downloads), "pobieranie pobrane downloads"))
        add(PaletteAction(PaletteActionId.OPEN_COST, stringResource(R.string.cost_title), "koszt stron bateria dane procesor cpu battery data page cost"))
        add(PaletteAction(PaletteActionId.OPEN_BOOKMARKS, stringResource(R.string.menu_bookmarks), "zakladki bookmarks favorites ulubione"))
        add(PaletteAction(PaletteActionId.OPEN_NOTES, stringResource(R.string.menu_notes), "notatki notatnik notes markdown"))
        add(PaletteAction(PaletteActionId.NEW_NOTE, stringResource(R.string.notes_new), "nowa notatka new note"))
        if (isWeb && !tab.isPrivate) {
            add(PaletteAction(PaletteActionId.ADD_PAGE_TO_NOTE, stringResource(R.string.notes_add_page), "dodaj strone do notatki add page to note"))
        }
        if (isWeb) add(PaletteAction(PaletteActionId.FIND, stringResource(R.string.menu_find), "szukaj na stronie find search page ctrl f"))
        if (isWeb && !splitActive) {
            val keywords = "pasek adresu ukryj schowaj pokaz pelny ekran address bar toolbar hide show full screen"
            if (barHiddenByUser) add(PaletteAction(PaletteActionId.SHOW_BAR, stringResource(R.string.bar_show_handle), keywords))
            else add(PaletteAction(PaletteActionId.HIDE_BAR, stringResource(R.string.menu_hide_bar), keywords))
        }
        if (isWeb) {
            add(PaletteAction(PaletteActionId.READER, stringResource(R.string.menu_reader), "czytnik tryb czytania reader view article artykul"))
            add(PaletteAction(
                PaletteActionId.DESKTOP_SITE,
                stringResource(if (tab.desktopMode) R.string.desktop_mode_off else R.string.menu_desktop_site),
                "wersja komputerowa desktop site user agent pc",
            ))
            add(PaletteAction(PaletteActionId.PRINT, stringResource(R.string.menu_print), "drukuj print pdf zapisz save"))
            if (aiAvailable) {
                add(PaletteAction(PaletteActionId.AI_SUMMARIZE, stringResource(R.string.ai_palette_summarize), "podsumuj streszczenie streszcz summarize summary tldr ai sztuczna inteligencja gemini"))
            }
            add(PaletteAction(PaletteActionId.TRANSLATE, stringResource(R.string.translate_page), "tlumacz przetlumacz translate jezyk language"))
        }
        add(PaletteAction(PaletteActionId.TEXT_SIZE, stringResource(R.string.menu_text_size), "rozmiar tekstu czcionka text size font zoom powiekszenie"))
        add(PaletteAction(PaletteActionId.READING_LIST, stringResource(R.string.reading_list), "do przeczytania czytaj pozniej offline reading list read later zapisane"))
        // Private tabs never write to disk (like the reader's save button).
        if (isWeb && !tab.isPrivate) add(PaletteAction(PaletteActionId.SAVE_FOR_LATER, stringResource(R.string.reading_save), "zapisz do przeczytania offline save read later"))
        if (isWeb) {
            add(PaletteAction(
                PaletteActionId.TOGGLE_ADBLOCK_SITE,
                stringResource(if (siteExcepted) R.string.menu_adblock_site_on else R.string.menu_adblock_site_off),
                "reklamy adblock blokowanie ads blocking witryna site wyjatek exception",
            ))
        }
        if (isWeb && siteHost != null) {
            add(PaletteAction(
                PaletteActionId.PAGE_THEME_SITE,
                stringResource(R.string.palette_page_theme_site),
                "motyw strony ciemny jasny tryb page theme dark light mode witryna site",
            ))
        }
        add(PaletteAction(
            PaletteActionId.TOGGLE_ADBLOCK,
            stringResource(if (settings.adblockEnabled) R.string.palette_adblock_off else R.string.palette_adblock_on),
            "reklamy adblock blokowanie tresci content blocking ads",
        ))
        if (isWeb && !tab.isPrivate) {
            add(PaletteAction(
                PaletteActionId.BOOKMARK_PAGE,
                stringResource(if (bookmarked) R.string.menu_bookmark_remove else R.string.menu_bookmark_add),
                "zakladka bookmark star gwiazdka",
            ))
        }
        add(PaletteAction(PaletteActionId.RELOAD, stringResource(R.string.action_reload), "odswiez przeladuj reload refresh"))
        if (tab.canGoBack) add(PaletteAction(PaletteActionId.BACK, stringResource(R.string.action_back), "wstecz back"))
        if (tab.canGoForward) add(PaletteAction(PaletteActionId.FORWARD, stringResource(R.string.action_forward), "dalej forward"))
        add(PaletteAction(PaletteActionId.CLOSE_TAB, stringResource(R.string.tab_close), "zamknij karte close tab"))
        if (recentlyClosed.value.isNotEmpty()) add(PaletteAction(PaletteActionId.REOPEN_CLOSED, stringResource(R.string.tab_reopen_closed), "przywroc zamknieta karte reopen closed"))
        if (tab.url.isNotBlank() && !tab.showsLocalDocument) add(PaletteAction(PaletteActionId.SHARE, stringResource(R.string.menu_share), "udostepnij share link"))
        if (isWeb && !tab.isPrivate) add(PaletteAction(PaletteActionId.ADD_TO_HOME, stringResource(R.string.menu_add_home), "skrot ikona ekran glowny pulpit home screen shortcut icon install"))
        add(PaletteAction(PaletteActionId.NEW_WORKSPACE, stringResource(R.string.workspace_new), "nowa przestrzen workspace space new"))
        devicesEntries(tab).forEach { entry ->
            add(PaletteAction(
                when (entry.action) {
                    DevicesAction.SEND -> PaletteActionId.DEVICES_SEND
                    DevicesAction.CONTINUE -> PaletteActionId.DEVICES_CONTINUE
                    DevicesAction.SHARE -> PaletteActionId.DEVICES_SHARE
                    DevicesAction.PAIR -> PaletteActionId.DEVICES_PAIR
                    DevicesAction.STOP -> PaletteActionId.DEVICES_STOP
                    DevicesAction.SETTINGS -> PaletteActionId.DEVICES_SETTINGS
                },
                stringResource(devicesLabel(entry), *listOfNotNull(entry.deviceName).toTypedArray()),
                devicesKeywords(entry.action),
                arg = entry.deviceId,
            ))
        }
        workspaces.filter { it.id != currentWorkspaceId }.forEach { target ->
            val name = workspaceNames[target.id].orEmpty()
            add(PaletteAction(
                PaletteActionId.SWITCH_WORKSPACE,
                stringResource(R.string.palette_switch_workspace, name),
                "przestrzen przelacz workspace switch space $name",
                hint = com.voluene.monobrowser.ui.tabs.monoGlyph(target.icon),
                arg = target.id,
            ))
        }
    } }

    fun runAction(action: PaletteAction) {
        when (action.id) {
            PaletteActionId.NEW_TAB -> manager.openNewTab()
            PaletteActionId.NEW_PRIVATE_TAB -> manager.openNewTab(isPrivate = true)
            PaletteActionId.CLOSE_TAB -> {
                val title = tab.title.ifBlank { UrlUtils.shortUrlLabel(tab.url) }
                manager.closeTab(tab.id)
                if (!tab.isPrivate && UrlUtils.isHttpUrl(tab.url)) {
                    manager.showMessage(context.getString(R.string.tabs_closed, title), context.getString(R.string.tabs_undo)) { manager.undoCloseTab() }
                }
            }
            PaletteActionId.RELOAD -> manager.reload(tab.id)
            PaletteActionId.BACK -> manager.goBack(tab.id)
            PaletteActionId.FORWARD -> manager.goForward(tab.id)
            PaletteActionId.REOPEN_CLOSED -> manager.reopenClosedTab()
            PaletteActionId.FIND -> manager.openFind()
            PaletteActionId.HIDE_BAR -> manager.hideBarTemporarily()
            PaletteActionId.SHOW_BAR -> manager.showBar()
            PaletteActionId.BOOKMARK_PAGE -> manager.toggleBookmark(tab.id)
            PaletteActionId.SHARE -> shareLink()
            PaletteActionId.ADD_TO_HOME -> homeShortcut = tab.url to tab.title
            PaletteActionId.TOGGLE_ADBLOCK_SITE -> manager.toggleAdblockForSite(tab.id)
            PaletteActionId.PAGE_THEME_SITE -> pageThemeDialog = true
            PaletteActionId.TOGGLE_ADBLOCK -> manager.updateSettings { it.copy(adblockEnabled = !it.adblockEnabled) }
            PaletteActionId.OPEN_BOOKMARKS -> overlay = Overlay.Bookmarks
            PaletteActionId.OPEN_HISTORY -> overlay = Overlay.History
            PaletteActionId.OPEN_DOWNLOADS -> overlay = Overlay.Downloads
            PaletteActionId.OPEN_COST -> overlay = Overlay.Cost
            PaletteActionId.OPEN_SETTINGS -> overlay = Overlay.Settings
            PaletteActionId.OPEN_NOTES -> openNotes(newNote = false)
            PaletteActionId.NEW_NOTE -> openNotes(newNote = true)
            PaletteActionId.ADD_PAGE_TO_NOTE -> manager.addPageToNote(tab.id)
            PaletteActionId.NEW_WORKSPACE -> creatingWorkspace = true
            PaletteActionId.SWITCH_WORKSPACE -> action.arg?.let(manager::switchWorkspace)
            PaletteActionId.READER -> openReader()
            PaletteActionId.DESKTOP_SITE -> manager.toggleDesktopMode(tab.id)
            PaletteActionId.PRINT -> printPage()
            PaletteActionId.TEXT_SIZE -> textSizeOpen = true
            PaletteActionId.READING_LIST -> overlay = Overlay.ReadingList
            PaletteActionId.TRANSLATE -> manager.translatePage(tab.id)
            PaletteActionId.SAVE_FOR_LATER -> manager.saveForLater(tab.id) { overlay = Overlay.ReadingList }
            PaletteActionId.SPLIT_VIEW -> manager.openSplit()
            PaletteActionId.SWAP_SPLIT -> manager.swapSplit()
            PaletteActionId.CLOSE_SPLIT -> manager.closeSplit()
            PaletteActionId.AI_SUMMARIZE -> manager.openAi(tab.id)
            PaletteActionId.DEVICES_SEND -> runDevices(DevicesEntry(DevicesAction.SEND, action.arg), tab.id)
            PaletteActionId.DEVICES_CONTINUE -> runDevices(DevicesEntry(DevicesAction.CONTINUE, action.arg), tab.id)
            PaletteActionId.DEVICES_SHARE -> runDevices(DevicesEntry(DevicesAction.SHARE, action.arg), tab.id)
            PaletteActionId.DEVICES_PAIR -> runDevices(DevicesEntry(DevicesAction.PAIR), tab.id)
            PaletteActionId.DEVICES_STOP -> runDevices(DevicesEntry(DevicesAction.STOP), tab.id)
            PaletteActionId.DEVICES_SETTINGS -> runDevices(DevicesEntry(DevicesAction.SETTINGS), tab.id)
        }
    }

    /** [newTab] (Alt+Enter): pages open in a new tab of the same kind (private stays private) instead of this one. */
    fun runPalette(result: PaletteResult, newTab: Boolean = false) {
        overlay = Overlay.None
        fun go(input: String) {
            // An internal page opens a screen: no blank tab is created for it.
            if (newTab && InternalPages.parse(input) == null) manager.navigate(manager.newTab(isPrivate = tab.isPrivate, blank = true), input) else manager.navigate(tab.id, input)
        }
        when (result) {
            is PaletteResult.Go -> go(result.input)
            is PaletteResult.Shortcut -> go(result.match.url)
            is PaletteResult.Suggestion -> go(result.text)
            is PaletteResult.OpenTab -> manager.switchTo(result.tab.id)
            is PaletteResult.Bookmark -> go(result.link.url)
            is PaletteResult.History -> go(result.link.url)
            is PaletteResult.Run -> runAction(result.action)
        }
    }

    // Hardware keyboard (DeX, keyboard covers): MainActivity matches the key (KeyShortcuts), this decides what it
    // does on the screen as it is now. False = not used here (the key goes on to the page / focused field).
    val backDispatcher = androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    fun closeCurrentTab() = runAction(PaletteAction(PaletteActionId.CLOSE_TAB, "", ""))
    // The page dialog on screen: the Glance's, else the active tab's (dialogs queued for background tabs are not shown).
    val hasVisibleDialog by remember(glance?.id, activeId, shownIds) {
        androidx.compose.runtime.derivedStateOf {
            val ds = dialogs.value
            ds.any { it.tabId == glance?.id || it.tabId == activeId || it.tabId in shownIds }
        }
    }
    /**
     * Something is open on screen (a sheet, a dialog, an overlay or a dialog inside it): Escape and Alt+Left act as
     * Back, so the topmost thing closes or goes one level up - also the ones this screen does not know about
     * (settings dialogs, sub-pages). The same conditions the UI below uses to show them.
     */
    fun somethingElseOpen(): Boolean =
        glance != null || linkMenu != null || pageMenu != null || addressMenuOpen || siteInfo != null || historySteps != null || aiSheet != null ||
            siteOptions != null || startBookmarkOptions != null || startFolderOptions != null || textSizeOpen ||
            (pageThemeDialog && siteHost != null) || creatingWorkspace || hasVisibleDialog || highlightUi != null || sidebar.open
    // The element picker counts for Escape / Alt+Left (they act as Back, which closes it), not for [somethingElseOpen]: that one ends it.
    fun somethingOpen(): Boolean = somethingElseOpen() || overlay != Overlay.None || manager.elementPickerUi.value != null
    fun onShortcut(shortcut: com.voluene.monobrowser.browser.Shortcut): Boolean {
        if (onboardingShown || pip) return false
        // Locked private page under the lock pane: no shortcut acts on it (MainActivity swallows the keys as well).
        if (manager.lockPaneShown) return true
        val kind = shortcut.kind
        // Nothing acts on the page behind the tab sidebar: what would is swallowed, everything else closes it first
        // (Escape and Alt+Left go through Back, which closes it, see [somethingOpen]).
        if (sidebar.open && kind != com.voluene.monobrowser.browser.ShortcutKind.ESCAPE && kind != com.voluene.monobrowser.browser.ShortcutKind.BACK) {
            if (com.voluene.monobrowser.browser.KeyShortcuts.actsOnPage(kind)) return true
            sidebar.close()
        }
        fun switchTo(target: com.voluene.monobrowser.browser.Tab?): Boolean {
            target ?: return false
            overlay = Overlay.None
            manager.switchTo(target.id)
            return true
        }
        // The page behind a full-screen screen (the reader's text size is the one thing Ctrl+= / - / 0 change there).
        if (overlay.coversPage && com.voluene.monobrowser.browser.KeyShortcuts.actsOnPage(kind)) {
            if (overlay == Overlay.Reader && (kind == com.voluene.monobrowser.browser.ShortcutKind.ZOOM_IN ||
                    kind == com.voluene.monobrowser.browser.ShortcutKind.ZOOM_OUT || kind == com.voluene.monobrowser.browser.ShortcutKind.ZOOM_RESET)
            ) {
                val size = com.voluene.monobrowser.browser.KeyShortcuts.readerFontStep(
                    settings.readerFontSize, kind, AppSettings.READER_FONT_RANGE, AppSettings.DEFAULT_READER_FONT_SIZE,
                )
                manager.updateSettings { it.copy(readerFontSize = size) }
            }
            return true
        }
        return when (kind) {
            com.voluene.monobrowser.browser.ShortcutKind.ESCAPE -> when {
                fullScreen != null -> { manager.exitFullScreen(); true }
                somethingOpen() -> {
                    backDispatcher?.onBackPressed()
                    backDispatcher != null
                }
                find != null -> { manager.closeFind(); true }
                tab.isLoading -> { manager.stop(tab.id); true }
                else -> false // the page's own Escape (closing its dialogs, leaving its fields)
            }
            com.voluene.monobrowser.browser.ShortcutKind.NEW_TAB -> { overlay = Overlay.None; manager.openNewTab(); true }
            com.voluene.monobrowser.browser.ShortcutKind.NEW_PRIVATE_TAB -> { overlay = Overlay.None; manager.openNewTab(isPrivate = true); true }
            com.voluene.monobrowser.browser.ShortcutKind.CLOSE_TAB -> { overlay = Overlay.None; closeCurrentTab(); true }
            com.voluene.monobrowser.browser.ShortcutKind.REOPEN_CLOSED -> { overlay = Overlay.None; manager.reopenClosedTab() }
            com.voluene.monobrowser.browser.ShortcutKind.FOCUS_ADDRESS -> {
                if (overlay == Overlay.Palette) paletteFocusEpoch++ else overlay = Overlay.Palette
                true
            }
            com.voluene.monobrowser.browser.ShortcutKind.NEXT_TAB, com.voluene.monobrowser.browser.ShortcutKind.PREVIOUS_TAB -> {
                // Cycles through the current workspace, wrapping around like desktop browsers.
                // In a split the other pane's tab is skipped (it is already on screen; the focus has its own key).
                val cycle = if (splitActive) workspaceTabs.filter { it.id == activeId || it.id !in shownIds } else workspaceTabs
                val index = cycle.indexOfFirst { it.id == activeId }
                if (cycle.size < 2 || index < 0) return false
                val step = if (kind == com.voluene.monobrowser.browser.ShortcutKind.NEXT_TAB) 1 else -1
                switchTo(cycle[(index + step + cycle.size) % cycle.size])
            }
            com.voluene.monobrowser.browser.ShortcutKind.SELECT_TAB -> switchTo(workspaceTabs.getOrNull(shortcut.index))
            com.voluene.monobrowser.browser.ShortcutKind.LAST_TAB -> switchTo(workspaceTabs.lastOrNull())
            com.voluene.monobrowser.browser.ShortcutKind.RELOAD -> { manager.reload(tab.id); true }
            com.voluene.monobrowser.browser.ShortcutKind.BACK -> when {
                // Like Escape: one level (a Settings sub-page, then Settings), never the page behind an open sheet.
                fullScreen != null -> { manager.exitFullScreen(); true }
                somethingOpen() -> { backDispatcher?.onBackPressed(); backDispatcher != null }
                tab.canGoBack -> { manager.goBack(tab.id); true }
                else -> false
            }
            com.voluene.monobrowser.browser.ShortcutKind.FORWARD -> if (overlay == Overlay.None && tab.canGoForward) { manager.goForward(tab.id); true } else false
            com.voluene.monobrowser.browser.ShortcutKind.FIND -> if (isWeb) { overlay = Overlay.None; manager.openFind(); true } else false
            com.voluene.monobrowser.browser.ShortcutKind.FIND_NEXT -> if (find != null) { manager.findNext(true); true } else false
            com.voluene.monobrowser.browser.ShortcutKind.FIND_PREVIOUS -> if (find != null) { manager.findNext(false); true } else false
            com.voluene.monobrowser.browser.ShortcutKind.BOOKMARK -> if (isWeb && !tab.isPrivate) { manager.toggleBookmark(tab.id); true } else false
            // Page zoom like desktop Chrome: the whole layout at the site's zoom (remembered per site; the text size is a
            // separate setting, see the text size dialog).
            com.voluene.monobrowser.browser.ShortcutKind.ZOOM_IN -> { manager.setSitePageZoom(tab.id, pageZoomStep(manager.sitePageZoom(tab.id), up = true)); true }
            com.voluene.monobrowser.browser.ShortcutKind.ZOOM_OUT -> { manager.setSitePageZoom(tab.id, pageZoomStep(manager.sitePageZoom(tab.id), up = false)); true }
            com.voluene.monobrowser.browser.ShortcutKind.ZOOM_RESET -> { manager.setSitePageZoom(tab.id, com.voluene.monobrowser.settings.SiteZoom.PAGE_ZOOM_DEFAULT); true }
            com.voluene.monobrowser.browser.ShortcutKind.PRINT -> if (isWeb) { printPage(); true } else false
            // The homepage when there is one, otherwise the start page of a new tab.
            com.voluene.monobrowser.browser.ShortcutKind.HOME -> {
                if (settings.homepageUrl.isNotBlank()) manager.navigate(tab.id, settings.homepageUrl) else { overlay = Overlay.None; manager.openNewTab(isPrivate = tab.isPrivate, focusAddress = false) }
                true
            }
            com.voluene.monobrowser.browser.ShortcutKind.HISTORY -> { overlay = Overlay.History; true }
            com.voluene.monobrowser.browser.ShortcutKind.DOWNLOADS -> { overlay = Overlay.Downloads; true }
            com.voluene.monobrowser.browser.ShortcutKind.BOOKMARKS -> { overlay = Overlay.Bookmarks; true }
            com.voluene.monobrowser.browser.ShortcutKind.TOGGLE_SPLIT -> if (splitFits) { overlay = Overlay.None; manager.toggleSplit(); true } else false
            // The address palette (a tap on a bar's field opens it) belongs to the pane being left: it closes with the switch.
            com.voluene.monobrowser.browser.ShortcutKind.SWITCH_PANE -> if (com.voluene.monobrowser.browser.KeyShortcuts.switchesPane(splitActive, overlay == Overlay.None || overlay == Overlay.Palette, somethingElseOpen())) {
                overlay = Overlay.None; manager.focusOtherPane(); true
            } else false
            // F6: between the panes of a split, otherwise the address bar (as Ctrl+L).
            com.voluene.monobrowser.browser.ShortcutKind.FOCUS_PANE_OR_ADDRESS -> {
                if (com.voluene.monobrowser.browser.KeyShortcuts.switchesPane(splitActive, overlay == Overlay.None || overlay == Overlay.Palette, somethingElseOpen())) { overlay = Overlay.None; manager.focusOtherPane() }
                else if (overlay == Overlay.Palette) paletteFocusEpoch++ else overlay = Overlay.Palette
                true
            }
        }
    }
    val shortcuts by androidx.compose.runtime.rememberUpdatedState(::onShortcut)
    androidx.compose.runtime.DisposableEffect(manager) {
        val handler: (com.voluene.monobrowser.browser.Shortcut) -> Boolean = { shortcuts(it) }
        manager.shortcutHandler = handler
        onDispose { if (manager.shortcutHandler === handler) manager.shortcutHandler = null }
    }

    // A blank tab shows the start page over its (empty) WebView.
    val showStart = tab.showsStartPage()
    // A normal blank tab is on screen (either pane of a split): the start page's sites are read.
    // Also while the "new tab" sheet is up: it shows the start page of the tab to come.
    val startNeedsData = newTabPull.shown ||
        if (splitActive) listOf(splitLeft!!, splitRight!!).any { it.showsStartPage() && !it.isPrivate } else showStart && !tab.isPrivate
    val topSites by produceState<List<TopSite>?>(null, startNeedsData, settings.showTopSites, settings.hiddenTopSites, settings.pinnedSites) {
        if (!startNeedsData || !settings.showTopSites) return@produceState
        manager.historyRevision.collect {
            value = withContext(Dispatchers.IO) { manager.topSites() }
        }
    }

    // Private tabs whose page nothing may show while they are locked (no title, address or preview on any surface).
    val lockedPrivateIds by remember { androidx.compose.runtime.derivedStateOf {
        tabs.filter { com.voluene.monobrowser.browser.PrivateLock.redact(privateLocked, it.isPrivate) }.map { it.id }.toSet()
    } }
    // What the bar's swipes do (the settings' preset or custom set) and how the bar sits: floating pill or docked.
    val navigationMode = com.voluene.monobrowser.ui.common.rememberNavigationMode()
    val floatingBar = FloatingBar.isFloating(settings.barStyle, navigationMode)
    val bindings = remember(settings.gesturePreset, settings.gestureSwipeRight, settings.gestureSwipeLeft, settings.gestureSwipeUp) { GestureBindings.resolve(settings) }
    val shownBarItems = remember(settings.barItems, settings.tabsButtonChosen, bindings) { settings.shownBarLayout }
    val usedOrder = manager.usedOrder.collectAsState()
    // A left swipe past the last tab opens a new one (only when it is the classic neighbour swipe).
    val newTabAtEnd = BarGestureLogic.newTabAtEnd(bindings)
    // The tabs a swipe on the address bar brings (their bars slide in while it is swiped): [first] for a swipe to the right,
    // [second] for one to the left. Classic: the neighbours in the workspace; otherwise maybe the tab used before.
    // A locked private tab slides in blank (switching to it lands on the lock pane).
    val barNeighboursState = remember(bindings) {
        androidx.compose.runtime.derivedStateOf {
            val index = workspaceTabs.indexOfFirst { it.id == activeId }
            fun shown(t: com.voluene.monobrowser.browser.Tab?) = t?.let { if (it.id in lockedPrivateIds) it.copy(title = "", url = "") else it }
            fun brought(gesture: BarGesture): com.voluene.monobrowser.browser.Tab? = when (BarGestureLogic.sideTarget(bindings.getValue(gesture), gesture)) {
                BarGestureLogic.SideTarget.NEIGHBOUR ->
                    if (gesture == BarGesture.SWIPE_RIGHT) workspaceTabs.getOrNull(index - 1).takeIf { index > 0 } else workspaceTabs.getOrNull(index + 1).takeIf { index >= 0 }
                BarGestureLogic.SideTarget.USED_BEFORE -> {
                    val id = com.voluene.monobrowser.browser.TabMru.previous(usedOrder.value, activeId) { id -> workspaceTabs.any { it.id == id } }
                    workspaceTabs.firstOrNull { it.id == id }
                }
                BarGestureLogic.SideTarget.NONE -> null
            }
            shown(brought(BarGesture.SWIPE_RIGHT)) to shown(brought(BarGesture.SWIPE_LEFT))
        }
    }
    // Other tabs' pages while the bar is swiped: previews already in memory (never a live WebView), the site's page theme.
    // The sharper swipe previews come first; the tab grid's small ones are the fallback (and all there is for tabs
    // that were not active recently).
    val pagePreviews = remember(settings.pageThemeMode, systemDark, lockedPrivateIds) {
        PagePreviews(
            thumbnail = { id -> if (id in lockedPrivateIds) null else previews.value[id] ?: thumbnails.value[id] },
            pageDark = { t ->
                val host = HostUtils.hostOfUrl(t.url)
                val override = if (host != null) SiteThemes.find(host, if (t.isPrivate) siteThemesPrivate.value else siteThemesNormal.value)?.second else null
                PageThemes.isDark(settings.pageThemeMode, systemDark, override)
            },
        )
    }
    val tabSwitcher: @Composable () -> Unit = {
        val thumbs = thumbnails.value
        val handoffNow = handoffState.value
        val shownTabs = remember(workspaceTabs, lockedPrivateIds) {
            if (lockedPrivateIds.isEmpty()) workspaceTabs
            else workspaceTabs.map { if (it.id in lockedPrivateIds) it.copy(title = "", url = "") else it }
        }
        val costState = com.voluene.monobrowser.ui.cost.rememberCostSnapshotState(manager, settings.pageCostEnabled)
        val blockedLookup = remember(blockedCounts) { { t: com.voluene.monobrowser.browser.Tab -> blockedCounts.value[t.id] ?: t.blockedCount } }
        TabSwitcher(
                // Locked private tabs show nothing of their page (no title, address or preview).
                tabs = shownTabs,
                activeId = activeId,
                canReopen = recentlyClosed.value.isNotEmpty(),
                onSwitch = { manager.switchTo(it); tabPicked = true; overlay = Overlay.None },
                onClose = manager::closeTab,
                onNewTab = { manager.openNewTab(); overlay = Overlay.None },
                onNewPrivateTab = { manager.openNewTab(isPrivate = true); overlay = Overlay.None },
                onReopen = { manager.reopenClosedTab(); overlay = Overlay.None },
                onSetNeverSleep = manager::setNeverSleep,
                onSetPinned = manager::setPinned,
                onMoveTab = manager::moveTab,
                onSetMuted = manager::setMuted,
                audible = audibleTabs,
                workspaces = workspaceState,
                onSwitchWorkspace = manager::switchWorkspace,
                onCreateWorkspace = { name, icon -> manager.createWorkspace(name, icon) },
                onEditWorkspace = { id, name, icon -> manager.updateWorkspace(id, name, icon) },
                onMoveWorkspace = manager::moveWorkspace,
                onDeleteWorkspace = manager::deleteWorkspace,
                onMoveTabToWorkspace = manager::moveTabToWorkspace,
                onUndoClose = { manager.undoCloseTab() },
                onCloseAll = { manager.closeAllTabs() },
                onArchive = { overlay = Overlay.Archive },
                thumbnails = if (lockedPrivateIds.isEmpty()) thumbs else thumbs.filterKeys { it !in lockedPrivateIds },
                costState = costState,
                lockedIds = lockedPrivateIds,
                blockedCount = blockedLookup,
                split = splitPair?.takeIf { splitFits },
                canSplit = splitFits,
                onOpenSplit = { id -> manager.openSplit(id); overlay = Overlay.None },
                onCloseSplit = { manager.closeSplit() },
                devices = { t -> HandoffMenu.tabEntries(handoffNow.enabled, t.isPrivate, com.voluene.monobrowser.browser.HandoffTabs.shareable(t), HandoffMenu.targets(handoffNow.peers)) },
                onDevice = { t, entry -> runDevices(entry, t.id) },
                onDismiss = { overlay = Overlay.None },
            )
    }

    // Pulling the address bar towards the page slides the (opaque) tab list in from the bar's edge, 1:1 with the finger:
    // the SAME TabSwitcher instance stays mounted across the pull and the committed Overlay.Tabs (no double composition).
    // pullProgress has one writer at a time: the drag, or the release animation (cancelled when a new drag begins).
    var fromPull by remember { mutableStateOf(false) }
    val pullProgress = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    var pullShown by remember { mutableStateOf(false) }
    val pullActive = remember { booleanArrayOf(false) }
    val pullBase = remember { floatArrayOf(0f) }
    val pullJob = remember { arrayOfNulls<kotlinx.coroutines.Job>(1) }
    val currentTabId by androidx.compose.runtime.rememberUpdatedState(tab.id)
    val currentOverlay by androidx.compose.runtime.rememberUpdatedState(overlay)
    val pullDistance = TabsPullMath.distance(with(androidx.compose.ui.platform.LocalDensity.current) { configuration.screenHeightDp.dp.toPx() })
    val tabsPull = remember(manager, scope) {
        TabsPull(
            onDrag = { p ->
                if (currentOverlay == Overlay.None) {
                    if (!pullActive[0] && p > 0f) {
                        // A new drag takes over from a running release animation (and from where it left the list).
                        pullJob[0]?.cancel()
                        pullJob[0] = null
                        pullActive[0] = true
                        pullBase[0] = if (pullShown) pullProgress.floatValue else 0f
                        if (!pullShown) {
                            // Show immediately on the cached preview (zero gesture latency); capture refreshes the card asynchronously.
                            manager.captureThumbnail(currentTabId)
                            wasPull = true
                            pullShown = true
                        }
                    }
                    if (pullActive[0]) pullProgress.floatValue = (pullBase[0] + p).coerceIn(0f, 1f)
                }
            },
            onRelease = { open, velocity ->
                if (pullActive[0]) {
                    pullActive[0] = false
                    pullJob[0] = scope.launch {
                        try {
                            val spec = androidx.compose.animation.core.spring<Float>(dampingRatio = 1f, stiffness = 500f)
                            androidx.compose.animation.core.animate(
                                pullProgress.floatValue, if (open) 1f else 0f, velocity / pullDistance.coerceAtLeast(1f), spec,
                            ) { v, _ -> pullProgress.floatValue = v }
                            if (open && currentOverlay == Overlay.None) {
                                fromPull = pullShown
                                wasPull = false
                                overlay = Overlay.Tabs
                            }
                        } finally {
                            // The pull motion is done in every outcome (when open, Overlay.Tabs keeps the same TabSwitcher mounted).
                            pullShown = false
                            pullProgress.floatValue = 0f
                        }
                    }
                }
            },
            // True while a pull runs or its release animation is still moving the list: the bar's sideways swipe
            // must not start meanwhile (two animations over the same page would fight) - like a pull does not
            // start while a swipe is settling (BarSwipeState.busy).
            busy = { pullActive[0] || pullJob[0]?.isActive == true },
        )
    }
    // While the bar swipe slides the neighbour's page in, the capture of the departing page inserts into the preview
    // maps: the neighbour's previews must not be evicted meanwhile, so the screen marks it for TabManager. The side
    // is read as a flow (it changes a few times per gesture; the offset itself never leaves the draw phase).
    val currentNeighbours by androidx.compose.runtime.rememberUpdatedState(barNeighboursState)
    LaunchedEffect(swipe) {
        try {
            snapshotFlow {
                val side = swipe.shownSide(currentTabId)
                val neighbours = currentNeighbours.value
                when (side) {
                    0 -> null
                    -1 -> neighbours.second?.id // dragged left: the next tab slides in from the right
                    else -> neighbours.first?.id
                }
            }.collect { manager.protectedPreviewId = it }
        } finally {
            manager.protectedPreviewId = null
        }
    }
    LaunchedEffect(overlay) { if (overlay == Overlay.None) { fromPull = false; bookmarksFolder = null } }
    // Surfaces that show private tabs over a normal tab keep the window FLAG_SECURE (with "Hide private tabs in
    // Recents"): the tab switcher and its pull-in copy, the palette (it lists private tabs), a private neighbour's page
    // sliding in with the bar. Turning it off waits for the exit animations, which still show the private content.
    val currentWorkspacePrivate by remember { androidx.compose.runtime.derivedStateOf { workspaceTabs.any { it.isPrivate } } }
    val stripShownNow by androidx.compose.runtime.rememberUpdatedState(stripPlacement != StripPlacement.NONE)
    val currentPalettePrivate by remember { androidx.compose.runtime.derivedStateOf { tabs.any { it.isPrivate && it.id !in lockedPrivateIds } } }
    LaunchedEffect(manager, swipe) {
        try {
            snapshotFlow {
                val side = swipe.shownSide(currentTabId)
                val neighbours = currentNeighbours.value
                com.voluene.monobrowser.browser.PrivateLock.surfaceShowsPrivate(
                    switcherOpen = overlay == Overlay.Tabs || pullShown || sidebar.visible, switcherListsPrivate = currentWorkspacePrivate,
                    paletteOpen = overlay == Overlay.Palette, paletteListsPrivate = currentPalettePrivate,
                    stripShown = stripShownNow, stripListsPrivate = currentWorkspacePrivate,
                    swipeNeighbourPrivate = when (side) {
                        0 -> false
                        -1 -> neighbours.second?.isPrivate == true
                        else -> neighbours.first?.isPrivate == true
                    },
                )
            }.collectLatest { shown ->
                if (!shown) kotlinx.coroutines.delay(PRIVATE_SURFACE_TAIL_MS)
                manager.setPrivateSurface(shown)
            }
        } finally {
            manager.setPrivateSurface(false)
        }
    }
    // Moving the bar rebuilds its gesture handler: a pull cut off without a release must not leave the list copy up.
    LaunchedEffect(toolbarTop) { pullJob[0]?.cancel(); pullActive[0] = false; pullShown = false; pullProgress.floatValue = 0f }
    val startIcons = remember(settings.showFavicons, settings.faviconsGrayscale) {
        StartIcons(manager.favicons, settings.showFavicons, settings.faviconsGrayscale)
    }
    // --- Tab bar of wide windows (strip on top / list at the side) ---
    var confirmClosePinnedId by remember { mutableStateOf<Long?>(null) }
    var tabMenuFor by remember { mutableStateOf<Pair<Long, com.voluene.monobrowser.ui.common.PointerAnchor>?>(null) }
    var workspaceMenuAt by remember { mutableStateOf<com.voluene.monobrowser.ui.common.PointerAnchor?>(null) }
    fun closeWithUndo(t: com.voluene.monobrowser.browser.Tab) {
        val title = t.title.ifBlank { UrlUtils.shortUrlLabel(t.url) }
        manager.closeTab(t.id)
        if (!t.isPrivate && UrlUtils.isHttpUrl(t.url)) {
            manager.showMessage(context.getString(R.string.tabs_closed, title), context.getString(R.string.tabs_undo)) { manager.undoCloseTab() }
        }
    }
    val untitledLabel = stringResource(R.string.tab_untitled)
    val currentWorkspace = workspaces.firstOrNull { it.id == currentWorkspaceId }
    val stripModel = if (stripPlacement != StripPlacement.NONE) {
        val wsIcon = currentWorkspace?.icon.orEmpty().ifEmpty { "•" }
        val wsName = workspaceNames[currentWorkspaceId].orEmpty()
        val shownSplit = splitPair.takeIf { splitActive }
        remember(workspaceTabs, lockedPrivateIds, activeId, shownSplit, audibleTabs, wsIcon, wsName, startIcons, untitledLabel, settings.tabSideCollapsed) {
            com.voluene.monobrowser.ui.tabs.TabStripModel(
                // Locked private tabs show nothing of their page (no title, address or icon).
                tabs = workspaceTabs.map { if (it.id in lockedPrivateIds) it.copy(title = "", url = "") else it },
                activeId = activeId,
                split = shownSplit,
                audible = audibleTabs,
                workspaceIcon = wsIcon,
                workspaceName = wsName,
                icons = startIcons,
                lockedIds = lockedPrivateIds,
                untitled = untitledLabel,
                collapsed = settings.tabSideCollapsed,
            )
        }
    } else null
    val stripCalls = remember(manager) {
        com.voluene.monobrowser.ui.tabs.TabStripCalls(
            onSwitch = { manager.switchTo(it) },
            onClose = { closeWithUndo(it) },
            onMiddleClose = { if (it.pinned) confirmClosePinnedId = it.id else closeWithUndo(it) },
            onNewTab = { manager.openNewTab() },
            onNewPrivateTab = { manager.openNewTab(isPrivate = true) },
            onMoveTab = manager::moveTab,
            onToggleMute = { manager.setMuted(it.id, !it.muted) },
            onTabMenu = { t, anchor -> tabMenuFor = t.id to anchor },
            onWorkspace = { workspaceMenuAt = it },
            onToggleCollapsed = { manager.updateSettings { it.copy(tabSideCollapsed = !it.tabSideCollapsed) } },
            onDropOnTab = { id, text -> manager.navigate(id, text) },
            onDropNew = { text -> manager.openDropped(text) },
        )
    }
    // --- Bar gestures: the sidebar, the new-tab sheet and the instant actions ---
    val sidebarWidthDp = SidebarMath.widthDp(configuration.screenWidthDp.toFloat())
    val sidebarWidthPx = with(androidx.compose.ui.platform.LocalDensity.current) { sidebarWidthDp.dp.toPx() }
    val currentSidebarWidth by androidx.compose.runtime.rememberUpdatedState(sidebarWidthPx)
    val sidebarDrag = remember(sidebar) { sidebar.dragTarget { currentSidebarWidth } }
    val pullDistanceNow by androidx.compose.runtime.rememberUpdatedState(pullDistance)
    val newTabDrag = remember(newTabPull, manager) {
        newTabPull.target(distance = { pullDistanceNow }) {
            // The tab is created now; the sheet stays until it is the shown one (it looks the same), then goes.
            val before = currentTabId
            val opened = manager.withoutLeaveCapture { manager.openNewTab() }
            // The blank tab in front may have been reused: then there is nothing to wait for.
            if (opened != before) kotlinx.coroutines.withTimeoutOrNull(NEW_TAB_WAIT_MS) { snapshotFlow { currentTabId }.first { it != before } }
            androidx.compose.runtime.withFrameNanos { }
        }
    }
    // The bar's handler is rebuilt with the position / style: a pull cut off without a release must not stay up.
    LaunchedEffect(toolbarTop, floatingBar) { newTabPull.reset(); sidebar.close() }
    androidx.compose.runtime.SideEffect {
        manager.floatingBar = floatingBar
        manager.floatingBarAtTop = toolbarTop
    }
    val pageReserveState = manager.pageReserve.collectAsState()
    // A page too short to scroll reports no scroll: looked at once it has loaded (and laid out).
    LaunchedEffect(activeId, tab.isLoading, floatingBar, toolbarTop, webViewGeneration, webViewsReady) {
        if (!floatingBar || tab.isLoading) return@LaunchedEffect
        kotlinx.coroutines.delay(150)
        manager.refreshPageReserve()
        kotlinx.coroutines.delay(800)
        manager.refreshPageReserve()
    }
    var drawerUndo by remember { mutableStateOf<DrawerUndo?>(null) }
    LaunchedEffect(drawerUndo) { if (drawerUndo != null) { kotlinx.coroutines.delay(DRAWER_UNDO_MS); drawerUndo = null } }
    val barChrome = remember { mutableStateOf<BarChrome?>(null) }
    // Kept between recompositions: the sidebar's rows are only redone when something in it changes.
    val drawerModel = if (sidebar.visible) {
        val drawerSplit = splitPair?.takeIf { splitFits }
        val canReopen = recentlyClosed.value.isNotEmpty()
        remember(workspaceTabs, activeId, lockedPrivateIds, audibleTabs, workspaceState, startIcons, drawerSplit, canReopen, settings.tabSidebarStyle) {
            com.voluene.monobrowser.ui.tabs.DrawerModel(
                // Locked private tabs show nothing of their page, like in the tab switcher.
                tabs = workspaceTabs.map { if (it.id in lockedPrivateIds) it.copy(title = "", url = "") else it },
                activeId = activeId, lockedIds = lockedPrivateIds, audible = audibleTabs, workspaces = workspaceState, icons = startIcons,
                canReopen = canReopen, split = drawerSplit, style = settings.tabSidebarStyle,
            )
        }
    } else null
    // A tab closed from the sidebar: the undo strip is in the sidebar (the screen's message bar is behind it).
    fun closeFromDrawer(t: com.voluene.monobrowser.browser.Tab) {
        val title = t.title.ifBlank { UrlUtils.shortUrlLabel(t.url) }
        manager.closeTab(t.id)
        if (!t.isPrivate && UrlUtils.isHttpUrl(t.url)) drawerUndo = DrawerUndo(title)
    }
    val drawerCalls = remember(manager) {
        com.voluene.monobrowser.ui.tabs.DrawerCalls(
            onSwitch = { manager.switchTo(it); sidebar.close() },
            // A pinned tab asks first, like in the tab switcher.
            onClose = { t -> if (t.pinned) confirmClosePinnedId = t.id else closeFromDrawer(t) },
            onUndo = { manager.undoCloseTab(); drawerUndo = null },
            onNewTab = { sidebar.close(); manager.openNewTab() },
            onNewPrivateTab = { sidebar.close(); manager.openNewTab(isPrivate = true) },
            onMoveTab = manager::moveTab,
            onTabMenu = { t, anchor -> tabMenuFor = t.id to anchor },
            onToggleMute = { manager.setMuted(it.id, !it.muted) },
            onSwitchWorkspace = manager::switchWorkspace,
            onCreateWorkspace = { name, icon -> manager.createWorkspace(name, icon) },
            onEditWorkspace = { id, name, icon -> manager.updateWorkspace(id, name, icon) },
            onMoveWorkspace = manager::moveWorkspace,
            onDeleteWorkspace = manager::deleteWorkspace,
            onReopen = { sidebar.close(); manager.reopenClosedTab() },
            onCloseAll = { manager.closeAllTabs(); drawerUndo = null },
            blockedCount = { t -> blockedCounts.value[t.id] ?: t.blockedCount },
            onSetStyle = { style -> manager.updateSettings { it.copy(tabSidebarStyle = style) } },
            onArchive = { sidebar.close(); overlay = Overlay.Archive },
        )
    }
    // A swipe whose action runs when the finger is lifted (and every swipe of a split view's shared bar).
    val runGesture: (BarGesture, GestureAction) -> Unit = { gesture, action ->
        when (action) {
            GestureAction.NONE -> Unit
            // The page as it is now, before the sidebar covers it (its card shows it).
            GestureAction.TAB_SIDEBAR -> manager.captureThumbnail(currentTabId) { sidebar.openNow() }
            GestureAction.NEW_TAB -> manager.openNewTab()
            // Nothing slides here, so the page being left is still in place and gets its preview.
            GestureAction.PREVIOUS_USED_TAB -> { manager.switchToPreviousUsed() }
            GestureAction.NEIGHBOUR_TABS -> manager.switchRelative(if (gesture == BarGesture.SWIPE_RIGHT) -1 else 1)
            GestureAction.TAB_GRID -> manager.captureThumbnail(currentTabId) { overlay = Overlay.Tabs }
            GestureAction.BACK -> manager.goBack(currentTabId)
            GestureAction.FORWARD -> manager.goForward(currentTabId)
            GestureAction.RELOAD -> manager.reload(currentTabId)
            GestureAction.CLOSE_TAB -> workspaceTabs.firstOrNull { it.id == currentTabId }?.let { closeWithUndo(it) }
        }
    }
    // A sideways swipe that slides to a tab: the neighbour in the workspace, or the tab used before.
    val swipeToTab: (Int) -> Unit = { delta ->
        val gesture = if (delta < 0) BarGesture.SWIPE_RIGHT else BarGesture.SWIPE_LEFT
        manager.withoutLeaveCapture {
            when (BarGestureLogic.sideTarget(bindings.getValue(gesture), gesture)) {
                BarGestureLogic.SideTarget.USED_BEFORE -> manager.switchToPreviousUsed()
                else -> manager.switchRelative(delta)
            }
        }
    }
    // The background is decoded once (the store keeps it); the start page only gets it for normal tabs.
    val backgroundWanted = startNeedsData && settings.startBackground > 0
    val backgroundBitmap by produceState<androidx.compose.ui.graphics.ImageBitmap?>(manager.startBackground.peek(settings.startBackground), backgroundWanted, settings.startBackground) {
        value = if (backgroundWanted) withContext(Dispatchers.IO) { manager.startBackground.load(settings.startBackground) } else value
    }
    val startBackgroundImage = remember(backgroundBitmap, settings.startBackground, settings.startBackgroundDim, settings.startBackgroundGrayscale) {
        backgroundBitmap?.takeIf { settings.startBackground > 0 }?.let {
            StartBackgroundImage(it, StartBackground.overlayAlpha(settings.startBackgroundDim), settings.startBackgroundGrayscale)
        }
    }
    // Bottom bar: the start page's picture reaches under the status bar (the page keeps its own top padding).
    // With the top bar the status strip belongs to the bar, so the picture stays below it.
    // Wide landscape: the start page has its own header row (search, tabs, menu), so no address bar is drawn above or
    // below it (two search bars at once). It is not composed at all (not just slid away): no hidden focus stops, and
    // the page area changes size once, when this flips (opening a page / a blank tab), never per frame.
    val startOwnsBar = startFits && showStart && webViewProblem == null && !pip && !splitActive
    // The page reaches under the status bar: with the bar at the bottom (picture) or when there is no bar at all.
    val pictureUnderStatusBar = showStart && !toolbarTop && !tab.isPrivate && startBackgroundImage != null && !pip && !splitActive
    val startUnderStatusBar = pictureUnderStatusBar || startOwnsBar
    // Hidden from the menu ("Hide bar"): "Always show the bar" gives way until the user brings it back.
    val barVisible = !barHidden || overlay != Overlay.None || showStart || (settings.alwaysShowBar && !barHiddenByUser)
    // The same for the tab the "new tab" swipe is about to open (a blank, normal one): its sheet must look like it.
    val newStartOwnsBar = startFits && webViewProblem == null && !pip && !splitActive
    val newPictureUnderStatusBar = !toolbarTop && startBackgroundImage != null && !pip && !splitActive
    val newUnderStatusBar = newPictureUnderStatusBar || newStartOwnsBar
    val headerNeeded = startOwnsBar || (newTabPull.shown && newStartOwnsBar)
    // --- The floating bar lies over the page: what the page gives it back, and when ---
    val buttonsNavigation = navigationMode == com.voluene.monobrowser.ui.common.NavigationMode.BUTTONS
    val imeInsets = WindowInsets.ime
    val pillStaticBelow = pillBottomStaticInsets()
    val navInsets = WindowInsets.navigationBars
    val densityNow = androidx.compose.ui.platform.LocalDensity.current
    val startPillPadding = remember(toolbarTop, buttonsNavigation, imeInsets, pillStaticBelow, navInsets, densityNow) {
        PillBarPaddingValues(toolbarTop, buttonsNavigation, imeInsets, pillStaticBelow, navInsets, densityNow)
    }
    fun startBarPadding(on: Boolean): PaddingValues = if (on) startPillPadding else PaddingValues()
    // A web page is resized (once) only at the edge the bar is on, or with the keyboard up (the field just above it).
    // Read strictly in the layout phase so IME animation frames and pageReserve toggles do not recompose BrowserScreen.
    val stripColors = manager.stripColors.collectAsState()
    fun Modifier.webReserve(blank: Boolean, tabId: Long): Modifier = webReservePadding(
        enabled = floatingBar && barVisible && !pip && !blank,
        toolbarTop = toolbarTop,
        buttonsNavigation = buttonsNavigation,
        pageReserve = { pageReserveState.value },
        ime = imeInsets,
        below = pillStaticBelow,
        nav = navInsets,
        stripColor = { stripColors.value[tabId]?.let { Color(it) } ?: scheme.background },
    )
    // The page area's vertical insets (the same for the sheet of a new tab, so nothing jumps when it becomes the page).
    // Two fixed windowInsetsPadding slots keep status/navigation insets updating cleanly when ownsBar flips without
    // having to tear down and recreate WebViewHost via key(startOwnsBar).
    @Composable
    fun pageInsets(ownsBar: Boolean, picture: Boolean): Modifier {
        val wantStatus = if (floatingBar && !ownsBar) (!toolbarTop && !picture) else (!toolbarTop && !ownsBar && !picture)
        val wantNav = if (floatingBar && !ownsBar) buttonsNavigation else (toolbarTop || ownsBar)
        return Modifier
            .windowInsetsPadding(if (wantStatus) WindowInsets.statusBars else ZERO_INSETS)
            .windowInsetsPadding(if (wantNav) WindowInsets.navigationBars else ZERO_INSETS)
    }
    // Two-pane start page: what its header row, quick settings and statistics call (same paths as the bar / Settings).
    val startHeader = remember(headerNeeded, workspaceTabCount, manager) {
        if (headerNeeded) StartHeader(
            tabCount = workspaceTabCount,
            onTabs = { manager.captureThumbnail(currentTabId) { overlay = Overlay.Tabs } },
            onNewTab = { manager.openNewTab() },
            onMenu = { overlay = Overlay.Menu },
        ) else null
    }
    val startQuick = remember(headerNeeded, settings.adblockEnabled, settings.httpsOnly, settings.themeMode, settings.themeId, settings.customTheme, manager) {
        if (headerNeeded) StartQuick(
            adblock = settings.adblockEnabled,
            onAdblock = { v -> manager.updateSettings { it.copy(adblockEnabled = v) } },
            httpsOnly = settings.httpsOnly,
            onHttpsOnly = { v -> manager.updateSettings { it.copy(httpsOnly = v) } },
            themeMode = settings.themeMode,
            // A fixed colour theme (preset / custom) looks the same in every mode: the button would do nothing.
            themeModeApplies = com.voluene.monobrowser.settings.Themes.usesPalette(settings.themeId, settings.customTheme),
            onTheme = {
                manager.updateSettings {
                    it.copy(themeMode = when (it.themeMode) { ThemeMode.SYSTEM -> ThemeMode.LIGHT; ThemeMode.LIGHT -> ThemeMode.DARK; ThemeMode.DARK -> ThemeMode.SYSTEM })
                }
            },
            onPrivateTab = { manager.openNewTab(isPrivate = true) },
            onSettings = { overlay = Overlay.Settings },
        ) else null
    }
    // Statistics of the two-pane start page: isolated in StartPageStatsHost so periodic refreshes do not recompose BrowserScreen.
    val statsWanted = startOwnsBar && !tab.isPrivate && overlay == Overlay.None && !onboardingShown
    val barBg = if (tab.isPrivate) scheme.onBackground else scheme.background
    // The page's own colour (start page: the theme's), as TabManager.applyPageTheme paints the WebView before its first frame.
    val pageGutter = when {
        showStart -> barBg
        PageThemes.isDark(settings.pageThemeMode, systemDark, siteOverride) -> Color.Black
        else -> Color.White
    }
    // Another page theme repaints the page: read its colour again for the strip beside the floating bar.
    LaunchedEffect(pageGutter, settings.darkenPages) {
        kotlinx.coroutines.delay(500)
        manager.samplePageStrip()
    }
    // The status strip above a top bar: the bar's colour while the bar is there, the page's once the bar has slid away (a
    // bar-coloured band above a page of another colour looked like a stray stripe). Scoped below so backdrop updates do not recompose BrowserScreen.
    val backdrop = manager.pageBackdrop.collectAsState()
    StatusBarIconsEffect(
        backdrop = backdrop,
        pip = pip,
        overlayOpen = overlay != Overlay.None,
        startUnderStatusBar = startUnderStatusBar,
        toolbarTop = toolbarTop,
        barVisible = barVisible,
        schemeBg = scheme.background,
        barBg = barBg,
        pageGutter = pageGutter,
    )
    val gapPx = with(androidx.compose.ui.platform.LocalDensity.current) { SWIPE_GAP.toPx() }

    // A pane (or the window) gives the focus to the pane of [t] before something acts on it.
    fun focusPane(t: com.voluene.monobrowser.browser.Tab) {
        if (t.id != activeId) manager.focusPane(t.id)
    }
    // The start page of a blank tab: in the window ([pane] false), in one pane of a split view, or on the sheet of the
    // "new tab" swipe ([preview]: laid out like the tab to come, and takes nothing).
    val startPage: @Composable (com.voluene.monobrowser.browser.Tab, Boolean, Boolean) -> Unit = { t, pane, preview ->
        val ownsBar = if (preview) newStartOwnsBar else startOwnsBar
        val showStats = ownsBar && !pane && !t.isPrivate
        val stats = if (showStats) rememberLiveStartStats(manager, if (preview) !t.isPrivate else statsWanted) else null
        val startBookmarks = if (settings.showStartBookmarks) {
            val b = bookmarks.value
            remember(b) { StartBookmarks(BookmarkOps.startContent(b), b.bookmarks.isNotEmpty() || b.folders.isNotEmpty()) }
        } else null
        StartPage(
            isPrivate = t.isPrivate,
            topSites = topSites,
            showTopSites = settings.showTopSites,
            recentlyClosed = if (t.isPrivate) emptyList() else recentlyClosed.value,
            readingList = if (t.isPrivate) emptyList() else readingItems.value,
            onOpenSaved = ::openSaved,
            onShowReadingList = { overlay = Overlay.ReadingList },
            onSearch = { focusPane(t); overlay = Overlay.Palette },
            onOpen = { manager.navigate(t.id, it) },
            onSiteOptions = { siteOptions = it },
            bookmarks = startBookmarks,
            onBookmarkOptions = { startBookmarkOptions = it },
            onFolderOptions = { startFolderOptions = it },
            onOpenFolder = { bookmarksFolder = it.id; overlay = Overlay.Bookmarks },
            onPickBookmarks = { overlay = Overlay.StartPicker },
            icons = startIcons,
            background = startBackgroundImage,
            underStatusBar = (if (preview) newUnderStatusBar else startUnderStatusBar) && !pane,
            onReopen = { manager.reopenClosedIn(t.id, it) },
            twoPane = ownsBar && !pane,
            header = startHeader,
            quick = startQuick.takeIf { !t.isPrivate },
            stats = stats,
            pane = pane,
            // A link or text dropped on the start page loads in this tab (text that is not an address is searched).
            modifier = if (preview) Modifier else Modifier.urlDropOn { text -> focusPane(t); manager.navigate(t.id, text) },
            barPadding = startBarPadding(floatingBar && !ownsBar && !pip),
        )
    }
    // One pane of the split view: its bar (top or bottom, as the toolbar setting says), its page and, in the focused one,
    // the window's banner, message and find bar.
    val splitPane: @Composable (com.voluene.monobrowser.browser.Tab, SplitSide) -> Unit = { t, side ->
        val focused = t.id == activeId
        val paneBg = if (t.isPrivate) scheme.onBackground else scheme.background
        val outer = if (side == SplitSide.LEFT) androidx.compose.foundation.layout.WindowInsetsSides.Start else androidx.compose.foundation.layout.WindowInsetsSides.End
        val paneShowsStart = t.showsStartPage()
        val paneGutter = when {
            paneShowsStart -> paneBg
            pagePreviews.pageDark(t) -> Color.Black
            else -> Color.White
        }
        val currentPaneTab by androidx.compose.runtime.rememberUpdatedState(t)
        val calls = remember(t.id, manager) {
            PaneCalls(
                onFocus = { focusPane(currentPaneTab) },
                onOpenPalette = { focusPane(currentPaneTab); overlay = Overlay.Palette },
                onAddressLongPress = { focusPane(currentPaneTab); addressMenuOpen = true },
                onSiteInfo = { focusPane(currentPaneTab); siteInfo = manager.siteInfo(t.id) },
                onHistory = { forward -> focusPane(currentPaneTab); historySteps = manager.navigationHistory(t.id, forward).takeIf { it.isNotEmpty() } },
                onBack = { focusPane(currentPaneTab); manager.goBack(t.id) },
                onForward = { focusPane(currentPaneTab); manager.goForward(t.id) },
                onReloadOrStop = { focusPane(currentPaneTab); if (currentPaneTab.isLoading) manager.stop(t.id) else manager.reload(t.id) },
                onClosePane = { manager.closePane(t.id) },
                onReader = { focusPane(currentPaneTab); openReader(t.id) },
            )
        }
        val currentShownIds by androidx.compose.runtime.rememberUpdatedState(shownIds)
        val shared = remember(side, workspaceTabCount, manager) {
            if (side == SplitSide.RIGHT) PaneShared(
                tabCount = workspaceTabCount,
                onTabs = {
                    // Both pages as they are now (the grid shows them); the grid opens when the focused one is copied.
                    val focusedId = currentTabId
                    currentShownIds.filter { it != focusedId }.forEach { manager.captureThumbnail(it) }
                    manager.captureThumbnail(focusedId) { overlay = Overlay.Tabs }
                },
                onNewTab = { manager.openNewTab() },
                onMenu = { overlay = Overlay.Menu },
                onSwap = manager::swapSplit,
            ) else null
        }
        val bar: @Composable () -> Unit = {
            Box(Modifier.urlDropOn { text -> focusPane(t); manager.navigate(t.id, text) }) {
            PaneBar(
                tab = t, focused = focused, toolbarTop = toolbarTop, shared = shared, fullAddress = settings.showFullAddress,
                insets = (if (toolbarTop) Modifier else Modifier.navigationBarsPadding().imePadding())
                    .windowInsetsPadding(WindowInsets.sideSafe.only(outer)),
                progress = { loadProgress.value[t.id] ?: t.progress },
                blockedCount = { x -> blockedCounts.value[x.id] ?: 0 },
                calls = calls,
            )
            }
        }
        Column(Modifier.fillMaxSize()) {
            // The status strip belongs to the bar above the page, in the bar's colour.
            if (toolbarTop) Box(Modifier.fillMaxWidth().windowInsetsTopHeight(topInsets).background(paneBg))
            // The floating bar is one pill over both panes (drawn by the screen), not one per pane.
            if (toolbarTop && !floatingBar) bar()
            // The floating pill over the panes: banners, messages and the find bar on its side keep clear of it.
            val barReserve = androidx.compose.animation.core.animateDpAsState(
                if (floatingBar && barVisible) FloatingBar.RESERVE_DP.dp else 0.dp, label = "barReserve",
            )
            val clearBottom = if (!floatingBar) Modifier else Modifier.windowInsetsPadding(
                if (toolbarTop) WindowInsets.navigationBars.union(WindowInsets.ime).only(WindowInsetsSides.Bottom) else pillBottomInsets(),
            )
            Box(
                Modifier.weight(1f).fillMaxWidth()
                    .then(if (!toolbarTop) Modifier.statusBarsPadding() else if (!floatingBar) Modifier.navigationBarsPadding() else Modifier)
                    .then(if (floatingBar && buttonsNavigation) Modifier.navigationBarsPadding() else Modifier)
                    .then(if (floatingBar) Modifier.imePadding() else Modifier)
                    .background(paneGutter).windowInsetsPadding(WindowInsets.sideSafe.only(outer))
                    // A press anywhere in the pane (also on a start page) focuses it; a web page does the same itself.
                    .focusOnPress { focusPane(t) },
            ) {
                androidx.compose.runtime.key(t.id, webViewGeneration) {
                    WebViewHost(
                        webView = if (webViewsReady) manager.webViewFor(t.id) else null,
                        onRefresh = { manager.reload(t.id) },
                        lineAtBottom = !toolbarTop,
                        modifier = Modifier.webReserve(paneShowsStart, t.id),
                    )
                }
                val problem = webViewProblem
                if (problem != null) {
                    WebViewMissingPane(problem.detail, problem.missing, onRetry = manager::retryWebView)
                } else if (t.pageGone != com.voluene.monobrowser.browser.PageGone.NONE) {
                    PageGonePane(t.pageGone, onReload = { manager.reload(t.id) })
                }
                if (paneShowsStart && problem == null) startPage(t, true, false)
                if (focused) {
                    if (com.voluene.monobrowser.BuildConfig.UPDATE_CHECKS && webViewsReady) {
                        UpdateBanner(
                            updater = manager.updater,
                            onOpenUrl = { manager.newTab(url = it) },
                            modifier = Modifier.align(if (toolbarTop) Alignment.BottomCenter else Alignment.TopCenter)
                                .then(if (toolbarTop) clearBottom else Modifier).padding(8.dp).widthIn(max = 480.dp),
                        )
                    }
                    CobrowseChip(manager, Modifier.align(if (toolbarTop) Alignment.BottomStart else Alignment.TopStart).then(if (toolbarTop) clearBottom else Modifier).padding(8.dp).widthIn(max = 420.dp))
                    AnimatedMessageBar(
                        message, onDismiss = manager::dismissMessage, fromTop = toolbarTop,
                        modifier = Modifier.align(if (toolbarTop) Alignment.TopCenter else Alignment.BottomCenter)
                            .then(if (toolbarTop) Modifier else if (floatingBar) clearBottom else Modifier.imePadding())
                            .then(if (floatingBar) Modifier.edgeReserve(top = toolbarTop) { barReserve.value } else Modifier)
                            .padding(8.dp).widthIn(max = 520.dp),
                    )
                    AnimatedFindBar(
                        state = find,
                        onQuery = manager::findQuery,
                        onNext = manager::findNext,
                        onClose = manager::closeFind,
                        modifier = Modifier.align(Alignment.BottomStart)
                            .then(if (floatingBar) clearBottom else if (toolbarTop) Modifier.imePadding() else Modifier)
                            .then(if (floatingBar && !toolbarTop) Modifier.edgeReserve(top = false) { barReserve.value } else Modifier)
                            .padding(8.dp).widthIn(max = 360.dp),
                    )
                }
            }
            if (!toolbarTop && !floatingBar) bar()
        }
    }
    val activeBar: @Composable (Boolean) -> Unit = { shared ->
        CollapsingBar(visible = barVisible, fromTop = toolbarTop, overlay = floatingBar) {
            AddressBar(
                // The bar takes a dropped link or text (loads in this tab): where it takes touches, not the floating
                // bar's whole zero-height slot.
                areaModifier = Modifier.urlDropOn { text -> manager.navigate(tab.id, text) },
                tab = tab,
                tabCount = workspaceTabCount,
                toolbarTop = toolbarTop,
                onOpenPalette = { overlay = Overlay.Palette },
                onAddressLongPress = { addressMenuOpen = true },
                onSiteInfo = { siteInfo = manager.siteInfo(tab.id) },
                onHistory = { forward -> historySteps = manager.navigationHistory(tab.id, forward).takeIf { it.isNotEmpty() } },
                fullAddress = settings.showFullAddress,
                loadProgress = { t -> loadProgress.value[t.id] ?: t.progress },
                neighbourBookmarked = { t -> UrlUtils.isHttpUrl(t.url) && t.url in bookmarkedUrls.value },
                onReader = { openReader() },
                blockedCount = { t -> blockedCounts.value[t.id] ?: 0 },
                onBack = { manager.goBack(tab.id) },
                onForward = { manager.goForward(tab.id) },
                onReloadOrStop = { if (tab.isLoading) manager.stop(tab.id) else manager.reload(tab.id) },
                onMenu = { overlay = Overlay.Menu },
                // Copy the page as it is right now (one GPU frame), then show the grid.
                onTabs = { manager.captureThumbnail(tab.id) { overlay = Overlay.Tabs } },
                onNewTab = { manager.openNewTab() },
                // The page is slid away when the switch happens: the tab being left keeps the thumbnail taken
                // when the swipe began (see onSwipeStart) instead of copying the neighbour from the screen.
                onSwipeTab = swipeToTab,
                onShowTabs = if (settings.swipeOpensTabs) ({ manager.captureThumbnail(tab.id) { sidebar.openNow() } }) else null,
                onSwipeNewTab = { manager.withoutLeaveCapture { manager.openNewTab() } },
                swipe = swipe,
                // A finger on the bar may start a swipe: the page that will slide away is copied while it is in place.
                onBarTouch = { manager.captureThumbnail(tab.id) },
                tabsPull = tabsPull,
                bindings = bindings,
                sidebarDrag = sidebarDrag,
                sidebarWidth = sidebarWidthPx,
                newTabDrag = newTabDrag,
                onGesture = runGesture,
                // A split view's shared bar has no page of its own to slide: the sliding swipes become plain actions.
                slide = !shared,
                floating = floatingBar,
                // Only while the bar is there and nothing covers it: elsewhere the system's back gesture is not ours to take.
                excludeSystemGestures = navigationMode == com.voluene.monobrowser.ui.common.NavigationMode.GESTURES && barVisible &&
                    !somethingOpen() && !sidebar.visible && !pip && fullScreen == null && !onboardingShown && !(privateLocked && visiblePrivate),
                chromeOut = barChrome,
                previousTab = barNeighboursState.value.first,
                nextTab = barNeighboursState.value.second,
                items = shownBarItems,
                bookmarked = bookmarked,
                onBookmarks = { overlay = Overlay.Bookmarks },
                onToggleBookmark = { manager.toggleBookmark(tab.id) },
                onShare = ::shareLink,
            )
        }
    }
    val splitContent: @Composable () -> Unit = content@{
        val pair = splitPair ?: return@content
        val left = splitLeft ?: return@content
        val right = splitRight ?: return@content
        SplitBrowserLayout(
            pair = pair, onRatio = manager::setSplitRatio, modifier = Modifier.fillMaxSize(), onLeftWidth = { splitLeftPx = it },
            left = { splitPane(left, SplitSide.LEFT) },
            right = { splitPane(right, SplitSide.RIGHT) },
        )
    }

    // Top sheets hang from the focused pane of a split, not from the window's edge (the left pane's end is by the divider).
    val sheetPane = if (splitActive && splitLeftPx > 0) {
        val leftDp = (splitLeftPx / androidx.compose.ui.platform.LocalDensity.current.density).toInt()
        // A side tab list takes the window's start edge: the panes (and their sheets) begin after it.
        val sideDp = if (stripPlacement == StripPlacement.SIDE) com.voluene.monobrowser.ui.tabs.TabStripLogic.sideWidthDp(settings.tabSideCollapsed) else 0
        if (activeId == splitLeft!!.id) com.voluene.monobrowser.ui.common.SheetPane(sideDp, (configuration.screenWidthDp - sideDp - leftDp).coerceAtLeast(0))
        else com.voluene.monobrowser.ui.common.SheetPane(sideDp + leftDp + 1, 0)
    } else com.voluene.monobrowser.ui.common.SheetPane()
    androidx.compose.runtime.CompositionLocalProvider(com.voluene.monobrowser.ui.common.LocalSheetPane provides sheetPane) {
    Box(Modifier.fillMaxSize().background(scheme.background)) {
        // The tab whose media plays (or is paused, to be resumed from the notification) while another tab is shown
        // stays in the window, invisible under everything: a WebView taken out of the window counts as hidden for
        // Chromium, which then stops the playback.
        ParkedMediaHost(manager, shownIds, floatingId, pip)
        // Keyed by the toolbar position / layout mode: switching them live rebuilds the page area so the WebView never
        // keeps a stale size/offset. startFits (not startOwnsBar) stays in the key so wide <-> narrow resizes rebuild
        // cleanly without tearing down WebViewHost on every StartPage <-> page navigation on tablets/landscape.
        androidx.compose.runtime.key(stripPlacement) { com.voluene.monobrowser.ui.tabs.TabBarChrome(stripPlacement, stripModel, stripCalls) {
        Box(Modifier.fillMaxSize()) {
        androidx.compose.runtime.key(toolbarTop, startFits, splitActive, floatingBar) { if (splitActive) Box(Modifier.fillMaxSize()) {
            splitContent()
            if (floatingBar) {
                // One pill for both panes, over the focused pane's tab: it floats at the window's edge.
                Box(Modifier.align(if (toolbarTop) Alignment.TopCenter else Alignment.BottomCenter).then(if (toolbarTop) Modifier.statusBarsPadding() else Modifier)) { activeBar(true) }
            }
        } else Column(Modifier.fillMaxSize()) {
            val bar: @Composable () -> Unit = { activeBar(false) }
            if (toolbarTop && !pip && !startOwnsBar) {
                // The status strip is part of the bar's sliding layer: it slides away with the bar, and the
                // neighbour's strip slides in beside it in the neighbour's colour - while the bars swap, nothing
                // stays in the colour of the tab that is leaving.
                // Both strips share ONE slot of this column (stacked in a Box): a second column child would push the
                // bar and the page down by the status-bar height for as long as the swipe lasts.
                // Above the bar, which slides up under it when it hides (see CollapsingBar).
                Box(Modifier.fillMaxWidth().windowInsetsTopHeight(topInsets).zIndex(2f)) {
                    TopStatusStripFill(
                        backdrop = backdrop,
                        barVisible = barVisible,
                        startUnderStatusBar = startUnderStatusBar,
                        barBg = barBg,
                        pageGutter = pageGutter,
                        translationX = { swipe.shownOffset(tab.id) },
                    )
                    val side = swipe.shownSide(tab.id)
                    val incoming = BarSwipe.incoming(side, barNeighboursState.value.first != null, barNeighboursState.value.second != null, newTabAtEnd)
                    if (incoming != BarSwipe.Incoming.NONE) {
                        val shown = if (incoming == BarSwipe.Incoming.CARD) (if (side < 0) barNeighboursState.value.second else barNeighboursState.value.first) else null
                        Box(
                            Modifier.fillMaxSize()
                                .graphicsLayer { translationX = BarSwipe.neighbourX(swipe.shownOffset(tab.id), swipe.width, gapPx) }
                                .background(if (shown?.isPrivate == true) scheme.onBackground else scheme.background),
                        )
                    }
                }
                bar()
            }
            // The page area ends where the bar starts, so overlays aligned to its bottom sit right above the bar.
            // Landscape: the page (like Chrome without viewport-fit=cover) stays out of a display cutout and a side
            // (3-button) navigation bar, also with the bar at the bottom. The gutter takes the page's colour, not the
            // theme's, so it reads as the page's margin rather than a stripe.
            // The page's own colour (once known) also around it; a bar at the bottom leaves the status bar to the page's margin.
            val gutterDraw = Modifier.drawBehind {
                val c = if (!toolbarTop && !barVisible) (backdrop.value?.let { Color(it) } ?: pageGutter) else pageGutter
                drawRect(c)
            }
            Box(
                // The start page's own colour also under the system bars' insets (a private start page is inverted):
                // the paddings below would otherwise show the screen's colour in strips at the edges.
                Modifier.weight(1f).fillMaxWidth().then(if (showStart && !pip) gutterDraw else Modifier)
                    // startOwnsBar: no bar, so no bar to take the navigation bar's inset; the start page keeps clear of the status bar itself.
                    .then(if (pip) Modifier else pageInsets(startOwnsBar, pictureUnderStatusBar))
                    // Edge to edge the window does not shrink for the keyboard, and no docked bar does it here.
                    .then(if (floatingBar && !startOwnsBar && !pip) Modifier.imePadding() else Modifier)
                    .then(if (pip) Modifier else gutterDraw.windowInsetsPadding(WindowInsets.sideSafe)),
            ) {
                // What the floating pill covers of the page's corner: banners and the find bar on its side keep clear of it.
                // (The animated value is read while laying out: showing and hiding the bar does not recompose the page.)
                val barReserve = androidx.compose.animation.core.animateDpAsState(
                    if (floatingBar && barVisible && !startOwnsBar && !pip) FloatingBar.RESERVE_DP.dp else 0.dp, label = "barReserve",
                )
                val clearBottom = if (!floatingBar) Modifier else Modifier.windowInsetsPadding(
                    if (toolbarTop) WindowInsets.navigationBars.union(WindowInsets.ime).only(WindowInsetsSides.Bottom) else pillBottomInsets(),
                )
                // The page (and the start page) slides with the address bar; the neighbour's preview comes in beside it.
                Box(Modifier.fillMaxSize().graphicsLayer { translationX = swipe.shownOffset(tab.id) }) {
                    androidx.compose.runtime.key(webViewGeneration) { WebViewHost(
                        webView = if (webViewsReady) manager.webViewFor(tab.id) else null,
                        onRefresh = { manager.reload(tab.id) },
                        lineAtBottom = !toolbarTop,
                        modifier = (if (pipPage != null && floatingId == null) Modifier.scaledPage(pipPage) else Modifier).webReserve(showStart, tab.id),
                    ) }
                    val problem = webViewProblem
                    if (problem != null) {
                        WebViewMissingPane(problem.detail, problem.missing, onRetry = manager::retryWebView)
                    } else if (tab.pageGone != com.voluene.monobrowser.browser.PageGone.NONE) {
                        PageGonePane(tab.pageGone, onReload = { manager.reload(tab.id) })
                    }
                    if (showStart && problem == null) startPage(tab, false, false)
                    PageCoverLayer(swipe, tab, pagePreviews, manager.pageVisible)
                }
                PageNeighbour(swipe, tab.id, barNeighboursState.value.first, barNeighboursState.value.second, pagePreviews, gapPx, newTabAtEnd = newTabAtEnd)
                if (com.voluene.monobrowser.BuildConfig.UPDATE_CHECKS && webViewsReady) {
                    UpdateBanner(
                        updater = manager.updater,
                        onOpenUrl = { manager.newTab(url = it) },
                        modifier = Modifier.align(if (toolbarTop) Alignment.BottomCenter else Alignment.TopCenter)
                            .then(if (toolbarTop) clearBottom else Modifier)
                            .then(if (startUnderStatusBar) Modifier.statusBarsPadding() else Modifier).padding(8.dp).widthIn(max = 480.dp),
                    )
                }
                CobrowseChip(
                    manager,
                    Modifier.align(if (toolbarTop) Alignment.BottomStart else Alignment.TopStart)
                        .then(if (toolbarTop) clearBottom else Modifier)
                        .then(if (startUnderStatusBar) Modifier.statusBarsPadding() else Modifier).padding(8.dp).widthIn(max = 420.dp),
                )
                run {
                    AnimatedMessageBar(
                        message.takeIf { !pip }, onDismiss = manager::dismissMessage, fromTop = toolbarTop,
                        modifier = Modifier.align(if (toolbarTop) Alignment.TopCenter else Alignment.BottomCenter)
                            .then(if (toolbarTop) Modifier else if (floatingBar) clearBottom else Modifier.imePadding())
                            // A docked bottom bar slid away leaves the page down to the screen's edge: clear the navigation bar.
                            .then(if (!toolbarTop && !floatingBar && !barVisible) Modifier.navigationBarsPadding() else Modifier)
                            .then(if (floatingBar) Modifier.edgeReserve(top = toolbarTop) { barReserve.value } else Modifier)
                            // Top-aligned message with the start page under the status bar (no bar's strip above it).
                            .then(if (toolbarTop && startOwnsBar) Modifier.statusBarsPadding() else Modifier).padding(8.dp).widthIn(max = 520.dp),
                    )
                }
                // The way back to a bar hidden from the menu, at the edge the bar lives on.
                BarHandle(
                    visible = barHiddenByUser && !barVisible && !pip && !showStart && message == null, // the message (with its Show) takes the edge
                    fromTop = toolbarTop,
                    onShow = manager::showBar,
                    // With the bar gone the page reaches the screen's bottom edge: the handle stays above the navigation bar.
                    modifier = Modifier.align(if (toolbarTop) Alignment.TopCenter else Alignment.BottomCenter)
                        .then(if (toolbarTop) Modifier else if (floatingBar) clearBottom else Modifier.navigationBarsPadding().imePadding()),
                )
                AnimatedFindBar(
                    state = find,
                    onQuery = manager::findQuery,
                    onNext = manager::findNext,
                    onClose = manager::closeFind,
                    modifier = Modifier.align(Alignment.BottomStart)
                        .then(if (floatingBar) clearBottom else if (toolbarTop || startOwnsBar) Modifier.imePadding() else Modifier)
                        .then(if (floatingBar && !toolbarTop) Modifier.edgeReserve(top = false) { barReserve.value } else Modifier)
                        .padding(8.dp).widthIn(max = 360.dp),
                )
            }
            if (!toolbarTop && !pip && !startOwnsBar) bar()
        } }
        // The sheet of the "new tab" swipe: the start page of the tab that is about to open, rising with the finger.
        // Over the page area only (the tab bar of a wide window stays), laid out like the page it is about to become.
        if (!pip) NewTabPullLayer(newTabPull, toolbarTop) {
            val blank = remember { com.voluene.monobrowser.browser.Tab(id = -1L) }
            val reusesBlank = com.voluene.monobrowser.browser.NewTabPolicy.findReusable(workspaceTabs, activeId, false, settings.newTabUrl) != null
            val picture: @Composable () -> Unit = {
                BarPicture(blank, workspaceTabCount + if (reusesBlank) 0 else 1, shownBarItems, toolbarTop, floatingBar, settings.showFullAddress, barChrome.value)
            }
            Box(Modifier.fillMaxSize().background(scheme.background)) {
                Column(Modifier.fillMaxSize()) {
                    if (toolbarTop && !newStartOwnsBar) {
                        Box(Modifier.fillMaxWidth().windowInsetsTopHeight(topInsets).background(scheme.background))
                        if (!floatingBar) picture()
                    }
                    Box(
                        Modifier.weight(1f).fillMaxWidth()
                            .then(pageInsets(newStartOwnsBar, newPictureUnderStatusBar))
                            .windowInsetsPadding(WindowInsets.sideSafe),
                    ) { startPage(blank, false, true) }
                    if (!toolbarTop && !floatingBar && !newStartOwnsBar) picture()
                }
                if (floatingBar && !newStartOwnsBar) {
                    Box(Modifier.align(if (toolbarTop) Alignment.TopCenter else Alignment.BottomCenter).then(if (toolbarTop) Modifier.windowInsetsPadding(topInsets) else Modifier)) { picture() }
                }
            }
        }
        }
        } }
        // The tab sidebar: over the page and the tab bar, under the full-screen overlays (the page behind it is blurred in
        // MATERIAL). Gone in picture in picture.
        if (!pip) {
            com.voluene.monobrowser.ui.tabs.SidebarLayer(
                sidebar, sidebarWidthDp, drawerModel, drawerCalls, drawerUndo?.title,
                // Previews already in memory; none for a locked private tab (see PagePreviews above).
                preview = pagePreviews.thumbnail,
                // Refreshed every 2 s: passed as State so only individual cost/badge leaves recompose.
                costs = { com.voluene.monobrowser.ui.cost.rememberCostSnapshotState(manager, settings.pageCostEnabled) },
            )
            com.voluene.monobrowser.ui.tabs.SidebarBlurEffect(sidebar) { shownIds.mapNotNull { manager.liveWebView(it) } }
        }
        // "Remove element" mode: above the page and the bar, below every screen, sheet and menu (any of them, the tab
        // sidebar included, ends it).
        ElementPickerLayer(manager, activeId, suspended = pip || overlay != Overlay.None || somethingElseOpen())
        // Re-keyed when a private tab's UI is dismissed (see privateScopeEpoch): it goes without exit animations.
        if (!pip) androidx.compose.runtime.key(privateLayerKey) {
        // Full-screen overlays (and the menu sheet) follow the predictive back gesture.
        AnimatedContent(
            targetState = overlay,
            transitionSpec = { overlayTransition(initialState, targetState, toolbarTop, tabPicked, fromPull) },
            contentAlignment = Alignment.BottomCenter,
            label = "overlay",
        ) { shown ->
        // The menu sheet runs its own motion and predictive back (Scrim); full-screen overlays follow the gesture.
        if (shown == Overlay.Menu) CompositionLocalProvider(LocalModalScope provides this) {
            // Page zoom on wide windows: the keyboard shortcuts' own steps and store; the value is re-read after each press
            // (the per-site zoom is not observable state), and the menu stays open.
            var menuZoomPercent by remember(tab.id) { androidx.compose.runtime.mutableIntStateOf(manager.sitePageZoom(tab.id)) }
            val menuZoom = if (isWeb && window.menuZoomControl) MenuZoom(
                percent = menuZoomPercent,
                onStep = { up ->
                    manager.setSitePageZoom(tab.id, pageZoomStep(manager.sitePageZoom(tab.id), up))
                    menuZoomPercent = manager.sitePageZoom(tab.id)
                },
                onReset = {
                    manager.setSitePageZoom(tab.id, com.voluene.monobrowser.settings.SiteZoom.PAGE_ZOOM_DEFAULT)
                    menuZoomPercent = manager.sitePageZoom(tab.id)
                },
            ) else null
            BrowserMenuGrid(
                menuTiles(), menuInfo(), onDismiss = { overlay = Overlay.None }, zoom = menuZoom, onUpdateSettings = manager::updateSettings,
                anchor = if (window.sheetsAtTop(toolbarTop)) SheetAnchor.TOP_END else SheetAnchor.BOTTOM,
                // The ⋮ button sits at the end of the centred bar row (the split's right pane bar spans the window).
                endInsetDp = if (splitActive) 0 else window.barSideInsetDp,
            )
        } else if (shown != Overlay.None && shown != Overlay.Tabs) PredictiveBackContainer(
            onBack = { overlay = Overlay.None },
            // Only the overlay on screen listens; one that is animating out ignores a second back.
            enabled = shown == overlay,
        ) {
        when (shown) {
            Overlay.None, Overlay.Menu, Overlay.Tabs -> Unit
            Overlay.History -> HistoryScreen(
                history = manager.history,
                onOpen = { manager.navigate(tab.id, it); overlay = Overlay.None },
                onClose = { overlay = Overlay.None },
            )
            Overlay.Downloads -> DownloadsScreen(
                downloads = manager.downloads,
                updater = manager.updater,
                onOpenUrl = { manager.newTab(url = it); overlay = Overlay.None },
                onClose = { overlay = Overlay.None },
            )
            Overlay.Cost -> com.voluene.monobrowser.ui.cost.PageCostScreen(manager, onClose = { overlay = Overlay.None })
            Overlay.Archive -> {
                val archived by manager.archivedTabs.collectAsState()
                com.voluene.monobrowser.ui.tabs.ArchivedTabsScreen(
                    entries = archived,
                    icons = StartIcons(manager.favicons, settings.showFavicons, settings.faviconsGrayscale),
                    onRestore = { manager.restoreArchivedTab(it); overlay = Overlay.None },
                    onDelete = manager::deleteArchivedTab,
                    onDeleteAll = manager::deleteArchivedTabs,
                    onClose = { overlay = Overlay.None },
                )
            }
            Overlay.StartPicker -> com.voluene.monobrowser.ui.start.StartBookmarksPicker(
                data = bookmarks.value,
                onEdit = manager::editBookmarks,
                onClose = { overlay = Overlay.None },
            )
            Overlay.Bookmarks -> BookmarksScreen(
                data = bookmarks.value,
                initialFolderId = bookmarksFolder,
                host = { manager.host },
                onEdit = manager::editBookmarks,
                onOpen = { url, newTab ->
                    if (newTab) manager.newTab(url = url) else manager.navigate(tab.id, url)
                    overlay = Overlay.None
                },
                onOpenAll = { urls ->
                    manager.openInBackground(urls)
                    overlay = Overlay.None
                },
                onImport = manager::importBookmarks,
                onExport = manager::exportBookmarks,
                onClose = { overlay = Overlay.None },
            )
            Overlay.Settings -> SettingsScreen(
                manager = manager,
                onOpenUrl = { manager.newTab(url = it); overlay = Overlay.None },
                onClose = { overlay = Overlay.None },
                onShowOnboarding = {
                    onboardingAgain = true
                    overlay = Overlay.None
                },
                target = settingsTarget,
            )
            Overlay.Notes -> NotesScreen(
                repository = manager.notes,
                initialId = notesOpenId,
                request = notesRequest,
                onOpenUrl = { manager.newTab(url = it); overlay = Overlay.None },
                onClose = { overlay = Overlay.None },
                host = manager.host,
                // The page the notes were opened over (never a private tab's), for "Insert link to this page".
                currentPage = tab.takeIf { !it.isPrivate && UrlUtils.isHttpUrl(it.url) }?.let { it.title to it.url },
            )
            Overlay.Reader -> readerArticle?.let { article ->
                // One player for the whole app: reading goes on after the reader closes (media notification, Now Bar,
                // lock screen, watch). The reader shows its state only for the article it is reading.
                val player = (context.applicationContext as com.voluene.monobrowser.MonoApp).readAloud
                val playerState by player.state.collectAsState()
                val forThis = playerState.articleUrl == article.url
                val speechState = if (forThis) playerState
                    else com.voluene.monobrowser.reader.ReadAloudState(rate = playerState.rate, available = playerState.available)
                ReaderScreen(
                    readAloud = speechState,
                    onPlayPause = {
                        // Android 13+: the media controls are a notification, which needs the permission.
                        if (android.os.Build.VERSION.SDK_INT >= 33) manager.host?.requestPermissions(listOf(android.Manifest.permission.POST_NOTIFICATIONS)) {}
                        // Through TabManager like the menu's read aloud: a live private tab's article stays private
                        // (redacted media notification, paused while private tabs are locked); a saved one is not.
                        val source = if (readerOffline) null else tab
                        when {
                            forThis && playerState.speaking -> player.pause()
                            forThis && !playerState.finished -> manager.readAloud(source, article, player.resumeFrom)
                            else -> manager.readAloud(source, article, 0)
                        }
                    },
                    onRate = { player.cycleRate() },
                    article = article,
                    fontSize = settings.readerFontSize,
                    serif = settings.readerSerif,
                    onFontSize = { size -> manager.updateSettings { it.copy(readerFontSize = size) } },
                    onSerif = { serif -> manager.updateSettings { it.copy(readerSerif = serif) } },
                    onClose = { overlay = Overlay.None }, // the article stays for the exit animation
                    // Private tabs never write to disk, so nothing is saved from them.
                    saved = if (tab.isPrivate && !readerOffline) null else readingItems.value.any { it.url == article.url },
                    onToggleSave = {
                        if (readingItems.value.any { it.url == article.url }) manager.readingList.remove(article.url) else manager.readingList.save(article)
                    },
                    onOpenOriginal = if (readerOffline) ({ overlay = Overlay.None; manager.navigate(tab.id, article.url) }) else null,
                )
            }
            Overlay.ReadingList -> com.voluene.monobrowser.ui.reader.ReadingListScreen(
                items = readingItems.value,
                actions = com.voluene.monobrowser.ui.reader.SavedPageActions(
                    open = ::openSaved,
                    openReader = ::openSavedText,
                    openLive = { openLive(it.url) },
                    saveCopy = {
                        overlay = Overlay.None // the page loads in a new tab, on screen
                        manager.saveEntryOffline(it.url) { overlay = Overlay.ReadingList }
                    },
                    deleteCopy = { manager.readingList.removeCopy(it.url) },
                    remove = { manager.readingList.remove(it.url) },
                ),
                onClose = { overlay = Overlay.None },
            )
            Overlay.SavedCopy -> {
                val item = savedCopy
                val file = remember(item?.id) { item?.let { manager.readingList.copyFile(it.id) } }
                if (item != null && file != null) {
                    com.voluene.monobrowser.ui.reader.SavedCopyScreen(
                        item = item, file = file, textZoom = settings.textZoom,
                        // A new function after a theme change: the viewer restyles itself then.
                        applyPageTheme = remember(item.url, systemDark, settings.pageThemeMode, settings.darkenPages) {
                            { web, context -> manager.applyStandalonePageTheme(web, context, item.url, systemDark) }
                        },
                        onOpenLive = ::openLive,
                        onClose = { overlay = Overlay.None },
                    )
                } else {
                    // The file is gone (deleted or cleaned up meanwhile): no invisible overlay.
                    LaunchedEffect(Unit) {
                        overlay = Overlay.None
                        toast(R.string.offline_copy_missing)
                    }
                }
            }
            Overlay.Palette -> {
                // The focused tab as the manager has it now (a pane's address field focuses its pane in the same moment).
                val initial = remember {
                    val focusedUrl = (manager.tabs.value.firstOrNull { it.id == manager.activeTabId.value } ?: tab).pageUrl
                    if (focusedUrl.isBlank() || UrlUtils.isAboutBlankUrl(focusedUrl)) "" else UrlUtils.displayUrl(focusedUrl)
                }
                PaletteScreen(
                    initialText = initial,
                    toolbarTop = toolbarTop,
                    // Tabs of every workspace; the current one first, the others marked with their workspace name.
                    // Same instances while their content is unchanged: the palette keeps its search index between keystrokes.
                    // Locked private tabs are not listed (unlocking first; the switcher still reaches them).
                    tabs = rememberEqual(tabs.filter { it.id !in lockedPrivateIds }.sortedBy { it.workspaceId != currentWorkspaceId }.map {
                        PaletteTab(it.id, it.title, it.pageUrl, it.isPrivate, if (workspaces.size > 1) workspaceNames[it.workspaceId].orEmpty() else "")
                    }),
                    bookmarks = bookmarks.value.let { bm ->
                        remember(bm) {
                            bm.bookmarks.asReversed().map {
                                PaletteLink(it.title, it.url, com.voluene.monobrowser.data.BookmarkOps.path(bm, it.folderId).joinToString(" / "))
                            }
                        }
                    },
                    actions = paletteActions(),
                    historyLookup = { q -> manager.paletteHistory(q).map { PaletteLink(it.title, it.url) } },
                    suggestionLookup = if (settings.searchSuggestions && !tab.isPrivate) {
                        { q -> SearchSuggestions.fetchCancellable(settings.searchEngine, q, java.util.Locale.getDefault().language) }
                    } else null,
                    shortcuts = com.voluene.monobrowser.search.SearchShortcuts.effective(settings.searchShortcuts),
                    language = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language,
                    currentTabId = activeId,
                    privateTab = tab.isPrivate,
                    onResult = { result, newTab -> runPalette(result, newTab) },
                    onDismiss = { overlay = Overlay.None },
                    focusEpoch = paletteFocusEpoch,
                )
            }
        }
        } }
        // Single TabSwitcher instance shared seamlessly between the pull-up gesture and Overlay.Tabs
        // (avoids composing a second LazyVerticalGrid + thumbnails when the pull commits).
        val showTabGrid = pullShown || overlay == Overlay.Tabs
        val tabGridTransition = remember { androidx.compose.animation.core.MutableTransitionState(false) }
        tabGridTransition.targetState = showTabGrid
        LaunchedEffect(tabGridTransition.currentState, tabGridTransition.targetState) {
            if (!tabGridTransition.currentState && !tabGridTransition.targetState) {
                wasPull = false
                fromPull = false
            }
        }
        val tabCounterOrigin = TransformOrigin(0.93f, if (toolbarTop) 0.04f else 0.96f)
        AnimatedVisibility(
            visibleState = tabGridTransition,
            enter = if (pullShown || fromPull) EnterTransition.None
                else fadeIn(Motion.enterTween(200)) + scaleIn(Motion.scaleSpring, initialScale = 0.82f, transformOrigin = tabCounterOrigin),
            exit = if (wasPull) ExitTransition.None
                else if (tabPicked) fadeOut(Motion.exitTween(180)) + scaleOut(Motion.exitTween(240), targetScale = 1.12f)
                else fadeOut(Motion.exitTween(180)) + scaleOut(Motion.exitTween(220), targetScale = 0.86f, transformOrigin = tabCounterOrigin),
            label = "tabGrid",
        ) {
            val pulling = pullShown && overlay != Overlay.Tabs
            Box(
                Modifier.fillMaxSize().then(
                    if (pulling) Modifier.pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial).changes.forEach { it.consume() }
                        }
                    } else Modifier,
                ),
            ) {
                if (pulling) {
                    Box(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black.copy(alpha = 0.35f * pullProgress.floatValue)) })
                }
                Box(
                    Modifier.fillMaxSize().graphicsLayer {
                        translationY = if (pulling) (1f - pullProgress.floatValue) * size.height * (if (toolbarTop) -1f else 1f) else 0f
                    }.background(scheme.background),
                ) {
                    PredictiveBackContainer(
                        onBack = { overlay = Overlay.None },
                        enabled = overlay == Overlay.Tabs,
                    ) { tabSwitcher() }
                }
            }
        }
        // A private tab's link menu never shows over a normal tab (it is closed right after the tab is left).
        Presence(linkMenu?.takeUnless { it.sourceIsPrivate && !tab.isPrivate }) { state ->
            // "Open in split view" only where a split fits (the window is wide enough).
            val entries = state.actions.filter { it != LinkMenuAction.OPEN_SPLIT || splitFits }.map { action ->
                MenuEntry(linkMenuLabel(action)) {
                    when (action) {
                        LinkMenuAction.SHARE -> shareText(manager.cleanUrl(state.url))
                        LinkMenuAction.SHARE_IMAGE -> state.imageUrl?.let(::shareText)
                        else -> manager.runLinkAction(state, action)
                    }
                }
            }
            val at = state.at
            if (at != null && window.pointerMenus) {
                com.voluene.monobrowser.ui.common.PointerMenu(
                    entries, com.voluene.monobrowser.ui.common.PointerAnchor.Point(at.first, at.second),
                    onDismiss = manager::dismissLinkMenu, header = state.header,
                )
            } else {
                BrowserMenu(entries, onDismiss = manager::dismissLinkMenu, header = state.header)
            }
        }
        // The page's own right-click menu (empty area / selected text) at the pointer; a page that handled the click itself never gets here.
        pageMenu?.takeUnless { (it.isPrivate && privateLocked) || (it.isPrivate && tabs.firstOrNull { t -> t.id == it.tabId }?.isPrivate != true) }?.let { state ->
            val menuTab = tabs.firstOrNull { it.id == state.tabId }
            if (menuTab != null && window.pointerMenus) {
                val isWeb = UrlUtils.isHttpUrl(menuTab.url)
                val selection = state.selection
                val actions = if (selection.isEmpty()) com.voluene.monobrowser.browser.PageMenuLogic.pageActions(isWeb, menuTab.isPrivate, aiAvailable)
                    else com.voluene.monobrowser.browser.PageMenuLogic.selectionActions(selection, isWeb, menuTab.isPrivate)
                val searchLabel = com.voluene.monobrowser.browser.PageMenuLogic.shortSelection(selection)
                val entries = actions.map { action ->
                    when (action) {
                        com.voluene.monobrowser.browser.PageMenuAction.BACK -> MenuEntry(R.string.action_back, enabled = menuTab.canGoBack || manager.backTarget(menuTab) != null) { manager.back(menuTab.id) }
                        com.voluene.monobrowser.browser.PageMenuAction.FORWARD -> MenuEntry(R.string.action_forward, enabled = menuTab.canGoForward) { manager.goForward(menuTab.id) }
                        com.voluene.monobrowser.browser.PageMenuAction.RELOAD -> MenuEntry(R.string.action_reload) { manager.reload(menuTab.id) }
                        com.voluene.monobrowser.browser.PageMenuAction.PRINT -> MenuEntry(R.string.page_menu_save_print) { focusPane(menuTab); printPage() }
                        com.voluene.monobrowser.browser.PageMenuAction.TRANSLATE -> MenuEntry(R.string.translate_page) { manager.translatePage(menuTab.id) }
                        com.voluene.monobrowser.browser.PageMenuAction.READ_ALOUD -> MenuEntry(R.string.menu_read_aloud) { manager.readAloudPage(menuTab.id) }
                        com.voluene.monobrowser.browser.PageMenuAction.AI_SUMMARIZE -> MenuEntry(R.string.menu_ai_summarize) { manager.openAi(menuTab.id) }
                        com.voluene.monobrowser.browser.PageMenuAction.ADD_TO_NOTE -> MenuEntry(R.string.page_menu_add_to_note) { manager.addPageToNote(menuTab.id) }
                        com.voluene.monobrowser.browser.PageMenuAction.COPY_PAGE_LINK -> MenuEntry(R.string.page_menu_copy_link) { manager.copyToClipboard(menuTab.url) }
                        com.voluene.monobrowser.browser.PageMenuAction.PAGE_INFO -> MenuEntry(R.string.page_menu_page_info) { siteInfo = manager.siteInfo(menuTab.id) }
                        com.voluene.monobrowser.browser.PageMenuAction.SELECT_ALL -> MenuEntry(R.string.page_menu_select_all) { manager.selectAllInPage(menuTab.id) }
                        com.voluene.monobrowser.browser.PageMenuAction.COPY_SELECTION -> MenuEntry(R.string.page_menu_copy) { manager.copyText(selection) }
                        com.voluene.monobrowser.browser.PageMenuAction.SEARCH_SELECTION -> MenuEntry(R.string.page_menu_search, args = listOf(searchLabel)) { manager.searchInNewTab(menuTab.id, selection) }
                        com.voluene.monobrowser.browser.PageMenuAction.OPEN_SELECTION_LINK -> MenuEntry(R.string.page_menu_open_link) { manager.openSelectionLink(menuTab.id, selection) }
                        com.voluene.monobrowser.browser.PageMenuAction.READ_SELECTION -> MenuEntry(R.string.menu_read_aloud) { manager.readAloudSelection(menuTab.id, selection) }
                        com.voluene.monobrowser.browser.PageMenuAction.HIGHLIGHT_SELECTION -> MenuEntry(R.string.highlight_action) { manager.highlightSelection(menuTab.id) }
                        com.voluene.monobrowser.browser.PageMenuAction.ADD_SELECTION_TO_NOTE -> MenuEntry(R.string.page_menu_add_to_note) { manager.addSelectionToNote(menuTab.id, selection) }
                    }
                }
                // Devices: send this page (the page's own menu only; the selection menu is about the text).
                val deviceRows = if (selection.isEmpty()) {
                    val h = handoffState.value
                    HandoffMenu.tabEntries(h.enabled, menuTab.isPrivate, com.voluene.monobrowser.browser.HandoffTabs.shareable(menuTab), HandoffMenu.targets(h.peers))
                        .map { entry -> devicesMenuEntry(entry) { runDevices(entry, menuTab.id) } }
                } else emptyList()
                com.voluene.monobrowser.ui.common.PointerMenu(
                    entries + deviceRows, com.voluene.monobrowser.ui.common.PointerAnchor.Point(state.x, state.y), onDismiss = manager::dismissPageMenu,
                )
            } else if (menuTab == null) manager.dismissPageMenu()
        }
        tabMenuFor?.let { (id, anchor) ->
            tabs.firstOrNull { it.id == id }?.let { t ->
                val entries = com.voluene.monobrowser.ui.tabs.tabMenuEntries(
                    // The sidebar is the tab list: like the switcher it offers the split's entries also when the split is not on screen.
                    t, activeId, audibleTabs, splitPair.takeIf { if (sidebar.open) splitFits else splitActive }, splitFits, workspaceState,
                    com.voluene.monobrowser.ui.tabs.TabMenuCalls(
                        onOpenSplit = { sidebar.close(); manager.openSplit(it) }, onCloseSplit = manager::closeSplit, onSetPinned = manager::setPinned,
                        onSetMuted = manager::setMuted, onSetNeverSleep = manager::setNeverSleep,
                        onMoveToWorkspace = manager::moveTabToWorkspace, onClose = { if (sidebar.open) closeFromDrawer(it) else closeWithUndo(it) },
                        onDevice = { target, entry -> runDevices(entry, target.id) },
                    ),
                    handoffState.value.let { h -> HandoffMenu.tabEntries(h.enabled, t.isPrivate, com.voluene.monobrowser.browser.HandoffTabs.shareable(t), HandoffMenu.targets(h.peers)) },
                )
                val locked = t.id in lockedPrivateIds
                com.voluene.monobrowser.ui.common.PointerMenu(
                    entries, anchor, onDismiss = { tabMenuFor = null },
                    header = if (locked) null else t.title.ifBlank { UrlUtils.shortUrlLabel(t.url) }.ifBlank { null },
                )
            } ?: run { tabMenuFor = null }
        }
        workspaceMenuAt?.let { anchor ->
            val entries = workspaces.map { w ->
                MenuEntry(0, text = "${com.voluene.monobrowser.ui.tabs.monoGlyph(w.icon)} ${workspaceNames[w.id].orEmpty()}", current = w.id == currentWorkspaceId) {
                    if (w.id != currentWorkspaceId) manager.switchWorkspace(w.id)
                }
            } + listOf(
                MenuEntry(R.string.workspace_new) { creatingWorkspace = true },
                MenuEntry(R.string.tabstrip_all_tabs) { manager.captureThumbnail(tab.id) { overlay = Overlay.Tabs } },
            )
            com.voluene.monobrowser.ui.common.PointerMenu(entries, anchor, onDismiss = { workspaceMenuAt = null })
        }
        confirmClosePinnedId?.let { id ->
            tabs.firstOrNull { it.id == id }?.let { t ->
                com.voluene.monobrowser.ui.common.ConfirmDialog(
                    stringResource(R.string.tab_close_pinned_title),
                    // A locked private tab shows nothing of its page here either.
                    stringResource(R.string.tab_close_pinned_message, if (t.id in lockedPrivateIds) untitledLabel else t.title.ifBlank { UrlUtils.shortUrlLabel(t.url) }),
                    stringResource(R.string.tab_close),
                    onConfirm = { if (sidebar.open) closeFromDrawer(t) else closeWithUndo(t) },
                    onDismiss = { confirmClosePinnedId = null },
                )
            } ?: run { confirmClosePinnedId = null }
        }
        Presence(addressMenuOpen) {
            val hasClip = context.getSystemService(ClipboardManager::class.java)?.hasPrimaryClip() == true
            val entries = buildList {
                if (isWeb) add(MenuEntry(R.string.address_copy) { manager.copyToClipboard(tab.url) })
                if (isWeb && !tab.isPrivate) {
                    add(MenuEntry(if (manager.isPinned(tab.url)) R.string.start_unpin else R.string.start_pin) { manager.togglePin(tab.url, tab.title) })
                }
                add(MenuEntry(R.string.address_paste_go, enabled = hasClip) { pasteAndGo() })
                add(MenuEntry(R.string.address_edit) { overlay = Overlay.Palette })
                if (isWeb) add(MenuEntry(R.string.translate_page) { manager.translatePage(tab.id) })
                if (isWeb) add(MenuEntry(R.string.address_share) { shareLink() })
                handoffState.value.let { h -> HandoffMenu.tabEntries(h.enabled, tab.isPrivate, com.voluene.monobrowser.browser.HandoffTabs.shareable(tab), HandoffMenu.targets(h.peers)) }
                    .forEach { entry -> add(devicesMenuEntry(entry) { runDevices(entry, tab.id) }) }
            }
            BrowserMenu(
                entries, onDismiss = { addressMenuOpen = false }, header = if (isWeb) tab.url else null,
                anchor = if (window.sheetsAtTop(toolbarTop)) SheetAnchor.TOP_CENTER else SheetAnchor.BOTTOM,
            )
        }
        Presence(siteOptions) { site ->
            val entries = listOf(
                MenuEntry(R.string.link_open_tab) { manager.newTab(url = site.url) },
                MenuEntry(R.string.link_copy) { manager.copyToClipboard(site.url) },
                MenuEntry(if (site.pinned) R.string.start_unpin else R.string.start_pin) { manager.togglePin(site.url, site.title) },
                MenuEntry(R.string.start_remove_site) {
                    manager.hideTopSite(site.host)
                    toast(R.string.start_site_removed, site.host)
                },
            )
            BrowserMenu(entries, onDismiss = { siteOptions = null }, header = site.host)
        }
        Presence(startBookmarkOptions) { b ->
            val entries = listOf(
                MenuEntry(R.string.link_open_tab) { manager.newTab(url = b.url) },
                MenuEntry(R.string.link_copy) { manager.copyToClipboard(b.url) },
                MenuEntry(R.string.start_remove_from_start) { manager.editBookmarks { BookmarkOps.removeFromStart(it, b.id) } },
            )
            BrowserMenu(entries, onDismiss = { startBookmarkOptions = null }, header = b.title.ifBlank { UrlUtils.shortUrlLabel(b.url) })
        }
        Presence(startFolderOptions) { f ->
            val entries = listOf(
                MenuEntry(R.string.start_open_folder) { bookmarksFolder = f.id; overlay = Overlay.Bookmarks },
                MenuEntry(R.string.start_remove_from_start) { manager.editBookmarks { BookmarkOps.removeFromStart(it, f.id) } },
            )
            BrowserMenu(entries, onDismiss = { startFolderOptions = null }, header = f.name)
        }
        Presence(historySteps) { steps ->
            val entries = steps.map { step ->
                MenuEntry(0, text = step.title.ifBlank { UrlUtils.shortUrlLabel(step.url) }, subtitle = UrlUtils.shortUrlLabel(step.url)) {
                    manager.goBackOrForward(tab.id, step.steps)
                }
            }
            BrowserMenu(
                entries, onDismiss = { historySteps = null }, header = stringResource(R.string.tab_history),
                anchor = if (window.sheetsAtTop(toolbarTop)) SheetAnchor.TOP_START else SheetAnchor.BOTTOM,
            )
        }
        Presence(siteInfo) { info ->
            val host = HostUtils.hostOfUrl(tab.url)
            val rulesVersion by manager.removedElementsVersion.collectAsState()
            val removedElements by produceState(emptyList<com.voluene.monobrowser.elementpicker.RemovedElement>(), host, rulesVersion, tab.isPrivate) {
                // A private tab neither reads nor writes the rules file: the section stays hidden there.
                value = if (tab.isPrivate) emptyList() else manager.removedElements(host)
            }
            SiteInfoSheet(
                info = info,
                blockedCount = blockedCounts.value[tab.id] ?: 0,
                adblockEnabled = settings.adblockEnabled,
                adblockOnForSite = if (tab.isPrivate) {
                    PrivateSiteOverrides.lookup(host, privateAdblock) ?: !(host != null && HostUtils.isHostExcepted(host, exceptionHostSet.value))
                } else {
                    !(host != null && HostUtils.isHostExcepted(host, exceptionHostSet.value))
                },
                desktopMode = tab.desktopMode,
                actions = SiteActions(
                    onToggleAdblock = {
                        manager.toggleAdblockForSite(tab.id)
                        siteInfo = manager.siteInfo(tab.id)
                    },
                    onAdblockSettings = {
                        siteInfo = null
                        settingsTarget = SettingsTarget.AD_BLOCKING
                        overlay = Overlay.Settings
                    },
                    onSetDesktop = { desktop ->
                        manager.setDesktopSite(tab.id, desktop)
                        siteInfo = manager.siteInfo(tab.id)
                    },
                    onSetTextZoom = { zoom ->
                        manager.setSiteTextZoom(tab.id, zoom)
                        siteInfo = manager.siteInfo(tab.id)
                    },
                    onSetPageZoom = { zoom ->
                        manager.setSitePageZoom(tab.id, zoom)
                        siteInfo = manager.siteInfo(tab.id)
                    },
                    onResetZoom = {
                        manager.resetSiteZoom(tab.id)
                        siteInfo = manager.siteInfo(tab.id)
                    },
                    onSetPageTheme = { theme ->
                        manager.setSiteTheme(tab.id, theme)
                        siteInfo = manager.siteInfo(tab.id)
                    },
                    onToggleFingerprint = {
                        manager.setFingerprintForSite(tab.id, !info.fingerprintActive)
                        siteInfo = manager.siteInfo(tab.id)
                    },
                    onToggleThirdPartyCookies = {
                        manager.setThirdPartyCookiesForSite(tab.id, !info.thirdPartyCookies)
                        siteInfo = manager.siteInfo(tab.id)
                    },
                    onResetPermission = { permission ->
                        manager.forgetSitePermission(tab.id, info.origin, permission)
                        siteInfo = manager.siteInfo(tab.id)
                    },
                    onRestoreElement = { element -> manager.restoreElement(tab.id, element) },
                    onResetAll = { resetSite = tab.id to removedElements },
                ),
                onCopy = { manager.copyToClipboard(tab.url) },
                onShare = { shareLink() },
                onLinkIdentity = { linkIdentityTab = tab.id },
                onClearIdentity = { clearIdentityTab = tab.id },
                removedElements = removedElements,
                costPanel = if (settings.pageCostEnabled) ({ manager.costPanel(tab.id) }) else null,
                onDismiss = { siteInfo = null },
                anchor = if (window.sheetsAtTop(toolbarTop)) SheetAnchor.TOP_CENTER else SheetAnchor.BOTTOM,
            )
        }
        resetSite?.let { (id, removed) ->
            val target = remember(id) { manager.siteInfo(id) }
            val host = target?.host.orEmpty()
            com.voluene.monobrowser.ui.common.ConfirmDialog(
                stringResource(R.string.site_reset_title, host),
                stringResource(if (target?.isPrivate == true) R.string.site_reset_private else R.string.site_reset_text),
                stringResource(R.string.site_reset_confirm),
                {
                    manager.resetSite(id, removed)
                    siteInfo = manager.siteInfo(id)
                },
                { resetSite = null },
            )
        }
        linkIdentityTab?.let { id ->
            val site = remember(id) { manager.siteInfo(id)?.identity?.site.orEmpty() }
            com.voluene.monobrowser.ui.common.TextInputDialog(
                stringResource(R.string.site_identity_link_title, site), "", stringResource(R.string.site_identity_link_hint), stringResource(R.string.dialog_ok),
                { input -> if (manager.linkIdentity(id, input)) siteInfo = manager.siteInfo(id) },
                { linkIdentityTab = null },
                validate = { com.voluene.monobrowser.browser.SiteKey.ofInput(it) != null }, keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri,
            )
        }
        clearIdentityTab?.let { id ->
            val identityName = remember(id) { manager.siteInfo(id)?.identity?.identity.orEmpty() }
            com.voluene.monobrowser.ui.common.ConfirmDialog(
                stringResource(R.string.site_identity_clear_title, identityName),
                stringResource(R.string.site_identity_clear_text), stringResource(R.string.site_identity_clear),
                { manager.clearIdentityData(id) }, { clearIdentityTab = null },
            )
        }
        val folderPick by manager.folderPick.collectAsState()
        folderPick?.let { pickId ->
            // The bookmark may have been deleted meanwhile: then there is nothing to file.
            if (bookmarks.value.bookmarks.any { it.id == pickId }) {
                com.voluene.monobrowser.ui.bookmarks.BookmarkFolderPickerDialog(
                    data = bookmarks.value,
                    lastFolder = manager.lastFolderChoice,
                    onPick = manager::pickBookmarkFolder,
                    onNewFolder = manager::pickNewBookmarkFolder,
                    onDismiss = manager::closeFolderPick,
                )
            } else androidx.compose.runtime.SideEffect { manager.closeFolderPick() }
        }
        Presence(aiSheet) { sheet ->
            com.voluene.monobrowser.ui.ai.AiSheetView(
                sheet = sheet,
                onCopy = manager::copyToClipboard,
                onSave = { manager.saveAiToNotes() },
                onReadAloud = manager::readAiAloud,
                onDismiss = manager::closeAi,
                anchor = if (window.sheetsAtTop(toolbarTop)) SheetAnchor.TOP_CENTER else SheetAnchor.BOTTOM,
            )
        }
        Presence(textSizeOpen) {
            // The text size of the page's site (the default for pages without one, e.g. the start page).
            val forSite = manager.hasSiteZoom(tab.id)
            var zoom by remember(tab.id) { androidx.compose.runtime.mutableIntStateOf(manager.siteTextZoom(tab.id)) }
            TextSizeDialog(
                zoom = zoom,
                onChange = { value -> manager.setSiteTextZoom(tab.id, value); zoom = manager.siteTextZoom(tab.id) },
                onDismiss = { textSizeOpen = false },
                site = if (forSite) siteHost else null,
                defaultZoom = settings.textZoom,
            )
        }
        // Likewise a private Glance (TabManager closes it right after; the lock pane covers it while locked).
        glance?.takeUnless { it.isPrivate && !tab.isPrivate }?.let { g ->
            GlanceSheet(
                glance = g,
                webView = manager.glanceWebView(),
                onOpenInTab = manager::expandGlance,
                onOpenInBackground = manager::backgroundGlance,
                onClose = manager::closeGlance,
                loadProgress = { loadProgress.value[g.id] ?: g.progress },
            )
        }
        homeShortcut?.let { (url, title) ->
            com.voluene.monobrowser.ui.common.TextInputDialog(
                stringResource(R.string.menu_add_home), com.voluene.monobrowser.browser.HomeShortcut.defaultLabel(title, url),
                stringResource(R.string.home_shortcut_name), stringResource(R.string.userscripts_add),
                { name -> manager.addToHomeScreen(url, name) }, { homeShortcut = null },
            )
        }
        if (pageThemeDialog && siteHost != null) {
            ChoiceDialog(
                title = stringResource(R.string.page_theme_dialog_title, siteHost.removePrefix("www.")),
                options = listOf(
                    null to stringResource(R.string.page_theme_default, stringResource(if (globalPageDark) R.string.page_theme_dark else R.string.page_theme_light)),
                    SiteTheme.LIGHT to stringResource(R.string.page_theme_light),
                    SiteTheme.DARK to stringResource(R.string.page_theme_dark),
                ),
                selected = siteOverride,
                onSelect = { manager.setSiteTheme(tab.id, it) },
                onDismiss = { pageThemeDialog = false },
            )
        }
        Presence(creatingWorkspace) {
            WorkspaceEditorDialog(
                title = stringResource(R.string.workspace_new),
                initial = null,
                initialName = "",
                confirmLabel = stringResource(R.string.workspace_create),
                onConfirm = { name, icon -> manager.createWorkspace(name, icon) },
                onDismiss = { creatingWorkspace = false },
            )
        }
        HighlightsLayer(
            manager, privateLocked, ::shareText,
            openNote = ::openNote,
        )
        PageDialogHost(dialogs, glance?.id, activeId, shownIds)
        Presence(devicesMenu) {
            val entries = devicesEntries(tab).map { entry -> devicesMenuEntry(entry) { runDevices(entry, tab.id) } }
            BrowserMenu(
                entries, onDismiss = { devicesMenu = false }, header = stringResource(R.string.handoff_menu_title),
                anchor = if (window.sheetsAtTop(toolbarTop)) SheetAnchor.TOP_END else SheetAnchor.BOTTOM,
            )
        }
        devicePick?.let { pick ->
            DevicePickerDialog(
                HandoffMenu.targets(handoffState.value.peers),
                onPick = { peer -> runDevices(DevicesEntry(pick.action, peer.id, peer.name), pick.tabId) },
                onDismiss = { devicePick = null },
            )
        }
        continueFrom?.let { (id, name) -> ContinueSheet(manager, id, name) { continueFrom = null } }
        HandoffLayer(manager)
        }
        // The floating video window, over everything but a full-screen video (it is the whole window in PiP).
        // A locked private video is not shown floating over normal tabs (it is paused; unlocking brings it back).
        val floatingPrivate by remember {
            androidx.compose.runtime.derivedStateOf {
                val id = floatingId
                id != null && tabs.any { it.id == id && it.isPrivate }
            }
        }
        floatingId?.takeUnless { privateLocked && floatingPrivate }?.let { id ->
            FloatingVideoHost(manager, id, pip, toolbarTop, pipPage)
        }
        // Full screen video above everything else.
        fullScreen?.let { FullScreenLayer(it, onExit = manager::exitFullScreen) }
        // Locked private tabs: the lock covers a private tab (and a private Glance) on screen; the tab switcher stays
        // usable (private tabs blank there) so normal tabs can be reached.
        // In picture in picture the window is covered too (the private video is paused, never shown).
        val lockCovers = com.voluene.monobrowser.browser.PrivateLock.coversScreen(
            privateLocked, pip, overlay == Overlay.Tabs, visiblePrivate, glance?.isPrivate == true, floatingPrivate,
        )
        // A full-screen overlay or video over the pages: the (still attached) pages below take no drops.
        val pagesCovered = overlay != Overlay.None || fullScreen != null || pip || sidebar.visible
        androidx.compose.runtime.SideEffect { manager.setPagesCovered(pagesCovered) }
        androidx.compose.runtime.DisposableEffect(manager) { onDispose { manager.setPagesCovered(false) } }
        androidx.compose.runtime.DisposableEffect(lockCovers) {
            manager.onLockPaneShown(lockCovers)
            onDispose { manager.onLockPaneShown(false) }
        }
        if (lockCovers) {
            PrivateLockPane(
                onUnlock = manager::unlockPrivate,
                onNormalTabs = { manager.closeGlance(); manager.leaveLockedPrivate() },
                compact = pip,
                noScreenLock = privateLockNoCredential,
                onScreenLockSettings = { manager.host?.openScreenLockSettings() },
            )
        }
        if (privateWarning) {
            PrivateSharedDataDialog(
                clearShared = settings.privateClearShared,
                onClearShared = { v -> manager.updateSettings { it.copy(privateClearShared = v) } },
                onDismiss = manager::dismissPrivateWarning,
            )
        }
        if (onboardingShown) {
            OnboardingScreen(
                settings = settings,
                onChange = manager::updateSettings,
                onFinish = {
                    onboardingAgain = false
                    manager.updateSettings { it.copy(onboardingDone = true) }
                },
                firstRun = !settings.onboardingDone,
            )
        }
    }
    }
}

/** [value], but the previous instance as long as it is equal (lets callers cache by identity). */
@Composable
private fun <T> rememberEqual(value: T): T {
    val holder = remember { arrayOfNulls<Any?>(1) }
    if (holder[0] != value) holder[0] = value
    @Suppress("UNCHECKED_CAST")
    return holder[0] as T
}

@androidx.annotation.StringRes
private fun linkMenuLabel(action: LinkMenuAction): Int = when (action) {
    LinkMenuAction.OPEN_TAB -> R.string.link_open_tab
    LinkMenuAction.OPEN_BACKGROUND -> R.string.link_open_background
    LinkMenuAction.OPEN_SPLIT -> R.string.split_open_link
    LinkMenuAction.OPEN_PRIVATE -> R.string.link_open_private
    LinkMenuAction.GLANCE -> R.string.link_glance
    LinkMenuAction.COPY -> R.string.link_copy
    LinkMenuAction.SHARE -> R.string.menu_share
    LinkMenuAction.SAVE_IMAGE -> R.string.image_save
    LinkMenuAction.OPEN_IMAGE_TAB -> R.string.image_open_tab
    LinkMenuAction.OPEN_IMAGE_BACKGROUND -> R.string.image_open_background
    LinkMenuAction.SHARE_IMAGE -> R.string.image_share
    LinkMenuAction.COPY_IMAGE -> R.string.image_copy
}

/** How often the start page re-measures its statistics while it is on screen. */
private const val STATS_REFRESH_MS = 30_000L

/** Wide start-page stats refreshed off the main thread every 30 s (isolated from BrowserScreen root). */
@Composable
private fun rememberLiveStartStats(manager: TabManager, wanted: Boolean): StartStats {
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val stats by produceState(StartStats(null, BlockSnapshot(), null), manager, wanted) {
        if (!wanted) return@produceState
        kotlinx.coroutines.withTimeoutOrNull(3_000L) { manager.blockStats.awaitLoaded() }
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            while (true) {
                val (pages, memory) = withContext(Dispatchers.IO) { manager.pagesVisitedToday() to ownMemoryKb() }
                value = StartStats(pages, manager.blockStats.snapshot(), memory)
                kotlinx.coroutines.delay(STATS_REFRESH_MS)
            }
        }
    }
    return stats
}

/** Keeps only the playing/paused tab's WebView parked in the window; ignores 4 s position ticks. */
@Composable
private fun ParkedMediaHost(manager: TabManager, shownIds: Set<Long>, floatingId: Long?, pip: Boolean) {
    val mediaTabId by remember(manager) {
        manager.mediaState.map { it?.tabId }.distinctUntilChanged()
    }.collectAsState(initial = remember(manager) { manager.mediaState.value?.tabId })
    val parkedId = mediaTabId?.takeIf { it !in shownIds && it != floatingId && !pip }
    parkedId?.let { id -> manager.liveWebView(id)?.let { ParkedWebView(it) } }
}

private data class FloatingMediaInfo(val playing: Boolean, val videoWidth: Int, val videoHeight: Int) {
    val aspectRatio: Float get() = if (videoWidth > 0 && videoHeight > 0) videoWidth.toFloat() / videoHeight else 16f / 9f
}

/** Observes only play/pause and video dimensions for the floating window; ignores 4 s position ticks. */
@Composable
private fun FloatingVideoHost(
    manager: TabManager,
    tabId: Long,
    pip: Boolean,
    toolbarTop: Boolean,
    pipPage: androidx.compose.ui.unit.DpSize?,
) {
    val web = manager.floatingWebView() ?: return
    val info by remember(manager, tabId) {
        manager.mediaState.map { m ->
            m?.takeIf { it.tabId == tabId }?.let { FloatingMediaInfo(it.playing, it.videoWidth, it.videoHeight) }
        }.distinctUntilChanged()
    }.collectAsState(
        initial = remember(manager, tabId) {
            manager.mediaState.value?.takeIf { it.tabId == tabId }?.let { FloatingMediaInfo(it.playing, it.videoWidth, it.videoHeight) }
        },
    )
    FloatingVideo(
        webView = web,
        aspectRatio = info?.aspectRatio ?: (16f / 9f),
        playing = info?.playing == true,
        fill = pip,
        barAtTop = toolbarTop,
        onExpand = manager::expandFloating,
        onPlayPause = { manager.togglePlayback(tabId) },
        onClose = manager::closeFloating,
        pageSize = pipPage,
    )
}

/** How long the window stays FLAG_SECURE after a private surface closed: its exit animation still shows it. */
private const val PRIVATE_SURFACE_TAIL_MS = 400L

/** How long the new-tab sheet waits for the created tab to become the shown one before it goes anyway. */
private const val NEW_TAB_WAIT_MS = 300L

/** How long the sidebar's "closed - undo" strip stays. */
private const val DRAWER_UNDO_MS = 4000L

/** The tab last closed from the sidebar; a new object each time, so the same title twice restarts its timer. */
private class DrawerUndo(val title: String)

/** Keeps [amount] free above or below the element; read while laying out, so animating it does not recompose. */
private fun Modifier.edgeReserve(top: Boolean, amount: () -> androidx.compose.ui.unit.Dp): Modifier = layout { measurable, constraints ->
    val px = amount().roundToPx()
    val placeable = measurable.measure(constraints.offset(vertical = -px))
    layout(placeable.width, placeable.height + px) { placeable.place(0, if (top) px else 0) }
}

/**
 * Reserves room for the floating bar / keyboard strictly during layout so IME frames and pageReserve flips do not
 * recompose BrowserScreen. The reserved strip is painted with [stripColor], the page's own background.
 */
private fun Modifier.webReservePadding(
    enabled: Boolean,
    toolbarTop: Boolean,
    buttonsNavigation: Boolean,
    pageReserve: () -> Boolean,
    ime: WindowInsets,
    below: WindowInsets,
    nav: WindowInsets,
    stripColor: () -> Color,
): Modifier {
    fun androidx.compose.ui.unit.Density.reservePx(): Int {
        val imeBottom = ime.getBottom(this)
        val active = enabled && (pageReserve() || (imeBottom > 0 && !toolbarTop))
        return if (!active) 0 else {
            val liftPx = if (toolbarTop || imeBottom > 0) 0 else {
                val belowPx = below.getBottom(this)
                val paddedPx = if (buttonsNavigation) nav.getBottom(this) else 0
                (belowPx - paddedPx).coerceAtLeast(0)
            }
            FloatingBar.RESERVE_DP.dp.roundToPx() + liftPx
        }
    }
    return drawBehind {
        val strip = reservePx().toFloat()
        if (strip > 0f) {
            val top = if (toolbarTop) 0f else size.height - strip
            drawRect(stripColor(), topLeft = androidx.compose.ui.geometry.Offset(0f, top), size = androidx.compose.ui.geometry.Size(size.width, strip))
        }
    }.layout { measurable, constraints ->
        val reservePx = reservePx()
        val topPad = if (toolbarTop) reservePx else 0
        val bottomPad = if (toolbarTop) 0 else reservePx
        val vertical = topPad + bottomPad
        val placeable = measurable.measure(constraints.offset(vertical = -vertical))
        val width = constraints.constrainWidth(placeable.width)
        val height = constraints.constrainHeight(placeable.height + vertical)
        layout(width, height) { placeable.placeRelative(0, topPad) }
    }
}

/** Floating-pill bar padding for StartPage; its insets are read during layout inside Modifier.padding rather than in composition. */
@androidx.compose.runtime.Stable
private class PillBarPaddingValues(
    private val toolbarTop: Boolean,
    private val buttonsNavigation: Boolean,
    private val ime: WindowInsets,
    private val below: WindowInsets,
    private val nav: WindowInsets,
    private val density: androidx.compose.ui.unit.Density,
) : PaddingValues {
    override fun calculateLeftPadding(layoutDirection: androidx.compose.ui.unit.LayoutDirection) = 0.dp
    override fun calculateRightPadding(layoutDirection: androidx.compose.ui.unit.LayoutDirection) = 0.dp
    override fun calculateTopPadding() = if (toolbarTop) FloatingBar.RESERVE_DP.dp else 0.dp
    override fun calculateBottomPadding(): androidx.compose.ui.unit.Dp {
        if (toolbarTop) return 0.dp
        if (ime.getBottom(density) > 0) return FloatingBar.RESERVE_DP.dp
        val belowPx = below.getBottom(density)
        val paddedPx = if (buttonsNavigation) nav.getBottom(density) else 0
        val liftDp = with(density) { (belowPx - paddedPx).coerceAtLeast(0).toDp() }
        return FloatingBar.RESERVE_DP.dp + liftDp
    }
}

/** Isolated status-bar fill above a top address bar so backdrop colour updates only recompose this strip. */
@Composable
private fun TopStatusStripFill(
    backdrop: androidx.compose.runtime.State<Int?>,
    barVisible: Boolean,
    startUnderStatusBar: Boolean,
    barBg: Color,
    pageGutter: Color,
    translationX: () -> Float,
) {
    val hiddenStrip = backdrop.value?.let { Color(it) } ?: pageGutter
    val stripColor = androidx.compose.animation.animateColorAsState(
        if (barVisible || startUnderStatusBar) barBg else hiddenStrip, tween(180), label = "statusStrip",
    )
    Box(Modifier.fillMaxSize().graphicsLayer { this.translationX = translationX() }.drawBehind { drawRect(stripColor.value) })
}

/** Isolated system status-bar icon contrast effect so backdrop updates do not recompose BrowserScreen. */
@Composable
private fun StatusBarIconsEffect(
    backdrop: androidx.compose.runtime.State<Int?>,
    pip: Boolean,
    overlayOpen: Boolean,
    startUnderStatusBar: Boolean,
    toolbarTop: Boolean,
    barVisible: Boolean,
    schemeBg: Color,
    barBg: Color,
    pageGutter: Color,
) {
    val statusView = androidx.compose.ui.platform.LocalView.current
    val lightStatusBars by remember(pip, overlayOpen, startUnderStatusBar, toolbarTop, barVisible, schemeBg, barBg, pageGutter) {
        androidx.compose.runtime.derivedStateOf {
            val hiddenStrip = backdrop.value?.let { Color(it) } ?: pageGutter
            val statusBackground = when {
                pip || overlayOpen || startUnderStatusBar -> schemeBg
                toolbarTop -> if (barVisible) barBg else hiddenStrip
                else -> hiddenStrip
            }
            statusBackground.luminance() > 0.5f
        }
    }
    LaunchedEffect(statusView, lightStatusBars) {
        (statusView.context as? android.app.Activity)?.window?.let { window ->
            androidx.core.view.WindowCompat.getInsetsController(window, statusView).isAppearanceLightStatusBars = lightStatusBars
        }
    }
}

/** Isolated page-dialog host so dialog queue changes do not recompose BrowserScreen. */
@Composable
private fun PageDialogHost(
    dialogs: androidx.compose.runtime.State<List<com.voluene.monobrowser.browser.PageDialog>>,
    glanceId: Long?,
    activeId: Long,
    shownIds: Set<Long>,
) {
    val visibleDialog by remember(glanceId, activeId, shownIds) {
        androidx.compose.runtime.derivedStateOf {
            val ds = dialogs.value
            ds.firstOrNull { it.tabId == glanceId } ?: ds.firstOrNull { it.tabId == activeId } ?: ds.firstOrNull { it.tabId in shownIds }
        }
    }
    visibleDialog?.let { PageDialogView(it) }
}
