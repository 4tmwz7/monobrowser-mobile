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
 * Safety: the page talks to the app through one WebMessageListener, accepted from the top frame of the tab's own origin
 * while the picker is on, with the one-time token the app gave the script. What a page can say is only a description of its own
 * elements; the selectors are built here from it ([ElementSelector], which also checks the final text), so a page cannot put
 * other filter syntax into the rules file. Private tabs are not supported: a saved rule would put the visited host into
 * the on-disk rules (and backups), which a private tab must not do. Main thread, except the rules file (IO).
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
    private var level = 0
    private var generation = 0
    private val rulesLock = Any()

    /** The picker's bridge on a WebView (normal tabs only; not the Glance preview). */
    fun wire(tab: Tab, webView: MonoWebView) {
        if (tab.isPrivate || core.glance.value?.id == tab.id) return
        if (!WebViewSupport.has(WebViewFeature.WEB_MESSAGE_LISTENER)) return
        val id = tab.id
        runCatching {
            WebViewCompat.addWebMessageListener(webView, PickerScript.BRIDGE, setOf("*")) { _, message, sourceOrigin, isMainFrame, _ ->
                onMessage(id, webView, message.data, isMainFrame, sourceOrigin.toString())
            }
        }
    }

    private fun current(tabId: Long): ElementPickerUi? = _ui.value?.takeIf { it.tabId == tabId }

    // --- Starting and stopping ---

    /** Menu entry "Remove element": starts picking on the tab's page (toasts why not when it cannot). */
    fun start(tabId: Long) {
        val tab = core.tab(tabId) ?: return
        val webView = core.webViews[tabId]
        val url = webView?.url.orEmpty()
        if (tab.isPrivate) return core.toast(R.string.picker_private)
        val host = ElementRules.ruleHost(HostUtils.hostOfUrl(url))
        if (webView == null || host == null || !url.startsWith("http", ignoreCase = true) || tabId in core.errorUrls ||
            core.glance.value?.id == tabId || !WebViewSupport.has(WebViewFeature.WEB_MESSAGE_LISTENER)
        ) return core.toast(R.string.picker_unavailable)
        cancel()
        token = java.util.UUID.randomUUID().toString()
        startUrl = url
        chain = emptyList()
        level = 0
        _ui.value = ElementPickerUi(tabId, host)
        val started = token
        runCatching {
            webView.evaluateJavascript(PickerScript.run("start", PickerMessages.jsString(started))) { raw ->
                if (raw != "1" && token == started) {
                    cancel()
                    core.toast(R.string.picker_unavailable)
                }
            }
        }.onFailure {
            cancel()
            core.toast(R.string.picker_unavailable)
        }
    }

    /** Ends picking without saving anything (Cancel, Back, another tab, a navigation). */
    fun cancel() {
        val open = _ui.value ?: return
        _ui.value = null
        token = ""
        chain = emptyList()
        generation++
        core.webViews[open.tabId]?.let { web -> runCatching { web.evaluateJavascript(PickerScript.call("stop"), null) } }
    }

    fun forgetTab(id: Long) {
        if (_ui.value?.tabId == id) {
            _ui.value = null
            token = ""
        }
    }

    /** The page moved on (another document): what was picked is gone with it. */
    fun onNavigated(tabId: Long, url: String) {
        if (_ui.value?.tabId != tabId) return
        if (url.substringBefore('#') != startUrl.substringBefore('#')) cancel()
    }

    // --- Picking ---

    /** The page reported a tap. Accepted from the top frame at the tab's own origin, while picking, with the token only. */
    private fun onMessage(tabId: Long, webView: MonoWebView, message: String?, isMainFrame: Boolean, sourceOrigin: String) {
        if (core.webViews[tabId] !== webView || !isMainFrame || !PageMenuLogic.fromPageOrigin(sourceOrigin, webView.url)) return
        if (current(tabId) == null || token.isEmpty()) return
        val picked = PickerMessages.parseSelection(message, token) ?: return
        chain = picked.chain
        level = 0
        resolve()
    }

    /** Asks the page which candidate selector of [level] matches exactly that element, then shows the answer. */
    private fun resolve() {
        val open = _ui.value ?: return
        val webView = core.webViews[open.tabId] ?: return
        val node = chain.getOrNull(level) ?: return
        val candidates = ElementSelector.candidates(chain, level)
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
        if (candidates.isEmpty()) return show(null)
        runCatching {
            webView.evaluateJavascript(PickerScript.call("test", level.toString(), PickerMessages.candidatesArg(candidates))) { raw ->
                show(candidates.getOrNull(PickerMessages.parseTest(raw, candidates.size)))
            }
        }.onFailure { show(null) }
    }

    /** "Wider" (the parent element) / "Narrower" (back towards the tapped one). */
    fun wider() {
        if (chain.isNotEmpty() && level + 1 < chain.size) {
            level++
            resolve()
        }
    }

    fun narrower() {
        if (level > 0) {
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
        runCatching {
            webView.evaluateJavascript(PickerScript.call("preview", on.toString())) { raw ->
                if (raw == "1") _ui.value = _ui.value?.takeIf { it.tabId == open.tabId }?.copy(previewing = on)
            }
        }
    }

    // --- Saving ---

    /** "Remove": saves `host##selector`, hides the element in the open page, offers Undo. */
    fun remove() {
        val open = _ui.value ?: return
        val selector = open.selector ?: return
        if (open.busy) return
        val rule = ElementRules.build(open.host, selector) ?: return core.toast(R.string.picker_failed)
        _ui.value = open.copy(busy = true)
        core.scope.launch {
            val saved = withContext(Dispatchers.IO) { addRule(rule) }
            if (_ui.value?.tabId != open.tabId) return@launch // cancelled / left meanwhile; the rule stays saved
            if (!saved) {
                _ui.value = _ui.value?.copy(busy = false)
                return@launch core.toast(R.string.adblock_rules_failed)
            }
            val webView = core.webViews[open.tabId]
            val pageHost = HostUtils.hostOfUrl(webView?.url)
            _ui.value = null
            token = ""
            chain = emptyList()
            generation++
            // The same document only: after a navigation the engine applies the rule by itself.
            if (webView != null) runCatching { webView.evaluateJavascript(PickerScript.call("commit", PickerMessages.jsString(selector)), null) }
            _version.value++
            val active = adBlocker.isEnabledFor(pageHost) && !NativeAdblock.failed
            core.showMessage(
                core.str(if (active) R.string.picker_removed else R.string.picker_removed_off),
                core.str(R.string.picker_undo),
            ) { restore(open.tabId, RemovedElement(selector, rule), silent = true) }
        }
    }

    /** Brings an element back: the rule leaves the user's rules; the open page shows it again as far as it can without a reload. */
    fun restore(tabId: Long, element: RemovedElement, silent: Boolean = false) {
        core.scope.launch {
            val ok = withContext(Dispatchers.IO) { removeRule(element.line) }
            if (!ok) return@launch core.toast(R.string.adblock_rules_failed)
            _version.value++
            val webView = core.webViews[tabId]
            if (webView != null) {
                runCatching { webView.evaluateJavascript(PickerScript.run("unhide", PickerMessages.jsString(element.selector)), null) }
            }
            if (!silent) core.toast(R.string.picker_restored)
        }
    }

    /** The elements removed on the site of [pageHost] (reads the rules file: suspends off the main thread). */
    suspend fun removedFor(pageHost: String?): List<RemovedElement> =
        withContext(Dispatchers.IO) { ElementRules.forHost(adBlocker.readUserRules(), pageHost) }

    private fun addRule(rule: String): Boolean = synchronized(rulesLock) {
        val current = adBlocker.readUserRules()
        val next = ElementRules.add(current, rule)
        if (next == current) return true
        if (next.length > FilterListManager.MAX_USER_RULES_CHARS) return false
        adBlocker.writeUserRules(next)
    }

    private fun removeRule(line: String): Boolean = synchronized(rulesLock) {
        val current = adBlocker.readUserRules()
        val next = ElementRules.remove(current, line)
        if (next == current) return true
        adBlocker.writeUserRules(next)
    }
}
