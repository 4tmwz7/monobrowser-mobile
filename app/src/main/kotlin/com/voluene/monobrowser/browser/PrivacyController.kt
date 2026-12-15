package com.voluene.monobrowser.browser

import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewDatabase
import com.voluene.monobrowser.MonoApp
import com.voluene.monobrowser.R
import com.voluene.monobrowser.data.HistoryDb
import com.voluene.monobrowser.settings.ClearOnExit
import com.voluene.monobrowser.settings.SiteThemes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Wiping browsing data: "Clear browsing data" in the settings, the history / cookies / cache / storage part of "Clear
 * data on exit" (the tab part stays in [TabManager]: it closes tabs), and what the end of a private session removes.
 * Main thread only; WebView data APIs work asynchronously.
 */
internal class PrivacyController(
    private val core: TabCore,
    private val monoApp: MonoApp,
    private val pool: WebViewPool,
    private val privateSession: PrivateSession,
    private val historyRecorder: HistoryRecorder,
    private val siteThemes: SiteThemes,
    private val zoomControl: ZoomController,
    private val loadGuard: LoadGuard,
) {
    /** "Clear browsing data": history is wiped on a background thread, WebView data on the main thread. */
    fun clearBrowsingData(history: Boolean, cookies: Boolean, cache: Boolean, siteStorage: Boolean, silent: Boolean) {
        if (history) {
            core.scope.launch(Dispatchers.IO) { historyRecorder.clear() }
            monoApp.siteCost.reset() // the sites' cost numbers are a record of the sites visited too
        }
        clearWebData(cookies, cache, siteStorage)
        if (!silent) core.toast(R.string.settings_clear_done)
    }

    /**
     * Cookies, cache and site storage of normal tabs (main thread; the WebView APIs work asynchronously): the default
     * profile and, with separate identities, the profile of every site.
     */
    fun clearWebData(cookies: Boolean, cache: Boolean, siteStorage: Boolean) {
        if (cookies) {
            removeAllCookies()
            ProfileData.removeCookies(::trackExit)
        }
        if (cache) {
            ProfileData.clearCaches(core.app) { name -> core.webViews.values.firstOrNull { pool.profileNameOf(it) == name } }
            val live = core.webViews.entries.firstOrNull { (id, webView) -> core.tab(id)?.isPrivate == false && pool.profileNameOf(webView) == null }?.value
            if (live != null) {
                live.clearCache(true)
            } else {
                // No normal tab has a WebView right now: a throwaway one reaches the shared HTTP cache.
                WebView(core.app).apply { clearCache(true); destroy() }
            }
        }
        if (siteStorage) {
            WebStorage.getInstance().deleteAllData()
            ProfileData.deleteStorage()
            WebViewDatabase.getInstance(core.app).clearHttpAuthUsernamePassword()
            core.webViews.values.forEach { it.clearFormData() }
        }
    }

    /** The history and site icons go on the app's persist lane (the ViewModel is cleared right after an exit). */
    fun clearHistoryInBackground() {
        val app = core.app
        val icons = historyRecorder.favicons
        monoApp.siteCost.reset()
        monoApp.persistScope.launch {
            runCatching { HistoryDb(app).use { it.clear() } }
            runCatching { icons.clear() }
            // On this lane, which an Exit drains before the process ends.
            com.voluene.monobrowser.widget.WidgetUpdates.renderNow(app, com.voluene.monobrowser.widget.WidgetKind.TILES)
        }
    }

    /** Called after the last private tab is closed. */
    fun onPrivateSessionEnded() {
        privateSession.onSessionEnded()
        siteThemes.clearPrivate()
        zoomControl.clearPrivate()
        loadGuard.clearPrivate()
        if (pool.hasPrivateProfile) {
            // Deleting a profile requires that no WebView uses it (all private WebViews are destroyed by now).
            pool.deletePrivateProfile()
        } else if (core.settings.privateClearShared) {
            // No separate profile: private tabs shared the cookie jar and storage with normal tabs. The user chose to
            // delete ALL of it when the private session ends (signs out of sites in normal tabs as well).
            clearSharedWebData()
        }
    }

    /** All cookies and site storage of the shared (default) WebView profile. */
    fun clearSharedWebData() {
        removeAllCookies()
        runCatching { WebStorage.getInstance().deleteAllData() }
    }

    /** Cookies off and flushed; an explicit Exit ends the process only after that (see MonoApp.endAfterExit). */
    private fun trackExit(done: CompletableDeferred<Unit>) {
        monoApp.exitWaits.removeAll { it.isCompleted }
        monoApp.exitWaits += done
    }

    private fun removeAllCookies() {
        val done = CompletableDeferred<Unit>()
        trackExit(done)
        runCatching {
            CookieManager.getInstance().removeAllCookies {
                runCatching { CookieManager.getInstance().flush() }
                done.complete(Unit)
            }
        }.onFailure { done.complete(Unit) }
    }

    /** The plan of "Clear data on exit" for the current settings. */
    fun exitPlan(): ClearOnExit.Plan = ClearOnExit.plan(core.settings.clearOnExit)
}
