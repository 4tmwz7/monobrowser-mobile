package com.voluene.monobrowser.browser

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.view.ViewGroup
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.voluene.monobrowser.adblock.RustAdBlocker
import com.voluene.monobrowser.data.SessionStore
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * What the pool asks of the facade: things only [TabManager] knows (which tabs are on screen, what plays, which features
 * to attach). [wire] is where a WebView gets every behaviour that is not the base browser (bridges, listeners, scripts):
 * the one place a new per-WebView feature is attached; [releasing] / [forgetWebView] are where it lets go again.
 */
internal interface WebViewHooks {
    /** Tabs on screen: the active one and, in a shown split, the other pane. Never put to sleep. */
    val visibleTabIds: Set<Long>

    /** The tab whose WebView the floating video window owns (never put to sleep). */
    val floatingTabId: Long?

    /** [webView] was created and has its base settings, profile and clients: attach the features. */
    fun wire(tab: Tab, webView: MonoWebView, pageContext: PageThemeContext)

    /** The live WebView of [id] goes (sleep, rebuild): per-tab state bound to the live page (media, dialogs, zoom) is dropped. */
    fun releasing(id: Long)

    /** [webView] is destroyed (or never got set up): per-WebView registrations of the features go. */
    fun forgetWebView(webView: WebView)
    fun closeGlance()
    fun exitFullScreen()
}

/**
 * The live WebViews: creates them (profile, base settings, clients, the display they are drawn on), keeps at most
 * [maxLive] of them (the least recently used inactive tabs sleep: their state is saved and the WebView destroyed) and
 * wakes sleeping tabs again from memory or the state blobs on disk. Everything a WebView does beyond that is attached
 * by [WebViewHooks.wire]. [events] and [ui] are the targets of the WebView clients (the facade).
 */
internal class WebViewPool(
    private val core: TabCore,
    private val commands: TabCommands,
    private val hooks: WebViewHooks,
    private val events: TabEvents,
    private val ui: TabUi,
    private val monoApp: com.voluene.monobrowser.MonoApp,
    private val sessionStore: SessionStore,
    private val appearance: PageAppearance,
    private val adBlocker: RustAdBlocker,
    private val maxLive: Int,
) {
    private val webViews get() = core.webViews
    private val _tabs get() = core.tabs
    private val _glance get() = core.glance

    /** The app-wide background lane for tab state blobs (ordered, outlives this ViewModel): writes, reads, prune. */
    private val persist = monoApp.persistScope

    /** When each tab was last on screen (elapsedRealtime); the sleeping policy sleeps the oldest first. */
    val lastUsed = HashMap<Long, Long>()

    /** Background tabs created for a window.open transport: their WebView is not put to sleep before the first load ends. */
    val loadingTransports = HashSet<Long>()

    private val _webViewsReady = MutableStateFlow(false)

    /**
     * False until the first frame is on screen ([onFirstFrame]). Creating the first WebView boots Chromium (100-400 ms
     * on old phones), so until then tabs have no WebView and navigations wait in [deferredLoads].
     */
    val webViewsReady: StateFlow<Boolean> = _webViewsReady.asStateFlow()

    /** URLs asked for before WebViews could be created; loaded when the tab's WebView is made. */
    val deferredLoads = HashMap<Long, String>()

    /** Files shown by tabs ([Tab.localName]): the source a woken or rebuilt tab is drawn from again. */
    val localDocuments = HashMap<Long, LocalDocument>()

    fun showLocalDocument(id: Long, webView: WebView): Boolean {
        val document = localDocuments[id] ?: return false
        if (core.tab(id)?.showsLocalDocument != true) return false
        webView.loadDataWithBaseURL(null, document.html, document.mimeType, "utf-8", null)
        return true
    }

    /**
     * Tab states captured and flattened on the main thread whose blob is still being written by [persist]; a tab woken
     * meanwhile restores from here instead of the (older or missing) file. Bytes, not the Bundle: a Bundle is not
     * thread-safe, so the writer and a restore never share one (each restore unflattens its own copy).
     */
    val pendingStates = java.util.concurrent.ConcurrentHashMap<Long, ByteArray>()

    /**
     * Woken tabs whose saved state is still being read on [persist] (their WebView, to tell a superseded read). Their
     * state on disk stays the one to keep: such a tab is not saved again until the restore has happened.
     */
    val restoring = HashMap<Long, WebView>()

    /** Tabs whose saved state must not be restored (their renderer died after it was written): they load their URL. */
    val staleStates = HashSet<Long>()

    /**
     * Safe start (the last launches never got going): no saved WebView state is restored by this manager. The app
     * clears the flag once the launch has settled, so a manager created later in the process starts normally.
     */
    val restoreDisabled = monoApp.safeStart

    private val _webViewProblem = MutableStateFlow<WebViewProblem?>(null)

    /**
     * Non-null when the system WebView could not be created (missing, disabled, updating): the technical detail for the
     * fallback screen. Pages cannot be shown until [retryWebView] succeeds.
     */
    val webViewProblem: StateFlow<WebViewProblem?> = _webViewProblem.asStateFlow()

    /**
     * The first frame is on screen: from now on WebViews may be created. Called once per process (a second call does
     * nothing). Returns false when it already was; the caller then wakes the visible tabs.
     */
    fun onFirstFrame(): Boolean {
        if (_webViewsReady.value) return false
        _webViewsReady.value = true
        return true
    }

    /** The user asked to try the system WebView again (fallback screen). */
    fun retryWebView() {
        _webViewProblem.value = null
    }

    /** The WebView of a tab (rebuilt from saved state when the tab was sleeping). */
    fun webViewFor(id: Long): WebView? = webViews[id] ?: ensureLive(id)

    // --- WebView lifecycle / sleeping ---

    fun ensureLive(id: Long, restore: Boolean = true): WebView? {
        core.webViews[id]?.let { return it }
        // Not before the first frame, not while the system WebView is broken, not for a page whose renderer died.
        if (!_webViewsReady.value || _webViewProblem.value != null) return null
        var tab = core.tabs.value.firstOrNull { it.id == id } ?: return null
        if (tab.pageGone != PageGone.NONE) return null
        if (restore && tab.showsLocalDocument && id !in localDocuments) {
            // Back on a file whose text was released, and the WebView that still had it is gone: an empty tab.
            tab = tab.copy(localName = null, url = "", title = "")
            core.update(id) { it.copy(localName = null, url = "", title = "") }
        }
        val webView = createWebView(tab) ?: return null
        core.webViews[id] = webView
        core.update(id) { it.copy(sleeping = false) }
        val deferred = deferredLoads.remove(id)
        val stale = staleStates.remove(id)
        if (deferred != null) {
            commands.loadMain(id, webView, deferred)
        } else if (restore && showLocalDocument(id, webView)) {
            // A local file is drawn again from memory: it has no saved state and no address.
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
            commands.loadMain(id, webView, tab.url)
        }
        return webView
    }

    /** A woken tab without a state to restore loads its URL. */
    private fun loadTabUrl(id: Long, webView: WebView) {
        val saved = core.tab(id)?.url?.takeIf { it.isNotBlank() } ?: return
        commands.loadMain(id, webView, saved)
    }

    fun onRestored(id: Long, webView: WebView) =
        events.onNavState(id, webView.url, webView.canGoBack(), webView.canGoForward())

    /**
     * Restores a sleeping tab's back/forward list from a flattened state (main thread: a fresh Bundle per restore). A
     * blob the installed WebView rejects (written by another provider version, cut short by a kill) is deleted and the
     * tab loads its URL instead: one bad blob must not make every launch crash on the same tab.
     */
    fun restoreFrom(id: Long, webView: WebView, bytes: ByteArray): Boolean {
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
        core.update(id) { it.copy(progress = 0) }
        core.scope.launch {
            val bytes = persist.async { sessionStore.readTabState(id) }.await()
            if (restoring[id] !== webView || core.webViews[id] !== webView) return@launch
            restoring.remove(id)
            core.update(id) { it.copy(progress = 100) } // the WebView's own callbacks report the load from here on
            if (bytes != null && restoreFrom(id, webView, bytes)) onRestored(id, webView) else loadTabUrl(id, webView)
        }
    }

    fun sleep(id: Long) {
        val webView = core.webViews.remove(id) ?: return
        hooks.releasing(id)
        val tab = core.tabs.value.firstOrNull { it.id == id }
        if (tab != null && !tab.isPrivate) saveTabState(id, webView)
        restoring.remove(id)
        destroy(webView, wasPrivate = false)
        core.update(id) { it.copy(sleeping = true, progress = 100) }
    }

    fun enforceSleepPolicy() {
        val visible = hooks.visibleTabIds
        val live = core.webViews.keys.mapNotNull { id ->
            val tab = core.tabs.value.firstOrNull { it.id == id } ?: return@mapNotNull null
            LiveTab(id, lastUsed[id] ?: 0L, id in visible, protected = tab.neverSleep || tab.pinned || tab.isPrivate || id == hooks.floatingTabId || id in loadingTransports)
        }
        SleepPolicy.pickVictims(live, maxLive).forEach(::sleep)
    }

    /** Tabs whose WebView state changed since their last [saveTabState]; untouched tabs are skipped on `flush()`. */
    private val dirtyStates = HashSet<Long>()

    fun markStateDirty(id: Long) {
        dirtyStates += id
    }

    fun saveTabStateIfDirty(id: Long, webView: WebView) {
        if (id in dirtyStates) saveTabState(id, webView)
    }

    /**
     * `WebView.saveState` and flattening it run on the main thread (a WebView call, then a memory copy; the Bundle is
     * never handed to another thread), the file write (no fsync, it is a cache) on the blob lane: a tab switch never
     * waits for storage.
     */
    fun saveTabState(id: Long, webView: WebView) {
        if (restoring[id] === webView) return // its saved state has not even been applied yet: keep it
        dirtyStates.remove(id)
        // A local file never goes to disk, also not as a back entry of the pages reached from it: such a tab keeps only
        // its address (an older state of it goes too).
        val bytes = if (core.tab(id)?.localName != null) null else WebViewState.capture(webView)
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
        val app = core.app
        val display = webViewDisplay ?: return app
        return runCatching { app.createDisplayContext(display) }.getOrDefault(app)
    }

    /**
     * The activity reports the display it is on (create, resume, configuration change). When the display or its density
     * changed since the WebViews were created (phone <-> DeX, display size setting), they are rebuilt: a WebView keeps
     * the scale it was created with. A plain window resize changes neither, so it never gets here.
     */
    fun onDisplayChanged(display: android.view.Display?, window: android.app.Activity? = null) {
        if (window != null) {
            windowOwner = java.lang.ref.WeakReference(window)
            core.webViews.values.forEach { (it.context as? PageThemeContext)?.attachActivity(window) }
        }
        if (display == null) return
        val metrics = android.util.DisplayMetrics()
        @Suppress("DEPRECATION")
        runCatching { display.getRealMetrics(metrics) }.onFailure { return }
        val scale = DisplayScale(display.displayId, metrics.densityDpi)
        webViewDisplay = display
        if (scale == webViewScale) return
        webViewScale = scale
        if (core.webViews.isNotEmpty()) rebuildWebViews()
    }

    /** Detaches a destroyed Activity from every live [PageThemeContext] so WebViews in the ViewModel never leak it. */
    fun detachActivity(activity: android.app.Activity) {
        if (windowOwner?.get() === activity) windowOwner = null
        val fallback = windowOwner?.get()?.takeUnless { it.isDestroyed || it.isFinishing }
        core.webViews.values.forEach { (it.context as? PageThemeContext)?.attachActivity(fallback) }
    }

    /**
     * Replaces every live WebView with one created for the current display, keeping each page's history: tabs that are
     * on screen (and private or floating ones, which cannot sleep) are rebuilt at once from their state kept in memory
     * (nothing private touches the disk); other tabs go to sleep and wake up with the new scale. A Glance (a throwaway
     * preview) is closed.
     */
    private fun rebuildWebViews() {
        core.glance.value?.let { hooks.closeGlance() }
        // A page element that is full screen: the page leaves it while its WebView is still alive (the layer would
        // otherwise keep showing the custom view of a WebView that is destroyed below).
        hooks.exitFullScreen()
        for (id in core.webViews.keys.toList()) {
            // A WebView just handed to a window.open transport must stay as it is until that page has loaded (then it is rebuilt).
            if (id in loadingTransports) { staleTransports += id; continue }
            rebuildWebView(id)
        }
        _webViewGeneration.update { it + 1 }
    }

    /** WebViews were replaced in place (a tab moved to another profile): the screen re-attaches them. */
    fun bumpGeneration() {
        _webViewGeneration.update { it + 1 }
    }

    /** Transports that were skipped by a rebuild (see [rebuildWebViews]): they are rebuilt once their first load has ended. */
    val staleTransports = HashSet<Long>()

    /** A window.open transport finished its first load: if a display change skipped it meanwhile, it gets the new scale now. */
    fun rebuildStaleTransport(id: Long) {
        if (!staleTransports.remove(id)) return
        // Not from inside the page client's callback: the old WebView is destroyed.
        core.mainHandler.post {
            if (core.webViews[id] == null || id in loadingTransports) return@post
            rebuildWebView(id)
            _webViewGeneration.update { it + 1 }
        }
    }

    /** One tab's WebView for the current display: slept when it is not on screen, else rebuilt from its state (see [rebuildWebViews]). */
    fun rebuildWebView(id: Long) {
        val tab = core.tab(id) ?: return
        val old = core.webViews[id] ?: return
        if (id !in hooks.visibleTabIds && !tab.isPrivate && id != hooks.floatingTabId) { sleep(id); return }
        // (A released document is in the WebView state instead: the general path below restores it.)
        if (tab.showsLocalDocument && id in localDocuments) {
            core.webViews.remove(id)
            hooks.releasing(id)
            destroy(old, tab.isPrivate)
            ensureLive(id)
            return
        }
        val bytes = WebViewState.capture(old)
        core.webViews.remove(id)
        hooks.releasing(id)
        restoring.remove(id)
        destroy(old, tab.isPrivate)
        if (!tab.isPrivate && tab.localName == null) {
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
    fun createWebView(tab: Tab): WebView? {
        val active = windowOwner?.get()?.takeUnless { it.isDestroyed || it.isFinishing }
        val pageContext = PageThemeContext(webViewBaseContext(), active)
        val webView = try {
            pageContext.dark = appearance.isPageDark(tab.isPrivate, tab.url)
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
        // Dialogs, file choosers and permission requests are routed through [TabUi] / the host instead.
        // The page theme (prefers-color-scheme) comes from the theme of this context, not from the browser UI.
        appearance.register(webView, pageContext)
        // Profile must be set before any other WebView call.
        val profile = if (tab.isPrivate) PRIVATE_PROFILE_NAME.takeIf { privateProfilesSupported } else profileChooser?.invoke(tab)
        if (profile != null) {
            if (tab.isPrivate) {
                ProfileStore.getInstance().getOrCreateProfile(profile)
                WebViewCompat.setProfile(webView, profile)
                webViewProfiles[webView] = profile
            } else {
                // A site profile that cannot be made (a provider that rejects it) leaves the tab on the default profile.
                runCatching {
                    ProfileStore.getInstance().getOrCreateProfile(profile)
                    WebViewCompat.setProfile(webView, profile)
                    webViewProfiles[webView] = profile
                    profileListener?.invoke(tab, profile)
                }.onFailure { android.util.Log.w(TAG, "profile $profile unavailable, using the default one", it) }
            }
        }
        // Requests of the profile's service workers belong to no WebView: the blocker is asked separately.
        ServiceWorkerBlocker.install(webViewProfiles[webView], adBlocker, monoApp.blockStats, tab.isPrivate && privateProfilesSupported)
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
            // Pinch-to-zoom without the old on-screen +/- buttons.
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            if (tab.isPrivate && !privateProfilesSupported) {
                // Fallback: no separate profile. TODO: real isolation; cookies/storage are shared with normal tabs.
                cacheMode = WebSettings.LOAD_NO_CACHE
            }
        }
        Passkeys.enable(webView.settings)
        if (tab.desktopMode) appearance.applyDesktopMode(webView, true)
        appearance.applyPageTheme(webView, pageContext, pageContext.dark, force = true)
        // Renderers of tabs that are not on screen get a lower priority (the system may reclaim them first).
        webView.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, true)
        webView.webViewClient = MonoWebViewClient(tab.id, adBlocker, events, ui, if (tab.isPrivate) null else monoApp.blockStats, tab.isPrivate)
        adBlocker.attach(webView, tab.isPrivate) // adblock: cosmetic
        webView.webChromeClient = MonoWebChromeClient(tab.id, events, ui)
        hooks.wire(tab, webView, pageContext)
    }

    private val privateProfilesSupported: Boolean
        get() = WebViewSupport.has(WebViewFeature.MULTI_PROFILE)

    /**
     * Which profile a new WebView for a normal tab is made on (null = the default one): the identity feature's answer
     * (see [IdentityController.profileFor]); private tabs always get [PRIVATE_PROFILE_NAME].
     */
    var profileChooser: ((Tab) -> String?)? = null

    /** A WebView was made on a site profile (the identity feature keeps track of when each was used). */
    var profileListener: ((Tab, String) -> Unit)? = null

    /** The profile each live WebView was made on; absent = the default profile. */
    private val webViewProfiles = java.util.IdentityHashMap<WebView, String?>()

    /** The profile [webView] runs on: a site profile or the private one, null for the default profile. */
    fun profileNameOf(webView: WebView): String? = webViewProfiles[webView]

    /** Private tabs share cookies/storage with normal tabs (old WebView without MULTI_PROFILE). */
    val privateTabsShareData: Boolean get() = !privateProfilesSupported

    /** True when private tabs have a profile of their own (see [PRIVATE_PROFILE_NAME]). */
    val hasPrivateProfile: Boolean get() = privateProfilesSupported

    /** Deletes the private profile (cookies, storage): no private WebView may be alive. */
    fun deletePrivateProfile() {
        if (privateProfilesSupported) runCatching { ProfileStore.getInstance().deleteProfile(PRIVATE_PROFILE_NAME) }
    }

    fun destroy(webView: WebView, wasPrivate: Boolean) {
        if (wasPrivate && !privateProfilesSupported) {
            webView.clearCache(true)
            webView.clearHistory()
            webView.clearFormData()
        }
        forgetWebView(webView)
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.destroy()
    }

    /** Drops what is kept per WebView (each holds the view alive): when it is destroyed, or its renderer died. */
    fun forgetWebView(webView: WebView) {
        webViewProfiles.remove(webView)
        appearance.forgetWebView(webView)
        hooks.forgetWebView(webView)
    }

    /** A dead renderer's WebView: unusable, dropped without any save (its state is older than the page it showed). */
    fun discardDead(tabId: Long, webView: WebView) {
        pendingStates.remove(tabId)
        restoring.remove(tabId)
        forgetWebView(webView)
        (webView.parent as? ViewGroup)?.removeView(webView)
        runCatching { webView.destroy() }
    }

    /**
     * The live WebView of [id] is dropped without saving its state (the caller kept what it needs of it): a tab moving to
     * a WebView on another profile. The saved blob goes too: it describes a page of the other profile.
     */
    fun detach(id: Long): Boolean {
        val old = core.webViews.remove(id) ?: return false
        hooks.releasing(id)
        restoring.remove(id)
        pendingStates.remove(id)
        staleStates.remove(id)
        persist.launch { sessionStore.deleteTabState(id) }
        destroy(old, wasPrivate = false)
        return true
    }

    /** Whatever state was saved for [tabId] is older than the page it showed: it loads its URL instead and the blob goes. */
    fun markStale(tabId: Long) {
        staleStates.add(tabId)
        persist.launch { sessionStore.deleteTabState(tabId) }
    }

    /** A closed tab's pending state goes (its blob is deleted by the caller). */
    fun forgetTab(id: Long) {
        pendingStates.remove(id)
        localDocuments.remove(id)
        staleStates.remove(id)
        deferredLoads.remove(id)
        restoring.remove(id)
        lastUsed.remove(id)
        loadingTransports.remove(id)
        staleTransports.remove(id)
    }

    /** Destroys every live WebView (the ViewModel goes): [privateIds] are the private ones. */
    fun destroyAll(privateIds: Set<Long>) {
        val live = webViews.toList()
        webViews.clear()
        live.forEach { (id, webView) -> runCatching { destroy(webView, id in privateIds) } }
        appearance.forgetAll()
    }

    private companion object {
        const val TAG = BROWSER_LOG_TAG
    }
}
