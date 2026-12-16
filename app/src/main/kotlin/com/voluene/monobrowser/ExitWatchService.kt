package com.voluene.monobrowser

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import com.voluene.monobrowser.settings.ClearOnExit
import kotlinx.coroutines.launch

/**
 * "Clear data on exit" when the app is swiped away from Recents: a plain (not foreground) started service gets
 * [onTaskRemoved]. Started from [MainActivity.onStart] while the setting is on (an app in front may start services),
 * stopped when it is turned off. Android stops idle background services of an app a while after it leaves the screen;
 * a swipe after that is not seen (the data is then left as it is, like after the system killing the app).
 */
class ExitWatchService : Service() {
    private var plan: List<String> = emptyList()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        plan = intent?.getStringArrayListExtra(EXTRA_PLAN)?.toList() ?: plan
        if (!ClearOnExit.enabled(plan)) stopSelf()
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val app = application as MonoApp
        // The browser is still alive: it clears its own state (tabs in memory too). Otherwise only what is on disk.
        val handled = runCatching { app.exitCleaner?.invoke() == true }.getOrDefault(false)
        if (!handled) clearOffline(app, ClearOnExit.plan(plan))
        // Leave time for the asynchronous parts (cookies, history on IO) before the process may go.
        android.os.Handler(mainLooper).postDelayed({ stopSelf() }, STOP_DELAY_MS)
        super.onTaskRemoved(rootIntent)
    }

    private fun clearOffline(app: MonoApp, plan: ClearOnExit.Plan) {
        if (plan.cookies) runCatching { CookieManager.getInstance().removeAllCookies { CookieManager.getInstance().flush() } }
        if (plan.siteStorage) runCatching { WebStorage.getInstance().deleteAllData() }
        if (plan.cache) runCatching { WebView(app).apply { clearCache(true); destroy() } }
        // The profiles of separate site identities (nothing alive here: no WebView of the browser is running).
        if (plan.cookies) com.voluene.monobrowser.browser.ProfileData.removeCookies { }
        if (plan.siteStorage) com.voluene.monobrowser.browser.ProfileData.deleteStorage()
        if (plan.cache) com.voluene.monobrowser.browser.ProfileData.clearCaches(app) { null }
        if (plan.history) app.persistScope.launch {
            runCatching { com.voluene.monobrowser.data.HistoryDb(app).use { it.clear() } }
            runCatching { com.voluene.monobrowser.browser.FaviconStore(java.io.File(app.filesDir, "favicons")).clear() }
            com.voluene.monobrowser.widget.WidgetUpdates.renderNow(app, com.voluene.monobrowser.widget.WidgetKind.TILES)
        }
        // Page thumbnails show the pages visited and the tabs that were open (no capture can run: nothing is alive).
        if (plan.history || plan.cache || plan.tabs) app.persistScope.launch {
            runCatching { com.voluene.monobrowser.browser.ThumbnailStore.directory(app).listFiles()?.forEach { it.delete() } }
        }
        if (plan.tabs) {
            val store = com.voluene.monobrowser.data.SessionStore(app.filesDir)
            val known = app.latestSession
            if (known != null) app.latestSession = ClearOnExit.withoutTabs(known)
            // After any session write still queued (the session lane is serial). Workspaces stay; only tabs go.
            app.sessionScope.launch {
                val cleared = ClearOnExit.withoutTabs(known ?: store.load())
                store.save(cleared)
                if (known == null) android.os.Handler(android.os.Looper.getMainLooper()).post {
                    if (app.latestSession == null) app.latestSession = cleared
                }
            }
            app.persistScope.launch { store.pruneTabStates(emptySet()) }
        }
        // A private session left behind (its tabs are gone with the process): cookies and storage go too.
        if (plan.any && androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.MULTI_PROFILE)) {
            runCatching { androidx.webkit.ProfileStore.getInstance().deleteProfile(com.voluene.monobrowser.browser.PRIVATE_PROFILE_NAME) }
        }
    }

    companion object {
        private const val EXTRA_PLAN = "plan"
        private const val STOP_DELAY_MS = 3_000L

        /** The user exited through the app (it has cleared already): no second pass when the task goes away. */
        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, ExitWatchService::class.java)) }
        }

        /** Keeps the watcher in step with the setting (called while the app is in front). */
        fun sync(context: Context, clearOnExit: List<String>) {
            val intent = Intent(context, ExitWatchService::class.java)
            runCatching {
                if (ClearOnExit.enabled(clearOnExit)) {
                    context.startService(intent.putStringArrayListExtra(EXTRA_PLAN, ArrayList(clearOnExit)))
                } else {
                    context.stopService(intent)
                }
            }
        }
    }
}
