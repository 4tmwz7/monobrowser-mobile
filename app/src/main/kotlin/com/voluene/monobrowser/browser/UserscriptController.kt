package com.voluene.monobrowser.browser

import android.net.Uri
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.voluene.monobrowser.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Userscripts (`.user.js`, Tampermonkey-style) of the user: registers the enabled ones as document-start scripts on
 * every WebView (or, without that WebView feature, runs them when a page has loaded), and adds / removes them. The
 * scripts themselves are the process-wide [UserscriptStore]; private tabs run them only when the setting says so.
 */
internal class UserscriptController(
    private val core: TabCore,
    val userscripts: com.voluene.monobrowser.userscripts.UserscriptStore,
) {
    /** Document-start registrations of userscripts per WebView (removed and re-added when the scripts change). */
    private val userscriptHandlers = java.util.IdentityHashMap<WebView, List<androidx.webkit.ScriptHandler>>()

    /** Stored values and cross-site requests of the scripts (`GM_setValue`, `GM_xmlhttpRequest`...). */
    private val bridge = UserscriptBridge(core, userscripts)

    /** A WebView was made: the bridge goes in before its first page. */
    fun wire(isPrivate: Boolean, webView: WebView) {
        if (WebViewSupport.has(WebViewFeature.DOCUMENT_START_SCRIPT)) bridge.wire(isPrivate, webView)
        applyUserscripts(isPrivate, webView)
    }

    private fun userscriptsAllowed(isPrivate: Boolean) = !isPrivate || core.settings.userscriptsInPrivate

    /** (Re)registers the enabled userscripts on [webView]; they apply from its next page on. */
    fun applyUserscripts(isPrivate: Boolean, webView: WebView) {
        userscriptHandlers.remove(webView)?.forEach { runCatching { it.remove() } }
        if (!WebViewSupport.has(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        val scripts = if (userscriptsAllowed(isPrivate)) userscripts.enabled() else emptyList()
        val handlers = scripts.mapNotNull { (script, source) ->
            val rules = com.voluene.monobrowser.userscripts.UserscriptInjector.originRules(script.meta)
            if (rules.isEmpty()) return@mapNotNull null
            val wrapped = com.voluene.monobrowser.userscripts.UserscriptInjector.wrap(script, source, token = bridge.token(script.id))
            runCatching {
                WebViewCompat.addDocumentStartJavaScript(webView, wrapped, rules)
            }.recoverCatching {
                if (rules == setOf("*")) throw it
                WebViewCompat.addDocumentStartJavaScript(webView, wrapped, setOf("*"))
            }.getOrNull()
        }
        // Last of them (they run in this order): the bridge is gone before the page's own code runs.
        val hide = runCatching { WebViewCompat.addDocumentStartJavaScript(webView, com.voluene.monobrowser.userscripts.GmApi.HIDE_SCRIPT, setOf("*")) }.getOrNull()
        userscriptHandlers[webView] = handlers + listOfNotNull(hide)
    }

    /**
     * Without document-start scripts: every enabled script whose patterns match runs once the page has loaded (each
     * script's wrapper still waits for its `@run-at`, and runs at most once per document).
     */
    fun runFallbackUserscripts(tabId: Long, url: String) {
        if (WebViewSupport.has(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        val isPrivate = core.tab(tabId)?.isPrivate ?: (core.glance.value?.takeIf { it.id == tabId }?.isPrivate == true)
        if (!userscriptsAllowed(isPrivate) || tabId in core.errorUrls) return
        val webView = core.webViews[tabId] ?: return
        userscripts.enabled().filter { (s, _) -> com.voluene.monobrowser.userscripts.MatchPattern.applies(s.meta, url) }.forEach { (s, source) ->
            runCatching { webView.evaluateJavascript(com.voluene.monobrowser.userscripts.UserscriptInjector.wrap(s, source), null) }
        }
    }

    fun reapplyAll() {
        core.webViews.forEach { (id, webView) ->
            val isPrivate = core.tab(id)?.isPrivate ?: (core.glance.value?.takeIf { it.id == id }?.isPrivate == true)
            applyUserscripts(isPrivate, webView)
        }
    }

    /** Adds a script from text (pasted or read from a file); false when it is not a userscript. */
    fun addUserscript(source: String): Boolean {
        val added = userscripts.add(source) != null
        core.toast(if (added) R.string.userscript_added else R.string.userscript_invalid)
        return added
    }

    /** Reads a `.user.js` picked with the system file picker (off the main thread), then adds it. */
    fun addUserscriptFrom(uri: Uri) {
        val app = core.app
        core.scope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    app.contentResolver.openInputStream(uri)?.use { input ->
                        val bytes = input.readNBytesCompat(com.voluene.monobrowser.userscripts.UserscriptParser.MAX_SOURCE_CHARS * 2 + 1)
                        if (bytes.size > com.voluene.monobrowser.userscripts.UserscriptParser.MAX_SOURCE_CHARS * 2) null else String(bytes, Charsets.UTF_8)
                    }
                }.getOrNull()
            }
            if (text == null) core.toast(R.string.userscript_invalid) else addUserscript(text)
        }
    }

    fun setUserscriptEnabled(id: String, enabled: Boolean) = userscripts.setEnabled(id, enabled)

    fun removeUserscript(id: String) = userscripts.remove(id)

    /** A WebView is destroyed: its registrations go with it. */
    fun forgetWebView(webView: WebView) {
        userscriptHandlers.remove(webView)
        bridge.forgetWebView(webView)
    }

    /** The private session ended: what scripts stored in private tabs and were allowed there goes with it. */
    fun clearPrivate() {
        userscripts.values.clearPrivate()
        bridge.clearPrivate()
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
}
