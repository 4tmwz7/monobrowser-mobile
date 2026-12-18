package com.voluene.monobrowser

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import com.voluene.monobrowser.browser.PictureInPicture
import android.webkit.WebChromeClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import com.voluene.monobrowser.browser.ActivityHost
import com.voluene.monobrowser.browser.IncomingIntent
import com.voluene.monobrowser.browser.IncomingRequest
import com.voluene.monobrowser.browser.TabManager
import com.voluene.monobrowser.ui.browser.BrowserScreen
import com.voluene.monobrowser.settings.AppLanguage
import com.voluene.monobrowser.ui.theme.MonoTheme
import com.voluene.monobrowser.util.LocaleHelper
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** `ACTION_CREATE_DOCUMENT` with the MIME type chosen per call (the stock contract fixes it at registration). */
private class CreateDocumentWithType : androidx.activity.result.contract.ActivityResultContract<Pair<String, String>, Uri?>() {
    override fun createIntent(context: Context, input: Pair<String, String>) =
        Intent(Intent.ACTION_CREATE_DOCUMENT).setType(input.second).addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_TITLE, input.first)

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        intent.takeIf { resultCode == android.app.Activity.RESULT_OK }?.data
}

@androidx.compose.runtime.Immutable
private data class ThemeInput(
    val themeId: String,
    val themeMode: com.voluene.monobrowser.settings.ThemeMode,
    val customTheme: com.voluene.monobrowser.settings.CustomTheme?,
    val cornerRounding: Int,
    val blurStrength: Int,
    val uiStyle: com.voluene.monobrowser.settings.UiStyle,
    val appPalette: com.voluene.monobrowser.settings.AppPalette,
)

class MainActivity : ComponentActivity(), ActivityHost {
    private companion object {
        /** How long after the first frame a launch counts as finished for the startup-loop guard. */
        const val LAUNCH_SETTLED_MS = 5_000L
        /** Drops with files whose read permission is kept at once (see [dropPermissions]). */
        const val MAX_DROP_GRANTS = 16
    }

    private val tabManager: TabManager by viewModels()

    private var documentResult: ((Uri?) -> Unit)? = null
    private var shownLanguage: AppLanguage = AppLanguage.SYSTEM
    private var fileChooserResult: ((Array<Uri>?) -> Unit)? = null
    private var permissionResult: ((Map<String, Boolean>) -> Unit)? = null

    private val fileChooser = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val callback = fileChooserResult
        fileChooserResult = null
        callback?.invoke(WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data))
    }

    private val openDocument = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val callback = documentResult
        documentResult = null
        callback?.invoke(uri)
    }

    private var documentsResult: ((List<Uri>) -> Unit)? = null

    private val openDocuments = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val callback = documentsResult
        documentsResult = null
        callback?.invoke(uris)
    }

    private val pickImage = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val callback = documentResult
        documentResult = null
        callback?.invoke(uri)
    }

    private val createDocument = registerForActivityResult(CreateDocumentWithType()) { uri ->
        val callback = documentResult
        documentResult = null
        callback?.invoke(uri)
    }

    private var authResult: ((Boolean) -> Unit)? = null

    /** Android 8-9: the screen lock's own confirm screen (BiometricPrompt with a device credential needs Android 10). */
    private val confirmCredential = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val callback = authResult
        authResult = null
        callback?.invoke(result.resultCode == android.app.Activity.RESULT_OK)
    }

    override fun authenticate(title: String, onResult: (Boolean) -> Unit) {
        val keyguard = getSystemService(android.app.KeyguardManager::class.java)
        // No screen lock: there is nothing to prove (Settings says the lock needs one).
        if (keyguard == null || !keyguard.isDeviceSecure) return onResult(true)
        if (authResult != null) return // one prompt at a time
        if (BuildConfig.DEBUG) android.util.Log.d("MonoLock", "authenticate (sdk ${Build.VERSION.SDK_INT}, resumed=${resumed.value})")
        authResult = onResult
        val finish = { ok: Boolean ->
            val callback = authResult
            authResult = null
            callback?.invoke(ok)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val builder = android.hardware.biometrics.BiometricPrompt.Builder(this).setTitle(title)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                builder.setAllowedAuthenticators(
                    android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_WEAK or
                        android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL,
                )
            } else {
                @Suppress("DEPRECATION")
                builder.setDeviceCredentialAllowed(true)
            }
            runCatching {
                builder.build().authenticate(
                    android.os.CancellationSignal(), mainExecutor,
                    object : android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(result: android.hardware.biometrics.BiometricPrompt.AuthenticationResult?) { finish(true) }
                        override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                            if (BuildConfig.DEBUG) android.util.Log.d("MonoLock", "auth error $errorCode $errString")
                            finish(false)
                        }
                    },
                )
            }.onFailure {
                if (BuildConfig.DEBUG) android.util.Log.w("MonoLock", "prompt failed", it)
                // The screen lock's own confirm screen still works where the prompt is refused.
                @Suppress("DEPRECATION")
                val intent = keyguard.createConfirmDeviceCredentialIntent(title, null)
                if (intent == null) {
                    tabManager.onNoScreenLockConfirm()
                    finish(false)
                } else {
                    runCatching { confirmCredential.launch(intent) }.onFailure { finish(false) }
                }
            }
        } else {
            @Suppress("DEPRECATION")
            val intent = keyguard.createConfirmDeviceCredentialIntent(title, null)
            if (intent == null) {
                // Fails closed: the device says it has a screen lock but offers nothing to confirm it with.
                tabManager.onNoScreenLockConfirm()
                finish(false)
            } else {
                runCatching { confirmCredential.launch(intent) }.onFailure { finish(false) }
            }
        }
    }

    /**
     * The permissions of the last drops with files (a page reads a dropped file when its form is submitted, which can be
     * after the next drop, so a new drop must not revoke the earlier one): the oldest is released past [MAX_DROP_GRANTS],
     * all of them when the activity goes.
     */
    private val dropPermissions = ArrayDeque<android.view.DragAndDropPermissions>()

    override fun requestDropPermissions(event: android.view.DragEvent) {
        val clip = event.clipData ?: return
        val schemes = (0 until clip.itemCount).map { clip.getItemAt(it).uri?.scheme }
        if (!com.voluene.monobrowser.browser.DropIntake.needsPermissions(schemes)) return
        val granted = runCatching { requestDragAndDropPermissions(event) }.getOrNull() ?: return
        dropPermissions.addLast(granted)
        while (dropPermissions.size > MAX_DROP_GRANTS) runCatching { dropPermissions.removeFirst().release() }
    }

    override fun openScreenLockSettings() {
        runCatching { startActivity(Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS)) }
            .onFailure { runCatching { startActivity(Intent(android.provider.Settings.ACTION_SETTINGS)) } }
    }

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        val callback = permissionResult
        permissionResult = null
        callback?.invoke(granted)
    }

    override fun attachBaseContext(newBase: Context) {
        // Android 13+ applies per-app language natively via LocaleManager: skip reading settings.json here.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            shownLanguage = LocaleHelper.savedLanguage(newBase)
        }
        super.attachBaseContext(LocaleHelper.wrap(newBase)) // Android < 13: per-app language
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val app = application as MonoApp
        if (!app.launchBegun) {
            // Once per process, before anything risky: counts launches that never get going (StartupGuard).
            app.launchBegun = true
            app.safeStart = com.voluene.monobrowser.util.CrashRecorder.beginLaunch(this)
        }
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        tabManager.host = this
        reportDisplay() // before any WebView exists: pages are drawn at this display's scale (phone or DeX monitor)
        // The window shows the theme's background from now on (API 26-30 have no splash: the starting window is the
        // dark #0a0a0a of the 31+ splash, then this, instead of a white flash for dark themes).
        val settings = tabManager.settings.value
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            shownLanguage = settings.language
            LocaleHelper.remember(settings.language)
        }
        val systemDark = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        runCatching {
            val background = com.voluene.monobrowser.ui.theme.resolveTheme(this, settings, systemDark).background
            window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.parseColor(background)))
        }
        if (savedInstanceState == null) handleIntent(intent)
        // The setting changed while the app is in front: start / stop the Recents watcher.
        lifecycleScope.launch {
            tabManager.settings.map { it.clearOnExit }.distinctUntilChanged().collect { plan ->
                if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) ExitWatchService.sync(this@MainActivity, plan)
            }
        }
        // Private tab on screen + "Hide private tabs in Recents": no screenshots, recordings or Recents thumbnail.
        lifecycleScope.launch {
            tabManager.privateOnScreen.collect { secure ->
                if (secure) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
        // Language changed in the settings: apply (Android 13+ recreates by itself, older versions need recreate()).
        lifecycleScope.launch {
            tabManager.settings.map { it.language }.distinctUntilChanged().collect { language ->
                if (language == shownLanguage) return@collect
                shownLanguage = language
                LocaleHelper.remember(language) // recreate() reads it before settings.json is written
                if (LocaleHelper.apply(this@MainActivity, language)) recreate()
            }
        }
        // Floating video window: kept in step with what plays, so the system can shrink the app into it smoothly
        // (Android 12+ enters it by itself on the home gesture; older versions on onUserLeaveHint).
        lifecycleScope.launch {
            kotlinx.coroutines.flow.combine(
                (application as MonoApp).webMedia.state, tabManager.settings.map { it.autoPictureInPicture to it.pipWholePage },
                tabManager.activeTabId, tabManager.floating, tabManager.privateLocked,
            ) { _, options, _, _, _ ->
                // Only what the window depends on (position reports every few seconds change nothing here).
                tabManager.pictureInPictureVideo(requirePlaying = false)
                    ?.let { listOf(it.playing, it.videoWidth, it.videoHeight, it.durationMs > 0, it.canNext || it.canPrevious) } to options
            }.distinctUntilChanged().collect { updatePictureInPicture() }
        }
        // HDR only while a page element (video) is full screen on an HDR display, the app is in front and not in
        // picture in picture (HdrPolicy). Switched on one frame after the full-screen layer is up, off at once.
        if (BuildConfig.DEBUG) android.util.Log.i("MonoHdr", "display: " + com.voluene.monobrowser.browser.HdrDisplay.describe(this))
        lifecycleScope.launch {
            kotlinx.coroutines.flow.combine(
                tabManager.fullScreen.map { it != null }, tabManager.settings.map { it.hdrVideo },
                tabManager.pictureInPicture, resumed, displayEpoch,
            ) { fullScreen, enabled, pip, resumed, _ ->
                com.voluene.monobrowser.browser.HdrPolicy.wantHdr(
                    com.voluene.monobrowser.browser.HdrPolicy.State(
                        Build.VERSION.SDK_INT, com.voluene.monobrowser.browser.HdrDisplay.supported(this@MainActivity),
                        enabled, fullScreen, pip, resumed,
                    ),
                )
            }.collect { want ->
                // Every emission re-asserts the mode (setHdr is idempotent): after a display/configuration change the
                // window may have lost HDR while the decision stayed "on". `hdrWanted` is set before the frame is
                // posted, and the posted frame re-checks it (an "off" in between wins).
                hdrWanted = want
                if (want) window.decorView.postOnAnimation { if (hdrWanted) setHdr(true) } else setHdr(false)
            }
        }
        setContent {
            val themeFlow = remember(tabManager) {
                tabManager.settings.map {
                    ThemeInput(it.themeId, it.themeMode, it.customTheme, it.cornerRounding, it.blurStrength, it.uiStyle, it.appPalette)
                }.distinctUntilChanged()
            }
            val initialTheme = remember(tabManager) {
                val s = tabManager.settings.value
                ThemeInput(s.themeId, s.themeMode, s.customTheme, s.cornerRounding, s.blurStrength, s.uiStyle, s.appPalette)
            }
            val theme by themeFlow.collectAsState(initial = initialTheme)
            MonoTheme(
                theme.themeId, theme.themeMode, theme.customTheme, theme.cornerRounding, theme.uiStyle, theme.appPalette, theme.blurStrength,
            ) { BrowserScreen(tabManager) }
        }
        whenFirstFrameDrawn(::onFirstFrame)
    }

    /** Runs [action] once, right after the window's first frame was drawn (not inside that frame). */
    private fun whenFirstFrameDrawn(action: () -> Unit) {
        val decor = window.decorView
        var done = false
        val listener = object : android.view.ViewTreeObserver.OnDrawListener {
            override fun onDraw() {
                if (done) return
                done = true
                val self = this
                // Listeners cannot be removed while the tree is drawing; the action must not delay this frame either.
                decor.post {
                    decor.viewTreeObserver.takeIf { it.isAlive }?.removeOnDrawListener(self)
                    if (!isDestroyed) action() // finished meanwhile: its ViewModel may be cleared already
                }
            }
        }
        decor.viewTreeObserver.addOnDrawListener(listener)
    }

    private fun onFirstFrame() {
        // WebViews (Chromium start-up) only now, so the first frame is never waiting for them.
        tabManager.onFirstFrame()
        runCatching { reportFullyDrawn() }
        val app = application as MonoApp
        if (!app.launchFinished) {
            app.launchFinished = true
            com.voluene.monobrowser.util.CrashRecorder.firstFrame()
            // The launch counts as finished once the first page had a few seconds to start too (WebView creation and
            // the state restore come right after the first frame, and a native crash there must count as well; a
            // crash up to StartupGuard.CRASH_WINDOW_MS after the first frame is counted by the crash recorder).
            // A process-wide handler, not the window: the timer must fire even if this Activity is gone by then.
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                app.safeStart = false // a TabManager created later in this process starts normally
                app.persistScope.launch { com.voluene.monobrowser.util.CrashRecorder.launchFinished(app) }
            }, LAUNCH_SETTLED_MS)
        }
    }

    // --- HDR (full-screen video) ---

    private val resumed = kotlinx.coroutines.flow.MutableStateFlow(false)
    /**
     * Bumped when the window may have moved to another display (DeX monitor, Fold cover/inner) and on every resume
     * (a quick pause/resume can conflate `resumed` into no change): re-check and re-apply HDR.
     */
    private val displayEpoch = kotlinx.coroutines.flow.MutableStateFlow(0)
    private var hdrWanted = false

    private fun setHdr(on: Boolean) {
        if (Build.VERSION.SDK_INT < com.voluene.monobrowser.browser.HdrPolicy.MIN_SDK) return
        val mode = if (on) android.content.pm.ActivityInfo.COLOR_MODE_HDR else android.content.pm.ActivityInfo.COLOR_MODE_DEFAULT
        if (window.colorMode != mode) runCatching { window.colorMode = mode }
        tabManager.hdrWindow = on && window.colorMode == android.content.pm.ActivityInfo.COLOR_MODE_HDR
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        displayEpoch.value++
        reportDisplay()
    }

    /** Tells the tab manager which display the window is on (it rebuilds WebViews only when its density changed). */
    private fun reportDisplay() {
        tabManager.onDisplayChanged(com.voluene.monobrowser.browser.HdrDisplay.display(this), this)
    }

    // --- Hardware keyboard (DeX, keyboard covers) ---

    /** Key code whose ACTION_DOWN was used as a shortcut: its ACTION_UP is swallowed too. */
    private var shortcutKeyDown = -1

    // Activity.dispatchKeyEvent is public platform API; lint flags it only because androidx marks ComponentActivity's
    // own override @RestrictTo (false positive, the super call goes to the same public method).
    @android.annotation.SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        // The private lock pane is up: no key reaches the locked page (Escape = Back, system keys pass).
        if (tabManager.lockPaneShown && !isInPictureInPictureMode && !event.isSystem) {
            if (event.keyCode == android.view.KeyEvent.KEYCODE_ESCAPE && event.action == android.view.KeyEvent.ACTION_UP) {
                onBackPressedDispatcher.onBackPressed()
            }
            return true
        }
        if (event.action == android.view.KeyEvent.ACTION_UP && event.keyCode == shortcutKeyDown) {
            shortcutKeyDown = -1
            return true
        }
        if (event.action == android.view.KeyEvent.ACTION_DOWN && !isInPictureInPictureMode) {
            val shortcut = com.voluene.monobrowser.browser.KeyShortcuts.match(
                event.keyCode, event.isCtrlPressed, event.isShiftPressed,
                alt = event.metaState and android.view.KeyEvent.META_ALT_LEFT_ON != 0, meta = event.isMetaPressed,
                altAny = event.isAltPressed,
            )
            if (BuildConfig.DEBUG && (event.isCtrlPressed || event.isAltPressed || shortcut != null)) {
                android.util.Log.d("MonoKeys", "key ${event.keyCode} meta=${Integer.toHexString(event.metaState)} repeat=${event.repeatCount} -> $shortcut")
            }
            // Auto-repeat of a non-repeating shortcut that was taken (Ctrl+W held): swallowed, it must not reach the page.
            if (shortcut != null && event.repeatCount > 0 && event.keyCode == shortcutKeyDown &&
                !com.voluene.monobrowser.browser.KeyShortcuts.repeats(shortcut.kind)
            ) return true
            if (shortcut != null && (event.repeatCount == 0 || com.voluene.monobrowser.browser.KeyShortcuts.repeats(shortcut.kind)) &&
                tabManager.shortcutHandler?.invoke(shortcut) == true
            ) {
                shortcutKeyDown = event.keyCode
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    // --- Picture in picture ---

    private fun pictureInPictureParams(): android.app.PictureInPictureParams? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        // In the window a paused video stays (with a play button); entering needs one that plays.
        val video = tabManager.pictureInPictureVideo(requirePlaying = false)
        val canEnter = video?.playing == true
        val builder = android.app.PictureInPictureParams.Builder()
        if (video != null) {
            // The whole page made small has the screen's shape; the video alone its own. (1:2.39 .. 2.39:1 allowed.)
            val wholePage = tabManager.settings.value.pipWholePage
            val decor = window.decorView
            val ratio = if (wholePage && !isInPictureInPictureMode && decor.width > 0) {
                PictureInPicture.ratio(decor.width, decor.height).also { pageRatio = it }
            } else if (wholePage) {
                pageRatio ?: PictureInPicture.ratio(9, 19)
            } else {
                PictureInPicture.ratio(video.videoWidth, video.videoHeight)
            }
            builder.setAspectRatio(android.util.Rational(ratio.first, ratio.second))
            // Like a media app: seek back / play-pause / seek forward, or previous / next track for playlists.
            val media = com.voluene.monobrowser.media.MediaPlaybackService
            val actions = when {
                video.durationMs > 0 -> listOf(
                    pictureInPictureAction(media.ACTION_REWIND, R.string.media_rewind, android.R.drawable.ic_media_rew, 13),
                    playPauseAction(video.playing),
                    pictureInPictureAction(media.ACTION_FORWARD, R.string.media_forward, android.R.drawable.ic_media_ff, 14),
                )
                video.canNext || video.canPrevious -> listOf(
                    pictureInPictureAction(media.ACTION_PREVIOUS, R.string.media_previous, android.R.drawable.ic_media_previous, 15),
                    playPauseAction(video.playing),
                    pictureInPictureAction(media.ACTION_NEXT, R.string.media_next, android.R.drawable.ic_media_next, 16),
                )
                else -> listOf(playPauseAction(video.playing))
            }
            builder.setActions(actions.take(maxOf(1, runCatching { maxNumPictureInPictureActions }.getOrDefault(3))))
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(canEnter && tabManager.settings.value.autoPictureInPicture)
            builder.setSeamlessResizeEnabled(true)
        }
        return builder.build()
    }

    /** The window's shape while it shows the whole page (measured before the window shrank). */
    private var pageRatio: Pair<Int, Int>? = null

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.O)
    private fun playPauseAction(playing: Boolean): android.app.RemoteAction {
        val media = com.voluene.monobrowser.media.MediaPlaybackService
        return if (playing) pictureInPictureAction(media.ACTION_PAUSE, R.string.media_pause, android.R.drawable.ic_media_pause, 11)
        else pictureInPictureAction(media.ACTION_PLAY, R.string.media_play, android.R.drawable.ic_media_play, 12)
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.O)
    private fun pictureInPictureAction(action: String, label: Int, icon: Int, request: Int): android.app.RemoteAction {
        val intent = android.app.PendingIntent.getService(
            this, request, Intent(this, WebMediaService::class.java).setAction(action),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val text = getString(label)
        return android.app.RemoteAction(android.graphics.drawable.Icon.createWithResource(this, icon), text, text, intent)
    }

    private fun updatePictureInPicture() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (!packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) return
        pictureInPictureParams()?.let { runCatching { setPictureInPictureParams(it) } }
    }

    override fun enterPictureInPicture(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        if (!packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) return false
        if (tabManager.pictureInPictureVideo() == null) return false
        val params = pictureInPictureParams() ?: return false
        hdrWanted = false // a frame posted for "on" must not switch it back
        setHdr(false) // the system composes the floating window as SDR
        return runCatching { enterPictureInPictureMode(params) }.getOrDefault(false)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Android 12+ enters by itself (auto-enter); before that, going home with a video playing enters here.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && tabManager.settings.value.autoPictureInPicture) enterPictureInPicture()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        tabManager.onPictureInPicture(isInPictureInPictureMode)
        // Left the window by closing it (not by expanding it back): the activity is stopped, not resumed.
        if (!isInPictureInPictureMode && !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
            tabManager.onPictureInPictureDismissed()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun copyFromScreen(source: android.graphics.Rect, target: android.graphics.Bitmap, onResult: (Boolean) -> Unit) {
        if (source.isEmpty) return onResult(false)
        runCatching {
            android.view.PixelCopy.request(window, source, target, { result -> onResult(result == android.view.PixelCopy.SUCCESS) }, android.os.Handler(mainLooper))
        }.onFailure { onResult(false) }
    }

    @Deprecated("Deprecated in Java")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        tabManager.onTrimMemory(level) // previews first, background WebViews when it gets serious (MemoryBudget)
    }

    override fun onLowMemory() {
        super.onLowMemory()
        tabManager.onLowMemory()
    }

    override fun onStart() {
        super.onStart()
        tabManager.onAppVisible(true)
        // "Clear data on exit": the Recents watcher runs while the setting is on (started while the app is in front).
        ExitWatchService.sync(this, tabManager.settings.value.clearOnExit)
    }

    override fun exitApp() {
        // From here on memory trims are not passed to WebView (see MonoApp.onTrimMemory: WebView 149 crash).
        (application as MonoApp).beginExit()
        tabManager.clearOnExit()
        // Already cleared: the Recents watcher must not run again when the task is removed below.
        ExitWatchService.stop(this)
        // Off the Recents list as well: the user exited, there is nothing to come back to.
        finishAndRemoveTask()
        // Then the process ends once everything is written (see MonoApp.endAfterExit for why).
        (application as MonoApp).endAfterExit()
    }

    override fun onResume() {
        super.onResume()
        resumed.value = true
        displayEpoch.value++
        reportDisplay()
        (application as MonoApp).updaterIfStarted?.onAppResumed() // back from "Install unknown apps" settings -> continue the update
    }

    override fun onPause() {
        super.onPause()
        resumed.value = false
        // Also before the system shrinks the app into picture in picture by itself (Android 12+ auto-enter).
        hdrWanted = false
        setHdr(false)
    }

    override fun onStop() {
        super.onStop()
        tabManager.onAppVisible(false)
        tabManager.flush() // the process may be killed while in the background
    }

    override fun onDestroy() {
        while (dropPermissions.isNotEmpty()) runCatching { dropPermissions.removeFirst().release() }
        if (tabManager.host === this) tabManager.host = null
        tabManager.onActivityDestroyed(this)
        // A pending request can no longer be answered; unblock the page.
        fileChooserResult?.invoke(null)
        fileChooserResult = null
        permissionResult?.invoke(emptyMap())
        permissionResult = null
        documentResult?.invoke(null)
        documentResult = null
        documentsResult?.invoke(emptyList())
        documentsResult = null
        // An unlock prompt still up can no longer answer here: fail it (stays locked), so a new one can be asked.
        authResult?.invoke(false)
        authResult = null
        tabManager.onAuthenticationAbandoned()
        super.onDestroy()
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        val text = when (intent.action) {
            Intent.ACTION_SEND -> intent.getCharSequenceExtra(Intent.EXTRA_TEXT)
            Intent.ACTION_PROCESS_TEXT -> intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)
            Intent.ACTION_WEB_SEARCH -> intent.getStringExtra(android.app.SearchManager.QUERY)
            else -> null
        }
        when (val request = IncomingIntent.parse(intent.action, intent.dataString, text, intent.getStringExtra(IncomingIntent.EXTRA_ID), intent.type)) {
            is IncomingRequest.Open -> tabManager.openExternalInput(request.input)
            // Reopened from Recents after the process ended: the read grant of the old intent is gone, nothing to show.
            is IncomingRequest.OpenContent -> if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) {
                intent.data?.let { tabManager.openLocalDocument(it, request.mimeType) }
            }
            is IncomingRequest.NewTab ->
                if (request.focusAddress) tabManager.openNewTab(request.isPrivate, focusAddress = true) else tabManager.openNewTab(request.isPrivate)
            IncomingRequest.ReopenClosed -> if (!tabManager.reopenClosedTab()) tabManager.openNewTab()
            is IncomingRequest.NewNote, is IncomingRequest.OpenNote, is IncomingRequest.OpenArticle, is IncomingRequest.OpenScreen ->
                tabManager.requestOpen(request) // home screen widgets: the browser screen shows the note / article / list
            IncomingRequest.None -> Unit
        }
    }

    override fun pickFiles(params: WebChromeClient.FileChooserParams, onResult: (Array<Uri>?) -> Unit) {
        fileChooserResult?.invoke(null) // a new request replaces the previous one
        fileChooserResult = onResult
        try {
            fileChooser.launch(params.createIntent())
        } catch (_: android.content.ActivityNotFoundException) {
            fileChooserResult = null
            onResult(null)
        }
    }

    override fun requestPermissions(permissions: List<String>, onResult: (Map<String, Boolean>) -> Unit) {
        permissionResult?.invoke(emptyMap())
        permissionResult = onResult
        this.permissions.launch(permissions.toTypedArray())
    }

    override fun openDocument(mimeTypes: Array<String>, onResult: (Uri?) -> Unit) {
        documentResult?.invoke(null)
        documentResult = onResult
        try {
            openDocument.launch(mimeTypes)
        } catch (_: android.content.ActivityNotFoundException) {
            documentResult = null
            onResult(null)
        }
    }

    override fun openDocuments(mimeTypes: Array<String>, onResult: (List<Uri>) -> Unit) {
        documentsResult?.invoke(emptyList())
        documentsResult = onResult
        try {
            openDocuments.launch(mimeTypes)
        } catch (_: android.content.ActivityNotFoundException) {
            documentsResult = null
            onResult(emptyList())
        }
    }

    override fun pickImage(onResult: (Uri?) -> Unit) {
        documentResult?.invoke(null)
        documentResult = onResult
        try {
            pickImage.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        } catch (_: android.content.ActivityNotFoundException) {
            documentResult = null
            onResult(null)
        }
    }

    override fun createDocument(suggestedName: String, mimeType: String, onResult: (Uri?) -> Unit) {
        documentResult?.invoke(null)
        documentResult = onResult
        try {
            createDocument.launch(suggestedName to mimeType)
        } catch (_: android.content.ActivityNotFoundException) {
            documentResult = null
            onResult(null)
        }
    }
}
