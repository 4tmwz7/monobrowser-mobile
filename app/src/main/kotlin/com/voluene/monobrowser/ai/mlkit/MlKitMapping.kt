package com.voluene.monobrowser.ai.mlkit

import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.summarization.SummarizerOptions
import com.voluene.monobrowser.ai.AiFailure
import com.voluene.monobrowser.ai.AiTask
import com.voluene.monobrowser.ai.ModelAvailability
import com.voluene.monobrowser.ai.ModelStatus
import com.voluene.monobrowser.ai.OnDeviceModelException
import com.voluene.monobrowser.ai.UnavailableReason
import kotlinx.coroutines.CancellationException

/** ML Kit's numbers and exceptions in the terms of [com.voluene.monobrowser.ai.OnDeviceModel]. Pure, unit-tested. */
internal object MlKitMapping {
    /** The article summarizer wants more than this many characters of input (smaller input goes to the general model). */
    const val MIN_ARTICLE_CHARS = 400

    /** [FeatureStatus] of `checkStatus()` / `checkFeatureStatus()`. Unknown values are unavailable. */
    fun status(code: Int): ModelStatus = when (code) {
        FeatureStatus.AVAILABLE -> ModelStatus.AVAILABLE
        FeatureStatus.DOWNLOADABLE -> ModelStatus.DOWNLOADABLE
        FeatureStatus.DOWNLOADING -> ModelStatus.DOWNLOADING
        else -> ModelStatus.UNAVAILABLE
    }

    /** What the status code means; the API says "unavailable" for an unsupported phone as well as for a missing configuration. */
    fun availability(code: Int): ModelAvailability = status(code).let {
        if (it == ModelStatus.UNAVAILABLE) ModelAvailability.unavailable(UnavailableReason.UNSUPPORTED) else ModelAvailability(it)
    }

    fun failure(errorCode: Int): AiFailure = when (errorCode) {
        GenAiException.ErrorCode.BUSY -> AiFailure.BUSY
        GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED -> AiFailure.QUOTA
        GenAiException.ErrorCode.BACKGROUND_USE_BLOCKED -> AiFailure.BACKGROUND
        GenAiException.ErrorCode.REQUEST_TOO_LARGE -> AiFailure.TOO_LARGE
        GenAiException.ErrorCode.REQUEST_TOO_SMALL -> AiFailure.TOO_SMALL
        GenAiException.ErrorCode.NOT_AVAILABLE, GenAiException.ErrorCode.NOT_SUPPORTED, GenAiException.ErrorCode.FEATURE_NOT_FOUND -> AiFailure.UNAVAILABLE
        GenAiException.ErrorCode.NEEDS_SYSTEM_UPDATE, GenAiException.ErrorCode.AICORE_INCOMPATIBLE -> AiFailure.NEEDS_UPDATE
        GenAiException.ErrorCode.NOT_ENOUGH_DISK_SPACE -> AiFailure.NO_SPACE
        GenAiException.ErrorCode.CANCELLED -> AiFailure.CANCELLED
        else -> AiFailure.UNKNOWN
    }

    /** Why asking the model for its status failed with [errorCode] (the model is unavailable). */
    fun reasonOf(errorCode: Int): UnavailableReason = when (errorCode) {
        GenAiException.ErrorCode.NEEDS_SYSTEM_UPDATE, GenAiException.ErrorCode.AICORE_INCOMPATIBLE -> UnavailableReason.NEEDS_UPDATE
        // AICore has not fetched its configuration yet (a few minutes to hours after the first start), or the bootloader is unlocked.
        GenAiException.ErrorCode.FEATURE_NOT_FOUND -> UnavailableReason.NOT_READY
        GenAiException.ErrorCode.NOT_SUPPORTED, GenAiException.ErrorCode.NOT_AVAILABLE -> UnavailableReason.UNSUPPORTED
        else -> UnavailableReason.ERROR
    }

    /** An exception of the library (or of loading it) as [OnDeviceModelException]; the library's retry delay is kept. */
    fun wrap(e: Throwable): OnDeviceModelException {
        if (e is CancellationException) throw e
        if (e is OnDeviceModelException) return e
        if (e is GenAiException) {
            val delay = runCatching { e.retryDelay?.toMillis() }.getOrNull() ?: 0L
            return OnDeviceModelException(failure(e.errorCode), e, delay)
        }
        // The library is not usable here (missing class / method of a mismatching version, no Google Play services ...).
        if (e is LinkageError || e is SecurityException) return OnDeviceModelException(AiFailure.UNAVAILABLE, e)
        return OnDeviceModelException(AiFailure.UNKNOWN, e)
    }

    /** What asking for the status of a model that threw [e] means. */
    fun unavailable(e: Throwable): ModelAvailability {
        if (e is CancellationException) throw e
        val code = (e as? GenAiException)?.errorCode
        return ModelAvailability.unavailable(
            when {
                code != null -> reasonOf(code)
                e is LinkageError || e is SecurityException -> UnavailableReason.UNSUPPORTED
                else -> UnavailableReason.ERROR
            },
        )
    }

    /** The summarization API's language constant for [tag] (it knows English, Japanese and Korean), null for any other language. */
    fun summarizerLanguage(tag: String): Int? = when (tag.substringBefore('-').substringBefore('_').lowercase()) {
        "en" -> SummarizerOptions.Language.ENGLISH
        "ja" -> SummarizerOptions.Language.JAPANESE
        "ko" -> SummarizerOptions.Language.KOREAN
        else -> null
    }

    enum class Backend { PROMPT, SUMMARIZER }

    /**
     * Which model works on a request: the dedicated summarizer for summaries in a language it knows and only when it is ready
     * to use (no second download for it); the general (prompt) model for everything else and whenever that one is usable. The
     * summarizer alone is used on a phone that offers only that.
     */
    fun choose(task: AiTask, summarizerLanguage: Boolean, summarizer: ModelStatus?, prompt: ModelStatus?): Backend {
        if (task != AiTask.SUMMARIZE || !summarizerLanguage || summarizer == null) return Backend.PROMPT
        if (summarizer == ModelStatus.AVAILABLE) return Backend.SUMMARIZER
        val promptUsable = prompt != null && prompt != ModelStatus.UNAVAILABLE
        if (promptUsable) return Backend.PROMPT
        return if (summarizer != ModelStatus.UNAVAILABLE) Backend.SUMMARIZER else Backend.PROMPT
    }

    /**
     * The new text of a streamed piece when a stream may hand out the whole answer so far each time instead of only what is
     * new: a piece that starts with everything received before is that kind. [soFar] is what was received.
     */
    fun delta(soFar: String, piece: String): String =
        if (soFar.isNotEmpty() && piece.length > soFar.length && piece.startsWith(soFar)) piece.substring(soFar.length) else piece
}
