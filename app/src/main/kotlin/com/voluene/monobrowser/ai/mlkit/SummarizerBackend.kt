package com.voluene.monobrowser.ai.mlkit

import android.content.Context
import com.google.mlkit.genai.common.DownloadCallback
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.common.StreamingCallback
import com.google.mlkit.genai.summarization.Summarization
import com.google.mlkit.genai.summarization.SummarizationRequest
import com.google.mlkit.genai.summarization.Summarizer
import com.google.mlkit.genai.summarization.SummarizerOptions
import com.voluene.monobrowser.ai.DownloadState
import com.voluene.monobrowser.ai.ModelAvailability
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/**
 * The ML Kit GenAI Summarization API (`com.google.mlkit:genai-summarization`, beta): Gemini Nano with a summarization
 * adapter, in English, Japanese or Korean ([languageConstant]). It answers with three bullet points.
 */
internal class SummarizerBackend(context: Context, private val languageConstant: Int) {
    private val appContext = context.applicationContext
    private val clientLazy = lazy {
        Summarization.getClient(
            SummarizerOptions.builder(appContext)
                .setInputType(SummarizerOptions.InputType.ARTICLE)
                .setOutputType(SummarizerOptions.OutputType.THREE_BULLETS)
                .setLanguage(languageConstant)
                // Long pages: the model reads the first part (about 4000 tokens) instead of refusing.
                .setLongInputAutoTruncationEnabled(true)
                .build(),
        )
    }
    private val client: Summarizer get() = clientLazy.value

    suspend fun availability(): ModelAvailability = try {
        MlKitMapping.availability(client.checkFeatureStatus().awaitResult())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        MlKitMapping.unavailable(e)
    }

    fun download(): Flow<DownloadState> = callbackFlow {
        val future = try {
            client.downloadFeature(object : DownloadCallback {
                override fun onDownloadStarted(bytesToDownload: Long) { trySend(DownloadState.Started(bytesToDownload)) }
                override fun onDownloadProgress(totalBytesDownloaded: Long) { trySend(DownloadState.Progress(totalBytesDownloaded)) }
                override fun onDownloadCompleted() { trySend(DownloadState.Completed) }
                override fun onDownloadFailed(e: GenAiException) { trySend(DownloadState.Failed(MlKitMapping.wrap(e).failure)) }
            })
        } catch (e: Throwable) {
            close(MlKitMapping.wrap(e))
            return@callbackFlow
        }
        future.addListener({
            try { future.get(); close() } catch (e: Throwable) { close(MlKitMapping.wrap(e.cause ?: e)) }
        }, Runnable::run)
        awaitClose { future.cancel(true) }
    }

    /** Streams the summary of [text]. Some versions hand out the whole summary so far with each piece: only the new part is emitted. */
    fun generate(text: String): Flow<String> = callbackFlow {
        var soFar = ""
        val future = try {
            client.runInference(SummarizationRequest.builder(text).build(), StreamingCallback { piece ->
                val delta = MlKitMapping.delta(soFar, piece)
                soFar += delta
                if (delta.isNotEmpty()) trySend(delta)
            })
        } catch (e: Throwable) {
            close(MlKitMapping.wrap(e))
            return@callbackFlow
        }
        future.addListener({
            try {
                val result = future.get()
                // A version that did not stream: the whole summary at the end.
                if (soFar.isEmpty()) result.summary?.takeIf { it.isNotBlank() }?.let { trySend(it) }
                close()
            } catch (e: Throwable) {
                close(MlKitMapping.wrap(e.cause ?: e))
            }
        }, Runnable::run)
        awaitClose { future.cancel(true) }
    }

    fun close() {
        if (clientLazy.isInitialized()) runCatching { client.close() }
    }
}
