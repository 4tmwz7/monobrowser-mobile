package com.voluene.monobrowser.browser

import android.os.SystemClock
import com.voluene.monobrowser.MonoApp
import com.voluene.monobrowser.R
import com.voluene.monobrowser.adblock.HostUtils
import com.voluene.monobrowser.ai.AiMode
import com.voluene.monobrowser.ai.AiModelTracker
import com.voluene.monobrowser.ai.AiPrompts
import com.voluene.monobrowser.ai.AiSession
import com.voluene.monobrowser.ai.AiTask
import com.voluene.monobrowser.ai.AiText
import com.voluene.monobrowser.ai.ModelStatus
import com.voluene.monobrowser.ai.OnDeviceModel
import com.voluene.monobrowser.ai.PageText
import com.voluene.monobrowser.ai.mlkit.MlKitOnDeviceModel
import com.voluene.monobrowser.notes.NotesRepository
import com.voluene.monobrowser.reader.BlockKind
import com.voluene.monobrowser.reader.ReaderArticle
import com.voluene.monobrowser.reader.ReaderBlock
import com.voluene.monobrowser.util.UrlUtils
import kotlin.coroutines.resume
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/** Whether this phone can run the on-device AI (asked once, lazily; see [AiController.refreshSupport]). */
enum class AiSupport { UNKNOWN, SUPPORTED, UNSUPPORTED }

/** The AI sheet on screen: one summary or conversation about [tabId]'s page. */
class AiSheet internal constructor(
    val id: Long,
    val tabId: Long,
    val mode: AiMode,
    val title: String,
    val url: String,
    /** Opened on a private tab: nothing of it is ever saved (the sheet has no save button). */
    val isPrivate: Boolean,
    internal val session: AiSession,
    internal val language: String,
) {
    val state get() = session.state
    fun ask(question: String) = session.ask(question)
    fun stop() = session.stop()
    fun retry() = session.retry()
    fun download() = session.download()
}

/**
 * On-device AI (Gemini Nano through ML Kit GenAI, see `ai/`): "Summarize page" and "Ask about this page" in a sheet that
 * streams the answer, and the model's status / download for the settings. Everything runs on the phone. The page text comes
 * from the reader extraction ([ReadingController.extractPageText]). Private tabs may use it (it is on-device) but nothing is
 * saved from them, and their sheet closes with the other private-scoped UI ([dismissPrivate]). Main thread only.
 *
 * A later agent that acts on tabs takes [model] (an [OnDeviceModel]), [tracker] and `core.tabs` / `TabCommands` from here.
 */
internal class AiController(
    private val core: TabCore,
    private val reading: ReadingController,
    private val notes: NotesRepository,
    private val monoApp: MonoApp,
    modelFactory: (() -> OnDeviceModel)? = null,
    private val privateLocked: () -> Boolean,
) {
    private val modelLazy = lazy<OnDeviceModel> { modelFactory?.invoke() ?: MlKitOnDeviceModel(core.app) }

    /** The model; nothing is created (or bound to the system's AI component) before the first use. */
    val model: OnDeviceModel get() = modelLazy.value
    val tracker = AiModelTracker({ model }, core.scope)

    private val _sheet = MutableStateFlow<AiSheet?>(null)
    val sheet: StateFlow<AiSheet?> = _sheet.asStateFlow()

    private val _support = MutableStateFlow(AiSupport.UNKNOWN)
    val support: StateFlow<AiSupport> = _support.asStateFlow()
    private var supportCheckedAt = 0L
    private var supportChecking = false
    private var modelCheckedAt = 0L
    private var nextSheetId = 1L

    /** The language answers come in: the app's language. */
    val language: String get() = AiPrompts.languageCode(core.localizedContext.resources.configuration.locales[0].toLanguageTag())

    /**
     * Asks the model (once; a phone that said no is asked again after a few minutes, the system's AI component may just
     * have finished setting up) whether any AI feature works here. Cheap, but not done before the menu is first opened.
     */
    fun refreshSupport(force: Boolean = false) {
        if (!core.settings.aiEnabled || supportChecking) return
        val now = SystemClock.elapsedRealtime()
        if (!force) {
            if (_support.value == AiSupport.SUPPORTED) return
            if (_support.value == AiSupport.UNSUPPORTED && now - supportCheckedAt < RECHECK_MS) return
        }
        supportChecking = true
        core.scope.launch {
            try {
                val lang = language
                val summary = tracker.check(AiTask.SUMMARIZE, lang)
                val ask = tracker.check(AiTask.ASK, lang)
                _support.value = if (summary.status != ModelStatus.UNAVAILABLE || ask.status != ModelStatus.UNAVAILABLE) AiSupport.SUPPORTED else AiSupport.UNSUPPORTED
                supportCheckedAt = SystemClock.elapsedRealtime()
            } finally {
                supportChecking = false
            }
        }
    }

    /** Settings: asks the model for its status (not more often than every few seconds). */
    fun refreshModel() {
        val now = SystemClock.elapsedRealtime()
        if (now - modelCheckedAt < MODEL_RECHECK_MS) return
        modelCheckedAt = now
        core.scope.launch { tracker.check(AiTask.ASK, language) }
    }

    /** Settings: downloads the model (Gemini Nano). */
    fun downloadModel() {
        tracker.startDownload(AiTask.ASK, language)
    }

    /** Opens the sheet for the page of [tabId] (a summary, or questions about it). */
    fun open(mode: AiMode, tabId: Long) {
        if (!core.settings.aiEnabled) return
        val tab = core.tab(tabId) ?: return
        if (!UrlUtils.isHttpUrl(tab.url) || tabId in core.errorUrls) return core.toast(R.string.ai_page_unavailable)
        if (PrivateLock.redact(privateLocked(), tab.isPrivate)) return
        close()
        val lang = language
        val session = AiSession(model, tracker, core.scope, mode, lang) { pageText(tabId) }
        val title = tab.title.ifBlank { UrlUtils.shortUrlLabel(tab.url) }
        _sheet.value = AiSheet(nextSheetId++, tabId, mode, title, tab.url, tab.isPrivate, session, lang)
        session.start()
    }

    fun close() {
        val old = _sheet.value ?: return
        _sheet.value = null
        old.session.close()
    }

    /** The sheet of a private tab closes with the rest of the private-scoped UI. */
    fun dismissPrivate() {
        if (_sheet.value?.isPrivate == true) close()
    }

    /** The sheet follows its page: another tab (or none) on screen, or the tab gone, closes it. */
    fun onActiveTab(tabId: Long) {
        val open = _sheet.value ?: return
        if (open.tabId != tabId || core.tab(open.tabId) == null) close()
    }

    private suspend fun pageText(tabId: Long): PageText? = withTimeoutOrNull(EXTRACT_TIMEOUT_MS) {
        suspendCancellableCoroutine { cont ->
            reading.extractPageText(tabId) { article -> if (cont.isActive) cont.resume(article?.let(AiText::fromArticle)) }
        }
    }

    /** Appends the answer(s) of the sheet, quoted with the page, to the latest note. Never from a private tab. */
    fun saveToNotes(): Boolean {
        val sheet = _sheet.value ?: return false
        if (sheet.isPrivate || !UrlUtils.isHttpUrl(sheet.url)) return false
        val text = sheet.state.value.answerText.ifBlank { return false }
        val id = notes.appendQuote(text, sheet.title, sheet.url)
        core.toast(R.string.notes_page_added, notes.titleOf(id).ifBlank { core.str(R.string.notes_untitled) })
        return true
    }

    /** Reads the latest answer aloud through the read-aloud player (a private page stays private there). */
    fun readAloud() {
        val sheet = _sheet.value ?: return
        val paragraphs = AiText.speakable(sheet.state.value.lastAnswer)
        if (paragraphs.isEmpty()) return
        val article = ReaderArticle(
            title = sheet.title, site = HostUtils.hostOfUrl(sheet.url).orEmpty().removePrefix("www."), byline = "", url = sheet.url,
            blocks = paragraphs.map { ReaderBlock(BlockKind.PARAGRAPH, it) }, language = sheet.language,
        )
        val player = monoApp.readAloud
        player.privateLocked = privateLocked()
        player.play(article, 0, private = sheet.isPrivate)
        core.showMessage(core.str(R.string.read_aloud_started), core.str(R.string.read_aloud_stop)) { monoApp.readAloud.stop() }
    }

    /** The manager is gone: the sheet, a running download and the model are released. */
    fun shutdown() {
        close()
        tracker.cancelDownload()
        if (modelLazy.isInitialized()) runCatching { model.close() }
    }

    private companion object {
        const val RECHECK_MS = 5 * 60_000L
        const val MODEL_RECHECK_MS = 3_000L
        const val EXTRACT_TIMEOUT_MS = 10_000L
    }
}
