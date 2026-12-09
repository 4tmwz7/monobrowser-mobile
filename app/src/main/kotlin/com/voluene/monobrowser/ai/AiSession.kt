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

enum class AiMode { SUMMARY, ASK }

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

    /** Questions mode: waiting for the next question. */
    READY,
    GENERATING,
    DONE,
    UNAVAILABLE,
    FAILED,
}

data class AiState(
    val phase: AiPhase = AiPhase.CHECKING,
    /** The summary (one turn without a question) or the conversation. */
    val turns: List<AiTurn> = emptyList(),
    /** Only the first / most relevant part of a long page was given to the model. */
    val truncated: Boolean = false,
    val failure: AiFailure? = null,
    val unavailable: UnavailableReason? = null,
    val downloadedBytes: Long = 0,
    val totalBytes: Long = 0,
) {
    val progress: Float? get() = if (totalBytes > 0) (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else null
    val busy: Boolean get() = phase == AiPhase.CHECKING || phase == AiPhase.EXTRACTING || phase == AiPhase.GENERATING || phase == AiPhase.DOWNLOADING

    /** Text of everything answered so far (what copy / save / read aloud take). */
    val answerText: String get() = turns.filter { it.answer.isNotBlank() }.joinToString("\n\n") {
        if (it.question != null) "${it.question}\n${it.answer.trim()}" else it.answer.trim()
    }

    /** The latest answer alone. */
    val lastAnswer: String get() = turns.lastOrNull { it.answer.isNotBlank() }?.answer?.trim().orEmpty()
}

/**
 * One AI sheet: a summary of a page or a conversation about it. Drives [model] through check -> (download) -> read the
 * page -> generate, streams the answer into [state], and survives the model's usual failures (busy, input too large: it
 * retries with less text). Pure coroutines, no Android: tested with a fake model. [pageText] runs once, when the model is
 * ready (null / blank = the page has no text); [language] is the language of the answers.
 */
class AiSession(
    private val model: OnDeviceModel,
    private val tracker: AiModelTracker,
    private val scope: CoroutineScope,
    val mode: AiMode,
    private val language: String,
    private val pageText: suspend () -> PageText?,
) {
    private val _state = MutableStateFlow(AiState())
    val state: StateFlow<AiState> = _state.asStateFlow()
    private var job: Job? = null
    private var watch: Job? = null
    private var page: PageText? = null
    private var closed = false

    private val task get() = if (mode == AiMode.SUMMARY) AiTask.SUMMARIZE else AiTask.ASK

    /** Checks the model and starts working (the summary right away; questions wait for [ask]). */
    fun start() {
        if (closed) return
        launch { prepare() }
    }

    /** Download the model (when [AiPhase.NEEDS_DOWNLOAD]); the work goes on by itself when it has arrived. */
    fun download() {
        if (closed || _state.value.phase != AiPhase.NEEDS_DOWNLOAD) return
        tracker.startDownload(task, language)
        launch { waitForDownload() }
    }

    /** Asks [question] about the page (questions mode). Ignored while an answer is being written or without text. */
    fun ask(question: String) {
        val clean = AiPrompts.cleanQuestion(question)
        val phase = _state.value.phase
        if (closed || clean.isEmpty() || mode != AiMode.ASK) return
        if (phase != AiPhase.READY && phase != AiPhase.DONE && phase != AiPhase.FAILED) return
        launch { generate(clean) }
    }

    /** Stops the answer being written; what has been written stays. */
    fun stop() {
        val running = job?.takeIf { it.isActive } ?: return
        running.cancel()
        _state.update { s ->
            if (s.phase != AiPhase.GENERATING) return@update s
            val turns = s.turns.map { it.copy(streaming = false) }.filter { it.answer.isNotBlank() }
            when {
                mode == AiMode.ASK -> s.copy(phase = AiPhase.READY, turns = turns)
                turns.isEmpty() -> s.copy(phase = AiPhase.FAILED, failure = AiFailure.CANCELLED, turns = turns)
                else -> s.copy(phase = AiPhase.DONE, turns = turns)
            }
        }
    }

    /** After a failure: starts over (the summary again, or the failed question). */
    fun retry() {
        if (closed || _state.value.phase != AiPhase.FAILED) return
        val lastQuestion = _state.value.turns.lastOrNull()?.question
        if (page != null && lastQuestion != null) {
            _state.update { it.copy(turns = it.turns.dropLast(1)) }
            launch { generate(lastQuestion) }
        } else {
            _state.update { it.copy(turns = emptyList(), failure = null) }
            launch { prepare() }
        }
    }

    fun close() {
        closed = true
        job?.cancel()
        watch?.cancel()
    }

    private fun launch(block: suspend () -> Unit) {
        job?.cancel()
        job = scope.launch { block() }
    }

    private suspend fun prepare() {
        _state.update { it.copy(phase = AiPhase.CHECKING, failure = null, unavailable = null) }
        val availability = tracker.check(task, language)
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
                val now = if (polls++ % POLLS_PER_CHECK == 0) tracker.check(task, language) else s.availability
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
        if (mode == AiMode.SUMMARY) generate(null) else _state.update { it.copy(phase = AiPhase.READY) }
    }

    private fun fail(failure: AiFailure) {
        _state.update { s ->
            s.copy(
                phase = AiPhase.FAILED, failure = failure,
                // A half-written answer stays; an empty one goes (a question without an answer stays for "try again").
                turns = s.turns.map { it.copy(streaming = false) },
            )
        }
    }

    /** One generation: [question] null = the summary. Retries with less text when the input was too large, and when busy. */
    private suspend fun generate(question: String?) {
        val page = page ?: return
        val history = _state.value.turns
        _state.update { it.copy(phase = AiPhase.GENERATING, failure = null, turns = it.turns + AiTurn(question, "", streaming = true)) }
        var scale = 1f
        var shrinks = 0
        var busyWaits = 0
        while (true) {
            val limit = model.tokenLimit()
            val otherChars = AiPrompts.OVERHEAD_CHARS + (if (question != null) AiPrompts.historyChars(history) + question.length else 0)
            val chars = AiBudget.pageChars(limit, AiBudget.DEFAULT_OUTPUT_TOKENS, otherChars, scale)
            val cut = if (question == null) AiText.head(page.text, chars) else AiText.select(page.text, question, chars)
            val request = if (question == null) {
                GenerationRequest(AiTask.SUMMARIZE, AiPrompts.summarize(page, cut.text, language), language, source = cut.text)
            } else {
                GenerationRequest(AiTask.ASK, AiPrompts.ask(page, cut.text, history, question, language), language)
            }
            _state.update { it.copy(truncated = cut.truncated) }
            var written = false
            try {
                model.generate(request).collect { piece ->
                    if (piece.isEmpty()) return@collect
                    written = true
                    appendToLast(piece)
                }
                if (!written) return fail(AiFailure.EMPTY)
                _state.update { s ->
                    s.copy(phase = if (mode == AiMode.ASK) AiPhase.READY else AiPhase.DONE, turns = s.turns.map { it.copy(streaming = false) })
                }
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

    private fun appendToLast(piece: String) {
        _state.update { s ->
            val last = s.turns.lastOrNull() ?: return@update s
            s.copy(turns = s.turns.dropLast(1) + last.copy(answer = last.answer + piece))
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
