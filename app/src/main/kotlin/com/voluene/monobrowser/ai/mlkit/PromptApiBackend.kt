package com.voluene.monobrowser.ai.mlkit

import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import com.voluene.monobrowser.ai.DownloadState
import com.voluene.monobrowser.ai.GenerationRequest
import com.voluene.monobrowser.ai.ModelAvailability
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flow

/** Gemini Nano through the ML Kit GenAI Prompt API (`com.google.mlkit:genai-prompt`): free-form prompts, streaming. */
internal class PromptApiBackend {
    private val clientLazy = lazy { Generation.getClient() }
    private val client: GenerativeModel get() = clientLazy.value

    suspend fun availability(): ModelAvailability = try {
        MlKitMapping.availability(client.checkStatus())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        MlKitMapping.unavailable(e)
    }

    fun download(): Flow<DownloadState> = flow {
        client.download().collect { step ->
            emit(
                when (step) {
                    is DownloadStatus.DownloadStarted -> DownloadState.Started(step.bytesToDownload)
                    is DownloadStatus.DownloadProgress -> DownloadState.Progress(step.totalBytesDownloaded)
                    DownloadStatus.DownloadCompleted -> DownloadState.Completed
                    is DownloadStatus.DownloadFailed -> DownloadState.Failed(MlKitMapping.wrap(step.e).failure)
                },
            )
        }
    }.catch { throw MlKitMapping.wrap(it) }

    fun generate(request: GenerationRequest): Flow<String> = flow {
        val content = generateContentRequest(TextPart(request.prompt)) {
            temperature = request.temperature
            topK = 16
            candidateCount = 1
            maxOutputTokens = request.maxOutputTokens
        }
        client.generateContentStream(content).collect { response ->
            val text = response.candidates.firstOrNull()?.text.orEmpty()
            if (text.isNotEmpty()) emit(text)
        }
    }.catch { throw MlKitMapping.wrap(it) }

    @Volatile private var cachedTokenLimit: Int? = null

    suspend fun tokenLimit(): Int? {
        cachedTokenLimit?.let { return it }
        return try {
            client.getTokenLimit().takeIf { it > 0 }?.also { cachedTokenLimit = it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            null
        }
    }

    fun close() {
        if (clientLazy.isInitialized()) runCatching { client.close() }
    }
}

