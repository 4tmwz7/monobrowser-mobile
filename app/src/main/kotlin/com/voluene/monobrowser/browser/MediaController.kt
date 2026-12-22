package com.voluene.monobrowser.browser

import android.os.SystemClock
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.core.content.ContextCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.voluene.monobrowser.MonoApp
import com.voluene.monobrowser.media.WebMediaControl
import com.voluene.monobrowser.media.WebMediaHub
import com.voluene.monobrowser.media.WebMediaState
import com.voluene.monobrowser.util.UrlUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** What [MediaController] needs from the facade. */
internal interface MediaHost {
    /** The tabs on screen (the active one and a shown split's other pane). */
    val visibleTabIds: Set<Long>
    fun activate(id: Long)

    /** Opens a tab that shows the page of [tab] (the copy below the floating window) and returns its id. */
    fun openCopyOf(tab: Tab): Long

    /** The floating window owns [tab]'s WebView: a split it is a pane of ends. */
    fun endSplitOf(tab: Tab)

    /** The window became (or stopped being) picture in picture: the private lock delay runs meanwhile. */
    fun onPictureInPictureChanged(active: Boolean)
}

/**
 * Media playing in pages: what plays (shared with WebMediaService: notification, Now Bar, lock screen, watch), the
 * speaker icons, muting a tab, the floating video window and picture in picture, a page element in full screen, and
 * pausing what nobody sees when the app goes to the background. Main thread only, except [MediaBridge.state].
 */
internal class MediaController(
    private val core: TabCore,
    private val commands: TabCommands,
    private val monoApp: MonoApp,
    private val privateLocked: () -> Boolean,
    private val host: MediaHost,
) : WebMediaControl {
    private val webMedia = monoApp.webMedia

    // --- What plays ---

    /** What plays in the pages (for the floating window's play button and shape). */
    val state: StateFlow<WebMediaState?> get() = webMedia.state

    private val _audible = MutableStateFlow<Set<Long>>(emptySet())

    /** Tabs whose page plays sound right now (the tab switcher's speaker icon); separate from the tab list (changes often). */
    val audible: StateFlow<Set<Long>> = _audible.asStateFlow()

    /** A page's media is gone (new page, tab closed or released): nothing plays there. */
    fun clearTab(id: Long) {
        webMedia.clear(id)
        if (id in _audible.value) _audible.update { it - id }
    }

    /** The WebView of [tabId] was just made: the page reports its media through the bridge, the script runs from the start. */
    fun wire(tabId: Long, webView: WebView) {
        webView.addJavascriptInterface(MediaBridge(tabId), WebMediaHub.BRIDGE)
        if (core.documentStartScripts) {
            runCatching { WebViewCompat.addDocumentStartJavaScript(webView, WebMediaHub.SCRIPT, setOf("*")) }
        }
    }

    /** The tab plays (or floats): its page keeps running with the app in the background. */
    fun keepsPlaying(tabId: Long): Boolean =
        webMedia.state.value?.let { it.tabId == tabId && it.playing } == true || floating.value == tabId

    /** The page reports play / pause (WebMediaHub.SCRIPT); called on a WebView thread. */
    inner class MediaBridge(private val tabId: Long) {
        @JavascriptInterface
        fun state(
            playing: Boolean, title: String, artist: String, canNext: Boolean, canPrevious: Boolean,
            artwork: String, positionMs: Double, durationMs: Double, rate: Double, videoWidth: Double, videoHeight: Double,
        ) {
            val at = SystemClock.elapsedRealtime()
            core.mainHandler.post {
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
        val tab = core.tab(tabId) ?: return
        // Speaker icon of the tab switcher: any tab that plays sound (not only the one the notification controls).
        if (playing != (tabId in _audible.value)) _audible.update { if (playing) it + tabId else it - tabId }
        val current = webMedia.state.value
        // A page that pauses does not take over the controls from another one that plays.
        if (!playing && current?.tabId != tabId) return
        webMedia.update(
            WebMediaState(
                tabId, playing, title.take(200).ifBlank { tab.title }, artist.take(100), canNext, canPrevious, tab.isPrivate,
                artworkUrl = artwork.take(2048).takeIf { UrlUtils.isHttpUrl(it) }.orEmpty(),
                positionMs = positionMs.coerceAtLeast(0), durationMs = durationMs.coerceAtLeast(0), updatedAt = at,
                rate = rate.takeIf { it in 0.1f..16f } ?: 1f,
                videoWidth = videoWidth, videoHeight = videoHeight,
            ),
        )
        // Stopped while the app is in the background: the page may be hidden from Chromium now (saves battery).
        if (!playing && !appVisible) {
            (core.webViews[tabId] as? MonoWebView)?.applyRealVisibility()
            pauseBackgroundLater()
        }
        if (playing && (current?.playing != true || !com.voluene.monobrowser.WebMediaService.running)) {
            val app = core.app
            // Allowed while the app is in front (the usual case: the user pressed play); otherwise already running.
            runCatching { ContextCompat.startForegroundService(app, android.content.Intent(app, com.voluene.monobrowser.WebMediaService::class.java)) }
        }
    }

    override fun play(tabId: Long) {
        // Locked private tabs stay paused (notification / floating window buttons included).
        if (privateLocked() && core.isPrivate(tabId)) return
        core.mainHandler.post { (core.webViews[tabId] as? MonoWebView)?.onPlayRequested() }
        mediaCommand(tabId, "window.__monoMediaPlay && window.__monoMediaPlay()")
    }

    override fun pause(tabId: Long) = mediaCommand(tabId, "window.__monoMediaPause && window.__monoMediaPause()")
    override fun skip(tabId: Long, forward: Boolean) = mediaCommand(tabId, "window.__monoMediaSkip && window.__monoMediaSkip($forward)")
    override fun seekTo(tabId: Long, positionMs: Long) =
        mediaCommand(tabId, "window.__monoMediaSeek && window.__monoMediaSeek(${positionMs.coerceAtLeast(0)})")

    private fun mediaCommand(tabId: Long, script: String) {
        core.mainHandler.post {
            val webView = core.webViews[tabId] ?: return@post
            // Commands from the lock screen / Now Bar arrive while the app is in the background: wake the page first.
            webView.resumeTimers()
            webView.onResume()
            runCatching { webView.evaluateJavascript(script, null) }
            pauseBackgroundLater() // it may not start to play (or was told to stop)
        }
    }

    fun togglePlayback(tabId: Long) {
        if (webMedia.state.value?.let { it.tabId == tabId && it.playing } == true) pause(tabId) else play(tabId)
    }

    // --- Sound ---

    /** Mutes / unmutes a tab (kept while the page changes, until unmuted or closed; not saved). */
    fun setMuted(id: Long, muted: Boolean) {
        core.update(id) { it.copy(muted = muted) }
        core.webViews[id]?.let { applyMute(id, it, muted) }
    }

    /**
     * WebViewCompat.setAudioMuted where the WebView supports it (the whole tab, whatever the page does); otherwise
     * every media element of the page is muted by the media script (see WebMediaHub.SCRIPT, `__monoMute`), applied
     * again to each new page ([reapplyFallbackMute]).
     */
    fun applyMute(tabId: Long, webView: WebView, muted: Boolean) {
        if (WebViewSupport.has(WebViewFeature.MUTE_AUDIO)) {
            val done = runCatching { WebViewCompat.setAudioMuted(webView, muted) }.isSuccess
            if (done) return
        }
        syncMuteScript(tabId, webView, muted)
        if (muted || webView.url != null) {
            runCatching { webView.evaluateJavascript(WebMediaHub.muteCall(muted), null) }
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
            WebViewCompat.addDocumentStartJavaScript(webView, WebMediaHub.muteCall(true), setOf("*"))
        }.getOrNull()?.let { muteScripts[tabId] = webView to it }
    }

    /** Without document-start scripts the media script is put in by hand (it ignores a second run), then the mute. */
    fun reapplyFallbackMute(tabId: Long) {
        if (core.tab(tabId)?.muted != true || WebViewSupport.has(WebViewFeature.MUTE_AUDIO)) return
        val webView = core.webViews[tabId] ?: return
        if (!WebViewSupport.has(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            runCatching { webView.evaluateJavascript(WebMediaHub.SCRIPT, null) }
        }
        applyMute(tabId, webView, true)
    }

    /** Drops the mute script bookkeeping of a tab. */
    fun forgetMute(id: Long) {
        muteScripts.remove(id)
    }

    /** Drops any mute script reference pointing at a destroyed WebView (sleep, rebuild, renderer death). */
    fun forgetWebView(webView: WebView) {
        muteScripts.entries.removeAll { it.value.first === webView }
    }

    // --- Full screen video ---

    private val _fullScreen = MutableStateFlow<TabManager.FullScreen?>(null)
    val fullScreen: StateFlow<TabManager.FullScreen?> = _fullScreen.asStateFlow()

    fun showCustomView(tabId: Long, view: android.view.View, callback: WebChromeClient.CustomViewCallback) {
        // Only a tab on screen (either pane of a split) may go full screen (over the whole window); a second request replaces the first.
        if (tabId !in host.visibleTabIds) return callback.onCustomViewHidden()
        _fullScreen.value?.callback?.onCustomViewHidden()
        _fullScreen.value = TabManager.FullScreen(tabId, view, callback)
    }

    fun hideCustomView() {
        _fullScreen.value = null
    }

    /** The user left full screen (back, or switching tabs): tell the page. */
    fun exitFullScreen() {
        val current = _fullScreen.value ?: return
        _fullScreen.value = null
        runCatching { current.callback.onCustomViewHidden() }
    }

    /** The tab on screen that lost its place (a pane went away): a full-screen video of it cannot stay over the window. */
    fun exitFullScreenUnless(visible: Set<Long>) {
        _fullScreen.value?.let { if (it.tabId !in visible) exitFullScreen() }
    }

    // --- The floating video window and picture in picture ---

    private val _floating = MutableStateFlow<Long?>(null)

    /**
     * The tab shown in the floating video window over the browser (its video fills it); the browser below goes on
     * with a copy of that page that does not play by itself, so its comments and links can be read meanwhile.
     */
    val floating: StateFlow<Long?> = _floating.asStateFlow()

    /** The copy opened under the floating window (closed again on expand when it was not used for anything else). */
    private var floatingCopy: Long? = null

    private val _pictureInPicture = MutableStateFlow(false)

    /** The app is a floating video window: only the video is shown. */
    val pictureInPicture: StateFlow<Boolean> = _pictureInPicture.asStateFlow()

    /** The video that a floating window would show: playing, in the current tab. */
    fun pictureInPictureVideo(requirePlaying: Boolean = true): WebMediaState? =
        webMedia.state.value?.takeIf {
            (it.playing || !requirePlaying) && it.isVideo && (it.tabId == core.activeTabId.value || it.tabId == _floating.value) &&
                // A locked private tab never goes into the system window (also not by itself on the home gesture).
                PrivateLock.mayFloat(privateLocked(), core.isPrivate(it.tabId))
        }

    /** Moves the playing video of the current tab into the floating window. False when nothing plays here. */
    fun canFloatVideo(): Boolean =
        webMedia.state.value?.let {
            it.playing && it.isVideo && it.tabId == core.activeTabId.value && it.tabId != _floating.value &&
                PrivateLock.mayFloat(privateLocked(), core.isPrivate(it.tabId))
        } == true

    fun floatVideo(): Boolean {
        if (!canFloatVideo()) return false
        val video = webMedia.state.value ?: return false
        val tab = core.tab(video.tabId) ?: return false
        if (_floating.value != null) closeFloating()
        exitFullScreen()
        // The floating window owns this tab's WebView: it cannot also fill a pane.
        host.endSplitOf(tab)
        _floating.value = tab.id
        core.webViews[tab.id]?.let { web ->
            runCatching { web.evaluateJavascript("window.__monoPip && window.__monoPip(true); window.__monoGuard && window.__monoGuard(true)", null) }
        }
        val copy = host.openCopyOf(tab)
        // The copy shows the page; only the user starts playback there.
        core.webViews[copy]?.settings?.mediaPlaybackRequiresUserGesture = true
        floatingCopy = copy
        return true
    }

    /** Back to the floating tab, full size. The copy goes away when it still shows the same page. */
    fun expandFloating() {
        val id = _floating.value ?: return
        unfloat(id)
        val copy = floatingCopy
        floatingCopy = null
        val source = core.tab(id)
        host.activate(id)
        core.tab(copy ?: return)?.let { c -> if (source != null && c.url == source.url) commands.closeTab(c.id) }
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
        core.webViews[id]?.let { web ->
            runCatching { web.evaluateJavascript("window.__monoPip && window.__monoPip(false); window.__monoGuard && window.__monoGuard(${!appVisible})", null) }
            armPipZoomReset(id)
        }
    }

    /** The floating tab's WebView (for the window); null when there is none. */
    fun floatingWebView(): WebView? = _floating.value?.let { core.webViews[it] }

    fun enterPictureInPicture(): Boolean = core.host?.enterPictureInPicture() == true

    /** The window became (or stopped being) a floating video window: the video fills the page meanwhile. */
    fun onPictureInPicture(active: Boolean) {
        if (_pictureInPicture.value == active) return
        _pictureInPicture.value = active
        host.onPictureInPictureChanged(active)
        guardPlayback(active || !appVisible)
        val tabId = webMedia.state.value?.tabId ?: core.activeTabId.value
        // A page element already in full screen is shown as it is.
        if (active && _fullScreen.value != null) return
        val wholePage = core.settings.pipWholePage
        if (tabId == _floating.value) {
            // The floating window shows only the video; the system window shows the whole page when so set.
            if (wholePage) core.webViews[tabId]?.let { runCatching { it.evaluateJavascript("window.__monoPip && window.__monoPip(${!active})", null) } }
            return
        }
        if (wholePage) return
        core.webViews[tabId]?.let { web ->
            runCatching { web.evaluateJavascript("window.__monoPip && window.__monoPip($active)", null) }
            if (!active) armPipZoomReset(tabId)
        }
    }

    private var pipZoomResetTab: Long? = null
    private var pipZoomResetUntil = 0L

    private fun armPipZoomReset(tabId: Long) {
        pipZoomResetTab = tabId
        pipZoomResetUntil = android.os.SystemClock.elapsedRealtime() + PIP_ZOOM_RESET_WINDOW_MS
    }

    /**
     * Leaving video-only PiP widens the WebView back from the small PiP window to the screen; Chromium WebView
     * scales the visual viewport up during that resize, cropping the page. Undoes that automatic scale jump.
     * Returns true when the scale change was absorbed and reversed.
     */
    fun onScaleChanged(tabId: Long, oldScale: Float, scale: Float, userZoom: Boolean): Boolean {
        if (tabId != pipZoomResetTab) return false
        if (android.os.SystemClock.elapsedRealtime() > pipZoomResetUntil || userZoom) {
            pipZoomResetTab = null
            return false
        }
        if (oldScale > 0f && scale > oldScale * 1.05f) {
            pipZoomResetTab = null
            core.webViews[tabId]?.let { web ->
                val factor = (oldScale / scale).coerceIn(0.02f, 1f)
                web.post { runCatching { web.zoomBy(factor) } }
            }
            return true
        }
        return false
    }

    /** Pages may not pause their own playback while nobody can see them (background, floating window). */
    private fun guardPlayback(on: Boolean) {
        core.webViews.forEach { (id, web) ->
            val guard = on || id == _floating.value
            runCatching { web.evaluateJavascript("window.__monoGuard && window.__monoGuard($guard)", null) }
        }
    }

    /** The floating window was closed (swiped away): like closing a video player, playback stops. */
    fun onPictureInPictureDismissed() {
        if (_floating.value != null) { closeFloating(); return }
        webMedia.state.value?.let { pause(it.tabId) }
    }

    /** A tab is closing: its full screen, floating window and media go. */
    fun onTabClosing(id: Long) {
        if (_fullScreen.value?.tabId == id) exitFullScreen()
        if (_floating.value == id) _floating.value = null
        if (floatingCopy == id) floatingCopy = null
        if (pipZoomResetTab == id) pipZoomResetTab = null
        clearTab(id)
    }

    /** A tab's renderer died: what showed it (full screen, floating window) goes without telling the page. */
    fun onRendererGone(tabId: Long) {
        val inPictureInPicture = _pictureInPicture.value && (_floating.value == tabId || webMedia.state.value?.tabId == tabId)
        webMedia.clear(tabId)
        if (_fullScreen.value?.tabId == tabId) _fullScreen.value = null
        if (_floating.value == tabId) {
            _floating.value = null
            floatingCopy = null // the copy below stays an ordinary tab
        }
        if (floatingCopy == tabId) floatingCopy = null
        if (inPictureInPicture) _pictureInPicture.value = false // nothing left to show in the floating window
        _audible.update { it - tabId }
    }

    // --- Background work: pause what nobody sees, unless it is playing sound or video ---

    // Also media the page never put in the document (new Audio()), tracked by WebMediaHub.SCRIPT.
    private val mediaPlayingScript =
        "(function(){if(window.__monoMediaPlaying)return window.__monoMediaPlaying();var m=document.querySelectorAll('video,audio');for(var i=0;i<m.length;i++){if(!m[i].paused&&!m[i].ended&&!m[i].muted)return true}return false})()"

    /** [onResult] is true when the page plays audible media (a tab playing music must keep playing). */
    fun isPlaying(webView: WebView, onResult: (Boolean) -> Unit) {
        runCatching { webView.evaluateJavascript(mediaPlayingScript) { onResult(it == "true") } }.onFailure { onResult(false) }
    }

    /** A tab that left the screen stops animations and plugins (WebView.onPause) unless it plays media. */
    fun pauseIfSilent(webView: WebView) {
        isPlaying(webView) { playing ->
            val stillHidden = host.visibleTabIds.none { core.webViews[it] === webView }
            if (!playing && stillHidden && core.webViews.containsValue(webView)) webView.onPause()
        }
    }

    /** The app is in front. */
    var appVisible = true
        private set

    /**
     * The app went to the background (or came back; [visible] differs from [appVisible]). In the background JavaScript
     * timers of all tabs are paused (WebView.pauseTimers is process-wide) unless some tab plays media, and the visible
     * tab is paused too.
     */
    fun onAppVisible(visible: Boolean) {
        appVisible = visible
        val webViews = core.webViews
        // The tabs on screen: the active one and, in a shown split, the other pane.
        val shownViews = host.visibleTabIds.mapNotNull { webViews[it] }
        guardPlayback(!visible || _pictureInPicture.value)
        core.mainHandler.removeCallbacks(pauseBackground)
        if (visible) {
            webViews.values.firstOrNull()?.resumeTimers()
            shownViews.forEach { it.onResume() }
            return
        }
        pauseUnlessPlaying()
    }

    private val pauseBackground = Runnable { if (!appVisible) pauseUnlessPlaying() }

    /** Playback in the background stopped or was just touched: once it has settled, pages that play nothing are paused again. */
    private fun pauseBackgroundLater() {
        if (appVisible) return
        core.mainHandler.removeCallbacks(pauseBackground)
        core.mainHandler.postDelayed(pauseBackground, BACKGROUND_SETTLE_MS)
    }

    /** Pauses the tabs on screen and every tab's timers unless some page plays media; the app is in the background. */
    private fun pauseUnlessPlaying() {
        val webViews = core.webViews
        val shownViews = host.visibleTabIds.mapNotNull { webViews[it] }
        val live = webViews.values.toList()
        if (live.isEmpty()) return
        var pending = live.size
        var anyPlaying = false
        live.forEach { webView ->
            isPlaying(webView) { playing ->
                anyPlaying = anyPlaying || playing
                if (--pending == 0 && !appVisible && !anyPlaying) {
                    // The answer is asynchronous: the WebView may have been closed or destroyed (Exit) meanwhile.
                    shownViews.forEach { shown -> if (webViews.values.any { it === shown }) shown.onPause() }
                    webViews.values.firstOrNull()?.pauseTimers()
                }
            }
        }
    }

    private companion object {
        /** Long enough for the next track of a playlist to start. */
        const val BACKGROUND_SETTLE_MS = 10_000L
        /** Window after leaving PiP during which Chromium's automatic resize-zoom is undone. */
        const val PIP_ZOOM_RESET_WINDOW_MS = 2_000L
    }
}
