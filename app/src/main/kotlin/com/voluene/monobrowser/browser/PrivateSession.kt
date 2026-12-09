package com.voluene.monobrowser.browser

import android.os.SystemClock
import com.voluene.monobrowser.MonoApp
import com.voluene.monobrowser.R
import com.voluene.monobrowser.settings.AppSettings
import com.voluene.monobrowser.ui.browser.showsStartPage
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** What [PrivateSession] needs from the facade. */
internal interface PrivateHost {
    /** The tabs on screen (the active one and a shown split's other pane). */
    val visibleTabIds: Set<Long>

    /** The tab playing in the floating video window, if any. */
    val floatingTabId: Long?

    /** The tab whose media the notification / lock screen shows, if any. */
    val mediaTabId: Long?

    /** Pauses the media of a tab. */
    fun pauseMedia(tabId: Long)
}

/**
 * The private-tab lock and window protection: whether private tabs are locked (biometrics / screen lock, see
 * [PrivateLock]), the lock pane, the delay clock (background and picture in picture), FLAG_SECURE ([secureWindow]) and
 * the "nothing covers the page" test for drops. Main thread only.
 */
internal class PrivateSession(
    private val core: TabCore,
    private val monoApp: MonoApp,
    private val host: PrivateHost,
    settings: StateFlow<AppSettings>,
    floating: StateFlow<Long?>,
    split: StateFlow<SplitPair?>,
    splitAllowed: StateFlow<Boolean>,
) {
    /** Private tabs are locked; the lock pane covers a private tab. */
    private val _locked = MutableStateFlow(false)
    val locked: StateFlow<Boolean> = _locked.asStateFlow()

    /** Android 8-9 reported a screen lock but gave no screen to confirm it: the pane explains and offers the settings. */
    private val _noCredential = MutableStateFlow(false)
    val noCredential: StateFlow<Boolean> = _noCredential.asStateFlow()

    /**
     * A surface of the browser screen shows private tabs over a normal tab (tab switcher, palette, swipe preview; see
     * [PrivateLock.surfaceShowsPrivate]). Set by the screen; feeds [secureWindow].
     */
    private val surface = MutableStateFlow(false)

    fun setSurface(shown: Boolean) { surface.value = shown }

    /** The window must be FLAG_SECURE (a private page or private tabs are on screen and the setting is on). */
    val secureWindow: StateFlow<Boolean> = combine(
        core.tabs, core.activeTabId, combine(core.glance, floating, ::Pair),
        combine(surface, settings, ::Pair),
        combine(split, splitAllowed, ::Pair),
    ) { tabs, active, (glance, floating), (surface, s), (split, splitAllowed) ->
        // Either pane of a shown split being private protects the whole window (FLAG_SECURE is per window).
        val visible = SplitOps.visibleIds(active, split, splitAllowed)
        PrivateLock.secureWindow(
            s.privateSecure, tabs.any { it.id in visible && it.isPrivate }, glance?.isPrivate == true,
            floatingPrivate = floating != null && tabs.any { it.id == floating && it.isPrivate },
            surfacePrivate = surface,
        )
    }.distinctUntilChanged().stateIn(core.scope, SharingStarted.Eagerly, false)

    /**
     * The lock pane is on screen (set by the browser screen): keys never reach the page below it (MainActivity swallows
     * them, Back leaves the pane).
     */
    @Volatile var lockPaneShown = false
        private set

    fun onLockPaneShown(shown: Boolean) {
        lockPaneShown = shown
        // A private page that had the keyboard focus must not keep receiving typed text under the pane.
        if (shown) idsOnScreen().forEach { id -> core.webViews[id]?.let { runCatching { it.clearFocus() } } }
    }

    /** A full-screen overlay or video is over the pages (set by the browser screen): no page takes a drop meanwhile. */
    @Volatile private var pagesCovered = false

    fun setPagesCovered(covered: Boolean) { pagesCovered = covered }

    /**
     * Whether a drag may land on the page of [tabId] ([MonoWebView.acceptsDrops]): the page is on screen and nothing
     * covers it - not the start page of its tab, an overlay, the lock pane - so a drop meant for the cover (the start
     * page's own drop target, the tab bar) never reaches a hidden page, and nothing is granted to it.
     */
    fun pageAcceptsDrop(tabId: Long): Boolean {
        if (pagesCovered || lockPaneShown) return false
        val tab = core.tab(tabId) ?: return false
        if (tabId == core.glance.value?.id) return true
        return tabId in host.visibleTabIds && !tab.showsStartPage()
    }

    private fun idsOnScreen(): List<Long> =
        (host.visibleTabIds + listOfNotNull(core.glance.value?.id, host.floatingTabId)).filter { core.isPrivate(it) }

    fun onNoScreenLockConfirm() { _noCredential.value = true }

    /** Elapsed-realtime when the app last went to the background (0 = in front / never). */
    private var backgroundSince = 0L

    /** A system unlock prompt is up: the app "leaving" for it (Android 8-9 confirm screen) must not lock again. */
    private var authenticating = false

    /** Asks for biometrics / the screen lock and unlocks private tabs on success. */
    fun unlock() {
        if (!_locked.value || authenticating) return
        val activity = core.host ?: return
        authenticating = true
        activity.authenticate(core.str(R.string.private_lock_prompt)) { ok ->
            authenticating = false
            if (ok) {
                _locked.value = false
                _noCredential.value = false
                monoApp.readAloudIfStarted?.privateLocked = false
            }
        }
    }

    /** The Activity went away with a prompt up: no answer will come, a new prompt must be possible. */
    fun onAuthenticationAbandoned() {
        authenticating = false
    }

    /** Locks private tabs now; private videos on screen (floating window, picture in picture) stop playing. */
    private fun lock() {
        if (_locked.value) return
        _locked.value = true
        // A private article being read aloud stops too (and cannot be resumed from the lock screen meanwhile).
        monoApp.readAloudIfStarted?.let { player ->
            player.privateLocked = true
            if (player.state.value.private) player.pause()
        }
        host.floatingTabId?.let { id -> if (core.isPrivate(id)) host.pauseMedia(id) }
        host.mediaTabId?.let { id -> if (core.isPrivate(id)) host.pauseMedia(id) }
    }

    /** The private session ended (last private tab and Glance closed): nothing left to lock. */
    fun onSessionEnded() {
        _locked.value = false
        _noCredential.value = false
        monoApp.readAloudIfStarted?.privateLocked = false
    }

    /** Since when the app is a picture-in-picture window (0 = it is not); the lock delay runs meanwhile. */
    private var pipSince = 0L
    private var pipCarry = 0L
    private var pipEndedAt = 0L
    private var pipLockJob: Job? = null

    private fun lockIfDue(since: Long) {
        val s = core.settings
        val hasPrivate = core.tabs.value.any { it.isPrivate } || core.glance.value?.isPrivate == true
        if (PrivateLock.shouldLock(s.privateLock, hasPrivate, since, SystemClock.elapsedRealtime(), s.privateLockDelaySec)) lock()
    }

    /**
     * Picture in picture keeps the activity started (no onStop), so the lock delay is timed here: the window counts as
     * time away, and private tabs lock while it is still up.
     */
    fun pipClock(active: Boolean) {
        pipLockJob?.cancel()
        pipLockJob = null
        val now = SystemClock.elapsedRealtime()
        if (active) {
            if (authenticating) return
            pipSince = now
            val s = core.settings
            if (!s.privateLock) return
            val since = pipSince
            pipLockJob = core.scope.launch {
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

    /** The app went to the background ([visible] = false) or came back: starts / ends the delay clock. */
    fun onAppVisible(visible: Boolean) {
        if (!visible) {
            if (!authenticating) backgroundSince = PrivateLock.awaySince(SystemClock.elapsedRealtime(), pipSince, pipCarry, pipEndedAt)
        } else {
            lockIfDue(backgroundSince)
            backgroundSince = 0L
        }
    }
}
