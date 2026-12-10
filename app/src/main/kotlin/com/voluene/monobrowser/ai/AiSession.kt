package com.voluene.monobrowser.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Where an [AiSession] is, for the sheet to draw. */
enum class AiPhase {
    /** Asking the model whether it can work. */
    CHECKING,

    /** The model has to be downloaded first (the user decides). */
    NEEDS_DOWNLOAD,
    DOWNLOADING,

    /** Reading the page's text. */
    EXTRACTING,

    /** The page has no text to work on. */
    NO_TEXT,
    GENERATING,
    DONE,
    UNAVAILABLE,
    FAILED,
}

data class AiState(
    val phase: AiPhase = AiPhase.CHECKING,
    /** The summary text as it streams in (trimmed for copy / save / read aloud via [answerText]). */
    val answer: String = "",
    /** Only the first part of a long page was given to the model. */
    val truncated: Boolean = false,
    val failure: AiFailure? = null,
    val unavailable: UnavailableReason? = null,
    val downloadedBytes: Long = 0,
    val totalBytes: Long = 0,
) {
    val progress: Float? get() = if (totalBytes > 0) (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else null
    val busy: Boolean get() = phase == AiPhase.CHECKING || phase == AiPhase.EXTRACTING || phase == AiPhase.GENERATING || phase == AiPhase.DOWNLOADING

    /** The summary text trimmed (what copy / save / read aloud take). */
    val answerText: String get() = answer.trim()
}

/**
 * One page-summary sheet. Drives [model] through check -> (download) -> read the page -> summarize, streams the summary
 * into [state], and survives the model's usual failures (busy, input too large: it retries with less text). Pure
 * coroutines, no Android: tested with a fake model. [pageText] runs once, when the model is ready (null / blank = the
 * page has no text); [language] is the language of the summary.
 */
class AiSession(
    private val model: OnDeviceModel,
    private val tracker: AiModelTracker,
    private val scope: CoroutineScope,
    private val language: String,
    private val pageText: suspend () -> PageText?,
) {
    private val _state = MutableStateFlow(AiState())
    val state: StateFlow<AiState> = _state.asStateFlow()
    private var job: Job? = null
    private var page: PageText? = null
    private var closed = false

    /** Checks the model and starts summarizing the page. */
    fun start() {
        if (closed) return
        launch { prepare() }
    }

    /** Download the model (when [AiPhase.NEEDS_DOWNLOAD]); summarizing goes on by itself when it has arrived. */
    fun download() {
        if (closed || _state.value.phase != AiPhase.NEEDS_DOWNLOAD) return
        tracker.startDownload(AiTask.SUMMARIZE, language)
        launch { waitForDownload() }
    }

    /** Stops the summary being written; what has been written stays. */
    fun stop() {
        val running = job?.takeIf { it.isActive } ?: return
        running.cancel()
        _state.update { s ->
            if (s.phase != AiPhase.GENERATING) return@update s
            if (s.answer.isBlank()) s.copy(phase = AiPhase.FAILED, failure = AiFailure.CANCELLED, answer = "")
            else s.copy(phase = AiPhase.DONE)
        }
    }

    /** After a failure: starts the summary over. */
    fun retry() {
        if (closed || _state.value.phase != AiPhase.FAILED) return
        _state.update { it.copy(answer = "", failure = null) }
        launch { prepare() }
    }

    fun close() {
        closed = true
        job?.cancel()
    }

    private fun launch(block: suspend () -> Unit) {
        job?.cancel()
        job = scope.launch { block() }
    }

    private suspend fun prepare() {
        _state.update { it.copy(phase = AiPhase.CHECKING, failure = null, unavailable = null) }
        val availability = tracker.check(AiTask.SUMMARIZE, language)
        when (availability.status) {
            ModelStatus.UNAVAILABLE -> _state.update { it.copy(phase = AiPhase.UNAVAILABLE, unavailable = availability.reason) }
            ModelStatus.DOWNLOADABLE -> _state.update { it.copy(phase = AiPhase.NEEDS_DOWNLOAD) }
            ModelStatus.DOWNLOADING -> waitForDownload()
            ModelStatus.AVAILABLE -> work()
        }
    }

    /** Follows the tracker's download until it ends, then goes on with the work (or reports the failure). */
    private suspend fun waitForDownload() {
        _state.update { it.copy(phase = AiPhase.DOWNLOADING) }
        var polls = 0
        while (true) {
            val s = tracker.state.value
            _state.update { it.copy(downloadedBytes = s.downloadedBytes, totalBytes = s.totalBytes) }
            if (!s.downloading) {
                // Started by someone else (AICore reports DOWNLOADING without our tracker running): ask again now and then.
                if (s.downloadFailure != null) return fail(s.downloadFailure)
                val now = if (polls++ % POLLS_PER_CHECK == 0) tracker.check(AiTask.SUMMARIZE, language) else s.availability
                when (now?.status) {
                    ModelStatus.AVAILABLE -> return work()
                    ModelStatus.UNAVAILABLE -> return _state.update { it.copy(phase = AiPhase.UNAVAILABLE, unavailable = now.reason) }
                    ModelStatus.DOWNLOADABLE -> return _state.update { it.copy(phase = AiPhase.NEEDS_DOWNLOAD) }
                    else -> Unit
                }
            }
            // Wakes at once when the download moves on; otherwise looks again after a second.
            withTimeoutOrNull(POLL_MS) { tracker.state.first { it != s } }
        }
    }

    private suspend fun work() {
        if (page == null) {
            _state.update { it.copy(phase = AiPhase.EXTRACTING) }
            page = pageText()?.takeUnless { it.isBlank }
        }
        if (page == null) return _state.update { it.copy(phase = AiPhase.NO_TEXT) }
        generate()
    }

    private fun fail(failure: AiFailure) {
        _state.update { it.copy(phase = AiPhase.FAILED, failure = failure) }
    }

    /** Summarizes the page. Retries with less text when the input was too large, and when busy. */
    private suspend fun generate() {
        val page = page ?: return
        _state.update { it.copy(phase = AiPhase.GENERATING, failure = null, answer = "") }
        var scale = 1f
        var shrinks = 0
        var busyWaits = 0
        while (true) {
            val limit = model.tokenLimit()
            val chars = AiBudget.pageChars(limit, AiBudget.DEFAULT_OUTPUT_TOKENS, AiPrompts.OVERHEAD_CHARS, scale)
            val cut = AiText.head(page.text, chars)
            val request = GenerationRequest(AiTask.SUMMARIZE, AiPrompts.summarize(page, cut.text, language), language, source = cut.text)
            _state.update { it.copy(truncated = cut.truncated) }
            var written = false
            try {
                model.generate(request).collect { piece ->
                    if (piece.isEmpty()) return@collect
                    written = true
                    _state.update { s -> s.copy(answer = s.answer + piece) }
                }
                if (!written) return fail(AiFailure.EMPTY)
                _state.update { it.copy(phase = AiPhase.DONE) }
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: OnDeviceModelException) {
                when {
                    e.failure == AiFailure.TOO_LARGE && !written && shrinks < MAX_SHRINKS -> { shrinks++; scale *= SHRINK }
                    e.failure == AiFailure.BUSY && !written && busyWaits < MAX_BUSY_WAITS ->
                        delay(maxOf(e.retryAfterMs, BUSY_BASE_MS shl busyWaits++))
                    else -> return fail(e.failure)
                }
            } catch (e: Throwable) {
                return fail(AiFailure.UNKNOWN)
            }
        }
    }

    private companion object {
        const val POLL_MS = 1000L
        const val POLLS_PER_CHECK = 3
        const val SHRINK = 0.6f
        const val MAX_SHRINKS = 3
        const val MAX_BUSY_WAITS = 3
        const val BUSY_BASE_MS = 800L
    }
}
