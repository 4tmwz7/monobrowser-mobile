package com.voluene.monobrowser.browser

import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.voluene.monobrowser.R
import com.voluene.monobrowser.adblock.FilterListManager
import com.voluene.monobrowser.adblock.HostUtils
import com.voluene.monobrowser.adblock.NativeAdblock
import com.voluene.monobrowser.adblock.RustAdBlocker
import com.voluene.monobrowser.elementpicker.ElementRules
import com.voluene.monobrowser.elementpicker.ElementSelector
import com.voluene.monobrowser.elementpicker.NodeInfo
import com.voluene.monobrowser.elementpicker.PickerMessages
import com.voluene.monobrowser.elementpicker.PickerScript
import com.voluene.monobrowser.elementpicker.RemovedElement
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the picker bar shows (see [ElementPickerController]). Null = the picker is off. */
data class ElementPickerUi(
    val tabId: Long,
    /** The host the rule will be written for (see [ElementRules.ruleHost]). */
    val host: String,
    /** `tag.class` of the selected element; null until the user taps something. */
    val label: String? = null,
    /** The selector the rule will use; null until an element is selected (or when none could be built, see [failed]). */
    val selector: String? = null,
    val canWider: Boolean = false,
    val canNarrower: Boolean = false,
    val previewing: Boolean = false,
    /** The rule is being saved. */
    val busy: Boolean = false,
    /** The tapped element has no selector that matches exactly it (it changed, or is not in the document any more). */
    val failed: Boolean = false,
)

/**
 * "Remove element": the user taps an element of the page (the script of [PickerScript] outlines it, widening / narrowing walks
 * its ancestors), previews its removal and saves it: the rule `host##selector` is appended to the user's own adblock rules
 * (the same file as Settings -> Ad blocking -> My rules, so backup, sync and the engine rebuild come for free). The element
 * is hidden in the open page at once; later visits get it from the engine (cosmetic filtering).
 *
 * Safety: the page script is a document-start script that runs before the page's own ([PickerScript] describes what that
 * buys); the page talks to the app through one WebMessageListener, accepted from the top frame of the tab's own origin
 * while the picker is on, with the per-start token the app gave the script. What a page can say is only a description of its own
 * elements; the selectors are built here from it ([ElementSelector], which also checks the final text), so a page cannot put
 * other filter syntax into the rules file. While picking, the WebView is [MonoWebView.pickerLocked]. The picker ends at
 * every new document (also a reload), when the WebView goes, with Cancel / Back / another tab / anything opening over the
 * page - except while a rule is being saved, which always ends with the message (and Undo). Private tabs are not
 * supported: a saved rule would put the visited host into the on-disk rules (and backups), which a private tab must not
 * do. Main thread, except the rules file (IO).
 */
internal class ElementPickerController(
    private val core: TabCore,
    private val adBlocker: RustAdBlocker,
) {
    private val _ui = MutableStateFlow<ElementPickerUi?>(null)
    val ui: StateFlow<ElementPickerUi?> = _ui.asStateFlow()

    /** Counts changes of the saved rules (site information reloads its list when it changes). */
    private val _version = MutableStateFlow(0)
    val rulesVersion: StateFlow<Int> = _version.asStateFlow()

    private var token = ""
    private var startUrl = ""
    private var chain: List<NodeInfo> = emptyList()
    private var rooted = true
    private var level = 0
    private var generation = 0

    /** Random per app run: the key every call to the page script carries. */
    private val apiKey = java.util.UUID.randomUUID().toString()

    private fun page(function: String, vararg args: String) = PickerScript.call(apiKey, function, *args)

    /** The picker needs a message listener and a document-start script (the page's own scripts must not get in first). */
    val supported: Boolean get() = WebViewSupport.has(WebViewFeature.WEB_MESSAGE_LISTENER) && core.documentStartScripts

    /** The picker's bridge and page script on a WebView (normal tabs only; not the Glance preview). */
    fun wire(tab: Tab, webView: MonoWebView) {
        if (tab.isPrivate || core.glance.value?.id == tab.id || !supported) return
        val id = tab.id
        runCatching {
            WebViewCompat.addWebMessageListener(webView, PickerScript.BRIDGE, setOf("*")) { _, message, sourceOrigin, isMainFrame, _ ->
                onMessage(id, webView, message.data, isMainFrame, sourceOrigin.toString())
            }
            WebViewCompat.addDocumentStartJavaScript(webView, PickerScript.script(apiKey), setOf("*"))
            webView.pickerReady = true
        }
    }

    private fun current(tabId: Long): ElementPickerUi? = _ui.value?.takeIf { it.tabId == tabId }

    private fun lock(tabId: Long, on: Boolean) {
        (core.webViews[tabId] as? MonoWebView)?.pickerLocked = on
    }

    // --- Starting and stopping ---

    /** Menu entry "Remove element": starts picking on the tab's page (toasts why not when it cannot). */
    fun start(tabId: Long) {
        val tab = core.tab(tabId) ?: return
        val webView = core.webViews[tabId]
        val url = webView?.url.orEmpty()
        if (tab.isPrivate) return core.toast(R.string.picker_private)
        if (tab.isLoading) return core.toast(R.string.picker_loading)
        val host = ElementRules.ruleHost(HostUtils.hostOfUrl(url))
        if (webView == null || host == null || !url.startsWith("http", ignoreCase = true) || tabId in core.errorUrls ||
            core.glance.value?.id == tabId || (webView as? MonoWebView)?.pickerReady != true
        ) return core.toast(R.string.picker_unavailable)
        if (_ui.value?.busy == true) return // a rule is being saved
        cancel()
        token = java.util.UUID.randomUUID().toString()
        startUrl = url
        chain = emptyList()
        rooted = true
        level = 0
        _ui.value = ElementPickerUi(tabId, host)
        lock(tabId, true)
        val started = token
        val failed = {
            if (token == started) {
                hardReset(tabId)
                core.toast(R.string.picker_unavailable)
            }
        }
        runCatching {
            webView.evaluateJavascript(page("start", PickerMessages.jsString(started))) { raw -> if (raw != "1") failed() }
        }.onFailure { failed() }
    }

    /** Ends picking without saving anything (Cancel, Back, another tab, something opening over the page). Ignored while a rule is being saved. */
    fun cancel() {
        val open = _ui.value ?: return
        if (open.busy) return
        hardReset(open.tabId, stopPage = true)
    }

    /** Ends picking whatever is going on: the page script is told to stop only when [stopPage] (its document may be gone). */
    private fun hardReset(tabId: Long, stopPage: Boolean = false) {
        if (_ui.value?.tabId == tabId) {
            _ui.value = null
            token = ""
            chain = emptyList()
            generation++
        }
        lock(tabId, false)
        if (stopPage) core.webViews[tabId]?.let { web -> runCatching { web.evaluateJavascript(page("stop"), null) } }
    }

    /** The tab's WebView goes (closed, asleep, rebuilt, renderer died): nothing to tell its page any more. */
    fun forgetTab(id: Long) = hardReset(id)

    /**
     * A new document starts in the tab (navigation, reload, also of the same URL): what was picked is gone with the old one.
     * The page is told to stop too: should the load not replace the document after all, its overlay must not stay.
     */
    fun onPageStarted(tabId: Long) {
        if (_ui.value?.tabId == tabId) hardReset(tabId, stopPage = true)
    }

    /** The page moved on without a new document (history API) or finished loading: a different URL ends picking too. */
    fun onNavigated(tabId: Long, url: String) {
        if (current(tabId) == null) return
        if (url.substringBefore('#') != startUrl.substringBefore('#')) hardReset(tabId, stopPage = true)
    }

    // --- Picking ---

    /** The page reported a tap. Accepted from the top frame at the tab's own origin, while picking (and not saving), with the token only. */
    private fun onMessage(tabId: Long, webView: MonoWebView, message: String?, isMainFrame: Boolean, sourceOrigin: String) {
        if (core.webViews[tabId] !== webView || !isMainFrame || !PageMenuLogic.fromPageOrigin(sourceOrigin, webView.url)) return
        val open = current(tabId) ?: return
        if (open.busy || token.isEmpty()) return
        val picked = PickerMessages.parseSelection(message, token) ?: return
        chain = picked.chain
        rooted = picked.rooted
        level = 0
        resolve()
    }

    /** Asks the page which candidate selector of [level] matches exactly that element, then shows the answer. */
    private fun resolve() {
        val open = _ui.value ?: return
        val webView = core.webViews[open.tabId] ?: return
        val node = chain.getOrNull(level) ?: return
        val candidates = ElementSelector.candidates(chain, level, rooted)
        val label = ElementSelector.label(node)
        val ask = ++generation
        val show = { selector: String? ->
            if (ask == generation) {
                _ui.value = _ui.value?.takeIf { it.tabId == open.tabId }?.copy(
                    label = label, selector = selector, failed = selector == null, previewing = false,
                    canWider = level + 1 < chain.size, canNarrower = level > 0,
                )
            }
        }
        if (candidates.isEmpty()) {
            // Nothing to test, but a preview of the element we leave must not stay (the page's `test` would have ended it).
            runCatching { webView.evaluateJavascript(page("preview", "false"), null) }
            return show(null)
        }
        runCatching {
            webView.evaluateJavascript(page("test", level.toString(), PickerMessages.candidatesArg(candidates))) { raw ->
                show(candidates.getOrNull(PickerMessages.parseTest(raw, candidates.size)))
            }
        }.onFailure { show(null) }
    }

    /** "Wider" (the parent element) / "Narrower" (back towards the tapped one). */
    fun wider() {
        if (_ui.value?.busy != true && chain.isNotEmpty() && level + 1 < chain.size) {
            level++
            resolve()
        }
    }

    fun narrower() {
        if (_ui.value?.busy != true && level > 0) {
            level--
            resolve()
        }
    }

    /** "Preview": hides the element in the page for a moment (and shows it again). */
    fun togglePreview() {
        val open = _ui.value ?: return
        if (open.selector == null || open.busy) return
        val on = !open.previewing
        val webView = core.webViews[open.tabId] ?: return
        val ask = generation // another selection (or the end of picking) meanwhile makes the answer stale
        runCatching {
            webView.evaluateJavascript(page("preview", on.toString())) { raw ->
                if (raw == "1" && ask == generation) _ui.value = _ui.value?.takeIf { it.tabId == open.tabId }?.copy(previewing = on)
            }
        }
    }

    // --- Saving ---

    /**
     * "Remove": saves `host##selector`, hides the element in the open page, offers Undo. Once started, saving always ends
     * with the message (and a rule it added can be undone): Cancel is ignored meanwhile ([cancel]), and a reset of picking
     * (a new page) only skips hiding the element in a document that is not the picked one.
     */
    fun remove() {
        val open = _ui.value ?: return
        val selector = open.selector ?: return
        if (open.busy) return
        val rule = ElementRules.build(open.host, selector) ?: return core.toast(R.string.picker_failed)
        _ui.value = open.copy(busy = true)
        val session = token
        core.scope.launch {
            val result = withContext(Dispatchers.IO) { addRule(rule) }
            // Not merely the same tab: picking may have been reset by a new page and started again meanwhile.
            val sameSession = token == session
            if (result == RuleResult.FAILED) {
                if (sameSession) _ui.value = _ui.value?.copy(busy = false)
                return@launch core.toast(R.string.adblock_rules_failed)
            }
            val webView = core.webViews[open.tabId]
            val pageHost = HostUtils.hostOfUrl(webView?.url)
            if (sameSession) {
                _ui.value = null
                token = ""
                chain = emptyList()
                generation++
                // The same document only: after a navigation the engine applies the rule by itself.
                if (webView != null) runCatching { webView.evaluateJavascript(page("commit", PickerMessages.jsString(selector)), null) }
                lock(open.tabId, false)
            }
            _version.value++
            val active = adBlocker.isEnabledFor(pageHost) && !NativeAdblock.failed
            val text = core.str(if (active) R.string.picker_removed else R.string.picker_removed_off)
            // Undo only takes back what this save added: a rule that was there already stays.
            if (result == RuleResult.ADDED) {
                core.showMessage(text, core.str(R.string.picker_undo)) { restore(open.tabId, RemovedElement(selector, rule), silent = true) }
            } else {
                core.showMessage(text)
            }
        }
    }

    /** Brings an element back: the rule leaves the user's rules; the open page shows it again as far as it can without a reload. Not from a private tab (it must not write the rules file). */
    fun restore(tabId: Long, element: RemovedElement, silent: Boolean = false) {
        if (core.isPrivate(tabId) && !silent) return
        core.scope.launch {
            val ok = withContext(Dispatchers.IO) { removeRule(element.line) }
            if (!ok) return@launch core.toast(R.string.adblock_rules_failed)
            _version.value++
            // Only a page whose picker script was installed at document start may get a call carrying the API key: on
            // any other page (e.g. a tab promoted from Glance) the page itself could define the entry point and read the key.
            val webView = core.webViews[tabId]
            if ((webView as? MonoWebView)?.pickerReady == true) {
                runCatching { webView.evaluateJavascript(page("unhide", PickerMessages.jsString(element.selector)), null) }
            }
            if (!silent) core.toast(R.string.picker_restored)
        }
    }

    /**
     * Every removed element of a site comes back ("Reset all for this site"): one write. [onDone] runs once the engine
     * has the new rules (a reload before that would hide the elements again), with false when they could not be saved.
     */
    fun restoreAll(tabId: Long, elements: List<RemovedElement>, onDone: (restored: Boolean) -> Unit) {
        if (core.isPrivate(tabId) || elements.isEmpty()) return onDone(true)
        core.scope.launch {
            val ok = withContext(Dispatchers.IO) {
                adBlocker.updateUserRules { current -> elements.fold(current) { text, e -> ElementRules.remove(text, e.line) } }
            }
            if (ok) {
                _version.value++
                suspendCoroutine { continuation -> adBlocker.whenRulesApplied { continuation.resume(Unit) } }
            } else {
                core.toast(R.string.adblock_rules_failed)
            }
            onDone(ok)
        }
    }

    /** The elements removed on the site of [pageHost] (reads the rules file: suspends off the main thread). */
    suspend fun removedFor(pageHost: String?): List<RemovedElement> =
        withContext(Dispatchers.IO) { ElementRules.forHost(adBlocker.readUserRules(), pageHost) }

    private enum class RuleResult { ADDED, EXISTED, FAILED }

    private fun addRule(rule: String): RuleResult {
        var existed = false
        val ok = adBlocker.updateUserRules { current ->
            val next = ElementRules.add(current, rule)
            when {
                next == current -> { existed = true; current }
                next.length > FilterListManager.MAX_USER_RULES_CHARS -> null
                else -> next
            }
        }
        return if (!ok) RuleResult.FAILED else if (existed) RuleResult.EXISTED else RuleResult.ADDED
    }

    private fun removeRule(line: String): Boolean = adBlocker.updateUserRules { current -> ElementRules.remove(current, line) }
}
