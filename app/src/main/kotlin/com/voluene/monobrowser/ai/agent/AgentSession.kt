package com.voluene.monobrowser.ai.agent

import com.voluene.monobrowser.ai.AiFailure
import com.voluene.monobrowser.ai.AiModelTracker
import com.voluene.monobrowser.ai.AiTask
import com.voluene.monobrowser.ai.ModelStatus
import com.voluene.monobrowser.ai.OnDeviceModel
import com.voluene.monobrowser.ai.UnavailableReason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

enum class AgentPhase {
    CHECKING, NEEDS_DOWNLOAD, DOWNLOADING, UNAVAILABLE,

    /** Waiting for the user's task. */
    READY,
    RUNNING,

    /** The agent wants to change something and waits for the user's yes or no ([AgentState.pending]). */
    CONFIRMING,
    DONE,
    FAILED,
    CANCELLED,
}

data class AgentState(
    val phase: AgentPhase = AgentPhase.CHECKING,
    val task: String = "",
    /** The step the model is working on (1-based); 0 before the first. */
    val step: Int = 0,
    /** Every step so far: the log the user can expand. */
    val steps: List<AgentStep> = emptyList(),
    val pending: ConfirmRequest? = null,
    val answer: AgentAnswer? = null,
    /** The answer was asked for because the step limit (or a loop) ended the run. */
    val forced: Boolean = false,
    val failure: AgentFailure? = null,
    val aiFailure: AiFailure? = null,
    /** An unchecked answer: what the model said last when it was plain text. */
    val partialText: String? = null,
    val unavailable: UnavailableReason? = null,
    val downloadedBytes: Long = 0,
    val totalBytes: Long = 0,
) {
    val progress: Float? get() = if (totalBytes > 0) (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else null
    val busy: Boolean get() = phase == AgentPhase.CHECKING || phase == AgentPhase.DOWNLOADING || phase == AgentPhase.RUNNING
    val canStartTask: Boolean get() = phase == AgentPhase.READY || phase == AgentPhase.DONE || phase == AgentPhase.FAILED || phase == AgentPhase.CANCELLED
}

/**
 * One agent sheet: checks the model, takes a task, runs an [AgentRunner] and exposes its progress for the UI (step log,
 * the question to the user, the answer). Pure coroutines, no Android: [env] is the browser, tested with a fake.
 * Cancelling drops a pending question; nothing runs afterwards.
 */
class AgentSession(
    private val model: OnDeviceModel,
    private val tracker: AiModelTracker,
    private val scope: CoroutineScope,
    private val env: AgentEnv,
    private val language: String,
    /** Started from a private tab: the run may see private tabs, and nothing of it is saved. */
    val isPrivate: Boolean,
    private val limits: AgentLimits = AgentLimits(),
) {
    private val _state = MutableStateFlow(AgentState())
    val state: StateFlow<AgentState> = _state.asStateFlow()
    private var job: Job? = null
    private var question: CompletableDeferred<Boolean>? = null
    private var closed = false

    fun start() {
        if (closed) return
        launch { prepare() }
    }

    /** Downloads the model (when [AgentPhase.NEEDS_DOWNLOAD]); the sheet goes on to [AgentPhase.READY] by itself. */
    fun download() {
        if (closed || _state.value.phase != AgentPhase.NEEDS_DOWNLOAD) return
        tracker.startDownload(AiTask.GENERIC, language)
        launch { waitForDownload() }
    }

    /** Starts [task]; ignored unless the sheet waits for one (or shows the end of the last). */
    fun run(task: String) {
        val clean = AgentPrompts.cleanTask(task)
        if (closed || clean.isEmpty() || !_state.value.canStartTask) return
        _state.value = AgentState(phase = AgentPhase.RUNNING, task = clean)
        launch { work(clean) }
    }

    /** The user's answer to [AgentState.pending]. */
    fun confirm(accepted: Boolean) {
        question?.complete(accepted)
    }

    /** Stops the run: nothing more is asked of the model or done to the browser. What was found stays in the log. */
    fun cancel() {
        val running = job?.takeIf { it.isActive } ?: return
        running.cancel()
        question?.cancel()
        _state.update { s -> if (s.phase == AgentPhase.RUNNING || s.phase == AgentPhase.CONFIRMING) s.copy(phase = AgentPhase.CANCELLED, pending = null) else s }
    }

    /** After a run: back to waiting for a task. */
    fun newTask() {
        if (closed || !_state.value.canStartTask) return
        _state.value = AgentState(phase = AgentPhase.READY)
    }

    fun close() {
        closed = true
        job?.cancel()
        question?.cancel()
    }

    private fun launch(block: suspend () -> Unit) {
        job?.cancel()
        job = scope.launch { block() }
    }

    private suspend fun prepare() {
        _state.update { it.copy(phase = AgentPhase.CHECKING, unavailable = null) }
        val availability = tracker.check(AiTask.GENERIC, language)
        when (availability.status) {
            ModelStatus.UNAVAILABLE -> _state.update { it.copy(phase = AgentPhase.UNAVAILABLE, unavailable = availability.reason) }
            ModelStatus.DOWNLOADABLE -> _state.update { it.copy(phase = AgentPhase.NEEDS_DOWNLOAD) }
            ModelStatus.DOWNLOADING -> waitForDownload()
            ModelStatus.AVAILABLE -> _state.update { it.copy(phase = AgentPhase.READY) }
        }
    }

    private suspend fun waitForDownload() {
        _state.update { it.copy(phase = AgentPhase.DOWNLOADING) }
        var polls = 0
        while (true) {
            val s = tracker.state.value
            _state.update { it.copy(downloadedBytes = s.downloadedBytes, totalBytes = s.totalBytes) }
            if (!s.downloading) {
                if (s.downloadFailure != null) return _state.update { it.copy(phase = AgentPhase.FAILED, failure = AgentFailure.MODEL, aiFailure = s.downloadFailure) }
                val now = if (polls++ % POLLS_PER_CHECK == 0) tracker.check(AiTask.GENERIC, language) else s.availability
                when (now?.status) {
                    ModelStatus.AVAILABLE -> return _state.update { it.copy(phase = AgentPhase.READY) }
                    ModelStatus.UNAVAILABLE -> return _state.update { it.copy(phase = AgentPhase.UNAVAILABLE, unavailable = now.reason) }
                    ModelStatus.DOWNLOADABLE -> return _state.update { it.copy(phase = AgentPhase.NEEDS_DOWNLOAD) }
                    else -> Unit
                }
            }
            withTimeoutOrNull(POLL_MS) { tracker.state.first { it != s } }
        }
    }

    private suspend fun work(task: String) {
        val runner = AgentRunner(
            model, env, language, ::ask, limits,
            onStep = { step -> _state.update { it.copy(steps = it.steps + step) } },
            onThinking = { n -> _state.update { it.copy(step = n) } },
        )
        try {
            when (val outcome = runner.run(task)) {
                is AgentOutcome.Answered -> _state.update { it.copy(phase = AgentPhase.DONE, answer = outcome.answer, forced = outcome.forced, step = 0) }
                is AgentOutcome.Failed -> _state.update {
                    it.copy(phase = AgentPhase.FAILED, failure = outcome.reason, aiFailure = outcome.aiFailure, partialText = outcome.partialText, step = 0)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            _state.update { it.copy(phase = AgentPhase.FAILED, failure = AgentFailure.MODEL, aiFailure = AiFailure.UNKNOWN, step = 0) }
        }
    }

    private suspend fun ask(request: ConfirmRequest): Boolean {
        val answer = CompletableDeferred<Boolean>()
        question = answer
        _state.update { it.copy(phase = AgentPhase.CONFIRMING, pending = request) }
        try {
            return answer.await()
        } finally {
            question = null
            // Not when the run was cancelled meanwhile: that state stays.
            _state.update { if (it.phase == AgentPhase.CONFIRMING) it.copy(phase = AgentPhase.RUNNING, pending = null) else it }
        }
    }

    private companion object {
        const val POLL_MS = 1000L
        const val POLLS_PER_CHECK = 3
    }
}
