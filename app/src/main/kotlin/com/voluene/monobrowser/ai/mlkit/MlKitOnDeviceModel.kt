package com.voluene.monobrowser.ai.mlkit

import android.content.Context
import com.voluene.monobrowser.ai.AiFailure
import com.voluene.monobrowser.ai.AiTask
import com.voluene.monobrowser.ai.DownloadState
import com.voluene.monobrowser.ai.GenerationRequest
import com.voluene.monobrowser.ai.ModelAvailability
import com.voluene.monobrowser.ai.OnDeviceModel
import com.voluene.monobrowser.ai.OnDeviceModelException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/**
 * Gemini Nano on this phone through Google's ML Kit GenAI APIs (Android AICore). The Prompt API ([PromptApiBackend],
 * `genai-prompt` 1.0.0) does everything; summaries in English / Japanese / Korean go to the dedicated Summarization API
 * ([SummarizerBackend], `genai-summarization` beta) when that is ready ([MlKitMapping.choose]). Nothing is created or
 * bound until it is used, every failure of the libraries (also a missing AICore) arrives as an unavailable model or an
 * [OnDeviceModelException], never as a crash.
 */
class MlKitOnDeviceModel(context: Context) : OnDeviceModel {
    private val appContext = context.applicationContext
    private val prompt = PromptApiBackend()
    private val summarizers = HashMap<Int, SummarizerBackend>()

    private fun summarizerFor(language: Int): SummarizerBackend =
        synchronized(summarizers) { summarizers.getOrPut(language) { SummarizerBackend(appContext, language) } }

    private suspend fun backendFor(task: AiTask, language: String): MlKitMapping.Backend {
        val summarizerLanguage = MlKitMapping.summarizerLanguage(language)
        if (task != AiTask.SUMMARIZE || summarizerLanguage == null) return MlKitMapping.Backend.PROMPT
        val summarizer = summarizerFor(summarizerLanguage).availability().status
        val general = prompt.availability().status
        return MlKitMapping.choose(task, true, summarizer, general)
    }

    override suspend fun availability(task: AiTask, language: String): ModelAvailability {
        val summarizerLanguage = MlKitMapping.summarizerLanguage(language)
        return if (backendFor(task, language) == MlKitMapping.Backend.SUMMARIZER && summarizerLanguage != null) {
            summarizerFor(summarizerLanguage).availability()
        } else {
            prompt.availability()
        }
    }

    override fun download(task: AiTask, language: String): Flow<DownloadState> = flow {
        val summarizerLanguage = MlKitMapping.summarizerLanguage(language)
        if (backendFor(task, language) == MlKitMapping.Backend.SUMMARIZER && summarizerLanguage != null) {
            emitAll(summarizerFor(summarizerLanguage).download())
        } else {
            emitAll(prompt.download())
        }
    }

    override fun generate(request: GenerationRequest): Flow<String> = flow {
        val summarizerLanguage = MlKitMapping.summarizerLanguage(request.language)
        val source = request.source
        val dedicated = request.task == AiTask.SUMMARIZE && summarizerLanguage != null && source != null &&
            source.length >= MlKitMapping.MIN_ARTICLE_CHARS &&
            backendFor(request.task, request.language) == MlKitMapping.Backend.SUMMARIZER
        if (!dedicated) return@flow emitAll(prompt.generate(request))
        var emitted = false
        try {
            summarizerFor(summarizerLanguage!!).generate(source!!).collect { emitted = true; emit(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            val failure = MlKitMapping.wrap(e)
            // The beta summarizer is not the only way to a summary: when it cannot start (not when AICore is busy or
            // the app out of quota, which the general model would meet as well), the general model takes over.
            val fallback = !emitted && failure.failure !in setOf(AiFailure.BUSY, AiFailure.QUOTA, AiFailure.BACKGROUND, AiFailure.CANCELLED)
            if (!fallback) throw failure
            emitAll(prompt.generate(request))
        }
    }

    override suspend fun tokenLimit(): Int? = prompt.tokenLimit()

    override fun close() {
        prompt.close()
        synchronized(summarizers) { summarizers.values.forEach { it.close() }; summarizers.clear() }
    }
}
