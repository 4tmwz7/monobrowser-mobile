package com.voluene.monobrowser.browser

import android.os.SystemClock
import android.webkit.WebView
import com.voluene.monobrowser.R
import com.voluene.monobrowser.ai.AiText
import com.voluene.monobrowser.ai.PageText
import com.voluene.monobrowser.ai.agent.AgentDetails
import com.voluene.monobrowser.ai.agent.AgentEnv
import com.voluene.monobrowser.ai.agent.AgentLimits
import com.voluene.monobrowser.ai.agent.AgentPhase
import com.voluene.monobrowser.ai.agent.AgentScripts
import com.voluene.monobrowser.ai.agent.AgentSession
import com.voluene.monobrowser.ai.agent.AgentState
import com.voluene.monobrowser.ai.agent.AgentTab
import com.voluene.monobrowser.ai.agent.FormField
import com.voluene.monobrowser.ai.agent.FormValue
import com.voluene.monobrowser.ai.agent.LinkHit
import com.voluene.monobrowser.ai.agent.LocalSearch
import com.voluene.monobrowser.ai.agent.NoteHit
import com.voluene.monobrowser.ai.agent.TableData
import com.voluene.monobrowser.ai.agent.UserDetails
import com.voluene.monobrowser.ai.agent.UserDetailsCodec
import com.voluene.monobrowser.data.BookmarkData
import com.voluene.monobrowser.data.HistoryDb
import com.voluene.monobrowser.notes.NotesRepository
import com.voluene.monobrowser.util.StateFile
import com.voluene.monobrowser.util.UrlUtils
import java.io.File
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The agent sheet on screen: one task (and its step log, questions and answer) of the browsing agent. */
class AgentSheet internal constructor(
    val id: Long,
    /** Started from a private tab: it may see private tabs, and nothing of it is saved (no save button). */
    val isPrivate: Boolean,
    internal val session: AgentSession,
) {
    val state: StateFlow<AgentState> get() = session.state
    fun run(task: String) = session.run(task)
    fun cancel() = session.cancel()
    fun confirm(accepted: Boolean) = session.confirm(accepted)
    fun newTask() = session.newTask()
    fun download() = session.download()
}

/**
 * The on-device browsing agent (see `ai/agent/`): the sheet, the browser the agent works on ([BrowserEnv]) and "My details".
 * The model, its status and the language come from [AiController]; tabs are changed only through [commands] and the same
 * calls the rest of the UI uses. Main thread only.
 *
 * Scope: a run that was not started in a private tab sees no private tab at all; one started in a private tab sees them
 * (and opens private tabs), and nothing of it is saved. Private tabs being locked hides them from the agent as from every
 * other surface, and a private run ends when the private UI is dismissed ([dismissPrivate]).
 */
internal class AgentController(
    private val core: TabCore,
    private val commands: TabCommands,
    private val reading: ReadingController,
    private val notes: NotesRepository,
    private val history: HistoryDb,
    private val bookmarks: () -> BookmarkData,
    private val ai: AiController,
    private val openTab: (url: String, isPrivate: Boolean, workspaceId: String) -> Long,
    /** The WebView of a tab, built (and the page restored) when the tab sleeps. */
    private val wake: (Long) -> WebView?,
    private val sleepTab: (Long) -> Unit,
    private val privateLocked: () -> Boolean,
) {
    /** "My details": `files/agent/details.json`, never in the backup, the sync file or the settings. */
    private val detailsFile = StateFile(
        File(File(core.app.filesDir, "agent"), "details.json"), UserDetails(), UserDetailsCodec::decode, UserDetailsCodec::encode, core.scope,
        loadInBackground = true,
    )
    val details: StateFlow<UserDetails> = detailsFile.state

    fun setDetails(value: UserDetails) = detailsFile.update { UserDetailsCodec.sanitize(value) }

    private val _sheet = MutableStateFlow<AgentSheet?>(null)
    val sheet: StateFlow<AgentSheet?> = _sheet.asStateFlow()
    private var nextId = 1L
    private var env: BrowserEnv? = null
    private var stateJob: kotlinx.coroutines.Job? = null

    /** Opens the agent sheet; [fromTabId] is the tab the user is on (its kind decides whether the run is private). */
    fun open(fromTabId: Long) {
        if (!core.settings.aiEnabled) return
        val from = core.tab(fromTabId)
        val isPrivate = from?.isPrivate == true
        if (PrivateLock.redact(privateLocked(), isPrivate)) return
        close()
        val browser = BrowserEnv(isPrivate, from?.workspaceId ?: core.currentWorkspaceId.value)
        env = browser
        val session = AgentSession(ai.model, ai.tracker, core.scope, browser, ai.language, isPrivate)
        _sheet.value = AgentSheet(nextId++, isPrivate, session)
        // Tabs the agent woke to read go back to sleep when the run is over.
        stateJob = core.scope.launch {
            session.state.collect { s ->
                if (s.phase == AgentPhase.DONE || s.phase == AgentPhase.FAILED || s.phase == AgentPhase.CANCELLED) browser.releaseWoken()
            }
        }
        session.start()
    }

    fun close() {
        stateJob?.cancel()
        stateJob = null
        val old = _sheet.value ?: return
        _sheet.value = null
        old.session.close()
        env?.releaseWoken()
        env = null
    }

    /** A private run ends with the rest of the private-scoped UI. */
    fun dismissPrivate() {
        if (_sheet.value?.isPrivate == true) close()
    }

    /** Saves the answer (and its table) as a new note: never from a private run. */
    fun saveToNotes(): Boolean {
        val sheet = _sheet.value ?: return false
        if (sheet.isPrivate) return false
        val state = sheet.state.value
        val answer = state.answer ?: return false
        val text = answer.toMarkdown().ifBlank { return false }
        val id = notes.create(core.str(R.string.agent_note_title, state.task.take(80)) + "\n\n" + text)
        core.toast(R.string.notes_page_added, notes.titleOf(id).ifBlank { core.str(R.string.notes_untitled) })
        return true
    }

    fun shutdown() = close()

    /** What the agent can do to the browser (see [AgentEnv]); one per run. */
    private inner class BrowserEnv(private val runPrivate: Boolean, private val workspace: String) : AgentEnv {
        /** Tabs this run woke up (they slept): put back to sleep afterwards, so reading many tabs does not keep them all alive. */
        private val woken = ArrayDeque<Long>()

        override val details: AgentDetails get() = detailsFile.value

        private fun visible(): List<Tab> =
            core.tabs.value.filter { (runPrivate || !it.isPrivate) && !PrivateLock.redact(privateLocked(), it.isPrivate) }

        override fun tabs(all: Boolean): List<AgentTab> {
            val current = core.currentWorkspaceId.value
            val names = core.workspaces.value.associate { it.id to it.name }
            return visible().filter { all || it.workspaceId == current }.map { t ->
                AgentTab(
                    id = t.id, title = t.title, url = core.errorUrls[t.id] ?: t.url, isPrivate = t.isPrivate,
                    active = t.id == core.activeTabId.value, workspace = if (all) names[t.workspaceId].orEmpty() else "",
                )
            }
        }

        private fun allowed(id: Long): Tab? = visible().firstOrNull { it.id == id }

        override suspend fun readTab(id: Long): PageText? {
            val tab = allowed(id) ?: return null
            if (!UrlUtils.isHttpUrl(tab.url) || id in core.errorUrls) return null
            ready(id) ?: return null
            return withTimeoutOrNull(EXTRACT_TIMEOUT_MS) {
                suspendCancellableCoroutine { cont ->
                    reading.extractPageText(id) { article -> if (cont.isActive) cont.resume(article?.let(AiText::fromArticle)) }
                }
            }
        }

        override fun switchTab(id: Long): Boolean {
            if (allowed(id) == null) return false
            commands.switchTo(id)
            return true
        }

        override fun openUrl(url: String): Long? {
            if (!UrlUtils.isHttpUrl(url)) return null
            return runCatching { openTab(url, runPrivate, workspace) }.getOrNull()
        }

        override fun closeTabs(ids: List<Long>): Int {
            var closed = 0
            for (id in ids) {
                if (allowed(id) == null) continue
                commands.closeTab(id)
                if (core.tab(id) == null) closed++
            }
            return closed
        }

        override suspend fun searchBookmarks(query: String, limit: Int): List<LinkHit> {
            val words = LocalSearch.words(query)
            return withContext(Dispatchers.Default) {
                bookmarks().bookmarks.asSequence().filter { LocalSearch.matches(it.title + " " + it.url, words) }
                    .map { LinkHit(it.title, it.url) }.take(limit).toList()
            }
        }

        override suspend fun searchHistory(query: String, limit: Int): List<LinkHit> {
            val words = LocalSearch.words(query)
            val base = words.maxByOrNull { it.length } ?: return emptyList()
            return withContext(Dispatchers.IO) {
                history.search(base, 300).asSequence().filter { LocalSearch.matches(it.title + " " + it.url, words) }
                    .distinctBy { it.url }.map { LinkHit(it.title, it.url) }.take(limit).toList()
            }
        }

        override suspend fun searchNotes(query: String, limit: Int): List<NoteHit> {
            val words = LocalSearch.words(query)
            if (words.isEmpty()) return emptyList()
            val found = notes.notes.value.filter { meta -> words.all { it in meta.searchKey } }.take(limit)
            return withContext(Dispatchers.IO) {
                found.map { NoteHit(it.id, it.title, LocalSearch.snippet(notes.read(it.id), words)) }
            }
        }

        override suspend fun extractTable(id: Long, prices: Boolean): TableData? {
            if (!pageOk(id)) return null
            ready(id) ?: return null
            return AgentScripts.parseTable(evaluate(id, AgentScripts.table(prices)))
        }

        override suspend fun formFields(id: Long): List<FormField>? {
            if (!pageOk(id)) return null
            ready(id) ?: return null
            return AgentScripts.parseFields(evaluate(id, AgentScripts.FIELDS))
        }

        override suspend fun fillForm(id: Long, values: List<FormValue>): Int {
            if (!pageOk(id) || values.isEmpty()) return 0
            ready(id) ?: return 0
            return AgentScripts.parseCount(evaluate(id, AgentScripts.fill(values)))
        }

        private fun pageOk(id: Long): Boolean {
            val tab = allowed(id) ?: return false
            return UrlUtils.isHttpUrl(tab.url) && id !in core.errorUrls
        }

        /** The tab's WebView with its page loaded (waking the tab when it sleeps; a few seconds at most). */
        private suspend fun ready(id: Long): WebView? {
            if (core.webViews[id] == null) {
                val view = wake(id) ?: return null
                woken.addLast(id)
                // Keeps at most a few woken tabs alive.
                while (woken.size > MAX_WOKEN) woken.removeFirst().let(::sleepIfIdle)
                delay(WAKE_SETTLE_MS)
                if (view !== core.webViews[id]) return null
            }
            val deadline = SystemClock.elapsedRealtime() + LOAD_WAIT_MS
            while (core.tab(id)?.isLoading == true && SystemClock.elapsedRealtime() < deadline) delay(150)
            return core.webViews[id]
        }

        private suspend fun evaluate(id: Long, script: String): String? = withTimeoutOrNull(EXTRACT_TIMEOUT_MS) {
            suspendCancellableCoroutine { cont ->
                val view = core.webViews[id]
                if (view == null) {
                    cont.resume(null)
                } else {
                    runCatching { view.evaluateJavascript(script) { if (cont.isActive) cont.resume(it) } }
                        .onFailure { if (cont.isActive) cont.resume(null) }
                }
            }
        }

        private fun sleepIfIdle(id: Long) {
            val tab = core.tab(id) ?: return
            if (tab.isPrivate || tab.pinned || tab.neverSleep || id == core.activeTabId.value) return
            sleepTab(id)
        }

        fun releaseWoken() {
            while (woken.isNotEmpty()) sleepIfIdle(woken.removeFirst())
        }
    }

    private companion object {
        const val EXTRACT_TIMEOUT_MS = 10_000L
        const val LOAD_WAIT_MS = 12_000L
        const val WAKE_SETTLE_MS = 400L
        const val MAX_WOKEN = 3
    }
}
