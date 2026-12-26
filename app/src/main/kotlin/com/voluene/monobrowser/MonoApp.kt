package com.voluene.monobrowser

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Process
import android.webkit.CookieManager
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewFeature
import com.voluene.monobrowser.browser.WebViewSupport
import com.voluene.monobrowser.download.DownloadProgressService
import com.voluene.monobrowser.update.UpdateManager
import com.voluene.monobrowser.util.CrashRecorder
import com.voluene.monobrowser.util.LocaleHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield

class MonoApp : Application() {
    private val updaterLazy = lazy { UpdateManager(this) }

    /** Self-updater; process-wide so the install result receiver can reach it. */
    val updater: UpdateManager by updaterLazy

    /** [updater] if already initialized (avoids constructing UpdateManager before first frame). */
    val updaterIfStarted: UpdateManager? get() = if (updaterLazy.isInitialized()) updater else null

    private val readAloudLazy = lazy {
        com.voluene.monobrowser.reader.ReadAloud(this).also { com.voluene.monobrowser.widget.WidgetUpdates.watchReadAloud(this, it.state) }
    }

    /** Read aloud: process-wide, so reading continues after reader view closes (see ReadAloudService). */
    val readAloud: com.voluene.monobrowser.reader.ReadAloud by readAloudLazy

    /** [readAloud] if something already used it (null otherwise: no TextToSpeech engine is started just to ask). */
    val readAloudIfStarted: com.voluene.monobrowser.reader.ReadAloud? get() = if (readAloudLazy.isInitialized()) readAloud else null

    /** Userscripts (Settings → Pages → Userscripts); process-wide, loaded once on the persist lane. */
    val userscripts: com.voluene.monobrowser.userscripts.UserscriptStore by lazy {
        com.voluene.monobrowser.userscripts.UserscriptStore(java.io.File(filesDir, "userscripts"), persistScope)
    }

    /** Blocked requests of normal tabs, today and in total (small file on the persist lane; not backed up). */
    val blockStats: com.voluene.monobrowser.adblock.BlockStats by lazy {
        com.voluene.monobrowser.adblock.BlockStats(java.io.File(filesDir, "block-stats.json"), persistScope)
    }

    /** Per-site cost of pages (data, CPU, battery estimates) of normal tabs, kept 30 days (small file on the persist lane; not backed up). */
    val siteCost: com.voluene.monobrowser.cost.SiteCostStore by lazy {
        com.voluene.monobrowser.cost.SiteCostStore(java.io.File(java.io.File(filesDir, "cost"), "site-cost.json"), persistScope)
    }

    /**
     * Handoff to paired devices and live co-browsing (Settings -> Devices): settings, pairing and connections live here, so
     * they outlive the browser screen. Nothing listens on the network until the user turns the feature on.
     */
    val handoff: com.voluene.monobrowser.handoff.HandoffService by lazy { com.voluene.monobrowser.handoff.HandoffService(this) }

    /**
     * Downloads the app does itself (they can be paused); null before Android 10, where the system's DownloadManager does
     * them all. Process-wide: a download goes on without the browser screen.
     */
    val downloadEngine: com.voluene.monobrowser.download.DownloadEngine? by lazy {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) null
        else com.voluene.monobrowser.download.DownloadEngine(
            java.io.File(filesDir, "downloads-own.json"), com.voluene.monobrowser.download.MediaStoreFiles(this),
            CoroutineScope(SupervisorJob() + Dispatchers.IO), online = { com.voluene.monobrowser.util.Network.isOnline(this) },
            onChanged = { com.voluene.monobrowser.widget.WidgetUpdates.refresh(this, com.voluene.monobrowser.widget.WidgetKind.DOWNLOADS) },
            profileCookies = ::profileCookies,
            transferLock = com.voluene.monobrowser.download.DeviceTransferLock(this),
        ).also { engine -> MainScope().launch { engine.finished.collect { com.voluene.monobrowser.download.DownloadResult.notify(this@MonoApp, it) } } }
    }

    /** The cookies of a WebView profile (a download that goes on without its tab); null when the profile is gone. */
    private suspend fun profileCookies(profile: String): ((String) -> String?)? {
        val jar = withContext(Dispatchers.Main) {
            runCatching {
                if (WebViewSupport.has(WebViewFeature.MULTI_PROFILE)) ProfileStore.getInstance().getProfile(profile)?.cookieManager
                else CookieManager.getInstance().takeIf { profile == com.voluene.monobrowser.download.DownloadEngine.DEFAULT_PROFILE }
            }.getOrNull()
        } ?: return null
        return { url -> jar.getCookie(url) }
    }

    /** Media playing in pages, for WebMediaService. */
    val webMedia: com.voluene.monobrowser.media.WebMediaHub by lazy { com.voluene.monobrowser.media.WebMediaHub(this) }

    /** Browsing history database; process-wide so TabManager and home-screen widgets share one SQLiteOpenHelper. */
    val historyDb: com.voluene.monobrowser.data.HistoryDb by lazy { com.voluene.monobrowser.data.HistoryDb(this) }

    /**
     * Background writer for the tab state files (`tabstate/<id>.bin`): writes, deletes, prunes and the reads of woken tabs
     * run in the order they were asked for (a prune or a read never overtakes a blob write) and outlive the ViewModel,
     * so the `flush` in `onStop` does not have to block the main thread.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    /**
     * Its own ordered lane for `session.json` (a newer session never gets overwritten by an older one): the small,
     * important file never waits behind hundreds of KB of tab state blobs.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    /** Backup export / import: outlives the screen and the Activity (runs on main, does its file work on IO). */
    val backupScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /**
     * The newest session handed to [sessionScope] in this process (main thread only). A TabManager created later in the
     * same process (Back closed the Activity, the app was reopened) starts from this instead of `session.json`, which
     * may still be being written.
     */
    var latestSession: com.voluene.monobrowser.data.SessionData? = null

    /** One-shot cold-start preloads kicked off in [onCreate] so IO overlaps with Activity creation. */
    private var preloadedSettings: Deferred<Pair<com.voluene.monobrowser.settings.AppSettings, Boolean>>? = null
    private var preloadedSession: Deferred<com.voluene.monobrowser.data.SessionData?>? = null

    /** Consumes the startup preload of `settings.json` (Android 13+; null if already consumed or pre-33). */
    fun consumePreloadedSettings(): Pair<com.voluene.monobrowser.settings.AppSettings, Boolean>? {
        val deferred = preloadedSettings ?: return null
        preloadedSettings = null
        return runBlocking { deferred.await() }
    }

    /** Consumes the startup preload of `session.json`; falls back to [fallback] if already consumed. */
    fun consumePreloadedSession(fallback: () -> com.voluene.monobrowser.data.SessionData?): com.voluene.monobrowser.data.SessionData? {
        val deferred = preloadedSession
        if (deferred != null) {
            preloadedSession = null
            return runBlocking { deferred.await() }
        }
        return fallback()
    }

    /** The browser UI of this process has begun its launch (counted once, see [CrashRecorder.beginLaunch]). */
    var launchBegun = false

    /** This process's launch got past its first frame (see MainActivity.onFirstFrame). */
    var launchFinished = false

    /**
     * The last launches never got going: tabs are kept but not restored (see `StartupGuard`). Cleared once this launch
     * has settled (MainActivity), so a TabManager created later in the process starts normally.
     */
    var safeStart = false

    /** The safe-start tab and message were shown (once per process, not again for every new TabManager). */
    var safeStartAnnounced = false

    /**
     * "Clear data on exit" of the live TabManager (it registers itself while it exists). The Recents watcher
     * ([ExitWatchService]) calls it when the app is swiped away; without a manager the service clears on its own.
     */
    @Volatile var exitCleaner: (() -> Boolean)? = null

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(if (com.voluene.monobrowser.pdf.PdfService.isIsolated()) base else LocaleHelper.wrap(base)) // Android < 13: per-app language
    }

    override fun onCreate() {
        super.onCreate()
        if (com.voluene.monobrowser.pdf.PdfService.isIsolated()) return // draws PDFs, has no access to the app's files
        CrashRecorder.install(this) // local file only, see Settings -> About
        preloadStartupFiles()
        handoff.start() // brings the feature back only when the user left it on
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                liveActivities++
                // Opened again before the exit finished: the process stays.
                exitJob?.cancel()
                exitJob = null
                exiting = false
            }
            override fun onActivityDestroyed(activity: Activity) {
                liveActivities--
                if (liveActivities == 0) uiGoneAt = android.os.SystemClock.elapsedRealtime()
                if (BuildConfig.DEBUG) android.util.Log.d("MonoExit", "destroyed ${activity.javaClass.simpleName}, live=$liveActivities")
            }
            override fun onActivityStarted(activity: Activity) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
        })
    }

    /**
     * Memory-trim callbacks are not passed on (to WebView's own listener among others) once the user chose Exit, and
     * while there is no browser UI in this process (no Activity and no TabManager, whose onCleared destroyed every
     * WebView): the process is about to end, there is nothing to give back. Reason: Android System WebView 149
     * (emulator API 37) dies with SIGILL inside its own global onTrimMemory for TRIM_MEMORY_BACKGROUND (40), which is
     * exactly what Exit (finishAndRemoveTask) delivers right away. The same crash happens with Home +
     * `am send-trim-memory <pkg> BACKGROUND` and in release 0.2.2, so it is a WebView bug, not ours; outside Exit the
     * trim is passed on as usual (MainActivity trims previews and background tabs itself).
     */
    @Deprecated("Deprecated in Java")
    override fun onTrimMemory(level: Int) {
        if (BuildConfig.DEBUG) android.util.Log.d("MonoExit", "trim $level activities=$liveActivities manager=${exitCleaner != null} exiting=$exiting")
        // The UI-less window is bounded: a process kept alive afterwards by a service (download, read aloud) gets its
        // trims again.
        val uiJustGone = liveActivities == 0 && exitCleaner == null &&
            android.os.SystemClock.elapsedRealtime() - uiGoneAt < UI_GONE_QUIET_MS
        if (exiting || uiJustGone) return
        @Suppress("DEPRECATION")
        super.onTrimMemory(level)
    }

    // --- Explicit Exit: end the process once everything is saved ---

    /** Activities alive in this process (main thread). */
    private var liveActivities = 0

    /** When the last Activity went away (elapsed-realtime): trims stay quiet for a moment after it, see [onTrimMemory]. */
    private var uiGoneAt = 0L

    private var exitJob: Job? = null

    /** Menu → Exit is in progress (main thread): trims are no longer passed on, see [onTrimMemory]. */
    private var exiting = false

    /** Called by Exit before the task is removed (the trim that removal causes arrives right after). */
    fun beginExit() {
        exiting = true
    }

    /**
     * Asynchronous parts of "Clear data on exit" that must finish before the process may end (cookie removal and its
     * flush). Main thread only; collected by [endAfterExit].
     */
    val exitWaits = mutableListOf<Deferred<*>>()

    /**
     * Menu → Exit: after the task is gone, waits (bounded by [EXIT_DRAIN_MS], never on the main thread) until the
     * Activity is destroyed (its ViewModel's last save is queued in onCleared), both write lanes have drained and the
     * cookie clearing has flushed, stops the media services, then ends the process. Chromium's WebView crashed
     * (SIGILL in its own onTrimMemory) in a cached process whose WebViews had all been destroyed (emulator, API 37);
     * a process that ends right away never reaches that. Nothing ends when the app is opened again meanwhile, when a
     * download is running (its progress notification lives here) or when the wait times out (the process then just
     * stays cached, like before).
     */
    fun endAfterExit() {
        val waits = exitWaits.toList()
        exitWaits.clear()
        exitJob?.cancel()
        exitJob = MainScope().launch {
            val drained = withTimeoutOrNull(EXIT_DRAIN_MS) {
                while (liveActivities > 0) delay(EXIT_POLL_MS)
                yield() // onCleared runs inside the Activity's destroy; its saves are queued after this point
                waits.forEach { it.await() }
                // onCleared's own waits (the shared-data wipe of private tabs on old WebViews).
                val late = exitWaits.toList()
                exitWaits.clear()
                late.forEach { it.await() }
                persistScope.launch {}.join()
                sessionScope.launch {}.join()
                true
            } == true
            if (BuildConfig.DEBUG) android.util.Log.d("MonoExit", "drain done=$drained live=$liveActivities downloads=${DownloadProgressService.running}")
            if (!drained || liveActivities > 0 || DownloadProgressService.running || downloadEngine?.busy == true) {
                // The process stays: trims are passed on again (they were held back only because it was ending).
                exiting = false
                return@launch
            }
            if (readAloudLazy.isInitialized()) {
                runCatching { readAloud.stop() }
                // Now: the watcher's delayed refresh would not run before the kill below.
                com.voluene.monobrowser.widget.WidgetUpdates.renderNow(this@MonoApp, com.voluene.monobrowser.widget.WidgetKind.READ_ALOUD)
            }
            runCatching { stopService(Intent(this@MonoApp, ReadAloudService::class.java)) }
            runCatching { stopService(Intent(this@MonoApp, WebMediaService::class.java)) }
            runCatching { stopService(Intent(this@MonoApp, ExitWatchService::class.java)) }
            if (BuildConfig.DEBUG) android.util.Log.d("MonoExit", "drained, ending the process")
            Process.killProcess(Process.myPid())
        }
    }

    private fun preloadStartupFiles() {
        val preloadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            preloadedSettings = preloadScope.async {
                val file = java.io.File(filesDir, "settings.json")
                val decoded = file.takeIf { it.isFile }?.let {
                    runCatching { com.voluene.monobrowser.settings.SettingsCodec.decode(it.readText()) }.getOrNull()
                }
                if (decoded != null) decoded to true else com.voluene.monobrowser.settings.AppSettings() to false
            }
        }
        preloadedSession = preloadScope.async {
            com.voluene.monobrowser.data.SessionStore(filesDir).load()
        }
    }

    private companion object {
        const val EXIT_DRAIN_MS = 3_000L
        const val EXIT_POLL_MS = 20L
        const val UI_GONE_QUIET_MS = 10_000L
    }
}
