package com.voluene.monobrowser.browser

import android.webkit.WebView
import com.voluene.monobrowser.R
import com.voluene.monobrowser.data.Workspace
import com.voluene.monobrowser.data.WorkspaceOps
import com.voluene.monobrowser.handoff.CobrowseHost
import com.voluene.monobrowser.handoff.HandoffCapture
import com.voluene.monobrowser.handoff.HandoffEvent
import com.voluene.monobrowser.handoff.HandoffHost
import com.voluene.monobrowser.handoff.HandoffScripts
import com.voluene.monobrowser.handoff.HandoffService
import com.voluene.monobrowser.handoff.HandoffTab
import com.voluene.monobrowser.handoff.LocalTab
import com.voluene.monobrowser.handoff.OfferOutcome
import com.voluene.monobrowser.handoff.TabSummary
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** What the controller calls back on the facade ([TabManager]): the operations that change the tab list. */
internal interface HandoffTabsHost {
    /** A normal tab of [workspaceId] (null: the current workspace); with [background] it is not shown. Returns its id. */
    fun openTab(url: String, workspaceId: String?, background: Boolean): Long
    fun closeTab(id: Long)
    fun switchTo(id: Long)

    /** [ordered] (tabs of [workspaceId]) in this order. */
    fun arrange(workspaceId: String, ordered: List<Long>)

    /** A new workspace named [name], switched to; null at the workspace limit. */
    fun createWorkspace(name: String): Workspace?
}

/** The send-a-tab question "send the values of N form fields?": the field names are shown, never the values. */
class FormPrompt(val tabId: Long, val deviceId: String, val deviceName: String, val fields: List<String>, internal val tab: HandoffTab)

/**
 * Handoff and co-browsing on the real tabs ([HandoffHost] for the process-wide [HandoffService], which does the
 * protocol): capturing a page to send it, answering what a peer asks about the open tabs, opening a handed-off page and
 * restoring its state, and the [CobrowseHost] of a shared workspace. Private tabs, internal pages and non-http(s) pages
 * never take part. Main thread only.
 */
internal class HandoffController(
    private val core: TabCore,
    private val commands: TabCommands,
    private val service: HandoffService,
    private val tabsHost: HandoffTabsHost,
) : HandoffHost {
    private val _formPrompt = MutableStateFlow<FormPrompt?>(null)

    /** Set while the user is asked whether to send form values along with a tab. */
    val formPrompt: StateFlow<FormPrompt?> = _formPrompt.asStateFlow()

    /** Handed-off tabs whose page state is restored when their first load finishes. */
    private val pendingRestore = HashMap<Long, HandoffTab>()
    private var changeJob: Job? = null
    private val eventJob: Job = core.scope.launch { service.events.collect(::onEvent) }

    private val mainLabel: String get() = core.str(R.string.workspace_main)

    /** The address a tab stands for (an error page keeps the address that failed). */
    private fun urlOf(tab: Tab): String = core.errorUrls[tab.id] ?: tab.url

    private fun workspaceName(id: String): String? =
        core.workspaces.value.firstOrNull { it.id == id }?.let { WorkspaceOps.displayName(it, mainLabel) }

    fun shutdown() {
        eventJob.cancel()
        changeJob?.cancel()
        _formPrompt.value = null
    }

    // ---- HandoffHost ----

    override fun listTabs(): List<TabSummary> =
        HandoffTabs.summaries(core.tabs.value, core.workspaces.value, mainLabel, core.activeTabId.value, ::urlOf)

    override suspend fun captureForPeer(tid: String): HandoffTab? {
        val tab = tid.toLongOrNull()?.let { core.tabs.value.firstOrNull { t -> t.id == it } } ?: return null
        if (!HandoffTabs.shareable(tab, ::urlOf)) return null
        // A sleeping tab has no page to ask: the address and title are all there is. Never form values on a pull.
        val raw = if (core.webViews[tab.id] != null) evaluate(tab.id, HandoffScripts.CAPTURE_NO_FORMS) else null
        return HandoffCapture.build(raw, urlOf(tab), tab.title, workspaceName(tab.workspaceId), withForms = false)
    }

    override fun openHandedOff(tab: HandoffTab): Boolean {
        if (!HandoffCapture.isOpenable(tab)) return false
        val id = tabsHost.openTab(tab.url, null, background = false)
        if (HandoffTabs.needsRestore(tab)) pendingRestore[id] = tab
        return true
    }

    override fun activeWorkspace(): Pair<String, String>? {
        val active = core.tab(core.activeTabId.value) ?: return null
        val name = workspaceName(active.workspaceId) ?: return null
        return active.workspaceId to name
    }

    override fun cobrowseHost(workspaceId: String): CobrowseHost? =
        if (core.workspaces.value.any { it.id == workspaceId }) WorkspaceTabsHost(workspaceId) else null

    override fun createMirror(name: String): Pair<String, CobrowseHost>? {
        val before = core.tabs.value.map { it.id }.toSet()
        val workspace = tabsHost.createWorkspace(name) ?: return null
        val host = WorkspaceTabsHost(workspace.id)
        // The workspace starts with a blank tab of its own: it is not shared and goes once the first mirrored tab is there.
        core.tabs.value.filter { it.workspaceId == workspace.id && it.id !in before }.forEach { host.placeholders[it.id] = urlOf(it) }
        return workspace.id to host
    }

    override fun workspaceExists(workspaceId: String): Boolean = core.workspaces.value.any { it.id == workspaceId }

    override fun observeChanges(listener: (() -> Unit)?) {
        changeJob?.cancel()
        changeJob = null
        if (listener == null) return
        changeJob = core.scope.launch {
            // What a session reports: which tabs exist, where, at which address and title, and whether they still load.
            kotlinx.coroutines.flow.combine(core.tabs, core.workspaces) { tabs, workspaces ->
                tabs.map { listOf(it.id, it.workspaceId, urlOf(it), it.title, it.isLoading, it.isPrivate) } to workspaces.map { it.id }
            }.distinctUntilChanged().drop(1).collect { listener() }
        }
    }

    // ---- sending a tab ----

    /** Sends the page of [tabId] to the paired device [deviceId]; asks first when the page has form values worth sending. */
    fun sendTab(tabId: Long, deviceId: String, deviceName: String) {
        val tab = core.tab(tabId)
        if (tab == null || !HandoffTabs.shareable(tab, ::urlOf)) {
            core.toast(R.string.handoff_send_unavailable)
            return
        }
        core.scope.launch {
            val raw = if (core.webViews[tabId] != null) evaluate(tabId, HandoffScripts.CAPTURE_WITH_FORMS) else null
            val captured = HandoffCapture.build(raw, urlOf(tab), tab.title, workspaceName(tab.workspaceId), withForms = true)
            if (captured == null) {
                core.toast(R.string.handoff_send_unavailable)
            } else if (captured.forms.isNotEmpty()) {
                _formPrompt.value = FormPrompt(tabId, deviceId, deviceName, HandoffCapture.formLabels(captured.forms), captured)
            } else {
                deliver(deviceId, deviceName, captured)
            }
        }
    }

    /** The answer to [formPrompt]: with the form values, without them, or not at all. */
    fun answerFormPrompt(withForms: Boolean?) {
        val prompt = _formPrompt.value ?: return
        _formPrompt.value = null
        if (withForms == null) return
        val tab = if (withForms) prompt.tab else HandoffCapture.withoutForms(prompt.tab)
        core.scope.launch { deliver(prompt.deviceId, prompt.deviceName, tab) }
    }

    private suspend fun deliver(deviceId: String, deviceName: String, tab: HandoffTab) {
        val outcome = service.sendTab(deviceId, tab)
        onEvent(HandoffEvent.OfferAnswered(deviceName, outcome))
    }

    private fun onEvent(event: HandoffEvent) {
        when (event) {
            is HandoffEvent.OfferAnswered -> when (event.outcome) {
                OfferOutcome.OPENED -> core.toast(R.string.handoff_sent_opened, event.deviceName)
                OfferOutcome.DISMISSED -> core.toast(R.string.handoff_sent_dismissed, event.deviceName)
                OfferOutcome.ERROR -> core.toast(R.string.handoff_sent_error, event.deviceName)
                OfferOutcome.OFFLINE -> core.toast(R.string.handoff_sent_offline, event.deviceName)
                OfferOutcome.TIMEOUT -> core.toast(R.string.handoff_sent_timeout, event.deviceName)
            }
            is HandoffEvent.CobrowseStarted -> core.toast(R.string.handoff_cobrowse_started, event.deviceName)
            is HandoffEvent.CobrowseEnded -> core.toast(
                when {
                    event.connectionLost -> R.string.handoff_cobrowse_lost
                    event.byPeer -> R.string.handoff_cobrowse_ended_peer
                    else -> R.string.handoff_cobrowse_ended
                },
                event.deviceName,
            )
            is HandoffEvent.InviteDeclined -> core.toast(R.string.handoff_invite_declined, event.deviceName)
            is HandoffEvent.InviteFailed -> core.toast(R.string.handoff_invite_failed, event.deviceName)
        }
    }

    // ---- restoring a handed-off page ----

    /** A page finished loading: the first one of a handed-off tab gets its scroll position, form values and media time back. */
    fun onPageFinished(tabId: Long) {
        val tab = pendingRestore.remove(tabId) ?: return
        val script = HandoffScripts.restore(tab)
        // Pages often build their DOM after the load event: the script runs again a little later (it is safe to repeat).
        HandoffScripts.RESTORE_DELAYS_MS.forEach { delayMs ->
            core.scope.launch {
                if (delayMs > 0) delay(delayMs)
                core.webViews[tabId]?.let { web -> runCatching { web.evaluateJavascript(script, null) } }
            }
        }
    }

    /** A tab closed: nothing is left to restore into it. */
    fun forgetTab(tabId: Long) {
        pendingRestore.remove(tabId)
    }

    // ---- page scripts ----

    /** Runs [script] in the tab's page and returns the raw JSON of its result; null without a page or an answer. */
    private suspend fun evaluate(tabId: Long, script: String): String? {
        val web: WebView = core.webViews[tabId] ?: return null
        return withTimeoutOrNull(SCRIPT_TIMEOUT_MS) {
            suspendCancellableCoroutine<String?> { cont ->
                try {
                    web.evaluateJavascript(script) { value -> if (cont.isActive) cont.resume(value) }
                } catch (e: Exception) {
                    if (cont.isActive) cont.resume(null)
                }
            }
        }
    }

    // ---- the tabs of a shared workspace ----

    private inner class WorkspaceTabsHost(private val workspaceId: String) : CobrowseHost {
        /** The blank tab(s) a mirror workspace started with, by the address they had: not shared, closed once real tabs arrive. */
        val placeholders = HashMap<Long, String>()

        override fun localTabs(): List<LocalTab> = HandoffTabs.cobrowseTabs(core.tabs.value, workspaceId, placeholders.keys, ::urlOf)

        override fun openTab(url: String, title: String): Int? {
            val id = tabsHost.openTab(url, workspaceId, background = true)
            // A background tab asleep has no title until it loads: it takes the peer's, so it is not reported back as blank.
            core.update(id) { it.copy(title = title) }
            retirePlaceholders()
            return id.toInt()
        }

        private fun retirePlaceholders() {
            for ((id, initial) in placeholders.entries.toList()) {
                val tab = core.tab(id)
                placeholders.remove(id)
                // A blank tab nobody used goes; one the user has navigated in is theirs and takes part like any other.
                if (tab != null && urlOf(tab) == initial) tabsHost.closeTab(id)
            }
        }

        override fun navigateTab(tabId: Int, url: String) = commands.navigate(tabId.toLong(), url)

        override fun closeTab(tabId: Int) = tabsHost.closeTab(tabId.toLong())

        override fun applyOrder(tabIds: List<Int>) = tabsHost.arrange(workspaceId, tabIds.map { it.toLong() })

        override fun activeTabId(): Int? = core.activeTabId.value.toInt().takeIf { it > 0 }

        override fun setActiveTab(tabId: Int) = tabsHost.switchTo(tabId.toLong())

        override suspend fun scrollFraction(tabId: Int): Double? =
            evaluate(tabId.toLong(), HandoffScripts.SCROLL_FRACTION)?.toDoubleOrNull()?.takeIf { it.isFinite() }

        override fun scrollTo(tabId: Int, fraction: Double) {
            core.webViews[tabId.toLong()]?.let { web -> runCatching { web.evaluateJavascript(HandoffScripts.scrollTo(fraction), null) } }
        }
    }

    private companion object {
        const val SCRIPT_TIMEOUT_MS = 2_500L
    }
}
