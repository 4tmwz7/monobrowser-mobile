package com.voluene.monobrowser.adblock

import android.content.Context
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * [AdBlocker] backed by adblock-rust (JNI). Thread-safe: [shouldBlock] runs on WebView IO threads.
 * Returns "allow" until the first engine is ready (cache load or list download), so app start never blocks.
 */
class RustAdBlocker internal constructor(
    dir: File,
    gate: NetworkGate,
    wifiOnlyUpdates: Boolean = false,
    enabled: Boolean = true,
    customLists: List<String> = emptyList(),
    /** Per-site allowlist; toggle from UI via `exceptions.toggle(host)`. */
    val exceptions: AdblockExceptions = AdblockExceptions(File(dir, "exceptions.json")),
    /** The "This site" switches of private tabs: in memory only, cleared when the private session ends. */
    val privateOverrides: PrivateSiteOverrides = PrivateSiteOverrides(),
) : AdBlocker {
    @Volatile private var engine: NativeEngine? = null

    /** Global switch (desktop: "adblockEnabled"); persisted by the settings store, mirrored here by `TabManager`. */
    @Volatile var enabled: Boolean = enabled

    @Volatile private var documentStartScript = false
    private val blocked = AtomicLong()
    private val manager = FilterListManager(dir, customUrls = customLists, gate = gate) { fresh ->
        val old = engine
        engine = fresh
        old?.close()
    }.also { it.wifiOnly = wifiOnlyUpdates }

    /** Total requests blocked since process start. */
    val blockedTotal: Long get() = blocked.get()

    val ready: Boolean get() = engine != null

    /** IDLE, LOADING, READY or ERROR (see FilterListManager.State). */
    val status: String get() = manager.state.name

    /** Update progress for the settings screen. */
    val listsStatus get() = manager.status

    var wifiOnlyUpdates: Boolean
        get() = manager.wifiOnly
        set(value) {
            if (manager.wifiOnly != value) {
                manager.wifiOnly = value
                manager.settingsChanged()
            }
        }

    /** The user's list URLs changed (validated https, see `SettingsCodec.isValidFilterListUrl`). */
    fun setCustomLists(urls: List<String>) = manager.setCustomLists(urls)

    /** The user's own rules (blocking IO: call off the main thread). */
    fun readUserRules(): String = runCatching { manager.userRulesFile.takeIf { it.isFile }?.readText().orEmpty() }.getOrDefault("")

    /** One writer at a time: [updateUserRules] reads, changes and writes under it, [writeUserRules] writes under it. */
    private val userRulesLock = Any()

    /**
     * Read - change - write of the user's own rules in one step (blocking IO, off the main thread): [transform] gets the
     * current text and returns the new one (the same text = nothing to write, true) or null to refuse (false). Settings,
     * backup import and the element picker all go through the same lock, so none of them loses another's change.
     */
    fun updateUserRules(transform: (current: String) -> String?): Boolean = synchronized(userRulesLock) {
        val current = readUserRules()
        val next = transform(current) ?: return false
        if (next == current) return true
        writeUserRules(next)
    }

    /** Saves the user's own rules (blocking IO, atomic) and rebuilds the engine with them. */
    fun writeUserRules(text: String): Boolean = synchronized(userRulesLock) {
        val clean = text.take(FilterListManager.MAX_USER_RULES_CHARS)
        val ok = runCatching {
            val file = manager.userRulesFile
            file.parentFile?.mkdirs()
            if (clean.isBlank()) file.delete() else com.voluene.monobrowser.util.writeTextAtomically(file, clean)
        }.isSuccess
        if (ok) manager.userRulesChanged()
        ok
    }

    /** [done] runs (off the main thread) once the engine has the rules last written by [writeUserRules]. */
    fun whenRulesApplied(done: () -> Unit) = manager.afterRebuild(done)

    /** Downloads all lists now (ignores staleness and the Wi-Fi-only switch). */
    fun updateListsNow() = manager.updateNow()

    internal fun start() = manager.start()

    override fun shouldBlock(url: String, sourceUrl: String?, resourceType: ResourceType): Boolean =
        decide(url, sourceUrl, resourceType) !is BlockDecision.Allow

    override fun decide(url: String, sourceUrl: String?, resourceType: ResourceType): BlockDecision {
        if (!enabled || exceptions.contains(sourceUrl)) return BlockDecision.Allow
        return decideActive(url, sourceUrl, resourceType)
    }

    override fun decideActive(url: String, sourceUrl: String?, resourceType: ResourceType): BlockDecision {
        if (!enabled) return BlockDecision.Allow
        val e = engine ?: return BlockDecision.Allow
        if (!url.startsWith("http", ignoreCase = true) && !url.startsWith("ws", ignoreCase = true)) return BlockDecision.Allow
        val decision = try {
            NativeVerdict.parse(e.check(url, sourceUrl.orEmpty(), resourceType))
        } catch (t: Throwable) {
            Log.e(NativeAdblock.TAG, "check failed", t)
            BlockDecision.Allow
        }
        // Debug builds only: in release this ran (string building + a logcat write) for every blocked request.
        if (decision !is BlockDecision.Allow && com.voluene.monobrowser.BuildConfig.DEBUG) {
            val what = if (decision is BlockDecision.Redirect) "redirected to ${decision.mimeType}" else "blocked"
            Log.d(NativeAdblock.TAG, "$what #${blocked.incrementAndGet()} [${resourceType.name}] $url")
        }
        return decision
    }

    override fun isEnabledFor(host: String?): Boolean = enabled && !exceptions.contains(host)

    override fun isActiveFor(sourceUrl: String?): Boolean = enabled && engine != null && !exceptions.contains(sourceUrl)

    /** A private tab's switch for the site wins over the saved exceptions; without one it follows them. */
    private fun excepted(host: String?, isPrivate: Boolean): Boolean {
        if (isPrivate) privateOverrides.adblockFor(host)?.let { return !it }
        return exceptions.contains(host)
    }

    override fun isEnabledFor(host: String?, isPrivate: Boolean): Boolean = enabled && !excepted(host, isPrivate)

    override fun isActiveFor(sourceUrl: String?, isPrivate: Boolean): Boolean =
        enabled && engine != null && !excepted(sourceUrl, isPrivate)

    internal fun cosmeticStart(pageUrl: String, isPrivate: Boolean = false): String {
        if (!isEnabledFor(pageUrl, isPrivate)) return ""
        val e = engine ?: return ""
        return try {
            e.cosmeticStart(pageUrl)
        } catch (t: Throwable) {
            Log.e(NativeAdblock.TAG, "cosmetic start failed", t)
            ""
        }
    }

    override fun cosmeticCss(pageUrl: String): String? = cosmeticCss(pageUrl, false)

    override fun cosmeticCss(pageUrl: String, isPrivate: Boolean): String? {
        if (!isEnabledFor(HostUtils.hostOfUrl(pageUrl), isPrivate)) return null
        val e = engine ?: return null
        return try {
            e.cosmeticCss(pageUrl).ifEmpty { null }
        } catch (t: Throwable) {
            Log.e(NativeAdblock.TAG, "cosmetic failed", t)
            null
        }
    }

    override fun injectedScript(pageUrl: String): String? = injectedScript(pageUrl, false)

    override fun injectedScript(pageUrl: String, isPrivate: Boolean): String? {
        if (!isEnabledFor(HostUtils.hostOfUrl(pageUrl), isPrivate)) return null
        val e = engine ?: return null
        return try {
            e.injectedScript(pageUrl).ifEmpty { null }
        } catch (t: Throwable) {
            Log.e(NativeAdblock.TAG, "scriptlets failed", t)
            null
        }
    }

    override val cosmeticAtDocumentStart: Boolean get() = documentStartScript

    /**
     * Cosmetic filtering for a new WebView. Does not wait for the native engine: while it is still loading (app start)
     * the bridge simply answers "" and requests pass ("warming up" = allow-all, the same as before the lists are
     * ready), so nothing here can block or crash the first page. Only a library known to be missing skips it.
     */
    override fun attach(webView: WebView, isPrivate: Boolean) {
        if (NativeAdblock.failed) return
        val weak = java.lang.ref.WeakReference(webView)
        webView.addJavascriptInterface(Bridge(weak, isPrivate), CosmeticScript.BRIDGE_NAME)
        if (com.voluene.monobrowser.browser.WebViewSupport.has(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            runCatching {
                WebViewCompat.addWebMessageListener(webView, CosmeticScript.GENERIC_BRIDGE, setOf("*")) { _, message, _, _, replyProxy ->
                    val data = message.data ?: return@addWebMessageListener
                    val s1 = data.indexOf('\u0000')
                    if (s1 <= 0) return@addWebMessageListener
                    val s2 = data.indexOf('\u0000', s1 + 1)
                    if (s2 < 0) return@addWebMessageListener
                    val pageUrl = data.substring(0, s1)
                    if (!isEnabledFor(pageUrl, isPrivate) || engine == null) return@addWebMessageListener
                    val classes = data.substring(s1 + 1, s2).take(MAX_BRIDGE_ARG)
                    val ids = data.substring(s2 + 1).take(MAX_BRIDGE_ARG)
                    genericScope.launch {
                        val e = engine ?: return@launch
                        val css = try {
                            e.genericCss(pageUrl, classes, ids)
                        } catch (t: Throwable) {
                            Log.e(NativeAdblock.TAG, "generic cosmetic failed", t)
                            ""
                        }
                        if (css.isNotEmpty()) {
                            weak.get()?.post { runCatching { replyProxy.postMessage(css) } }
                        }
                    }
                }
            }
        }
        if (com.voluene.monobrowser.browser.WebViewSupport.has(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            runCatching { WebViewCompat.addDocumentStartJavaScript(webView, CosmeticScript.DOCUMENT_START, setOf("*")) }
                .onSuccess { documentStartScript = true }
        }
    }

    /** Exposed to page JS as `window.MonoAdblock`; pure functions of the page URL, no side effects. */
    private inner class Bridge(private val webView: java.lang.ref.WeakReference<WebView>, private val isPrivate: Boolean) {
        /** Single-pass document-start payload (`""` when disabled/excepted/not ready). */
        @JavascriptInterface
        fun cosmeticStart(pageUrl: String?): String {
            val pack = pageUrl?.let { this@RustAdBlocker.cosmeticStart(it, isPrivate) }.orEmpty()
            if (pack.isNotEmpty() && com.voluene.monobrowser.BuildConfig.DEBUG) {
                Log.d(NativeAdblock.TAG, "cosmeticStart ${pack.length} chars for $pageUrl")
            }
            return pack
        }

        /** Scriptlets for a page / frame URL; the document-start script runs them before any page script. */
        @JavascriptInterface
        fun injectedScript(pageUrl: String?): String {
            val js = pageUrl?.let { this@RustAdBlocker.injectedScript(it, isPrivate) }.orEmpty()
            if (js.isNotEmpty() && com.voluene.monobrowser.BuildConfig.DEBUG) Log.d(NativeAdblock.TAG, "scriptlets ${js.length} chars for $pageUrl")
            return js
        }

        /**
         * The page's CSP forbids `eval`, so the document-start script could not run the scriptlets itself. The main
         * frame gets them from here instead: `evaluateJavascript` is not subject to the page's CSP, but it runs a
         * moment later than a document-start script (the first page scripts may already have run).
         */
        @JavascriptInterface
        fun scriptletsRefused(pageUrl: String?) {
            val view = webView.get() ?: return
            val url = pageUrl?.takeIf { it.isNotEmpty() }
            if (url != null) {
                // Compute scriptlets on the JavaBridge background thread instead of blocking the main thread.
                val js = this@RustAdBlocker.injectedScript(url, isPrivate) ?: return
                val wrapped = CosmeticScript.wrapScriptlets(js)
                val expectedHost = HostUtils.hostOfUrl(url)
                view.post {
                    val current = view.url ?: return@post
                    if (HostUtils.hostOfUrl(current) == expectedHost) {
                        view.evaluateJavascript(wrapped, null)
                    }
                }
                return
            }
            view.post {
                val current = view.url ?: return@post
                genericScope.launch {
                    val js = this@RustAdBlocker.injectedScript(current, isPrivate) ?: return@launch
                    val wrapped = CosmeticScript.wrapScriptlets(js)
                    view.post {
                        if (view.url == current) view.evaluateJavascript(wrapped, null)
                    }
                }
            }
        }

        @JavascriptInterface
        fun cosmeticCss(pageUrl: String?): String {
            val css = pageUrl?.let { this@RustAdBlocker.cosmeticCss(it, isPrivate) }.orEmpty()
            if (css.isNotEmpty() && com.voluene.monobrowser.BuildConfig.DEBUG) Log.d(NativeAdblock.TAG, "cosmetic css ${css.length} chars for $pageUrl")
            return css
        }

        @JavascriptInterface
        fun genericCss(pageUrl: String?, classes: String?, ids: String?): String {
            if (pageUrl == null || !isEnabledFor(pageUrl, isPrivate)) return ""
            val e = engine ?: return ""
            return try {
                e.genericCss(pageUrl, classes.orEmpty().take(MAX_BRIDGE_ARG), ids.orEmpty().take(MAX_BRIDGE_ARG)).also {
                    if (it.isNotEmpty() && com.voluene.monobrowser.BuildConfig.DEBUG) Log.d(NativeAdblock.TAG, "generic css ${it.length} chars for $pageUrl")
                }
            } catch (t: Throwable) {
                Log.e(NativeAdblock.TAG, "generic cosmetic failed", t)
                ""
            }
        }
    }

    private companion object {
        const val MAX_BRIDGE_ARG = 200_000
        // Serialized background worker so genericCss responses return and apply in strict FIFO order.
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        val genericScope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    }
}

/** Process-wide [RustAdBlocker] (one engine shared by all tabs). */
object Adblock {
    @Volatile private var instance: RustAdBlocker? = null

    /** The initial values only matter for the first call (they must be known before the list updater starts). */
    fun get(context: Context, wifiOnlyUpdates: Boolean = false, enabled: Boolean = true, customLists: List<String> = emptyList()): RustAdBlocker =
        instance ?: synchronized(this) {
            instance ?: run {
                val app = context.applicationContext
                val dir = File(app.filesDir, "adblock")
                val scope = (app as? com.voluene.monobrowser.MonoApp)?.persistScope
                val exceptions = AdblockExceptions(File(dir, "exceptions.json"), scope = scope, loadInBackground = scope != null)
                RustAdBlocker(dir, AndroidNetworkGate(app), wifiOnlyUpdates, enabled, customLists, exceptions)
            }.also {
                instance = it
                it.start()
            }
        }
}
