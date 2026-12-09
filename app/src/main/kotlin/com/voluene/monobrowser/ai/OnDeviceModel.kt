package com.voluene.monobrowser.ai

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.fold

/**
 * An AI model that runs on this device (no network, nothing leaves the phone). The browser's AI features (summary, questions
 * about a page, and later an agent working on tabs) only talk to this interface; [com.voluene.monobrowser.ai.mlkit.MlKitOnDeviceModel]
 * is the real one (Gemini Nano through Android AICore), `FakeOnDeviceModel` (tests) a scripted one.
 *
 * Contract: nothing here throws except [kotlinx.coroutines.CancellationException] and, from [generate] / [download], an
 * [OnDeviceModelException]; [availability] never throws (an error is an unavailable model). Cancelling the collector of
 * [generate] cancels the inference. Safe to call from any thread.
 */
interface OnDeviceModel {
    /** What the model can do right now for [task] answering in [language] (BCP-47 tag). */
    suspend fun availability(task: AiTask = AiTask.GENERIC, language: String = "en"): ModelAvailability

    /** Downloads what [availability] reported as [ModelStatus.DOWNLOADABLE]; completes (or fails) with the last [DownloadState]. */
    fun download(task: AiTask = AiTask.GENERIC, language: String = "en"): Flow<DownloadState>

    /** Streams the answer to [request] as text pieces (deltas, concatenate them). Cold: collecting starts the inference. */
    fun generate(request: GenerationRequest): Flow<String>

    /** Size of the model's context (input and output together) in tokens, null when unknown. */
    suspend fun tokenLimit(): Int? = null

    /** Releases the model; it must not be used afterwards. */
    fun close() {}
}

/** The whole answer of [request] as one string. */
suspend fun OnDeviceModel.generateText(request: GenerationRequest): String =
    generate(request).fold(StringBuilder()) { all, piece -> all.append(piece) }.toString()

/** What the model is asked to do; backends may have a dedicated, better tuned path per task. */
enum class AiTask {
    /** A summary of a page ([GenerationRequest.source] is the page text). */
    SUMMARIZE,

    /** An answer about a page. */
    ASK,

    /** Anything else (an agent step, a classification ...): only [GenerationRequest.prompt] counts. */
    GENERIC,
}

/**
 * One request. [prompt] is the complete instruction for a general model; a backend with a dedicated API for [task]
 * (summarization) uses [source], the plain text the task works on, instead and ignores the wording of [prompt].
 */
data class GenerationRequest(
    val task: AiTask,
    val prompt: String,
    /** Language of the answer (BCP-47 tag, e.g. `pl`). */
    val language: String = "en",
    val source: String? = null,
    val maxOutputTokens: Int = DEFAULT_MAX_OUTPUT_TOKENS,
    val temperature: Float = 0.2f,
) {
    companion object {
        const val DEFAULT_MAX_OUTPUT_TOKENS = 512
    }
}

enum class ModelStatus { AVAILABLE, DOWNLOADABLE, DOWNLOADING, UNAVAILABLE }

/** Why a model is [ModelStatus.UNAVAILABLE]; null while it is not. */
enum class UnavailableReason {
    /** This phone (or its AICore / Gemini Nano configuration, bootloader state) does not support the feature. */
    UNSUPPORTED,

    /** The system's AI component (AICore) has to be updated. */
    NEEDS_UPDATE,

    /** AICore is still setting up (it fetches its configuration after the first start): try again later. */
    NOT_READY,

    /** Something else went wrong when asking. */
    ERROR,
}

data class ModelAvailability(val status: ModelStatus, val reason: UnavailableReason? = null) {
    companion object {
        val AVAILABLE = ModelAvailability(ModelStatus.AVAILABLE)
        val DOWNLOADABLE = ModelAvailability(ModelStatus.DOWNLOADABLE)
        val DOWNLOADING = ModelAvailability(ModelStatus.DOWNLOADING)
        fun unavailable(reason: UnavailableReason) = ModelAvailability(ModelStatus.UNAVAILABLE, reason)
    }
}

/** Progress of a model download. */
sealed interface DownloadState {
    /** [totalBytes] is 0 when unknown. */
    data class Started(val totalBytes: Long) : DownloadState
    data class Progress(val bytes: Long) : DownloadState
    data object Completed : DownloadState
    data class Failed(val failure: AiFailure) : DownloadState
}

/** Why a request or a download failed, in the terms the UI needs (each has its own message). */
enum class AiFailure {
    /** AICore is busy or the app sent too many requests in a short time: try again in a moment. */
    BUSY,

    /** The app's inference quota (battery) is used up for now. */
    QUOTA,

    /** AI only works while the app is on screen. */
    BACKGROUND,

    /** The input does not fit the model's context. */
    TOO_LARGE,

    /** There is too little text to work on. */
    TOO_SMALL,

    /** The model is not available (any more). */
    UNAVAILABLE,

    NEEDS_UPDATE,

    /** No room on the phone for the model. */
    NO_SPACE,

    /** The model produced nothing. */
    EMPTY,

    CANCELLED,
    UNKNOWN,
}

/** A failed request / download; [retryAfterMs] is the delay the system asked for (0 = none). */
class OnDeviceModelException(val failure: AiFailure, cause: Throwable? = null, val retryAfterMs: Long = 0) :
    Exception(failure.name, cause)
